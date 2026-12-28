#!/bin/sh
# Builds the measuring program for this Mac, the tablet and the iPhone. usage: build.sh <folder for the first two>
set -e
cd "$(dirname "$0")/../.."; out=$1; C="tools/listmeasure/main.c tools/listmeasure/measure.c core/native/list_store.c"
blood build listmeasure --emit staticlib -o "$out/mac.a" | cut -c1-200
clang -std=c23 -O2 -Wall $C "$out/mac.a" -o "$out/mac"
mkdir -p tools/listmeasure/ios/lib
blood build listmeasure --emit staticlib --target ios-arm64 -o tools/listmeasure/ios/lib/core.a >/dev/null
blood build listmeasure --emit cdylib --target android-arm64 -o "$out/libapp.so" >/dev/null
NDK=$(ls -d ~/Library/Android/sdk/ndk/*/toolchains/llvm/prebuilt/*/bin | tail -1)
"$NDK/aarch64-linux-android29-clang" -std=c23 -O2 -D_GNU_SOURCE $C -L"$out" -lapp -Wl,-rpath,'$ORIGIN' -o "$out/tablet"
cd tools/listmeasure/ios; xcodegen generate -q
xcodebuild -quiet -project Measure.xcodeproj -scheme Measure -configuration Release -destination generic/platform=iOS \
    -derivedDataPath DerivedData-ios -allowProvisioningUpdates build
