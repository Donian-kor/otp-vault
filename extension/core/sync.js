// 여러 기기(PC 확장프로그램·안드로이드 앱)의 보관소를 하나로 합치는 규칙.
// 화면·저장소와 무관한 순수 함수만 모아 두어서 Node에서도 그대로 시험할 수 있다.
//
// 보관소 내용(payload)은 { accounts: [...], deleted: [{ id, at }] } 이다.
//  - 계정마다 id(고유 번호)·updatedAt(마지막으로 고친 시각)을 가진다.
//  - HOTP 계정은 카운터를 따로 관리한다: counter·counterAt(카운터를 마지막으로 바꾼 시각).
//    한 기기에서 "다음 번호"를 눌러 카운터가 올라갔는데, 다른 기기가 예전 카운터로 이름만 고쳤다고 해서
//    카운터가 되돌아가면 안 되기 때문이다. (카운터 변경은 updatedAt을 올리지 않는다.)
//  - 삭제한 계정은 deleted(삭제 기록)에 남긴다. 그래야 다른 기기에 남아 있던 계정이 되살아나지 않는다.
// 합치기 규칙
//  1) 같은 id가 양쪽에 있으면 updatedAt이 더 큰 쪽이 이긴다. (같으면 내용 비교로 양쪽이 같은 쪽을 고른다)
//  2) HOTP 카운터는 counterAt이 더 큰 쪽을 따른다.
//  3) 삭제 기록이 계정의 updatedAt 이상이면 삭제, 삭제한 뒤에 다시 고친 계정이면 살린다.
//  4) 서비스·계정 이름·비밀키가 모두 같은데 id만 다른 계정(두 기기에서 따로 등록)은 먼저 만든 쪽만 남긴다.
//  5) 1년이 지난 삭제 기록은 정리한다. (1년 넘게 동기화하지 않은 기기는 지운 계정이 되살아날 수 있다.)
// 한계: 시각은 각 기기의 시계를 믿는다. 기기 시계가 크게 틀어져 있으면 "나중에 고친 쪽" 판단이 어긋날 수 있다.
import { accountKey } from './account.js';

export const TOMBSTONE_TTL_MS = 365 * 24 * 3600 * 1000;

const stableStringify = (v) => {
  if (Array.isArray(v)) return '[' + v.map(stableStringify).join(',') + ']';
  if (v && typeof v === 'object') return '{' + Object.keys(v).sort().filter((k) => v[k] !== undefined).map((k) => JSON.stringify(k) + ':' + stableStringify(v[k])).join(',') + '}';
  return JSON.stringify(v);
};

// 보관소에서 꺼낸 내용을 현재 형식으로 맞춘다. (이전 버전 보관소에는 updatedAt·deleted가 없다)
export function adoptPayload(payload) {
  const accounts = Array.isArray(payload?.accounts) ? payload.accounts : [];
  for (const a of accounts) {
    if (!Number.isFinite(a.updatedAt)) a.updatedAt = Number.isFinite(a.createdAt) ? a.createdAt : 0;
    if (a.type === 'hotp' && !Number.isFinite(a.counterAt)) a.counterAt = a.updatedAt;
  }
  const deleted = (Array.isArray(payload?.deleted) ? payload.deleted : []).filter((d) => d && typeof d.id === 'string' && Number.isFinite(d.at)).map((d) => ({ id: d.id, at: d.at }));
  return { accounts, deleted };
}

// 고쳤을 때 시각을 찍는다. 기기 시계가 되돌아가 있어도 이전 값보다는 항상 커지게 한다.
export const stamp = (a, now = Date.now()) => { a.updatedAt = Math.max(now, (a.updatedAt || 0) + 1); return a; };
export const stampCounter = (a, now = Date.now()) => { a.counterAt = Math.max(now, (a.counterAt || 0) + 1); return a; };

