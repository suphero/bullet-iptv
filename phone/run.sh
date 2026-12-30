#!/bin/bash
# build|install|push-list|launch|log|clean  android|emu|ios|sim|mac     (ids come from the ignored devices.env)
set -euo pipefail
cd "$(dirname "$0")"; . ./devices.env
APP=ev.iptv.app; SDK=$HOME/Library/Android/sdk; ADB=$SDK/platform-tools/adb
export BULLET_VERSION=${BULLET_VERSION:-$(cat ../VERSION)} # the version every app carries
export ANDROID_NDK_HOME=$SDK/ndk/28.2.13676358
LIST=${LIST:-$(ls ../*.m3u | head -1)}
what=$1 on=$2
case $on in android) D=$TABLET;; emu) D=$EMU;; ios) D=$PHONE; T=device; SDKN=iphoneos; APP=com.bulletiptv.app;; sim) D=$SIM; T=sim; SDKN=iphonesimulator; APP=com.bulletiptv.app;; esac
MAC=macos/DerivedData/Build/Products/Release/BulletIPTV.app
[ $on != macstore ] || MAC=macos/DerivedData-try/Build/Products/Release/BulletIPTV.app
case $what in build|bundle) python3 -I ../tools/words.py; python3 -I ../tools/host.py;; upload) python3 -I ../tools/host.py;; esac
case $what:$on in
build:android|build:emu|bundle:android)
    cp native/pictures.c native/shell.h ../core/native/list_store.[ch] ../core/native/guide_store.[ch] droid/android/
    mkdir -p android/app/src/main/jniLibs/arm64-v8a
    android/ffmpeg.sh "$([ -d android/ffmpeg/lib ] && echo cast)" >/dev/null # the server that feeds a Chromecast
    blood build phonedroid --emit cdylib --target android-arm64 -o android/app/src/main/jniLibs/arm64-v8a/libapp.so
    if [ $what = bundle ]; then . ./store.env; (cd android && ./gradlew -q bundleRelease -Pstore="${BUILD:?}") # for Google Play
    else (cd android && ./gradlew -q assembleRelease ${MEASURE:+-Pmeasure=true}); fi;;
build:ios|build:sim)
    triple=ios-arm64; dest="generic/platform=iOS"
    [ $on = sim ] && triple=ios-sim-arm64 && dest="generic/platform=iOS Simulator"
    mkdir -p ios/lib; blood build phoneapple --emit staticlib --target $triple -o ios/lib/$T.a
    cd ios; xcodegen generate -q
    xcodebuild -quiet -project Iptv.xcodeproj -clonedSourcePackagesDirPath vendor/packages -scheme Iptv -configuration Release -destination "$dest" \
        -derivedDataPath DerivedData-$on -allowProvisioningUpdates build;;
build:mac|build:macstore|upload:mac)
    # Blood's own macos target would bring its window shell along; see tools/macplatform.py.
    mkdir -p macos/lib; blood build phoneapple --emit staticlib --target maccatalyst-arm64 -o macos/lib/catalyst.a
    python3 -I ../tools/macplatform.py macos/lib/catalyst.a macos/lib/mac.a
    [ $1 = build ] || . ./store.env; cd macos; xcodegen generate -q
    X="xcodebuild -quiet -project IptvMac.xcodeproj -clonedSourcePackagesDirPath ../ios/vendor/packages -scheme BulletIPTV -configuration Release"
    STORE="MAC_ID=com.bulletiptv.app MAC_RIGHTS=Store.entitlements"
    case $1:$on in
    build:mac) $X -destination 'platform=macOS,arch=arm64' -derivedDataPath DerivedData build;;
    build:macstore) $X -destination 'platform=macOS,arch=arm64' -derivedDataPath DerivedData-try $STORE build;; # as in the store, but it still takes the words for measuring
    upload:mac) rm -rf build/store; umask 022 # Apple refuses a package with files that only their owner may read
        $X -destination generic/platform=macOS -derivedDataPath DerivedData-store -archivePath build/store/BulletIPTV.xcarchive $STORE MAC_DEFS=APP_STORE CURRENT_PROJECT_VERSION="${BUILD:?}" archive
        xcodebuild -quiet -exportArchive -archivePath build/store/BulletIPTV.xcarchive -exportOptionsPlist store.plist -exportPath build/store
        rm -rf build/bom; pkgutil --expand build/store/BulletIPTV.pkg build/bom
        CLOSED=$(lsbom -p Mf $(find build/bom -name Bom) | awk '$1 !~ /^[l?]/ && substr($1,8,1) != "r"'); [ -z "$CLOSED" ] || { echo "closed to other users: $CLOSED"; exit 1; }
        [ -n "${DRY:-}" ] || API_PRIVATE_KEYS_DIR=$(dirname "$ASC_KEY") xcrun altool --upload-app -f build/store/BulletIPTV.pkg -t macos --apiKey "$ASC_KID" --apiIssuer "$ASC_ISS";;
    esac;;
# TestFlight. The key's place, its id and its issuer come from store.env, which Git ignores; BUILD must grow with every upload.
upload:ios)
    . ./store.env; KEY=(-allowProvisioningUpdates -authenticationKeyPath "$ASC_KEY" -authenticationKeyID "$ASC_KID" -authenticationKeyIssuerID "$ASC_ISS")
    mkdir -p ios/lib; blood build phoneapple --emit staticlib --target ios-arm64 -o ios/lib/device.a
    cd ios; xcodegen generate -q; rm -rf build/store; umask 022
    xcodebuild -quiet -project Iptv.xcodeproj -clonedSourcePackagesDirPath vendor/packages -scheme Iptv -configuration Release -destination generic/platform=iOS -derivedDataPath DerivedData-store -archivePath build/store/Iptv.xcarchive CURRENT_PROJECT_VERSION="${BUILD:?}" "${KEY[@]}" archive
    xcodebuild -quiet -exportArchive -archivePath build/store/Iptv.xcarchive -exportOptionsPlist store.plist -exportPath build/store
    [ -n "${DRY:-}" ] || API_PRIVATE_KEYS_DIR=$(dirname "$ASC_KEY") xcrun altool --upload-app -f build/store/Iptv.ipa -t ios --apiKey "$ASC_KID" --apiIssuer "$ASC_ISS";;
install:mac) rm -rf "/Applications/Bullet IPTV.app"; ditto $MAC "/Applications/Bullet IPTV.app";;
push-list:mac) mkdir -p ~/"Library/Caches/Bullet IPTV"; cp "$LIST" ~/"Library/Caches/Bullet IPTV/list.m3u"; echo pushed;;
launch:mac|launch:macstore) open -n $MAC --args "${@:3}";;
log:mac) cat ~/"Library/Caches/Bullet IPTV/app.log";;
install:android|install:emu) $ADB -s $D install -r android/app/build/outputs/apk/release/app-release.apk | tail -1;;
install:ios) xcrun devicectl -q device install app --device $D ios/DerivedData-ios/Build/Products/Release-iphoneos/Iptv.app;;
install:sim) xcrun simctl install $D ios/DerivedData-sim/Build/Products/Release-iphonesimulator/Iptv.app;;
push-list:android|push-list:emu)
    $ADB -s $D shell mkdir -p /sdcard/Android/data/$APP/files
    $ADB -s $D push "$LIST" /sdcard/Android/data/$APP/files/list.m3u >/dev/null; echo pushed;;
push-list:ios)
    xcrun devicectl -q device copy to --device $D --domain-type appDataContainer --domain-identifier $APP \
        --source "$LIST" --destination Library/Caches/list.m3u; echo pushed;;
push-list:sim) cp "$LIST" "$(xcrun simctl get_app_container $D $APP data)/Library/Caches/list.m3u"; echo pushed;;
launch:android|launch:emu) $ADB -s $D shell am force-stop $APP; $ADB -s $D shell am start -W -n $APP/.MainActivity "${@:3}" | grep TotalTime;;
launch:ios) xcrun devicectl -q device process launch --terminate-existing --device $D $APP "${@:3}";;
launch:sim) xcrun simctl launch --terminate-running-process $D $APP "${@:3}" >/dev/null;;
log:android|log:emu) $ADB -s $D logcat -d -v raw -s IPTV | tail -${3:-20};;
log:ios) f=$(mktemp); xcrun devicectl -q device copy from --device $D --domain-type appDataContainer --domain-identifier $APP \
        --source Library/Caches/app.log --destination $f; cat $f; rm -f $f;;
log:sim) cat "$(xcrun simctl get_app_container $D $APP data)/Library/Caches/app.log";;
clean:android|clean:emu) $ADB -s $D uninstall $APP;;
clean:ios) xcrun devicectl -q device uninstall app --device $D $APP;;
clean:sim) xcrun simctl uninstall $D $APP;;
*) echo "unknown: $what $on" >&2; exit 2;;
esac
