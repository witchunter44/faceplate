#!/usr/bin/env bash
# Builds libopenmpt and TagLib for one ABI:  tools/build-deps.sh <abi>
# Needs ANDROID_NDK and CMAKE_DIR (the SDK's cmake/<version>/bin, which also contains ninja).
set -euo pipefail
ABI="$1"; HERE="$(cd "$(dirname "$0")" && pwd)"
NATIVE_DIR="${NATIVE_DIR:-$HOME/faceplate-native}"; JOBS="${JOBS:-4}"
path(){ if command -v cygpath >/dev/null; then cygpath -m "$1"; else echo "$1"; fi; }
B="$NATIVE_DIR/build/deps-$ABI"; rm -rf "$B"; mkdir -p "$B"
"$CMAKE_DIR/cmake" -G Ninja -S "$(path "$HERE/native-deps")" -B "$(path "$B")" -DCMAKE_MAKE_PROGRAM="$(path "$CMAKE_DIR/ninja")" \
  -DCMAKE_TOOLCHAIN_FILE="$(path "$ANDROID_NDK")/build/cmake/android.toolchain.cmake" -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-26 \
  -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -DSOURCES="$(path "$NATIVE_DIR/src")" -DCMAKE_INSTALL_PREFIX="$(path "$NATIVE_DIR/out/$ABI")" > "$B/configure.log" 2>&1 || { tail -30 "$B/configure.log"; exit 1; }
"$CMAKE_DIR/cmake" --build "$(path "$B")" -j "$JOBS" --target install > "$B/build.log" 2>&1 || { grep -nE 'error' "$B/build.log" | head -20; exit 1; }
echo "$ABI ok"
