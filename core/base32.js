// RFC 4648 Base32 디코더. 잘못된 문자는 조용히 지우지 않고 오류로 처리한다.
const A = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';

export function decodeBase32(input) {
  const s = String(input).replace(/[\s-]/g, '').replace(/=+$/, '').toUpperCase();
  if (!s) throw new Error('비밀키가 비어 있습니다.');
  let bits = 0, val = 0;
  const out = [];
  for (const ch of s) {
    const i = A.indexOf(ch);
    if (i < 0) throw new Error(`사용할 수 없는 문자 '${ch}' 가 있습니다. Base32 는 A~Z 와 2~7 만 쓸 수 있어서, 0·1·8·9 는 넣을 수 없습니다. (예: 0→O 아님, 1→I 아님. 서비스가 알려준 비밀키를 그대로 붙여넣으세요)`);
    val = (val << 5) | i;
    bits += 5;
    if (bits >= 8) {
      out.push((val >>> (bits - 8)) & 255);
      bits -= 8;
      val &= (1 << bits) - 1;
    }
  }
  if (out.length < 10) throw new Error('비밀키가 너무 짧습니다. (16자 이상)');
  return Uint8Array.from(out);
}
