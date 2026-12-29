#!/bin/sh
# Fetches docs/templates from a phone or emulator on which SkinTest has just run.
cd "$(dirname "$0")/.."
for f in sheet1-panel.png sheet1-panel-small.png sheet2-pressed.png sheet2-pressed-small.png sheet3-letters.png sheet3-letters-small.png sheet4-map.png sheet4-map-small.png print-a4.pdf print-letter.pdf; do
  MSYS_NO_PATHCONV=1 adb exec-out run-as app.faceplate.player.debug cat cache/templates/$f > docs/templates/$f
done
