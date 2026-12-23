import assert from 'node:assert/strict';
import { randomBytes, randomUUID } from 'node:crypto';
import { Miniflare, convertV4MiniflareOptions } from 'miniflare';
import { buildApi } from '../bundling/api.mjs';
import { googleFixture } from './google-fixture.mjs';
import { makeBackupFixture } from '../protocol/fixtures.mjs';
import { canonical, sha256, utf8 } from '../../packages/protocol/src/encoding.mjs';
import { createAccountRecoveryCodes } from '../../packages/protocol/src/account-recovery.mjs';
import { signChallenge } from '../../packages/protocol/src/permissions.mjs';
import { apiFixturePassword, device } from '../../services/api/test/suite.mjs';

const origin = 'https://authbox.example.invalid';
const callback = '/v1/auth/google/callback';
const sharedEmail = 'same@example.invalid';
const nativeEmail = 'native@example.invalid';
const google = await googleFixture();
const invites = Array.from({ length: 2 }, () => randomBytes(32).toString('base64url'));
const bundle = await buildApi({ directory: `.cache/api/google-${randomUUID()}` });
const hash = (value) => sha256(utf8(canonical(value)));

const mf = new Miniflare(convertV4MiniflareOptions({ name: 'authbox-google-local', ...bundle.localOptions, compatibilityDate: '2026-10-16',
  durableObjects: { INSTALLATION: { className: 'InstallationStore', useSQLite: true } }, outboundService: google.fetch,
  bindings: { API_ORIGIN: origin, ...google.bindings, GOOGLE_REGISTRATION_EMAILS: JSON.stringify([nativeEmail]),
    REGISTRATION_INVITE_HASHES: JSON.stringify(await Promise.all(invites.map((invite) => sha256(utf8(invite))))) } }));

let count = 0;
async function call(path, body, { token, status = 200, cookie } = {}) {
  const response = await mf.dispatchFetch(origin + path, {
    method: body === undefined ? 'GET' : 'POST', redirect: 'manual',
    headers: { ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
      ...(token ? { Authorization: `Bearer ${token}` } : {}), ...(cookie ? { Cookie: cookie } : {}) },
    body: body === undefined ? undefined : canonical(body),
  });
  const content = await response.text();
  assert.equal(response.status, status, `${path.split('?')[0]} returned ${response.status}, expected ${status}. ${content.slice(0, 100)}`);
  assert.equal(response.headers.get('Cache-Control'), 'no-store');
  count++;
  return { headers: response.headers, value: content?.startsWith('{') ? JSON.parse(content) : null };
}

async function register(username, invite) {
  const manager = await device();
  const recovery = await createAccountRecoveryCodes();
  const fixture = await makeBackupFixture();
  const payload = { username, recoveryHashes: recovery.hashes, device: manager.value, backup: fixture.backup };
  const { value: challenge } = await call('/v1/auth/challenge', { operation: 'auth.register', requestHash: await hash(payload), username, deviceId: manager.value.id, invite });
  const proof = { id: challenge.id, signature: await signChallenge(manager.keys.privateKey, challenge.payload) };
  const { value: account } = await call('/v1/auth/register', { ...payload, password: apiFixturePassword, invite, proof }, { status: 201 });
  fixture.vault.vmk.fill(0);
  return { ...account, manager, recovery };
}

async function managedProof(operation, payload, account) {
  const { value: challenge } = await call('/v1/challenges', { operation, requestHash: await hash(payload) }, { token: account.session.accessToken });
  return { id: challenge.id, signature: await signChallenge(account.manager.keys.privateKey, challenge.payload) };
}

async function authorize(flow, subject, { cancel = false, email } = {}) {
  const launch = new URL(flow.launchUrl);
  assert.equal(launch.origin, origin);
  const { headers } = await call(launch.pathname + launch.search, undefined, { status: 303 });
  const consent = new URL(headers.get('Location'));
  assert.equal(consent.origin, google.issuer);
  const cookie = headers.get('Set-Cookie');
  assert.match(cookie, /; Path=\/; Secure; HttpOnly; SameSite=Lax;/);
  const cookieHeader = cookie.split(';')[0];
  const state = consent.searchParams.get('state');
  const query = new URLSearchParams(cancel ? { state, error: 'access_denied' } : { state, code: google.grant(consent, subject, email), iss: google.issuer });
  await call(`${callback}?${query}`, undefined, { status: 401 });
  const result = await call(`${callback}?${query}`, undefined, { status: 303, cookie: cookieHeader });
  assert.equal(result.headers.get('Location'), '/v1/auth/google/return');
  assert.match(result.headers.get('Set-Cookie'), /Max-Age=0/);
  await call(`${callback}?${query}`, undefined, { status: 401, cookie: cookieHeader });
}

