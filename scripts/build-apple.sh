#!/usr/bin/env bash
# Builds the Rust core for iOS, the iOS Simulator and macOS, then packages
# the XCFramework and generated Swift bindings for GameVaultCore.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
export PATH="/opt/homebrew/opt/rustup/bin:$HOME/.cargo/bin:$PATH"

PROFILE="${PROFILE:-release}"
DIR="$([ "$PROFILE" = dev ] && echo debug || echo "$PROFILE")"
LIB=libgv_ffi.a
PKG="apple/Packages/GameVaultCore"
OUT="target/apple"

export IPHONEOS_DEPLOYMENT_TARGET=17.0
export MACOSX_DEPLOYMENT_TARGET=14.0

TARGETS=(aarch64-apple-ios aarch64-apple-ios-sim x86_64-apple-ios aarch64-apple-darwin x86_64-apple-darwin)
for target in "${TARGETS[@]}"; do
  echo "==> cargo build $target ($PROFILE)"
  cargo build -p gv_ffi --profile "$PROFILE" --target "$target" --quiet
done

# UniFFI's bindgen runs on the host: build its dynamic library for the host,
# not the aarch64-apple-darwin target library.
cargo build -p gv_ffi --profile "$PROFILE" --quiet

TMP="$(mktemp -d "${TMPDIR:-/tmp}/gamevault-apple.XXXXXX")"
trap 'rm -rf "$TMP"' EXIT
STAGE="$TMP/apple"
mkdir -p "$STAGE/ios" "$STAGE/sim" "$STAGE/mac" \
  "$STAGE/headers/GameVaultCoreFFI" "$STAGE/swift"

cp "target/aarch64-apple-ios/$DIR/$LIB" "$STAGE/ios/$LIB"
lipo -create "target/aarch64-apple-ios-sim/$DIR/$LIB" "target/x86_64-apple-ios/$DIR/$LIB" -output "$STAGE/sim/$LIB"
lipo -create "target/aarch64-apple-darwin/$DIR/$LIB" "target/x86_64-apple-darwin/$DIR/$LIB" -output "$STAGE/mac/$LIB"

echo "==> generating Swift bindings"
cargo run -p uniffi-bindgen --quiet -- generate \
  --library "target/$DIR/libgv_ffi.dylib" \
  --language swift --out-dir "$STAGE/swift"
cp "$STAGE/swift/GameVaultCoreFFI.h" "$STAGE/headers/GameVaultCoreFFI/"
cp "$STAGE/swift/GameVaultCoreFFI.modulemap" "$STAGE/headers/GameVaultCoreFFI/module.modulemap"

echo "==> packaging XCFramework"
xcodebuild -create-xcframework \
  -library "$STAGE/ios/$LIB" -headers "$STAGE/headers" \
  -library "$STAGE/sim/$LIB" -headers "$STAGE/headers" \
  -library "$STAGE/mac/$LIB" -headers "$STAGE/headers" \
  -output "$STAGE/GameVaultCoreFFI.xcframework" >/dev/null
mkdir -p "$STAGE/Sources/GameVaultCore"
cp "$STAGE/swift/GameVaultCore.swift" "$STAGE/Sources/GameVaultCore/GameVaultCore.swift"

mkdir -p "$PKG/Sources/GameVaultCore"
BACKUP="$TMP/backup"
mkdir -p "$BACKUP"

# Keep the previous complete package recoverable until every output is in place.
if [ -e "$PKG/GameVaultCoreFFI.xcframework" ]; then
  mv "$PKG/GameVaultCoreFFI.xcframework" "$BACKUP/GameVaultCoreFFI.xcframework"
fi
if [ -e "$PKG/Sources/GameVaultCore/GameVaultCore.swift" ]; then
  cp "$PKG/Sources/GameVaultCore/GameVaultCore.swift" "$BACKUP/GameVaultCore.swift"
fi

if ! mv "$STAGE/GameVaultCoreFFI.xcframework" "$PKG/GameVaultCoreFFI.xcframework"; then
  if [ -e "$BACKUP/GameVaultCoreFFI.xcframework" ]; then
    mv "$BACKUP/GameVaultCoreFFI.xcframework" "$PKG/GameVaultCoreFFI.xcframework"
  fi
  echo "Failed to publish XCFramework; previous framework restored" >&2
  exit 1
fi
if ! cp "$STAGE/Sources/GameVaultCore/GameVaultCore.swift" "$PKG/Sources/GameVaultCore/GameVaultCore.swift"; then
  rm -rf "$PKG/GameVaultCoreFFI.xcframework"
  if [ -e "$BACKUP/GameVaultCoreFFI.xcframework" ]; then
    mv "$BACKUP/GameVaultCoreFFI.xcframework" "$PKG/GameVaultCoreFFI.xcframework"
  fi
  if [ -e "$BACKUP/GameVaultCore.swift" ]; then
    cp "$BACKUP/GameVaultCore.swift" "$PKG/Sources/GameVaultCore/GameVaultCore.swift"
  fi
  echo "Failed to publish Swift bindings; previous package restored" >&2
  exit 1
fi
echo "==> done: $PKG"
