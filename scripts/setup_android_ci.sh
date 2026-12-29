#!/usr/bin/env bash
set -euo pipefail
SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
SDKMANAGER="$(find "$SDK_ROOT/cmdline-tools" -maxdepth 3 -name sdkmanager -type f | sort -V | tail -n 1)"
if [ -z "$SDKMANAGER" ]; then
  echo "::error::sdkmanager missing under $SDK_ROOT" >&2
  exit 1
fi
export ANDROID_HOME="$SDK_ROOT" ANDROID_SDK_ROOT="$SDK_ROOT"
if [ -n "${GITHUB_ENV:-}" ]; then
  printf 'ANDROID_HOME=%s\nANDROID_SDK_ROOT=%s\n' "$SDK_ROOT" "$SDK_ROOT" >> "$GITHUB_ENV"
  printf '%s\n' "$(dirname "$SDKMANAGER")" "$SDK_ROOT/platform-tools" "$SDK_ROOT/emulator" >> "$GITHUB_PATH"
fi
# Process substitution avoids hiding sdkmanager errors behind `yes`'s SIGPIPE.
"$SDKMANAGER" --licenses < <(yes) >/dev/null
"$SDKMANAGER" "platforms;android-36" "build-tools;36.0.0" "ndk;27.0.12077973" "cmake;3.22.1" "$@"
