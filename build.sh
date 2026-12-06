#!/usr/bin/env bash
# Build ARTEX Mobile without Gradle.
#
#   aapt/aapt2  ->  javac  ->  d8  ->  zipalign  ->  apksigner
#
# Why no Gradle: the app has zero library dependencies, so AGP would only add a
# ~300 MB Maven download and a daemon to a 500-line project. This script is the
# whole build and finishes in seconds even on a phone.
#
# Architecture note: Google's build-tools ship aapt2 and zipalign as x86_64
# binaries only, so on an ARM machine (phone, Raspberry Pi, ARM server) they
# fail with "Exec format error". The script therefore falls back to:
#   - aapt v1        (Debian/Ubuntu package "aapt", native ARM)
#   - zipalign       (Debian/Ubuntu package "zipalign", native ARM)
#   - cmdline-tools d8 (a shell wrapper around Java, architecture-independent)
#
# Requirements:
#   - JDK 17 (javac, keytool)
#   - Android SDK: platforms/android-36, plus build-tools or the Debian packages
#   - zip
#
# Usage:
#   ANDROID_HOME=~/android-sdk ./build.sh
#   KEYSTORE=release.jks KS_ALIAS=artex KS_PASS=... KEY_PASS=... ./build.sh
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
cd "$here"

VERSION_NAME="0.2.0"
VERSION_CODE="3"
MIN_SDK=26
TARGET_SDK=36

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
BT="${BUILD_TOOLS:-$SDK/build-tools/36.0.0}"
PLATFORM_JAR="${PLATFORM_JAR:-$SDK/platforms/android-36/android.jar}"

[ -f "$PLATFORM_JAR" ] || { echo "build: android.jar not found at $PLATFORM_JAR (set ANDROID_HOME)" >&2; exit 2; }
command -v javac >/dev/null || { echo "build: javac missing (install a JDK 17)" >&2; exit 2; }
command -v zip   >/dev/null || { echo "build: zip missing" >&2; exit 2; }

# A tool that cannot run here (wrong CPU architecture) exits 126 in bash.
can_run() { "$@" >/dev/null 2>&1; rc=$?; [ "$rc" -ne 126 ] && [ "$rc" -ne 127 ]; }

# --- resource compiler -------------------------------------------------------
AAPT2=""
AAPT1=""
if [ -x "$BT/aapt2" ] && can_run "$BT/aapt2" version; then
  AAPT2="$BT/aapt2"
elif command -v aapt2 >/dev/null && can_run aapt2 version; then
  AAPT2=$(command -v aapt2)
elif command -v aapt >/dev/null && can_run aapt version; then
  AAPT1=$(command -v aapt)
else
  echo "build: no usable aapt2 or aapt (x86_64-only build-tools? install the Debian 'aapt' package)" >&2
  exit 2
fi

# --- d8 ---------------------------------------------------------------------
D8=""
for candidate in "$BT/d8" "$SDK/cmdline-tools/latest/bin/d8" "$(command -v d8 || true)"; do
  [ -n "$candidate" ] || continue
  if [ -x "$candidate" ] && can_run "$candidate" --version; then D8="$candidate"; break; fi
done
[ -n "$D8" ] || { echo "build: d8 not found (install Android cmdline-tools, or Termux 'd8' package)" >&2; exit 2; }

# --- zipalign ---------------------------------------------------------------
ZIPALIGN=""
for candidate in "$BT/zipalign" "$(command -v zipalign || true)"; do
  [ -n "$candidate" ] || continue
  if [ -x "$candidate" ] && can_run "$candidate"; then ZIPALIGN="$candidate"; break; fi
done
[ -n "$ZIPALIGN" ] || { echo "build: zipalign not found (install the Debian 'zipalign' package)" >&2; exit 2; }

# --- apksigner --------------------------------------------------------------
APKSIGNER=""
for candidate in "$BT/apksigner" "$(command -v apksigner || true)"; do
  [ -n "$candidate" ] || continue
  if [ -x "$candidate" ] && can_run "$candidate" version; then APKSIGNER="$candidate"; break; fi
done
[ -n "$APKSIGNER" ] || { echo "build: apksigner not found" >&2; exit 2; }

echo "==> toolchain"
echo "    resources : ${AAPT2:-$AAPT1} ${AAPT2:+(aapt2)}${AAPT1:+(aapt v1)}"
echo "    dexer     : $D8"
echo "    aligner   : $ZIPALIGN"
echo "    signer    : $APKSIGNER"

