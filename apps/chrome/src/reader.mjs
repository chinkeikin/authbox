import { authenticateBackup, createBackup, inspectBackup, restoreBackup } from '../../../packages/protocol/src/backup.mjs';
import { validateBusinessEntity, validateVaultEntities, username, loginPassword } from '../../../packages/protocol/src/business.mjs';
import { base64url, canonical, fields, unbase64url, uuid, utf8 } from '../../../packages/protocol/src/encoding.mjs';
import { generateTotp } from '../../../packages/protocol/src/totp.mjs';
import { createVault, sealRecord } from '../../../packages/protocol/src/vault.mjs';
import { openQuick, sealQuick, validateQuick } from './quick.mjs';

const MAX_BYTES = 1024 * 1024;
const NO_IDLE_LOCK = 30 * 86400000;
const defaults = () => ({ version: 1, account: null, auth: null, backup: null, candidate: null, refreshUncertain: false,
  preferences: { idleMinutes: 5, theme: 'system' },
  sync: { status: 'none', lastSuccessAt: null, observedRevision: null, failures: 0, nextAttempt: 0 } });

export class ReaderError extends Error {
  constructor(code, message, status = 0) { super(message); this.code = code; this.status = status; }
}
const fail = (condition, code, message) => { if (!condition) throw new ReaderError(code, message); };
const totpKey = (value) => canonical([value.secret, value.algorithm, value.digits, value.period]);
export function apiOrigin(value) {
  const url = new URL(value);
  fail(url.protocol === 'https:' && url.origin === value && !url.username && !url.password,
    'invalid_origin', '服务地址必须是无路径的 HTTPS 地址');
  return value;
}

export function readerAuth(value, expectedUsername, now) {
  fields(value, ['user', 'device', 'session']); fields(value.user, ['id', 'username']); fields(value.device, ['id', 'role']);
  fields(value.session, ['accessToken', 'refreshToken', 'accessExpiresAt', 'refreshExpiresAt', 'absoluteExpiresAt']);
  uuid(value.user.id); uuid(value.device.id);
  fail(value.user.username === expectedUsername && value.device.role === 'reader', 'reader_required', '服务返回了非只读身份，请使用正确的账号服务');
  let sessionId;
  for (const [name, prefix] of [['accessToken', 'ab1a'], ['refreshToken', 'ab1r']]) {
    const parts = value.session[name]?.split('.') ?? [];
    fail(parts.length === 3 && parts[0] === prefix, 'invalid_session', '会话格式不正确');
    uuid(parts[1]); unbase64url(parts[2], 32);
    sessionId ??= parts[1]; fail(sessionId === parts[1], 'invalid_session', '会话身份不一致');
  }
  const s = value.session;
  fail([s.accessExpiresAt, s.refreshExpiresAt, s.absoluteExpiresAt].every((time) => Number.isSafeInteger(time) && time > now)
    && s.accessExpiresAt <= s.refreshExpiresAt && s.refreshExpiresAt <= s.absoluteExpiresAt, 'invalid_session', '会话期限不正确');
  return value;
}

