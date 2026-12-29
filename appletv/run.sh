#!/bin/bash
# build | install | try "KEYS" [OUT]   for the Apple TV simulator (SIM=its id); upload   sends the app to TestFlight (BUILD=n)
set -euo pipefail
cd "$(dirname "$0")"; mkdir -p lib build; export BULLET_VERSION=${BULLET_VERSION:-$(cat ../VERSION)}
lib() { [ -f "lib/$1.a" ] && [ -z "$(find ../tv ../core -maxdepth 1 -name '*.blood' -newer "lib/$1.a")" ] || (cd .. && blood build tvlist --emit staticlib --target "$2" -o "appletv/lib/$1.a" >/dev/null); }
X="xcodebuild -quiet -project BulletTV.xcodeproj -clonedSourcePackagesDirPath ../phone/ios/vendor/packages -scheme BulletTV"
[ "$1" = build ] && (cd .. && python3 -I tools/words.py)
case $1 in
build) lib sim aarch64-apple-tvos-simulator; xcodegen generate -q
    $X -configuration Release -destination 'generic/platform=tvOS Simulator' -derivedDataPath DerivedData CODE_SIGN_IDENTITY=- build-for-testing;;
install) xcrun simctl install "$SIM" DerivedData/Build/Products/Release-appletvsimulator/BulletTV.app;;
try) mkdir -p "${3:-build/try}"
    TEST_RUNNER_TRY="$2" TEST_RUNNER_TRY_OUT="$(cd "${3:-build/try}" && pwd)" TEST_RUNNER_TRY_ARGS="${ARGS:-}" \
        $X -configuration Release -destination "platform=tvOS Simulator,id=$SIM" -derivedDataPath DerivedData CODE_SIGN_IDENTITY=- test-without-building;;
upload) . ../phone/store.env; lib device aarch64-apple-tvos; xcodegen generate -q; rm -rf build/store build/store.xcarchive
    # Without a registered Apple TV there is no development profile: the archive stays unsigned and the export signs it.
    $X -configuration Release -destination 'generic/platform=tvOS' -derivedDataPath DerivedData-store -archivePath build/store.xcarchive CURRENT_PROJECT_VERSION="${BUILD:?}" CODE_SIGNING_ALLOWED=NO archive
    T=$(sed -nE 's/^ *DEVELOPMENT_TEAM *= *([A-Z0-9]+).*/\1/p' ../phone/ios/local.xcconfig); cp store.plist build/store.plist; plutil -insert teamID -string "$T" build/store.plist
    xcodebuild -quiet -exportArchive -archivePath build/store.xcarchive -exportOptionsPlist build/store.plist -exportPath build/store
    [ -n "${DRY:-}" ] || API_PRIVATE_KEYS_DIR=$(dirname "$ASC_KEY") xcrun altool --upload-app -f build/store/BulletTV.ipa -t appletvos --apiKey "$ASC_KID" --apiIssuer "$ASC_ISS";;
esac
