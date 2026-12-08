#!/bin/bash
# AC4 Black Flag Android mod — build pipeline.
#
# Inputs  : original.apk (YOUR copy of the port APK, not in this repo)
#           turnip/Turnip-710-720-722-v4.7.zip (optional: your Turnip HAL driver zip)
# Env     : AC4KS_PASS   (required) passphrase for the local signing keystore
#           AC4KS_FILE   (default ./ac4-mod.keystore) signing keystore; to update an
#                        installed build, point this at the SAME key used before
#           AC4KS_ALIAS  (default ac4mod)
#           APKTOOL_JAR (default ./tools/apktool.jar)
#           D8, APKSIGNER, ZIPALIGN (build-tools binaries)
#           ANDROID_JAR  (platform android.jar, API 34)
#           NDK_CC       (NDK aarch64 clang, e.g. .../aarch64-linux-android29-clang)
# Outputs : AC4-BlackFlag-mod-signed.apk
#
# No secrets live in this repository; the keystore is generated locally and ignored by git.
set -euo pipefail
cd "$(dirname "$0")/.."

: "${AC4KS_PASS:?Set AC4KS_PASS to a passphrase for the local signing keystore}"
APKTOOL_JAR="${APKTOOL_JAR:-tools/apktool.jar}"
D8="${D8:-tools/bt/d8}"
APKSIGNER="${APKSIGNER:-tools/bt/apksigner}"
ZIPALIGN="${ZIPALIGN:-tools/bt/zipalign}"
ANDROID_JAR="${ANDROID_JAR:-tools/android.jar}"
NDK_CC="${NDK_CC:-tools/ndk/android-ndk-r27c/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang}"
TURNIP_ZIP="${TURNIP_ZIP:-turnip/Turnip-710-720-722-v4.7.zip}"

[ -f original.apk ] || { echo "ERROR: put your copy of the port APK at ./original.apk"; exit 1; }
[ -f "$APKTOOL_JAR" ] || { echo "ERROR: apktool jar not found ($APKTOOL_JAR) — see tools/setup.sh"; exit 1; }
[ -f "$ANDROID_JAR" ] || { echo "ERROR: android.jar (API 34) not found ($ANDROID_JAR)"; exit 1; }
[ -x "$D8" ] && [ -x "$APKSIGNER" ] && [ -x "$ZIPALIGN" ] || { echo "ERROR: build-tools 34 (d8/apksigner/zipalign) missing"; exit 1; }
[ -x "$NDK_CC" ] || { echo "ERROR: NDK aarch64 clang not found ($NDK_CC)"; exit 1; }
BUNDLE_DRIVER=0
if [ -f "$TURNIP_ZIP" ]; then BUNDLE_DRIVER=1; echo "note: bundling Turnip driver from $TURNIP_ZIP"; else echo "note: $TURNIP_ZIP absent — building WITHOUT the bundled Turnip driver (install prompt will be unavailable)"; fi

mkdir -p build/stubs/org/nxnative/android build/classes build/dex build/libs

echo "== 1. javac: stubs of the port's classes (compile-only, never dexed)"
cat > build/stubs/org/nxnative/android/GameStart.java <<'EOF'
package org.nxnative.android;
import android.app.Activity;
import java.io.File;
public class GameStart extends Activity {
    public static String renderQuality(android.content.Context c) { return "720"; }
    public static void setRenderQuality(android.content.Context c, String q) {}
    public static String driverMode(android.content.Context c) { return "auto"; }
    public static void setDriverMode(android.content.Context c, String m) {}
    public static File turnipFile(android.content.Context c) { return null; }
}
EOF
cat > build/stubs/org/nxnative/android/Gamepad.java <<'EOF'
package org.nxnative.android;
public class Gamepad {
    public int menuSel;
    public android.content.Context getContext() { return null; }
    public void invalidate() {}
    public String tr(String en, String ru) { return en; }
    public float menuUnit() { return 1f; }
    public float u() { return 1f; }
    public float menuCx() { return 0f; }
    public float menuCy() { return 0f; }
    public android.graphics.RectF menuBox() { return null; }
    public android.graphics.RectF menuRow(int i) { return null; }
    public int menuN() { return 0; }
    public String menuLabel(int i) { return null; }
    public String menuValue(int i) { return null; }
    public void label(android.graphics.Canvas c, String s, float x, float y, float size, boolean center) {}
}
EOF
cat > build/stubs/org/nxnative/android/Diag.java <<'EOF'
package org.nxnative.android;
public final class Diag {
    public static void log(android.content.Context c, String s) throws java.io.IOException {}
}
EOF

echo "== 2. decode original.apk (smali only; resources/assets untouched)"
[ -d work ] || java -jar "$APKTOOL_JAR" d --no-res --no-assets original.apk -o work
grep -q "Ac4Mods" work/smali/org/nxnative/android/Gamepad.smali 2>/dev/null \
  && { echo "ERROR: work/ already patched — start from a fresh decode"; exit 1; }

