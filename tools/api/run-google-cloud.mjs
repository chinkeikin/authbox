import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { randomBytes, randomUUID } from 'node:crypto';
import { setTimeout as delay } from 'node:timers/promises';
import { makeBackupFixture } from '../protocol/fixtures.mjs';
import { canonical, sha256, utf8 } from '../../packages/protocol/src/encoding.mjs';
import { createAccountRecoveryCodes } from '../../packages/protocol/src/account-recovery.mjs';
import { signChallenge } from '../../packages/protocol/src/permissions.mjs';
import { device } from '../../services/api/test/suite.mjs';

const binding = '/v1/account/google';
const login = '/v1/auth/google';
const hash = (value) => sha256(utf8(canonical(value)));
const client = ({ flowId, clientProof }) => ({ flowId, clientProof });

export async function runGoogleCloud({ origin, invite }) {
  const password = randomBytes(24).toString('base64url');
  const results = [];
  const passed = (name) => { results.push(name); console.log(JSON.stringify({ googleCloudPassed: name })); };

  async function call(path, body, { token, status = 200 } = {}) {
    const response = await fetch(origin + path, { method: body === undefined ? 'GET' : 'POST', redirect: 'error', signal: AbortSignal.timeout(30000),
      headers: { ...(body === undefined ? {} : { 'Content-Type': 'application/json' }), ...(token ? { Authorization: `Bearer ${token}` } : {}) },
      body: body === undefined ? undefined : canonical(body) });
    const content = await response.text();
    const value = content.startsWith('{') ? JSON.parse(content) : null;
    assert.ok([status].flat().includes(response.status), `${path} returned ${response.status} ${value?.error ?? ''}`);
    return { status: response.status, value };
  }

  async function authorize(step, flow, poll) {
    assert.equal(new URL(flow.launchUrl).origin, origin);
    console.log(JSON.stringify({ googleAuthorize: step, expiresAt: new Date(flow.expiresAt).toISOString(), url: flow.launchUrl }));
    if (process.platform === 'win32') spawn('cmd', ['/c', 'start', '', flow.launchUrl], { stdio: 'ignore', detached: true }).unref();
    while (Date.now() < flow.expiresAt) {
      await delay(4000);
      const result = await poll();
      if (result.status === 200) return result.value;
    }
    assert.fail(`${step} authorization was not completed before the flow expired`);
  }

  assert.deepEqual((await call(`${login}/status`)).value, { enabled: true });
  const manager = await device();
  const recovery = await createAccountRecoveryCodes();
  const fixture = await makeBackupFixture();
  const username = 'google_' + randomUUID().slice(0, 8);
  const payload = { username, recoveryHashes: recovery.hashes, device: manager.value, backup: fixture.backup };
  const { value: challenge } = await call('/v1/auth/challenge', { operation: 'auth.register', requestHash: await hash(payload), username, deviceId: manager.value.id, invite });
  const { value: account } = await call('/v1/auth/register', { ...payload, password, invite,
    proof: { id: challenge.id, signature: await signChallenge(manager.keys.privateKey, challenge.payload) } }, { status: 201 });
  fixture.vault.vmk.fill(0);
  const token = account.session.accessToken;
  async function managedProof(operation, body) {
    const { value } = await call('/v1/challenges', { operation, requestHash: await hash(body) }, { token });
    return { id: value.id, signature: await signChallenge(manager.keys.privateKey, value.payload) };
  }

  const { value: bindFlow } = await call(`${binding}/start`, { password }, { token });
  const preview = await authorize('bind', bindFlow, () => call(`${binding}/preview`, client(bindFlow), { token, status: [200, 202] }));
  assert.equal(preview.status, 'ready');
  assert.match(preview.email, /@/);
  passed('Real Google consent, HTTPS callback, authorization code exchange with PKCE and remote JWKS verification return a verified identity');
  await call(`${binding}/bind`, { payload: client(bindFlow), proof: await managedProof('google.bind', client(bindFlow)) }, { token });
  assert.equal((await call(`${binding}/status`, undefined, { token })).value.binding.email, preview.email);
  await call(`${binding}/bind`, { payload: client(bindFlow), proof: await managedProof('google.bind', client(bindFlow)) }, { token, status: 401 });
  passed('Manager device binds the real Google identity once; the consumed authorization cannot be reused');

  const { value: loginFlow } = await call(`${login}/start`, { deviceName: 'Google cloud reader', publicKey: null });
  const session = await authorize('login', loginFlow, () => call(`${login}/complete`, client(loginFlow), { status: [200, 202] }));
  assert.deepEqual(session.user, account.user);
  assert.equal(session.device.role, 'reader');
  const reader = session.session.accessToken;
  await call('/v1/vault/head', undefined, { token: reader });
  await call('/v1/vault/commit', {}, { token: reader, status: 403 });
  await call(`${binding}/status`, undefined, { token: reader, status: 403 });
  await call(`${login}/complete`, client(loginFlow), { status: 401 });
  passed('Real Google sign-in issues a read-only session for the bound account and rejects vault writes and binding management');

  assert.deepEqual((await call(`${binding}/unbind`, { password, payload: {}, proof: await managedProof('google.unbind', {}) }, { token })).value,
    { unbound: true, sessionRevoked: false, enabled: true });
  assert.equal((await call(`${binding}/status`, undefined, { token })).value.binding, null);
  await call('/v1/vault/head', undefined, { token: reader, status: 401 });
  await call('/v1/auth/refresh', { refreshToken: session.session.refreshToken }, { status: 401 });
  await call('/v1/vault/head', undefined, { token });
  passed('Unbinding revokes the Google session and its refresh token while the password session stays valid');

  return { generatedAt: new Date().toISOString(), checks: results.length, results, realGoogleAuthorizations: 2,
    emailDomain: preview.email.split('@').pop(), productionBundle: true, androidVerified: false, chromeVerified: false };
}
