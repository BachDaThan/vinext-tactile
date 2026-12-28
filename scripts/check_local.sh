#!/usr/bin/env bash
# Full local native + Android build/Robolectric check. Missing prerequisites FAIL,
# they are never silently reported as passing or as completed Android tests.
set -euo pipefail
cd "$(dirname "$0")/.."
make validate && make test
for tool in java gradle; do
  if ! command -v "$tool" >/dev/null 2>&1; then
    echo "[BLOCKED] $tool missing. Install JDK 17, Gradle 8.11.1, SDK 36, NDK 27.0.12077973 and CMake 3.22.1. Android tests NOT RUN." >&2
    exit 2
  fi
done
gradle -p android :app:assembleDebug :plugin:assembleDebug :app:testDebugUnitTest --no-daemon --stacktrace
python3 scripts/check_test_results.py 'android/app/build/test-results/testDebugUnitTest/TEST-*.xml' \
  --require-class com.vinext.tactile.V220ThermalProtectionRobolectricTest --minimum-tests 36 \
  --require-class-count com.vinext.tactile.V220ThermalProtectionRobolectricTest=36
