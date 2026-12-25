import { ReaderController, ReaderError } from './reader.mjs';
import { fillCode } from './fill.mjs';

export function startBackground(request = (input, options) => fetch(input, options)) {
  const ready = Promise.all(['local', 'session'].map((area) => chrome.storage[area].setAccessLevel({ accessLevel: 'TRUSTED_CONTEXTS' })));
  const views = new Set();
  const controller = new ReaderController({ storage: chrome.storage, request, alarm: async (when) => {
    if (when === null) await chrome.alarms.clear('authbox-lock');
    else await chrome.alarms.create('authbox-lock', { when });
  } });
  const allowed = (sender) => {
    if (sender.id !== chrome.runtime.id || !sender.url) return false;
    const url = new URL(sender.url);
    return url.origin === `chrome-extension://${chrome.runtime.id}` && url.pathname === '/index.html' && !sender.frameId;
  };
  const hidden = () => {
    if (views.size && [...views].some((view) => view.active)) return;
    controller.invalidate();
  };
  chrome.runtime.onConnect.addListener((port) => {
    if (port.name !== 'authbox-view' || !allowed(port.sender)) { port.disconnect(); return; }
    const view = { active: false }; views.add(view);
    port.onMessage.addListener((message) => {
      if (typeof message?.active !== 'boolean') return;
      view.active = message.active;
      if (!view.active) hidden();
    });
    port.onDisconnect.addListener(() => { views.delete(view); hidden(); });
  });
  chrome.runtime.onMessage.addListener((message, sender, reply) => {
    if (!allowed(sender)) { reply({ ok: false, code: 'untrusted_sender', message: '请求来源不受信任' }); return false; }
    if (message?.type === 'return-popup') {
      (async () => {
        const windowId = message.value?.windowId;
        if (sender.tab && (await chrome.windows.get(sender.tab.windowId)).type === 'popup') await chrome.windows.remove(sender.tab.windowId);
        await chrome.windows.update(windowId, { focused: true }); await chrome.action.openPopup({ windowId });
      })().then(() => reply({ ok: true }), () => reply({ ok: false, code: 'popup_unavailable', message: '请从工具栏重新打开 AuthBox' }));
      return true;
    }
    if (message?.type === 'lock') controller.invalidate();
    ready.then(async () => {
      if ((AUTHBOX_EDITION === 'standalone' ? ['login', 'google-capability', 'google-start', 'google-complete', 'sync'] : ['local-create', 'local-add']).includes(message?.type)) {
        throw new ReaderError('unsupported_action', '这个版本不支持该操作');
      }
      const origin = AUTHBOX_API_ORIGIN || ((await chrome.storage.local.get('origin')).origin ?? '');
      if (message?.type === 'login' && message.value?.origin !== origin) throw new ReaderError('wrong_origin', '服务地址与本机配置不一致');
      return controller.dispatch(message?.type, ['google-capability', 'google-start', 'google-complete'].includes(message?.type) ? { origin } : message?.value);
    }).then((value) => reply({ ok: true, value }), (error) => {
      reply({ ok: false, code: error instanceof ReaderError ? error.code : 'invalid_data',
        message: error instanceof ReaderError ? error.message : '数据校验失败，原加密缓存已保留' });
    });
    return true;
  });
  chrome.alarms.onAlarm.addListener((alarm) => {
    if (alarm.name === 'authbox-lock') ready.then(() => controller.dispatch('status')).catch(() => {});
  });
  let menuTail = Promise.resolve();
  const menus = () => {
    menuTail = menuTail.then(async () => {
      await ready; await chrome.contextMenus.removeAll();
      let rows = null;
      try { rows = (await controller.dispatch('list', { favorites: false, limit: 10000 })).rows; } catch {}
      chrome.contextMenus.create({ id: 'authbox', title: rows ? 'AuthBox' : 'AuthBox（已锁定，点击解锁）', contexts: ['editable'] });
      for (const row of rows ?? []) chrome.contextMenus.create({ id: `account:${row.id}`, parentId: 'authbox', contexts: ['editable'],
        title: [row.title, row.account].filter(Boolean).join(' · ').replaceAll('&', '&&') });
    }).catch(() => {});
  };
  const unlockKey = (value) => value ? `${value.id}:${value.digest}` : '';
  chrome.storage.onChanged.addListener((changes, area) => {
    if (area !== 'session' || !changes.unlock || unlockKey(changes.unlock.oldValue) === unlockKey(changes.unlock.newValue)) return;
    if (changes.unlock.newValue) chrome.storage.session.remove('quickDismissed');
    menus();
  });
  chrome.contextMenus.onClicked.addListener((info, tab) => {
    const id = String(info.menuItemId);
    if (!id.startsWith('account:')) { chrome.action.openPopup().catch(() => {}); return; }
    ready.then(() => controller.dispatch('copy', { id: id.slice(8) })).then(({ code }) => chrome.scripting.executeScript({
      target: { tabId: tab.id, frameIds: [info.frameId ?? 0] }, func: fillCode, args: [code] }),
    () => { menus(); return chrome.action.openPopup(); }).catch(() => {});
  });
  chrome.idle.onStateChanged.addListener((state) => {
    if (state === 'locked') { controller.invalidate(); ready.then(() => controller.dispatch('lock')).catch(() => {}); }
  });
  chrome.runtime.onStartup.addListener(() => { controller.invalidate(); ready.then(() => controller.dispatch('lock')).catch(() => {}).then(menus); });
  chrome.runtime.onInstalled.addListener(() => { controller.invalidate(); ready.then(() => controller.dispatch('lock')).catch(() => {}).then(menus); });
}
