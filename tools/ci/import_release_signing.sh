#!/usr/bin/env bash
# Restore the ALREADY BACKED-UP, pinned release identity to GitHub Actions secrets.
# Do not generate another key: it would break updates and fail the pinned-certificate check.
set -euo pipefail
repo=kushaladhikari982648-lgtm/Peak
if [[ $# -ne 2 ]]; then
  echo 'Usage: bash tools/ci/import_release_signing.sh /private/peak-release.jks /private/password.txt' >&2
  echo 'Download BOTH files from your private signing backup to a directory outside this checkout.' >&2
  exit 1
fi
for tool in gh keytool jar jarsigner openssl base64 realpath; do
  command -v "$tool" >/dev/null || { echo "Missing required tool: $tool" >&2; exit 1; }
done
root="$(git rev-parse --show-toplevel)"
keystore="$(realpath -e "$1")"
password_file="$(realpath -e "$2")"
for file in "$keystore" "$password_file"; do
  if [[ ! -s "$file" || "$file" == "$root"/* ]]; then
    echo 'Signing backup files must be nonempty and OUTSIDE the Git repository.' >&2
    exit 1
  fi
done
# Refuse to overwrite an identity (including a partially configured one) we cannot read
# back from GitHub. The owner must reconcile partial uploads using the SAME backup files.
if ! names="$(gh api --paginate "repos/$repo/actions/secrets?per_page=100" --jq '.secrets[].name')"; then
  echo 'Cannot read Actions secrets; use an owner-authenticated gh with Secrets read/write permission.' >&2
  exit 1
fi
if grep -Eq '^POJARUSH_(KEYSTORE_B64|STORE_PASSWORD|KEY_PASSWORD|KEY_ALIAS)$' <<<"$names"; then
  echo 'Signing secrets already exist. Refusing to rotate or partially overwrite them.' >&2
  exit 1
fi

umask 077
export PEAK_SIGNING_PASSWORD="$(cat "$password_file")"
if [[ ! "$PEAK_SIGNING_PASSWORD" =~ ^[0-9A-Fa-f]{64}$ ]] ||
   [[ "$(wc -c < "$password_file")" -ne "${#PEAK_SIGNING_PASSWORD}" ]]; then
  echo 'The backup password must be exactly 64 hex characters, with no newline.' >&2
  exit 1
fi
if ! listing="$(keytool -list -v -storetype PKCS12 -keystore "$keystore" \
  -storepass:env PEAK_SIGNING_PASSWORD -alias pojarush 2>/dev/null)"; then
  echo 'The backed-up keystore or password could not be opened with alias pojarush.' >&2
  exit 1
fi
if ! grep -q 'Entry type: PrivateKeyEntry' <<<"$listing"; then
  echo 'Alias pojarush is not a private key entry.' >&2
  exit 1
fi
if ! actual_cert="$(keytool -exportcert -rfc -keystore "$keystore" \
  -storepass:env PEAK_SIGNING_PASSWORD -alias pojarush 2>/dev/null \
  | openssl x509 -noout -fingerprint -sha256 | cut -d= -f2 | tr -d ':' | tr 'A-F' 'a-f')"; then
  echo 'Could not verify the backup certificate.' >&2
  exit 1
fi
if [[ "$actual_cert" != "$(cat tools/ci/release_cert_sha256.txt)" ]]; then
  echo 'The backup does not match the pinned Peak release certificate; refusing to rotate keys.' >&2
  exit 1
fi

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"; unset PEAK_SIGNING_PASSWORD' EXIT
: > "$tmp/empty.txt"
jar cf "$tmp/check.jar" -C "$tmp" empty.txt
if ! jarsigner -keystore "$keystore" -storepass:env PEAK_SIGNING_PASSWORD \
  -keypass:env PEAK_SIGNING_PASSWORD "$tmp/check.jar" pojarush >/dev/null 2>&1; then
  echo 'The backed-up password does not unlock the private key.' >&2
  exit 1
fi

# gh encrypts locally with the repository's public key before uploading each value.
base64 < "$keystore" | tr -d '\r\n' | gh secret set POJARUSH_KEYSTORE_B64 --repo "$repo"
printf '%s' "$PEAK_SIGNING_PASSWORD" | gh secret set POJARUSH_STORE_PASSWORD --repo "$repo"
printf '%s' "$PEAK_SIGNING_PASSWORD" | gh secret set POJARUSH_KEY_PASSWORD --repo "$repo"
printf '%s' pojarush | gh secret set POJARUSH_KEY_ALIAS --repo "$repo"

echo 'Pinned Peak release signing identity configured; preserve BOTH private backup files.'
echo 'If any upload failed, restore the SAME identity manually; NEVER generate a replacement key.'
