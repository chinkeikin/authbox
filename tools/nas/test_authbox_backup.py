import hashlib
import json
import pathlib
import sys
import tempfile
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).parent))
import authbox_backup as backup

VAULT = '11111111-2222-4333-8444-555555555555'
DAY = 86400


class Cloud:
    def __init__(self):
        self.snapshots = {}
        self.vault = VAULT
        self.status = 200
        self.corrupt = None
        self.calls = []

    def add(self, revision, created):
        body = json.dumps({'vaultId': self.vault, 'revision': revision, 'digest': f'd{revision}', 'entities': []}).encode()
        self.snapshots[revision] = (body, created)

    def fetch(self, path):
        self.calls.append(path)
        if self.status != 200:
            return self.status, b'', None
        if path == '/v1/backup/manifest':
            entries = [{'revision': r, 'bytes': len(b), 'digest': f'd{r}', 'createdAt': int(c * 1000)} for r, (b, c) in self.snapshots.items()]
            return 200, json.dumps({'vaultId': self.vault, 'revision': max(self.snapshots), 'keyGeneration': 1, 'entries': entries}).encode(), None
        revision = int(path.split('=')[1])
        body = self.snapshots[revision][0]
        checksum = hashlib.sha256(body).hexdigest()
        if self.corrupt == 'body':
            body = body[:-1] + b' '
        if self.corrupt == 'vault':
            body = body.replace(VAULT.encode(), b'99999999-2222-4333-8444-555555555555')
            checksum = hashlib.sha256(body).hexdigest()
        return 200, body, checksum


class BackupTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.directory = pathlib.Path(self.temporary.name) / 'data'
        self.config = {'directory': str(self.directory)}
        self.cloud = Cloud()
        self.now = 1_800_000_000

    def tearDown(self):
        self.temporary.cleanup()

    def names(self):
        return sorted(path.name for path in self.directory.glob('*.authbox-backup'))

    def test_downloads_only_new_versions(self):
        self.cloud.add(1, self.now - 100)
        self.cloud.add(2, self.now - 50)
        result = backup.pull(self.config, self.cloud.fetch, self.now)
        self.assertEqual((result['added'], result['localRevision'], result['retained']), (2, 2, 2))
        self.assertEqual(self.names(), [backup.name_for(VAULT, 1), backup.name_for(VAULT, 2)])
        self.assertEqual((self.directory / backup.name_for(VAULT, 2)).read_bytes(), self.cloud.snapshots[2][0])
        self.cloud.calls.clear()
        self.assertEqual(backup.pull(self.config, self.cloud.fetch, self.now)['added'], 0)
        self.assertEqual(self.cloud.calls, ['/v1/backup/manifest'])

    def test_rejected_download_keeps_previous_files(self):
        self.cloud.add(1, self.now - 100)
        backup.pull(self.config, self.cloud.fetch, self.now)
        self.cloud.add(2, self.now)
        for fault in ('body', 'vault'):
            self.cloud.corrupt = fault
            with self.assertRaises(backup.BackupError):
                backup.pull(self.config, self.cloud.fetch, self.now)
            self.assertEqual(self.names(), [backup.name_for(VAULT, 1)])
            self.assertEqual(list(self.directory.glob('.partial-*')), [])

    def test_revoked_credential_and_changed_vault_stop(self):
        self.cloud.add(1, self.now)
        backup.pull(self.config, self.cloud.fetch, self.now)
        self.cloud.status = 401
        with self.assertRaisesRegex(backup.BackupError, '撤销'):
            backup.pull(self.config, self.cloud.fetch, self.now)
        self.cloud.status = 200
        with self.assertRaisesRegex(backup.BackupError, '不一致'):
            backup.pull({**self.config, 'vaultId': '99999999-2222-4333-8444-555555555555'}, self.cloud.fetch, self.now)
        self.assertEqual(self.names(), [backup.name_for(VAULT, 1)])

    def test_cloud_deletion_does_not_delete_local_history(self):
        self.cloud.add(1, self.now - 40 * DAY)
        self.cloud.add(2, self.now - 10)
        backup.pull(self.config, self.cloud.fetch, self.now)
        del self.cloud.snapshots[1]
        self.cloud.add(3, self.now)
        backup.pull(self.config, self.cloud.fetch, self.now)
        self.assertEqual(len(self.names()), 3)

    def test_retention_keeps_recent_daily_and_monthly(self):
        times = {revision: self.now - (400 - revision) * 3600 * 6 for revision in range(1, 401)}
        kept = backup.keep(times, self.now)
        self.assertTrue(set(range(301, 401)) <= kept)
        self.assertTrue(any(times[revision] < self.now - 60 * DAY for revision in kept))
        self.assertEqual(len([revision for revision in kept if self.now - 30 * DAY < times[revision] < self.now - 26 * DAY]), 4)
        self.assertLess(len(kept), 150)
        self.assertEqual(backup.keep({1: self.now - 900 * DAY, 2: self.now - 800 * DAY}, self.now), {1, 2})

    def test_origin_must_be_plain_https(self):
        for origin in ('http://authbox.example.com', 'https://user:secret@authbox.example.com', 'https://authbox.example.com/path'):
            with self.assertRaises(backup.BackupError):
                backup.https_fetch(origin, 'token')


if __name__ == '__main__':
    unittest.main()
