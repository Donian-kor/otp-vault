import { storage, sessionStore, openManagePage, manifest, tabsApi, onSessionChange, onVaultChange, cloudPermission, extensionId, launchAuth } from './platform/api.js';
import { PENDING_KEY } from './core/screenqr.js';
import { runDiagnostics, formatReport, summarize } from './core/diagnostics.js';
import { LOGO } from './logo.js';
import { createVault, openVault, openWithKey, seal, exportKey, importKey, KDF_ARGON2 } from './core/crypto.js';
import { decodeBase32 } from './core/base32.js';
import { totp, hotp, formatCode } from './core/totp.js';
import { parseOtpauth } from './core/uri.js';
import { parseMigration } from './core/migration.js';
import { normalizeAccount, accountKey } from './core/account.js';
import { adoptPayload, stamp, stampCounter, markDeleted, pruneDeleted } from './core/sync.js'; // 기기 간 동기화를 위한 수정 시각·삭제 기록
import { syncOnce, applyMerged, adoptCloudVault, replaceRemote } from './core/cloud.js';
import { DriveProvider, createTokenSource } from './core/gdrive.js';
import { DEFAULT_GOOGLE_CLIENT_ID } from './core/config.js';
import { scanQr } from './qrscan.js';

const mode = document.body.dataset.mode; // 'popup' | 'page'
const root = document.getElementById('app');
const MAX_FILE = 5 * 1024 * 1024;
const DEFAULTS = { autoLockMin: 5, sortMode: 'name', keepUnlocked: 'off', backupRemind: '7d', lastBackupAt: null, dirtySince: null, theme: 'light', cloudEnabled: false, googleClientId: '', cloudLastSync: null, cloudReplacePending: false, passwordChangedAt: null };
const REMIND_DAYS = { '3d': 3, '7d': 7, '30d': 30 };
const KEEP_MS = { '1h': 3600e3, '8h': 8 * 3600e3, '3d': 3 * 86400e3, '7d': 7 * 86400e3, '30d': 30 * 86400e3 };
let session = null;            // { key, kdf, accounts } — 잠금 해제 중에만 메모리에 존재
let settings = { ...DEFAULTS }; // 비밀 아님: 평문으로 저장
let tick = null, idle = null, onPaste = null, snoozed = false;
let redrawList = null;           // 목록 화면이 떠 있을 때만 있음: 다른 창에서 바뀐 내용을 다시 그린다
const ownNonces = new Set();     // 이 창이 직접 쓴 보관소의 nonce: 저장소 변경 알림이 내가 쓴 것인지 구별한다
const markOwn = (env) => { ownNonces.add(env.cipher.nonce); if (ownNonces.size > 50) ownNonces.delete(ownNonces.values().next().value); };

// ---------- 도우미 (사용자 데이터는 항상 textContent로만 표시) ----------
function h(tag, attrs = {}, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (k === 'class') e.className = v;
    else if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
    else e.setAttribute(k, v);
  }
  for (const c of kids.flat()) if (c != null) e.append(c);
  return e;
}
const msg = (text, kind = 'err') => h('div', { class: 'msg ' + kind }, text);

// ---------- Material 아이콘 (인라인 SVG, 외부 파일·네트워크 없음) ----------
const ICONS = {
  add: 'M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z',
  settings: 'M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58c.18-.14.23-.41.12-.61l-1.92-3.32c-.12-.22-.37-.29-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54c-.04-.24-.24-.41-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96c-.22-.08-.47 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58c-.18.14-.23.41-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6c-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6z',
  lock: 'M18 8h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2zm-6 9c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2zm3.1-9H8.9V6c0-1.71 1.39-3.1 3.1-3.1 1.71 0 3.1 1.39 3.1 3.1v2z',
  star: 'M12 17.27L18.18 21l-1.64-7.03L22 9.24l-7.19-.61L12 2 9.19 8.63 2 9.24l5.46 4.73L5.82 21z',
  star_border: 'M22 9.24l-7.19-.62L12 2 9.19 8.63 2 9.24l5.46 4.73L5.82 21 12 17.27 18.18 21l-1.63-7.03L22 9.24zM12 15.4l-3.76 2.27 1-4.28-3.32-2.88 4.38-.38L12 6.1l1.71 4.04 4.38.38-3.32 2.88 1 4.28L12 15.4z',
  content_copy: 'M16 1H4c-1.1 0-2 .9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h11c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm0 16H8V7h11v14z',
  edit: 'M3 17.25V21h3.75L17.81 9.94l-3.75-3.75L3 17.25zM20.71 7.04c.39-.39.39-1.02 0-1.41l-2.34-2.34c-.39-.39-1.02-.39-1.41 0l-1.83 1.83 3.75 3.75 1.83-1.83z',
  delete: 'M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z',
  search: 'M15.5 14h-.79l-.28-.27C15.41 12.59 16 11.11 16 9.5 16 5.91 13.09 3 9.5 3S3 5.91 3 9.5 5.91 16 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z',
  arrow_upward: 'M4 12l1.41 1.41L11 7.83V20h2V7.83l5.58 5.59L20 12l-8-8-8 8z',
  arrow_downward: 'M20 12l-1.41-1.41L13 16.17V4h-2v12.17l-5.58-5.59L4 12l8 8 8-8z',
  arrow_back: 'M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z',
  more_vert: 'M12 8c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm0 2c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0 6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2z',
  skip_next: 'M6 18l8.5-6L6 6v12zM16 6v12h2V6h-2z',
  check_circle: 'M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm-2 15l-5-5 1.41-1.41L10 14.17l7.59-7.59L19 8l-9 9z',
  error: 'M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm1 15h-2v-2h2v2zm0-4h-2V7h2v6z',
  vpn_key: 'M12.65 10C11.83 7.67 9.61 6 7 6c-3.31 0-6 2.69-6 6s2.69 6 6 6c2.61 0 4.83-1.67 5.65-4H17v4h4v-4h2v-4H12.65zM7 14c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2z',
  swap_vert: 'M16 17.01V10h-2v7.01h-3L15 21l4-3.99h-3zM9 3L5 6.99h3V14h2V6.99h3L9 3z',
  security: 'M12 1L3 5v6c0 5.55 3.84 10.74 9 12 5.16-1.26 9-6.45 9-12V5l-9-4zm0 10.99h7c-.53 4.12-3.28 7.79-7 8.94V12H5V6.3l7-3.11v8.8z',
  cloud: 'M19.35 10.04C18.67 6.59 15.64 4 12 4 9.11 4 6.6 5.64 5.35 8.04 2.34 8.36 0 10.91 0 14c0 3.31 2.69 6 6 6h13c2.76 0 5-2.24 5-5 0-2.64-2.05-4.78-4.65-4.96z',
  task_alt: 'M22 5.18L10.59 16.6l-4.24-4.24 1.41-1.41 2.83 2.83 10-10L22 5.18zM12 20c-4.41 0-8-3.59-8-8s3.59-8 8-8c1.57 0 3.04.46 4.28 1.25l1.45-1.45C16.1 2.67 14.13 2 12 2 6.48 2 2 6.48 2 12s4.48 10 10 10c1.73 0 3.36-.44 4.78-1.22l-1.5-1.5c-1 .46-2.11.72-3.28.72z',
};
const SVG_NS = 'http://www.w3.org/2000/svg';
function icon(name, cls = '') {
  const s = document.createElementNS(SVG_NS, 'svg'), p = document.createElementNS(SVG_NS, 'path');
  s.setAttribute('viewBox', '0 0 24 24'); s.setAttribute('class', ('ic ' + cls).trim()); s.setAttribute('aria-hidden', 'true');
  p.setAttribute('d', ICONS[name] || ''); s.append(p);
  return s;
}
const ib = (name, label, onclick, cls = '') => h('button', { class: ('ib ' + cls).trim(), title: label, 'aria-label': label, onclick }, icon(name));
// 남은 시간 원형 링 (계정 아이콘 둘레)
function ring() {
  const svg = document.createElementNS(SVG_NS, 'svg');
  svg.setAttribute('viewBox', '0 0 44 44'); svg.setAttribute('class', 'ringsvg'); svg.setAttribute('aria-hidden', 'true');
  const mk = (cls) => { const c = document.createElementNS(SVG_NS, 'circle'); for (const [k, v] of Object.entries({ cx: 22, cy: 22, r: 20, pathLength: 100, class: cls })) c.setAttribute(k, v); svg.append(c); return c; };
  mk('track'); const bar = mk('prog'); bar.style.strokeDashoffset = '0';
  return { svg, bar };
}
const field = (label, input) => {
  // 비밀번호·비밀키·주소 칸은 공백이 들어오면 바로 지운다. (붙여넣은 끝 공백 같은 사고 방지)
  if (input.type === 'password' || input.dataset?.nospace) input.addEventListener('input', () => { const v = input.value.replace(/\s/g, ''); if (v !== input.value) input.value = v; });
  if (input.type !== 'password') return h('label', { class: 'tf' + (input.type === 'file' ? ' file' : '') }, h('span', {}, label), input);
  const eye = h('button', { class: 'ghost eye', type: 'button', title: '비밀번호 표시', 'aria-label': '비밀번호 표시' }, '표시');
  eye.addEventListener('click', (e) => {
    e.preventDefault();
    const show = input.type === 'password';
    input.type = show ? 'text' : 'password';
    eye.textContent = show ? '숨기기' : '표시';
    eye.title = show ? '비밀번호 숨기기' : '비밀번호 표시';
    input.focus();
  });
  return h('label', { class: 'tf' }, h('span', {}, label), h('div', { class: 'pwrow' }, input, eye));
};
const show = (out, text, kind) => out.replaceChildren(msg(text, kind));
// 실행 중인 버전을 화면에 직접 보여 준다 (확장 관리 화면을 열지 않아도 업데이트가 됐는지 바로 알 수 있게)
const version = () => { try { return manifest().version; } catch { return ''; } };
const title = () => h('h1', { class: 'brand' }, h('img', { src: LOGO, alt: 'OTP Vault', width: '24', height: '24' }), 'OTP Vault', version() ? h('span', { class: 'ver' }, 'v' + version()) : null);
// 화면 가운데에 결과를 알리는 창 (브라우저 대화상자가 아님). "확인"을 눌러야 닫힌다.
let overlayEl = null;
function notify(titleText, detail, ok = true) {
  if (overlayEl) overlayEl.remove();
  const okBtn = h('button', { class: 'ghost', onclick: () => overlayEl && overlayEl.remove() }, '확인');
  overlayEl = h('div', { class: 'overlay', role: 'alertdialog', 'aria-modal': 'true' },
    h('div', { class: 'modal ' + (ok ? 'ok' : 'err') }, icon(ok ? 'check_circle' : 'error', 'mi'), h('h2', {}, titleText), detail ? h('p', {}, detail) : null, h('div', { class: 'btns' }, okBtn)));
  overlayEl.addEventListener('keydown', (e) => e.key === 'Escape' && overlayEl && overlayEl.remove());
  document.body.append(overlayEl); okBtn.focus();
}
// 작업 버튼 바로 아래 결과 칸에 표시하고, 알림 창도 함께 띄운다.
function report(box, ok, titleText, detail = '') {
  box.replaceChildren(msg(`${ok ? '✓' : '✗'} ${titleText}${detail ? ' — ' + detail : ''}`, ok ? 'ok' : 'err'));
  box.scrollIntoView?.({ block: 'nearest' });
  notify(titleText, detail, ok);
}
// 예/아니오를 묻는 창 (브라우저 대화상자가 아님). Esc는 취소.
function confirmBox(titleText, detail, yesLabel, onYes, onNo, noLabel = '취소') {
  if (overlayEl) overlayEl.remove();
  const close = () => overlayEl && overlayEl.remove();
  const cancel = () => { close(); if (onNo) onNo(); };
  const yes = h('button', { class: 'ghost', onclick: async () => { close(); await onYes(); } }, yesLabel);
  overlayEl = h('div', { class: 'overlay', role: 'alertdialog', 'aria-modal': 'true' },
    h('div', { class: 'modal ok' }, h('h2', {}, titleText), detail ? h('p', {}, detail) : null,
      h('div', { class: 'btns' }, h('button', { class: 'ghost', onclick: cancel }, noLabel), yes)));
  overlayEl.addEventListener('keydown', (e) => e.key === 'Escape' && cancel());
  document.body.append(overlayEl); yes.focus();
}

