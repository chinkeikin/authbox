import { base64url, randomBytes, sha256, unbase64url, utf8, uuid } from '../../../packages/protocol/src/encoding.mjs';
import { createGoogleOAuth, googleCallbackPath } from './google.mjs';
import { input, requireCondition as need } from './http.mjs';

const prefix = '/v1/auth/google';
const ttl = 10 * 60 * 1000;
const randomToken = () => base64url(randomBytes(32));
const digest = (token) => sha256(utf8(token));
const browserCookie = (state) => '__Host-authbox-google-' + state;
const appReturn = 'authbox://google/return';

const responseHeaders = {
  'Cache-Control': 'no-store', 'Referrer-Policy': 'no-referrer', 'X-Content-Type-Options': 'nosniff',
  'Content-Security-Policy': "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'",
};

function redirect(location, cookie) {
  return new Response(null, { status: 303, headers: { ...responseHeaders, Location: location, 'Set-Cookie': cookie } });
}

export class GoogleFlows {
  constructor(store) {
    this.store = store;
    this.sql = store.sql;
    const { GOOGLE_OAUTH_CLIENT_ID: clientId, GOOGLE_OAUTH_CLIENT_SECRET: clientSecret, API_ORIGIN: apiOrigin } = store.env;
    if (clientId && clientSecret) {
      try { this.provider = createGoogleOAuth({ clientId, clientSecret, apiOrigin }); } catch {}
    }
  }

  async begin(purpose, sessionId = null, deviceName = null, publicKey = null) {
    need(this.provider, 503, 'google_unavailable');
    const flowId = crypto.randomUUID();
    const launch = randomToken();
    const clientProof = randomToken();
    const [launchHash, clientHash] = await Promise.all([digest(launch), digest(clientProof)]);
    const now = this.store.now();
    const expiresAt = now + ttl;
    this.sql.exec('DELETE FROM google_flows WHERE expires_at <= ?', now);
    need(this.store.count('SELECT COUNT(*) AS n FROM google_flows') < 512, 429, 'google_flow_limit');
    this.sql.exec(`INSERT INTO google_flows (id, purpose, owner_session, created_at, expires_at, launch_hash, client_hash, status, device_name, public_key)
      VALUES (?, ?, ?, ?, ?, ?, ?, 'pending', ?, ?)`, flowId, purpose, sessionId, now, expiresAt, launchHash, clientHash, deviceName, publicKey);
    return { flowId, clientProof, expiresAt, launchUrl: `${this.store.env.API_ORIGIN}${prefix}/authorize?launch=${launch}` };
  }

  async authorize(url) {
    need(this.provider, 503, 'google_unavailable');
    const launch = url.searchParams.get('launch');
    need(url.searchParams.size === 1, 400, 'invalid_request');
    await input(() => unbase64url(launch, 32));
    const launchHash = await digest(launch);
    const flow = this.store.one("SELECT id, expires_at FROM google_flows WHERE launch_hash = ? AND status = 'pending' AND expires_at > ?", launchHash, this.store.now());
    need(flow, 401, 'invalid_google_flow');
    const { state, nonce, codeVerifier, authorizationUrl } = await this.provider.begin();
    const cookie = randomToken();
    const browserHash = await digest(cookie);
    const now = this.store.now();
    const reserved = this.store.one(`UPDATE google_flows SET launch_hash = NULL, state = ?, nonce = ?, code_verifier = ?, browser_hash = ?
      WHERE id = ? AND launch_hash = ? AND status = 'pending' AND expires_at > ? RETURNING id`,
      state, nonce, codeVerifier, browserHash, flow.id, launchHash, now);
    need(reserved, 401, 'invalid_google_flow');
    return redirect(authorizationUrl, `${browserCookie(state)}=${cookie}; Path=/; Secure; HttpOnly; SameSite=Lax; Max-Age=${Math.ceil((flow.expires_at - now) / 1000)}`);
  }

  async callback(request, url) {
    need(this.provider, 503, 'google_unavailable');
    const query = url.searchParams;
    const state = query.get('state');
    const code = query.get('code');
    const error = query.get('error');
    need(['state', 'code', 'error', 'iss'].every((key) => query.getAll(key).length <= 1)
      && Boolean(code) !== Boolean(error) && (!query.has('iss') || query.get('iss') === 'https://accounts.google.com'), 400, 'invalid_request');
    await input(() => unbase64url(state, 32));
    const cookieName = browserCookie(state);
    const cookies = (request.headers.get('Cookie') ?? '').split(';').map((part) => part.trim()).filter((part) => part.startsWith(cookieName + '='));
    need(cookies.length === 1, 401, 'invalid_google_flow');
    const cookie = cookies[0].slice(cookieName.length + 1);
    await input(() => unbase64url(cookie, 32));
    const browserHash = await digest(cookie);
    const flow = this.store.one(`UPDATE google_flows SET status = 'exchanging', state = NULL, browser_hash = NULL
      WHERE state = ? AND browser_hash = ? AND status = 'pending' AND expires_at > ? RETURNING id, nonce, code_verifier`, state, browserHash, this.store.now());
    need(flow, 401, 'invalid_google_flow');
    let identity;
    if (code) {
      try { identity = await this.provider.exchange({ code, nonce: flow.nonce, codeVerifier: flow.code_verifier }); } catch {}
    }
    this.sql.exec(`UPDATE google_flows SET status = ?, nonce = NULL, code_verifier = NULL, issuer = ?, subject = ?, email = ?
      WHERE id = ? AND status = 'exchanging' AND expires_at > ?`, identity ? 'ready' : 'failed',
      identity?.issuer ?? null, identity?.subject ?? null, identity?.email ?? null, flow.id, this.store.now());
    return redirect(`${prefix}/return`, `${cookieName}=; Path=/; Secure; HttpOnly; SameSite=Lax; Max-Age=0`);
  }

  async find(body, purpose, sessionId = null) {
    await input(() => { uuid(body.flowId); unbase64url(body.clientProof, 32); });
    const row = this.store.one('SELECT * FROM google_flows WHERE id = ? AND client_hash = ? AND purpose = ? AND owner_session IS ? AND expires_at > ?',
      body.flowId, await digest(body.clientProof), purpose, sessionId, this.store.now());
    need(row, 401, 'invalid_google_flow');
    return row;
  }

  consume(row) {
    const removed = this.store.one("DELETE FROM google_flows WHERE id = ? AND status = 'ready' AND expires_at > ? RETURNING id", row.id, this.store.now());
    need(removed, 401, 'invalid_google_flow');
  }

  async browserRoute(request, url) {
    need(request.method === 'GET', 405, 'method_not_allowed');
    if (url.pathname === googleCallbackPath) return this.callback(request, url);
    if (url.pathname === `${prefix}/authorize`) return this.authorize(url);
    need(!url.search, 400, 'invalid_request');
    const app = /Android/.test(request.headers.get('User-Agent') ?? '');
    return new Response(`<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">${app ? `<meta http-equiv="refresh" content="0;url=${appReturn}">` : ''}<title>AuthBox</title><h2>请返回 AuthBox 查看 Google 授权结果。</h2>${app ? `<p><a href="${appReturn}">返回 AuthBox</a></p>` : ''}`,
      { headers: { ...responseHeaders, 'Content-Type': 'text/html; charset=utf-8' } });
  }
}
