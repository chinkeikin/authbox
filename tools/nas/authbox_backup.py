#!/usr/bin/env python3
import datetime
import getpass
import hashlib
import json
import os
import pathlib
import re
import ssl
import sys
import tempfile
import time
import urllib.parse
import urllib.request

LIMIT = 4 * 1024 * 1024
ATTEMPTS = 4
TOKEN = re.compile(r'ab1b\.[0-9a-f-]{36}\.[A-Za-z0-9_-]{43}')
UUID = re.compile(r'[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}')
CONFIG = pathlib.Path(os.environ.get('AUTHBOX_BACKUP_CONFIG', pathlib.Path.home() / '.config' / 'authbox-backup' / 'config.json'))


class BackupError(Exception):
    pass


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, request, file, code, message, headers, new_url):
        raise BackupError('服务端返回了重定向')


def https_fetch(origin, token):
    parsed = urllib.parse.urlsplit(origin)
    if parsed.scheme != 'https' or parsed.username or parsed.password or parsed.path not in ('', '/') or parsed.query:
        raise BackupError('服务地址必须是不带路径的 HTTPS 地址')
    opener = urllib.request.build_opener(NoRedirect(), urllib.request.HTTPSHandler(context=ssl.create_default_context()))

    def fetch(path):
        request = urllib.request.Request(f'https://{parsed.netloc}{path}', headers={'Authorization': f'Bearer {token}', 'User-Agent': 'authbox-backup/1'})
        for attempt in range(ATTEMPTS):
            try:
                with opener.open(request, timeout=20) as response:
                    body = response.read(LIMIT + 1)
                    return response.status, body, response.headers.get('X-AuthBox-SHA256')
            except urllib.error.HTTPError as error:
                return error.code, b'', None
            except OSError:
                if attempt == ATTEMPTS - 1:
                    raise
    return fetch


def write_atomic(path, data, mode=0o600):
    path.parent.mkdir(parents=True, exist_ok=True)
    handle, name = tempfile.mkstemp(dir=path.parent, prefix='.partial-')
    try:
        with os.fdopen(handle, 'wb') as output:
            output.write(data)
            output.flush()
            os.fsync(output.fileno())
        os.chmod(name, mode)
        os.replace(name, path)
    finally:
        if os.path.exists(name):
            os.unlink(name)


def integer(value, minimum=1):
    if type(value) is not int or value < minimum:
        raise BackupError('清单格式不正确')
    return value


def read_manifest(fetch, pinned):
    status, body, _ = fetch('/v1/backup/manifest')
    if status == 401:
        raise BackupError('备份凭据无效或已被撤销')
    if status != 200 or len(body) > LIMIT:
        raise BackupError(f'读取备份清单失败，HTTP {status}')
    try:
        manifest = json.loads(body)
        vault = manifest['vaultId']
        revision = integer(manifest['revision'])
        entries = {}
        for entry in manifest['entries']:
            number = integer(entry['revision'])
            if number > revision or number in entries or type(entry['digest']) is not str:
                raise BackupError('清单格式不正确')
            entries[number] = (integer(entry['bytes']), entry['digest'], integer(entry['createdAt']))
    except (ValueError, KeyError, TypeError) as error:
        raise BackupError('清单格式不正确') from error
    if type(vault) is not str or not UUID.fullmatch(vault) or revision not in entries:
        raise BackupError('清单格式不正确')
    if pinned and vault != pinned:
        raise BackupError('云端保险库与本机已备份的保险库不一致，已停止下载')
    return vault, revision, entries


def name_for(vault, revision):
    return f'authbox-{vault}-r{revision:08d}.authbox-backup'


def stored(directory, vault):
    result = {}
    for path in directory.glob(f'authbox-{vault}-r*.authbox-backup'):
        match = re.fullmatch(r'authbox-.+-r(\d{8,16})\.authbox-backup', path.name)
        if match:
            result[int(match.group(1))] = path
    return result


def download(fetch, directory, vault, revision, expected):
    size, digest, created = expected
    status, body, checksum = fetch(f'/v1/backup/snapshot?revision={revision}')
    if status != 200:
        raise BackupError(f'下载版本 {revision} 失败，HTTP {status}')
    if len(body) != size or hashlib.sha256(body).hexdigest() != checksum:
        raise BackupError(f'版本 {revision} 长度或摘要不符')
    try:
        backup = json.loads(body)
        valid = backup['vaultId'] == vault and backup['revision'] == revision and backup['digest'] == digest
    except (ValueError, KeyError, TypeError):
        valid = False
    if not valid:
        raise BackupError(f'版本 {revision} 内容与清单不符')
    path = directory / name_for(vault, revision)
    write_atomic(path, body)
    os.utime(path, (created / 1000, created / 1000))
    return path


