#!/usr/bin/env bash
# One-time, owner-requested reissue of the two APK assets on the existing v1.0.1
# prerelease. Never move its tag, publish from another branch, or rotate its key.
# The caller must first validate the successful build run, version and both APK signers.
set -euo pipefail

if [[ $# -ne 5 ]]; then
  echo 'Usage: reissue_prerelease_assets.sh VERSION BUILD_COMMIT BUILD_RUN MANIFEST APK_DIRECTORY' >&2
  exit 2
fi
version="$1"
commit="$2"
run="$3"
manifest="$4"
apk_dir="$5"
repo="${GITHUB_REPOSITORY:?GitHub Actions repository is required}"
: "${GH_TOKEN:?GitHub Actions token is required}"
: "${RUNNER_TEMP:?GitHub Actions temp directory is required}"
: "${GITHUB_SERVER_URL:?GitHub server URL is required}"

fail() { echo "::error::$*" >&2; exit 1; }
[[ "$version" == '1.0.1' ]] || fail 'The asset reissue is only approved for version 1.0.1.'
[[ "$repo" == 'kushaladhikari982648-lgtm/Peak' ]] || fail 'Unexpected repository for APK reissue.'
[[ "${GITHUB_REF:-}" == 'refs/heads/arena/47959da6-peak' ]] || fail 'APK reissue must run on the approved branch.'
[[ "$commit" =~ ^[0-9a-f]{40}$ && "$run" =~ ^[0-9]+$ ]] || fail 'Invalid tested build identity.'
[[ "$(jq -er '.tag' "$manifest")" == 'v1.0.1' ]] || fail 'Manifest does not name the approved tag.'
[[ "$(jq -er '.reissue_existing_assets' "$manifest")" == 'true' ]] || fail 'Asset reissue was not explicitly enabled in the manifest.'

# These public IDs/digests pin the exact old prerelease. A tag move, a different
# release, or unrecognized asset changes must stop the workflow rather than
# silently clobbering someone else's APKs.
tag='v1.0.1'
original_tag_sha='342872e392006f903c958fee2dfb859ae3bba0b0'
original_release_id=503513059
arm64='Peak-arm64-v8a-release.apk'
v7a='Peak-armeabi-v7a-release.apk'
old_arm64='sha256:e3de200f0e89e90f8c2408e8b0339b49817a7f591d2a9faa5e38b35bea14409d'
old_v7a='sha256:10f1a3b4eddfd1ce1580d5c3eb8bc5a8901b531447e5d4bf16cd2007b69142aa'

remote_tag_sha="$(gh api "repos/$repo/git/ref/tags/$tag" --jq .object.sha)"
[[ "$remote_tag_sha" == "$original_tag_sha" ]] || fail 'The existing v1.0.1 tag has moved; refusing to replace assets.'

declare -A old_digests=(["$arm64"]="$old_arm64" ["$v7a"]="$old_v7a")
declare -A new_digests=()
declare -A new_sizes=()
for name in "$arm64" "$v7a"; do
  apk="$apk_dir/$name"
  [[ -s "$apk" ]] || fail "Missing tested APK: $name"
  new_sizes["$name"]="$(stat -c %s "$apk")"
  new_digests["$name"]="sha256:$(sha256sum "$apk" | cut -d' ' -f1)"
  [[ "${new_digests[$name]}" != "${old_digests[$name]}" ]] || fail "New APK for $name is byte-identical to the old release."
done

release_json="$RUNNER_TEMP/peak-reissue-release.json"
get_release() {
  # A draft may not be listed by the public tag lookup; the authenticated
  # release-ID lookup works before, during and after the controlled replacement.
  gh api "repos/$repo/releases/$original_release_id" > "$release_json"
  jq -e --arg tag "$tag" --arg sha "$original_tag_sha" --argjson id "$original_release_id" \
    '.id == $id and .tag_name == $tag and .target_commitish == $sha and
     (.prerelease == true or .draft == true) and
     ([.assets[].name] | all(. == "Peak-arm64-v8a-release.apk" or . == "Peak-armeabi-v7a-release.apk"))' \
    "$release_json" >/dev/null || fail 'The existing v1.0.1 release changed unexpectedly.'
}
digest_for() {
  jq -r --arg name "$1" '.assets[] | select(.name == $name) | .digest // empty' "$release_json"
}
validate_assets() {
  local name found
  for name in "$arm64" "$v7a"; do
    found="$(digest_for "$name")"
    if [[ -z "$found" && "$(jq -r .draft "$release_json")" == 'true' ]]; then
      continue # A previously interrupted upload can be resumed while the release is private.
    fi
    [[ "$found" == "${old_digests[$name]}" || "$found" == "${new_digests[$name]}" ]] ||
      fail "Unexpected digest or missing published APK for $name; no assets were changed by this attempt."
  done
}
get_release
validate_assets

# If a prior upload failed, keep the release a draft until BOTH new assets have
# their checked digests. Never expose a public release with one old and one new APK.
needs_upload=false
for name in "$arm64" "$v7a"; do
  [[ "$(digest_for "$name")" == "${new_digests[$name]}" ]] || needs_upload=true
done
if [[ "$needs_upload" == 'true' && "$(jq -r .draft "$release_json")" != 'true' ]]; then
  gh release edit "$tag" --repo "$repo" --draft
  get_release
  [[ "$(jq -r .draft "$release_json")" == 'true' ]] || fail 'Could not make the old release private before replacing assets.'
fi

warn_if_draft() {
  if [[ "$(jq -r '.draft // false' "$release_json" 2>/dev/null)" == 'true' ]]; then
    echo '::error::The reissue did not finish. v1.0.1 is a draft; rerun the verified publisher or repair it before making the release public.' >&2
  fi
}
trap warn_if_draft EXIT
for name in "$arm64" "$v7a"; do
  get_release
  validate_assets
  if [[ "$(digest_for "$name")" != "${new_digests[$name]}" ]]; then
    gh release upload "$tag" "$apk_dir/$name" --repo "$repo" --clobber
    get_release
    [[ "$(digest_for "$name")" == "${new_digests[$name]}" ]] || fail "Uploaded $name has the wrong SHA-256 digest."
  fi
done
get_release
for name in "$arm64" "$v7a"; do
  [[ "$(digest_for "$name")" == "${new_digests[$name]}" ]] || fail "The release still has an old $name."
  actual_size="$(jq -r --arg name "$name" '.assets[] | select(.name == $name) | .size' "$release_json")"
  [[ "$actual_size" == "${new_sizes[$name]}" ]] || fail "The release has the wrong size for $name."
done
[[ "$(gh api "repos/$repo/git/ref/tags/$tag" --jq .object.sha)" == "$original_tag_sha" ]] ||
  fail 'The release tag moved during the reissue.'

notes="$RUNNER_TEMP/peak-1.0.1-reissue-notes.md"
cat "docs/releases/$version.md" > "$notes"
{
  printf '\n## Verified replacement APK provenance\n\n'
  printf 'These replacement APKs were built from commit [`%s`](%s/%s/commit/%s) ' "$commit" "$GITHUB_SERVER_URL" "$repo" "$commit"
  printf 'by [successful CI run %s](%s/%s/actions/runs/%s).\n' "$run" "$GITHUB_SERVER_URL" "$repo" "$run"
  printf 'The original `v1.0.1` tag still points to `%s`; use the build commit above for the APK sources.\n' "$original_tag_sha"
} >> "$notes"
gh release edit "$tag" --repo "$repo" --draft=false --prerelease \
  --title 'Peak 1.0.1 Prerelease' --notes-file "$notes"
get_release
[[ "$(jq -r .draft "$release_json")" == 'false' && "$(jq -r .prerelease "$release_json")" == 'true' ]] ||
  fail 'The replacement prerelease was not published as a prerelease.'
[[ "$(jq -r .name "$release_json")" == 'Peak 1.0.1 Prerelease' ]] || fail 'The release title is wrong.'
jq -e --arg commit "$commit" --arg run "$run" \
  '(.body | contains($commit)) and (.body | contains($run))' "$release_json" >/dev/null ||
  fail 'The published release did not record the tested build provenance.'
[[ "$(gh api "repos/$repo/git/ref/tags/$tag" --jq .object.sha)" == "$original_tag_sha" ]] ||
  fail 'The existing release tag moved during publication.'
for name in "$arm64" "$v7a"; do
  [[ "$(digest_for "$name")" == "${new_digests[$name]}" ]] || fail "Published $name does not match the tested APK."
done
echo "Reissued two verified Peak 1.0.1 APK assets on $tag without moving the tag."