export class ReaderController {
  constructor({ storage, request = (input, options) => fetch(input, options), now = Date.now, alarm = async () => {} }) {
    this.storage = storage; this.request = request; this.now = now; this.alarm = alarm;
    this.epoch = 0; this.opened = null; this.tail = Promise.resolve(); this.state = null;
  }
  async initialize() {
    if (this.state) return;
    const stored = (await this.storage.local.get('reader')).reader;
    fail(!stored || stored.version === 1, 'unsupported_state', '本机数据版本不受支持，请更新扩展');
    if (stored) {
      fields(stored, Object.keys(defaults()));
      const p = stored.preferences;
      fail([0, 1, 5, 15].includes(p.idleMinutes) && ['system', 'light', 'dark'].includes(p.theme),
        'invalid_state', '本机锁定设置损坏，请重新安装扩展或清除其数据');
      if (stored.account) { apiOrigin(stored.account.origin); username(stored.account.username); uuid(stored.account.userId); }
      if (stored.auth) {
        fail(Boolean(stored.account), 'invalid_state', '本机会话缺少账号身份');
        readerAuth(stored.auth, stored.account.username, 0);
        fail(stored.auth.user.id === stored.account.userId, 'invalid_state', '本机会话账号身份不一致');
      }
      for (const encoded of [stored.backup, stored.candidate].filter((value) => value !== null)) {
        fail(typeof encoded === 'string' && utf8(encoded).length <= MAX_BYTES, 'invalid_state', '本机加密缓存大小或身份不正确');
      }
    }
    this.state = stored ?? defaults();
  }
  async save(next) { await this.storage.local.set({ reader: next }); this.state = structuredClone(next); }
  dispatch(type, value = {}) {
    if (type === 'lock') this.invalidate();
    const run = async () => {
      await this.initialize();
      switch (type) {
        case 'status': return this.status();
        case 'login': return this.login(value);
        case 'google-capability': return this.googleCapability(value.origin);
        case 'google-start': return this.googleStart(value.origin);
        case 'google-complete': return this.googleComplete(value.origin);
        case 'google-cancel': await this.storage.session.remove('googleLogin'); return this.status();
        case 'unlock': return this.unlock(value);
        case 'quick-enable': return this.quickEnable(value);
        case 'quick-unlock': return this.unlock({ secret: value.secret });
        case 'quick-disable': await this.storage.local.remove('quick'); return this.status();
        case 'local-create': return this.localCreate(value);
        case 'local-add': return this.localAdd(value);
        case 'list': return this.list(value);
        case 'copy': return this.copy(value);
        case 'touch': return this.touch();
        case 'sync': return this.synchronize(Boolean(value.manual));
        case 'lock': await this.clearUnlock(); return this.status();
        case 'preferences': return this.preferences(value);
        case 'logout': return this.logout();
        case 'forget': return this.forget(value);
        default: throw new ReaderError('unsupported_action', '扩展只支持查看与拉取');
      }
    };
    const result = this.tail.then(run, run); this.tail = result.catch(() => {}); return result;
  }
  local() { return !this.state.account && Boolean(this.state.backup); }
  async owner() { return this.state.account?.userId ?? (this.state.backup ? (await inspectBackup(this.state.backup)).vaultId : null); }
  async localStore(vmk, header, records, existing, items) {
    fail(Array.isArray(items) && items.length >= 1 && items.length <= 1000, 'invalid_import', '没有可导入的账号');
    const revision = header.revision + 1; const seen = new Set(existing.map(totpKey)); const next = [...records];
    let order = existing.reduce((highest, payload) => Math.max(highest, payload.order + 1), 0);
    for (const item of items) {
      let payload; const metadata = { id: crypto.randomUUID(), type: 'account', revision };
      try {
        fields(item, ['issuer', 'account', 'secret', 'algorithm', 'digits', 'period']);
        payload = { schemaVersion: 1, issuer: item.issuer, name: '', account: item.account, secret: item.secret, algorithm: item.algorithm,
          digits: item.digits, period: item.period, groupId: null, tagIds: [], favorite: false, order, notes: '', deletedAt: null };
        validateBusinessEntity(metadata, payload);
      } catch { throw new ReaderError('invalid_import', '导入的账号不符合规则'); }
      if (seen.has(totpKey(payload))) continue;
      seen.add(totpKey(payload)); order++;
      next.push(await sealRecord(vmk, { vaultId: header.vaultId, id: metadata.id, type: 'account', revision, keyGeneration: header.keyGeneration }, payload));
    }
    const added = next.length - records.length;
    if (!added) return { encoded: null, added, skipped: items.length };
    next.sort((a, b) => (a.id < b.id ? -1 : 1));
    const encoded = await createBackup(vmk, { magic: 'AUTHBOX-BACKUP', version: 1, vaultId: header.vaultId, revision, keyGeneration: header.keyGeneration,
      createdAt: new Date(this.now()).toISOString(), appVersion: '0.1.0', wraps: header.wraps, entities: next });
    fail(utf8(encoded).length <= MAX_BYTES, 'response_size', '本机保险库超过大小限制');
    return { encoded, added, skipped: items.length - added };
  }
  async localCreate({ password, accounts }) {
    fail(!this.state.account && !this.state.auth && !this.state.backup && !this.state.candidate, 'local_unavailable', '本机已有数据，请先清除本机数据');
    fail(typeof password === 'string' && password.isWellFormed() && utf8(password).length >= 8 && utf8(password).length <= 1024, 'invalid_password', '本机密码至少需要 8 个字符');
    const created = await createVault(password); let result;
    try {
      result = await this.localStore(created.vmk, { vaultId: created.vaultId, keyGeneration: 1, wraps: created.wraps, revision: 0 }, [], [], accounts);
      await this.save({ ...this.state, backup: result.encoded, sync: { ...this.state.sync, status: 'local' } });
    } finally { created.vmk.fill(0); }
    return { ...await this.unlock({ password, cached: true }), added: result.added, skipped: result.skipped };
  }
  async localAdd({ accounts }) {
    fail(this.local(), 'local_unavailable', '已连接服务，请在手机上添加账号');
    const epoch = this.epoch; const { vault, unlock } = await this.open();
    const header = await inspectBackup(this.state.backup);
    const result = await this.localStore(vault.vmk, header, header.entities,
      vault.entities.filter((item) => item.metadata.type === 'account').map((item) => item.payload), accounts);
    if (result.encoded) {
      fail(epoch === this.epoch, 'locked', '保险库已锁定，请重新解锁');
      await this.save({ ...this.state, backup: result.encoded });
      unlock.digest = (await inspectBackup(result.encoded)).digest; await this.storage.session.set({ unlock });
      this.opened?.vmk.fill(0); this.opened = null;
    }
    return { ...await this.status(), added: result.added, skipped: result.skipped };
  }
  idleSpan() { return this.state.preferences.idleMinutes ? this.state.preferences.idleMinutes * 60000 : NO_IDLE_LOCK; }
  async quickState() {
    const value = (await this.storage.local.get('quick')).quick;
    if (!value) return null;
    try { validateQuick(value); fail(value.userId === await this.owner(), 'invalid_quick', '快捷解锁与当前账号不一致'); return value; }
    catch { await this.storage.local.remove('quick'); return null; }
  }
  async quickEnable({ credentialId, salt, secret }) {
    const { vault } = await this.open();
    const key = unbase64url(secret, 32);
    try { await this.storage.local.set({ quick: await sealQuick(vault.vmk, { userId: await this.owner(), credentialId, salt }, key) }); }
    finally { key.fill(0); }
    return this.status();
  }
  async quickOpen(encoded, secret) {
    const quick = await this.quickState(); fail(quick, 'quick_unavailable', '这台电脑还没有开启快捷解锁');
    const prf = unbase64url(secret, 32); let key;
    try { key = await openQuick(quick, prf); return await authenticateBackup(encoded, key); }
    finally { prf.fill(0); key?.fill(0); }
  }
  invalidate() { this.epoch++; this.opened?.vmk.fill(0); this.opened = null; }
  async clearUnlock() { this.invalidate(); await this.storage.session.remove('unlock'); await this.alarm(null); }
  async unlockState() {
    const value = (await this.storage.session.get('unlock')).unlock;
    if (!value) return null;
    try {
      fields(value, ['id', 'vmk', 'digest', 'expiresAt', 'lastSeenAt']); uuid(value.id);
      unbase64url(value.vmk, 32); unbase64url(value.digest, 32);
      fail(Number.isSafeInteger(value.expiresAt) && Number.isSafeInteger(value.lastSeenAt) && value.lastSeenAt > 0
        && value.expiresAt > value.lastSeenAt && value.expiresAt - value.lastSeenAt <= this.idleSpan(), 'invalid_unlock', '本机解锁状态不正确');
    } catch { await this.clearUnlock(); return null; }
    const now = this.now();
    if (now < value.lastSeenAt || now >= value.expiresAt
      || !this.state.backup || value.digest !== (await inspectBackup(this.state.backup)).digest) {
      await this.clearUnlock(); return null;
    }
    if (now - value.lastSeenAt >= 1000) { value.lastSeenAt = now; await this.storage.session.set({ unlock: value }); }
    return value;
  }
  async status() {
    const unlock = await this.unlockState();
    const google = await this.pendingGoogle();
    const backup = this.state.backup ? await inspectBackup(this.state.backup) : null;
    const candidate = this.state.candidate ? await inspectBackup(this.state.candidate) : null;
    const quick = await this.quickState();
    return { account: this.state.account, deviceId: this.state.auth?.device.id ?? null, local: this.local(),
      needsLogin: !this.local() && (!this.state.auth || this.state.refreshUncertain), googlePending: Boolean(google), unlocked: Boolean(unlock), unlockId: unlock?.id ?? null,
      expiresAt: unlock?.expiresAt ?? null, revision: backup?.revision ?? null, keyGeneration: backup?.keyGeneration ?? null,
      candidateRevision: candidate?.revision ?? null, hasCache: Boolean(backup), hasCandidate: Boolean(candidate),
      preferences: this.state.preferences, sync: this.state.sync,
      quick: quick ? { credentialId: quick.credentialId, salt: quick.salt } : null };
  }
  async network(path, body = null, token = null, origin = this.state.account?.origin) {
    fail(['/v1/auth/login', '/v1/auth/refresh', '/v1/auth/logout', '/v1/vault/head', '/v1/vault/snapshot',
      '/v1/auth/google/status', '/v1/auth/google/start', '/v1/auth/google/complete'].includes(path.split('?')[0]),
      'forbidden_route', '扩展不允许调用管理接口');
    fail(origin, 'login_required', '请先登录'); apiOrigin(origin);
    let response;
    try {
      response = await this.request(origin + path, { method: body ? 'POST' : 'GET', redirect: 'error', cache: 'no-store', credentials: 'omit',
        headers: { Accept: 'application/json', ...(body ? { 'Content-Type': 'application/json' } : {}), ...(token ? { Authorization: `Bearer ${token}` } : {}) },
        body: body ? canonical(body) : undefined, signal: AbortSignal.timeout(30000) });
    } catch { throw new ReaderError('network', '网络不可用，已验证的加密缓存仍可离线解锁'); }
    const reader = response.body?.getReader(); const chunks = []; let length = 0;
    try {
      if (reader) while (true) {
        const item = await reader.read(); if (item.done) break;
        length += item.value.length; fail(length <= MAX_BYTES, 'response_size', '服务响应超过大小限制，原缓存已保留'); chunks.push(item.value);
      }
    } catch (error) {
      if (error instanceof ReaderError) throw error;
      throw new ReaderError('network', '网络读取中断，原加密缓存已保留');
    } finally { await reader?.cancel().catch(() => {}); }
    const bytes = new Uint8Array(length); let offset = 0;
    for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.length; }
    const text = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
    if (!response.ok) {
      let code; try { code = JSON.parse(text).error; } catch {}
      if (!/^[a-z_]{1,64}$/.test(code ?? '')) code = 'request_failed';
      throw new ReaderError(code, response.status === 401 ? '登录已失效，请重新登录；离线缓存已保留'
        : response.status === 403 ? '服务拒绝访问，请确认设备授权和服务配置'
          : response.status === 429 ? '请求过于频繁，请稍后重试' : '服务暂时无法完成请求，原缓存已保留', response.status);
    }
    return text;
  }

  async pendingGoogle() {
    const flow = (await this.storage.session.get('googleLogin')).googleLogin;
    if (!flow) return null;
    if (flow.expiresAt > this.now() && flow.createdAt <= this.now()) return flow;
    await this.storage.session.remove('googleLogin');
    return null;
  }

  async googleCapability(origin) {
    if (this.local()) return false;
    try {
      const result = JSON.parse(await this.network('/v1/auth/google/status', null, null, origin));
      return result.enabled === true;
    } catch { return false; }
  }

  async googleStart(origin) {
    fail(!this.local(), 'local_unavailable', '本机已有独立导入的数据，请先清除本机数据');
    fail(!this.state.auth || this.state.refreshUncertain, 'already_logged_in', '已登录，请先退出当前会话');
    fail(!this.state.account || this.state.account.origin === origin, 'account_switch', '更换服务前，请先清除本机数据');
    const result = JSON.parse(await this.network('/v1/auth/google/start', { deviceName: 'AuthBox Chrome', publicKey: null }, null, origin));
    fields(result, ['flowId', 'clientProof', 'expiresAt', 'launchUrl']);
    uuid(result.flowId);
    unbase64url(result.clientProof, 32);
    const launch = new URL(result.launchUrl);
    fail(launch.origin === origin && !launch.username && !launch.password && !launch.hash
      && launch.pathname === '/v1/auth/google/authorize' && launch.searchParams.size === 1,
    'invalid_google_flow', 'Google 授权地址不正确');
    unbase64url(launch.searchParams.get('launch'), 32);
    const createdAt = this.now();
    fail(Number.isSafeInteger(result.expiresAt) && result.expiresAt > createdAt && result.expiresAt <= createdAt + 660000,
      'invalid_google_flow', 'Google 授权有效期不正确');
    await this.storage.session.set({ googleLogin: { origin, flowId: result.flowId, clientProof: result.clientProof, createdAt, expiresAt: result.expiresAt } });
    return { launchUrl: launch.href };
  }

  async googleComplete(origin) {
    const flow = await this.pendingGoogle();
    fail(flow && flow.origin === origin, 'invalid_google_flow', '请重新发起 Google 登录');
    fail(!this.state.auth || this.state.refreshUncertain, 'already_logged_in', '已登录，请先退出当前会话');
    let result;
    try {
      result = JSON.parse(await this.network('/v1/auth/google/complete', { flowId: flow.flowId, clientProof: flow.clientProof }, null, origin));
    } catch (error) {
      if (error.status === 401) {
        await this.storage.session.remove('googleLogin');
        const messages = { google_not_linked: '这个 Google 账号还没有创建 AuthBox，请先在手机上完成首次设置', google_authorization_failed: 'Google 授权未完成，请重试' };
        throw new ReaderError(error.code, messages[error.code] ?? 'Google 授权已失效，请重试', 401);
      }
      throw error;
    }
    if (result.status === 'pending') return { pending: true };
    await this.storage.session.remove('googleLogin');
    const user = result.user?.username;
    username(user);
    const auth = readerAuth(result, user, this.now());
    const owner = this.state.account;
    if (owner && (owner.origin !== origin || owner.username !== user || owner.userId !== auth.user.id)) {
      await this.network('/v1/auth/logout', {}, auth.session.accessToken, origin).catch(() => {});
      throw new ReaderError('account_switch', '所选 Google 账号与本机缓存不匹配，请使用原账号');
    }
    await this.acceptLogin(origin, auth);
    return { pending: false };
  }

  async acceptLogin(origin, auth) {
    await this.clearUnlock();
    await this.storage.session.remove('googleLogin');
    await this.save({ ...this.state, account: { origin, username: auth.user.username, userId: auth.user.id }, auth, refreshUncertain: false,
      sync: { ...this.state.sync, status: 'ready', failures: 0, nextAttempt: 0 } });
    return this.status();
  }
  async login({ origin, user, password }) {
    apiOrigin(origin); username(user); loginPassword(password);
    fail(!this.local(), 'local_unavailable', '本机已有独立导入的数据，请先清除本机数据');
    const owner = this.state.account;
    fail(!owner || (owner.origin === origin && owner.username === user), 'account_switch', '更换账号或服务前，请先清除本机数据');
    const epoch = this.epoch;
    const prior = structuredClone(this.state);
    this.state.account = { origin, username: user, userId: owner?.userId ?? null };
    try {
      const auth = readerAuth(JSON.parse(await this.network('/v1/auth/login', { username: user, password, deviceName: 'AuthBox Chrome', publicKey: null })), user, this.now());
      fail(epoch === this.epoch, 'cancelled', '界面已锁定，请重新登录');
      fail(!owner?.userId || owner.userId === auth.user.id, 'account_identity', '账号身份已变化，请先清除旧的本机数据');
      return await this.acceptLogin(origin, auth);
    } catch (error) { this.state = prior; throw error; }
  }
  async access() {
    fail(this.state.auth && !this.state.refreshUncertain, 'login_required', '请重新登录；加密缓存仍可离线使用');
    const auth = this.state.auth;
    if (auth.session.accessExpiresAt > this.now() + 30000) return auth.session.accessToken;
    await this.save({ ...this.state, refreshUncertain: true });
    try {
      const next = readerAuth(JSON.parse(await this.network('/v1/auth/refresh', { refreshToken: auth.session.refreshToken })), this.state.account.username, this.now());
      fail(next.user.id === auth.user.id && next.device.id === auth.device.id, 'invalid_session', '刷新身份不一致');
      await this.save({ ...this.state, auth: next, refreshUncertain: false }); return next.session.accessToken;
    } catch {
      await this.clearUnlock(); throw new ReaderError('refresh_uncertain', '会话刷新未确认，请重新登录；不会重复使用旧刷新令牌');
    }
  }
  async checkRemote(header) {
    const old = this.state.backup ? await inspectBackup(this.state.backup) : null;
    const pending = this.state.candidate ? await inspectBackup(this.state.candidate) : null;
    for (const prior of [old, pending].filter(Boolean)) {
      fail(prior.vaultId === header.vaultId && header.revision >= prior.revision && header.keyGeneration >= prior.keyGeneration
        && (header.revision !== prior.revision || header.digest === prior.digest), 'snapshot_regression', '云端版本回退或身份变化，原缓存已保留');
    }
  }
  async synchronize(manual) {
    const now = this.now();
    if (this.local() || (!manual && now < this.state.sync.nextAttempt)) return this.status();
    const epoch = this.epoch;
    try {
      const token = await this.access();
      const head = JSON.parse(await this.network('/v1/vault/head', null, token)); fields(head, ['vaultId', 'revision', 'keyGeneration']); uuid(head.vaultId);
      fail(Number.isSafeInteger(head.revision) && head.revision > 0 && Number.isSafeInteger(head.keyGeneration) && head.keyGeneration > 0,
        'invalid_head', '云端版本格式不正确');
      const current = this.state.candidate ?? this.state.backup;
      const prior = current ? await inspectBackup(current) : null;
      if (prior) fail(prior.vaultId === head.vaultId && head.revision >= prior.revision && head.keyGeneration >= prior.keyGeneration
        && (head.revision !== prior.revision || head.keyGeneration === prior.keyGeneration), 'snapshot_regression', '云端版本回退或身份变化，原缓存已保留');
      if (!prior || prior.revision !== head.revision) {
        const encoded = await this.network(`/v1/vault/snapshot?revision=${head.revision}`, null, await this.access());
        const header = await inspectBackup(encoded); await this.checkRemote(header);
        fail(header.vaultId === head.vaultId && header.revision === head.revision && header.keyGeneration === head.keyGeneration,
          'invalid_snapshot', '快照与云端版本不一致，原缓存已保留');
        const unlock = epoch === this.epoch ? await this.unlockState() : null;
        const old = this.state.backup ? await inspectBackup(this.state.backup) : null;
        if (unlock && old.keyGeneration === header.keyGeneration) {
          const key = unbase64url(unlock.vmk, 32);
          let opened;
          try { opened = await authenticateBackup(encoded, key); validateVaultEntities(opened.entities); }
          catch (error) { opened?.vmk.fill(0); throw error; }
          finally { key.fill(0); }
          try {
            if (epoch === this.epoch && this.now() < unlock.expiresAt) {
              await this.save({ ...this.state, backup: encoded, candidate: null });
              unlock.digest = header.digest; await this.storage.session.set({ unlock });
              if (epoch !== this.epoch) await this.clearUnlock();
              else { this.opened?.vmk.fill(0); this.opened = { ...opened, digest: header.digest, unlockId: unlock.id }; opened = null; }
            } else await this.save({ ...this.state, candidate: encoded });
          } finally { opened?.vmk.fill(0); }
        } else {
          if (unlock && old.keyGeneration !== header.keyGeneration) await this.clearUnlock();
          await this.save({ ...this.state, candidate: encoded });
        }
      }
      await this.save({ ...this.state, sync: { status: this.state.candidate ? 'unlock_required' : 'current', lastSuccessAt: this.now(),
        observedRevision: head.revision, failures: 0, nextAttempt: this.now() + 60000 } });
      return this.status();
    } catch (error) {
      const authFailure = error.status === 401 || error.status === 403 || error.code === 'refresh_uncertain';
      if (authFailure) { await this.clearUnlock(); await this.save({ ...this.state, refreshUncertain: true }); }
      const retry = error.code === 'network' || error.status >= 500 || [408, 429].includes(error.status);
      const failures = Math.min(this.state.sync.failures + 1, 8);
      await this.save({ ...this.state, sync: { ...this.state.sync, status: authFailure ? 'login_required' : retry ? 'offline' : 'invalid', failures,
        nextAttempt: retry ? this.now() + Math.min(300000, 5000 * 2 ** (failures - 1)) + Math.floor(Math.random() * 1000) : Number.MAX_SAFE_INTEGER } });
      throw error;
    }
  }
  async unlock({ password, cached = false, secret = null }) {
    const encoded = cached ? this.state.backup : this.state.candidate ?? this.state.backup;
    fail(encoded, 'no_cache', '请先登录并拉取保险库');
    const epoch = this.epoch; let opened;
    try {
      opened = secret === null ? await restoreBackup(encoded, { purpose: 'password', secret: password }) : await this.quickOpen(encoded, secret);
      validateVaultEntities(opened.entities);
      fail(epoch === this.epoch, 'cancelled', '界面已锁定，请重新解锁');
      const header = await inspectBackup(encoded);
      const now = this.now();
      const value = { id: crypto.randomUUID(), vmk: base64url(opened.vmk), digest: header.digest,
        expiresAt: now + this.idleSpan(), lastSeenAt: now };
      if (!cached) await this.save({ ...this.state, backup: encoded, candidate: null,
        sync: { ...this.state.sync, status: this.state.sync.status === 'unlock_required' ? 'current' : this.state.sync.status } });
      await this.storage.session.set({ unlock: value });
      if (epoch !== this.epoch) { await this.clearUnlock(); throw new ReaderError('cancelled', '界面已锁定，请重新解锁'); }
      this.opened?.vmk.fill(0); this.opened = { ...opened, digest: header.digest, unlockId: value.id }; opened = null;
      await this.alarm(value.expiresAt); return this.status();
    } catch (error) {
      if (error instanceof ReaderError) throw error;
      throw new ReaderError('unlock_failed', secret === null ? '解锁失败：密码不正确或密文损坏，原缓存已保留' : '快捷解锁失败，请输入主密码');
    } finally { opened?.vmk.fill(0); }
  }
  async open() {
    const value = await this.unlockState(); fail(value, 'locked', '保险库已锁定，请重新解锁');
    if (!this.opened || this.opened.digest !== value.digest || this.opened.unlockId !== value.id) {
      const key = unbase64url(value.vmk, 32);
      try {
        const epoch = this.epoch;
        const opened = await authenticateBackup(this.state.backup, key);
        try {
          validateVaultEntities(opened.entities);
          fail(epoch === this.epoch, 'locked', '保险库已锁定');
          this.opened = { ...opened, digest: value.digest, unlockId: value.id };
        } catch (error) { opened.vmk.fill(0); throw error; }
      } finally { key.fill(0); }
    }
    return { vault: this.opened, unlock: value };
  }
  async list({ query = '', group = 'all', tag = 'all', favorites = null, limit = 50 } = {}) {
    fail(typeof query === 'string' && query.length <= 1024 && typeof group === 'string' && typeof tag === 'string'
      && (favorites === null || typeof favorites === 'boolean') && Number.isSafeInteger(limit) && limit >= 1 && limit <= 10000, 'invalid_filter', '筛选条件不正确');
    const epoch = this.epoch; const { vault, unlock } = await this.open();
    const groups = vault.entities.filter((item) => item.metadata.type === 'group').sort((a, b) => a.payload.order - b.payload.order || a.metadata.id.localeCompare(b.metadata.id));
    const tags = vault.entities.filter((item) => item.metadata.type === 'tag').sort((a, b) => a.payload.name.localeCompare(b.payload.name));
    const groupNames = new Map(groups.map((item) => [item.metadata.id, item.payload.name]));
    const tagNames = new Map(tags.map((item) => [item.metadata.id, item.payload.name]));
    const defaultFavorites = vault.entities.find((item) => item.metadata.type === 'settings')?.payload.defaultView === 'favorites';
    const onlyFavorites = favorites ?? defaultFavorites;
    const normalized = query.trim().toLocaleLowerCase();
    const accounts = vault.entities.filter(({ metadata, payload: p }) => metadata.type === 'account' && p.deletedAt === null
      && (!onlyFavorites || p.favorite) && (group === 'all' || (group === 'none' ? p.groupId === null : p.groupId === group))
      && (tag === 'all' || p.tagIds.includes(tag))
      && (!normalized || [p.issuer, p.name, p.account, p.notes, ...p.tagIds.map((id) => tagNames.get(id))].join('\n').toLocaleLowerCase().includes(normalized)))
      .sort((a, b) => a.payload.order - b.payload.order || a.metadata.id.localeCompare(b.metadata.id));
    const timestamp = this.now();
    const rows = accounts.slice(0, limit).map(({ metadata, payload: p }) => ({ id: metadata.id, title: p.name || p.issuer || p.account,
      issuer: p.issuer, account: p.account, favorite: p.favorite, group: groupNames.get(p.groupId) ?? '未分组',
      tags: p.tagIds.map((id) => tagNames.get(id)), ...generateTotp(p, timestamp), period: p.period }));
    fail(epoch === this.epoch && this.now() < unlock.expiresAt, 'locked', '保险库已锁定');
    return { rows, total: accounts.length, groups: groups.map((item) => ({ id: item.metadata.id, name: item.payload.name })),
      tags: tags.map((item) => ({ id: item.metadata.id, name: item.payload.name })), favorites: onlyFavorites,
      unlockId: unlock.id, expiresAt: unlock.expiresAt, timestamp };
  }
  async copy({ id }) {
    uuid(id); const epoch = this.epoch; const { vault, unlock } = await this.open();
    const account = vault.entities.find((item) => item.metadata.type === 'account' && item.metadata.id === id && item.payload.deletedAt === null);
    fail(account && epoch === this.epoch, 'missing_account', '条目已不可用，请刷新列表');
    const code = generateTotp(account.payload, this.now());
    fail(this.now() < unlock.expiresAt, 'locked', '保险库已锁定');
    return { ...code, unlockId: unlock.id, expiresAt: unlock.expiresAt };
  }
  async touch() {
    const unlock = await this.unlockState();
    if (unlock) {
      const now = this.now();
      unlock.lastSeenAt = now; unlock.expiresAt = now + this.idleSpan();
      await this.storage.session.set({ unlock }); await this.alarm(unlock.expiresAt);
    }
    return this.status();
  }
  async preferences(value) {
    fields(value, ['idleMinutes', 'theme']);
    fail([0, 1, 5, 15].includes(value.idleMinutes)
      && ['system', 'light', 'dark'].includes(value.theme), 'invalid_preferences', '本机设置不正确');
    await this.clearUnlock(); await this.save({ ...this.state, preferences: value }); return this.status();
  }
  async logout() {
    await this.clearUnlock(); let confirmed = false;
    await this.storage.session.remove('googleLogin');
    try { if (this.state.auth && !this.state.refreshUncertain) { await this.network('/v1/auth/logout', {}, await this.access()); confirmed = true; } } catch {}
    await this.save({ ...this.state, auth: null, refreshUncertain: false, sync: { ...this.state.sync, status: 'signed_out' } });
    return { ...await this.status(), logoutConfirmed: confirmed };
  }
  async forget({ confirmed }) {
    fail(confirmed === true, 'confirmation', '请确认清除本机缓存与登录状态');
    await this.logout(); await this.storage.local.remove('reader'); await this.storage.local.remove('quick'); this.state = defaults(); return this.status();
  }
}
