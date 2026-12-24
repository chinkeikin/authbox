#!/usr/bin/env python3
import http.server
import ipaddress
import json
import os
import pathlib
import re
import subprocess
import sys

import authbox_backup as core

TIMER = 'authbox-backup.timer'
SERVICE = 'authbox-backup.service'
PAGE = pathlib.Path(__file__).with_name('authbox_backup_web.html')
ROOT = pathlib.Path.home()
FILE = re.compile(r'authbox-.+-r(\d{8,16})\.authbox-backup')


def command(*args, timeout=15):
    try:
        return subprocess.run(args, capture_output=True, text=True, timeout=timeout)
    except (OSError, subprocess.TimeoutExpired):
        return None


def systemctl(*args, timeout=15):
    return command('systemctl', '--user', *args, timeout=timeout)


def read_config():
    try:
        config = json.loads(core.CONFIG.read_text(encoding='utf-8'))
        return config if type(config) is dict else {}
    except (FileNotFoundError, ValueError):
        return {}


def default_directory():
    return str(ROOT / 'files' / 'authbox-backup')


def schedule():
    shown = systemctl('show', TIMER, '-p', 'UnitFileState', '-p', 'ActiveState')
    if not shown or shown.returncode:
        return {'available': False}
    properties = dict(line.split('=', 1) for line in shown.stdout.splitlines() if '=' in line)
    result = {'available': True, 'enabled': properties.get('UnitFileState') == 'enabled',
              'active': properties.get('ActiveState') == 'active', 'next': None, 'last': None}
    listed = systemctl('list-timers', TIMER, '--all', '--output=json')
    try:
        entry = json.loads(listed.stdout)[0]
        result['next'] = entry.get('next') // 1000000 if entry.get('next') else None
        result['last'] = entry.get('last') // 1000000 if entry.get('last') else None
    except (AttributeError, ValueError, IndexError, TypeError):
        pass
    return result


