import { base64url, bytes, canonical, fields, randomBytes, unbase64url, utf8, uuid } from '../../../packages/protocol/src/encoding.mjs';

const INFO = 'AuthBox/v1/chrome-quick-unlock';
const aad = (value) => utf8(canonical(['AuthBox', 1, 'chrome-quick-unlock', value.userId, value.credentialId, value.salt]));

async function derive(secret, salt, usage) {
  const base = await crypto.subtle.importKey('raw', bytes(secret, 32), 'HKDF', false, ['deriveKey']);
  return crypto.subtle.deriveKey({ name: 'HKDF', hash: 'SHA-256', salt: unbase64url(salt, 32), info: utf8(INFO) },
    base, { name: 'AES-GCM', length: 256 }, false, [usage]);
}

export function validateQuick(value) {
  fields(value, ['version', 'userId', 'credentialId', 'salt', 'nonce', 'ciphertext']);
  if (value.version !== 1) throw new Error('Unsupported quick unlock version');
  uuid(value.userId); unbase64url(value.credentialId, 1, 1023); unbase64url(value.salt, 32);
  unbase64url(value.nonce, 12); unbase64url(value.ciphertext, 48);
  return value;
}

export async function sealQuick(vmk, context, secret) {
  fields(context, ['userId', 'credentialId', 'salt']);
  const header = { version: 1, ...context };
  const nonce = randomBytes(12);
  const ciphertext = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv: nonce, additionalData: aad(header), tagLength: 128 },
    await derive(secret, header.salt, 'encrypt'), bytes(vmk, 32)));
  return validateQuick({ ...header, nonce: base64url(nonce), ciphertext: base64url(ciphertext) });
}

export async function openQuick(value, secret) {
  validateQuick(value);
  try {
    return bytes(new Uint8Array(await crypto.subtle.decrypt({ name: 'AES-GCM', iv: unbase64url(value.nonce, 12), additionalData: aad(value), tagLength: 128 },
      await derive(secret, value.salt, 'decrypt'), unbase64url(value.ciphertext, 48))), 32);
  } catch { throw new Error('Authentication failed'); }
}
