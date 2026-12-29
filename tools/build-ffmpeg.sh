#!/usr/bin/env bash
# Builds a small, audio-only, LGPL FFmpeg as static libraries for Faceplate.
#   tools/build-ffmpeg.sh <abi>        abi: arm64-v8a | armeabi-v7a | x86_64
# Runs on Linux, macOS and Windows (MSYS2 shell with make, diffutils and nasm).
# Needs ANDROID_NDK. Works in NATIVE_DIR, which must not contain spaces.
set -euo pipefail
ABI="$1"
FFMPEG_VERSION=9.1
API=26
: "${ANDROID_NDK:?point ANDROID_NDK at an NDK r28 or newer}"
NATIVE_DIR="${NATIVE_DIR:-$HOME/faceplate-native}"
JOBS="${JOBS:-4}"

case "$(uname -s)" in
  Linux*)  HOST=linux-x86_64;   EXE= ;;
  Darwin*) HOST=darwin-x86_64;  EXE= ;;
  *)       HOST=windows-x86_64; EXE=.exe ;;
esac
TC="$ANDROID_NDK/toolchains/llvm/prebuilt/$HOST/bin"

case "$ABI" in
  arm64-v8a)   ARCH=aarch64; CPU=armv8-a; TRIPLE=aarch64-linux-android$API;    EXTRA=() ;;
  armeabi-v7a) ARCH=arm;     CPU=armv7-a; TRIPLE=armv7a-linux-androideabi$API; EXTRA=(--enable-neon --enable-thumb) ;;
  # x86_64 is for emulators and Chromebooks; assembly is left out so that the build does not depend on nasm
  x86_64)      ARCH=x86_64;  CPU=x86-64;  TRIPLE=x86_64-linux-android$API;     EXTRA=(--disable-x86asm) ;;
  *) echo "unknown ABI: $ABI" >&2; exit 1 ;;
esac

DECODERS=aac,aac_latm,ac3,eac3,dca,mlp,truehd,alac,als,ape,atrac1,atrac3,atrac3al,atrac3p,atrac3pal,atrac9,bonk,cook,\
dsd_lsbf,dsd_lsbf_planar,dsd_msbf,dsd_msbf_planar,dst,flac,g723_1,g729,gsm,gsm_ms,amrnb,amrwb,imc,mace3,mace6,\
mp1float,mp2float,mp3float,mpc7,mpc8,nellymoser,opus,osq,qdm2,qdmc,ra_144,ra_288,ralf,shorten,sipr,speex,tak,tta,twinvq,vorbis,\
wavarc,wavpack,wmalossless,wmapro,wmav1,wmav2,wmavoice,eightsvx_exp,eightsvx_fib,\
'pcm_*','adpcm_*'
DEMUXERS=aac,ac3,eac3,aiff,amr,amrnb,amrwb,ape,asf,au,avi,bonk,caf,dsf,dts,dtshd,flac,flv,g722,g726,gsm,iff,loas,matroska,mlp,mov,mp3,\
mpc,mpc8,mpegps,mpegts,oma,ogg,osq,qcp,rm,shorten,sox,tak,truehd,tta,voc,vqf,w64,wav,wavarc,wsd,wv,xa,xwma
PARSERS=aac,aac_latm,ac3,amr,cook,dca,flac,g723_1,g729,gsm,mlp,mpegaudio,opus,sipr,tak,vorbis

SRC="$NATIVE_DIR/src/ffmpeg-$FFMPEG_VERSION"
BUILD="$NATIVE_DIR/build/ffmpeg-$ABI"
OUT="$NATIVE_DIR/out/$ABI"
[ -f "$SRC/configure" ] || { echo "missing $SRC, run tools/fetch-sources.sh first" >&2; exit 1; }

# FFmpeg writes the names of its source files into the library: only the part inside its own folder, not where it lies on this computer
WHERE="$SRC"; if command -v cygpath >/dev/null; then WHERE="$(cygpath -m "$SRC")"; fi

rm -rf "$BUILD"; mkdir -p "$BUILD/tmp" "$OUT"; cd "$BUILD"
export TMPDIR="$BUILD/tmp"

"$SRC/configure" \
  --prefix="$OUT" --target-os=android --arch=$ARCH --cpu=$CPU --enable-cross-compile \
  --cc="$TC/clang$EXE --target=$TRIPLE" --cxx="$TC/clang++$EXE --target=$TRIPLE" --ld="$TC/clang$EXE --target=$TRIPLE" \
  --ar="$TC/llvm-ar$EXE" --ranlib="$TC/llvm-ranlib$EXE" --nm="$TC/llvm-nm$EXE" --strip="$TC/llvm-strip$EXE" --pkg-config=false \
  --extra-cflags="-fPIC -O2 -ffunction-sections -fdata-sections -ffile-prefix-map=$WHERE/=ffmpeg/" \
  --enable-static --disable-shared --enable-pic --disable-debug --disable-autodetect \
  --disable-programs --disable-doc --disable-network --disable-everything \
  --disable-avdevice --disable-avfilter --disable-swscale --enable-swresample \
  --enable-decoder="$DECODERS" --enable-demuxer="$DEMUXERS" --enable-parser="$PARSERS" \
  ${EXTRA[@]+"${EXTRA[@]}"} > configure.log 2>&1 || { tail -30 configure.log; tail -40 ffbuild/config.log; exit 1; }
grep -E '^(License|WARNING)' configure.log || true
make -j"$JOBS" > make.log 2>&1 || { grep -nE 'error|Error' make.log | head -20; tail -20 make.log; exit 1; }
make install > install.log 2>&1 || { tail -20 install.log; exit 1; }
rm -rf "$OUT/share" "$OUT/lib/pkgconfig"
ls -la "$OUT/lib"
