#!/bin/bash
# Builds the few parts of ffmpeg (LGPL) that phone/native needs, and with them libcast.so, for Android phones and tablets.
# Needs the NDK. The sources of ffmpeg and of Mbed TLS (for https) are fetched once and checked against the sums below. usage: ffmpeg.sh [ffmpeg|cast]
set -euo pipefail
cd "$(dirname "$0")"
V=8.1.1; SUM=${FFMPEG_SUM:-b6863adde98898f42602017462871b5f6333e65aec803fdd7a6308639c52edf3}
TLS=3.6.8; TLS_SUM=bc54b818e87f49c0b3281dd85d24adaede0e63b4e822e3fbd49c005a38b9595b
NDK=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/28.2.13676358}; T=$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin
OUT=$PWD/ffmpeg; CC=$T/aarch64-linux-android29-clang; what=${1:-all}
if [ $what != cast ]; then
    mkdir -p "$OUT/src"; f=$OUT/ffmpeg-$V.tar.xz
    [ -f "$f" ] || curl -fsSL "https://ffmpeg.org/releases/ffmpeg-$V.tar.xz" -o "$f"
    echo "$SUM  $f" | shasum -a 256 -c - >/dev/null
    t=$OUT/mbedtls-$TLS.tar.bz2
    [ -f "$t" ] || curl -fsSL "https://github.com/Mbed-TLS/mbedtls/releases/download/mbedtls-$TLS/mbedtls-$TLS.tar.bz2" -o "$t"
    echo "$TLS_SUM  $t" | shasum -a 256 -c - >/dev/null
    mkdir -p "$OUT/tls" "$OUT/lib" "$OUT/include"; tar -xjf "$t" -C "$OUT/tls" --strip-components 1
    (cd "$OUT/tls"; mkdir o; ls library/*.c | xargs -P 6 -I{} sh -c '"$0" -O2 -fPIC -ffunction-sections -fdata-sections -Iinclude -Ilibrary -c {} -o o/$(basename {} .c).o' "$CC"
        rm -f "$OUT/lib/libmbedtls.a"; "$T/llvm-ar" rcs "$OUT/lib/libmbedtls.a" o/*.o; cp -R include/mbedtls include/psa "$OUT/include/")
    for l in mbedx509 mbedcrypto; do rm -f "$OUT/lib/lib$l.a"; "$T/llvm-ar" rcs "$OUT/lib/lib$l.a"; done; rm -rf "$OUT/tls" # all of it is in the first one
    tar -xJf "$f" -C "$OUT/src" --strip-components 1; cd "$OUT/src"
    ./configure --prefix="$OUT" --target-os=android --arch=aarch64 --cpu=armv8-a --enable-cross-compile --cc="$CC" --nm="$T/llvm-nm" --ar="$T/llvm-ar" \
        --ranlib="$T/llvm-ranlib" --strip="$T/llvm-strip" --enable-pic --enable-static --disable-shared --disable-programs --disable-doc --disable-debug \
        --disable-everything --disable-avdevice --disable-avfilter --disable-iconv --disable-zlib --disable-bzlib --disable-lzma \
        --disable-vulkan --enable-jni --enable-mediacodec --enable-swscale --enable-swresample --enable-network --enable-version3 --enable-mbedtls --extra-cflags="-I$OUT/include" --extra-ldflags="-L$OUT/lib" \
        --enable-protocol=file,http,https,tls,tcp,crypto --enable-demuxer=matroska,mov,mpegts,avi,aac,hls --enable-muxer=mp4,mov,matroska,mpegts \
        --enable-decoder=mpeg4,msmpeg4v1,msmpeg4v2,msmpeg4v3,h263,wmv3,vc1,mpeg1video,mpeg2video,h264,hevc,aac,aac_latm,ac3,eac3,mp2,mp3,dca,flac,opus,vorbis --enable-encoder=aac,h264_mediacodec \
        --enable-parser=h264,hevc,mpeg4video,mpegvideo,vc1,h263,aac,aac_latm,ac3,mpegaudio,dca,flac,opus --enable-bsf=h264_mp4toannexb,extract_extradata,mpeg4_unpack_bframes,h264_metadata,aac_adtstoasc,vp9_superframe >"$OUT/configure.log"
    make -j"$(sysctl -n hw.ncpu)" >"$OUT/make.log" 2>&1; make install >>"$OUT/make.log" 2>&1; cd ..; rm -rf src; cd ..
fi
[ $what = ffmpeg ] && exit
N=../native; mkdir -p app/src/main/jniLibs/arm64-v8a
"$CC" -std=c23 -O2 -Wall -fPIC -shared -Wl,-soname,libcast.so -Wl,-z,defs -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384 -I"$OUT/include" -I$N \
    cast_jni.c $N/desk.c $N/serve.c $N/flow.c $N/repack.c $N/source.c $N/castwire.c -o app/src/main/jniLibs/arm64-v8a/libcast.so -L"$OUT/lib" -lavformat -lavcodec -lswscale -lswresample -lavutil -lmbedtls -lm -llog -lmediandk -landroid
"$T/llvm-strip" app/src/main/jniLibs/arm64-v8a/libcast.so; ls -la app/src/main/jniLibs/arm64-v8a/libcast.so | awk '{print $5}'
