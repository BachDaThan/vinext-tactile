#!/usr/bin/env bash
# Requires a booted, hardware-accelerated Android emulator (API31 or newer).
# An emulated ambient sensor is NOT BatteryManager's temperature: inject both.
set -euo pipefail
cd "$(dirname "$0")/.."
for tool in java gradle adb; do
  command -v "$tool" >/dev/null || { echo "[BLOCKED] $tool missing; KVM tests NOT RUN" >&2; exit 2; }
done
mkdir -p build/reports
adb wait-for-device
gradle -p android :app:installDebug :plugin:installDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace 2>&1 | tee build/reports/kvm-build.log
SDK="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
if [ "$SDK" -ge 33 ]; then adb shell pm grant com.vinext.tactile android.permission.POST_NOTIFICATIONS; fi
adb shell appops set com.vinext.tactile SYSTEM_ALERT_WINDOW allow
adb shell appops set com.vinext.tactile GET_USAGE_STATS allow
adb shell settings put secure enabled_accessibility_services com.vinext.tactile.plugin/com.vinext.tactile.plugin.TactileAccessibilityService
adb shell settings put secure accessibility_enabled 1

emu_temperature() {
  local result
  result="$(adb emu sensor set temperature "$1")"
  printf '%s\n' "$result"
  if grep -q '^KO' <<< "$result"; then echo "::error::Emulator temperature sensor injection failed"; exit 1; fi
}
trap 'adb shell dumpsys battery reset' EXIT
emu_temperature 36.4
adb shell dumpsys battery unplug
adb shell dumpsys battery set temp 364
gradle -p android :app:connectedDebugAndroidTest --no-daemon --stacktrace 2>&1 | tee build/reports/kvm-gradle.log
python3 scripts/check_test_results.py 'android/app/build/outputs/androidTest-results/connected/**/TEST-*.xml' \
  --require-class com.vinext.tactile.TactileInstrumentedTest --minimum-tests 5 \
  --require-class-count com.vinext.tactile.TactileInstrumentedTest=5 \
  --out build/reports/tier3.json

# Second OS hardware injection, with a real runner invocation, not just an adb log.
emu_temperature 39.2
adb shell dumpsys battery set temp 392
adb shell am instrument -w -r \
  -e class com.vinext.tactile.TactileInstrumentedTest#serviceWarnsAt39CWithoutRepeatedPulsesAndSurvivesBackground \
  com.vinext.tactile.test/androidx.test.runner.AndroidJUnitRunner | tr -d '\r' | tee build/reports/kvm-39c.log
if ! grep -Eq '^OK \(1 test\)' build/reports/kvm-39c.log || \
   grep -Eq 'FAILURES|INSTRUMENTATION_FAILED|Process crashed|shortMsg=' build/reports/kvm-39c.log; then
  echo "::error::39.2C instrumented hardware scenario failed or did not execute" >&2
  exit 1
fi
bash scripts/uinput_touch_injector.sh
echo "[Tier3] KVM runner + 36.4/39.2C hardware + MotionEvent + foreground survival: hard_failures=0 skipped=0"
