"""빌드: 루트의 확장 파일들을 브라우저별 폴더(dist/)로 복사하고 zip을 만든다. 외부 패키지 필요 없음."""
import copy, json, shutil, struct, zlib, zipfile
from pathlib import Path

ROOT = Path(__file__).parent
DIST = ROOT / "dist"
FILES = [
    "app.js", "background.js", "logo.js", "manage.html", "popup.html", "qrscan.js", "style.css",
    "content/qr-select.js", "platform/api.js",
    "core/account.js", "core/argon2.js", "core/base32.js", "core/cloud.js", "core/config.js",
    "core/crypto.js", "core/diagnostics.js", "core/gdrive.js", "core/migration.js", "core/qr.js",
    "core/screenqr.js", "core/sync.js", "core/totp.js", "core/uri.js",
    "icons/icon16.png", "icons/icon32.png", "icons/icon48.png", "icons/icon128.png",
    "LICENSE", "THIRD_PARTY_NOTICES.md",
]

def png(n):
    rows = []
    c, r_out = (n - 1) / 2, n * 0.2
    for y in range(n):
        row = bytearray([0])
        for x in range(n):
            dx, dy = abs(x - c), abs(y - c)
            ex, ey = max(dx - (c - r_out), 0), max(dy - (c - r_out), 0)
            inside = ex * ex + ey * ey <= r_out * r_out
            d = ((x - c) ** 2 + (y - c) ** 2) ** 0.5
            if not inside: px = (0, 0, 0, 0)
            elif n * 0.27 <= d <= n * 0.38: px = (232, 238, 249, 255)
            elif d <= n * 0.12: px = (119, 183, 255, 255)
            else: px = (29, 79, 134, 255)
            row += bytes(px)
        rows.append(bytes(row))
    def chunk(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", n, n, 8, 6, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(b"".join(rows))) + chunk(b"IEND", b"")

(ROOT / "icons").mkdir(exist_ok=True)
for n in (16, 32, 48, 128):  # 실제 아이콘(tools/make_icons.py로 생성)이 없을 때만 임시 아이콘을 만든다
    f = ROOT / "icons" / f"icon{n}.png"
    if not f.exists(): f.write_bytes(png(n))

chrome = json.loads((ROOT / "manifest.json").read_text(encoding="utf-8"))
firefox = copy.deepcopy(chrome)
firefox["background"] = {"scripts": ["background.js"], "type": "module"}
firefox["browser_specific_settings"] = {"gecko": {
    "id": "otp-vault@local.example", "strict_min_version": "140.0",
    "data_collection_permissions": {"required": ["none"]}}}
TARGETS = {"chrome-edge": chrome, "firefox": firefox}

shutil.rmtree(DIST, ignore_errors=True)
for name, data in TARGETS.items():
    out = DIST / name
    for rel in FILES:
        dst = out / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(ROOT / rel, dst)
    (out / "manifest.json").write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
    with zipfile.ZipFile(DIST / f"otp-vault-{name}-{data['version']}.zip", "w", zipfile.ZIP_DEFLATED) as z:
        for f in sorted(out.rglob("*")):
            if f.is_file(): z.write(f, f.relative_to(out).as_posix())
    print("built", out.relative_to(ROOT))
