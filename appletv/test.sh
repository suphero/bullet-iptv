#!/bin/bash
# The rules of the Apple TV app, on the Mac.
set -euo pipefail
cd "$(dirname "$0")"; mkdir -p build
[ -f build/mac.a ] && [ -z "$(find ../tv ../core -maxdepth 1 -name '*.blood' -newer build/mac.a)" ] || (cd .. && blood build tvlist --emit staticlib --target aarch64-apple-darwin -o appletv/build/mac.a >/dev/null)
clang -std=c23 -O2 -Wall -Werror -c ../core/native/guide_store.c -o build/guide_store.o
swiftc -O -swift-version 5 -import-objc-header core/tvlist.h core/*.swift tests/main.swift build/guide_store.o build/mac.a -lz -framework Security -o build/tests
build/tests ../demo/demo.m3u
