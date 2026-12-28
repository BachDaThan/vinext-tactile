#!/usr/bin/env bash
# Host-side OS input/sensor/survival regression. Controlled real MotionEvent
# injection into the production adapter is asserted in TactileInstrumentedTest;
# this script does not mislabel slow adb taps as a calibrated 50/100 Hz storm.
set -euo pipefail
adb wait-for-device
START_OUT="$(adb shell am start -W -n com.vinext.tactile/.ui.MainActivity 2>&1)"
printf '%s\n' "$START_OUT"
if grep -q 'Error:' <<< "$START_OUT"; then echo "::error::MainActivity launch failed"; exit 1; fi
adb shell dumpsys battery unplug
adb shell dumpsys battery set temp 364
adb emu sensor set acceleration 0:0:9.8
BEFORE="$(adb shell pidof com.vinext.tactile | tr -d '\r')"
if [ -z "$BEFORE" ]; then echo "::error::Core process missing after MainActivity launch"; exit 1; fi
adb shell 'i=0; while [ "$i" -lt 20 ]; do input tap $((350 + i * 4)) 800; i=$((i+1)); done'
adb shell input swipe 250 1200 550 1200 500
adb shell input keyevent KEYCODE_HOME
sleep 6
AFTER="$(adb shell pidof com.vinext.tactile | tr -d '\r')"
test "$AFTER" = "$BEFORE" || { echo "::error::Process died/restarted during background scenario"; exit 1; }
SERVICES="$(adb shell dumpsys activity services com.vinext.tactile)"
if ! grep -q 'TactileOverlayService' <<< "$SERVICES" || ! grep -q 'isForeground=true' <<< "$SERVICES"; then
  printf '%s\n' "$SERVICES" >&2
  echo "::error::TactileOverlayService is not foreground after real OS input + HOME" >&2
  exit 1
fi
adb emu sensor set acceleration 4.2:3.8:6.5
sleep 2
if [ "$(adb shell pidof com.vinext.tactile | tr -d '\r')" != "$BEFORE" ]; then
  echo "::error::Core PID changed after real pickup sensor injection" >&2
  exit 1
fi
# Individual volume injections test non-crash only; the exact simultaneous
# 1.5s rescue chord is asserted through JNI in the instrumentation suite.
adb shell input keyevent KEYCODE_VOLUME_UP
adb shell input keyevent KEYCODE_VOLUME_DOWN
echo "[Tier3:host] OS input, AFK/pickup, same PID + foreground service: hard_failures=0 skipped=0"
