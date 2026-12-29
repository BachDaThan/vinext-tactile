#!/usr/bin/env bash
# Requires a booted, hardware-accelerated Android emulator (API31 or newer).
# An emulated ambient sensor is NOT BatteryManager's temperature: inject both.
set -Eeuo pipefail
cd "$(dirname "$0")/.."
for tool in java gradle adb; do
  command -v "$tool" >/dev/null || { echo "[BLOCKED] $tool missing; KVM tests NOT RUN" >&2; exit 2; }
done
mkdir -p build/reports
exec > >(tee build/reports/kvm-scenario.log) 2>&1
ORIGINAL_SCREEN_OFF_TIMEOUT=""

cleanup() {
  timeout 10s adb shell dumpsys battery reset >/dev/null 2>&1 || true
  if [ "$ORIGINAL_SCREEN_OFF_TIMEOUT" = null ]; then
    timeout 10s adb shell settings delete system screen_off_timeout >/dev/null 2>&1 || true
  elif [ -n "$ORIGINAL_SCREEN_OFF_TIMEOUT" ]; then
    timeout 10s adb shell settings put system screen_off_timeout "$ORIGINAL_SCREEN_OFF_TIMEOUT" >/dev/null 2>&1 || true
  fi
}

report_failure() {
  local rc="$1" line="$2" command="$3"
  trap - ERR
  echo "::error::KVM scenario failed (exit=$rc, line=$line): $command" >&2
  # Preserve the original failure and collect bounded diagnostics, never retry tests.
  timeout 10s adb shell dumpsys window windows > build/reports/kvm-window-failure.txt 2>&1 || true
  timeout 10s adb shell dumpsys power > build/reports/kvm-power-failure.txt 2>&1 || true
  timeout 10s adb shell dumpsys activity activities > build/reports/kvm-activity-failure.txt 2>&1 || true
  timeout 10s adb logcat -d -v raw -s ViNextKvm:I AndroidRuntime:E '*:S' > build/reports/kvm-focus.log 2>&1 || true
  python3 scripts/annotate_ci_failure.py --metrics build/reports/kvm-focus.log || true
  python3 - <<'PY' || true
from pathlib import Path
import re
lines = []
for name in ('window', 'power', 'activity'):
    path = Path(f'build/reports/kvm-{name}-failure.txt')
    lines.extend(line.strip() for line in path.read_text(errors='replace').splitlines()
                 if re.search(r'mCurrentFocus|mFocusedApp|mTopFocusedDisplayId|mWakefulness=|'
                              r'mIsPowered=|mScreenOffTimeoutSetting=|mResumedActivity|'
                              r'topResumedActivity|KeyguardShowing|mShowingLockscreen', line))
text = 'Device dump after failure (may include teardown state):\n' + '\n'.join(lines[:20])
print('::notice::' + text[:5000].replace('%', '%25').replace('\r', '%0D').replace('\n', '%0A'))
PY
  exit "$rc"
}
trap 'report_failure "$?" "$LINENO" "$BASH_COMMAND"' ERR
trap cleanup EXIT
adb wait-for-device
# The runner sends MENU at boot, but the build can outlast the default screen
# timeout and battery-unplug injection defeats "stay on while charging". Keep
# only this disposable fixture awake; restore its original setting on exit.
ORIGINAL_SCREEN_OFF_TIMEOUT="$(adb shell settings get system screen_off_timeout | tr -d '\r')"
[[ "$ORIGINAL_SCREEN_OFF_TIMEOUT" = null || "$ORIGINAL_SCREEN_OFF_TIMEOUT" =~ ^[0-9]+$ ]]
adb shell settings put system screen_off_timeout 2147483647
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
echo "::notice::Emulator input fixture: screen timeout saved ($ORIGINAL_SCREEN_OFF_TIMEOUT); wake/unlock requested; instrumentation asserts actual readiness"
gradle -p android :app:installDebug :plugin:installDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace 2>&1 | tee build/reports/kvm-build.log
echo "::notice::NDK/debug Core + GuardPlugin + instrumentation APKs built and installed"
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
  if grep -q '^KO' <<< "$result" || ! grep -q '^OK' <<< "$result"; then
    echo "::error::Emulator temperature sensor injection failed" >&2
    exit 1
  fi
  echo "::notice::Emulator sensor accepted temperature=$1 (battery is injected separately)"
}
emu_temperature 36.4
adb shell dumpsys battery unplug
adb shell dumpsys battery set temp 364
# AGP 8.9.1 defaults to uninstalling the target AND test APKs when UTP finishes.
# Retain both for the separate am-instrument replay and the OS-input scenario.
# This changes cleanup only: no tests, permissions or assertions are bypassed.
gradle -p android :app:connectedDebugAndroidTest \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  --no-daemon --stacktrace 2>&1 | tee build/reports/kvm-gradle.log
adb logcat -d -v raw -s ViNextKvm:I '*:S' > build/reports/kvm-focus.log
python3 scripts/annotate_ci_failure.py --metrics build/reports/kvm-focus.log
python3 scripts/check_test_results.py 'android/app/build/outputs/androidTest-results/connected/**/TEST-*.xml' \
  --require-class com.vinext.tactile.TactileInstrumentedTest --minimum-tests 5 \
  --require-class-count com.vinext.tactile.TactileInstrumentedTest=5 \
  --out build/reports/tier3.json
for package in com.vinext.tactile com.vinext.tactile.test com.vinext.tactile.plugin; do
  if ! adb shell pm path "$package" | grep -q '^package:'; then
    echo "::error::UTP cleanup removed $package; independent replay cannot execute" >&2
    exit 1
  fi
done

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
echo "::notice::Independent 39.2C instrumentation replay: 1 test PASS, no skip"
bash scripts/uinput_touch_injector.sh 2>&1 | tee build/reports/kvm-host.log
python3 scripts/annotate_ci_failure.py --metrics build/reports/kvm-host.log
echo "::notice::KVM API$SDK: 5-test suite + independent 39.2C test + actual OS input/foreground PID checks PASS; hard_failures=0 skipped=0"
