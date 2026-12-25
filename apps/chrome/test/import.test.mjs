import assert from 'node:assert/strict';
import { test } from 'node:test';
import { collectImport, parseImport } from '../src/import.mjs';
import { ReaderController } from '../src/reader.mjs';
import { restoreBackup } from '../../../packages/protocol/src/backup.mjs';
import { generateTotp } from '../../../packages/protocol/src/totp.mjs';

const secret = 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ';
const raw = Buffer.from('12345678901234567890');
const varint = (value) => { const out = []; while (value > 127) { out.push((value & 127) | 128); value = Math.floor(value / 128); } out.push(value); return Buffer.from(out); };
const integer = (field, value) => Buffer.concat([varint(field * 8), varint(value)]);
const bytes = (field, value) => Buffer.concat([varint(field * 8 + 2), varint(value.length), value]);
const entry = ({ name = 'Example:alice@example.invalid', issuer = 'Example', algorithm = 1, digits = 1, type = 2, key = raw } = {}) =>
  Buffer.concat([bytes(1, key), bytes(2, Buffer.from(name)), bytes(3, Buffer.from(issuer)), integer(4, algorithm), integer(5, digits), integer(6, type)]);
const page = (index, { size = 2, batch = 991, version = 1, entries = [entry({ name: `Example:part${index}@example.invalid`, key: Buffer.concat([raw, Buffer.from([index])]) })] } = {}) =>
  Buffer.concat([...entries.map((value) => bytes(1, value)), integer(2, version), integer(3, size), integer(4, index), integer(5, batch)]);
const uri = (value) => 'otpauth-migration://offline?data=' + encodeURIComponent(value.toString('base64'));
const password = 'Synthetic standalone password';

function memoryStorage() {
  const area = () => {
    const values = {};
    return { values, async get(name) { return structuredClone(name ? { [name]: values[name] } : values); },
      async set(value) { Object.assign(values, structuredClone(value)); }, async remove(name) { delete values[name]; } };
  };
  return { local: area(), session: area() };
}

test('migration pages and standard links are parsed, unsupported entries are reported and batches must be complete', () => {
  const standard = parseImport(`otpauth://totp/Example:alice%40example.invalid?secret=${secret}&issuer=Example`);
  assert.deepEqual(standard.entries[0].account, { issuer: 'Example', account: 'alice@example.invalid', secret, algorithm: 'SHA1', digits: 6, period: 30 });
  const first = uri(page(0, { entries: [entry({ algorithm: 2, digits: 2 }), entry({ name: 'Counter', issuer: '', type: 1 })] }));
  const parsed = parseImport(first);
  assert.deepEqual(parsed.batch, { id: 991, size: 2, index: 0 });
  assert.deepEqual(parsed.entries[0].account, { issuer: 'Example', account: 'alice@example.invalid', secret, algorithm: 'SHA256', digits: 8, period: 30 });
  assert.equal(parsed.entries[1].account, null); assert.equal(parsed.entries[1].reason, 'HOTP 不受支持');
  assert.deepEqual(collectImport([first]).missing, [2]);
  const whole = collectImport([uri(page(1)), first, first]);
  assert.deepEqual(whole.missing, []); assert.equal(whole.accounts.length, 2); assert.equal(whole.skipped.length, 1);
  assert.equal(whole.accounts[1].account, 'part1@example.invalid');
  assert.equal(parseImport(first.replace(encodeURIComponent('+'), '+')).entries.length, 2);
  assert.throws(() => collectImport([first, uri(page(1, { batch: 992 }))]), /不同的迁移批次/);
  assert.throws(() => collectImport([first, uri(page(0))]), /内容不一致/);
  for (const invalid of [uri(page(0, { version: 3 })), uri(page(2)), uri(page(0, { size: 101 })), uri(Buffer.concat([page(0), integer(2, 1)])),
    uri(Buffer.from([10, 255, 255])), 'otpauth-migration://offline?data=invalid**', `https://example.invalid/?secret=${secret}`,
    `otpauth://hotp/Example:alice?secret=${secret}`, '', 'otpauth://totp/a b?secret=' + secret]) assert.throws(() => parseImport(invalid), invalid);
});

