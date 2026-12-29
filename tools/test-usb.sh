#!/usr/bin/env bash
# Checks the USB driver against software DACs that plug themselves into an emulator (a system image that allows "adb root").
#   tools/test-usb.sh [abi]      build first with tools/test-engine.sh or BUILD_ONLY=1
set -euo pipefail
ABI="${1:-x86_64}"; B="$NATIVE_DIR/build/test-$ABI"
path(){ if command -v cygpath >/dev/null; then cygpath -m "$1"; else echo "$1"; fi; }
export MSYS_NO_PATHCONV=1
adb root >/dev/null; adb wait-for-device; D=/data/local/tmp/faceplate-usb; adb shell mkdir -p $D
adb push "$(path "$B/engine_test")" "$(path "$B/fake_dac")" $D/ >/dev/null
cat > "$B/usb.sh" <<'S'
cd /data/local/tmp/faceplate-usb; chmod 755 engine_test fake_dac
# plug <kind> <port> <"rate kind seconds">...    kinds: 0 PCM, 1 DSD in PCM, 2 DSD, 3 PCM made DSD in PCM, 4 PCM made DSD
plug(){
  kind=$1; port=$2; shift 2
  ./fake_dac $kind cap.$kind $port > dac.$kind 2>&1 & P=$!
  node=""; for i in 1 2 3 4 5 6 7 8 9 10; do sleep 0.4; for d in /sys/bus/usb/devices/*; do
    [ "$(cat $d/product 2>/dev/null)" = "Virtual DAC $kind" ] && node=$(printf "/dev/bus/usb/%03d/%03d" $(cat $d/busnum) $(cat $d/devnum)); done; [ -n "$node" ] && break; done
  sleep 1
  for t in "$@"; do timeout 40 ./engine_test usb $node cap.$kind $t | sed "s/^/$kind: /"; done
  sleep 0.5; cat /proc/asound/cards | grep -q "Virtual DAC $kind" && echo "$kind: ok   Android has the DAC back" || echo "$kind: FAIL Android did not get the DAC back"
  kill $P; sleep 0.3; sed "s/^/$kind: DAC says: /" dac.$kind | grep -E "stream of|unknown|cannot" | grep -v "21 04"; rm -f cap.$kind
}
plug uac2 0 "44100 0 2" "96000 0 1" "352800 0 1" "768000 0 1" "176400 1 1" "352800 1 1" "176400 2 1" "705600 2 1" "176400 3 1" "352800 3 1" "176400 4 1" > r1 2>&1 &
{ plug uac2-24 1 "44100 0 2" "96000 0 1"; plug uac1 2 "44100 0 2" "96000 0 1"; plug uac1-old 3 "48000 0 2"; } > r2 2>&1 &
wait; cat r1 r2; grep -q FAIL r1 r2 && exit 1 || exit 0
S
adb push "$(path "$B/usb.sh")" $D/ >/dev/null
adb shell "sh $D/usb.sh"
