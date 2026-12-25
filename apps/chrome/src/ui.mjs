import { base64url, unbase64url } from '../../../packages/protocol/src/encoding.mjs';

const root = document.querySelector('#app');
const popup = new URL(location.href).searchParams.has('popup');
const hello = new URL(location.href).searchParams.get('hello'); let helloStarted = false;
const element = (tag, text, className) => {
  const node = document.createElement(tag); if (text !== undefined) node.textContent = text; if (className) node.className = className; return node;
};
const button = (text, action, className = 'secondary') => {
  const node = element('button', text, className); node.type = 'button'; node.addEventListener('click', action); return node;
};
const field = (label, type, name) => {
  const wrapper = element('label', undefined, 'field'); wrapper.append(element('span', label));
  const input = element('input'); input.type = type; input.name = name; input.id = name; input.required = true;
  input.autocomplete = type === 'password' ? 'off' : 'username'; wrapper.append(input); return { wrapper, input };
};
const icon = (path) => {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg'); svg.setAttribute('viewBox', '0 0 24 24'); svg.setAttribute('aria-hidden', 'true');
  const shape = document.createElementNS('http://www.w3.org/2000/svg', 'path'); shape.setAttribute('d', path); svg.append(shape); return svg;
};
const iconButton = (label, path, action) => {
  const node = button(undefined, action, 'icon'); node.title = label; node.setAttribute('aria-label', label); node.append(icon(path)); return node;
};
let status = null; let busy = false; let verifying = false; let epoch = 0; let active = false; let port; let rendering = false; let nextSync = 0; let lastTouch = 0;
let googleEnabled = false;
let filters = { query: '', group: 'all', tag: 'all', favorites: null, limit: 50 }; let listingId = null; let selectionKey = '';
const call = async (type, value) => {
  const response = await chrome.runtime.sendMessage({ type, value });
  if (!response?.ok) { const error = new Error(response?.message ?? '扩展暂不可用，请重新打开'); error.code = response?.code; throw error; }
  return response.value;
};
const banner = element('p', '', 'notice'); banner.setAttribute('role', 'status'); banner.id = 'notice';
const announce = (text = '', bad = false) => { banner.textContent = text; banner.classList.toggle('error', bad); };
const heading = element('header');
const brand = element('div', undefined, 'brand'); brand.append(element('span', 'A', 'mark'), element('h1', 'AuthBox'), element('span', '只读', 'badge'));
const actions = element('div', undefined, 'actions');
const expand = iconButton('完整窗口', 'M14 4h6v6 M20 4l-9 9 M18 14v6H4V6h6', () => chrome.runtime.openOptionsPage()); expand.id = 'expand';
const openSettings = iconButton('本机设置', 'M4 7h10 M18 7h2 M4 17h2 M10 17h10 M16 5v4 M8 15v4', () => { settings.open = true; settings.scrollIntoView({ block: 'start' }); });
const lock = iconButton('锁定', 'M6 11h12v9H6z M8 11V8a4 4 0 0 1 8 0v3', () => { hide(); call('lock').then(() => announce('已锁定保险库'), () => announce('正在锁定，请重新打开窗口', true)).finally(refresh); }); lock.id = 'lock';
actions.append(lock, openSettings, expand); heading.append(brand, actions);
const identity = element('p', '', 'identity'); identity.id = 'identity';
const syncBar = element('div', undefined, 'sync-bar');
const syncText = element('span'); syncText.id = 'sync-status';
const syncButton = iconButton('刷新同步', 'M20 11a8 8 0 1 0-2.3 5.7 M20 4v7h-7', () => synchronize(true)); syncButton.id = 'sync'; syncBar.append(syncText, syncButton);
const loginForm = element('form', undefined, 'panel'); loginForm.id = 'login-form';
const accountField = field('平台账号', 'text', 'username'); accountField.input.pattern = '[a-z][a-z0-9_]{2,31}'; accountField.input.maxLength = 32;
const loginField = field('平台登录密码', 'password', 'login-password'); loginField.input.maxLength = 256;
const loginButton = element('button', '登录只读设备', 'primary'); loginButton.type = 'submit';
const googleStart = button('使用 Google 登录', () => run(async () => {
  const { launchUrl } = await call('google-start');
  await chrome.tabs.create({ url: launchUrl });
}, '请在浏览器标签页完成授权，再回到 AuthBox。'), 'primary');
googleStart.id = 'google-start'; googleStart.hidden = true;
const googleComplete = button('检查 Google 授权结果', () => run(async () => {
  const { pending } = await call('google-complete');
  if (pending) { announce('Google 授权仍在等待，请在浏览器标签页完成授权。'); return; }
  await synchronize(true, true);
  announce('Google 登录成功，请解锁保险库。');
}));
googleComplete.id = 'google-complete'; googleComplete.hidden = true;
const googleCancel = button('取消 Google 登录', () => run(() => call('google-cancel')), 'quiet');
googleCancel.id = 'google-cancel'; googleCancel.hidden = true;
const passwordLogin = element('details'); passwordLogin.id = 'password-login';
passwordLogin.append(element('summary', '使用平台账号和密码登录'), accountField.wrapper, loginField.wrapper, loginButton);
loginForm.append(element('h2', '登录 AuthBox'), element('p', '使用和手机相同的 Google 账号登录，下一步输入主密码。', 'muted'),
  googleStart, googleComplete, googleCancel, passwordLogin);