echo "== 3. apply the asserted smali patches (v1.3.0 base + v1.4.0 data manager + v1.5.0 immortality)"
AC4_SMALI_DIR=work/smali/org/nxnative/android python3 patches/patch_smali3.py
AC4_SMALI_DIR=work/smali/org/nxnative/android python3 patches/patch_data.py
AC4_SMALI_DIR=work/smali/org/nxnative/android python3 patches/patch_immortality.py

echo "== 4. compile + dex the new classes"
javac -source 1.8 -target 1.8 -parameters -nowarn -classpath "$ANDROID_JAR" \
  -d build/classes \
  build/stubs/org/nxnative/android/*.java \
  java/org/nxnative/android/Ac4Mods.java java/org/nxnative/android/Ac4Cheats.java \
  java/org/nxnative/android/MenuUI.java java/org/nxnative/android/DataManager.java \
  java/org/nxnative/android/DataVaultUI.java
"$D8" --release --min-api 29 --lib "$ANDROID_JAR" --classpath build/classes \
  --output build/dex/ \
  build/classes/org/nxnative/android/Ac4Mods*.class build/classes/org/nxnative/android/Ac4Cheats*.class \
  build/classes/org/nxnative/android/MenuUI*.class build/classes/org/nxnative/android/DataManager*.class \
  build/classes/org/nxnative/android/DataVaultUI*.class

echo "== 5. assemble patched smali tree and merge the dexes"
java -jar "$APKTOOL_JAR" b work -o build/edited.apk >/dev/null
unzip -o -j build/edited.apk classes.dex -d build/ >/dev/null
mv build/classes.dex build/classes_edited.dex
mkdir -p build/merged
"$D8" --release --min-api 29 --lib "$ANDROID_JAR" --output build/merged/ \
  build/classes_edited.dex build/dex/classes.dex
python3 - <<'EOF'
d = open("build/merged/classes.dex", "rb").read()
assert d[:4] == b"dex\n", "bad dex magic"
print("merged dex ok:", len(d), "bytes")
EOF

echo "== 6. native libraries (NDK — 16KB ELF page alignment + SONAME)"
# Android 15+/16 devices with 16KB pages reject APKs whose ELF LOAD segments are
# 4KB-aligned; -Wl,-z,common-page-size keeps segments contiguous.
# -Wl,-soname matches the port's own libraries (verified present in all stock .so files).
"$NDK_CC" -shared -fPIC -O2 -Wall -Wextra -Werror -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -Wl,-soname,libac4cheats.so -o build/libs/libac4cheats.so native/ac4cheats.c -llog
"$NDK_CC" -shared -fPIC -O2 -Wall -Wextra -Werror -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -Wl,-soname,libturniphal.so -o build/libs/libturniphal.so native/turniphal.c -llog -ldl

echo "== 7. assemble the APK cleanly (raw-copy, zero Info-ZIP extras, valid 0xd935 alignment)"
# tools/pack_apk.py copies every untouched original entry byte-for-byte (spv.zip stays
# identical), writes a proper 0xd935 alignment TLV for STORED entries, drops the old
# META-INF signature, and appends the new files with clean 2024 DOS timestamps.
if [ "$BUNDLE_DRIVER" = 1 ]; then
  python3 tools/pack_apk.py original.apk build/aligned.apk build/merged/classes.dex \
    build/libs/libac4cheats.so build/libs/libturniphal.so "$TURNIP_ZIP"
else
  python3 tools/pack_apk.py original.apk build/aligned.apk build/merged/classes.dex \
    build/libs/libac4cheats.so build/libs/libturniphal.so
fi
"$ZIPALIGN" -c -p 4 build/aligned.apk >/dev/null

echo "== 8. sign (v1+v2+v3, RSA-2048, cert start 2024 so it is never future-dated)"
KS="${AC4KS_FILE:-ac4-mod.keystore}"
KS_ALIAS="${AC4KS_ALIAS:-ac4mod}"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -alias "$KS_ALIAS" -keyalg RSA -keysize 2048 -sigalg SHA256withRSA \
    -startdate "2024/01/01 00:00:00" -validity 10000 -storepass "$AC4KS_PASS" -keypass "$AC4KS_PASS" \
    -dname "CN=AC4 Offline Mod, OU=Local, O=Local, L=Local, ST=Local, C=IN" >/dev/null 2>&1
  echo "generated $KS (passphrase from AC4KS_PASS; keep it — updates must be signed with the same key)"
fi
"$APKSIGNER" sign --ks "$KS" --ks-key-alias "$KS_ALIAS" \
  --ks-pass "pass:$AC4KS_PASS" --key-pass "pass:$AC4KS_PASS" \
  --min-sdk-version 24 --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out AC4-BlackFlag-mod-signed.apk build/aligned.apk
"$APKSIGNER" verify --min-sdk-version 24 AC4-BlackFlag-mod-signed.apk

echo "== 9. verify content parity with the original"
python3 tools/verify_apk.py original.apk AC4-BlackFlag-mod-signed.apk

echo "BUILD COMPLETE: AC4-BlackFlag-mod-signed.apk"
