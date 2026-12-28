#!/bin/sh
# Builds the store with the host core and runs its tests: plain, with ASan and UBSan, with TSan.
set -e
cd "$(dirname "$0")"; out=$(mktemp -d); trap 'rm -rf "$out"' EXIT
(cd ../.. && blood build liste --emit staticlib -o "$out/core.a" >/dev/null)
run() { name=$1; shift; arg=$1; shift
    clang -std=c23 -Wall -Wextra -Werror -Wno-unused-result "$@" list_store.c store_test.c "$out/core.a" -o "$out/$name"
    mkdir "$out/$name.d"; TMPDIR="$out/$name.d" "$out/$name" $arg > "$out/$name.txt" 2>&1 || touch "$out/bad"; }
run plain 200 -O2 & run asan 30 -O1 -g -fsanitize=address,undefined & run tsan threads -O1 -g -fsanitize=thread & wait
for n in plain asan tsan; do echo "== $n"; head -40 "$out/$n.txt"; done
[ ! -e "$out/bad" ]
