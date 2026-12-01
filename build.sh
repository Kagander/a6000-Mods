#!/usr/bin/env bash
# Builds a6000-mods.apk (PlayMemories camera app for the ILCE-6000, Android 2.3.7).
# Stages: payloads -> native/payloads.h -> native/a6kmods -> aapt -> javac -> d8 -> zipalign -> apksigner (v1).
# Toolchain: the a6k-gba toolchain folder (NDK r16b, build-tools, android.jar), or set TC.
set -euo pipefail
cd "$(dirname "$0")"
TC="${TC:-$HOME/Documents/a6k-gba/toolchain}"
BT="${BUILD_TOOLS:-$TC/build-tools}"
JAR="${PLATFORM_JAR:-$TC/platform/android.jar}"
export ANDROID_NDK="${ANDROID_NDK:-$TC/android-ndk-r16b}"
export LLVM_BIN="${LLVM_BIN:-/opt/homebrew/opt/llvm/bin}" LD_LLD="${LD_LLD:-/opt/homebrew/bin/ld.lld}"
MINSDK=9
OUT=a6000-mods.apk
[ -x "$BT/aapt" ] || { echo "ERROR: build-tools not found at $BT"; exit 1; }
command -v javac >/dev/null || { echo "ERROR: no javac"; exit 1; }

echo "== 1/7 payloads (relocatable) =="
python3 -I tools/gen_payloads.py
python3 -I tools/check_relocs.py
echo "== 2/7 native installer =="
native/build.sh
mkdir -p assets && cp native/a6kmods assets/a6kmods

rm -rf build && mkdir -p build/gen build/classes build/dex build/apk
echo "== 3/7 resources (aapt) =="
"$BT/aapt" package -f -m -M AndroidManifest.xml -S res -A assets -I "$JAR" -J build/gen -F build/app.ap_
echo "== 4/7 java (javac) =="
find src build/gen -name '*.java' > build/sources.txt
javac -nowarn -Xlint:-options -encoding UTF-8 -source 1.8 -target 1.8 \
      -bootclasspath "$JAR" -classpath "$JAR" -d build/classes @build/sources.txt
bad=$(for c in $(find build/classes -name '*.class'); do
        if javap -v "$c" 2>/dev/null | grep -q MethodParameters; then echo "$c"; fi; done)
[ -z "$bad" ] || { echo "ERROR: MethodParameters (d8 2.1.7 cannot dex): $bad"; exit 1; }
echo "== 5/7 dex (d8) =="
find build/classes -name '*.class' > build/classes.txt
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --min-api "$MINSDK" --lib "$JAR" --output build/dex @build/classes.txt
mkdir -p build/apk/lib/armeabi
cp native/liba6kshell.so build/apk/lib/armeabi/
echo "== 6/7 package =="
cp build/app.ap_ build/unsigned.apk
cp build/dex/classes.dex build/apk/
( cd build/apk && "$BT/aapt" add -f ../unsigned.apk classes.dex lib/armeabi/liba6kshell.so >/dev/null )
echo "== 7/7 align + sign =="
[ -f debug.keystore ] || keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
  -alias a6kmods -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=a6000 Mods, O=Local" 2>/dev/null
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
# v1 only, SHA-1 digests (min-sdk 9): Android 2.3 cannot verify SHA-256 JAR signatures
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
  --min-sdk-version "$MINSDK" --max-sdk-version 30 \
  --v1-signing-enabled true --v2-signing-enabled false --v3-signing-enabled false --out "$OUT" build/aligned.apk
echo "Built: $PWD/$OUT ($(wc -c < "$OUT" | tr -d ' ') B)"
