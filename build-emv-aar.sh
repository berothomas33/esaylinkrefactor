#!/usr/bin/env bash
# Builds the single self-contained EMV SDK AAR (easylink-sdk + core, network, vendor-pax and the
# PAX libs) into ./dist.
#
# Usage:
#   ./build-emv-aar.sh                 # version 1.0.6
#   ./build-emv-aar.sh -v 1.0.7        # different version
#   ./build-emv-aar.sh --clean         # gradle clean first
set -euo pipefail

SDK_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DIST="$SDK_DIR/dist"

VERSION="1.0.6"
CLEAN=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    -v|--version) VERSION="$2"; shift 2 ;;
    --clean)      CLEAN=1; shift ;;
    -h|--help)    sed -n '2,9p' "$0"; exit 0 ;;
    *) echo "Unknown option: $1" >&2; exit 1 ;;
  esac
done

# AGP 8.2 needs JDK 17. Pick it up automatically on macOS if JAVA_HOME isn't already 17.
if ! "${JAVA_HOME:-/usr}/bin/java" -version 2>&1 | grep -q 'version "17'; then
  if JH=$(/usr/libexec/java_home -v 17 2>/dev/null); then
    export JAVA_HOME="$JH"
  elif [[ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]]; then
    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  fi
fi
echo "==> JAVA_HOME=${JAVA_HOME:-<system default>}"

cd "$SDK_DIR"
chmod +x ./gradlew

# bundleSdkAar declares outputs but no inputs, so Gradle marks it UP-TO-DATE whenever the output
# dir is untouched — even after module code changed. Removing it forces a fresh merge.
rm -rf "$SDK_DIR/build/sdk-aar"

TASKS=()
[[ $CLEAN -eq 1 ]] && TASKS+=(clean)
TASKS+=(bundleSdkAar)

echo "==> ./gradlew ${TASKS[*]} -PsdkVersion=$VERSION"
./gradlew "${TASKS[@]}" -PsdkVersion="$VERSION"

OUT="$SDK_DIR/build/sdk-aar"
AAR="$OUT/emvenhance-sdk-$VERSION.aar"
DEPS="$OUT/emvenhance-sdk-$VERSION-dependencies.gradle"
[[ -f "$AAR" ]] || { echo "ERROR: $AAR was not produced" >&2; exit 1; }

mkdir -p "$DIST"
cp -f "$AAR" "$DEPS" "$DIST/"

echo
echo "SUCCESS: AAR built at $DIST/$(basename "$AAR") ($(du -h "$AAR" | cut -f1))"
echo "==> Build output: $AAR"
echo "==> Dependencies: $DIST/$(basename "$DEPS")"
