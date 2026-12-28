#!/bin/bash
# The rules of the Apple TV app, on the Mac.
set -euo pipefail
cd "$(dirname "$0")"; mkdir -p build
[ build/mac.a -nt ../tv/lib.blood ] || (cd .. && blood build tvlist --emit staticlib --target aarch64-apple-darwin -o appletv/build/mac.a >/dev/null)
swiftc -O -swift-version 5 -import-objc-header core/tvlist.h core/*.swift tests/main.swift build/mac.a -framework Security -o build/tests
build/tests ../demo/demo.m3u
