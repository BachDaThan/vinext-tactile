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
ACTIVE_SUITE=gate-device
ORIGINAL_ACCESSIBILITY_SERVICES=""
ORIGINAL_ACCESSIBILITY_ENABLED=""

cleanup() {
  timeout 10s adb shell dumpsys battery reset >/dev/null 2>&1 || true
  for pair in "enabled_accessibility_services:$ORIGINAL_ACCESSIBILITY_SERVICES" "accessibility_enabled:$ORIGINAL_ACCESSIBILITY_ENABLED"; do
    local key="${pair%%:*}" value="${pair#*:}"
    if [ "$value" = null ]; then timeout 10s adb shell settings delete secure "$key" >/dev/null 2>&1 || true
    elif [ -n "$value" ]; then timeout 10s adb shell settings put secure "$key" "$value" >/dev/null 2>&1 || true
    fi
  done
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
  # Surface test identity + full bounded JUnit stack even when Gradle exits early.
  # The original nonzero exit is preserved; diagnostics never retry or waive a test.
  python3 scripts/check_android_results.py --suite "$ACTIVE_SUITE" --out build/reports/tier3-failed.json || true
  # Focus assertions capture the failing window BEFORE ActivityScenario cleanup.
  # Copy those full dumps from the debuggable target; post-teardown dumps below
  # are complementary, not evidence of the earlier focus owner. No test rerun.
  for name in window-displays power input activity-activities window-windows; do
    timeout 10s adb exec-out run-as com.vinext.tactile cat "cache/kvm-gate-focus/$name.txt" \
      > "build/reports/kvm-before-teardown-$name.txt" 2>&1 || true
  done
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
ORIGINAL_ACCESSIBILITY_SERVICES="$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')"
ORIGINAL_ACCESSIBILITY_ENABLED="$(adb shell settings get secure accessibility_enabled | tr -d '\r')"
# The runner sends MENU at boot, but the build can outlast the default screen
# timeout and battery-unplug injection defeats "stay on while charging". Keep
# only this disposable fixture awake; restore its original setting on exit.
ORIGINAL_SCREEN_OFF_TIMEOUT="$(adb shell settings get system screen_off_timeout | tr -d '\r')"
[[ "$ORIGINAL_SCREEN_OFF_TIMEOUT" = null || "$ORIGINAL_SCREEN_OFF_TIMEOUT" =~ ^[0-9]+$ ]]
adb shell settings put system screen_off_timeout 2147483647
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
echo "::notice::Emulator input fixture: screen timeout saved ($ORIGINAL_SCREEN_OFF_TIMEOUT); wake/unlock requested; instrumentation asserts actual readiness"
gradle -p android :app:installDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace 2>&1 | tee build/reports/kvm-build.log
SDK="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
if [ "$SDK" -lt 31 ]; then
  echo "::error::The KVM execution matrix requires API31 or newer" >&2
  exit 1
fi
if adb shell pm path com.vinext.tactile.plugin | grep -q '^package:'; then
  echo "::error::Direct-VPN phase must not have GuardPlugin installed" >&2
  exit 1
fi
# Phase 1 explicitly denies special appops. It must work without notification,
# Usage Access, overlay or Accessibility grants and without a companion installed.
adb shell appops set com.vinext.tactile SYSTEM_ALERT_WINDOW deny
adb shell appops set com.vinext.tactile GET_USAGE_STATS deny
if [ "$SDK" -ge 33 ]; then adb shell pm revoke com.vinext.tactile android.permission.POST_NOTIFICATIONS; fi

capture_phase_xml() {
  python3 - "$1" <<'PYXML'
from pathlib import Path
import shutil
import sys
source = Path('android/app/build/outputs/androidTest-results/connected')
files = list(source.rglob('TEST-*.xml'))
if not files:
    raise SystemExit('No actual instrumentation XML to archive')
destination = Path(f'build/reports/kvm-{sys.argv[1]}-xml')
if destination.exists():
    shutil.rmtree(destination)
for path in files:
    target = destination / path.relative_to(source)
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(path, target)
# Next phase must produce its own fresh report; stale reports cannot count twice.
shutil.rmtree(source)
PYXML
}

require_installed() {
  for package in "$@"; do
    if ! adb shell pm path "$package" | grep -q '^package:'; then
      echo "::error::UTP removed $package; independent replay cannot execute" >&2
      exit 1
    fi
  done
}

require_one_replay() {
  local file="$1"
  if ! grep -Eq '^OK \(1 test\)' "$file" || \
     grep -Eq 'FAILURES|INSTRUMENTATION_FAILED|Process crashed|shortMsg=' "$file"; then
    echo "::error::Independent 39.2C replay failed or did not execute: $file" >&2
    exit 1
  fi
}
emu_temperature() {
  local result
  result="$(adb emu sensor set temperature "$1")"
  printf '%s\n' "$result"
  if grep -q '^KO' <<< "$result" || ! grep -q '^OK' <<< "$result"; then
    echo "::error::Emulator temperature sensor injection failed" >&2
    exit 1
  fi
}
emu_temperature 36.4
adb shell dumpsys battery unplug
adb shell dumpsys battery set status 3
adb shell dumpsys battery set temp 364
gradle -p android :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.vinext.tactile.StandaloneVpnGateInstrumentedTest \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  --no-daemon --stacktrace 2>&1 | tee build/reports/kvm-gradle.log
adb logcat -d -v raw -s ViNextKvm:I '*:S' > build/reports/kvm-focus.log
python3 scripts/annotate_ci_failure.py --metrics build/reports/kvm-focus.log
python3 scripts/check_android_results.py --suite gate-device --out build/reports/tier3-gate.json
capture_phase_xml gate
require_installed com.vinext.tactile com.vinext.tactile.test

# Independent no-grant VPN replay still checks the passive hardware card at 39.2C.
emu_temperature 39.2
adb shell dumpsys battery set temp 392
adb shell am instrument -w -r \
  -e class com.vinext.tactile.StandaloneVpnGateInstrumentedTest#hardwareCardReadsOsBatteryAndStartsNoBackgroundComponents \
  -e expected_temp 39.2 \
  com.vinext.tactile.test/androidx.test.runner.AndroidJUnitRunner | tr -d '\r' | tee build/reports/kvm-39c.log
require_one_replay build/reports/kvm-39c.log

# Phase 2 deliberately enables the restored Tactile product, with its real optional
# signature-matched companion. Grants here are NOT evidence of Gate independence.
adb shell am force-stop com.vinext.tactile
ACTIVE_SUITE=tactile-device
gradle -p android :plugin:installDebug --no-daemon --stacktrace 2>&1 | tee build/reports/kvm-plugin-build.log
if [ "$SDK" -ge 33 ]; then adb shell pm grant com.vinext.tactile android.permission.POST_NOTIFICATIONS; fi
adb shell appops set com.vinext.tactile SYSTEM_ALERT_WINDOW allow
adb shell appops set com.vinext.tactile GET_USAGE_STATS allow
adb shell settings put secure enabled_accessibility_services com.vinext.tactile.plugin/com.vinext.tactile.plugin.TactileAccessibilityService
adb shell settings put secure accessibility_enabled 1
emu_temperature 36.4
adb shell dumpsys battery set temp 364
gradle -p android :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.vinext.tactile.TactileInstrumentedTest \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  --no-daemon --stacktrace 2>&1 | tee build/reports/kvm-tactile-gradle.log
python3 scripts/check_android_results.py --suite tactile-device --out build/reports/tier3-tactile.json
capture_phase_xml tactile
ACTIVE_SUITE=instrumented
python3 scripts/check_android_results.py --suite instrumented --out build/reports/tier3.json
require_installed com.vinext.tactile com.vinext.tactile.test com.vinext.tactile.plugin
emu_temperature 39.2
adb shell dumpsys battery set temp 392
adb shell am instrument -w -r \
  -e class com.vinext.tactile.TactileInstrumentedTest#serviceWarnsAt39CWithoutRepeatedPulsesAndSurvivesBackground \
  com.vinext.tactile.test/androidx.test.runner.AndroidJUnitRunner | tr -d '\r' | tee build/reports/kvm-tactile-39c.log
require_one_replay build/reports/kvm-tactile-39c.log
bash scripts/uinput_touch_injector.sh 2>&1 | tee build/reports/kvm-host.log
adb logcat -d -v raw -s ViNextKvm:I '*:S' > build/reports/kvm-focus.log
python3 scripts/annotate_ci_failure.py --metrics build/reports/kvm-focus.log build/reports/kvm-host.log
echo "::notice::KVM API$SDK: exact 5 no-grant VPN + 5 enabled Tactile cases, both independent 39.2C replays, real OS input/same PID/foreground check PASS; hard_failures=0 skipped=0"
