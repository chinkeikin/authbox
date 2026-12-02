import assert from 'node:assert/strict';
import { resolve } from 'node:path';
import { canonical, sha256, utf8 } from '../../packages/protocol/src/encoding.mjs';
import { signChallenge } from '../../packages/protocol/src/permissions.mjs';
import { googleFixture } from '../api/google-fixture.mjs';
import { buildChrome } from '../bundling/chrome.mjs';
import { startLocalFixture } from './fixture.mjs';
import { message, openChrome, unlock, waitRows } from './browser.mjs';

const google = await googleFixture();
const fixture = await startLocalFixture({ google, googleSubject: 'authbox-synthetic-browser' });
const returnUrl = `${fixture.origin}/v1/auth/google/return`;
let browser;
try {
  const built = await buildChrome({ origin: fixture.origin, directory: resolve(fixture.directory, 'extension') });
  browser = await openChrome(built, resolve(fixture.directory, 'profile'), { localTls: true });
  const { account, call } = fixture;
  const token = account.session.accessToken;
  const flow = await call('/v1/account/google/start', { password: account.password }, token);
  const consent = await browser.context.newPage();
  await consent.goto(flow.launchUrl);
  await consent.waitForURL(returnUrl, { timeout: 10000 });
  await consent.close();
  const payload = { flowId: flow.flowId, clientProof: flow.clientProof };
  assert.equal((await call('/v1/account/google/preview', payload, token)).status, 'ready');
  const challenge = await call('/v1/challenges', { operation: 'google.bind', requestHash: await sha256(utf8(canonical(payload))) }, token);
  await call('/v1/account/google/bind', { payload, proof: { id: challenge.id, signature: await signChallenge(account.manager.keys.privateKey, challenge.payload) } }, token);

  const popup = await browser.page(true);
  const nextTab = browser.context.waitForEvent('page');
  await popup.locator('#google-start').click();
  const authorization = await nextTab;
  await authorization.waitForURL(returnUrl);
  await popup.close();
  const reopened = await browser.page(true);
  await reopened.locator('#google-complete').click();
  await reopened.waitForSelector('#unlock-form:not([hidden])');
  assert.equal((await message(reopened, 'status')).value.unlocked, false);
  assert.equal(await reopened.locator('#accounts .code').count(), 0);
  await unlock(reopened, account.vaultPassword);
  await waitRows(reopened, 1);
  const storage = await reopened.evaluate(() => chrome.storage.local.get('reader'));
  assert.equal(storage.reader.auth.device.role, 'reader');
  assert.equal((await reopened.evaluate(() => chrome.storage.session.get('googleLogin'))).googleLogin, undefined);
  console.log(JSON.stringify({ browser: browser.context.browser().version(), google: 'synthetic external authorization in real Chrome, real HTTPS callback and local SQLite DO', role: 'reader', vaultUnlockedSeparately: true }));
} finally {
  await browser?.context.close();
  await fixture.close();
}
