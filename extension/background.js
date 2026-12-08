// 백그라운드(Chrome·Edge: 서비스 워커, Firefox: 이벤트 페이지). 보관소나 암호 키를 읽거나 만들지 않는다.
// 하는 일: (1) 내용 스크립트가 보낸 영역으로 화면을 캡처하고, 그 부분만 잘라 QR을 해독한다.
//         (2) "잠금 해제 유지" 기간이 끝난 저장된 키를 브라우저가 켜질 때 지운다. (앱 화면을 열지 않아도 디스크에 남지 않게)
import { decodeQR } from './core/qr.js';
import { createRegionHandler, mapRect, padFor, dataUrlBytes, MSG } from './core/screenqr.js';

const api = globalThis.browser ?? globalThis.chrome;

async function purgeExpiredKey() {
  try {
    const { unlock } = await api.storage.local.get('unlock');
    if (unlock && unlock.expiresAt && Date.now() > unlock.expiresAt) await api.storage.local.remove('unlock');
  } catch { /* 지우지 못해도 앱을 열 때 다시 확인해서 지운다 */ }
}
purgeExpiredKey();
api.runtime.onStartup.addListener(purgeExpiredKey);
api.runtime.onInstalled.addListener(purgeExpiredKey);

async function crop(dataUrl, rect, vw, vh, scale) {
  const img = dataUrlBytes(dataUrl);
  const bmp = await createImageBitmap(new Blob([img.bytes], { type: img.type }));
  const s = mapRect(rect, vw, vh, bmp.width, bmp.height), pad = padFor(s.w, s.h);
  const W = Math.round((s.w + 2 * pad) * scale), H = Math.round((s.h + 2 * pad) * scale);
  const cv = new OffscreenCanvas(W, H), ctx = cv.getContext('2d', { willReadFrequently: true });
  ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, W, H);
  ctx.imageSmoothingEnabled = scale < 1; // 확대할 때는 QR 모서리를 뭉개지 않는다
  ctx.drawImage(bmp, s.x, s.y, s.w, s.h, Math.round(pad * scale), Math.round(pad * scale), Math.round(s.w * scale), Math.round(s.h * scale));
  bmp.close?.();
  return ctx.getImageData(0, 0, W, H);
}

const handle = createRegionHandler({ api, crop, decode: decodeQR });
api.runtime.onMessage.addListener((msg, sender, sendResponse) => {
  if (!msg || msg.type !== MSG) return false;
  handle(msg, sender).then(sendResponse, () => sendResponse({ ok: false, error: '화면을 캡처하지 못했습니다. 확장프로그램 아이콘을 눌러 다시 시작해 주세요.' }));
  return true; // 비동기 응답
});
