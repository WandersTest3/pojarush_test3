#!/usr/bin/env bash
# Nightly's *manual* source-built engine path. Only accept artifacts from a
# successful Engine for phones run at exactly this checkout's commit and branch.
# The pinned upstream APK supplies 26.3 preparation assets separately.
set -euo pipefail

run_id="${1:?pass the Engine for phones run ID}"
[[ "$run_id" =~ ^[1-9][0-9]*$ ]] || { echo '::error::Native run ID must be numeric'; exit 1; }
: "${GH_TOKEN:?the runner needs GitHub Actions read permission}"
: "${GITHUB_REPOSITORY:?}"
: "${GITHUB_REF_NAME:?}"
: "${GITHUB_SHA:?}"

work="$RUNNER_TEMP/peak-native-engine"
mkdir -p "$work"
workflow_id="$(gh api "repos/$GITHUB_REPOSITORY/actions/workflows/engine.yml" --jq .id)"
gh api "repos/$GITHUB_REPOSITORY/actions/runs/$run_id" > "$work/run.json"
gh api "repos/$GITHUB_REPOSITORY/actions/runs/$run_id/artifacts?per_page=100" > "$work/artifacts.json"
python3 tools/ci/verify_engine_artifacts.py \
  "$work/run.json" "$work/artifacts.json" "$run_id" "$GITHUB_SHA" \
  "$GITHUB_REF_NAME" "$GITHUB_REPOSITORY" "$workflow_id"

for abi in arm64-v8a armeabi-v7a; do
  source="$work/$abi"
  dest="Peak/src/main/jniLibs/$abi"
  mkdir -p "$source" "$dest"
  gh run download "$run_id" -R "$GITHUB_REPOSITORY" -n "$abi" -D "$source"
  case "$abi" in
    arm64-v8a) expected_machine=AArch64 ;;
    armeabi-v7a) expected_machine=ARM ;;
  esac
  for lib in libhorizon_android.so libhorizon_prepare.so libpojajava.so; do
    test -s "$source/$lib" || { echo "::error::Missing $abi/$lib in native run"; exit 1; }
    machine="$(readelf -h "$source/$lib" | sed -n 's/^[[:space:]]*Machine:[[:space:]]*//p')"
    if [ "$machine" != "$expected_machine" ]; then
      echo "::error::$abi/$lib has ELF machine '$machine', expected $expected_machine"
      exit 1
    fi
    cp "$source/$lib" "$dest/$lib"
    sha256sum "$dest/$lib"
  done
done
