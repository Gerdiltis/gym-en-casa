#!/usr/bin/env bash
# Signs the APK built by the "build" job: sign-apk.sh <unsigned.apk> <output.apk>
# Needs KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD and ANDROID_HOME.
set -euo pipefail
# Public certificate of every published version: with any other key, updates would not install.
EXPECTED_CERT=dbccdef1b3d17ee71de562bddf60b8874a48b0b0f04366aff8b2dd7526033b82

for v in KEYSTORE_BASE64 KEYSTORE_PASSWORD KEY_ALIAS KEY_PASSWORD; do
  [ -n "${!v:-}" ] || { echo "::error::Missing $v secret"; exit 1; }
done
APKSIGNER=$(find "$ANDROID_HOME/build-tools" -mindepth 2 -maxdepth 2 -name apksigner | sort -V | tail -1)
[ -n "$APKSIGNER" ] || { echo "::error::apksigner not found"; exit 1; }

umask 077
KEYSTORE=$(mktemp)
trap 'rm -f "$KEYSTORE"' EXIT
printf '%s' "$KEYSTORE_BASE64" | base64 --decode > "$KEYSTORE"

"$APKSIGNER" sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass env:KEYSTORE_PASSWORD --key-pass env:KEY_PASSWORD --out "$2" "$1"
CERT=$("$APKSIGNER" verify --print-certs "$2" | sed -n 's/.*certificate SHA-256 digest: //p' | sort -u)
[ "$CERT" = "$EXPECTED_CERT" ] || { echo "::error::APK signed with an unexpected certificate"; rm -f "$2"; exit 1; }
echo "Signed and verified: $2"