loginForm.addEventListener('submit', (event) => {
  event.preventDefault(); const user = accountField.input.value; let password = loginField.input.value; loginField.input.value = '';
  run(async () => { await call('login', { origin: AUTHBOX_API_ORIGIN, user, password }); password = ''; await synchronize(true, true); }, '登录成功，请解锁保险库');
});
const unlockForm = element('form', undefined, 'panel'); unlockForm.id = 'unlock-form';
const vaultField = field('主密码', 'password', 'vault-password'); vaultField.input.maxLength = 1024;
const cached = element('input'); cached.type = 'checkbox'; cached.id = 'cached';
const cachedLabel = element('label', undefined, 'check'); cachedLabel.append(cached, element('span', '使用已验证的离线缓存'));
const candidateText = element('p', '', 'muted'); candidateText.id = 'candidate';
const unlockButton = element('button', '解锁', 'primary'); unlockButton.type = 'submit';
const prf = (credential) => credential.getClientExtensionResults().prf;
async function helloSecret(quick) {
  const credential = await navigator.credentials.get({ publicKey: { challenge: crypto.getRandomValues(new Uint8Array(32)), timeout: 60000, userVerification: 'required',
    allowCredentials: [{ type: 'public-key', id: unbase64url(quick.credentialId, 1, 1023), transports: ['internal'] }],
    extensions: { prf: { eval: { first: unbase64url(quick.salt, 32) } } } } });
  const first = prf(credential)?.results?.first;
  if (!first) throw new Error('这台电脑的 Windows Hello 不支持密钥派生，无法快捷解锁');
  return base64url(new Uint8Array(first));
}
async function verified(operation) {
  verifying = true;
  try { return await operation(); }
  catch (error) { throw error.name === 'NotAllowedError' ? new Error('Windows Hello 验证未完成') : error; }
  finally { verifying = false; visibility(); }
}
const quickUnlock = button('使用 Windows Hello 解锁', () => {
  if (popup) {
    chrome.windows.getCurrent().then((current) => chrome.windows.create({ url: chrome.runtime.getURL(`index.html?hello=${current.id}`), type: 'popup', width: 420, height: 560 }))
      .then(() => window.close(), () => announce('无法打开验证窗口，请使用完整窗口', true));
    return;
  }
  run(async () => {
    try { await call('quick-unlock', { secret: await verified(() => helloSecret(status.quick)) }); filters.limit = 50; }
    catch (error) { if (!(Number(hello) > 0)) throw error; await chrome.storage.session.set({ quickDismissed: error.message }); }
    if (Number(hello) > 0) call('return-popup', { windowId: Number(hello) }).catch(() => {});
  }, '保险库已解锁');
}, 'primary'); quickUnlock.id = 'quick-unlock';
const divider = element('p', '或输入主密码', 'divider');
async function autoHello() {
  const { quickDismissed } = await chrome.storage.session.get('quickDismissed');
  if (hello || !quickDismissed) { if (popup || hello || document.hasFocus()) quickUnlock.click(); return; }
  if (typeof quickDismissed === 'string') { announce(quickDismissed, true); await chrome.storage.session.set({ quickDismissed: true }); }
}
unlockForm.append(element('h2', '解锁保险库'), candidateText, quickUnlock, divider, vaultField.wrapper, cachedLabel, unlockButton);
unlockForm.addEventListener('submit', (event) => {
  event.preventDefault(); let password = vaultField.input.value; vaultField.input.value = '';
  run(async () => { const result = await call('unlock', { password, cached: cached.checked }); password = ''; filters.limit = 50; return result; }, '保险库已解锁');
});
const sleeping = element('p', '窗口未激活，验证码已隐藏。', 'panel'); sleeping.id = 'sleeping';
const vault = element('section'); vault.id = 'vault';
const controls = element('div', undefined, 'controls');
const searchBox = element('div', undefined, 'search'); searchBox.append(icon('M11 4a7 7 0 1 0 0 14a7 7 0 0 0 0-14z M20 20l-4-4'));
const search = element('input'); search.type = 'search'; search.id = 'search'; search.placeholder = '搜索账号、备注或标签'; search.setAttribute('aria-label', '搜索账号'); search.maxLength = 1024; search.autocomplete = 'off';
const favorite = button('收藏', () => { filters.favorites = true; filters.limit = 50; refresh(); }); favorite.id = 'favorites';
const all = button('全部', () => { filters.favorites = false; filters.limit = 50; refresh(); }); all.id = 'all';
const group = element('select'); group.id = 'group'; group.setAttribute('aria-label', '分组筛选');
const tag = element('select'); tag.id = 'tag'; tag.setAttribute('aria-label', '标签筛选');
searchBox.append(search); controls.append(all, favorite, group, tag);
const count = element('p', '', 'muted'); count.id = 'count';
const accounts = element('div', undefined, 'accounts'); accounts.id = 'accounts';
const more = button('显示更多', () => { filters.limit = Math.min(10000, filters.limit + 50); refresh(); }); more.id = 'more'; more.hidden = true;
vault.append(searchBox, controls, accounts, more, count);
search.addEventListener('input', () => { filters.query = search.value; filters.limit = 50; refresh(); });
group.addEventListener('change', () => { filters.group = group.value; filters.limit = 50; refresh(); });
tag.addEventListener('change', () => { filters.tag = tag.value; filters.limit = 50; refresh(); });
const settings = element('details', undefined, 'settings'); settings.id = 'settings'; settings.append(element('summary', '本机设置与登录状态'));
function selectSetting(label, id, choices) {
  const wrapper = element('label', undefined, 'field'); const select = element('select'); select.id = id;
  for (const [value, name] of choices) { const option = element('option', name); option.value = String(value); select.append(option); }
  wrapper.append(element('span', label), select); settings.append(wrapper); return select;
}
const idle = selectSetting('闲置后锁定', 'idle', [[0, '不按闲置锁定（仅电脑锁屏时）'], [1, '1 分钟'], [5, '5 分钟'], [15, '15 分钟']]);
const theme = selectSetting('外观', 'theme', [['system', '跟随系统'], ['light', '浅色'], ['dark', '深色']]);
const apply = button('保存本机设置并锁定', () => run(() => call('preferences', { idleMinutes: Number(idle.value), theme: theme.value }), '本机设置已保存，保险库已锁定')); apply.id = 'apply-settings';
const quickToggle = button('', () => {
  if (status.quick) { run(() => call('quick-disable'), '已关闭 Windows Hello 快捷解锁'); return; }
  if (popup) { chrome.runtime.openOptionsPage(); return; }
  run(async () => {
    const salt = crypto.getRandomValues(new Uint8Array(32));
    const value = await verified(async () => {
      const credential = await navigator.credentials.create({ publicKey: { rp: { name: 'AuthBox' }, challenge: crypto.getRandomValues(new Uint8Array(32)), timeout: 60000,
        user: { id: crypto.getRandomValues(new Uint8Array(16)), name: status.account.username, displayName: 'AuthBox 快捷解锁' },
        pubKeyCredParams: [{ type: 'public-key', alg: -7 }, { type: 'public-key', alg: -257 }],
        authenticatorSelection: { authenticatorAttachment: 'platform', userVerification: 'required', residentKey: 'discouraged' },
        extensions: { prf: { eval: { first: salt } } } } });
      const quick = { credentialId: base64url(new Uint8Array(credential.rawId)), salt: base64url(salt) };
      const first = prf(credential)?.results?.first;
      if (first) return { ...quick, secret: base64url(new Uint8Array(first)) };
      if (!prf(credential)?.enabled) throw new Error('这台电脑的 Windows Hello 不支持密钥派生，无法开启快捷解锁');
      return { ...quick, secret: await helloSecret(quick) };
    });
    await call('quick-enable', value);
  }, '已开启 Windows Hello 快捷解锁');
}); quickToggle.id = 'quick-toggle';
const device = element('p', '', 'muted'); device.id = 'device';
const logout = button('退出登录', () => run(async () => {
  hide(); const result = await call('logout'); announce(result.logoutConfirmed ? '已退出登录，保留加密缓存' : '本机会话已清除，云端注销未确认；可在手机撤销该设备'); return result;
})); logout.id = 'logout';
const forget = button('清除本机数据', () => confirmation.showModal(), 'danger'); forget.id = 'forget';
settings.append(apply, quickToggle, element('p', '电脑锁屏时总会锁定，重启浏览器后需要重新解锁。快捷解锁使用 Windows Hello 的 PIN、指纹或人脸，主密码始终可用。', 'muted'),
  device, logout, forget, element('p', '设置只影响这台浏览器。账号、分组、标签和收藏由手机管理；卸载扩展会删除本机缓存。', 'muted'));
