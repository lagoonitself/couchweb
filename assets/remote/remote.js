'use strict';

const $ = id => document.getElementById(id);
const pages = ['remote', 'sites', 'apps', 'settings'];
const initial = {
  isOnHome: true, url: '', title: '', bookmarks: [], history: [], apps: [],
  cursorSpeed: 1, turboMode: true, desktopMode: true, shieldEnabled: true, redirectGuardEnabled: true
};
let state = initial;
let toastTimer;
let currentPage;
let mode;
let draft = false;
let deleteTarget;
let installPrompt;

function preference(name, fallback) {
  try { return localStorage.getItem(name) ?? fallback; } catch { return fallback; }
}

function remember(name, value) {
  try { localStorage.setItem(name, value); } catch { /* Storage may be disabled. */ }
}

function haptic() {
  if ($('haptics').checked && navigator.vibrate) navigator.vibrate(9);
}

function label(element, text) {
  if (element.textContent !== text) element.textContent = text;
}

function pressed(button, value) {
  button.setAttribute('aria-pressed', Boolean(value));
}

function icon(button, name) {
  button.querySelector('use').setAttribute('href', '#i-' + name);
}

function toast(text, action, run) {
  const parent = document.querySelector('dialog[open]') || document.body;
  const box = $('toast');
  if (box.parentElement !== parent) parent.append(box);
  clearTimeout(toastTimer);
  label($('message'), text);
  $('action').hidden = !action;
  $('action').textContent = action || '';
  $('action').onclick = () => {
    box.classList.remove('visible');
    run();
  };
  box.classList.add('visible');
  toastTimer = setTimeout(() => box.classList.remove('visible'), action ? 6000 : 2400);
}

function describeHost(url) {
  if (!url) return '';
  try { return new URL(url).hostname.replace(/^www\./, ''); } catch { return url; }
}

// The connection light reflects a valid TV snapshot, not just an open TCP socket.
let socket, retryTimer, watchdog, pollTimer;
let retryDelay = 750;
let link;
let canStream = false;
let polling = false;

function connection(status) {
  if (link === status) return;
  link = status;
  document.body.dataset.link = status;
  const online = status === 'online';
  label($('status'), online ? 'Connected' : status === 'offline' ? 'Offline' : 'Connecting…');
  label($('help'), online
    ? 'Connected to CouchWeb on this TV.'
    : 'Open CouchWeb on the TV and connect your phone to the same Wi-Fi. If the TV address changed, scan the QR code again.');
  $('retry').hidden = online;
  $('host').textContent = location.host;
  if (!online) stopGestures();
  render();
}

function showConnection() {
  if (!$('connectionDialog').open) $('connectionDialog').showModal();
}

function unavailable() {
  if (document.querySelector('dialog[open]')) toast('TV unavailable. Check Wi-Fi and try again.');
  else toast('TV unavailable. Check Wi-Fi.', 'Reconnect', restart);
}

function acceptState(snapshot) {
  if (snapshot.type !== 'state') return false;
  state = { ...initial, ...snapshot };
  if (link === 'online') render();
  else connection('online');
  return true;
}

async function request(path, options) {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 3500);
  try {
    const response = await fetch(path, { ...options, cache: 'no-store', signal: controller.signal });
    if (!response.ok) throw new Error('TV unavailable');
    return await response.json();
  } finally {
    clearTimeout(timeout);
  }
}

// Keep the HTTP command path usable when the network cannot upgrade to WebSocket.
async function poll() {
  if (document.hidden || canStream || polling || !location.host) return;
  clearTimeout(pollTimer);
  polling = true;
  try {
    const snapshot = await request('/api/state');
    if (!canStream && !document.hidden && !acceptState(snapshot)) connection('offline');
  } catch {
    if (!canStream && !document.hidden) connection('offline');
  } finally {
    polling = false;
    if (!canStream && !document.hidden) pollTimer = setTimeout(poll, link === 'online' ? 2000 : 6000);
  }
}

