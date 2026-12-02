import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { exportJWK, generateKeyPair, SignJWT } from 'jose';
import { sha256, utf8 } from '../../packages/protocol/src/encoding.mjs';

export async function googleFixture() {
  const issuer = 'https://accounts.google.com';
  const clientId = 'authbox-local.apps.googleusercontent.com';
  const clientSecret = 'synthetic-local-client-secret';
  const keys = await generateKeyPair('RS256');
  const jwk = { ...await exportJWK(keys.publicKey), kid: 'authbox-synthetic', alg: 'RS256', use: 'sig' };
  const grants = new Map();
  return {
    issuer,
    bindings: { GOOGLE_OAUTH_CLIENT_ID: clientId, GOOGLE_OAUTH_CLIENT_SECRET: clientSecret },
    grant(consent, subject, email = 'same@example.invalid') {
      assert.equal(consent.origin, issuer);
      assert.equal(consent.searchParams.get('client_id'), clientId);
      const code = randomUUID();
      grants.set(code, { consent, subject, email });
      return code;
    },
    async fetch(request) {
      if (request.url === 'https://www.googleapis.com/oauth2/v3/certs') return Response.json({ keys: [jwk] });
      assert.equal(request.url, 'https://oauth2.googleapis.com/token');
      assert.equal(request.method, 'POST');
      const body = new URLSearchParams(await request.text());
      assert.equal(body.get('client_id'), clientId);
      assert.equal(body.get('client_secret'), clientSecret);
      assert.equal(body.get('grant_type'), 'authorization_code');
      const code = body.get('code');
      const item = grants.get(code);
      if (!item || await sha256(utf8(body.get('code_verifier'))) !== item.consent.searchParams.get('code_challenge')) {
        return Response.json({ error: 'invalid_grant' }, { status: 400 });
      }
      assert.equal(body.get('redirect_uri'), item.consent.searchParams.get('redirect_uri'));
      grants.delete(code);
      const idToken = await new SignJWT({ nonce: item.consent.searchParams.get('nonce'), email: item.email, email_verified: true })
        .setIssuer(issuer).setAudience(clientId).setSubject(item.subject).setIssuedAt().setExpirationTime('5m')
        .setProtectedHeader({ alg: 'RS256', kid: jwk.kid }).sign(keys.privateKey);
      return Response.json({ id_token: idToken });
    },
  };
}