// ---------- 화면에서 드래그로 읽은 QR 처리 (관리 페이지에서, 잠금을 푼 뒤) ----------
let pendingBusy = false;
async function handlePendingQr() {
  if (mode !== 'page' || !session || pendingBusy) return;
  pendingBusy = true;
  try {
    const p = await sessionStore.get(PENDING_KEY);
    if (!p) return;
    await sessionStore.remove(PENDING_KEY); // 비밀키가 든 주소는 한 번만 처리하고 메모리에서 바로 지운다
    if (!p.text || Date.now() - p.at > 10 * 60 * 1000) return notify('화면 QR이 오래되어 취소했습니다', '화면에서 QR을 다시 가져와 주세요.', false);
    let list, skipped = 0;
    try {
      if (/^otpauth-migration:/i.test(p.text)) { const r = parseMigration(p.text); list = r.accounts; skipped = r.skipped; } else list = [parseOtpauth(p.text)];
      if (!list.length) throw new Error('가져올 계정이 없습니다.');
    } catch (e) { return notify('화면에서 읽은 QR을 사용할 수 없습니다', e.message, false); }
    const names = list.slice(0, 5).map((a) => `· ${a.issuer ? a.issuer + ' / ' : ''}${a.label}${a.type === 'hotp' ? ' (HOTP)' : ''}`).join('\n');
    confirmBox('화면에서 읽은 QR로 계정을 추가할까요?', `${list.length}개 계정${list.length > 5 ? ' (처음 5개만 표시)' : ''}\n${names}`, '추가', async () => {
      const r = merge(list); await save(); viewList();
      notify(r.added ? '계정을 추가했습니다' : '추가된 계정이 없습니다', `${r.added}개 추가, ${r.skipped + skipped}개 건너뜀(이미 등록되었거나 지원하지 않는 항목).`, r.added > 0);
    });
  } finally { pendingBusy = false; }
}

