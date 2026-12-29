#!/bin/sh
# Builds the stores with the host core and runs their tests: plain, with ASan and UBSan, with TSan.
set -e
cd "$(dirname "$0")"; out=$(mktemp -d); trap 'rm -rf "$out"' EXIT
(cd ../.. && blood build liste --emit staticlib -o "$out/core.a" >/dev/null)
run() { name=$1; shift; what=$1; shift; arg=$1; shift
    clang -std=c23 -Wall -Wextra -Werror -Wno-unused-result "$@" $what "$out/core.a" -lz -o "$out/$name"
    mkdir "$out/$name.d"; TMPDIR="$out/$name.d" "$out/$name" $arg > "$out/$name.txt" 2>&1 || touch "$out/bad"; }
L="list_store.c store_test.c"; G="guide_store.c guide_test.c"
run plain "$L" 200 -O2 & run asan "$L" 30 -O1 -g -fsanitize=address,undefined & run tsan "$L" threads -O1 -g -fsanitize=thread &
run guide "$G" "" -O2 & run guide-asan "$G" "" -O1 -g -fsanitize=address,undefined & wait
for n in plain asan tsan guide guide-asan; do echo "== $n"; head -40 "$out/$n.txt"; done
[ ! -e "$out/bad" ]
