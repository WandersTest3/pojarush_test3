#!/bin/sh
set -eu
if ! command -v cargo >/dev/null 2>&1; then
    echo "Rust is not installed. Install it from https://rustup.rs and run this again." >&2
    exit 1
fi
rustup target add wasm32-unknown-unknown
cargo install --git https://github.com/kushaladhikari982648-lgtm/Peak cargo-horizon-mod --force
echo "Done. Make a mod with: cargo horizon-mod new my-mod --template code"
