#!/bin/bash
# LocalAiNotif repack (no Gradle): reuses prebuilt native libs from an installed APK,
# signs with a provided keystore via SIGNING_DIR/signing-backup.json. Based on build.sh.
set -euo pipefail

IS_WINDOWS=0
case "$(uname -s)" in
    MINGW*|MSYS*|CYGWIN*) IS_WINDOWS=1 ;;
esac

norm_path() {
    if [ "$IS_WINDOWS" -eq 1 ]; then cygpath -am "$1"; else printf '%s\n' "$1"; fi
}

PROJECT_DIR="$(cd "$(dirname "$0")" && norm_path "$(pwd)")"
cd "$PROJECT_DIR"

if [ "$IS_WINDOWS" -eq 1 ]; then
    SDK_DEFAULT="${ANDROID_HOME:-${LOCALAPPDATA:-$HOME/AppData/Local}/Android/Sdk}"
    PY_DEFAULT="python"
    AAPT2_BIN="aapt2.exe"; D8_BIN="d8.bat"; ZIPALIGN_BIN="zipalign.exe"; CP_SEP=";"
else
    SDK_DEFAULT="${ANDROID_HOME:-$HOME/Android/Sdk}"
    PY_DEFAULT="python3"
    AAPT2_BIN="aapt2"; D8_BIN="d8"; ZIPALIGN_BIN="zipalign"; CP_SEP=":"
fi

SDK_DIR="$(norm_path "${ANDROID_SDK_ROOT:-$SDK_DEFAULT}")"
BUILD_TOOLS_VERSION="${BUILD_TOOLS_VERSION:-35.0.0}"
BUILD_TOOLS="$SDK_DIR/build-tools/$BUILD_TOOLS_VERSION"
PLATFORM_API="${PLATFORM_API:-36}"
ANDROID_JAR="$(norm_path "${ANDROID_JAR:-$SDK_DIR/platforms/android-$PLATFORM_API/android.jar}")"
LIBXPOSED_JAR="$PROJECT_DIR/libs/libxposed-api-102.jar"
DIST_DIR="$(norm_path "${DIST_DIR:-$PROJECT_DIR/dist}")"
VERSION="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$PROJECT_DIR/AndroidManifest.xml")"
APK_NAME="LocalAiNotif-v${VERSION}"
LINK_FLAGS=()
case "${BUILD_TYPE:-release}" in
    debug) LINK_FLAGS+=(--debug-mode); APK_NAME+="-debug" ;;
    release) ;;
    *) echo "BUILD_TYPE must be debug or release" >&2; exit 2 ;;
esac
BUILD_SUBDIR="build/repack"
BUILD_DIR="$PROJECT_DIR/$BUILD_SUBDIR"
PY="${PYTHON:-$PY_DEFAULT}"
PREBUILT_NATIVE="$(norm_path "${PREBUILT_NATIVE:?set PREBUILT_NATIVE to dir containing lib/arm64-v8a}")"
JNI_OUT="$BUILD_DIR/jniLibs/arm64-v8a"

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex" "$DIST_DIR"

echo "[1/6] aapt2: compiling resources..."
"$BUILD_TOOLS/$AAPT2_BIN" compile --dir "$PROJECT_DIR/res" -o "$BUILD_DIR/res.zip"

echo "[2/6] aapt2: linking manifest..."
"$BUILD_TOOLS/$AAPT2_BIN" link \
    "${LINK_FLAGS[@]}" \
    -I "$ANDROID_JAR" \
    --manifest "$PROJECT_DIR/AndroidManifest.xml" \
    --java "$BUILD_DIR/gen" \
    -o "$BUILD_DIR/unsigned.unaligned.apk" \
    "$BUILD_DIR/res.zip"

echo "[3/6] javac: compiling sources..."
find src -name "*.java" | LC_ALL=C sort > "$BUILD_DIR/sources.txt"
javac --release 17 \
    -encoding UTF-8 \
    -cp "$ANDROID_JAR${CP_SEP}$LIBXPOSED_JAR" \
    -d "$BUILD_DIR/classes" \
    @"$BUILD_DIR/sources.txt" 2> "$BUILD_DIR/javac.err" || { cat "$BUILD_DIR/javac.err"; exit 1; }
cat "$BUILD_DIR/javac.err"

