import ipaddress
import json
import pathlib
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request

sys.path.insert(0, str(pathlib.Path(__file__).parent))
import authbox_backup as core
import authbox_backup_web as web

TOKEN = 'ab1b.01234567-89ab-cdef-0123-456789abcdef.' + 'A' * 43


class WebTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = pathlib.Path(self.temp.name)
        self.saved = (core.CONFIG, web.ROOT)
        core.CONFIG = self.root / 'config' / 'config.json'
        web.ROOT = self.root
        self.server = web.build('127.0.0.1', 0, '127.0.0.0/8')
        self.host = f'127.0.0.1:{self.server.server_address[1]}'
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        core.CONFIG, web.ROOT = self.saved
        self.temp.cleanup()

    def call(self, path, body=None, headers=None):
        merged = {'Origin': f'http://{self.host}', 'Content-Type': 'application/json', **(headers or {})}
        data = None if body is None else json.dumps(body).encode()
        request = urllib.request.Request(f'http://{self.host}{path}', data=data, headers=merged if data else headers or {})
        try:
            with urllib.request.urlopen(request, timeout=10) as response:
                return response.status, response.read()
        except urllib.error.HTTPError as error:
            with error:
                return error.code, error.read()

    def test_unconfigured_state_and_page(self):
        status, body = self.call('/api/state')
        state = json.loads(body)
        self.assertEqual(status, 200)
        self.assertFalse(state['configured'])
        self.assertEqual(state['backups']['count'], 0)
        self.assertEqual(self.call('/')[0], 200)
        self.assertEqual(self.call('/config.json')[0], 404)

    def test_save_hides_token_and_keeps_it_when_blank(self):
        directory = str(self.root / 'backups')
        status, body = self.call('/api/config', {'origin': 'https://authbox.example.com/', 'token': TOKEN, 'directory': directory})
        self.assertEqual(status, 200)
        self.assertNotIn(TOKEN.encode(), body)
        state = json.loads(body)
        self.assertTrue(state['configured'])
        self.assertEqual(state['tokenId'], '01234567')
        self.assertEqual(state['origin'], 'https://authbox.example.com')
        status, body = self.call('/api/config', {'origin': 'https://authbox.example.com', 'token': '', 'directory': directory})
        self.assertEqual(status, 200)
        self.assertEqual(json.loads(core.CONFIG.read_text(encoding='utf-8'))['token'], TOKEN)
        self.assertNotIn(TOKEN.encode(), self.call('/api/state')[1])

    def test_save_rejects_bad_input(self):
        directory = str(self.root / 'backups')
        self.assertEqual(self.call('/api/config', {'origin': 'https://a.example', 'token': 'wrong', 'directory': directory})[0], 400)
        self.assertEqual(self.call('/api/config', {'origin': 'http://a.example', 'token': TOKEN, 'directory': directory})[0], 400)
        self.assertEqual(self.call('/api/config', {'origin': 'https://a.example', 'token': TOKEN, 'directory': str(self.root.parent / 'outside')})[0], 400)
        self.assertFalse(core.CONFIG.exists())

    def test_rejects_foreign_host_and_origin(self):
        self.assertEqual(self.call('/api/state', headers={'Host': 'evil.example'})[0], 403)
        self.assertEqual(self.call('/api/timer', {'enabled': True}, {'Origin': 'http://evil.example'})[0], 403)
        self.assertEqual(self.call('/api/config', {'origin': 'x'}, {'Content-Type': 'text/plain'})[0], 400)

    def test_rejects_clients_outside_allowed_network(self):
        self.server.allow = [ipaddress.ip_network('192.168.50.0/24')]
        self.assertEqual(self.call('/api/state')[0], 403)

    def test_lists_backup_files(self):
        directory = self.root / 'backups'
        directory.mkdir()
        for revision in (3, 12):
            (directory / f'authbox-01234567-89ab-cdef-0123-456789abcdef-r{revision:08d}.authbox-backup').write_bytes(b'x' * revision)
        (directory / 'status.json').write_text('{}', encoding='utf-8')
        listed = web.backups(directory)
        self.assertEqual(listed['count'], 2)
        self.assertEqual(listed['bytes'], 15)
        self.assertEqual(listed['recent'][0]['revision'], 12)


if __name__ == '__main__':
    unittest.main()