test('standalone vault is created locally, never touches the network and reuses lock, unlock and quick unlock', async () => {
  const storage = memoryStorage(); const calls = [];
  const controller = new ReaderController({ storage, request: async (url) => { calls.push(url); throw new TypeError('offline'); } });
  const accounts = collectImport([uri(page(0, { size: 1 })), `otpauth://totp/Example:alice%40example.invalid?secret=${secret}&issuer=Example`]).accounts;
  await assert.rejects(controller.dispatch('local-create', { password: 'short', accounts }), { code: 'invalid_password' });
  await assert.rejects(controller.dispatch('local-create', { password, accounts: [] }), { code: 'invalid_import' });
  await assert.rejects(controller.dispatch('local-create', { password, accounts: [{ ...accounts[0], secret: 'not base32!' }] }), { code: 'invalid_import' });
  assert.equal(storage.local.values.reader, undefined);
  const created = await controller.dispatch('local-create', { password, accounts });
  assert.equal(created.local, true); assert.equal(created.unlocked, true); assert.equal(created.needsLogin, false); assert.equal(created.added, 2);
  assert.equal(JSON.stringify(storage.local.values).includes(secret), false);
  const list = await controller.dispatch('list', { favorites: false });
  assert.deepEqual(list.rows.map((row) => row.account), ['alice@example.invalid', 'part0@example.invalid']);
  assert.equal(list.rows[0].code, generateTotp({ secret, algorithm: 'SHA1', digits: 6, period: 30 }, list.timestamp).code);
  const again = await controller.dispatch('local-add', { accounts: [...accounts, { ...accounts[0], account: 'bob@example.invalid', algorithm: 'SHA256' }] });
  assert.equal(again.added, 1); assert.equal(again.skipped, 2); assert.equal(again.revision, 2); assert.equal(again.unlocked, true);
  assert.equal((await controller.dispatch('list', { favorites: false })).total, 3);
  assert.equal((await controller.dispatch('local-add', { accounts })).revision, 2);
  await controller.dispatch('sync', { manual: true });
  await assert.rejects(controller.dispatch('google-start', { origin: 'https://api.example.invalid' }), { code: 'local_unavailable' });
  await assert.rejects(controller.dispatch('login', { origin: 'https://api.example.invalid', user: 'chrome_reader', password: 'Synthetic login password' }), { code: 'local_unavailable' });
  await assert.rejects(controller.dispatch('local-create', { password, accounts }), { code: 'local_unavailable' });
  assert.deepEqual(calls, []);
  const key = crypto.getRandomValues(new Uint8Array(32)); const quick = { credentialId: 'AAAA', salt: Buffer.alloc(32, 7).toString('base64url'), secret: Buffer.from(key).toString('base64url') };
  assert.ok((await controller.dispatch('quick-enable', quick)).quick);
  assert.equal((await controller.dispatch('lock')).unlocked, false);
  await assert.rejects(controller.dispatch('local-add', { accounts }), { code: 'locked' });
  await assert.rejects(controller.dispatch('unlock', { password: 'Wrong synthetic password' }), { code: 'unlock_failed' });
  assert.equal((await controller.dispatch('quick-unlock', { secret: quick.secret })).unlocked, true);
  const restarted = new ReaderController({ storage: { local: storage.local, session: memoryStorage().session }, request: async () => { throw new TypeError('offline'); } });
  assert.equal((await restarted.dispatch('status')).unlocked, false);
  assert.equal((await restarted.dispatch('unlock', { password })).unlocked, true);
  const opened = await restoreBackup(storage.local.values.reader.backup, { purpose: 'password', secret: password });
  try { assert.equal(opened.revision, 2); assert.equal(opened.entities.length, 3); } finally { opened.vmk.fill(0); }
  const cleared = await restarted.dispatch('forget', { confirmed: true });
  assert.equal(cleared.local, false); assert.equal(cleared.hasCache, false); assert.equal(storage.local.values.reader, undefined); assert.equal(storage.local.values.quick, undefined);
});