def journal(limit=12):
    done = command('journalctl', '--user', '-u', SERVICE, '-n', '60', '--no-pager', '-o', 'json')
    lines = []
    for line in done.stdout.splitlines() if done and not done.returncode else []:
        try:
            entry = json.loads(line)
            if entry.get('SYSLOG_IDENTIFIER') != 'systemd' and type(entry.get('MESSAGE')) is str:
                lines.append({'at': int(entry['__REALTIME_TIMESTAMP']) // 1000000, 'text': entry['MESSAGE'][:300]})
        except (ValueError, KeyError, TypeError):
            pass
    return lines[::-1][:limit]


def backups(directory, limit=20):
    files = []
    try:
        for path in pathlib.Path(directory).glob('authbox-*.authbox-backup'):
            match = FILE.fullmatch(path.name)
            if match:
                stat = path.stat()
                files.append({'revision': int(match.group(1)), 'bytes': stat.st_size, 'createdAt': int(stat.st_mtime)})
    except OSError:
        pass
    files.sort(key=lambda item: item['revision'], reverse=True)
    return {'count': len(files), 'bytes': sum(item['bytes'] for item in files), 'recent': files[:limit]}


def state():
    config = read_config()
    token = config.get('token', '')
    configured = bool(core.TOKEN.fullmatch(token))
    directory = config.get('directory') or default_directory()
    return {'configured': configured, 'origin': config.get('origin', ''), 'directory': directory,
            'tokenId': token.split('.')[1][:8] if configured else None,
            'status': core.read_status(config) if config.get('directory') else {},
            'backups': backups(directory), 'schedule': schedule(), 'journal': journal()}


def save(body):
    config = read_config()
    origin = str(body.get('origin', '')).strip().rstrip('/')
    token = str(body.get('token', '')).strip() or config.get('token', '')
    directory = pathlib.Path(str(body.get('directory', '')).strip() or config.get('directory') or default_directory())
    if not core.TOKEN.fullmatch(token):
        raise core.BackupError('备份凭据格式不正确，应以 ab1b. 开头')
    core.https_fetch(origin, token)
    if not directory.is_absolute() or ROOT.resolve() not in [*directory.resolve().parents]:
        raise core.BackupError(f'备份目录必须位于 {ROOT} 之内')
    updated = {'origin': origin, 'token': token, 'directory': str(directory)}
    if config.get('vaultId') and config.get('origin') == origin:
        updated['vaultId'] = config['vaultId']
    core.write_atomic(core.CONFIG, json.dumps(updated, ensure_ascii=False, indent=2).encode())
    os.chmod(core.CONFIG.parent, 0o700)


def run_now():
    config = core.load()
    status = core.read_status(config)
    if status.get('failures'):
        status['nextAttempt'] = 0
        core.write_atomic(core.status_path(config), json.dumps(status, ensure_ascii=False, indent=2).encode())
    done = systemctl('start', SERVICE, timeout=300)
    if done is None:
        raise core.BackupError('无法启动备份任务，本机没有可用的 systemd 用户服务')
    if done.returncode:
        raise core.BackupError(core.read_status(config).get('lastError') or '备份任务执行失败')


def set_timer(enabled):
    done = systemctl('enable' if enabled else 'disable', '--now', TIMER, timeout=30)
    if done is None or done.returncode:
        raise core.BackupError('无法修改定时任务状态')


class Handler(http.server.BaseHTTPRequestHandler):
    server_version = 'AuthBoxBackup'
    sys_version = ''
    timeout = 30

    def log_message(self, *args):
        pass

    def reply(self, code, body, kind='application/json; charset=utf-8'):
        data = body if type(body) is bytes else json.dumps(body, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header('Content-Type', kind)
        self.send_header('Content-Length', str(len(data)))
        self.send_header('Cache-Control', 'no-store')
        self.send_header('X-Content-Type-Options', 'nosniff')
        self.send_header('Referrer-Policy', 'no-referrer')
        self.send_header('Content-Security-Policy', "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
        self.end_headers()
        self.wfile.write(data)

    def local(self):
        address = ipaddress.ip_address(self.client_address[0])
        return any(address in network for network in self.server.allow) and self.headers.get('Host') in self.server.hosts

    def do_GET(self):
        if not self.local():
            return self.reply(403, {'error': '仅允许局域网访问'})
        if self.path == '/':
            return self.reply(200, PAGE.read_bytes(), 'text/html; charset=utf-8')
        if self.path == '/api/state':
            return self.reply(200, state())
        self.reply(404, {'error': '不存在'})

    def do_POST(self):
        if not self.local() or self.headers.get('Origin') != f"http://{self.headers.get('Host')}":
            return self.reply(403, {'error': '仅允许从本页面发起操作'})
        try:
            length = int(self.headers.get('Content-Length', ''))
            if not 0 < length <= 4096 or not self.headers.get('Content-Type', '').startswith('application/json'):
                raise ValueError
            body = json.loads(self.rfile.read(length))
            if type(body) is not dict:
                raise ValueError
        except ValueError:
            return self.reply(400, {'error': '请求格式不正确'})
        try:
            if self.path == '/api/config':
                save(body)
            elif self.path == '/api/run':
                run_now()
            elif self.path == '/api/timer':
                set_timer(body.get('enabled') is True)
            else:
                return self.reply(404, {'error': '不存在'})
        except (core.BackupError, OSError) as error:
            return self.reply(400, {'error': str(error)})
        self.reply(200, state())


def build(bind, port, allow):
    server = http.server.ThreadingHTTPServer((bind, port), Handler)
    server.daemon_threads = True
    server.allow = [ipaddress.ip_network(item.strip()) for item in allow.split(',')]
    server.hosts = {f'{bind}:{server.server_address[1]}'}
    return server


def main():
    bind = os.environ.get('AUTHBOX_BACKUP_WEB_BIND', '127.0.0.1')
    server = build(bind, int(os.environ.get('AUTHBOX_BACKUP_WEB_PORT', '8790')), os.environ.get('AUTHBOX_BACKUP_WEB_ALLOW', '127.0.0.0/8'))
    print(f'备份管理后台：http://{bind}:{server.server_address[1]}')
    server.serve_forever()


if __name__ == '__main__':
    sys.exit(main())