const source = element('a', '源码与许可'); source.href = 'https://github.com/chinkeikin/authbox'; source.target = '_blank'; source.rel = 'noopener noreferrer'; settings.append(source);
const confirmation = element('dialog'); confirmation.id = 'forget-dialog';
const confirmed = element('input'); confirmed.type = 'checkbox'; confirmed.id = 'forget-confirmed';
const confirmationLabel = element('label', undefined, 'check'); confirmationLabel.append(confirmed, element('span', '确认清除登录状态和本机加密缓存'));
const confirmForget = button('确认清除', () => { if (confirmed.checked) { confirmation.close(); hide(); run(() => call('forget', { confirmed: true }), '本机数据已清除'); } }, 'danger'); confirmForget.disabled = true;
confirmed.addEventListener('change', () => { confirmForget.disabled = !confirmed.checked; });
confirmation.append(element('h2', '清除本机数据'), element('p', '云端保险库不会被修改。重新取码需要登录并下载，或使用其他已有设备。'), confirmationLabel, confirmForget, button('取消', () => confirmation.close()));
confirmation.addEventListener('close', () => { confirmed.checked = false; confirmForget.disabled = true; });
syncBar.prepend(identity);
const loading = element('p', '正在打开保险库…', 'empty');
for (const node of [lock, loginForm, unlockForm, sleeping, vault, syncBar, settings]) node.hidden = true;
root.replaceChildren(heading, banner, loading, loginForm, unlockForm, sleeping, vault, syncBar, settings, confirmation);
if (popup) document.body.classList.add('popup');

