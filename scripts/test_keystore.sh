#!/usr/bin/env bash
# Functional JDK17 signing-config regression, never uses production credentials.
set -euo pipefail
cd "$(dirname "$0")/.."
TEMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TEMP_DIR"' EXIT
export KEYSTORE_PASSWORD="temporary-ci-password"
export KEY_PASSWORD="$KEYSTORE_PASSWORD"
export KEY_ALIAS="keystore-regression"
keytool -genkeypair -noprompt -storetype PKCS12 -keystore "$TEMP_DIR/test.p12" \
  -storepass:env KEYSTORE_PASSWORD -keypass:env KEY_PASSWORD -alias "$KEY_ALIAS" \
  -keyalg RSA -keysize 2048 -validity 1 -dname "CN=Temporary CI Signing Test" >/dev/null 2>&1
java scripts/verify_keystore.java "$TEMP_DIR/test.p12"
if KEY_PASSWORD="different-password" java scripts/verify_keystore.java "$TEMP_DIR/test.p12" >/dev/null 2>&1; then
  echo "::error::Mismatched PKCS12 passwords were accepted" >&2
  exit 1
fi
if KEY_ALIAS="missing-alias" java scripts/verify_keystore.java "$TEMP_DIR/test.p12" >/dev/null 2>&1; then
  echo "::error::Missing alias was accepted" >&2
  exit 1
fi
echo "[PKCS12] JDK17 good key accepted, password mismatch/missing alias rejected; hard_failures=0 skipped=0"
