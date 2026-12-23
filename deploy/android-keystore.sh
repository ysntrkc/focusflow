#!/usr/bin/env bash
# Creates the key that signs every Android release and stores it as repository secrets.
# Run it once, on the owner's machine; needs keytool (any JDK), openssl and a signed-in gh.
# Losing the key means every user must uninstall and reinstall, so back up both files.
set -euo pipefail
umask 077

repo=ysntrkc/focusflow
dir="${FOCUSFLOW_KEY_DIR:-$HOME/.focusflow}"
keystore="$dir/android-release.p12"
password_file="$dir/android-release.password"

for tool in keytool openssl gh base64; do
  command -v "$tool" >/dev/null || { echo "Missing: $tool" >&2; exit 1; }
done
gh auth status >/dev/null

if [ -e "$keystore" ] || [ -e "$password_file" ]; then
  # Never replaced: a new key would lock installed copies out of updates.
  [ -s "$keystore" ] && [ -s "$password_file" ] || { echo "Only one of $keystore and $password_file exists; restore both from the backup." >&2; exit 1; }
  echo "Using the existing key in $dir"
else
  mkdir -p "$dir"
  openssl rand -hex 24 | tr -d '\n' > "$password_file"
  keytool -genkeypair -keystore "$keystore" -storetype PKCS12 -storepass:file "$password_file" \
    -alias focusflow -keyalg RSA -keysize 4096 -validity 10950 -dname "CN=FocusFlow"
fi

keytool -list -v -keystore "$keystore" -storepass:file "$password_file" -alias focusflow | grep 'SHA256:'

base64 < "$keystore" | gh secret set ANDROID_KEYSTORE_BASE64 --repo "$repo"
gh secret set ANDROID_KEYSTORE_PASSWORD --repo "$repo" < "$password_file"

echo "Secrets are set. Back up these two files somewhere offline:"
echo "  $keystore"
echo "  $password_file"