// ---------- 화면에서 드래그해서 QR 가져오기 (팝업) ----------
function screenQrSection() {
  if (mode !== 'popup') return card('방법 1. 화면에서 드래그', h('p', { class: 'hint' }, '웹페이지에 보이는 QR을 마우스로 드래그해 가져오는 기능은 툴바의 팝업에서 쓸 수 있습니다.'));
  const out = h('div');
  const btn = h('button', { class: 'primary', onclick: async () => {
    try {
      if (!tabsApi.available) throw new Error('unsupported');
      const tab = await tabsApi.active();
      if (!tab || tab.id == null) throw new Error('no tab');
      await tabsApi.inject(tab.id, 'content/qr-select.js'); // 방금 누른 동작(activeTab)으로 현재 탭에만 올라간다
      globalThis.close?.();                                 // 팝업을 닫아야 웹페이지에서 드래그할 수 있다
    } catch { show(out, '이 화면에서는 사용할 수 없습니다. 브라우저 내부 페이지(chrome://, edge://, about:)와 확장·스토어 페이지, 일부 보호된 페이지에서는 막혀 있습니다. 일반 웹페이지를 연 뒤 다시 눌러 주세요.'); }
  } }, '화면에서 QR 영역 드래그하기');
  return h('div', {},
    h('p', { class: 'hint' }, 'QR이 보이는 웹페이지를 연 상태에서 누르세요. 팝업이 닫히면 QR 부분을 마우스로 드래그해 지정하고, 읽은 뒤에는 새 탭에서 추가를 확인합니다. 캡처한 화면은 이 PC 안에서 QR을 읽는 데만 쓰이고 저장·전송되지 않습니다.'), btn, out);
}
function clear() {
  redrawList = null;
  closeMenu();
  clearInterval(tick);
  if (onPaste) { document.removeEventListener('paste', onPaste); onPaste = null; }
  root.replaceChildren();
}
async function readJsonFile(file) {
  if (!file) throw new Error('파일을 선택해 주세요.');
  if (file.size > MAX_FILE) throw new Error('파일이 너무 큽니다.');
  try { return JSON.parse(await file.text()); } catch { throw new Error('올바른 백업 파일이 아닙니다.'); }
}
function download(name, text) {
  const url = URL.createObjectURL(new Blob([text], { type: 'application/json' }));
  const a = h('a', { href: url, download: name });
  document.body.append(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
function avatar(a) {
  const name = (a.issuer || a.label || '?').trim(), el = h('div', { class: 'avatar' }, ([...name][0] || '?').toUpperCase());
  let hue = 0; for (const ch of name) hue = (hue * 31 + ch.charCodeAt(0)) % 360;
  el.style.setProperty('--h', hue); // 색은 CSS가 라이트·다크에 맞게 정한다
  return el;
}

// ---------- 설정 / 저장 / 잠금 ----------
async function loadSettings() {
  const s = await storage.get('settings');
  settings = { ...DEFAULTS, ...(s && typeof s === 'object' ? s : {}) };
  if (![1, 5, 15, 30].includes(settings.autoLockMin)) settings.autoLockMin = DEFAULTS.autoLockMin;
  if (!['name', 'custom'].includes(settings.sortMode)) settings.sortMode = DEFAULTS.sortMode;
  if (!['off', 'browser', '1h', '8h', '3d', '7d', '30d'].includes(settings.keepUnlocked)) settings.keepUnlocked = DEFAULTS.keepUnlocked;
  if (!['off', '3d', '7d', '30d'].includes(settings.backupRemind)) settings.backupRemind = DEFAULTS.backupRemind;
  for (const k of ['lastBackupAt', 'dirtySince', 'passwordChangedAt']) if (!Number.isFinite(settings[k])) settings[k] = null;
  if (!['light', 'dark', 'auto'].includes(settings.theme)) settings.theme = DEFAULTS.theme;
  settings.cloudEnabled = settings.cloudEnabled === true; settings.cloudReplacePending = settings.cloudReplacePending === true;
  if (typeof settings.googleClientId !== 'string') settings.googleClientId = '';
  if (!Number.isFinite(settings.cloudLastSync)) settings.cloudLastSync = null;
  applyTheme();
}
const saveSettings = () => storage.set('settings', settings);
// 화면 테마: light(기본) / dark / auto(브라우저·OS 설정을 따름). CSS가 <html data-theme>를 보고 색을 바꾼다.
function applyTheme() { if (document.documentElement) document.documentElement.dataset.theme = settings.theme; }
// 저장은 항상 한 번에 하나씩, 호출한 순서대로 한다 (빠르게 연달아 눌러도 예전 내용이 나중에 덮어쓰지 않도록)
let saveChain = Promise.resolve();
function save({ sync = true } = {}) {
  const p = (saveChain = saveChain.then(writeVault, writeVault));
  if (sync) p.then(scheduleSync, () => {}); // 저장이 끝나면 클라우드 동기화 예약 (동기화가 직접 저장할 때는 sync:false)
  return p;
}
async function writeVault() {
  if (!session) return;
  session.deleted = pruneDeleted(session.deleted);
  const env = await seal(session.key, { format: 'otp-vault', kdf: session.kdf }, { accounts: session.accounts, deleted: session.deleted });
  markOwn(env); await storage.set('vault', env);
  if (!settings.dirtySince) { settings.dirtySince = Date.now(); await saveSettings(); } // 마지막 백업 이후 처음 바뀐 시각
}
// 다른 창(팝업·관리 페이지·다른 탭)에서 보관소가 바뀌면 이 창의 메모리 내용도 맞춘다. 안 그러면 오래된 내용으로 덮어써서 계정이 사라진다.
let syncChain = Promise.resolve();
onVaultChange((ch) => {
  syncChain = syncChain.then(async () => {
    if (!session) return;
    const env = ch.newValue;
    if (!env) return lock();                                  // 다른 창에서 보관소를 삭제함
    if (env.cipher && ownNonces.has(env.cipher.nonce)) return; // 내가 쓴 것
    try {
      const { payload } = await openWithKey(env, session.key);
      const ad = adoptPayload(payload);
      const byId = new Map(session.accounts.map((a) => [a.id, a]));
      session.deleted = ad.deleted;
      session.accounts = ad.accounts.map((n) => { const old = byId.get(n.id); return old ? Object.assign(old, n) : n; }); // 열려 있는 수정 화면이 잡고 있는 객체는 그대로 유지
      session.kdf = env.kdf;
      if (redrawList) redrawList();
    } catch { lock(); }                                        // 비밀번호가 바뀐 경우 등: 다시 잠금 해제
  }).catch(() => {});
});
async function markBackedUp() { settings.lastBackupAt = Date.now(); settings.dirtySince = null; await saveSettings(); }
function backupNag() {
  if (!session.accounts.length || settings.backupRemind === 'off') return null;
  if (!settings.lastBackupAt) return '아직 백업 파일을 만든 적이 없습니다.';
  const days = Math.floor((Date.now() - (settings.dirtySince ?? Date.now())) / 86400e3);
  return settings.dirtySince && days >= REMIND_DAYS[settings.backupRemind] ? `마지막 백업 이후 ${days}일 동안 바뀐 내용이 백업되지 않았습니다.` : null;
}
function armIdle() { clearTimeout(idle); if (session && !keepOnDisk()) idle = setTimeout(lock, settings.autoLockMin * 60 * 1000); }
['pointerdown', 'keydown'].forEach((ev) => document.addEventListener(ev, () => session && armIdle()));
function lock() { session = null; clearTimeout(idle); clearTimeout(syncTimer); clearGoogleToken(); if (overlayEl) { overlayEl.remove(); overlayEl = null; } forget().finally(start); }

// ---------- "잠금 해제 유지" ----------
// '브라우저를 끌 때까지': 키를 디스크가 아닌 브라우저 메모리(storage.session)에만 둔다 (브라우저를 끄면 사라짐).
// 1시간~30일: 브라우저를 껐다 켜도 정한 기간 동안 유지되도록 키를 이 PC의 브라우저 저장소(storage.local, 디스크)에 둔다.
//   → 이 기간에는 PC나 브라우저 프로필 파일을 가져간 사람이 마스터 비밀번호 없이 열 수 있다. 설정에서 선택할 때 확인을 받는다.
//   → 잠금 버튼·기간 만료·보관소 삭제·비밀번호 변경 때 지운다. 기간이 끝난 키는 브라우저가 켜질 때 background.js도 지운다.
const KEEP_DISK = new Set(['1h', '8h', '3d', '7d', '30d']);
const keepOnDisk = () => KEEP_DISK.has(settings.keepUnlocked);
const keepStore = () => (keepOnDisk() ? storage : sessionStore);
const wantsRemember = () => settings.keepUnlocked !== 'off' && (keepOnDisk() || sessionStore.available);
const forget = () => Promise.all([sessionStore.remove('unlock'), storage.remove('unlock')]);
async function remember() {
  if (!wantsRemember() || !session) return;
  try {
    const ms = KEEP_MS[settings.keepUnlocked];
    await keepStore().set('unlock', { jwk: await exportKey(session.key), salt: session.kdf.salt, expiresAt: ms ? Date.now() + ms : null });
  } catch { /* 키를 내보낼 수 없으면(설정을 막 바꾼 경우) 다음 잠금 해제부터 적용 */ }
}
async function tryRemembered(env) {
  const c = wantsRemember() ? await keepStore().get('unlock') : null;
  if (!c) { if (!wantsRemember()) await forget(); return null; }
  const stale = (c.expiresAt && Date.now() > c.expiresAt) || c.salt !== env.kdf.salt;
  if (!stale) {
    try { const key = await importKey(c.jwk); const { payload } = await openWithKey(env, key); const ad = adoptPayload(payload); return { key, kdf: env.kdf, accounts: ad.accounts, deleted: ad.deleted }; }
    catch { /* 아래에서 지우고 비밀번호를 묻는다 */ }
  }
  await forget();
  return null;
}

// ---------- 클라우드 동기화 (구글 드라이브) ----------
// 켜면 암호화된 보관소 파일 하나를 내 구글 드라이브의 앱 전용 숨김 폴더에 두고, 이 기기와 다른 기기(PC·안드로이드)가 서로 합친다.
// 클라우드에는 마스터 비밀번호나 키가 올라가지 않는다. 합치는 규칙은 core/sync.js, 서버와 주고받는 부분은 core/cloud.js·core/gdrive.js.
const cloud = { status: 'idle', message: '', remote: null, paint: null };
const setCloud = (status, message = '', remote = null) => { cloud.status = status; cloud.message = message; cloud.remote = remote; if (cloud.paint) cloud.paint(); };
const clientId = () => (settings.googleClientId || DEFAULT_GOOGLE_CLIENT_ID).trim();
const redirectUrl = () => `https://${extensionId()}.chromiumapp.org/`;
let memToken = null; // 접근 토큰: 디스크에는 쓰지 않고 메모리(와 브라우저 세션 저장소)에만 둔다
const tokenCache = { get: async () => memToken || (await sessionStore.get('gtoken')), set: async (k, v) => { memToken = v; await sessionStore.set('gtoken', v); } };
const clearGoogleToken = () => { memToken = null; return sessionStore.remove('gtoken'); };
const tokenSource = createTokenSource({ getClientId: clientId, getRedirectUrl: redirectUrl, launch: launchAuth, cache: tokenCache });
const makeProvider = (interactive) => new DriveProvider({ getToken: () => tokenSource(interactive), onUnauthorized: clearGoogleToken });
const CLOUD_ERRORS = {
  NO_CLIENT_ID: '구글 클라이언트 ID가 설정되지 않았습니다.',
  AUTH: '구글 로그인이 필요합니다. 관리 페이지의 "클라우드 연결" 메뉴에서 "지금 동기화"를 눌러 다시 연결하세요.',
  DENIED: '구글 연결이 허용되지 않았거나 로그인 창이 닫혔습니다.',
  FORBIDDEN: '구글 드라이브가 요청을 거부했습니다. 구글 클라우드의 Drive API 사용 설정과 drive.appdata 권한, 테스트 사용자 등록을 확인하세요.',
  CONFLICT: '다른 기기와 동시에 바뀌었습니다. 잠시 뒤 다시 시도해 주세요.',
  BAD_DATA: '클라우드에 있는 파일이 올바른 형식이 아닙니다.',
  NETWORK: '인터넷에 연결하지 못했습니다.',
};
const cloudErrText = (e) => CLOUD_ERRORS[e && e.code] || (e && e.message) || '동기화하지 못했습니다.';

let syncing = false, syncAgain = false, syncTimer = null;
async function syncNow({ interactive = false } = {}) {
  if (!session || !settings.cloudEnabled) return;
  if (syncing) { syncAgain = true; return; }
  syncing = true; setCloud('syncing');
  try {
    if (settings.cloudReplacePending) { // 비밀번호를 바꾼 뒤 클라우드 교체에 실패했던 경우: 먼저 마무리
      await replaceRemote(session, makeProvider(interactive));
      settings.cloudReplacePending = false;
    }
    const r = await syncOnce(session, makeProvider(interactive));
    if (r.status === 'other-vault') { setCloud('other-vault', '', r.remote); return; }
    if (r.merged && r.merged.changedLocal) { applyMerged(session, r.merged); await save({ sync: false }); if (redrawList) redrawList(); }
    settings.cloudLastSync = Date.now(); await saveSettings();
    setCloud('ok');
  } catch (e) {
    setCloud(['AUTH', 'NO_CLIENT_ID', 'DENIED'].includes(e && e.code) ? 'needs-login' : 'error', cloudErrText(e));
  } finally {
    syncing = false;
    if (syncAgain) { syncAgain = false; scheduleSync(); }
  }
}
// 저장 직후에는 잠깐 모아서(여러 번 연달아 바꿔도 한 번만) 동기화한다. 팝업은 곧 닫힐 수 있어 더 짧게 기다린다.
function scheduleSync() { if (!session || !settings.cloudEnabled) return; clearTimeout(syncTimer); syncTimer = setTimeout(() => syncNow(), mode === 'popup' ? 500 : 3000); }
const cloudKick = () => { if (settings.cloudEnabled) syncNow(); };

// 클라우드의 보관소를 이 기기의 보관소로 삼는다. 이 기기에 계정이 있으면 합친다.
async function adoptRemote(remote, password) {
  const local = session ? { accounts: session.accounts, deleted: session.deleted || [] } : null;
  const r = await adoptCloudVault({ remote, password, local, extractable: wantsRemember() });
  if (r.changedRemote) await makeProvider(false).write(r.env, remote); // 올리는 데 실패하면 이 기기는 아직 바꾸지 않는다
  markOwn(r.env); await storage.set('vault', r.env);
  session = { key: r.key, kdf: r.kdf, accounts: r.accounts, deleted: r.deleted };
  await forget(); await remember(); armIdle();
  settings.cloudEnabled = true; settings.cloudLastSync = Date.now(); await saveSettings();
  setCloud('ok'); if (redrawList) redrawList();
}

const CLOUD_STATUS = { idle: '대기 중', syncing: '동기화하는 중...', ok: '동기화됨', 'needs-login': '구글 로그인이 필요합니다', 'other-vault': '클라우드에 다른 보관소가 있습니다', error: '오류' };

// 복사 버튼이 붙은 읽기 전용 칸 (눌러서 선택하거나 [복사] 버튼)
function copyRow(value) {
  const i = h('input', { type: 'text', value, readonly: '' }); i.addEventListener('focus', () => i.select());
  const b = h('button', { class: 'ghost', type: 'button' }, '복사');
  b.addEventListener('click', async (e) => {
    e.preventDefault();
    try { await navigator.clipboard.writeText(value); b.textContent = '복사됨 ✓'; } catch { i.select(); b.textContent = '직접 복사하세요'; }
    setTimeout(() => (b.textContent = '복사'), 1800);
  });
  return h('div', { class: 'copyrow' }, i, b);
}
const extLink = (href, text) => h('a', { class: 'linkbtn', href, target: '_blank', rel: 'noopener noreferrer' }, text + ' ↗');

// 상태 + 연결하기
function cloudConnectCard() {
  const idInput = h('input', { type: 'text', value: settings.googleClientId || '', placeholder: '예: 123456789-abcdef.apps.googleusercontent.com', autocomplete: 'off', spellcheck: 'false' });
  const statusEl = h('p', { class: 'cloud-status' }), adoptBox = h('div'), out = h('div');
  const connectBtn = h('button', { class: 'primary' }), offBtn = h('button', { class: 'ghost' }, '연결 해제');
  let adoptPwInput = null;
  const adoptForm = () => {
    const pw = h('input', { type: 'password', autocomplete: 'off' });
    adoptPwInput = pw;
    const go = h('button', { class: 'primary', onclick: async () => {
      if (!pw.value) return show(out, '클라우드 보관소의 마스터 비밀번호를 입력해 주세요.');
      go.disabled = true; show(out, '합치는 중입니다... (1~2초)', 'ok');
      try { await adoptRemote(cloud.remote, pw.value); show(out, '클라우드 보관소와 합쳤습니다. 이 기기의 마스터 비밀번호가 클라우드 보관소의 비밀번호로 바뀌었습니다.', 'ok'); }
      catch (e) { show(out, e && e.code ? cloudErrText(e) : (e.message || '합치지 못했습니다.')); go.disabled = false; }
    } }, '합치기');
    return h('div', {}, h('div', { class: 'warn' }, '클라우드에 이미 다른 보관소가 있습니다. 다른 기기에서 새로 만들었거나 마스터 비밀번호를 바꾼 경우예요. 그 보관소의 마스터 비밀번호를 입력하면 이 기기의 계정을 합치고, 이 기기의 마스터 비밀번호도 그 비밀번호로 바뀝니다.'), field('클라우드 보관소의 마스터 비밀번호', pw), go);
  };
  const paint = () => {
    const on = settings.cloudEnabled, last = settings.cloudLastSync ? new Date(settings.cloudLastSync).toLocaleString('ko-KR') : '없음';
    statusEl.textContent = on ? `상태: ${CLOUD_STATUS[cloud.status] || ''}${cloud.message ? ' — ' + cloud.message : ''} · 마지막 동기화: ${last}` : '상태: 꺼져 있음 (이 브라우저 안에만 저장 중)';
    statusEl.className = 'cloud-status ' + (!on ? 'off' : cloud.status === 'ok' ? 'good' : ['error', 'needs-login', 'other-vault'].includes(cloud.status) ? 'bad' : '');
    connectBtn.textContent = on ? (cloud.status === 'other-vault' ? '클라우드 보관소와 합치기' : '지금 동기화') : '구글 드라이브 연결'; offBtn.hidden = !on;
    adoptBox.replaceChildren(...(on && cloud.status === 'other-vault' ? [adoptForm()] : []));
  };
  cloud.paint = paint;
  connectBtn.addEventListener('click', async () => {
    const id = idInput.value.trim(), on = settings.cloudEnabled;
    if (on && cloud.status === 'other-vault') { adoptBox.scrollIntoView({ behavior: 'smooth', block: 'nearest' }); if (adoptPwInput) adoptPwInput.focus(); return; }
    if (!id && !DEFAULT_GOOGLE_CLIENT_ID) return show(out, '클라이언트 ID가 없습니다. 아래 고급 설정을 펼쳐 클라이언트 ID를 입력해 주세요.');
    if (!on) {
      let granted = false;
      try { granted = await cloudPermission.request(); } catch (e) { return show(out, e.message || '권한을 요청하지 못했습니다.'); } // 버튼을 누른 직후에 해야 한다
      if (!granted) return show(out, '브라우저의 권한 요청을 허용하지 않아 연결하지 못했습니다. 다시 눌러서 "허용"을 선택해 주세요.');
      settings.cloudEnabled = true;
    }
    if (id !== settings.googleClientId) { settings.googleClientId = id; await clearGoogleToken(); }
    await saveSettings(); out.replaceChildren(); paint();
    await syncNow({ interactive: true });
    if (cloud.status === 'ok') show(out, '동기화했습니다.', 'ok'); else if (cloud.status === 'other-vault') show(out, '클라우드에 다른 보관소가 있습니다. 아래 합치기 폼에서 클라우드 보관소의 마스터 비밀번호를 입력해 주세요.'); else show(out, cloud.message || '동기화하지 못했습니다.');
  });
  offBtn.addEventListener('click', async () => {
    settings.cloudEnabled = false; await saveSettings(); await clearGoogleToken();
    try { await cloudPermission.remove(); } catch { /* 무시 */ }
    setCloud('idle'); show(out, '연결을 해제했습니다. 구글 드라이브에 올려 둔 파일은 그대로 남아 있습니다.', 'ok');
  });
  paint();
  return card('연결하기',
    statusEl,
    DEFAULT_GOOGLE_CLIENT_ID ? null : h('details', { class: 'adv' }, h('summary', {}, '고급 설정: 클라이언트 ID (개발자 배포 시 숨김)'), h('p', { class: 'hint tight' }, '배포 빌드에서는 이 칸이 없습니다. 개인 빌드에서만 입력합니다.'), field('구글 클라이언트 ID', idInput)),
    h('div', { class: 'btns' }, connectBtn, offBtn), out, adoptBox);
}

// PC ↔ 휴대폰 동기화 순서 (안드로이드 앱의 "동기화 방법" 과 같은 내용)
function cloudHowToCard() {
  const p = (...k) => h('p', { class: 'hint tight' }, ...k);
  const step = (n, text) => h('li', {}, h('b', {}, n + '단계'), ' ', ...text);
  return card('동기화 방법',
    p('같은 구글 계정으로 연결한 PC와 휴대폰은 같은 목록을 봅니다. 한쪽에서 바꾸면 다른 쪽에도 반영돼요.'),
    h('ol', { class: 'plain' },
      step(1, ['PC에서 연결: 왼쪽 메뉴의 ', h('b', {}, '클라우드 연결'), ' → ', h('b', {}, '구글 드라이브 연결'), '을 누르고 구글 계정을 고릅니다.']),
      step(2, ['PC에서 확인: 상태가 ', h('b', {}, '동기화됨'), '이면 PC의 계정이 드라이브에 올라간 것입니다. PC에서 계정을 추가해도 자동으로 올라갑니다.']),
      step(3, ['휴대폰에서 연결: 휴대폰 앱의 ', h('b', {}, '클라우드'), ' 탭 → ', h('b', {}, '구글 드라이브 연결'), '을 누르고, PC에서 쓴 것과 ', h('b', {}, '같은 구글 계정'), '을 고릅니다.']),
      step(4, ['비밀번호 입력: 휴대폰이 ', h('b', {}, '클라우드 보관소의 마스터 비밀번호'), '를 물어보면 PC의 마스터 비밀번호를 입력합니다. 이제 휴대폰 비밀번호도 그 비밀번호로 맞춰집니다.']),
      step(5, ['확인: 잠시 뒤 휴대폰의 ', h('b', {}, '계정'), ' 탭을 보면 PC에서 추가한 계정이 보입니다. 안 보이면 ', h('b', {}, '지금 동기화'), '를 누르세요.'])),
    p('이후에는 각 기기에서 계정을 추가하거나 지우면 서로 자동으로 반영됩니다. 앱을 열 때, 저장했을 때, 5분마다 한 번씩 맞춰집니다.'),
    p('반대로 휴대폰에서 먼저 연결해도 됩니다. 순서가 바뀌어도 같은 구글 계정이면 목록은 하나로 합쳐집니다.'));
}

// 자주 막히는 경우 (안드로이드 앱의 "안 될 때" 와 같은 내용)
function cloudTroubleCard() {
  const p = (...k) => h('p', { class: 'hint tight' }, ...k);
  return card('안 될 때',
    h('ul', { class: 'plain' },
      h('li', {}, h('b', {}, '"구글 로그인이 필요합니다"'), '가 뜨면 ', h('b', {}, '지금 동기화'), '를 눌러 다시 로그인하세요.'),
      h('li', {}, h('b', {}, '"클라우드에 다른 보관소가 있습니다"'), '가 뜨면 다른 기기 보관소의 마스터 비밀번호를 입력하고 ', h('b', {}, '합치기'), '를 누르세요. 양쪽 계정이 하나로 합쳐지고, 비밀번호는 마지막으로 바꾼 기기 쪽으로 맞춰집니다.'),
      h('li', {}, '비밀번호를 바꾼 기기가 있으면, 다른 기기에서는 다음 동기화 때 새 비밀번호를 한 번 입력해야 합니다.'),
      h('li', {}, '한쪽에서 지운 계정은 다른 쪽에서도 지워집니다. 동기화는 백업을 대신하지 못하니, 중요한 계정은 가끔 백업 파일도 만들어 두세요.')));
}

// 이게 뭔가요? (쉬운 설명)
function cloudAboutCard() {
  const p = (...k) => h('p', { class: 'hint tight' }, ...k);
  return card('클라우드 연결이 뭔가요?',
    p('내 OTP 목록을 ', h('b', {}, '구글 드라이브에 암호로 잠가서'), ' 보관해 두고, PC와 휴대폰이 같은 목록을 쓰게 해 주는 기능이에요.'),
    p('한쪽에서 계정을 추가하거나 지우면 다른 기기에도 자동으로 반영되고, 컴퓨터를 바꿔도 목록을 쉽게 가져올 수 있어요.'),
    h('h3', {}, '안전한가요?'),
    h('ul', { class: 'plain' },
      h('li', {}, '드라이브에는 암호로 잠긴 파일 하나만 올라가요. 마스터 비밀번호는 어디에도 올라가지 않아서 구글도 내용을 볼 수 없어요.'),
      h('li', {}, '이 프로그램은 내 드라이브의 다른 파일은 볼 수 없어요. 이 프로그램 전용 숨김 폴더만 쓸 수 있어요.'),
      h('li', {}, '다만 구글 계정이 해킹되면 암호화된 파일을 가져가서 비밀번호를 계속 대입해 볼 수 있어요. 그래서 마스터 비밀번호는 길게(12자 이상 권장) 정하고, 다른 곳에는 쓰지 않는 걸로 하세요.')),
    h('h3', {}, '꼭 써야 하나요?'),
    p('아니요. 켜지 않으면 지금처럼 이 브라우저 안에만 저장되고, 인터넷으로 아무것도 보내지 않아요. 휴대폰과 같이 쓰고 싶을 때만 켜세요.'));
}

// 새 기기: 보관소를 새로 만들지 않고, 다른 기기에서 동기화해 둔 클라우드 보관소를 가져온다.
function cloudRestoreBox() {
  const idInput = h('input', { type: 'text', value: settings.googleClientId || '', placeholder: '예: 123456789-abcdef.apps.googleusercontent.com', autocomplete: 'off', spellcheck: 'false' });
  const pw = h('input', { type: 'password', autocomplete: 'off' }), out = h('div');
  const btn = h('button', { onclick: async () => {
    const id = idInput.value.trim();
    if (!id && !DEFAULT_GOOGLE_CLIENT_ID) return show(out, '클라이언트 ID를 입력해 주세요.');
    if (!pw.value) return show(out, '클라우드 보관소의 마스터 비밀번호를 입력해 주세요.');
    btn.disabled = true;
    try {
      let granted = false; try { granted = await cloudPermission.request(); } catch (e) { throw new Error(e.message || '권한을 요청하지 못했습니다.'); }
      if (!granted) throw new Error('브라우저의 권한 요청을 허용하지 않아 연결하지 못했습니다. 다시 눌러서 "허용"을 선택해 주세요.');
      if (id !== settings.googleClientId) { settings.googleClientId = id; await clearGoogleToken(); }
      show(out, '구글에 연결하는 중입니다...', 'ok');
      const remote = await makeProvider(true).read();
      if (!remote) throw new Error('이 구글 계정의 드라이브에 동기화된 보관소가 없습니다. 먼저 다른 기기에서 "클라우드 연결"을 켜 주세요.');
      show(out, '암호 키를 계산하는 중입니다... (1~2초)', 'ok');
      const r = await adoptCloudVault({ remote, password: pw.value, local: null, extractable: wantsRemember() });
      markOwn(r.env); await storage.set('vault', r.env);
      session = { key: r.key, kdf: r.kdf, accounts: r.accounts, deleted: r.deleted };
      settings.cloudEnabled = true; settings.cloudLastSync = Date.now(); await saveSettings();
      await remember(); armIdle(); viewList();
    } catch (e) { session = null; show(out, cloudErrText(e)); btn.disabled = false; }
  } }, '구글 드라이브에서 가져오기');
  return h('section', { class: 'card' }, h('h2', {}, '구글 드라이브에서 가져오기'),
    h('p', { class: 'hint' }, '다른 컴퓨터에서 "클라우드 연결"을 해 두었다면 새 보관소를 만들지 말고 여기서 가져오세요. 클라우드 보관소의 마스터 비밀번호가 이 기기의 마스터 비밀번호가 됩니다.'),
    DEFAULT_GOOGLE_CLIENT_ID ? null : field('이 브라우저의 리디렉션 주소', copyRow(redirectUrl())),
    DEFAULT_GOOGLE_CLIENT_ID ? null : field('구글 클라이언트 ID (다른 컴퓨터에서 쓰던 것)', idInput),
    field('클라우드 보관소의 마스터 비밀번호', pw), btn, out);
}

// 중복(같은 서비스·계정 이름) 처리: policy 'skip' = 건너뜀, 'replace' = 새 값으로 덮어씀
function merge(list, policy = 'skip') {
  const index = new Map(session.accounts.map((a) => [accountKey(a), a]));
  let added = 0, replaced = 0, skipped = 0;
  for (const raw of list) {
    let a; try { a = normalizeAccount(raw); } catch { skipped++; continue; }
    const k = accountKey(a), ex = index.get(k);
    if (ex) {
      if (policy === 'replace') { const oc = ex.counter; Object.assign(ex, a); stamp(ex); if (ex.type === 'hotp' && (ex.counter !== oc || !Number.isFinite(ex.counterAt))) stampCounter(ex); replaced++; }
      else skipped++;
      continue;
    }
    const t = Date.now();
    const rec = { ...a, id: crypto.randomUUID(), favorite: raw.favorite === true, createdAt: t, updatedAt: t, ...(a.type === 'hotp' ? { counterAt: t } : {}) };
    session.accounts.push(rec); index.set(k, rec); added++;
  }
  return { added, replaced, skipped };
}
function sorted() {
  const base = [...session.accounts];
  if (settings.sortMode === 'name') base.sort((x, y) => (x.issuer + x.label).localeCompare(y.issuer + y.label, 'ko'));
  return [...base.filter((a) => a.favorite), ...base.filter((a) => !a.favorite)];
}

// ---------- 화면 틀: 관리 페이지는 왼쪽 메뉴 + 카드, 팝업은 좁은 한 줄 구성 ----------
const card = (titleText, ...kids) => (mode === 'page'
  ? h('section', { class: 'card' }, titleText ? h('h2', {}, titleText) : null, ...kids)
  : h('div', { class: 'sect' }, titleText ? h('h2', {}, titleText) : null, ...kids));
const wide = (labelEl) => { labelEl.classList.add('wide'); return labelEl; }; // 폼 격자에서 한 줄을 다 쓰는 칸
// 머리말: 팝업은 로고 제목 + 버튼 줄, 관리 페이지는 큰 제목 + 설명 + 오른쪽 버튼
function head(titleText, subtitle, actions = [], brand = false) {
  if (mode === 'popup') return h('div', { class: 'top' }, brand ? title() : h('h1', {}, titleText), ...actions);
  return h('div', { class: 'pagehead' },
    h('div', { class: 'ph-title' }, h('h1', {}, titleText), subtitle ? h('p', { class: 'sub' }, subtitle) : null),
    h('div', { class: 'ph-actions' }, ...actions));
}
const NAV = [['list', '계정', 'vpn_key', () => viewList()], ['add', '계정 추가', 'add', () => viewAdd()], ['general', '설정', 'settings', () => viewSettings('general')],
  ['backup', '백업·복원', 'swap_vert', () => viewSettings('backup')], ['cloud', '클라우드 연결', 'cloud', () => viewSettings('cloud')], ['security', '보안', 'security', () => viewSettings('security')], ['diag', '자가 진단', 'task_alt', () => viewSettings('diag')]];
const pageFoot = () => h('div', { class: 'foot' }, h('a', { href: 'https://sites.google.com/view/otpvault', target: '_blank', rel: 'noopener noreferrer' }, '개인정보처리방침'), h('span', {}, '© 2026 Donian. All rights reserved.'));
function frame(active, ...children) {
  const body = children.flat().filter(Boolean);
  if (mode !== 'page') return root.append(...body);
  const side = h('aside', { class: 'side' },
    h('div', { class: 'side-brand', title: 'OTP Vault' }, h('img', { src: LOGO, alt: 'OTP Vault', width: '40', height: '40' }), version() ? h('span', { class: 'ver' }, 'v' + version()) : null),
    h('nav', {}, NAV.map(([key, label, ic, go]) => h('button', { class: 'nav' + (key === active ? ' on' : ''), title: label, 'aria-current': key === active ? 'page' : 'false', onclick: go }, h('span', { class: 'pill' }, icon(ic)), label))),
    h('div', { class: 'side-foot' }, h('span', {}, `계정 ${session ? session.accounts.length : 0}개`), ib('lock', '잠금', lock)));
  root.append(h('div', { class: 'shell' }, side, h('main', { class: 'main' }, ...body, pageFoot())));
}
const authBrand = () => h('div', { class: 'auth-brand' }, h('img', { src: LOGO, alt: 'OTP Vault', width: '56', height: '56' }), h('h1', {}, 'OTP Vault'), version() ? h('span', { class: 'ver' }, 'v' + version()) : null);

// ---------- 시작 / 생성 / 잠금 해제 ----------
async function start() {
  await loadSettings();
  const env = await storage.get('vault');
  if (!env) return viewCreate();
  const hit = await tryRemembered(env);
  if (hit) { session = hit; armIdle(); viewList(); cloudKick(); return; }
  viewUnlock(env);
}

function restoreBox() {
  const file = h('input', { type: 'file', accept: '.json,application/json' });
  const pw = h('input', { type: 'password', autocomplete: 'off' });
  const rOut = h('div');
  const btn = h('button', { onclick: async () => {
    btn.disabled = true; show(rOut, '백업 파일을 확인하는 중입니다... (1~2초)', 'ok');
    try {
      const { payload } = await openVault(await readJsonFile(file.files[0]), pw.value, 'otp-vault-backup');
      const { env, key } = await createVault(pw.value, { accounts: [] }, 'otp-vault', wantsRemember());
      session = { key, kdf: env.kdf, accounts: [] };
      const r = merge(payload.accounts);
      await save(); await markBackedUp(); await remember(); armIdle(); viewList(); // 백업 비밀번호가 이 보관소의 마스터 비밀번호가 된다
      notify('복원을 완료했습니다', `계정 ${session.accounts.length}개를 복원했습니다.${r.skipped ? ` (${r.skipped}개는 올바르지 않아 건너뜀)` : ''} 백업 비밀번호가 이 보관소의 마스터 비밀번호가 되었습니다.`);
    } catch (e) { session = null; report(rOut, false, '백업을 복원하지 못했습니다', e.message + ' (보관소는 만들어지지 않았습니다)'); btn.disabled = false; }
  } }, '백업으로 복원');
  return h('section', { class: 'card' }, h('h2', {}, '백업 파일로 복원'), h('p', { class: 'hint' }, '이전에 내보낸 백업 파일과 그 비밀번호로 계정을 되돌립니다. 이 비밀번호가 새 보관소의 마스터 비밀번호가 됩니다.'), field('백업 파일', file), field('백업 비밀번호', pw), btn, rOut);
}

function viewCreate() {
  clear();
  const pw = h('input', { type: 'password', autocomplete: 'new-password' });
  const pw2 = h('input', { type: 'password', autocomplete: 'new-password' });
  const out = h('div');
  const btn = h('button', { class: 'primary', onclick: async () => {
    if (pw.value.length < 10) return show(out, '비밀번호는 10자 이상으로 정해 주세요.');
    if (pw.value !== pw2.value) return show(out, '두 비밀번호가 서로 다릅니다.');
    btn.disabled = true;
    try {
      show(out, '암호 키를 계산하는 중입니다... (1~2초)', 'ok');
      const { env, key } = await createVault(pw.value, { accounts: [] }, 'otp-vault', wantsRemember());
      markOwn(env); await storage.set('vault', env);
      session = { key, kdf: env.kdf, accounts: [] };
      await remember(); armIdle(); viewList();
    } catch (e) { show(out, e.message); btn.disabled = false; }
  } }, '보관소 만들기');
  pw2.addEventListener('keydown', (e) => e.key === 'Enter' && !btn.disabled && btn.click());
  const warn = h('div', { class: 'warn' }, '마스터 비밀번호를 잊으면 개발자도 복구할 수 없습니다. 반드시 안전한 곳에 따로 적어 두세요. 모든 데이터는 이 브라우저 안에만 암호화되어 저장되며, 클라우드 동기화를 켜지 않는 한 어디로도 전송되지 않습니다.');
  if (mode === 'page') {
    root.append(h('div', { class: 'auth' }, authBrand(), h('div', { class: 'auth-grid' },
      cloudRestoreBox(), h('section', { class: 'card' }, h('h2', {}, '새 보관소 만들기'), warn, field('마스터 비밀번호 (10자 이상)', pw), field('비밀번호 확인', pw2), btn, out), restoreBox()), pageFoot()));
    return;
  }
  root.append(h('div', { class: 'top' }, title()), warn, field('마스터 비밀번호 (10자 이상)', pw), field('비밀번호 확인', pw2), btn, out,
    h('p', { class: 'hint' }, '백업 파일로 복원하려면 ', h('a', { href: '#', onclick: (e) => { e.preventDefault(); openManagePage(); } }, '관리 페이지'), '를 여세요.'));
}

function viewUnlock(env) {
  clear();
  const pw = h('input', { type: 'password', autocomplete: 'current-password' });
  const out = h('div');
  const go = async () => {
    if (btn.disabled) return; // 계산 중에 Enter를 또 눌러도 한 번만 실행
    btn.disabled = true;
    try {
      show(out, '암호 키를 계산하는 중입니다... (1~2초)', 'ok');
      let { payload, key } = await openVault(env, pw.value, 'otp-vault', wantsRemember());
      let kdf = env.kdf;
      const ad = adoptPayload(payload);
      if (kdf.name !== KDF_ARGON2) { // 이전 버전 보관소: 같은 비밀번호로 Argon2id 방식으로 자동 업그레이드
        show(out, '보안 방식을 Argon2id로 업그레이드하는 중입니다... (한 번만)', 'ok');
        const up = await createVault(pw.value, { accounts: ad.accounts, deleted: ad.deleted }, 'otp-vault', wantsRemember());
        markOwn(up.env); await storage.set('vault', up.env); key = up.key; kdf = up.env.kdf;
      }
      session = { key, kdf, accounts: ad.accounts, deleted: ad.deleted };
      await remember(); armIdle(); viewList(); cloudKick();
    } catch (e) { show(out, e.message); btn.disabled = false; pw.select(); }
  };
  const btn = h('button', { class: 'primary', onclick: go }, '잠금 해제');
  pw.addEventListener('keydown', (e) => e.key === 'Enter' && go());
  const sure = h('input', { type: 'text', placeholder: '삭제' });
  const del = h('button', { class: 'danger', onclick: async () => {
    if (sure.value.trim() !== '삭제') return show(out, '확인을 위해 "삭제"라고 입력해 주세요.');
    await storage.remove('vault'); await forget(); viewCreate();
  } }, '보관소 영구 삭제');
  const forgot = h('details', {}, h('summary', {}, '비밀번호를 잊었나요?'),
    h('p', { class: 'hint' }, '비밀번호를 복구할 방법은 없습니다. 이 보관소를 삭제하면 이 브라우저에 저장된 OTP가 모두 사라집니다. 백업 파일과 그 비밀번호가 있다면 삭제 후 관리 페이지에서 복원할 수 있습니다.'),
    field('계속하려면 "삭제"를 입력', sure), del);
  if (mode === 'page') root.append(h('div', { class: 'auth narrow' }, authBrand(), h('section', { class: 'card' }, h('h2', {}, '잠금 해제'), field('마스터 비밀번호', pw), btn, out, forgot), pageFoot()));
  else root.append(h('div', { class: 'top' }, title()), field('마스터 비밀번호', pw), btn, out, forgot);
  pw.focus();
}

// ---------- 목록 ----------
// 작업(복사·수정·삭제 등)을 버튼으로 만든다. fn은 true를 돌려주면 "아직 확인 중"이라는 뜻(메뉴를 닫지 않음).
function actBtn(act, cls = '', after) {
  const lbl = h('span', {}, act.label);
  const setLabel = (t) => { act.label = t; lbl.textContent = t; };
  return h('button', { class: (cls + (act.danger ? ' danger' : '')).trim(), title: act.title || act.label, onclick: async (e) => {
    e.stopPropagation();
    const keep = await act.fn(setLabel);
    if (after) after(keep);
  } }, icon(act.icon), lbl);
}
// 팝업의 "더보기" 메뉴 (화면 끝에 닿으면 위쪽으로 열린다)
let menuEl = null;
const closeMenu = () => { if (menuEl) { menuEl.remove(); menuEl = null; } };
document.addEventListener('pointerdown', (e) => { if (menuEl && !menuEl.contains(e.target) && !e.target.closest?.('.ib.more')) closeMenu(); }, true);
document.addEventListener('keydown', (e) => e.key === 'Escape' && closeMenu());
function openMenu(anchor, acts) {
  if (menuEl && menuEl.anchor === anchor) return closeMenu();
  closeMenu();
  const el = h('div', { class: 'menu', role: 'menu' }, acts.map((act) => actBtn(act, '', (keep) => { if (!keep) closeMenu(); })));
  el.anchor = anchor; el.style.visibility = 'hidden';
  document.body.append(el); menuEl = el;
  const r = anchor.getBoundingClientRect(), mh = el.offsetHeight, mw = el.offsetWidth;
  let top = r.bottom + 2; if (top + mh > innerHeight - 8) top = Math.max(8, r.top - mh - 2);
  el.style.top = top + 'px'; el.style.left = Math.max(8, Math.min(r.right - mw, innerWidth - mw - 8)) + 'px'; el.style.visibility = '';
}

function viewList() {
  clear(); armIdle();
  const search = h('input', { type: 'search', placeholder: '계정 검색', 'aria-label': '계정 검색' });
  const searchBar = h('div', { class: 'searchbar' }, icon('search'), search);
  const list = h('div', { class: 'list' }), toast = h('div', { class: 'toast', role: 'status' }), subEl = h('span');
  let rows = [], toastTimer;
  const cache = new Map(); // 계정 id -> { counter, raw }: 다시 그릴 때 코드가 비어 보이지 않게 한다
  const flash = (t) => { toast.textContent = t; clearTimeout(toastTimer); toastTimer = setTimeout(() => (toast.textContent = ''), 1800); };
  const copyCode = async (code) => {
    if (!code.dataset.raw) return flash('코드를 계산하는 중입니다. 잠시 후 다시 눌러 주세요.');
    try { await navigator.clipboard.writeText(code.dataset.raw); flash('복사했습니다'); } catch { flash('복사하지 못했습니다'); }
  };
  const move = async (a, dir) => {
    const order = sorted(), i = order.indexOf(a), j = i + dir;
    if (j < 0 || j >= order.length || !!order[j].favorite !== !!a.favorite) return;
    [order[i], order[j]] = [order[j], order[i]];
    session.accounts = order; await save(); draw();
  };
  // 브라우저 대화상자(confirm)는 팝업에서 동작이 브라우저마다 달라서, 화면 안에서 두 번 눌러 확인한다.
  const deleteAction = (a) => {
    let armed = false, timer;
    return { icon: 'delete', label: '삭제', danger: true, title: '두 번 눌러 삭제', fn: async (setLabel) => {
      if (!armed) { armed = true; setLabel('정말 삭제?'); flash('한 번 더 누르면 삭제됩니다. 서비스에서 OTP를 다시 설정하기 전에는 복구할 수 없습니다.'); timer = setTimeout(() => { armed = false; setLabel('삭제'); }, 4000); return true; }
      clearTimeout(timer); session.deleted = markDeleted(session.deleted, a); session.accounts = session.accounts.filter((x) => x.id !== a.id); await save(); draw();
    } };
  };
  const update = async () => {
    const now = Math.floor(Date.now() / 1000);
    for (const r of rows) {
      const a = r.a;
      if (a.type === 'hotp') { // 횟수 기반: 카운터가 바뀔 때만 다시 계산
        if (r.counter !== a.counter) {
          r.counter = a.counter;
          try { const raw = await hotp(decodeBase32(a.secret), a.counter, a); r.code.dataset.raw = raw; r.code.textContent = formatCode(raw); cache.set(a.id, { counter: a.counter, raw }); }
          catch { r.code.textContent = '오류'; }
        }
        r.sec.textContent = '카운터 ' + a.counter;
        continue;
      }
      const c = Math.floor(now / a.period);
      if (c !== r.counter) {
        r.counter = c;
        try { const raw = await totp(decodeBase32(a.secret), now, a); r.code.dataset.raw = raw; r.code.textContent = formatCode(raw); cache.set(a.id, { counter: c, raw }); }
        catch { r.code.textContent = '오류'; }
      }
      const left = a.period - (now % a.period);
      r.sec.textContent = left + '초';
      r.bar.style.strokeDashoffset = String(100 - left / a.period * 100);
      r.el.classList.toggle('low', left <= 5); // 마지막 5초는 빨갛게
    }
  };
  function draw() {
    closeMenu();
    list.replaceChildren(); rows = [];
    subEl.textContent = `총 ${session.accounts.length}개 · ${settings.sortMode === 'name' ? '이름순' : '사용자 지정'} · 즐겨찾기(★)가 위에 표시됩니다`;
    const q = search.value.trim().toLowerCase();
    const items = sorted().filter((a) => !q || (a.issuer + ' ' + a.label).toLowerCase().includes(q));
    if (!items.length) list.append(h('div', { class: 'empty' }, icon(session.accounts.length ? 'search' : 'vpn_key'),
      h('p', { class: 'hint' }, session.accounts.length ? '검색 결과가 없습니다.' : (mode === 'page' ? '등록된 계정이 없습니다. "계정 추가"를 눌러 등록하세요.' : '등록된 계정이 없습니다. 위의 + 버튼으로 등록하세요.'))));
    const canMove = mode === 'page' && settings.sortMode === 'custom' && !q;
    for (const a of items) {
      const isH = a.type === 'hotp';
      const code = h('div', { class: 'code', ...(mode === 'page' ? { title: '클릭하면 복사', onclick: () => copyCode(code) } : {}) }, '------');
      const sec = h('span', { class: 'sec' });
      const { svg, bar } = isH ? { svg: null, bar: null } : ring();
      const lead = h('div', { class: 'lead' }, svg, avatar(a));
      const nameEl = h('div', { class: 'name', title: (a.issuer ? a.issuer + ' · ' : '') + a.label },
        h('b', {}, h('span', { class: 't' }, a.issuer || '(서비스 이름 없음)'), mode === 'popup' && a.favorite ? icon('star') : null), h('span', {}, a.label));
      const toggleFav = async () => { a.favorite = !a.favorite; stamp(a); await save(); draw(); };
      const nextAct = { icon: 'skip_next', label: '다음 번호', title: '서비스에서 인증에 성공한 뒤 눌러 다음 번호로 넘깁니다', fn: async () => { a.counter += 1; stampCounter(a); await save(); draw(); flash('다음 번호로 넘겼습니다'); } };
      const editAct = { icon: 'edit', label: '수정', fn: () => viewEdit(a) };
      let row;
      if (mode === 'page') {
        const star = h('button', { class: 'ib star' + (a.favorite ? ' on' : ''), title: '즐겨찾기', 'aria-label': '즐겨찾기', 'aria-pressed': String(!!a.favorite), onclick: toggleFav }, icon(a.favorite ? 'star' : 'star_border'));
        const btns = [...(isH ? [nextAct] : []), { icon: 'content_copy', label: '복사', fn: () => copyCode(code) }, editAct, deleteAction(a)].map((x) => actBtn(x, 'ghost'));
        if (canMove) btns.push(ib('arrow_upward', '위로', () => move(a, -1), 'sm'), ib('arrow_downward', '아래로', () => move(a, 1), 'sm'));
        row = h('div', { class: 'row' + (isH ? ' hotp' : '') }, h('div', { class: 'head' }, lead, nameEl, star), h('div', { class: 'cw' }, code, sec), h('div', { class: 'btns' }, btns));
      } else {
        const favAct = { icon: a.favorite ? 'star' : 'star_border', label: a.favorite ? '즐겨찾기 해제' : '즐겨찾기', fn: toggleFav };
        const menuActs = [...(isH ? [nextAct] : []), favAct, editAct, deleteAction(a)];
        const more = ib('more_vert', '더보기', (e) => { e.stopPropagation(); openMenu(more, menuActs); }, 'more');
        row = h('div', { class: 'row' + (isH ? ' hotp' : ''), tabindex: '0', title: '클릭하면 복사', onclick: () => copyCode(code),
          onkeydown: (e) => { if (e.target === e.currentTarget && (e.key === 'Enter' || e.key === ' ')) { e.preventDefault(); copyCode(code); } } },
        lead, nameEl, h('div', { class: 'cw' }, code, sec), more);
      }
      list.append(row);
      const hit = cache.get(a.id);
      if (hit) { code.dataset.raw = hit.raw; code.textContent = formatCode(hit.raw); }
      rows.push({ a, el: row, code, sec, bar, counter: hit ? hit.counter : -1 });
    }
    update();
  }
  search.addEventListener('input', draw);
  redrawList = draw;
  const nag = !snoozed && backupNag();
  const nagEl = nag ? h('div', { class: 'warn' }, nag + (mode === 'page' ? ' 백업 없이 확장프로그램을 지우거나 PC를 초기화하면 모든 OTP를 잃습니다.' : ' 백업 없이 지우면 OTP를 모두 잃습니다.'),
    h('div', { class: 'btns' },
      h('button', { class: 'ghost', onclick: mode === 'popup' ? openManagePage : () => viewSettings('backup') }, '백업하기'),
      h('button', { class: 'ghost', onclick: () => { snoozed = true; viewList(); } }, '나중에'))) : null;
  if (mode === 'page') {
    const addBtn = h('button', { class: 'primary', onclick: viewAdd }, icon('add'), '계정 추가');
    frame('list', head('계정', subEl, [searchBar, addBtn]), nagEl, list, toast);
  } else {
    const showSearch = session.accounts.length > 4; // 계정이 적을 때는 검색창을 숨겨 공간을 아낀다
    root.append(h('div', { class: 'top' }, title(), ib('add', '계정 추가', viewAdd), ib('settings', '관리 페이지 열기', openManagePage), ib('lock', '잠금', lock)),
      ...[nagEl, showSearch ? searchBar : null].filter(Boolean), list, toast);
  }
  draw();
  tick = setInterval(update, 1000);
  handlePendingQr(); // 화면에서 드래그로 읽은 QR이 기다리고 있으면 추가 여부를 묻는다 (관리 페이지에서만)
}

// ---------- 추가 / 수정 ----------
const algoSelect = (v) => { const s = h('select', {}, ['SHA1', 'SHA256', 'SHA512'].map((x) => h('option', { value: x }, x))); s.value = v; return s; };
const digitSelect = (v) => { const s = h('select', {}, [6, 7, 8, 9, 10].map((x) => h('option', { value: String(x) }, String(x)))); s.value = String(v); return s; };

function viewAdd() {
  clear(); armIdle();
  const out = h('div');
  const add = async (raw) => {
    try {
      const a = normalizeAccount(raw);
      if (merge([a]).added !== 1) throw new Error('같은 서비스·계정 이름이 이미 등록되어 있습니다.');
      await save(); viewList();
    } catch (e) { show(out, e.message); }
  };
  const fromText = async (text) => {
    if (/^otpauth-migration:/i.test(text.trim())) { // Google Authenticator "계정 내보내기" QR: 여러 계정이 한 번에 들어 있다
      const r = parseMigration(text), res = merge(r.accounts); await save();
      return show(out, `Google Authenticator에서 ${res.added}개를 추가했고 ${res.skipped + r.skipped}개는 건너뛰었습니다(중복 또는 지원하지 않는 항목). 내보내기 QR이 여러 장이면 나머지 QR도 같은 방법으로 가져오세요. 끝나면 "취소"를 눌러 목록으로 돌아가세요.`, 'ok');
    }
    await add(parseOtpauth(text));
  };
  const fromImage = async (blob) => { show(out, 'QR을 읽는 중...', 'ok'); try { await fromText(await scanQr(blob)); } catch (e) { show(out, e.message); } };
  const qrFile = h('input', { type: 'file', accept: 'image/*' });
  qrFile.addEventListener('change', () => qrFile.files[0] && fromImage(qrFile.files[0]));
  onPaste = (e) => { const f = [...(e.clipboardData?.files || [])].find((x) => x.type.startsWith('image/')); if (f) { e.preventDefault(); fromImage(f); } };
  document.addEventListener('paste', onPaste);
  const uri = h('input', { type: 'text', placeholder: 'otpauth://totp/...', autocomplete: 'off' });
  uri.dataset.nospace = '1';
  const issuer = h('input', { type: 'text' }), label = h('input', { type: 'text' }), secret = h('input', { type: 'text', autocomplete: 'off' });
  secret.dataset.nospace = '1';
  const algo = algoSelect('SHA1'), digits = digitSelect(6), period = h('input', { type: 'number', value: '30', min: '1', max: '3600' });
  const typeSel = h('select', {}, h('option', { value: 'totp' }, 'TOTP (시간 기반 — 대부분의 서비스)'), h('option', { value: 'hotp' }, 'HOTP (횟수 기반 — 드묾)'));
  typeSel.value = 'totp';
  const counter = h('input', { type: 'number', value: '0', min: '0' });
  const addRaw = () => add({ type: typeSel.value, counter: counter.value, issuer: issuer.value, label: label.value, secret: secret.value, algorithm: algo.value, digits: digits.value, period: period.value });
  if (mode === 'page') {
    frame('add', head('계정 추가', '아래 방법 중 하나로 등록하세요. 서비스 화면의 QR을 캡처(Win+Shift+S)해서 이 페이지에 붙여넣기(Ctrl+V)하는 방법이 가장 쉽습니다.', [h('button', { onclick: viewList }, '취소')]),
      out,
      h('div', { class: 'cards add-grid' },
        h('div', { class: 'stack' },
          screenQrSection(),
          card('방법 2. QR 이미지 파일', field('QR 이미지 파일 (PNG/JPG)', qrFile), h('p', { class: 'hint' }, '화면 캡처(Win+Shift+S)를 한 뒤 이 페이지에서 Ctrl+V로 붙여넣어도 됩니다. 이미지는 이 PC 안에서만 처리됩니다.')),
          card('방법 3. otpauth 주소', field('주소 (Google Authenticator 내보내기 주소도 가능)', uri), h('button', { class: 'primary', onclick: () => fromText(uri.value).catch((e) => show(out, e.message)) }, '주소로 등록'))),
        card('방법 4. 비밀키 직접 입력',
          h('div', { class: 'fgrid' }, wide(field('서비스 이름 (예: GitHub)', issuer)), wide(field('계정 이름 (예: me@example.com)', label)), wide(field('비밀키 (Base32)', secret)),
            wide(field('방식', typeSel)), field('알고리즘', algo), field('자릿수', digits), field('주기(초, TOTP만)', period), field('카운터 (HOTP만)', counter)),
          h('button', { class: 'primary', onclick: addRaw }, '직접 입력으로 등록'),
          h('p', { class: 'hint' }, '비밀키와 QR은 다른 사람에게 보내거나 공개된 곳에 올리지 마세요.'))));
  } else {
    const fileHint = h('p', { class: 'hint' }, 'QR 이미지는 ', h('a', { href: '#', onclick: (e) => { e.preventDefault(); openManagePage(); } }, '관리 페이지'), '에서 가져올 수 있습니다. (팝업은 파일 선택 시 닫힙니다)');
    const panels = {
      screen: () => screenQrSection(),
      uri: () => h('div', {}, field('주소 (Google Authenticator 내보내기 주소도 가능)', uri), h('button', { class: 'primary', onclick: () => fromText(uri.value).catch((e) => show(out, e.message)) }, '주소로 등록')),
      manual: () => h('div', {},
        h('div', { class: 'fgrid' }, wide(field('서비스 이름 (예: GitHub)', issuer)), wide(field('계정 이름 (예: me@example.com)', label)), wide(field('비밀키 (Base32)', secret)), wide(field('방식', typeSel)),
          field('알고리즘', algo), field('자릿수', digits), field('주기(초, TOTP만)', period), field('카운터 (HOTP만)', counter)),
        h('button', { class: 'primary', onclick: addRaw }, '직접 입력으로 등록'),
        h('p', { class: 'hint' }, '비밀키와 QR은 다른 사람에게 보내거나 공개된 곳에 올리지 마세요.')),
      file: () => fileHint,
    };
    const TABS = [['screen', '화면 QR'], ['uri', '주소'], ['manual', '직접 입력'], ['file', '이미지']];
    const panel = h('div'), seg = h('div', { class: 'seg', role: 'tablist' });
    const pick = (key) => {
      for (const b of seg.children) b.classList.toggle('on', b.dataset.key === key);
      panel.replaceChildren(panels[key]());
    };
    for (const [key, label] of TABS) seg.append(h('button', { 'data-key': key, role: 'tab', onclick: () => pick(key) }, label));
    root.append(h('div', { class: 'top' }, ib('arrow_back', '취소', viewList), h('h1', {}, '계정 추가')), seg, panel, out);
    pick('screen');
  }
}

function viewEdit(a) {
  clear(); armIdle();
  const out = h('div');
  const issuer = h('input', { type: 'text', value: a.issuer }), label = h('input', { type: 'text', value: a.label });
  const algo = algoSelect(a.algorithm), digits = digitSelect(a.digits), period = h('input', { type: 'number', value: String(a.period), min: '1', max: '3600' });
  const secret = h('input', { type: 'text', autocomplete: 'off', placeholder: '새 비밀키 (비워 두면 그대로)' });
  secret.dataset.nospace = '1';
  const isH = a.type === 'hotp', counter = h('input', { type: 'number', value: String(a.counter || 0), min: '0' });
  const saveBtn = h('button', { class: 'primary', onclick: async () => {
    try {
      const n = normalizeAccount({ type: a.type, counter: counter.value, issuer: issuer.value, label: label.value, secret: secret.value.trim() || a.secret, algorithm: algo.value, digits: digits.value, period: period.value });
      if (session.accounts.some((x) => x.id !== a.id && accountKey(x) === accountKey(n))) throw new Error('같은 서비스·계정 이름이 이미 있습니다.');
      const oc = a.counter; Object.assign(a, n); stamp(a); if (isH && a.counter !== oc) stampCounter(a);
      await save(); viewList();
    } catch (e) { show(out, e.message); }
  } }, '저장');
  if (mode === 'page') {
    frame('list', head('계정 수정', [a.issuer, a.label].filter(Boolean).join(' · '), [h('button', { onclick: viewList }, '취소')]),
      h('div', { class: 'narrow-card' }, card('', h('div', { class: 'fgrid' }, field('서비스 이름', issuer), field('계정 이름', label), field('알고리즘', algo), field('자릿수', digits),
        isH ? field('카운터 (서비스와 어긋났을 때 맞춤)', counter) : field('주기(초)', period), wide(field('비밀키', secret))), saveBtn, out)));
  } else {
    root.append(h('div', { class: 'top' }, ib('arrow_back', '취소', viewList), h('h1', {}, '계정 수정')),
      h('div', { class: 'fgrid' }, wide(field('서비스 이름', issuer)), wide(field('계정 이름', label)), field('알고리즘', algo), field('자릿수', digits),
        wide(isH ? field('카운터 (서비스와 어긋났을 때 맞춤)', counter) : field('주기(초)', period)), wide(field('비밀키', secret))),
      saveBtn, out);
  }
}

// ---------- 설정 · 백업 (관리 페이지) ----------
function viewSettings(section = 'general') {
  clear(); armIdle();
  const out = h('div');
  const lockSel = h('select', {}, [1, 5, 15, 30].map((m) => h('option', { value: String(m) }, m + '분')));
  lockSel.value = String(settings.autoLockMin);
  const sortSel = h('select', {}, h('option', { value: 'name' }, '이름순'), h('option', { value: 'custom' }, '사용자 지정 (목록에서 ↑↓로 이동)'));
  sortSel.value = settings.sortMode;
  const keepSel = h('select', {}, h('option', { value: 'off' }, '끄기 (팝업을 열 때마다 비밀번호 입력)'), h('option', { value: 'browser' }, '브라우저를 끌 때까지'),
    h('optgroup', { label: '기간 동안 유지 (브라우저를 꺼도 유지 · 키가 이 PC에 저장됨)' }, h('option', { value: '1h' }, '1시간'), h('option', { value: '8h' }, '8시간'), h('option', { value: '3d' }, '3일'), h('option', { value: '7d' }, '7일'), h('option', { value: '30d' }, '30일 (최대)')));
  keepSel.value = settings.keepUnlocked;
  const remSel = h('select', {}, h('option', { value: 'off' }, '끄기'), h('option', { value: '3d' }, '변경 후 3일'), h('option', { value: '7d' }, '변경 후 7일'), h('option', { value: '30d' }, '변경 후 30일'));
  remSel.value = settings.backupRemind;
  const themeSel = h('select', {}, h('option', { value: 'light' }, '라이트 (밝은 화면)'), h('option', { value: 'dark' }, '다크 (어두운 화면)'), h('option', { value: 'auto' }, '시스템 설정 따르기'));
  themeSel.value = settings.theme;
  const onSet = async () => {
    const keepChanged = keepSel.value !== settings.keepUnlocked;
    settings.autoLockMin = Number(lockSel.value); settings.sortMode = sortSel.value; settings.keepUnlocked = keepSel.value; settings.backupRemind = remSel.value; settings.theme = themeSel.value;
    applyTheme(); await saveSettings(); armIdle();
    if (keepChanged) { await forget(); show(out, '저장했습니다. "잠금 해제 유지"는 다음에 마스터 비밀번호를 입력해 잠금을 풀 때부터 적용됩니다.', 'ok'); }
    else show(out, '설정을 저장했습니다.', 'ok');
  };
  lockSel.addEventListener('change', onSet); sortSel.addEventListener('change', onSet); keepSel.addEventListener('change', () => {
    const next = keepSel.value;
    if (!KEEP_DISK.has(next) || KEEP_DISK.has(settings.keepUnlocked)) return onSet(); // 디스크에 키를 새로 두게 될 때만 확인
    confirmBox('브라우저를 꺼도 잠금 해제를 유지할까요?',
      '선택한 기간 동안 암호 키가 이 PC의 브라우저 저장소(디스크)에 저장됩니다.\n그 기간에는 PC나 브라우저 프로필 파일을 가져간 사람이 마스터 비밀번호 없이 OTP를 열 수 있습니다.\n나 혼자 쓰는 PC에서만 쓰고, 공용 PC에서는 쓰지 마세요. 잠금 버튼을 누르면 저장된 키가 바로 지워집니다.',
      '이해했고 사용', onSet, () => { keepSel.value = settings.keepUnlocked; });
  }); remSel.addEventListener('change', onSet); themeSel.addEventListener('change', onSet);

  const cur = h('input', { type: 'password', autocomplete: 'current-password' });
  const n1 = h('input', { type: 'password', autocomplete: 'new-password' }), n2 = h('input', { type: 'password', autocomplete: 'new-password' });
  const pwOut = h('div'), expOut = h('div'), impOut = h('div');
  const makeBackupDownload = async () => {
    const env = await seal(session.key, { format: 'otp-vault-backup', kdf: session.kdf }, { accounts: session.accounts });
    const d = new Date(), p = (x) => String(x).padStart(2, '0'), name = `otp-vault-backup-${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}.json`;
    download(name, JSON.stringify(env, null, 2));
    await markBackedUp();
    return name;
  };
  const pwBtn = h('button', { onclick: async () => {
    pwBtn.disabled = true; show(pwOut, '변경하는 중입니다... (1~2초)', 'ok');
    try {
      if (n1.value.length < 10) throw new Error('새 비밀번호는 10자 이상이어야 합니다.');
      if (n1.value !== n2.value) throw new Error('새 비밀번호 두 칸이 서로 다릅니다.');
      await openVault(await storage.get('vault'), cur.value); // 현재 비밀번호 확인
      if (settings.cloudEnabled) { // 다른 기기에서 바뀐 내용이 사라지지 않도록 먼저 합친 뒤에 바꾼다
        await syncNow();
        if (cloud.status !== 'ok') throw new Error('클라우드와 먼저 동기화하지 못해 비밀번호를 바꾸지 않았습니다. ' + (cloud.message || '"클라우드 연결" 메뉴에서 "지금 동기화"를 눌러 연결 상태를 확인하세요.'));
      }
      const { env, key } = await createVault(n1.value, { accounts: session.accounts, deleted: session.deleted || [] }, 'otp-vault', wantsRemember()); // 새 salt로 다시 암호화
      markOwn(env); await storage.set('vault', env); session.key = key; session.kdf = env.kdf;
      await forget(); await remember();
      settings.passwordChangedAt = Date.now(); await saveSettings();
      let cloudNote = '';
      if (settings.cloudEnabled) { // 클라우드 보관소도 새 비밀번호로 교체. 다른 기기는 다음 동기화 때 새 비밀번호를 한 번 입력한다
        try { await replaceRemote(session, makeProvider(false)); settings.cloudLastSync = Date.now(); } catch { settings.cloudReplacePending = true; cloudNote = ' 클라우드 보관소는 아직 교체하지 못했습니다. "클라우드 연결" 메뉴에서 "지금 동기화"를 눌러 마무리하세요.'; }
        await saveSettings();
      }
      cur.value = n1.value = n2.value = '';
      report(pwOut, true, '비밀번호를 바꿨습니다', '기존 백업은 바뀐 비밀번호로 불러올 수 없습니다. 백업도 새로 바뀐 비밀번호로 만드세요.' + (settings.cloudEnabled && !cloudNote ? ' 다른 기기는 다음 동기화 때 새 비밀번호를 한 번 입력하면 됩니다.' : '') + cloudNote);
      confirmBox('백업을 만드세요', '비밀번호가 변경되었으니 백업도 새로 바뀐 비밀번호로 만드세요. 기존 백업은 바뀐 비밀번호로 불러올 수 없습니다. 지금 백업하면 안전한 곳에 보관할 수 있습니다.', '백업 확인', async () => { try { await makeBackupDownload(); } catch (e) { show(pwOut, e.message); } }, null, '나중에');
    } catch (e) { report(pwOut, false, '비밀번호를 바꾸지 못했습니다', e.message); }
    pwBtn.disabled = false;
  } }, '비밀번호 변경');

  const file = h('input', { type: 'file', accept: '.json,application/json' }), bpw = h('input', { type: 'password', autocomplete: 'off' });
  const policy = h('select', {}, h('option', { value: 'skip' }, '건너뛰기 (기존 유지)'), h('option', { value: 'replace' }, '덮어쓰기 (백업 값으로 교체)'));
  const exportBtn = h('button', { class: 'primary', onclick: async () => {
    try {
      const name = await makeBackupDownload();
      report(expOut, true, '백업 파일을 저장했습니다', `파일 이름: ${name} (브라우저의 다운로드 폴더를 확인하세요). 계정 ${session.accounts.length}개가 들어 있고 현재 마스터 비밀번호로 암호화되어 있습니다.`);
    } catch (e) { report(expOut, false, '백업 파일을 만들지 못했습니다', e.message); }
  } }, '암호화 백업 내보내기');
  const importBtn = h('button', { class: 'primary', onclick: async () => {
    importBtn.disabled = true; show(impOut, '백업 파일을 확인하는 중입니다... (1~2초)', 'ok');
    try {
      const { payload } = await openVault(await readJsonFile(file.files[0]), bpw.value, 'otp-vault-backup');
      const r = merge(payload.accounts, policy.value); await save();
      report(impOut, true, '백업을 가져왔습니다', `${r.added}개 추가, ${r.replaced}개 덮어씀, ${r.skipped}개 건너뜀(중복 또는 올바르지 않음). 현재 계정은 모두 ${session.accounts.length}개입니다.`);
    } catch (e) { report(impOut, false, '백업을 가져오지 못했습니다', e.message + ' (아무것도 가져오지 않았습니다)'); }
    importBtn.disabled = false;
  } }, '백업 가져오기');

  const diagOut = h('div', { class: 'diag' }), diagNote = h('div');
  let diagText = '';
  const paint = (items) => {
    const s = summarize(items);
    diagOut.replaceChildren(h('div', { class: 'dsum ' + (s.fail ? 'bad' : 'good') }, `${s.fail ? '✗' : '✓'} 전체 결과: 통과 ${s.pass} · 실패 ${s.fail} · 참고 ${s.info}${s.fail ? '' : ' — 모두 정상'}`),
      ...items.map((i) => h('div', { class: 'dl' }, h('span', { class: 'tag ' + (i.ok === true ? 'ok' : i.ok === false ? 'fail' : 'info') }, i.ok === true ? '[통과]' : i.ok === false ? '[실패]' : '[참고]'), ' ' + i.name + (i.detail ? ' — ' + i.detail : ''))));
  };
  const diagCopy = h('button', { class: 'ghost', onclick: async () => {
    if (!diagText) return show(diagNote, '먼저 "진단 실행"을 눌러 주세요.');
    try { await navigator.clipboard.writeText(diagText); show(diagNote, '✓ 진단 결과를 복사했습니다.', 'ok'); } catch { show(diagNote, '복사하지 못했습니다. 위 내용을 직접 선택해 복사하세요.'); }
  } }, '결과 복사');
  const diagBtn = h('button', { onclick: async () => {
    diagBtn.disabled = true; diagNote.replaceChildren(); diagOut.replaceChildren(h('div', { class: 'dl' }, '진단 중... (몇 초 걸립니다)'));
    try { const items = await runDiagnostics({ storage, sessionStore, manifest }); diagText = formatReport(items); paint(items); }
    catch (e) { diagOut.replaceChildren(h('div', { class: 'dsum bad' }, '✗ 진단 실패: ' + e.message)); }
    diagBtn.disabled = false;
  } }, '진단 실행');
  const lastBackup = `마지막 백업: ${settings.lastBackupAt ? new Date(settings.lastBackupAt).toLocaleString('ko-KR') : '없음'}`;
  const bullets = (items) => h('ul', { class: 'plain' }, items.map((t) => h('li', {}, t)));
  const pages = {
    general: () => frame('general', head('설정', '잠금·목록·백업 알림의 기본 동작을 정합니다. 바꾸면 바로 저장됩니다.'), out,
      h('div', { class: 'cards' },
        card('잠금', field('자동 잠금 (관리 페이지에서 조작이 없을 때)', lockSel), field('잠금 해제 유지 (이 PC에서 비밀번호 입력 줄이기)', keepSel),
          h('p', { class: 'hint' }, '켜면 비밀번호를 한 번 입력한 뒤 정한 기간 동안 팝업을 열 때 다시 묻지 않습니다. "브라우저를 끌 때까지"는 암호 키를 디스크가 아닌 브라우저 메모리에만 두며 브라우저를 끄면 사라집니다. 1시간~30일은 브라우저를 껐다 켜도 기간이 유지되도록 암호 키를 이 PC의 브라우저 저장소(디스크)에 저장하므로, 그 기간에는 PC나 브라우저 프로필 파일을 가져간 사람이 비밀번호 없이 OTP를 열 수 있습니다. 기간을 정하면 자동 잠금은 적용되지 않으며, 잠금 버튼을 누르거나 기간이 끝나면 저장된 키가 지워집니다. 자리를 비울 때는 Win+L로 PC를 잠그세요. 공용 PC에서는 끄세요.')),
        card('화면·목록·알림', field('화면 테마', themeSel), field('목록 정렬', sortSel), field('백업 알림 (아직 백업하지 않은 변경이 있을 때)', remSel),
          h('p', { class: 'hint' }, `${lastBackup} · 암호화 방식: ${session.kdf.name}`)))),
    backup: () => frame('backup', head('백업·복원', `${lastBackup} · 현재 계정 ${session.accounts.length}개`),
      h('div', { class: 'cards' },
        card('백업 내보내기', h('div', { class: 'warn' }, '확장프로그램을 삭제하거나 브라우저 프로필·PC를 초기화하면 보관소가 사라집니다. 백업 파일을 별도 장소에 보관하세요. 다른 브라우저(Chrome ↔ Edge ↔ Firefox)로 옮길 때도 이 파일을 쓰며, 같은 마스터 비밀번호로 복원합니다.'), exportBtn, expOut),
        card('백업 가져오기 (기존 계정에 합침)', h('p', { class: 'hint' }, '가져오기 전에 현재 상태를 먼저 백업해 두는 것을 권장합니다. 백업 파일이 손상되었거나 비밀번호가 틀리면 아무것도 가져오지 않습니다.'),
          field('백업 파일', file), field('백업 비밀번호', bpw), field('같은 서비스·계정 이름이 있을 때', policy), importBtn, impOut))),
    security: () => frame('security', head('보안', '마스터 비밀번호를 바꾸고, 이 프로그램이 지켜 주는 것과 못 막는 것을 확인합니다.'),
      h('div', { class: 'cards' },
        card('마스터 비밀번호 변경', settings.cloudEnabled ? h('div', { class: 'warn' }, '중요: 클라우드 보관소의 비밀번호는 마지막으로 비밀번호를 바꾼 기기의 비밀번호와 동일합니다. 지금 바꾸면 클라우드 보관소도 이 비밀번호로 교체되며, 다른 기기는 다음 동기화 때 이 새 비밀번호를 한 번 입력해야 열립니다. 기존 백업은 바뀐 비밀번호로 불러올 수 없으니, 비밀번호가 변경되었으니 백업도 새로 바뀐 비밀번호로 만드세요. 다른 기기에서 쓰는 비밀번호를 모른다면 바꾸지 마세요.') : null, field('현재 비밀번호', cur), field('새 비밀번호 (10자 이상)', n1), field('새 비밀번호 확인', n2), pwBtn, pwOut),
        card('보안 안내', h('div', { class: 'warn' }, '중요: 마스터 비밀번호를 잃어버리면 복구할 수 없습니다. 개발자도 모르고, 구글 드라이브 동기화를 해도 비밀번호를 모르면 앱에 로그인할 수 없습니다. 마스터 비밀번호는 잃어버리지 않게 안전한 곳에 따로 기록해 두세요.'), h('h3', {}, '왜 마스터 비밀번호가 중요한가요?'),
          h('ul', { class: 'plain' },
            h('li', {}, '보관소는 마스터 비밀번호로 만든 키로 암호화됩니다. 개발자도 이 비밀번호를 모르고, 서버에도 저장되지 않습니다.'),
            h('li', {}, '구글 로그인은 암호화된 파일을 옮길 뿐 열쇠가 아닙니다. 구글 계정으로 로그인해도 비밀번호 없이는 보관소를 열 수 없고, 구글 계정이 털려도 비밀번호 없이는 OTP를 볼 수 없습니다.'),
            h('li', {}, '비밀번호를 잃으면 복구할 방법이 없습니다. 안전한 곳에 따로 기록해 두세요.')),
          h('h3', {}, '지켜 주는 것'),
          bullets(['서버·계정 없이 이 브라우저 안에만 저장', '마스터 비밀번호로 암호화 (Argon2id + AES-256-GCM)', '클라우드 동기화를 켜지 않는 한 어떤 데이터도 외부로 전송하지 않음 (켜면 암호화된 보관소만 내 구글 드라이브로)']),
          h('h3', {}, '막을 수 없는 것'),
          bullets(['PC의 악성코드·키로거, 브라우저 자체 침해', '잠금이 풀려 있는 동안의 메모리 접근, 클립보드 감시', '가짜 사이트에 번호를 입력하게 만드는 실시간 피싱 (서비스가 지원하면 Passkey도 함께 쓰세요)', '마스터 비밀번호 분실: 복구할 방법이 없으니 백업과 함께 안전한 곳에 적어 두세요'])))),
    cloud: () => frame('cloud', head('클라우드 연결', '구글 드라이브로 PC와 휴대폰이 같은 OTP 목록을 쓰게 합니다. 쓰지 않아도 지금처럼 문제없이 쓸 수 있어요.'),
      h('div', { class: 'stack narrow-card' }, cloudConnectCard(), cloudHowToCard(), cloudTroubleCard(), cloudAboutCard())),
    diag: () => frame('diag', head('자가 진단', '이 브라우저에서 핵심 기능(암호화·OTP 계산·저장소·QR 판독 등)이 실제로 동작하는지 확인합니다. 계정 데이터는 건드리지 않습니다.'),
      card('진단', h('p', { class: 'hint' }, '문제가 있으면 결과를 복사해 개발자에게 보내 주세요.'), h('div', { class: 'btns' }, diagBtn, diagCopy), diagNote, diagOut)),
  };
  (pages[section] || pages.general)();
}

if (mode === 'page') onSessionChange((ch) => { if (ch[PENDING_KEY] && ch[PENDING_KEY].newValue && session) handlePendingQr(); });
if (mode === 'page') setInterval(() => { if (session && settings.cloudEnabled) syncNow(); }, 5 * 60 * 1000);
start();
