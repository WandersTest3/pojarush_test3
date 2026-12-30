#!/usr/bin/env bash
# Print the one verified APK signing certificate's SHA-256 as 64 lowercase hex digits.
# Called for BOTH ABIs when building and again before publishing a numbered prerelease.
set -euo pipefail

if [[ $# -ne 1 || ! -s "$1" ]]; then
  echo "::error::Expected a nonempty APK to verify" >&2
  exit 1
fi
apk="$1"
if [[ -z "${APKSIGNER:-}" ]]; then
  : "${ANDROID_HOME:?Android SDK build-tools are required to verify release APKs}"
  APKSIGNER="$(find "$ANDROID_HOME/build-tools" -type f -name apksigner | sort -V | tail -1)"
fi
if [[ ! -x "$APKSIGNER" ]]; then
  echo "::error::Android SDK apksigner is missing" >&2
  exit 1
fi

if ! signature="$("$APKSIGNER" verify --verbose --print-certs "$apk" 2>&1)"; then
  echo "::error::$apk does not have a valid APK signature" >&2
  echo "$signature" >&2
  exit 1
fi
if ! grep -Eq 'Verified using v2 scheme \(APK Signature Scheme v2\): true|Verified using v3 scheme \(APK Signature Scheme v3\): true' <<<"$signature"; then
  echo "::error::$apk needs a verified APK Signature Scheme v2 or v3 signature" >&2
  echo "$signature" >&2
  exit 1
fi
if ! grep -Fxq 'Number of signers: 1' <<<"$signature"; then
  echo "::error::$apk must have exactly one signer" >&2
  echo "$signature" >&2
  exit 1
fi
# Build-tools versions print either "Signer #1 certificate ..." or
# "V2 Signer: certificate ..." (and likewise V3). Keytool may use colon-separated
# upper-case fingerprints. Reject no digest or multiple distinct digests, including
# rotated signing keys across SDK ranges.
cert="$(sed -nE '
  s/^Signer .* certificate SHA-256 digest: ([[:xdigit:]:]+)[[:space:]]*$/\1/p
  s/^V[0-9]+(\.[0-9]+)? Signer: certificate SHA-256 digest: ([[:xdigit:]:]+)[[:space:]]*$/\2/p
' <<<"$signature" | tr -d ':' | tr 'A-F' 'a-f' | sort -u)"
if [[ ! "$cert" =~ ^[0-9a-f]{64}$ ]]; then
  echo "::error::Could not read exactly one SHA-256 signing certificate from $apk" >&2
  # Actions shows at most ten annotations per step. Prioritize the public signer
  # metadata over scheme lines so CI can diagnose a new output format even if
  # the full log cannot be downloaded. Never print passwords or key material.
  shown=0
  while IFS= read -r line; do
    case "$line" in
      *Signer*|*signer*|*certificate*|*Certificate*)
        line="${line//%/%25}"
        printf '::error::apksigner signer: %s\n' "${line:0:240}" >&2
        ((shown += 1))
        if (( shown >= 6 )); then break; fi
        ;;
    esac
  done <<<"$signature"
  if (( shown == 0 )); then
    printf '::error::apksigner tail: %s\n' "$(tail -n 12 <<<"$signature" | tr '\n' ';' | cut -c 1-700)" >&2
  fi
  echo "$signature" >&2
  exit 1
fi
printf '%s\n' "$cert"
