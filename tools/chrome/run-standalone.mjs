import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { mkdir, rm, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import QRCode from 'qrcode';
import { buildChrome } from '../bundling/chrome.mjs';
import { openChrome, message, waitRows } from './browser.mjs';
import { generateTotp } from '../../packages/protocol/src/totp.mjs';

const secret = 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ'; const password = 'Synthetic standalone password';
const varint = (value) => { const out = []; while (value > 127) { out.push((value & 127) | 128); value = Math.floor(value / 128); } out.push(value); return Buffer.from(out); };
const integer = (field, value) => Buffer.concat([varint(field * 8), varint(value)]);
const bytes = (field, value) => Buffer.concat([varint(field * 8 + 2), varint(value.length), value]);
const migration = (index) => 'otpauth-migration://offline?data=' + encodeURIComponent(Buffer.concat([
  bytes(1, Buffer.concat([bytes(1, Buffer.from(`ABCDEFGHIJ012345678${index}`)), bytes(2, Buffer.from(`Example:part${index}@example.invalid`)), bytes(3, Buffer.from('Example')),
    integer(4, 1), integer(5, 1), integer(6, 2)])), integer(2, 1), integer(3, 2), integer(4, index), integer(5, 77)]).toString('base64'));

const directory = resolve('.cache/chrome/standalone-' + randomUUID()); await mkdir(directory, { recursive: true });
const results = []; const passed = (name) => { results.push(name); console.log(JSON.stringify({ passed: name })); };
let browser;
try {
  const service = await buildChrome({ origin: '', directory: resolve(directory, 'service') });
  const built = await buildChrome({ edition: 'standalone', directory: resolve(directory, 'extension') });
  assert.notEqual(service.id, built.id);
  const images = [];
  for (const [name, text] of [['page0', migration(0)], ['page1', migration(1)], ['blank', null]]) {
    const path = resolve(directory, `${name}.png`); images.push(path);
    if (text) await QRCode.toFile(path, text, { errorCorrectionLevel: 'M', margin: 4, width: 720 });
    else await writeFile(path, Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==', 'base64'));
  }
  browser = await openChrome(service, resolve(directory, 'service-profile'));
  let page = await browser.page();
  await page.waitForSelector('#service-form:not([hidden])');
  assert.equal(await page.locator('#login-form').isHidden(), true); assert.equal(await page.locator('#import-form').isHidden(), true);
  await page.locator('#service-origin').fill('http://authbox.example.invalid'); await page.getByRole('button', { name: '连接服务', exact: true }).click();
  await page.waitForFunction(() => document.querySelector('#notice').textContent.includes('https://'));
  assert.equal((await message(page, 'local-create', { password, accounts: [] })).code, 'unsupported_action');
  await browser.context.close();
  passed('The service edition built without an address asks for one, refuses non-HTTPS and offers no local import');

  browser = await openChrome(built, resolve(directory, 'profile'));
  page = await browser.page(); const requests = [];
  page.on('request', (request) => { if (!request.url().startsWith('chrome-extension://')) requests.push(request.url()); });
  await page.waitForSelector('#import-form:not([hidden])');
  assert.equal(await page.locator('#service-form').isHidden(), true); assert.equal(await page.locator('#login-form').isHidden(), true);
  assert.equal((await message(page, 'google-start')).code, 'unsupported_action');
  await page.locator('#import-password').fill(password); await page.locator('#import-repeat').fill(password);
  await page.locator('#import-files').setInputFiles([images[0]]);
  await page.waitForFunction(() => document.querySelector('#import-scanned').textContent.includes('1 张'));
  await page.getByRole('button', { name: '导入', exact: true }).click();
  await page.waitForFunction(() => document.querySelector('#notice').textContent.includes('还缺第 2 张'));
  await page.locator('#import-files').setInputFiles([images[1], images[2]]);
  await page.waitForFunction(() => document.querySelector('#notice').textContent.includes('有 1 张图片没有识别到二维码'));
  await page.locator('#import-text').fill(`otpauth://totp/Example:alice%40example.invalid?secret=${secret}&issuer=Example`);
  await page.locator('#import-repeat').fill(password + ' typo'); await page.getByRole('button', { name: '导入', exact: true }).click();
  await page.waitForFunction(() => document.querySelector('#notice').textContent.includes('不一致'));
  await page.locator('#import-repeat').fill(password); await page.getByRole('button', { name: '导入', exact: true }).click();
  await waitRows(page, 3);
  assert.match(await page.locator('#notice').textContent(), /已导入 3 个账号/);
  const shown = await page.locator('#accounts .account', { hasText: 'alice@example.invalid' }).locator('.code').textContent();
  const now = Date.now(); assert.ok([now - 30000, now, now + 30000].some((time) => generateTotp({ secret, algorithm: 'SHA1', digits: 6, period: 30 }, time).code === shown));
  const stored = JSON.stringify(await page.evaluate(() => chrome.storage.local.get(null)));
  assert.equal(stored.includes(secret), false); assert.equal(stored.includes(password), false);
  assert.equal(await page.locator('#import-password').inputValue(), ''); assert.equal(await page.locator('#import-text').inputValue(), '');
  passed('Real Chrome decodes migration QR screenshots, requires the whole batch, and stores the imported accounts only as ciphertext');

  await page.locator('#lock').click(); await page.waitForSelector('#unlock-form:not([hidden])');
  assert.equal(await page.locator('#accounts .account').count(), 0);
  await page.locator('#vault-password').fill('Wrong synthetic password'); await page.getByRole('button', { name: '解锁', exact: true }).click();
  await page.waitForFunction(() => document.querySelector('#notice').textContent.includes('解锁失败'));
  await page.locator('#vault-password').fill(password); await page.getByRole('button', { name: '解锁', exact: true }).click(); await waitRows(page, 3);
  await page.locator('#settings').evaluate((node) => { node.open = true; }); await page.locator('#import-more').click();
  await page.waitForSelector('#import-form:not([hidden])'); assert.equal(await page.locator('#import-password').isHidden(), true);
  await page.locator('#import-manual').evaluate((node) => { node.open = true; });
  await page.locator('#import-issuer').fill('Manual'); await page.locator('#import-account').fill('carol@example.invalid'); await page.locator('#import-secret').fill('gezd gnbv gy3t qojq gezd gnbv gy3t qojr');
  await page.locator('#import-text').fill(migration(0) + '\n' + migration(1));
  await page.getByRole('button', { name: '导入', exact: true }).click(); await waitRows(page, 4);
  assert.match(await page.locator('#notice').textContent(), /已导入 1 个账号，2 个重复已跳过/);
  const status = await message(page, 'status'); assert.equal(status.value.local, true); assert.equal(status.value.revision, 2); assert.equal(status.value.account, null);
  assert.deepEqual(requests, []);
  passed('The standalone vault locks and unlocks with its own password, accepts manual keys, skips duplicates and makes no network request');
  console.log(JSON.stringify({ checks: results.length, results, mode: 'Google Chrome installed MV3, package built without a service address', directory }));
} catch (error) {
  const page = browser?.context.pages().find((item) => item.url().startsWith('chrome-extension:'));
  if (page) console.log(JSON.stringify({ uiFailure: error.message, notice: await page.locator('#notice').textContent() }));
  throw error;
} finally { await browser?.context.close(); await rm(directory, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 }).catch(() => {}); }
