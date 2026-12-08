#!/usr/bin/env bash
# 微信防撤回 · LSPosed module build (no Gradle): aapt2 + javac + d8 + zipalign + apksigner
set -euo pipefail

cd "$(dirname "$0")"

ANDROID_JAR="${ANDROID_JAR:-/sdcard/Download/DSH-Go/wechat-antirecall/toolchain/android-29.jar}"
R8_JAR="${R8_JAR:-/tmp/localainotif.3NljHSXK/java/r8.jar}"
LIBXPOSED="${LIBXPOSED:-$PWD/libs/libxposed-api-102.jar}"
ZIPALIGN="${ZIPALIGN:-/usr/lib/android-sdk/build-tools/29.0.3/zipalign}"
APKSIGNER_JAR="${APKSIGNER_JAR:-/usr/lib/android-sdk/build-tools/29.0.3/apksigner.jar}"
AAPT2="${AAPT2:-aapt2}"
KEYSTORE="${KEYSTORE:-$PWD/.signing/xhsantirecall.jks}"
KS_PASS="${KS_PASS:-xhsantirecall}"
KEY_ALIAS="${KEY_ALIAS:-xhsantirecall}"
OUT_DIR="${OUT_DIR:-$PWD/dist}"

VERSION="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml)"
APK_NAME="${APK_NAME:-xhsantirecall-v${VERSION}}"

BUILD=build
rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/classes" "$BUILD/dex" "$OUT_DIR"

echo "[1/6] aapt2 compile"
"$AAPT2" compile --dir res -o "$BUILD/res.zip"

echo "[2/6] aapt2 link"
"$AAPT2" link \
    --manifest AndroidManifest.xml \
    -I "$ANDROID_JAR" \
    --java "$BUILD/gen" \
    -o "$BUILD/unsigned.apk" \
    "$BUILD/res.zip"

echo "[3/6] javac"
find src -name '*.java' | LC_ALL=C sort > "$BUILD/sources.txt"
javac --release 17 -encoding UTF-8 -Xlint:-options \
    -cp "$ANDROID_JAR:$LIBXPOSED" \
    -d "$BUILD/classes" \
    @"$BUILD/sources.txt"

echo "[4/6] d8"
find "$BUILD/classes" -name '*.class' | LC_ALL=C sort > "$BUILD/classes.txt"
java -cp "$R8_JAR" com.android.tools.r8.D8 \
    --debug \
    --min-api 26 \
    --lib "$ANDROID_JAR" \
    --classpath "$LIBXPOSED" \
    --output "$BUILD/dex" \
    @"$BUILD/classes.txt"

echo "[5/6] package (dex + META-INF/xposed)"
python3 - "$BUILD/unsigned.apk" "$PWD/META-INF/xposed" <<'EOF'
import os, sys, zipfile
apk, meta = sys.argv[1], sys.argv[2]
dex_dir = os.path.join(os.path.dirname(apk), 'dex')
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_DEFLATED) as z:
    for f in sorted(os.listdir(dex_dir)):
        if f.endswith('.dex'):
            z.write(os.path.join(dex_dir, f), f)
    for root, _, files in os.walk(meta):
        for f in sorted(files):
            full = os.path.join(root, f)
            rel = os.path.relpath(full, meta).replace('\\', '/')
            z.write(full, 'META-INF/xposed/' + rel)
print('entries:', [i.filename for i in zipfile.ZipFile(apk).infolist()])
EOF

echo "[6/6] align + sign"
"$ZIPALIGN" -f 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

if [ ! -f "$KEYSTORE" ]; then
    echo "generating keystore $KEYSTORE"
    mkdir -p "$(dirname "$KEYSTORE")"
    keytool -genkeypair -v -keystore "$KEYSTORE" -storetype PKCS12 \
        -keyalg RSA -keysize 2048 -validity 10000 -alias "$KEY_ALIAS" \
        -storepass "$KS_PASS" -keypass "$KS_PASS" \
        -dname "CN=WxNoRevoke, OU=local, O=local, L=local, ST=local, C=CN" >/dev/null 2>&1
fi

APK="$OUT_DIR/$APK_NAME.apk"
java -jar "$APKSIGNER_JAR" sign \
    --ks "$KEYSTORE" --ks-type PKCS12 \
    --ks-key-alias "$KEY_ALIAS" \
    --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
    --out "$APK" "$BUILD/aligned.apk"

java -jar "$APKSIGNER_JAR" verify --print-certs "$APK" | head -5
ls -l "$APK"
echo "OK $APK"
