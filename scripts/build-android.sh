#!/usr/bin/env bash
# Builds the Rust core for Android (arm64, armv7, x86_64) into the :core
# Gradle module's jniLibs, and generates the Kotlin bindings next to it.
#
# Usage: scripts/build-android.sh            (release)
#        PROFILE=dev scripts/build-android.sh (fast debug build)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
export PATH="/opt/homebrew/opt/rustup/bin:$HOME/.cargo/bin:$PATH"

PROFILE="${PROFILE:-release}"
DIR="$([ "$PROFILE" = dev ] && echo debug || echo "$PROFILE")"
CORE="android/core/src/main"

SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  ANDROID_NDK_HOME="$(ls -d "$SDK"/ndk/* | sort -V | tail -1)"
  export ANDROID_NDK_HOME
fi

echo "==> cargo ndk ($PROFILE, NDK $(basename "$ANDROID_NDK_HOME"))"
rm -rf "$CORE/jniLibs"
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 --platform 24 \
  -o "$CORE/jniLibs" build -p gv_ffi --profile "$PROFILE" --quiet

echo "==> generating Kotlin bindings"
cargo build -p gv_ffi --profile "$PROFILE" --quiet
rm -rf "$CORE/kotlin/app/gamevault/core"
cargo run -p uniffi-bindgen --quiet -- generate \
  --library "target/$DIR/libgv_ffi.dylib" \
  --language kotlin --no-format --out-dir "$CORE/kotlin"
echo "==> done: $CORE"
