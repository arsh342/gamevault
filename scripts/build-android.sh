#!/usr/bin/env bash
# Builds Rust Android libraries and generates the UniFFI Kotlin bindings.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
export PATH="/opt/homebrew/opt/rustup/bin:$HOME/.cargo/bin:$PATH"

PROFILE="${PROFILE:-release}"
DIR="$([ "$PROFILE" = dev ] && echo debug || echo "$PROFILE")"
CORE="android/core/src/main"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"

if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  latest_ndk="$(find "$SDK/ndk" -mindepth 1 -maxdepth 1 -type d -print 2>/dev/null | sort -V | tail -n 1)"
  if [ -z "$latest_ndk" ]; then
    echo "No Android NDK found; set ANDROID_NDK_HOME" >&2
    exit 1
  fi
  export ANDROID_NDK_HOME="$latest_ndk"
fi

# Build and generate all outputs in temporary locations so a failed build
# never destroys the last working native libraries or bindings.
TMP="$(mktemp -d "${TMPDIR:-/tmp}/gamevault-android.XXXXXX")"
trap 'rm -rf "$TMP"' EXIT
STAGE="$TMP/main"
mkdir -p "$STAGE"

echo "==> cargo ndk ($PROFILE, NDK $(basename "$ANDROID_NDK_HOME"))"
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 --platform 24 \
  -o "$STAGE/jniLibs" build -p gv_ffi --profile "$PROFILE" --quiet

echo "==> generating Kotlin bindings"
cargo build -p gv_ffi --profile "$PROFILE" --quiet
cargo run -p uniffi-bindgen --quiet -- generate \
  --library "target/$DIR/libgv_ffi.dylib" \
  --language kotlin --no-format --out-dir "$STAGE/kotlin"

mkdir -p "$CORE"
BACKUP="$TMP/backup"
mkdir -p "$BACKUP"

# Swap each output independently and restore its prior version on failure.
for output in jniLibs kotlin; do
  if [ -e "$CORE/$output" ]; then
    mv "$CORE/$output" "$BACKUP/$output"
  fi
  if ! mv "$STAGE/$output" "$CORE/$output"; then
    if [ -e "$BACKUP/$output" ]; then
      mv "$BACKUP/$output" "$CORE/$output"
    fi
    echo "Failed to publish $output; previous output restored" >&2
    exit 1
  fi
done
echo "==> done: $CORE"
