import { createRemoteJWKSet, jwtVerify } from 'jose';
import { base64url, randomBytes, sha256, unbase64url, utf8 } from '../../../packages/protocol/src/encoding.mjs';

const issuer = 'https://accounts.google.com';
const googleKeys = createRemoteJWKSet(new URL('https://www.googleapis.com/oauth2/v3/certs'), { timeoutDuration: 5000 });
export const googleCallbackPath = '/v1/auth/google/callback';

export function createGoogleVerifier({ clientIds, keySet = googleKeys }) {
  if (!Array.isArray(clientIds) || clientIds.length === 0 || clientIds.some((id) => typeof id !== 'string' || !/^[a-zA-Z0-9_-]{1,200}\.apps\.googleusercontent\.com$/.test(id))) {
    throw new Error('Explicit Google OAuth client IDs required');
  }
  return async (token, expectedNonce) => {
    if (typeof token !== 'string' || token.length > 16384 || typeof expectedNonce !== 'string' || expectedNonce.length < 16) {
      throw new Error('Invalid token or nonce input');
    }
    const { payload } = await jwtVerify(token, keySet, {
      algorithms: ['RS256'],
      issuer: [issuer, 'accounts.google.com'],
      audience: clientIds,
      requiredClaims: ['iss', 'aud', 'sub', 'iat', 'exp', 'nonce'],
      maxTokenAge: '10m',
      clockTolerance: 30,
    });
    if (typeof payload.sub !== 'string' || !/^[\x21-\x7e]{1,255}$/.test(payload.sub)) {
      throw new Error('Invalid subject');
    }
    if (payload.nonce !== expectedNonce || payload.exp <= payload.iat) {
      throw new Error('Invalid nonce or lifetime');
    }
    if ((Array.isArray(payload.aud) && payload.aud.length > 1 && !payload.azp)
      || (payload.azp !== undefined && !clientIds.includes(payload.azp))) {
      throw new Error('Invalid authorized party');
    }
    const email = payload.email_verified === true && typeof payload.email === 'string'
      && /^[^\s\u0000-\u001f\u007f@]+@[^\s\u0000-\u001f\u007f@]+$/u.test(payload.email)
      && utf8(payload.email).length <= 254 ? payload.email : null;
    return { issuer, subject: payload.sub, email };
  };
}

export function createGoogleOAuth({ clientId, clientSecret, apiOrigin, keySet, request = (url, options) => fetch(url, options) }) {
  const verify = createGoogleVerifier({ clientIds: [clientId], keySet });
  if (typeof clientSecret !== 'string' || !/^[A-Za-z0-9_-]{12,256}$/.test(clientSecret)) throw new Error('Google OAuth client secret is invalid');
  const origin = new URL(apiOrigin);
  if (origin.protocol !== 'https:' || origin.origin !== apiOrigin) throw new Error('Google callback requires the configured HTTPS origin');
  const redirectUri = new URL(googleCallbackPath, origin).href;

  return {
    async begin() {
      const state = base64url(randomBytes(32));
      const nonce = base64url(randomBytes(32));
      const codeVerifier = base64url(randomBytes(32));
      const url = new URL('/o/oauth2/v2/auth', issuer);
      url.search = new URLSearchParams({
        client_id: clientId,
        redirect_uri: redirectUri,
        response_type: 'code',
        scope: 'openid email profile',
        state,
        nonce,
        code_challenge: await sha256(utf8(codeVerifier)),
        code_challenge_method: 'S256',
        prompt: 'select_account',
      });
      return { state, nonce, codeVerifier, authorizationUrl: url.href };
    },

    async exchange({ code, codeVerifier, nonce }) {
      if (typeof code !== 'string' || !/^[\x21-\x7e]{1,2048}$/.test(code)) throw new Error('Google authorization code is invalid');
      unbase64url(codeVerifier, 32);
      unbase64url(nonce, 32);
      const response = await request('https://oauth2.googleapis.com/token', {
        method: 'POST',
        body: new URLSearchParams({ code, client_id: clientId, client_secret: clientSecret, redirect_uri: redirectUri, grant_type: 'authorization_code', code_verifier: codeVerifier }),
        redirect: 'manual',
        signal: AbortSignal.timeout(10000),
        headers: { Accept: 'application/json' },
      });
      if (!response.ok) {
        await response.body?.cancel().catch(() => {});
        throw new Error('Google authorization exchange failed');
      }
      const { id_token: token } = await response.json();
      return verify(token, nonce);
    },
  };
}
