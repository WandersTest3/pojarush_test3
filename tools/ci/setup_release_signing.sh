#!/usr/bin/env bash
# Run as the repository owner, once, to establish a NEW signing identity.
# Existing installs signed by a lost key will require one reinstall.
set -euo pipefail
repo=kushaladhikari982648-lgtm/Peak
for tool in gh keytool openssl base64 realpath; do
  command -v "$tool" >/dev/null || { echo "Missing required tool: $tool" >&2; exit 1; }
done
if [[ $# -ne 1 ]]; then
  echo 'Usage: bash tools/ci/setup_release_signing.sh /secure/backup/directory' >&2
  echo 'Use a private, durable directory OUTSIDE this Git repository.' >&2
  exit 1
fi
if [[ -s tools/ci/release_cert_sha256.txt ]]; then
  echo 'A permanent release certificate is already pinned. Do not create a second key.' >&2
  echo 'Restore its keystore and password, then run tools/ci/import_release_signing.sh instead.' >&2
  exit 1
fi
root="$(git rev-parse --show-toplevel)"
backup="$(realpath -m "$1")"
if [[ "$backup" == "$root" || "$backup" == "$root/"* ]]; then
  echo 'Signing backups must be outside the repository.' >&2
  exit 1
fi
# Check authorization before creating private key material. Do not print secret values.
if ! names="$(gh api --paginate "repos/$repo/actions/secrets?per_page=100" --jq '.secrets[].name')"; then
  echo 'Cannot read Actions secrets. Run this helper from an owner-authenticated terminal' >&2
  echo 'with repository Secrets read/write permission; a 403 integration token cannot' >&2
  echo 'configure signing. Granting permission in chat does not change GitHub access.' >&2
  exit 1
fi
if grep -Eq '^POJARUSH_(KEYSTORE_B64|STORE_PASSWORD|KEY_PASSWORD|KEY_ALIAS)$' <<<"$names"; then
  echo 'Signing secrets already exist. Refusing to rotate or partially overwrite an identity.' >&2
  exit 1
fi
umask 077
mkdir -p "$backup"
chmod 700 "$backup"
if [[ -e "$backup/peak-release.jks" || -e "$backup/password" ]]; then
  echo 'A signing backup already exists here. Restore that identity; do not generate another.' >&2
  exit 1
fi
# Store a single line without a trailing newline (Actions secrets reject line breaks).
printf '%s' "$(openssl rand -hex 32)" > "$backup/password"
export PEAK_SIGNING_PASSWORD="$(cat "$backup/password")"
trap 'unset PEAK_SIGNING_PASSWORD' EXIT
keytool -genkeypair -keystore "$backup/peak-release.jks" -storetype PKCS12 \
  -storepass:env PEAK_SIGNING_PASSWORD -keypass:env PEAK_SIGNING_PASSWORD \
  -alias pojarush -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Peak Release'
base64 < "$backup/peak-release.jks" | gh secret set POJARUSH_KEYSTORE_B64 --repo "$repo"
gh secret set POJARUSH_STORE_PASSWORD --repo "$repo" < "$backup/password"
gh secret set POJARUSH_KEY_PASSWORD --repo "$repo" < "$backup/password"
printf '%s' pojarush | gh secret set POJARUSH_KEY_ALIAS --repo "$repo"
echo "Permanent signing identity configured. Keep a secure, durable backup of: $backup"
echo 'Never share these files in chat or commit them. Do not delete them when the terminal session ends.'
echo 'If any upload failed, restore the SAME saved files manually; do not generate a different key.'
