#!/bin/sh
# Takes the pictures for the list of widgets from a phone or emulator on which WidgetTest has just run.
cd "$(dirname "$0")/.."
for k in player bar cover playlist equalizer; do
  MSYS_NO_PATHCONV=1 adb exec-out run-as app.faceplate.player.debug cat cache/widget_$k.png > app/src/main/res/drawable-nodpi/widget_$k.png
done