function disconnect() {
  clearTimeout(watchdog);
  clearTimeout(retryTimer);
  clearTimeout(pollTimer);
  canStream = false;
  const previous = socket;
  socket = null;
  if (previous) previous.close();
  stopGestures();
}

function lost() {
  const wasStreaming = canStream;
  disconnect();
  if (wasStreaming || link !== 'online') connection('offline');
  if (document.hidden) return;
  poll();
  retryTimer = setTimeout(connect, retryDelay);
  retryDelay = Math.min(retryDelay * 2, 12000);
}

function connect() {
  if (socket || document.hidden) return;
  if (!location.host) return connection('offline');
  let ws;
  try {
    ws = new WebSocket((location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/ws');
  } catch {
    lost();
    return;
  }
  socket = ws;
  watchdog = setTimeout(lost, 4500);
  ws.onclose = () => { if (ws === socket) lost(); };
  ws.onmessage = event => {
    if (ws !== socket) return;
    let msg;
    try { msg = JSON.parse(event.data); } catch { return; }
    if (acceptState(msg)) {
      canStream = true;
      retryDelay = 750;
      clearTimeout(pollTimer);
      clearTimeout(watchdog);
      // Probe idle connections, including a TV that went to sleep without closing.
      watchdog = setTimeout(() => {
        if (ws.readyState !== WebSocket.OPEN) return lost();
        ws.send('state');
        watchdog = setTimeout(lost, 4500);
      }, 15000);
    } else if (msg.type === 'event' && msg.event === 'blocked_redirect') {
      toast('Blocked redirect to ' + describeHost(msg.detail), 'Open', () => navigate(msg.detail));
    } else if (msg.type === 'event' && msg.event === 'toast') {
      toast(msg.detail);
    }
  };
}

function restart() {
  disconnect();
  retryDelay = 750;
  connection('connecting');
  connect();
}

async function send(data) {
  if (link === 'online' && state.isOnHome) {
    if (data.type === 'video') {
      toast('Open a site to play a video.', 'Sites', () => { location.hash = 'sites'; });
      return false;
    }
    if (data.type === 'back' || data.type === 'reload') {
      toast('The TV is on the home screen.');
      return false;
    }
  }
  if (canStream && socket.readyState === WebSocket.OPEN) {
    socket.send(JSON.stringify(data));
    return true;
  }
  if (link !== 'online') {
    unavailable();
    return false;
  }
  try {
    const result = await request('/api/cmd', {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data)
    });
    if (!result.ok) throw new Error('Command failed');
    if (!canStream) {
      clearTimeout(pollTimer);
      pollTimer = setTimeout(poll, 180);
    }
    return true;
  } catch {
    if (!canStream) connection('offline');
    unavailable();
    return false;
  }
}

function sendFrame(data) {
  if (canStream && socket.readyState === WebSocket.OPEN) {
    if (socket.bufferedAmount < 4096) socket.send(data);
  } else if (link === 'online') {
    toast('Pointer needs a live TV connection. Use the D-pad.');
  } else {
    unavailable();
  }
}

function time(ms) {
  const sec = Math.max(0, Math.floor(ms / 1000));
  const hours = Math.floor(sec / 3600);
  const minutes = String(Math.floor(sec / 60) % 60);
  return (hours ? hours + ':' + minutes.padStart(2, '0') : minutes) + ':' + String(sec % 60).padStart(2, '0');
}

function paintRange(input) {
  const fill = (input.value - input.min) / (input.max - input.min);
  input.style.setProperty('--fill', (fill * 100) + '%');
  if (input.id === 'seek') {
    label($('elapsed'), time(input.value));
    input.setAttribute('aria-valuetext', time(input.value) + ' of ' + time(input.max));
  } else if (input.id === 'volume') {
    label($('level'), input.disabled ? '—' : input.value);
  } else {
    label($('speedVal'), Number(input.value).toFixed(1) + '×');
  }
}

function setRange(id, value, max) {
  const input = $(id);
  if (input.dataset.dragging) return;
  if (max) input.max = max;
  input.value = value;
  paintRange(input);
}

function saved(url) {
  return state.bookmarks.find(item => item.url === url);
}

function updateAddress() {
  if (!draft && document.activeElement !== $('url')) {
    $('url').value = state.isOnHome ? '' : state.url;
  }
  $('url').title = state.isOnHome ? '' : state.title;
  $('pageInfo').hidden = draft || state.isOnHome || !state.url;
  label($('pageTitle'), state.title || state.url);
  label($('domain'), describeHost(state.url));
  $('go').hidden = !draft;
  $('pin').hidden = draft || state.isOnHome || !/^https?:/.test(state.url);
  const pinned = saved(state.url);
  pressed($('pin'), pinned);
  $('pin').setAttribute('aria-label', pinned ? 'Remove current site from saved sites' : 'Save current site');
  const loading = !state.isOnHome && state.progress > 0 && state.progress < 100;
  $('progress').style.transform = 'scaleX(' + (loading ? state.progress / 100 : 0) + ')';
}

function render() {
  const online = link === 'online';
  updateAddress();
  $('native').hidden = !state.nativeActive && (!state.detectedStream || state.isOnHome);
  label($('native'), state.nativeActive ? 'Exit player' : 'TV player');
  $('native').setAttribute('aria-label', state.nativeActive ? 'Exit player and return to website' : 'Open in TV player');
  const seekable = state.videoActive && state.videoDurMs > 0;
  $('timeline').hidden = !seekable;
  if (seekable) {
    setRange('seek', state.videoPosMs || 0, state.videoDurMs);
    label($('duration'), time(state.videoDurMs));
  }
  const playing = state.videoActive && state.videoPlaying;
  icon($('play'), playing ? 'pause' : 'play');
  $('play').setAttribute('aria-label', playing ? 'Pause' : state.videoActive ? 'Play' : 'Play or pause');
  icon($('fullscreen'), state.fullscreen ? 'exit' : 'full');
  pressed($('fullscreen'), state.fullscreen);
  icon($('mute'), state.muted ? 'muted' : 'audio');
  pressed($('mute'), state.muted);
  $('volume').disabled = !online || !state.maxVolume;
  setRange('volume', state.volume || 0, state.maxVolume || 1);

  $('speed').disabled = !online;
  setRange('speed', state.cursorSpeed);
  for (const [id, value] of Object.entries({
    turbo: state.turboMode, desktop: state.desktopMode, shield: state.shieldEnabled,
    redirect: state.redirectGuardEnabled
  })) {
    $(id).checked = value;
    $(id).disabled = !online;
  }
  for (const [id, count] of Object.entries({
    ads: state.blockedAds, popups: state.blockedPopups,
    redirects: state.blockedRedirects, overlays: state.blockedOverlays
  })) label($(id), online ? String(count || 0) : '—');
  $('blocked').hidden = !state.lastBlockedRedirect;
  label($('blockedUrl'), state.lastBlockedRedirect || '');
  renderLists();
}

let listSignature;
function renderLists() {
  if (currentPage !== 'sites' && currentPage !== 'apps') return;
  const apps = currentPage === 'apps';
  const signature = JSON.stringify([link, currentPage, apps ? state.apps : [state.bookmarks, state.history]]);
  if (listSignature === signature) return;
  listSignature = signature;
  if (apps) {
    populate('appsList', state.apps, 'No other TV apps found.');
  } else {
    populate('bookmarksList', state.bookmarks, 'Add a site or save a page from the address bar.');
    populate('historyList', state.history, 'Pages you open on the TV will appear here.');
  }
}

function element(tag, text, className) {
  const node = document.createElement(tag);
  if (text) node.textContent = text;
  if (className) node.className = className;
  return node;
}

function symbol(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  const use = document.createElementNS(svg.namespaceURI, 'use');
  use.setAttribute('href', '#i-' + name);
  svg.setAttribute('aria-hidden', 'true');
  svg.append(use);
  return svg;
}

function confirmDelete(item) {
  deleteTarget = item;
  label($('deleteName'), item.name || item.url);
  $('deleteDialog').showModal();
}

function populate(id, items, empty) {
  const list = $(id);
  const fragment = document.createDocumentFragment();
  const buttons = Array.from(list.querySelectorAll('button'));
  const focused = buttons.indexOf(document.activeElement);
  if (!items.length) {
    fragment.append(element('p', link === 'online' ? empty : 'Connect to your TV to see this list.'));
  }
  for (const item of items) {
    const name = item.name || item.title || describeHost(item.url) || item.package;
    const row = element('div');
    const open = element('button', '', 'entry');
    const title = element('span', name);
    const initial = element('span', Array.from(name.trim())[0]?.toUpperCase() || '•', 'initial');
    initial.setAttribute('aria-hidden', 'true');
    if (item.url) {
      title.append(element('small', describeHost(item.url)));
      open.title = item.url;
    }
    open.append(id === 'historyList' ? symbol('history') : initial, title);
    row.append(open);
    if (id === 'appsList') {
      open.append(symbol('open'));
      open.onclick = () => send({ type: 'launch_app', package: item.package });
    } else {
      open.onclick = () => navigate(item.url);
      const action = element('button');
      if (id === 'bookmarksList') {
        action.append(symbol('trash'));
        action.setAttribute('aria-label', 'Remove ' + name);
        action.onclick = () => confirmDelete(item);
      } else {
        const bookmark = saved(item.url);
        action.setAttribute('aria-label', (bookmark ? 'Unsave ' : 'Save ') + name);
        pressed(action, bookmark);
        action.append(symbol('bookmark'));
        action.onclick = () => bookmark ? confirmDelete(bookmark) : send({ type: 'bookmark_add', name, url: item.url });
      }
      row.append(action);
    }
    fragment.append(row);
  }
  list.replaceChildren(fragment);
  if (focused >= 0) {
    const next = list.querySelectorAll('button');
    (next[Math.min(focused, next.length - 1)] || $('add')).focus({ preventScroll: true });
  }
}

const stopHandlers = [initTouchpad({
  pad: $('trackpad'), grip: $('scrollGrip'), contact: $('contact'), sendFrame,
  click() {
    haptic();
    if (canStream) sendFrame('c');
    else send({ type: 'cursor_click' });
  }
})];

function stopGestures() {
  for (const stop of stopHandlers) stop();
  for (const key of document.querySelectorAll('.pressed')) key.classList.remove('pressed');
}

function expand(value) {
  $('remote').classList.toggle('expanded', value);
  pressed($('expand'), value);
  $('expand').setAttribute('aria-label', value ? 'Shrink touchpad' : 'Expand touchpad');
  icon($('expand'), value ? 'shrink' : 'expand');
}

function chooseMode(next) {
  stopGestures();
  mode = next;
  const touch = mode === 'touch';
  expand(false);
  $('touchpad').hidden = !touch;
  $('dpad').hidden = touch;
  pressed($('padMode'), !touch);
  pressed($('touchMode'), touch);
  remember('mode', mode);
}

function showPage() {
  const hash = location.hash.slice(1);
  currentPage = pages.includes(hash) ? hash : 'remote';
  stopGestures();
  for (const id of pages) $(id).hidden = id !== currentPage;
  for (const link of document.querySelectorAll('nav a')) {
    if (link.hash === '#' + currentPage) link.setAttribute('aria-current', 'page');
    else link.removeAttribute('aria-current');
  }
  $('main').scrollTop = 0;
  renderLists();
}

function goRemote() {
  if (currentPage !== 'remote') location.hash = 'remote';
}

async function navigate(url) {
  if (!await send({ type: 'navigate', url })) return;
  draft = false;
  $('url').blur();
  $('url').value = url;
  $('pageInfo').hidden = true;
  $('go').hidden = true;
  goRemote();
}

$('padMode').onclick = () => chooseMode('pad');
$('touchMode').onclick = () => chooseMode('touch');
$('expand').onclick = () => expand(!$('remote').classList.contains('expanded'));
$('connection').onclick = showConnection;
$('retry').onclick = restart;
$('pin').onclick = () => {
  const item = saved(state.url);
  if (item) confirmDelete(item);
  else send({ type: 'bookmark_pin_current' });
};
$('url').onfocus = () => { if (!draft) $('url').select(); };
$('url').oninput = () => {
  draft = true;
  updateAddress();
};
$('url').onblur = () => {
  if (!$('url').value.trim()) draft = false;
  updateAddress();
};
$('address').onsubmit = e => {
  e.preventDefault();
  const value = $('url').value.trim();
  if (value) navigate(value);
  else $('url').focus();
};

$('keyboard').onclick = () => {
  if (state.nativeActive) {
    toast('Exit the TV player to type on the website.', 'Exit player', () => send({ type: 'native_close' }));
    return;
  }
  if (state.isOnHome) {
    $('url').focus();
    return;
  }
  $('keyboardDialog').showModal();
  $('text').focus();
};
$('siteSearch').onclick = () => {
  send({ type: 'focus_search' });
  $('text').focus();
};
$('typing').onsubmit = async e => {
  e.preventDefault();
  if (state.isOnHome || state.nativeActive) {
    toast('Open a website on the TV to send this text.');
    return;
  }
  const text = $('text').value;
  const command = text ? { type: 'type_text', text, submit: true } : { type: 'key', key: 'enter' };
  if (await send(command) && $('text').value === text) {
    $('text').value = '';
    $('keyboardDialog').close();
  }
};
$('add').onclick = () => $('addDialog').showModal();
$('siteUrl').oninput = () => $('siteUrl').setCustomValidity('');
$('addSite').onsubmit = async e => {
  e.preventDefault();
  const input = $('siteUrl');
  const url = input.value.trim();
  try {
    const parsed = new URL(/^https?:\/\//i.test(url) ? url : 'https://' + url);
    if (!parsed.hostname.includes('.') && !/^https?:\/\//i.test(url)) throw new Error();
    if (/\s/.test(url) || (/^\w+:\/\//.test(url) && !/^https?:\/\//i.test(url))) throw new Error();
  } catch {
    input.setCustomValidity('Enter a website address such as example.com.');
    input.reportValidity();
    return;
  }
  if (await send({ type: 'bookmark_add', name: $('siteName').value.trim(), url })) {
    $('addSite').reset();
    $('addDialog').close();
  }
};
$('remove').onclick = async () => {
  if (await send({ type: 'bookmark_delete', id: deleteTarget.id || deleteTarget.url })) {
    $('deleteDialog').close();
  }
};
for (const button of document.querySelectorAll('[data-close]')) {
  button.onclick = () => button.closest('dialog').close();
}
for (const dialog of document.querySelectorAll('dialog')) {
  dialog.addEventListener('close', () => {
    if (dialog.contains($('toast'))) {
      $('toast').classList.remove('visible');
      document.body.append($('toast'));
    }
  });
  dialog.addEventListener('click', event => {
    if (event.target !== dialog) return;
    const rect = dialog.getBoundingClientRect();
    if (event.clientX < rect.left || event.clientX > rect.right ||
        event.clientY < rect.top || event.clientY > rect.bottom) dialog.close();
  });
}

function bind(button, command) {
  const fire = () => send(command);
  if (button.hasAttribute('data-repeat')) stopHandlers.push(bindRepeatingButton(button, fire));
  else button.addEventListener('click', fire);
}

for (const button of document.querySelectorAll('button[data-command]')) bind(button, { type: button.dataset.command });
for (const button of document.querySelectorAll('button[data-key]')) bind(button, { type: 'key', key: button.dataset.key });
for (const button of document.querySelectorAll('button[data-scroll]')) bind(button, { type: 'scroll', dy: Number(button.dataset.scroll) });
for (const button of document.querySelectorAll('button[data-volume]')) bind(button, { type: 'volume', dir: button.dataset.volume });
for (const button of document.querySelectorAll('button[data-seek]')) bind(button, { type: 'video', action: 'seek', arg: Number(button.dataset.seek) });
bind($('play'), { type: 'video', action: 'toggle' });
bind($('fullscreen'), { type: 'video', action: 'fullscreen' });
$('native').onclick = () => send({ type: state.nativeActive ? 'native_close' : 'native_play' });

function range(id, command) {
  const input = $(id);
  input.onpointerdown = () => { input.dataset.dragging = 'true'; };
  input.onpointerup = input.onpointercancel = input.onblur = () => { delete input.dataset.dragging; };
  input.oninput = () => paintRange(input);
  input.onchange = () => {
    delete input.dataset.dragging;
    send(command(Number(input.value)));
  };
}
range('seek', arg => ({ type: 'video', action: 'seek_to', arg }));
range('volume', value => ({ type: 'volume', dir: 'set', value }));
range('speed', value => ({ type: 'cursor_speed', value }));

$('vibrationRow').hidden = !navigator.vibrate;
$('haptics').checked = preference('haptics', 'true') === 'true';
$('haptics').onchange = () => {
  remember('haptics', $('haptics').checked);
  haptic();
};
$('turbo').onchange = () => send({ type: 'turbo', enabled: $('turbo').checked });
$('desktop').onchange = () => send({ type: 'ua', mode: $('desktop').checked ? 'desktop' : 'mobile' });
$('shield').onchange = () => send({ type: 'shield', enabled: $('shield').checked });
$('redirect').onchange = () => send({ type: 'shield', redirectGuard: $('redirect').checked });
$('allow').onclick = async () => {
  if (await send({ type: 'shield', allowLastRedirect: true })) goRemote();
};

document.addEventListener('click', e => {
  if (e.target.closest('button:not(#trackpad), nav a')) haptic();
});
document.addEventListener('keydown', e => {
  if (document.querySelector('dialog[open]') || currentPage !== 'remote' || e.isComposing) return;
  if (e.key === 'Escape') {
    if (e.target === $('url')) {
      draft = false;
      $('url').blur();
    } else expand(false);
    return;
  }
  if (e.target.matches('input') || e.altKey || e.ctrlKey || e.metaKey) return;
  const key = { ArrowLeft: 'left', ArrowRight: 'right', ArrowUp: 'up', ArrowDown: 'down' }[e.key];
  if (key) {
    e.preventDefault();
    if (e.target === $('trackpad')) {
      const delta = { left: '-24,0', right: '24,0', up: '0,-24', down: '0,24' };
      sendFrame('m:' + delta[key]);
    } else {
      document.querySelector('[data-key="' + key + '"]').classList.add('pressed');
      send({ type: 'key', key });
    }
  } else if (!e.target.closest('a, button') && !e.repeat) {
    if (e.key === 'Enter') $('dpad').querySelector('.ok').click();
    if (e.key === ' ') {
      e.preventDefault();
      $('play').click();
    }
  }
});
document.addEventListener('keyup', () => {
  for (const key of document.querySelectorAll('.pressed')) key.classList.remove('pressed');
});

$('install').hidden = matchMedia('(display-mode: standalone)').matches || navigator.standalone === true;
window.addEventListener('beforeinstallprompt', event => {
  event.preventDefault();
  installPrompt = event;
});
$('install').onclick = () => {
  if (installPrompt) {
    installPrompt.prompt();
    installPrompt = null;
  } else $('installDialog').showModal();
};
window.addEventListener('appinstalled', () => { $('install').hidden = true; });
if (window.isSecureContext && 'serviceWorker' in navigator && location.host) {
  navigator.serviceWorker.register('/sw.js').catch(() => { /* The live remote still works. */ });
}

window.addEventListener('hashchange', showPage);
window.addEventListener('blur', stopGestures);
window.addEventListener('pagehide', disconnect);
window.addEventListener('pageshow', e => { if (e.persisted) restart(); });
window.addEventListener('online', restart);
window.addEventListener('offline', () => {
  disconnect();
  connection('offline');
});
document.addEventListener('visibilitychange', () => {
  if (document.hidden) disconnect();
  else restart();
});

chooseMode(preference('mode', 'pad') === 'touch' ? 'touch' : 'pad');
showPage();
restart();
