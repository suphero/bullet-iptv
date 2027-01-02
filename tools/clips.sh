#!/bin/bash
# Makes the test videos in the given folder: moving picture, a tone, burnt-in time. Nothing from the real list.
set -euo pipefail
D=${1:?folder}; mkdir -p "$D"; cd "$D"
V="testsrc2=s=1280x720:r=25"; T=(-c:v libx264 -preset veryfast -pix_fmt yuv420p -g 50)
f() { ffmpeg -nostdin -v error -y "$@"; }
six="sine=440:r=48000,volume=0.5,pan=5.1|FL=c0|FR=c0|FC=c0|LFE=c0|BL=c0|BR=c0"
printf '1\n00:00:01,000 --> 00:01:58,000\nTürkçe altyazı: ığüşöç İ\n' > tr.srt; printf '1\n00:00:01,000 --> 00:01:58,000\nEnglish subtitle\n' > en.srt
f -f lavfi -i "$V" -f lavfi -i sine=440:r=48000 -t 120 "${T[@]}" -c:a aac aac.mp4 &
f -f lavfi -i "$V" -f lavfi -i sine=440:r=48000 -t 60 "${T[@]}" -c:a mp2 mp2.ts &
f -f lavfi -i "$V" -f lavfi -i "$six" -t 60 "${T[@]}" -c:a ac3 ac3.mkv &
f -f lavfi -i "$V" -f lavfi -i "$six" -t 60 "${T[@]}" -c:a eac3 eac3.mkv &
wait
f -f lavfi -i "$V" -f lavfi -i sine=440:r=48000 -f lavfi -i sine=880:r=48000 -i en.srt -i tr.srt -t 120 -map 0 -map 1 -map 2 -map 3 -map 4 "${T[@]}" -c:a aac -c:s srt \
  -metadata:s:a:0 language=eng -metadata:s:a:1 language=tur -metadata:s:s:0 language=eng -metadata:s:s:1 language=tur two.mkv &
f -f lavfi -i "$V" -f lavfi -i sine=440:r=48000 -i en.srt -i tr.srt -t 60 -map 0 -map 1 -map 2 -map 3 "${T[@]}" -c:a aac -c:s srt \
  -metadata:s:a:0 language=eng -metadata:s:s:0 language=eng -metadata:s:s:1 language=tur foreign.mkv &
f -f lavfi -i "$V" -f lavfi -i sine=440:r=48000 -t 60 -c:v mpeg4 -vtag XVID -b:v 2M -c:a mp2 mp2.avi &
f -f lavfi -i "$V" -f lavfi -i sine=440:r=48000 -t 12 "${T[@]}" -c:a aac short.mkv &
wait
f -i two.mkv -map 0 -c copy -metadata:s:a language=tur -metadata:s:s language=tur same.mkv # two sounds that call themselves Turkish
f -i short.mkv -c copy -hls_time 4 -hls_list_size 0 hls.m3u8; ls -la