echo "[4/6] d8: dexing..."
find "$BUILD_SUBDIR/classes" -name "*.class" | LC_ALL=C sort > "$BUILD_DIR/classes.txt"
"$BUILD_TOOLS/$D8_BIN" \
    "--${BUILD_TYPE:-release}" \
    --min-api 34 \
    --lib "$ANDROID_JAR" \
    --classpath "$LIBXPOSED_JAR" \
    --output "$BUILD_DIR/dex" \
    @"$BUILD_DIR/classes.txt"

echo "[4b/6] native: reuse prebuilt libs..."
mkdir -p "$JNI_OUT"
cp "$PREBUILT_NATIVE/lib/arm64-v8a/"*.so "$JNI_OUT/"
ls -la "$JNI_OUT"

echo "[5/6] packaging APK..."
"$PY" - "$BUILD_DIR" <<'EOF'
import sys, zipfile, os
bd = sys.argv[1]
apk = os.path.join(bd, 'unsigned.unaligned.apk')
dex_dir = os.path.join(bd, 'dex')
dex_files = sorted(f for f in os.listdir(dex_dir) if f.endswith('.dex'))
if not dex_files:
    sys.exit('ERROR: no .dex files produced by d8')
with zipfile.ZipFile(apk, 'a') as z:
    for f in dex_files:
        z.write(os.path.join(dex_dir, f), f)
    jni = os.path.join(bd, 'jniLibs')
    if os.path.isdir(jni):
        for root, _, fs in os.walk(jni):
            for f in sorted(fs):
                full = os.path.join(root, f)
                z.write(full, 'lib/arm64-v8a/' + f, compress_type=zipfile.ZIP_STORED)
    for root, _, files in os.walk(os.path.join(os.getcwd(), 'META-INF', 'xposed')):
        for f in sorted(files):
            full = os.path.join(root, f)
            z.write(full, os.path.relpath(full, os.getcwd()).replace('\\', '/'))
print('apk entries:', len(zipfile.ZipFile(apk).infolist()))
EOF

echo "[6/6] zipalign + sign..."
"$BUILD_TOOLS/$ZIPALIGN_BIN" -f -P 16 4 "$BUILD_DIR/unsigned.unaligned.apk" "$BUILD_DIR/aligned.apk"
APK="$DIST_DIR/$APK_NAME.apk"
SIGNING_CONFIG_INPUT="${SIGNING_CONFIG:-${SIGNING_DIR:+${SIGNING_DIR}/signing-backup.json}}"
APKSIGNER_JAR="$BUILD_TOOLS/lib/apksigner.jar"
"$PY" - "$APKSIGNER_JAR" "$SIGNING_CONFIG_INPUT" "$BUILD_DIR/aligned.apk" "$APK" <<'EOF'
import json, os, subprocess, sys
apksigner_jar, config_path, aligned_apk, out_apk = sys.argv[1:5]
if not os.path.isfile(apksigner_jar):
    sys.exit(f"ERROR: apksigner.jar not found at {apksigner_jar}")
if not os.path.isfile(config_path):
    sys.exit(f"ERROR: Signing config not found: {config_path}")
with open(config_path, "r", encoding="utf-8") as f:
    cfg = json.load(f)
sdir = os.path.dirname(os.path.abspath(config_path))
ks_path = os.path.join(sdir, cfg["keystore"])
if not os.path.isfile(ks_path):
    sys.exit(f"ERROR: Release keystore missing: {ks_path}")
env = os.environ.copy()
env["LOCALAI_KS_PASS"] = cfg["store_password"]
env["LOCALAI_KEY_PASS"] = cfg.get("key_password", cfg["store_password"])
cmd = ["java", "-jar", apksigner_jar, "sign",
       "--ks", ks_path,
       "--ks-key-alias", cfg["key_alias"],
       "--ks-pass", "env:LOCALAI_KS_PASS",
       "--key-pass", "env:LOCALAI_KEY_PASS",
       "--out", out_apk,
       aligned_apk]
res = subprocess.run(cmd, env=env)
if res.returncode != 0:
    sys.exit(res.returncode)
ver = subprocess.run(["java", "-jar", apksigner_jar, "verify", "--print-certs", out_apk])
if ver.returncode != 0:
    sys.exit(ver.returncode)
EOF
echo "Build complete: $APK"