const binding = '/v1/account/google';
const login = '/v1/auth/google';
const client = ({ flowId, clientProof }) => ({ flowId, clientProof });
const startLogin = async () => (await call(`${login}/start`, { deviceName: 'Synthetic Chrome', publicKey: null })).value;

try {
  assert.deepEqual((await call(`${login}/status`)).value, { enabled: true });
  const first = await register('google_alice', invites[0]);
  const second = await register('google_bob', invites[1]);
  const token = first.session.accessToken;
  const independent = (await call('/v1/auth/login', { username: first.user.username, password: apiFixturePassword, deviceName: 'Independent reader', publicKey: null })).value;
  const independentToken = independent.session.accessToken;
  await call(`${binding}/start`, { password: apiFixturePassword }, { token: independentToken, status: 403 });
  await call(`${binding}/start`, { password: 'incorrect password' }, { token, status: 401 });
  const { value: bindFlow } = await call(`${binding}/start`, { password: apiFixturePassword }, { token });
  const bindingClient = client(bindFlow);
  await call(`${binding}/preview`, bindingClient, { token, status: 202 });
  await authorize(bindFlow, 'subject-one');
  await call(`${binding}/preview`, bindingClient, { token: second.session.accessToken, status: 401 });
  assert.deepEqual((await call(`${binding}/preview`, bindingClient, { token })).value, { status: 'ready', email: sharedEmail });
  const proof = await managedProof('google.bind', bindingClient, first);
  await call(`${binding}/bind`, { payload: bindingClient, proof }, { token });
  await call(`${binding}/bind`, { payload: bindingClient, proof }, { token, status: 401 });

  const duplicate = (await call(`${binding}/start`, { password: apiFixturePassword }, { token: second.session.accessToken })).value;
  await authorize(duplicate, 'subject-one');
  const duplicateProof = await managedProof('google.bind', client(duplicate), second);
  await call(`${binding}/bind`, { payload: client(duplicate), proof: duplicateProof }, { token: second.session.accessToken, status: 409 });

  const unlinkedFlow = await startLogin();
  await authorize(unlinkedFlow, 'subject-two');
  assert.equal((await call(`${login}/complete`, client(unlinkedFlow), { status: 401 })).value.error, 'google_not_linked');
  const cancelledFlow = await startLogin();
  await authorize(cancelledFlow, 'subject-one', { cancel: true });
  assert.equal((await call(`${login}/complete`, client(cancelledFlow), { status: 401 })).value.error, 'google_authorization_failed');

  const loginFlow = await startLogin();
  await call(`${login}/complete`, client(loginFlow), { status: 202 });
  await authorize(loginFlow, 'subject-one');
  await call(`${login}/complete`, { flowId: loginFlow.flowId, clientProof: unlinkedFlow.clientProof }, { status: 401 });
  const { value: session } = await call(`${login}/complete`, client(loginFlow));
  assert.deepEqual(session.user, first.user);
  assert.equal(session.device.role, 'reader');
  await call(`${login}/complete`, client(loginFlow), { status: 401 });
  await call('/v1/vault/head', undefined, { token: session.session.accessToken });
  await call('/v1/vault/commit', {}, { token: session.session.accessToken, status: 403 });
  await call(`${binding}/status`, undefined, { token: session.session.accessToken, status: 403 });
  const refreshed = (await call('/v1/auth/refresh', { refreshToken: session.session.refreshToken })).value;
  const { value: existingFlow } = await call(`${login}/start`, { deviceName: 'Synthetic Android', publicKey: first.manager.value.publicKey });
  await authorize(existingFlow, 'subject-one');
  const existingContext = { username: first.user.username, deviceId: first.device.id, flowId: existingFlow.flowId };
  const { value: existingChallenge } = await call('/v1/auth/challenge', { operation: 'auth.google-device-login', requestHash: await hash(existingContext),
    username: first.user.username, deviceId: first.device.id, invite: null });
  const existingProof = { id: existingChallenge.id, signature: await signChallenge(first.manager.keys.privateKey, existingChallenge.payload) };
  const { value: existingSession } = await call(`${login}/complete`, { ...client(existingFlow), ...existingContext, proof: existingProof });
  assert.deepEqual(existingSession.device, first.device);
  const existingToken = existingSession.session.accessToken;
  const unbindProof = await managedProof('google.unbind', {}, { ...existingSession, manager: first.manager });
  await call(`${binding}/unbind`, { password: 'incorrect password', payload: {}, proof: unbindProof }, { token: existingToken, status: 401 });
  assert.deepEqual((await call(`${binding}/unbind`, { password: apiFixturePassword, payload: {}, proof: unbindProof }, { token: existingToken })).value,
    { unbound: true, sessionRevoked: true, enabled: true });
  assert.equal((await call(`${binding}/status`, undefined, { token })).value.binding, null);
  await call('/v1/vault/head', undefined, { token: refreshed.session.accessToken, status: 401 });
  await call('/v1/vault/head', undefined, { token: existingSession.session.accessToken, status: 401 });
  await call('/v1/auth/refresh', { refreshToken: refreshed.session.refreshToken }, { status: 401 });
  await call('/v1/vault/head', undefined, { token: independentToken });

  const strangerFlow = await startLogin();
  await call(`${login}/identify`, client(strangerFlow), { status: 202 });
  await authorize(strangerFlow, 'subject-stranger');
  assert.deepEqual((await call(`${login}/identify`, client(strangerFlow))).value, { status: 'ready', email: sharedEmail, username: null, allowed: false });
  const nativeDevice = await device();
  const nativeRecovery = await createAccountRecoveryCodes();
  const nativeVault = await makeBackupFixture();
  const nativeBody = { username: 'g_native', device: nativeDevice.value, recoveryHashes: nativeRecovery.hashes, backup: nativeVault.backup };
  nativeVault.vault.vmk.fill(0);
  await call(`${login}/register`, { ...client(strangerFlow), ...nativeBody }, { status: 403 });
  const nativeFlow = await startLogin();
  await call(`${login}/register`, { ...client(nativeFlow), ...nativeBody }, { status: 401 });
  await authorize(nativeFlow, 'subject-native', { email: 'Native@example.invalid' });
  assert.deepEqual((await call(`${login}/identify`, client(nativeFlow))).value, { status: 'ready', email: 'Native@example.invalid', username: null, allowed: true });
  await call(`${login}/register`, { ...client(nativeFlow), ...nativeBody, username: first.user.username }, { status: 409 });
  const { value: nativeAccount } = await call(`${login}/register`, { ...client(nativeFlow), ...nativeBody }, { status: 201 });
  assert.equal(nativeAccount.user.username, 'g_native');
  assert.deepEqual(nativeAccount.device, { id: nativeDevice.value.id, role: 'manager' });
  await call(`${login}/register`, { ...client(nativeFlow), ...nativeBody }, { status: 401 });
  const nativeToken = nativeAccount.session.accessToken;
  assert.equal((await call(`${binding}/status`, undefined, { token: nativeToken })).value.binding.email, 'Native@example.invalid');
  assert.equal((await call('/v1/vault/head', undefined, { token: nativeToken })).value.revision, 1);
  await call('/v1/auth/login', { username: 'g_native', password: apiFixturePassword, deviceName: 'Password attempt', publicKey: null }, { status: 401 });

  const secondFlow = await startLogin();
  await authorize(secondFlow, 'subject-native', { email: 'Native@example.invalid' });
  assert.deepEqual((await call(`${login}/identify`, client(secondFlow))).value, { status: 'ready', email: 'Native@example.invalid', username: 'g_native', allowed: true });
  const secondDevice = await device();
  const { value: secondSession } = await call(`${login}/complete`, { ...client(secondFlow), publicKey: secondDevice.value.publicKey });
  assert.equal(secondSession.device.role, 'manager');
  assert.notEqual(secondSession.device.id, nativeDevice.value.id);
  await call(`${login}/complete`, { ...client(secondFlow), publicKey: secondDevice.value.publicKey }, { status: 401 });
  await call('/v1/challenges', { operation: 'device.revoke', requestHash: await hash({ deviceId: nativeDevice.value.id }) }, { token: secondSession.session.accessToken });
  const { value: keyedFlow } = await call(`${login}/start`, { deviceName: 'Synthetic Android', publicKey: secondDevice.value.publicKey });
  await authorize(keyedFlow, 'subject-native', { email: 'Native@example.invalid' });
  await call(`${login}/complete`, { ...client(keyedFlow), publicKey: secondDevice.value.publicKey }, { status: 400 });

  const returnFlow = await startLogin();
  await authorize(returnFlow, 'subject-native', { email: 'Native@example.invalid' });
  const returnContext = { username: 'g_native', deviceId: nativeDevice.value.id, flowId: returnFlow.flowId };
  const { value: returnChallenge } = await call('/v1/auth/challenge', { operation: 'auth.google-device-login', requestHash: await hash(returnContext),
    username: 'g_native', deviceId: nativeDevice.value.id, invite: null });
  const { value: returned } = await call(`${login}/complete`, { ...client(returnFlow), ...returnContext,
    proof: { id: returnChallenge.id, signature: await signChallenge(nativeDevice.keys.privateKey, returnChallenge.payload) } });
  assert.deepEqual(returned.device, { id: nativeDevice.value.id, role: 'manager' });
  console.log(JSON.stringify({ checks: count, environment: 'local workerd with SQLite DO and synthetic signed Google identities' }));
} finally {
  await mf.dispose();
}
