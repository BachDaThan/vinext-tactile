#!/usr/bin/env bash
# Tactile Core + optional companion release audit with disposable CI-only identity. NEVER published.
# Production signing uses only the pre-existing repository secret in the manual release job.
set -euo pipefail
cd "$(dirname "$0")/.."
for tool in java javac keytool gradle; do
  command -v "$tool" >/dev/null || { echo "[BLOCKED] $tool missing; APK audit NOT RUN" >&2; exit 2; }
done
SIGNING_DIR="$(mktemp -d)"
trap 'rm -rf "$SIGNING_DIR"' EXIT
export KEYSTORE_PASSWORD="$(openssl rand -hex 24)"
export KEY_PASSWORD="$KEYSTORE_PASSWORD"
export KEY_ALIAS="ci-only-not-for-distribution"
echo "::add-mask::$KEYSTORE_PASSWORD"
keytool -genkeypair -noprompt -storetype PKCS12 -keystore "$SIGNING_DIR/test.p12" \
  -storepass:env KEYSTORE_PASSWORD -keypass:env KEY_PASSWORD -alias "$KEY_ALIAS" \
  -keyalg RSA -keysize 2048 -validity 1 -dname "CN=CI Only Not For Distribution" >/dev/null 2>&1
java scripts/verify_keystore.java "$SIGNING_DIR/test.p12"
export KEYSTORE_BASE64="$(base64 -w0 "$SIGNING_DIR/test.p12")"
echo "::add-mask::$KEYSTORE_BASE64"
gradle -p android :app:assembleRelease :plugin:assembleRelease --no-daemon --stacktrace
cp android/app/build/outputs/apk/release/app-release.apk ViNext-Tactile-Core-release.apk
cp android/plugin/build/outputs/apk/release/plugin-release.apk ViNext-Tactile-GuardPlugin-release.apk
python3 scripts/verify_release_apks.py --plugin ViNext-Tactile-GuardPlugin-release.apk
