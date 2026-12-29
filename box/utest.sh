#!/bin/bash
# Runs the unit tests and prints one line, or the failures.
cd "$(dirname "$0")"; mkdir -p build; ../tv/native/build.sh || exit 1
./gradlew -q testDebugUnitTest > build/utest.log 2>&1; r=$?
grep -E '^e:|FAILED|Error' build/utest.log | cut -c1-190 | head -20
python3 -I - <<'P'
import glob,re
t=f=0
for x in glob.glob('app/build/test-results/testDebugUnitTest/*.xml'):
    m=re.search(r'tests="(\d+)" skipped="\d+" failures="(\d+)" errors="(\d+)"',open(x).read()); t+=int(m[1]); f+=int(m[2])+int(m[3])
print('tests',t,'failed',f)
P
exit $r
