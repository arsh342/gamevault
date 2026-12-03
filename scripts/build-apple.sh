#!/usr/bin/env bash
# Builds the Rust core for iOS, the iOS Simulator and macOS, generates the
# Swift bindings, and packages both into the local Swift package at
# apple/Packages/GameVaultCore.
#
# Usage: scripts/build-apple.sh            (release: optimised, slower to build)
#        PROFILE=dev scripts/build-apple.sh (fast debug build for development)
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
for t in "${TARGETS[@]}"; do
  echo "==> cargo build $t ($PROFILE)"
  cargo build -p gv_ffi --profile "$PROFILE" --target "$t" --quiet
done

rm -rf "$OUT"
mkdir -p "$OUT/ios" "$OUT/sim" "$OUT/mac" "$OUT/headers/GameVaultCoreFFI" "$OUT/swift"

cp "target/aarch64-apple-ios/$DIR/$LIB" "$OUT/ios/$LIB"
lipo -create "target/aarch64-apple-ios-sim/$DIR/$LIB" "target/x86_64-apple-ios/$DIR/$LIB" -output "$OUT/sim/$LIB"
lipo -create "target/aarch64-apple-darwin/$DIR/$LIB" "target/x86_64-apple-darwin/$DIR/$LIB" -output "$OUT/mac/$LIB"

echo "==> generating Swift bindings"
cargo run -p uniffi-bindgen --quiet -- generate \
  --library "target/aarch64-apple-darwin/$DIR/libgv_ffi.dylib" \
  --language swift --out-dir "$OUT/swift"

# The C header and module map go in a subfolder named after the module, so
# they can't clash with other frameworks' module maps.
cp "$OUT/swift/GameVaultCoreFFI.h" "$OUT/headers/GameVaultCoreFFI/"
cp "$OUT/swift/GameVaultCoreFFI.modulemap" "$OUT/headers/GameVaultCoreFFI/module.modulemap"

echo "==> packaging XCFramework"
rm -rf "$PKG/GameVaultCoreFFI.xcframework"
xcodebuild -create-xcframework \
  -library "$OUT/ios/$LIB" -headers "$OUT/headers" \
  -library "$OUT/sim/$LIB" -headers "$OUT/headers" \
  -library "$OUT/mac/$LIB" -headers "$OUT/headers" \
  -output "$PKG/GameVaultCoreFFI.xcframework" >/dev/null

mkdir -p "$PKG/Sources/GameVaultCore"
cp "$OUT/swift/GameVaultCore.swift" "$PKG/Sources/GameVaultCore/GameVaultCore.swift"
echo "==> done: $PKG"
