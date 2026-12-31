#!/usr/bin/env bash
# Missing prerequisites FAIL; source/JVM checks are never presented as Android builds.
set -euo pipefail
cd "$(dirname "$0")/.."
make validate && make test
for tool in java javac gradle; do
  if ! command -v "$tool" >/dev/null 2>&1; then
    echo "[BLOCKED] $tool missing. Need full JDK17, Gradle8.11.1, SDK36, NDK27.0.12077973, CMake3.22.1. Android build/tests NOT RUN." >&2
    exit 2
  fi
done
gradle -p android :app:assembleDebug :plugin:assembleDebug :app:testDebugUnitTest --no-daemon --stacktrace
python3 scripts/check_android_results.py --suite unit --out build/reports/tier2.json
