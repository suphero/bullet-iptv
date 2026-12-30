#!/bin/bash
# The phones' own C, checked on the Mac with the address and undefined-behaviour sanitizers. Needs Homebrew's ffmpeg. usage: test.sh [name...]
# All run side by side but `source`. It fails when any of them does, and says which.
set -euo pipefail
cd "$(dirname "$0")"; out=$(mktemp -d); trap 'kill $(jobs -p) 2>/dev/null || :; rm -rf "$out"' EXIT; B=/opt/homebrew
clips() { mkdir "$out/clips"; cd "$out/clips"; F="ffmpeg -loglevel error -y"
    $F -f lavfi -i testsrc2=s=1280x720:r=25:d=20 -f lavfi -i "sine=440:d=20:r=48000" -c:v libx264 -preset veryfast -b:v 2M -g 50 -bf 3 -c:a aac -ac 2 aac.mkv
    for a in ac3 eac3 mp2; do $F -i aac.mkv -c:v copy -c:a $a $a.mkv & done; wait
    $F -i aac.mkv -c:v copy -c:a ac3 -ac 6 ac351.mkv & $F -i aac.mkv -c:v copy -c:a ac3 -f mpegts live.ts & $F -i aac.mkv -c:v copy -c:a ac3 -output_ts_offset 3000 -f mpegts later.ts & $F -i aac.mkv -c:v copy -c:a ac3 ac3.mp4 & $F -i aac.mkv -vn -c copy sound.mkv &
    $F -i aac.mkv -c:v libx265 -preset ultrafast -x265-params log-level=none:keyint=50 -c:a copy hevc.mkv & $F -i aac.mkv -vf scale=624:352 -c:v mpeg4 -bf 2 -b:v 1M -g 60 -c:a mp3 old.avi & $F -i aac.mkv -t 2 -vf scale=3840:2160 -r 50 -c:v libx265 -preset ultrafast -x265-params log-level=none -an huge.mkv &
    { $F -i aac.mkv -vf scale=1280:720,interlace=scan=tff -r 25 -c:v libx264 -preset veryfast -g 50 -flags +ildct+ilme -x264opts tff=1 -c:a mp2 woven.mkv; $F -i woven.mkv -c copy woven.ts; } &
    $F -i aac.mkv -f lavfi -i sine=300:d=34:r=48000 -map 0:v -map 1:a -c:v copy -c:a ac3 longsound.mkv & $F -i aac.mkv -c copy -f matroska -live 1 pipe:1 | cat > notable.mkv &
    $F -i aac.mkv -c copy -bsf:v h264_mp4toannexb h264.avi &
    printf '1\n00:00:07,950 --> 00:00:09,000\nkenar\n\n' > edge.srt; $F -i aac.mkv -i edge.srt -map 0 -map 1 -c copy -metadata:s:a:0 language=eng -metadata:s:s:0 language=tur edge.mkv &
    printf '1\n00:00:01,000 --> 00:00:02,000\n\xde\xfdk \xfd\xf0d\xfdr \xdd\xd0\n\n' > old.srt; $F -i aac.mkv -i old.srt -map 0 -map 1 -c copy -metadata:s:a:0 language=eng -metadata:s:s:0 language=tur old_words.mkv &
    { $F -i ac3.mkv -t 8 -c copy -f mpegts j1.ts; $F -i ac3.mkv -t 8 -c copy -output_ts_offset 5000 -f mpegts j2.ts; $F -i ac3.mkv -t 8 -c copy -output_ts_offset 100 -f mpegts j3.ts; cat j1.ts j2.ts j3.ts > jumps.ts; } &
    printf '1\n00:00:01,000 --> 00:00:02,000\nwell\n\n' > e.srt; printf '1\n00:00:01,000 --> 00:00:02,000\n<i>Şu</i> <çok> iyi\n{\\an8}iki satır & bir\n\n2\n00:00:05,000 --> 00:00:09,000\nğüöı\n\n3\n00:00:13,000 --> 00:00:14,000\nson\n\n' > t.srt
    printf '[Script Info]\nScriptType: v4.00+\n\n[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\nDialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,{\\pos(1,2)}Bir\\Niki\nDialogue: 0,0:00:02.00,0:00:03.00,Default,,0,0,0,,{\\p1}m 0 0 l 9 9\n' > t.ass
    $F -i aac.mkv -i e.srt -i t.srt -i t.ass -map 0:v -map 0:a -map 1 -map 2 -map 3 -c copy -metadata:s:a:0 language=eng -metadata:s:s:0 language=eng -metadata:s:s:1 language=tur -metadata:s:s:1 title=Tam -metadata:s:s:2 language=tur words.mkv &
    $F -i aac.mkv -map 0:v -map 0:a -map 0:a -c:v copy -c:a ac3 -ar:a:1 44100 -metadata:s:a:0 language=eng -metadata:s:a:1 language=tur two.mkv &
    $F -i aac.mkv -i e.srt -i t.srt -map 0:v -map 0:a -map 0:a -map 1 -map 2 -c copy -metadata:s:a:0 language=eng -metadata:s:a:1 language=fre -metadata:s:s:0 language=eng -metadata:s:s:1 language=tur -disposition:s:0 default -disposition:s:1 0 many.mkv &
    $F -i aac.mkv -i t.srt -map 0 -map 1 -c copy -metadata:s:a:0 language=eng -metadata:s:s:0 language=tur one.mkv &
    for x in '1:alt' '2:{\an8}üst' '3:{\an5}orta' '4:{\an7}sol üst' '5:{\an3}sağ alt'; do printf '%s\n00:00:0%s,000 --> 00:00:0%s,500\n%s\n\n' "${x%%:*}" "${x%%:*}" "${x%%:*}" "${x#*:}"; done > p.srt; $F -i aac.mkv -i p.srt -map 0 -map 1 -c copy -metadata:s:a:0 language=eng -metadata:s:s:0 language=tur places.mkv & wait; cd - >/dev/null; }
