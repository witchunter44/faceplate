#!/usr/bin/env bash
# Runs the engine checks on a connected device or emulator.
#   tools/test-engine.sh <dir made by make-test-audio.py> [abi]
# Needs adb on the PATH, ANDROID_NDK, CMAKE_DIR and NATIVE_DIR (see docs/BUILDING.md).
set -euo pipefail
AUDIO="$1"; HERE="$(cd "$(dirname "$0")/.." && pwd)"
ABI="${2:-$(adb shell getprop ro.product.cpu.abi | tr -d '\r')}"
path(){ if command -v cygpath >/dev/null; then cygpath -m "$1"; else echo "$1"; fi; }
export MSYS_NO_PATHCONV=1
B="$NATIVE_DIR/build/test-$ABI"; mkdir -p "$B"; rm -f "$B/engine_test"  # never test an old one
[ -f "$B/build.ninja" ] || "$CMAKE_DIR/cmake" -G Ninja -S "$(path "$HERE/engine/src/main/cpp")" -B "$(path "$B")" -DCMAKE_MAKE_PROGRAM="$(path "$CMAKE_DIR/ninja")" \
  -DCMAKE_TOOLCHAIN_FILE="$(path "$ANDROID_NDK")/build/cmake/android.toolchain.cmake" -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release -DFACEPLATE_TESTS=ON -DFACEPLATE_NATIVE="$(path "$NATIVE_DIR")" > "$B/configure.log" 2>&1 || { cat "$B/configure.log"; exit 1; }
"$CMAKE_DIR/cmake" --build "$(path "$B")" 2>&1 | grep -E "error|warning|FAILED" -A4 || true
[ -f "$B/engine_test" ] || exit 1
[ -n "${BUILD_ONLY:-}" ] && exit 0
D=/data/local/tmp/faceplate
adb shell "rm -rf $D; mkdir -p $D" ; adb push "$(path "$B/engine_test")" $D/ >/dev/null; adb push "$(path "$AUDIO")/." $D/audio >/dev/null
# one process per file, four at a time: a crash in one format cannot hide the others
{
  echo 'cd /data/local/tmp/faceplate; chmod 755 engine_test; n=0; run(){ ./engine_test "$@" > out.$n 2>&1; c=$?; [ $c -gt 1 ] && echo "FAIL crashed ($c): $*" >> out.$n; }'
  add(){ echo "run $* & n=\$((n+1)); [ \$((n%4)) = 0 ] && wait"; }
  while read -r name ms hz; do [ "${name:0:1}" = "#" ] || [ -z "$name" ] || add file "audio/$name" "$ms" "$hz"; done < <(tr -d '\r' < "$AUDIO/manifest.txt")
  add equalizer; add linear; add mixing; add loudness; add modulator
  add dsd audio/dsd64.dsf 440; add dsd audio/dsd64.dff 440
  add gapless audio/gapless-a.flac audio/gapless-b.flac 1000 48000; add gapless audio/gapless-a.flac audio/gapless-b.flac 1000 44100
  add queue audio/gapless-a.flac audio/mp3-vbr.mp3 audio/opus.opus; add range audio/flac16.flac 440; add range audio/wavpack.wv 440
  for t in mp3-vbr.mp3 flac16.flac alac.m4a vorbis.ogg opus.opus wma2.wma wavpack.wv tta.tta wav16.wav aiff.aiff luckynight-partial.ape inside-mp8.mpc dsd64.dsf; do echo "cp audio/$t tag-$t"; add tags "./tag-$t"; done
  echo 'wait; cat out.*'
} > "$B/run.sh"
adb push "$(path "$B/run.sh")" $D/run.sh >/dev/null
adb shell "sh $D/run.sh" | tr -d '\r' | sort > "$B/result.txt"; cat "$B/result.txt"
echo "$(grep -c '^ok' "$B/result.txt") passed, $(grep -c '^FAIL' "$B/result.txt" || true) failed"
! grep -q '^FAIL' "$B/result.txt"
