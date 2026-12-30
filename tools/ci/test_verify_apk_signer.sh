#!/usr/bin/env bash
# Run without an Android SDK; mock apksigner's verbose output to test release gates.
set -euo pipefail
cd "$(dirname "$0")/../.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
printf 'apk fixture\n' > "$tmp/test.apk"
cat > "$tmp/apksigner" <<'MOCK'
#!/usr/bin/env bash
[[ "$1" == verify && "$2" == --verbose && "$3" == --print-certs ]]
cat "$MOCK_OUTPUT"
exit "${MOCK_STATUS:-0}"
MOCK
chmod +x "$tmp/apksigner"
export APKSIGNER="$tmp/apksigner" MOCK_OUTPUT="$tmp/output"
hex="$(printf 'ab%.0s' {1..32})"
cat > "$MOCK_OUTPUT" <<EOF
Verifies
Verified using v2 scheme (APK Signature Scheme v2): true
Number of signers: 1
Signer #1 certificate SHA-256 digest: $hex
EOF
[[ "$(bash tools/ci/verify_apk_signer.sh "$tmp/test.apk")" == "$hex" ]]
# Some apksigner versions emit a minSdkVersion range and/or colon-separated digests.
upper="$(sed 's/../&:/g;s/:$//' <<<"$hex" | tr 'a-f' 'A-F')"
printf 'Signer (minSdkVersion=26, maxSdkVersion=2147483647) certificate SHA-256 digest: %s\n' "$upper" >> "$MOCK_OUTPUT"
[[ "$(bash tools/ci/verify_apk_signer.sh "$tmp/test.apk")" == "$hex" ]]

expect_failure() {
  if bash tools/ci/verify_apk_signer.sh "$tmp/test.apk" > "$tmp/stdout" 2> "$tmp/stderr"; then
    echo "Expected signer verification to fail" >&2
    exit 1
  fi
  [[ ! -s "$tmp/stdout" ]]
}
MOCK_STATUS=1 expect_failure
export MOCK_STATUS=0
sed -i 's/Number of signers: 1/Number of signers: 2/' "$MOCK_OUTPUT"
expect_failure
sed -i 's/Number of signers: 2/Number of signers: 1/' "$MOCK_OUTPUT"
sed -i "s/Signer #1 certificate SHA-256 digest: $hex/Signer #1 certificate SHA-256 digest: 123/" "$MOCK_OUTPUT"
expect_failure
grep -Fq '::error::apksigner signer: Signer #1 certificate SHA-256 digest: 123' "$tmp/stderr"
sed -i "s/Signer #1 certificate SHA-256 digest: 123/Signer #1 certificate SHA-256 digest: $(printf 'cd%.0s' {1..32})/" "$MOCK_OUTPUT"
expect_failure  # Key rotation across SDK ranges must not slip through.
cat > "$MOCK_OUTPUT" <<EOF
Verifies
Verified using v2 scheme (APK Signature Scheme v2): false
Verified using v3 scheme (APK Signature Scheme v3): true
Number of signers: 1
Signer #1 certificate SHA-256 digest: $hex
EOF
[[ "$(bash tools/ci/verify_apk_signer.sh "$tmp/test.apk")" == "$hex" ]]
sed -i 's/Verified using v3 scheme (APK Signature Scheme v3): true/Verified using v3 scheme (APK Signature Scheme v3): false/' "$MOCK_OUTPUT"
expect_failure
# Current Android build-tools prefixes certificate lines with the signature scheme.
cat > "$MOCK_OUTPUT" <<EOF
Verifies
Verified using v2 scheme (APK Signature Scheme v2): true
Number of signers: 1
V2 Signer: certificate DN: CN=Peak Release
V2 Signer: certificate SHA-256 digest: $hex
EOF
[[ "$(bash tools/ci/verify_apk_signer.sh "$tmp/test.apk")" == "$hex" ]]
printf 'V3 Signer: certificate SHA-256 digest: %s\n' "$(printf 'cd%.0s' {1..32})" >> "$MOCK_OUTPUT"
expect_failure  # Different certificates across schemes must not slip through.
printf 'APK signer gate tests passed\n'