L="-I$B/include -L$B/lib -lavformat -lavcodec -lavutil -lswresample -lswscale"; T="serve.c flow.c repack.c source.c"; bad=0; pids=(); names=()
# one SANITIZER NAME FILES...: builds a suite and runs it, or part 2 of it for NAME.2, in a folder of its own, for the suites write there too.
one() { mkdir "$out/$2.d"; [ ! -d "$out/clips" ] || ln -s "$out"/clips/* "$out/$2.d"; case $2 in *.*) part=${2##*.};; *) part=;; esac
    cc -std=gnu23 -Wall -Wextra -Wno-unused-parameter -g -O1 -fsanitize=$1 ${@:3} -o "$out/$2" && exec "$out/$2" "$out/$2.d" $part; }
start() { one "$@" > "$out/$2.log" 2>&1 & pids+=($!); names+=($2); }
# Waits for all that was started and shows what each said.
ends() { local i code; for ((i = 0; i < ${#pids[@]}; i++)); do code=0; wait ${pids[i]} || code=$?; head -40 "$out/${names[i]}.log" | sed "s/^/${names[i]}: /"; [ $code = 0 ] || { echo "FAILED: ${names[i]} ($code)"; bad=1; }; done; pids=(); names=(); }
all=" ${*:-tries address picture castwire source repack serve desk} "
case $all in *" repack "*|*" serve "*|*" desk "*) clips;; esac
for t in $all; do case $t in
    tries) start address,undefined tries tries.c tries_test.c;;
    address) start address,undefined address address_test.c;;
    picture) start address,undefined picture picture_test.c;;
    castwire) start address,undefined castwire castwire.c castwire_test.c;;
    repack) for p in 1 2 3; do start address,undefined repack.$p repack.c source.c repack_test.c $L; done;;
    serve) for p in 1 2; do start address,undefined serve.$p $T serve_test.c $L; start thread serve-threads.$p $T serve_test.c $L; done;;
    desk) start address,undefined desk desk.c $T desk_test.c $L; start thread desk-threads desk.c $T desk_test.c $L;;
    source) ;;
    *) echo "no suite: $t"; bad=1;;
esac; done; ends
# This one counts connections and seconds, so nothing else runs beside it.
case $all in *" source "*) start address,undefined source source.c source_test.c $L; ends; start thread source-threads source.c source_test.c $L; ends;; esac
exit $bad
