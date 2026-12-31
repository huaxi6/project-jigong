#!/usr/bin/env bash
# 项目记工 APK 打包脚本（后续版本复用：改 AndroidManifest 的 versionCode/versionName、
# 在 MainActivity 的 CHANGELOG_HISTORY 顶部追加日志后重跑即可；包名
# com.xingchen.jigong 与签名密钥固定不变，可覆盖安装保留记工数据）。
# 工具链复用公司经营游戏工程的 tools/（只读引用，不改动该工程）。
set -euo pipefail
export LC_ALL=C.UTF-8 LANG=C.UTF-8
ROOT="$(cd "$(dirname "$0")" && pwd)"
TOOLS="${APK_TOOLS:-$HOME/workspace/apk-build/tools}"
export JAVA_HOME="$(echo $TOOLS/jdk-*)"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$TOOLS/android-sdk/build-tools/34.0.0"
ANDROID_JAR="$TOOLS/android-sdk/platforms/android-34/android.jar"
WORK="$ROOT/build"
KEYSTORE="$ROOT/jigong-release.keystore"
KEY_ALIAS="jigong"
# 签名密钥与口令只存本机（已在 .gitignore 排除，绝不入库）。
# 后续版本必须用同一密钥签名才能覆盖安装保留数据；缺失时报错，禁止自动生成新密钥。
KS_PASS="${KEYSTORE_PASSWORD:-}"
if [ -z "$KS_PASS" ] && [ -f "$ROOT/keystore-password.txt" ]; then
  KS_PASS="$(cat "$ROOT/keystore-password.txt")"
fi
if [ ! -f "$KEYSTORE" ] || [ -z "$KS_PASS" ]; then
  echo "缺少本机签名密钥 $KEYSTORE 或口令（keystore-password.txt / KEYSTORE_PASSWORD）" >&2
  exit 1
fi

python3 "$ROOT/tools/restore-icons.py"
rm -rf "$WORK"
mkdir -p "$WORK/assets/www" "$WORK/classes" "$WORK/dex" "$WORK/res-compiled"

# 1) 记工页面资源（www/ 原生 HTML/CSS/JS，经典脚本，虚拟 HTTPS 源与 file:// 兜底均可跑）
cp -r "$ROOT/www"/. "$WORK/assets/www/"
python3 - "$WORK" <<'PYEOF'
import pathlib, re, sys
www = pathlib.Path(sys.argv[1]) / "assets/www"
html = (www / "index.html").read_text()
for ref in re.findall(r'(?:src|href)="(\./[^"]+)"', html):
    p = www / ref[2:]
    assert p.is_file(), "missing asset referenced by index.html: " + ref
    print("asset ok:", ref, p.stat().st_size, "bytes")
PYEOF

# 2) 编译资源并链接
"$BT/aapt2" compile --dir "$ROOT/android/res" -o "$WORK/res-compiled/res.zip"
"$BT/aapt2" link -o "$WORK/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$ROOT/android/AndroidManifest.xml" \
  -A "$WORK/assets" \
  "$WORK/res-compiled/res.zip"

# 3) 编译 Java -> dex
find "$ROOT/android/src" -name '*.java' > "$WORK/sources.txt"
javac -encoding UTF-8 -source 8 -target 8 -classpath "$ANDROID_JAR" -d "$WORK/classes" @"$WORK/sources.txt"
"$BT/d8" --lib "$ANDROID_JAR" --output "$WORK/dex" $(find "$WORK/classes" -name '*.class')

# 4) dex 入包、对齐、签名
(cd "$WORK/dex" && zip -q "$WORK/unsigned.apk" classes.dex)
"$BT/zipalign" -f 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
VERSION_NAME="$(grep -o 'versionName="[^"]*"' "$ROOT/android/AndroidManifest.xml" | head -1 | cut -d'"' -f2)"
OUT="$ROOT/项目记工-v${VERSION_NAME}.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT" "$WORK/aligned.apk"

# 英文名副本（内容相同，方便传输/托管；验证走英文副本）
cp "$OUT" "$ROOT/jigong-v${VERSION_NAME}.apk"

echo "=== verify ==="
"$BT/apksigner" verify --verbose --print-certs "$ROOT/jigong-v${VERSION_NAME}.apk" | head -12
"$BT/aapt" dump badging "$ROOT/jigong-v${VERSION_NAME}.apk" | head -8
"$BT/zipalign" -c 4 "$ROOT/jigong-v${VERSION_NAME}.apk" && echo "zipalign OK"
unzip -l "$ROOT/jigong-v${VERSION_NAME}.apk"
ls -la "$OUT" "$ROOT/jigong-v${VERSION_NAME}.apk"
sha256sum "$OUT"
echo "APK=$OUT"