# The distro aapt2 (ARM) is older than the newest android.jar and refuses some
# resource tables ("RES_TABLE_TYPE_TYPE entry offsets overlap actual entry
# data"). Probe the preferred platform and fall back to the newest one that
# actually loads; --target-sdk-version below stays 36 either way.
probe_platform() {
  probe_dir="$here/build/.probe"
  rm -rf "$probe_dir"; mkdir -p "$probe_dir"
  printf '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="probe.example"/>' \
    > "$probe_dir/M.xml"
  if [ -n "$AAPT2" ]; then
    "$AAPT2" link -o "$probe_dir/p.apk" -I "$1" --manifest "$probe_dir/M.xml" >/dev/null 2>&1
  else
    "$AAPT1" package -f -M "$probe_dir/M.xml" -I "$1" -F "$probe_dir/p.apk" >/dev/null 2>&1
  fi
  rc=$?
  rm -rf "$probe_dir"
  return $rc
}

if ! probe_platform "$PLATFORM_JAR"; then
  echo "    $PLATFORM_JAR is not readable by this aapt; looking for a fallback"
  found=""
  while IFS= read -r jar; do
    if probe_platform "$jar"; then found="$jar"; break; fi
  done < <(ls -1 "$SDK"/platforms/*/android.jar 2>/dev/null | sort -rV)
  [ -n "$found" ] || { echo "build: no android.jar this aapt can read" >&2; exit 2; }
  PLATFORM_JAR="$found"
fi
echo "    platform  : $PLATFORM_JAR"

BUILD="$here/build"
DIST="$here/dist"
rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/classes" "$BUILD/dex" "$DIST"

echo "==> resources + manifest"
if [ -n "$AAPT2" ]; then
  mkdir -p "$BUILD/res"
  "$AAPT2" compile --dir app/res -o "$BUILD/res/resources.zip"
  "$AAPT2" link \
    -o "$BUILD/base.apk" \
    -I "$PLATFORM_JAR" \
    --manifest app/AndroidManifest.xml \
    -R "$BUILD/res/resources.zip" \
    --java "$BUILD/gen" \
    --min-sdk-version "$MIN_SDK" \
    --target-sdk-version "$TARGET_SDK" \
    --version-code "$VERSION_CODE" \
    --version-name "$VERSION_NAME" \
    --auto-add-overlay
else
  "$AAPT1" package -f -m \
    -J "$BUILD/gen" \
    -M app/AndroidManifest.xml \
    -S app/res \
    -I "$PLATFORM_JAR" \
    -F "$BUILD/base.apk" \
    --min-sdk-version "$MIN_SDK" \
    --target-sdk-version "$TARGET_SDK" \
    --version-code "$VERSION_CODE" \
    --version-name "$VERSION_NAME"
fi

echo "==> javac"
find app/src "$BUILD/gen" -name '*.java' > "$BUILD/sources.txt"
javac --release 11 -Xlint:-options -encoding UTF-8 \
  -classpath "$PLATFORM_JAR" \
  -d "$BUILD/classes" \
  @"$BUILD/sources.txt"

echo "==> d8"
find "$BUILD/classes" -name '*.class' > "$BUILD/classes.txt"
"$D8" --release --min-api "$MIN_SDK" --lib "$PLATFORM_JAR" \
  --output "$BUILD/dex" @"$BUILD/classes.txt"

echo "==> package"
cp "$BUILD/base.apk" "$BUILD/unaligned.apk"
( cd "$BUILD/dex" && zip -q -X "$BUILD/unaligned.apk" classes.dex )

echo "==> zipalign"
"$ZIPALIGN" -f -p 4 "$BUILD/unaligned.apk" "$BUILD/aligned.apk"

echo "==> sign"
KEYSTORE="${KEYSTORE:-$here/.signing/dev.jks}"
KS_ALIAS="${KS_ALIAS:-artex}"
KS_PASS="${KS_PASS:-android}"
KEY_PASS="${KEY_PASS:-android}"
if [ ! -f "$KEYSTORE" ]; then
  mkdir -p "$(dirname "$KEYSTORE")"
  keytool -genkeypair -keystore "$KEYSTORE" -alias "$KS_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KS_PASS" -keypass "$KEY_PASS" \
    -dname "CN=ARTEX Mobile, OU=dev, O=beav0team, C=MA" >/dev/null 2>&1
  echo "    generated $KEYSTORE (debug key — use your own for a published build)"
fi

OUT="$DIST/artex-mobile-$VERSION_NAME.apk"
"$APKSIGNER" sign \
  --ks "$KEYSTORE" --ks-key-alias "$KS_ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
  --out "$OUT" "$BUILD/aligned.apk"
"$APKSIGNER" verify --print-certs "$OUT" 2>&1 | head -2

echo
echo "built: $OUT  ($(du -h "$OUT" | cut -f1))"
