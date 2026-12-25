import { parseTotpUri, validateTotp } from '../../../packages/protocol/src/totp.mjs';

const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
function base32(bytes) {
  let bits = 0; let value = 0; let output = '';
  for (const byte of bytes) {
    value = (value << 8) | byte; bits += 8;
    while (bits >= 5) { output += alphabet[(value >>> (bits - 5)) & 31]; bits -= 5; }
  }
  return bits ? output + alphabet[(value << (5 - bits)) & 31] : output;
}

function reader(bytes) {
  let offset = 0;
  const varint = () => {
    let result = 0; let scale = 1;
    for (let count = 0; count < 10; count++) {
      if (offset >= bytes.length) throw new Error('迁移数据不完整');
      const byte = bytes[offset++]; result += (byte & 127) * scale; scale *= 128;
      if (!(byte & 128)) return result;
    }
    throw new Error('迁移数据格式不正确');
  };
  return { done: () => offset >= bytes.length, varint,
    chunk: () => { const length = varint(); if (offset + length > bytes.length) throw new Error('迁移数据不完整'); return bytes.subarray(offset, offset += length); } };
}

function scan(bytes, limit, lengthFields, visit) {
  const source = reader(bytes); const seen = new Set();
  while (!source.done()) {
    const tag = source.varint(); const field = Math.floor(tag / 8); const delimited = lengthFields.includes(field);
    if (field < 1 || field > limit || tag % 8 !== (delimited ? 2 : 0)) throw new Error('不支持的迁移字段');
    if (field !== 1 || limit !== 5) { if (seen.has(field)) throw new Error('迁移数据重复'); seen.add(field); }
    visit(field, delimited ? source.chunk() : source.varint());
  }
}

function entry(bytes) {
  let secret = new Uint8Array(0); let name = ''; let issuer = ''; let algorithm = 0; let digits = 0; let type = 0; let counter = 0;
  const text = (value) => new TextDecoder('utf-8', { fatal: true }).decode(value);
  scan(bytes, 8, [1, 2, 3, 8], (field, value) => {
    if (field === 1) secret = value; else if (field === 2) name = text(value); else if (field === 3) issuer = text(value);
    else if (field === 4) algorithm = value; else if (field === 5) digits = value; else if (field === 6) type = value; else if (field === 7) counter = value;
  });
  const label = (issuer.trim() ? `${issuer} · ${name}` : name).slice(0, 256);
  const reason = type !== 2 ? (type === 1 ? 'HOTP 不受支持' : '未知的验证类型') : algorithm > 3 ? '不支持的哈希算法' : digits > 2 ? '不支持的验证码位数'
    : counter !== 0 ? 'TOTP 条目包含计数器' : secret.length < 10 || secret.length > 128 ? '密钥长度不受支持' : '';
  if (reason) return { label, account: null, reason };
  const colon = name.indexOf(':'); let account = name;
  if (colon >= 0 && (!issuer || issuer === name.slice(0, colon))) { issuer ||= name.slice(0, colon); account = name.slice(colon + 1).trimStart(); }
  try {
    if (!issuer.trim() && !account.trim()) throw new Error();
    return { label, reason: '', account: { issuer, account, ...validateTotp({ secret: base32(secret), algorithm: ['SHA1', 'SHA1', 'SHA256', 'SHA512'][algorithm], digits: digits === 2 ? 8 : 6, period: 30 }) } };
  } catch { return { label, account: null, reason: '名称或参数不符合账号规则' }; }
}

export function parseImport(encoded) {
  if (typeof encoded !== 'string' || !encoded || encoded.length > 24000 || /[\s\u0000-\u001f\u007f]/.test(encoded)) throw new Error('二维码内容格式或大小不受支持');
  if (encoded.startsWith('otpauth://')) {
    let value; try { value = parseTotpUri(encoded); } catch { throw new Error('仅支持标准 TOTP 链接，不支持 HOTP'); }
    return { batch: null, entries: [{ label: [value.issuer, value.account].filter(Boolean).join(' · '), reason: '', account: value }] };
  }
  let uri; try { uri = new URL(encoded); } catch { uri = null; }
  if (uri?.protocol !== 'otpauth-migration:' || uri.hostname !== 'offline' || !['', '/'].includes(uri.pathname) || [...uri.searchParams.keys()].join() !== 'data') {
    throw new Error('仅支持 Google 身份验证器迁移码和 otpauth:// 链接');
  }
  const data = uri.searchParams.get('data').replaceAll(' ', '+');
  if (!/^[A-Za-z0-9+/]+={0,2}$/.test(data)) throw new Error('迁移数据编码不正确');
  let bytes; try { bytes = Uint8Array.from(atob(data), (character) => character.charCodeAt(0)); } catch { throw new Error('迁移数据编码不正确'); }
  if (!bytes.length || bytes.length > 16384) throw new Error('迁移数据大小不受支持');
  const entries = []; let version = 0; let size = 1; let index = 0; let id = 0;
  scan(bytes, 5, [1], (field, value) => {
    if (field === 1) { if (entries.length >= 1000) throw new Error('迁移条目过多'); entries.push(entry(value)); }
    else if (field === 2) version = value; else if (field === 3) size = value; else if (field === 4) index = value; else id = value;
  });
  if (version < 1 || version > 2 || size < 1 || size > 100 || index >= size || !entries.length) throw new Error('迁移码版本或批次不受支持');
  return { batch: { id, size, index }, entries };
}

export function collectImport(values) {
  const pages = new Map(); const accounts = []; const skipped = []; let batch = null;
  const take = (entries) => { for (const item of entries) { if (item.account) accounts.push(item.account); else skipped.push({ label: item.label, reason: item.reason }); } };
  for (const encoded of new Set(values)) {
    const parsed = parseImport(encoded);
    if (!parsed.batch) { take(parsed.entries); continue; }
    batch ??= parsed.batch;
    if (parsed.batch.id !== batch.id || parsed.batch.size !== batch.size) throw new Error('这些二维码属于不同的迁移批次，请分开导入');
    if (pages.has(parsed.batch.index)) throw new Error('同一位置的迁移二维码内容不一致');
    pages.set(parsed.batch.index, parsed.entries);
  }
  const missing = [];
  for (let index = 0; index < (batch?.size ?? 0); index++) { if (pages.has(index)) take(pages.get(index)); else missing.push(index + 1); }
  if (accounts.length > 1000) throw new Error('一次最多导入 1000 个账号');
  return { accounts, skipped, missing };
}
