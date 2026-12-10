// 클라우드 동기화 엔진. 어떤 클라우드든 provider 두 가지만 있으면 된다:
//   provider.read()            -> null(아직 없음) | { env, ... }   클라우드에 있는 암호화된 보관소
//   provider.write(env, base)  -> 올리기. base는 read()가 돌려준 값(없으면 null). 그 사이에 바뀌었으면 { code: 'CONFLICT' } 를 던진다.
// 클라우드에는 이 기기 보관소와 똑같이 암호화된 파일만 올라간다. 마스터 비밀번호와 복호화 키는 올라가지 않는다.
import { openVault, openWithKey, seal } from './crypto.js';
import { mergeVaults } from './sync.js';

const FORMAT = 'otp-vault';
const sealSession = (session, payload) => seal(session.key, { format: FORMAT, kdf: session.kdf }, payload);

// 한 번 동기화한다. 결과 status:
//   'uploaded'   클라우드가 비어 있었거나 이 기기에서 바뀐 것만 올림
//   'downloaded' 클라우드에서 바뀐 것만 가져옴 (merged.changedLocal 가 true — 호출한 쪽이 applyMerged 로 반영)
//   'merged'     양쪽 다 바뀌어 합쳐서 올림 (마찬가지로 반영 필요)
//   'same'       같은 내용
//   'other-vault' 클라우드의 보관소가 이 기기 보관소와 다른 암호화 키(다른 기기에서 새로 만들었거나 비밀번호를 바꿈)
export async function syncOnce(session, provider, { retries = 3 } = {}) {
  for (let attempt = 0; attempt < retries; attempt++) {
    const remote = await provider.read();
    const local = { accounts: session.accounts, deleted: session.deleted || [] };
    if (!remote) {
      await provider.write(await sealSession(session, local), null);
      return { status: 'uploaded', merged: null };
    }
    if (remote.env?.kdf?.salt !== session.kdf.salt) return { status: 'other-vault', remote };
    let payload;
    try { ({ payload } = await openWithKey(remote.env, session.key)); } catch { return { status: 'other-vault', remote }; }
    const merged = mergeVaults(local, payload);
    if (merged.changedRemote) {
      try { await provider.write(await sealSession(session, { accounts: merged.accounts, deleted: merged.deleted }), remote); }
      catch (e) { if (e && e.code === 'CONFLICT') continue; throw e; } // 그 사이 다른 기기가 올렸다면 처음부터 다시
    }
    const status = merged.changedRemote ? (merged.changedLocal ? 'merged' : 'uploaded') : (merged.changedLocal ? 'downloaded' : 'same');
    return { status, merged };
  }
  const err = new Error('CONFLICT'); err.code = 'CONFLICT'; throw err;
}

// 합친 결과를 메모리의 session에 반영한다. 화면이 잡고 있는 계정 객체는 그대로 두고 내용만 바꾼다.
export function applyMerged(session, merged) {
  const byId = new Map(session.accounts.map((a) => [a.id, a]));
  session.accounts = merged.accounts.map((n) => { const old = byId.get(n.id); return old ? Object.assign(old, n) : n; });
  session.deleted = merged.deleted;
}

// 클라우드의 보관소를 이 기기 보관소로 삼는다. (새 기기에서 처음 연결하거나, 다른 기기에서 비밀번호를 바꾼 경우)
// local 이 있으면 이 기기의 계정을 클라우드 보관소에 합친다. 결과의 env 는 이 기기에 저장하고,
// changedRemote 가 true 이면 같은 env 를 클라우드에도 올려야 한다.
export async function adoptCloudVault({ remote, password, local = null, extractable = false }) {
  const { payload, key } = await openVault(remote.env, password, FORMAT, extractable);
  const merged = mergeVaults(local ? { accounts: local.accounts, deleted: local.deleted || [] } : { accounts: [], deleted: [] }, payload);
  const kdf = remote.env.kdf;
  const env = await seal(key, { format: FORMAT, kdf }, { accounts: merged.accounts, deleted: merged.deleted });
  return { key, kdf, accounts: merged.accounts, deleted: merged.deleted, env, changedRemote: merged.changedRemote };
}

// 마스터 비밀번호를 바꾼 뒤: 클라우드의 보관소를 이 기기의 새 보관소로 바꿔 올린다.
// (다른 기기는 다음 동기화 때 'other-vault' 가 되어 새 비밀번호를 한 번 입력하면 된다.) 호출하기 전에 syncOnce 로 먼저 합쳐 두어야 다른 기기의 변경이 사라지지 않는다.
export async function replaceRemote(session, provider) {
  const base = await provider.read();
  await provider.write(await sealSession(session, { accounts: session.accounts, deleted: session.deleted || [] }), base);
}
