#!/usr/bin/env bash
# Downloads the exact versions of the native libraries Faceplate is built from and checks their SHA-256.
set -euo pipefail
NATIVE_DIR="${NATIVE_DIR:-$HOME/faceplate-native}"
mkdir -p "$NATIVE_DIR/src" "$NATIVE_DIR/dl"; cd "$NATIVE_DIR"
get(){ # url file sha256 dir
  [ -d "src/$4" ] && return
  [ -f "dl/$2" ] || curl -fsSL --retry 4 -o "dl/$2" "$1"
  echo "$3  dl/$2" | sha256sum -c - >/dev/null || { echo "checksum mismatch: $2" >&2; exit 1; }
  mkdir -p "src/$4.part" && tar -xf "dl/$2" -C "src/$4.part" --strip-components=1 && mv "src/$4.part" "src/$4"
  echo "ok $4"
}
get https://ffmpeg.org/releases/ffmpeg-9.1.tar.xz ffmpeg-9.1.tar.xz 1a4d394ae63d190a526cd052eb4415c156b5c5e2df37efab41a7de0b8fde2433 ffmpeg-9.1
get "https://lib.openmpt.org/files/libopenmpt/src/libopenmpt-0.8.11+release.autotools.tar.gz" libopenmpt-0.8.11.tar.gz 8cb9e1952fa7dc362a31cce97a6c4586de22edf042de427121a8d4919d77e724 libopenmpt
get https://github.com/taglib/taglib/releases/download/v2.3.2/taglib-2.3.2.tar.gz taglib-2.3.2.tar.gz 3ca2d8afaa7f1cf7f6ed10e511ebc368bfacd6dcaa3dbfa690b89e502e8963dc taglib
get https://github.com/nemtrif/utfcpp/archive/refs/tags/v5.0.2.tar.gz utfcpp-5.0.2.tar.gz 45513ca4a755cdefcf15f72bb56c27974bc6aa35fe0bb8803f2aae39360cb2b0 utfcpp
