#!/usr/bin/env bash
# Compiles a mod with only the files of the engine that the APK carries (sdk-files.txt), the way
# ModCompiler.kt lays them out on the phone:
#   tools/mods/check_sdk.sh <cargo-horizon-mod> <package.hmod> [folder]
# The second build of the same mod says whether something is missing: it must not compile the mod
# API again.
set -euo pipefail
repo=$(cd "$(dirname "$0")/../.." && pwd)
tool=$(realpath "$1")
package=$(realpath "$2")
sdk=${3:-$(mktemp -d)}
mkdir -p "$sdk"
python3 - "$repo" "$sdk" "$package" <<'P'
import re, shutil, sys, zipfile
from pathlib import Path
repo, sdk, package = map(Path, sys.argv[1:])
count = size = 0
for line in (repo / "tools/mods/sdk-files.txt").read_text().split("\n"):
    line = line.strip()
    if not line or line.startswith("#"):
        continue
    for file in (repo / "horizon").glob(line + "/*" if line.endswith("**") else line):
        rel = file.relative_to(repo / "horizon")
        if not file.is_file() or {"target", "tests", "dispatch-tests"} & set(rel.parts[:3]):
            continue
        (sdk / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(file, sdk / rel)
        count += 1
        size += file.stat().st_size
print(f"{count} files, {size / 1e6:.1f} MB")
mod = sdk / "target/mods/mod"
mod.mkdir(parents=True, exist_ok=True)
zipfile.ZipFile(package).extractall(mod)
sys.path.insert(0, str(repo / "tools/mods"))
from compile_mods import strip_build
manifest = mod / "horizon-mod.toml"
manifest.write_text(strip_build(manifest.read_text()))
cargo = (mod / "Cargo.toml").read_text().replace(".horizon/sdk/api/", "../../../")
if not re.search(r"(?m)^\s*\[workspace", cargo):
    cargo += "\n[workspace]\n"
(mod / "Cargo.toml").write_text(cargo)
P
cd "$sdk/target/mods/mod"
export RUSTUP_TOOLCHAIN=${RUSTUP_TOOLCHAIN:-$(cat "$repo/horizon/tools/ci/rust-version")}
"$tool" horizon-mod build --wasm > build1.log 2>&1 || { tail -30 build1.log; exit 1; }
"$tool" horizon-mod build --wasm > build2.log 2>&1 || { tail -30 build2.log; exit 1; }
if grep -q "Compiling horizon-" build2.log; then
  echo "the second build compiled the SDK again:"
  grep "Compiling" build2.log
  exit 1
fi
echo "ok: $(ls target/horizon-mod/*.hmod)"
