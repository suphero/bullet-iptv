#!/bin/bash
# Blood -> WebAssembly -> C -> libtvlist.so for the box app, and the same for this Mac, for the unit tests.
# Needs wabt and simde from Homebrew. Does nothing when nothing changed.
set -euo pipefail
cd "$(dirname "$0")"; ROOT=$(cd ../.. && pwd); OUT="$ROOT/box/app/src/main/jniLibs"
now=$(cat "$ROOT"/core/*.blood "$ROOT"/tv/*.blood bridge.c build.sh | shasum | cut -d' ' -f1)
[ "$(cat gen/made 2>/dev/null)" = "$now" ] && [ -f "$OUT/armeabi-v7a/libtvlist.so" ] && [ -f gen/libtvlist.dylib ] && exit 0
WABT=$(brew --prefix wabt); SIMDE=$(brew --prefix simde)
rm -rf gen; mkdir -p gen
(cd "$ROOT" && blood build tvlist --emit cdylib --target wasm32-unknown-unknown -o tv/native/gen/tvlist.wasm)
wasm2c --module-name=tvlist -o gen/tvlist.c gen/tvlist.wasm
cp "$WABT"/include/wasm-rt*.h "$WABT"/share/wabt/wasm2c/wasm-rt* gen/
NDK=$(ls -d "$HOME"/Library/Android/sdk/ndk/* | tail -1); BIN=$(ls -d "$NDK"/toolchains/llvm/prebuilt/*/bin)
made() { # abi, compiler, more flags
  mkdir -p "$OUT/$1"
  # Heap memory with explicit bounds checks: a 32-bit address space has no room for guard pages.
  "$BIN/$2" -shared -fPIC -O3 $3 -DWASM_RT_USE_MMAP=0 -fvisibility=hidden -fno-strict-aliasing -w -Igen -I"$SIMDE/include" \
    bridge.c gen/tvlist.c gen/wasm-rt-impl.c gen/wasm-rt-exceptions-impl.c gen/wasm-rt-mem-impl.c \
    -Wl,-z,max-page-size=16384 -Wl,--strip-all -lm -o "$OUT/$1/libtvlist.so"
}
made armeabi-v7a armv7a-linux-androideabi28-clang -mfpu=neon & a=$!
made arm64-v8a aarch64-linux-android28-clang "" & b=$!
JAVA=${JAVA_HOME:-$(/usr/libexec/java_home)}
clang -shared -O2 -DWASM_RT_USE_MMAP=0 -fvisibility=hidden -fno-strict-aliasing -w -Igen -I"$SIMDE/include" -I"$JAVA/include" -I"$JAVA/include/darwin" \
  bridge.c gen/tvlist.c gen/wasm-rt-impl.c gen/wasm-rt-exceptions-impl.c gen/wasm-rt-mem-impl.c -o gen/libtvlist.dylib & c=$!
wait $a; wait $b; wait $c
echo "$now" > gen/made
