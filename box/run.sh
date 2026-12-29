#!/bin/bash
# build | bundle | install | open | log | clean      The box's address comes from box.env, which Git ignores.
set -euo pipefail
cd "$(dirname "$0")"; . ./box.env; export BULLET_VERSION=${BULLET_VERSION:-$(cat ../VERSION)}
APP=ev.iptv.box; ADB="$HOME/Library/Android/sdk/platform-tools/adb -s $BOX"
case $1 in
build) python3 -I ../tools/words.py; ../tv/native/build.sh; ./gradlew -q assembleRelease;;
bundle) . ../phone/store.env; python3 -I ../tools/words.py; ../tv/native/build.sh; ./gradlew -q bundleRelease -Pstore="${BUILD:?}";; # for Google Play
install) $ADB install -r app/build/outputs/apk/release/app-release.apk | tail -1; bash run.sh open;;
open) $ADB shell am start -n $APP/.MainActivity >/dev/null;;
log) $ADB logcat -d -v time -s BOX AndroidRuntime | tail -"${2:-30}";;
clean) $ADB uninstall $APP;;
*) echo "unknown: $1" >&2; exit 2;;
esac