// 삭제 기록을 추가한 새 목록을 돌려준다. 삭제 시각은 그 계정의 updatedAt보다 크게 한다.
export function markDeleted(list, account, now = Date.now()) {
  const rest = (list || []).filter((d) => d.id !== account.id);
  rest.push({ id: account.id, at: Math.max(now, (account.updatedAt || 0) + 1) });
  return rest;
}
export const pruneDeleted = (list, now = Date.now()) => (list || []).filter((d) => d.at >= now - TOMBSTONE_TTL_MS);

function pickRecord(l, r) {
  if (!l) return { ...r };
  if (!r) return { ...l };
  let base;
  if (l.updatedAt !== r.updatedAt) base = l.updatedAt > r.updatedAt ? l : r;
  else base = stableStringify(l) >= stableStringify(r) ? l : r;
  const out = { ...base };
  if (l.type === 'hotp' && r.type === 'hotp') {
    let cw;
    if (l.counterAt !== r.counterAt) cw = l.counterAt > r.counterAt ? l : r;
    else cw = l.counter >= r.counter ? l : r;
    out.counter = cw.counter; out.counterAt = cw.counterAt;
  }
  return out;
}

// 순서와 상관없이 내용이 같은지 비교하기 위한 문자열
export function canonical(v) {
  const accounts = [...(v.accounts || [])].sort((x, y) => (x.id < y.id ? -1 : 1));
  const deleted = [...(v.deleted || [])].sort((x, y) => (x.id < y.id ? -1 : 1));
  return stableStringify({ accounts, deleted });
}

// local(이 기기)과 remote(클라우드)를 합친다. 결과의 changedLocal / changedRemote 는
// "이 기기 보관소를 바꿔야 하는가" / "클라우드에 다시 올려야 하는가" 를 알려 준다.
export function mergeVaults(local, remote, now = Date.now()) {
  const L = adoptPayload(local), R = adoptPayload(remote);
  const lm = new Map(L.accounts.map((a) => [a.id, a])), rm = new Map(R.accounts.map((a) => [a.id, a]));
  const tomb = new Map();
  for (const d of [...L.deleted, ...R.deleted]) { const t = tomb.get(d.id); if (!t || d.at > t.at) tomb.set(d.id, { id: d.id, at: d.at }); }

  const ids = [...L.accounts.map((a) => a.id), ...R.accounts.filter((a) => !lm.has(a.id)).map((a) => a.id)]; // 이 기기의 순서를 먼저 따른다
  let accounts = [];
  for (const id of ids) {
    const w = pickRecord(lm.get(id), rm.get(id));
    const t = tomb.get(id);
    if (t) { if (t.at >= w.updatedAt) continue; tomb.delete(id); } // 삭제 기록이 더 늦으면 삭제, 삭제 뒤에 고쳤다면 살림
    accounts.push(w);
  }

  // 같은 계정을 두 기기에서 따로 등록한 경우: 먼저 만든 쪽만 남기고 나머지는 삭제 기록으로 정리
  const groups = new Map();
  for (const a of accounts) { const k = accountKey(a) + '\u0000' + a.secret; (groups.get(k) || groups.set(k, []).get(k)).push(a); }
  const drop = new Set();
  for (const g of groups.values()) {
    if (g.length < 2) continue;
    g.sort((x, y) => (x.createdAt || 0) - (y.createdAt || 0) || (x.id < y.id ? -1 : 1));
    for (const extra of g.slice(1)) { drop.add(extra.id); tomb.set(extra.id, { id: extra.id, at: Math.max(now, extra.updatedAt + 1) }); }
  }
  if (drop.size) accounts = accounts.filter((a) => !drop.has(a.id));

  const deleted = pruneDeleted([...tomb.values()], now).sort((x, y) => (x.id < y.id ? -1 : 1));
  const merged = { accounts, deleted };
  const c = canonical(merged);
  return { ...merged, changedLocal: c !== canonical(L), changedRemote: c !== canonical(R) };
}
