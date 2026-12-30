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
  # Surface test identity + full bounded JUnit stack even when Gradle exits early.
  # The original nonzero exit is preserved; diagnostics never retry or waive a test.
  python3 scripts/check_android_results.py --suite instrumented --out build/reports/tier3-failed.json || true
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
gradle -p android :app:installDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace 2>&1 | tee build/reports/kvm-build.log
SDK="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
if [ "$SDK" -lt 31 ]; then
  echo "::error::The KVM execution matrix requires API31 or newer" >&2
  exit 1
fi
if adb shell pm path com.vinext.tactile.plugin | grep -q '^package:'; then
  echo "::error::Standalone test fixture must not have the legacy Plugin installed" >&2
  exit 1
fi
# No appops grants, notifications, Usage Access, overlay or Accessibility enablement.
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
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  --no-daemon --stacktrace 2>&1 | tee build/reports/kvm-gradle.log
adb logcat -d -v raw -s ViNextKvm:I '*:S' > build/reports/kvm-focus.log
python3 scripts/annotate_ci_failure.py --metrics build/reports/kvm-focus.log
python3 scripts/check_android_results.py --suite instrumented --out build/reports/tier3.json
for package in com.vinext.tactile com.vinext.tactile.test; do
  if ! adb shell pm path "$package" | grep -q '^package:'; then
    echo "::error::UTP removed $package; independent replay cannot execute" >&2
    exit 1
  fi
done

# A second real OS battery injection checks the passive hardware card, NOT a retired service warning.
emu_temperature 39.2
adb shell dumpsys battery set temp 392
adb shell am instrument -w -r \
  -e class com.vinext.tactile.StandaloneVpnGateInstrumentedTest#hardwareCardReadsOsBatteryAndStartsNoBackgroundComponents \
  -e expected_temp 39.2 \
  com.vinext.tactile.test/androidx.test.runner.AndroidJUnitRunner | tr -d '\r' | tee build/reports/kvm-39c.log
if ! grep -Eq '^OK \(1 test\)' build/reports/kvm-39c.log || \
   grep -Eq 'FAILURES|INSTRUMENTATION_FAILED|Process crashed|shortMsg=' build/reports/kvm-39c.log; then
  echo "::error::39.2C hardware-card replay failed or did not execute" >&2
  exit 1
fi
echo "::notice::KVM API$SDK: exact 8-test suite + independent 39.2C hardware-card test PASS; no Plugin/A11y/background service; hard_failures=0 skipped=0"