function hide() {
  epoch++; listingId = null; selectionKey = ''; accounts.replaceChildren(); vault.hidden = true;
  loginField.input.value = ''; vaultField.input.value = ''; search.value = ''; filters.query = '';
}
function setBusy(value) {
  busy = value; root.setAttribute('aria-busy', String(value));
  for (const node of [loginButton, googleStart, googleComplete, googleCancel, unlockButton, quickUnlock, quickToggle, syncButton, apply, logout, forget]) node.disabled = value;
}
async function run(operation, success = '') {
  if (busy) return; setBusy(true); announce();
  try { await operation(); if (success) announce(success); }
  catch (error) { announce(error.message, true); }
  finally { setBusy(false); await refresh(); }
}
async function synchronize(manual, nested = false) {
  const action = async () => { nextSync = Date.now() + 60000; return call('sync', { manual }); };
  if (nested) return action();
  await run(action, manual ? '已检查云端版本' : '');
}
function renderStatus(value) {
  status = value; loading.hidden = true; syncBar.hidden = settings.hidden = false;
  identity.textContent = value.account?.username ?? '未登录'; identity.title = AUTHBOX_API_ORIGIN;
  if (!helloStarted) { helloStarted = true; if (value.quick && !value.unlocked) setTimeout(autoHello); }
  quickUnlock.hidden = divider.hidden = !value.quick; unlockButton.classList.toggle('primary', !value.quick);
  quickToggle.hidden = !window.PublicKeyCredential || !(value.quick || value.unlocked);
  quickToggle.textContent = value.quick ? '关闭 Windows Hello 快捷解锁' : '开启 Windows Hello 快捷解锁';
  accountField.input.readOnly = Boolean(value.account); if (value.account) accountField.input.value = value.account.username;
  loginForm.hidden = !value.needsLogin; unlockForm.hidden = value.unlocked || (!value.hasCache && !value.hasCandidate);
  googleStart.hidden = !googleEnabled || value.googlePending;
  googleComplete.hidden = googleCancel.hidden = !value.googlePending;
  cachedLabel.hidden = !(value.hasCache && value.hasCandidate);
  candidateText.textContent = value.hasCandidate ? `云端版本 ${value.candidateRevision} 待解锁验证；原离线缓存已保留。` : `已验证的离线版本 ${value.revision}，无需手机在线。`;
  syncButton.hidden = !value.account || value.needsLogin;
  lock.hidden = !value.unlocked; vault.hidden = !value.unlocked || !active; sleeping.hidden = !value.unlocked || active;
  const labels = { none: '尚未拉取', ready: '等待拉取', current: '已检查', unlock_required: '新版本待解锁', offline: '离线缓存 · 稍后重试', invalid: '数据校验失败 · 缓存已保留', login_required: '需要重新登录', signed_out: '已退出登录' };
  syncText.textContent = `${labels[value.sync.status] ?? '等待检查'}${value.revision ? ` · 本机 v${value.revision}` : ''}`;
  syncText.title = value.sync.lastSuccessAt ? `最后成功检查：${new Date(value.sync.lastSuccessAt).toLocaleString()}` : '尚无成功检查记录';
  if (!settings.open) { idle.value = String(value.preferences.idleMinutes); theme.value = value.preferences.theme; }
  document.documentElement.dataset.theme = value.preferences.theme;
  device.textContent = value.deviceId ? `只读设备 ID：${value.deviceId}` : '当前没有登录会话'; logout.hidden = !value.deviceId;
  if (!value.unlocked) { if (listingId !== null || accounts.childElementCount) hide(); sleeping.hidden = true; }
}
function options(select, rows, initial) {
  const value = select.value; const nodes = initial.map(([id, label]) => { const option = element('option', label); option.value = id; return option; });
  for (const row of rows) { const option = element('option', row.name); option.value = row.id; nodes.push(option); }
  select.replaceChildren(...nodes); if ([...select.options].some((option) => option.value === value)) select.value = value;
}
function renderList(value) {
  listingId = value.unlockId; filters.favorites = value.favorites;
  favorite.classList.toggle('selected', value.favorites); favorite.setAttribute('aria-pressed', String(value.favorites));
  all.classList.toggle('selected', !value.favorites); all.setAttribute('aria-pressed', String(!value.favorites));
  const key = JSON.stringify([value.groups, value.tags]);
  if (key !== selectionKey) { options(group, value.groups, [['all', '全部分组'], ['none', '未分组']]); options(tag, value.tags, [['all', '全部标签']]); selectionKey = key; }
  count.textContent = `${value.rows.length} / ${value.total} 个账号`;
  const nodes = value.rows.map((row) => {
    const card = element('article', undefined, 'account'); card.dataset.accountId = row.id;
    const seconds = Math.ceil(row.remainingMs / 1000);
    const info = element('div', undefined, 'account-info'); const title = element('h3', row.title);
    if (row.favorite) title.append(element('span', '★', 'star'));
    info.append(title, element('p', [row.account, row.group === '未分组' ? '' : row.group, ...row.tags.map((name) => `#${name}`)].filter(Boolean).join(' · '), 'muted'));
    const timer = element('div', String(seconds), 'timer'); timer.classList.toggle('urgent', seconds <= 5);
    timer.style.setProperty('--left', String(row.remainingMs / (row.period * 1000))); timer.setAttribute('aria-label', `${seconds} 秒后刷新`);
    const half = Math.ceil(row.code.length / 2);
    const code = button(undefined, () => copy(row.id), 'code'); code.append(element('span', row.code.slice(0, half)), element('span', row.code.slice(half)));
    code.classList.toggle('urgent', seconds <= 5); code.setAttribute('aria-label', `复制 ${row.title} 的验证码`); code.title = '点击复制'; code.dataset.id = row.id;
    info.append(code); card.append(info, timer); return card;
  });
  if (!nodes.length) nodes.push(element('p', '没有匹配的账号。试试“全部”或调整筛选条件。', 'empty'));
  accounts.replaceChildren(...nodes); more.hidden = value.rows.length >= value.total;
}
async function refresh() {
  if (rendering || busy) return; rendering = true; const requestEpoch = epoch;
  try {
    const value = await call('status'); if (requestEpoch !== epoch) return; renderStatus(value);
    if (value.unlocked && active) {
      const currentEpoch = epoch; const list = await call('list', filters);
      if (currentEpoch === epoch && active && list.unlockId === value.unlockId && Date.now() < list.expiresAt) renderList(list);
    }
  } catch (error) { hide(); loading.hidden = true; announce(error.message, true); }
  finally { rendering = false; }
}
async function copy(id) {
  const requestEpoch = epoch; const expected = listingId;
  try {
    const value = await call('copy', { id });
    if (requestEpoch !== epoch || !active || value.unlockId !== expected || Date.now() >= value.expiresAt || Date.now() >= value.validUntil) return;
    await navigator.clipboard.writeText(value.code); announce('验证码已复制');
  } catch (error) { announce(error.message, true); await refresh(); }
}
function visibility() {
  if (verifying) return;
  active = document.visibilityState === 'visible' && document.hasFocus(); if (!active) hide();
  try { port?.postMessage({ active }); } catch {} if (active) refresh();
}
function connect() {
  port = chrome.runtime.connect({ name: 'authbox-view' });
  port.onDisconnect.addListener(() => { port = null; hide(); if (document.visibilityState === 'visible') setTimeout(connect, 250); });
  visibility();
}
document.addEventListener('visibilitychange', visibility); window.addEventListener('focus', visibility); window.addEventListener('blur', visibility);
window.addEventListener('pagehide', () => { hide(); try { port?.postMessage({ active: false }); port?.disconnect(); } catch {} });
for (const name of ['pointerdown', 'keydown', 'wheel']) document.addEventListener(name, (event) => {
  if (event.isTrusted && active && Date.now() - lastTouch >= 1000) { lastTouch = Date.now(); call('touch').catch(() => {}); }
}, { passive: true });
chrome.storage.onChanged.addListener((changes, area) => { if ((area === 'session' && (changes.unlock || changes.googleLogin)) || (area === 'local' && changes.reader)) refresh(); });
connect();
setInterval(async () => { if (!active || busy) return; await refresh(); if (status && !status.needsLogin && Date.now() >= nextSync) await synchronize(false); }, 1000);
refresh().then(() => { if (!hello && status && !status.needsLogin) synchronize(false); });
call('google-capability').then((enabled) => { googleEnabled = enabled; passwordLogin.open = !enabled; return refresh(); }, () => {});