def keep(times, now, recent=100):
    ordered = sorted(times, reverse=True)
    kept = set(ordered[:recent])
    days = {}
    months = {}
    for revision in ordered:
        moment = datetime.datetime.fromtimestamp(times[revision], datetime.timezone.utc)
        age = now - times[revision]
        if age <= 30 * 86400:
            days.setdefault(moment.date(), revision)
        if age <= 366 * 86400:
            months.setdefault((moment.year, moment.month), revision)
    return kept | set(days.values()) | set(months.values())


def pull(config, fetch, now=None):
    now = time.time() if now is None else now
    directory = pathlib.Path(config['directory'])
    directory.mkdir(parents=True, exist_ok=True)
    os.chmod(directory, 0o700)
    vault, revision, entries = read_manifest(fetch, config.get('vaultId'))
    files = stored(directory, vault)
    added = 0
    for number in sorted(entries):
        if number not in files:
            files[number] = download(fetch, directory, vault, number, entries[number])
            added += 1
    if added:
        times = {number: path.stat().st_mtime for number, path in files.items()}
        retained = keep(times, now)
        for number, path in list(files.items()):
            if number not in retained and number != revision:
                path.unlink()
                del files[number]
    return {'vaultId': vault, 'cloudRevision': revision, 'localRevision': max(files), 'retained': len(files), 'added': added}


def load():
    try:
        config = json.loads(CONFIG.read_text(encoding='utf-8'))
    except FileNotFoundError:
        raise BackupError(f'尚未配置，请先运行：{sys.argv[0]} setup')
    if not TOKEN.fullmatch(config.get('token', '')):
        raise BackupError('配置中的备份凭据格式不正确')
    return config


def status_path(config):
    return pathlib.Path(config['directory']) / 'status.json'


def read_status(config):
    try:
        return json.loads(status_path(config).read_text(encoding='utf-8'))
    except (FileNotFoundError, ValueError):
        return {}


def run():
    import fcntl
    config = load()
    directory = pathlib.Path(config['directory'])
    directory.mkdir(parents=True, exist_ok=True)
    with open(directory / '.lock', 'w') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError:
            print('另一个备份任务仍在运行，本次跳过')
            return 0
        status = read_status(config)
        now = time.time()
        if status.get('failures') and now < status.get('nextAttempt', 0) and '--force' not in sys.argv:
            print('上次失败后的等待时间未到，本次跳过')
            return 0
        try:
            result = pull(config, https_fetch(config['origin'], config['token']), now)
        except (BackupError, OSError) as error:
            failures = status.get('failures', 0) + 1
            status.update({'failures': failures, 'lastError': str(error), 'lastErrorAt': int(now),
                           'nextAttempt': int(now + min(600 * 2 ** (failures - 1), 21600) - 60)})
            write_atomic(status_path(config), json.dumps(status, ensure_ascii=False, indent=2).encode())
            print(f'备份失败：{error}', file=sys.stderr)
            return 1
        if not config.get('vaultId'):
            config['vaultId'] = result['vaultId']
            write_atomic(CONFIG, json.dumps(config, ensure_ascii=False, indent=2).encode())
        status = {**result, 'lastSuccessAt': int(now), 'failures': 0, 'lastError': None}
        write_atomic(status_path(config), json.dumps(status, ensure_ascii=False, indent=2).encode())
        print(f"备份完成：云端版本 {result['cloudRevision']}，新下载 {result['added']} 个，本机保留 {result['retained']} 个")
        return 0


def setup():
    origin = input('服务地址（例如 https://authbox.example.com）：').strip().rstrip('/')
    token = getpass.getpass('备份凭据（输入时不显示）：').strip()
    default = pathlib.Path.home() / 'files' / 'authbox-backup'
    directory = input(f'备份保存目录 [{default}]：').strip() or str(default)
    if not TOKEN.fullmatch(token):
        raise BackupError('备份凭据格式不正确')
    https_fetch(origin, token)
    write_atomic(CONFIG, json.dumps({'origin': origin, 'token': token, 'directory': directory}, ensure_ascii=False, indent=2).encode())
    os.chmod(CONFIG.parent, 0o700)
    print(f'已保存到 {CONFIG}，可运行：{sys.argv[0]} run')
    return 0


def main():
    command = sys.argv[1] if len(sys.argv) > 1 else 'run'
    try:
        if command == 'setup':
            return setup()
        if command == 'status':
            print(json.dumps(read_status(load()), ensure_ascii=False, indent=2))
            return 0
        if command == 'run':
            return run()
        print('用法：authbox_backup.py setup | run [--force] | status', file=sys.stderr)
        return 2
    except BackupError as error:
        print(error, file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
