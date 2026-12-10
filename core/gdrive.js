// 구글 드라이브(앱 전용 폴더 appDataFolder)를 클라우드 저장소로 쓰는 부분.
//  - 권한 범위는 drive.appdata 하나뿐이다: 이 앱이 만든 숨김 폴더에만 접근하고 사용자의 다른 드라이브 파일은 볼 수 없다.
//  - 로그인은 브라우저의 launchWebAuthFlow(Chrome·Edge 공통)로 받은 접근 토큰을 쓰고, 토큰은 디스크가 아닌 메모리(sessionStore)에만 둔다.
export const DRIVE_SCOPE = 'https://www.googleapis.com/auth/drive.appdata';
export const SYNC_FILE_NAME = 'otp-vault-sync.json';
const API = 'https://www.googleapis.com/drive/v3';
const UPLOAD = 'https://www.googleapis.com/upload/drive/v3';

export class CloudError extends Error { constructor(code, message) { super(message || code); this.code = code; } }

export function buildAuthUrl({ clientId, redirectUrl, silent = false }) {
  const p = new URLSearchParams({ client_id: clientId, response_type: 'token', redirect_uri: redirectUrl, scope: DRIVE_SCOPE });
  if (silent) p.set('prompt', 'none'); // 사용자 화면 없이 조용히 토큰만 받아 본다
  return 'https://accounts.google.com/o/oauth2/v2/auth?' + p.toString();
}

// 로그인이 끝나고 돌아온 주소(#access_token=...)에서 토큰을 꺼낸다.
export function parseAuthRedirect(url) {
  const u = new URL(url);
  const q = new URLSearchParams(u.hash ? u.hash.slice(1) : u.search.slice(1));
  const err = q.get('error');
  if (err) throw new CloudError(err === 'access_denied' ? 'DENIED' : 'AUTH', err);
  const token = q.get('access_token');
  if (!token) throw new CloudError('AUTH', 'no token');
  const scope = q.get('scope');
  if (scope && !scope.split(' ').includes(DRIVE_SCOPE)) throw new CloudError('DENIED', 'scope not granted');
  return { token, expiresAt: Date.now() + (Number(q.get('expires_in')) || 3600) * 1000 };
}

// 접근 토큰을 돌려주는 함수를 만든다. interactive=false 이면 화면을 띄우지 않고 조용히 시도하고, 안 되면 AUTH 오류.
export function createTokenSource({ getClientId, getRedirectUrl, launch, cache }) {
  return async function getToken(interactive = false) {
    const c = await cache.get('gtoken');
    if (c && c.token && c.expiresAt - 60000 > Date.now()) return c.token;
    const clientId = getClientId();
    if (!clientId) throw new CloudError('NO_CLIENT_ID');
    let url;
    try { url = await launch(buildAuthUrl({ clientId, redirectUrl: getRedirectUrl(), silent: !interactive }), interactive); }
    catch (e) { throw new CloudError(interactive ? 'DENIED' : 'AUTH', e && e.message); }
    if (!url) throw new CloudError(interactive ? 'DENIED' : 'AUTH');
    const t = parseAuthRedirect(url);
    await cache.set('gtoken', t);
    return t.token;
  };
}

export class DriveProvider {
  constructor({ getToken, onUnauthorized = async () => {}, fetchFn = (...a) => fetch(...a) }) { this.getToken = getToken; this.onUnauthorized = onUnauthorized; this.fetchFn = fetchFn; }

  async _call(url, init = {}) {
    const token = await this.getToken();
    let res;
    try { res = await this.fetchFn(url, { ...init, headers: { ...(init.headers || {}), Authorization: 'Bearer ' + token } }); }
    catch (e) { throw new CloudError('NETWORK', e && e.message); }
    if (res.status === 401) { await this.onUnauthorized(); throw new CloudError('AUTH', 'HTTP 401'); }
    if (!res.ok) throw new CloudError(res.status === 403 ? 'FORBIDDEN' : 'HTTP', 'HTTP ' + res.status + ' ' + (await res.text().catch(() => '')).slice(0, 200));
    return res;
  }

  async read() {
    const q = encodeURIComponent(`name = '${SYNC_FILE_NAME}'`);
    const list = await (await this._call(`${API}/files?spaces=appDataFolder&q=${q}&orderBy=createdTime&pageSize=10&fields=files(id,version)`)).json();
    const f = list.files && list.files[0]; // 두 기기가 동시에 처음 만들어 둘이 생겼다면 가장 먼저 만든 것을 쓴다
    if (!f) return null;
    const text = await (await this._call(`${API}/files/${f.id}?alt=media`)).text();
    let env; try { env = JSON.parse(text); } catch { throw new CloudError('BAD_DATA'); }
    if (!env || typeof env !== 'object' || !env.kdf || !env.cipher) throw new CloudError('BAD_DATA');
    return { env, id: f.id, version: f.version };
  }

  async write(env, base) {
    const body = JSON.stringify(env);
    if (base && base.id) {
      const cur = await (await this._call(`${API}/files/${base.id}?fields=version`)).json();
      if (String(cur.version) !== String(base.version)) throw new CloudError('CONFLICT'); // 읽은 뒤에 다른 기기가 올렸다
      const j = await (await this._call(`${UPLOAD}/files/${base.id}?uploadType=media&fields=id,version`, { method: 'PATCH', headers: { 'Content-Type': 'application/json' }, body })).json();
      return { id: j.id, version: j.version };
    }
    const boundary = 'otpvault' + Math.random().toString(36).slice(2);
    const meta = JSON.stringify({ name: SYNC_FILE_NAME, parents: ['appDataFolder'], mimeType: 'application/json' });
    const multipart = `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${meta}\r\n--${boundary}\r\nContent-Type: application/json\r\n\r\n${body}\r\n--${boundary}--`;
    const j = await (await this._call(`${UPLOAD}/files?uploadType=multipart&fields=id,version`, { method: 'POST', headers: { 'Content-Type': `multipart/related; boundary=${boundary}` }, body: multipart })).json();
    return { id: j.id, version: j.version };
  }
}
