//! What the site's bot reads of a `.hmod`: the game's own checks, for both of its mod APIs.
use serde_json::{Value, json};
use std::{io::Read, path::Path, process::ExitCode};

const USAGE: &str = "usage: hmod-inspect <file.hmod> [--icon-out <file.png>]";
const SOURCE_ONLY: &str = "it is a native mod with only its source code, which phones can't run. Build it with `cargo horizon-mod build --wasm` and send that file";

/// Pojarush's API (0.1 and 0.3) and content mods.
fn pojarush(path: &Path) -> Result<(Value, Option<Vec<u8>>), String> {
    let facts = horizon_mods::index::inspect(&horizon_mods::index::Kind::Mod, path)?;
    let horizon_mods::Package { manifest: m, wasm } = horizon_mods::Package::read(path)?;
    let icon = if m.icon.is_empty() { None } else { horizon_mods::Package::read_file(path, &m.icon) };
    let translations: serde_json::Map<String, Value> = m
        .translations
        .iter()
        .map(|(code, t)| (code.clone(), json!({ "name": t.name, "description": t.description })))
        .collect();
    let value = json!({
        "id": m.id,
        "name": m.name,
        "version": m.version,
        "description": m.description,
        "authors": m.authors,
        "license": m.license,
        "api": m.api,
        "side": facts.side,
        "capabilities": facts.capabilities,
        "api_level": facts.api_level,
        "minecraft": m.minecraft,
        "contact": {
            "homepage": m.contact.homepage,
            "sources": m.contact.sources,
            "issues": m.contact.issues,
        },
        "translations": translations,
        "code": wasm.is_some(),
    });
    Ok((value, icon))
}

/// Horizon's API (0.2): content mods and code compiled to WebAssembly.
fn horizon(path: &Path) -> Result<(Value, Option<Vec<u8>>), String> {
    let package = horizon_mod_package::Package::read(path)?;
    let icon = package.icon.as_ref().map(|icon| icon.bytes().to_vec());
    let m = package.manifest;
    if m.native.is_some() && m.wasm.is_none() {
        return Err(SOURCE_ONLY.into());
    }
    horizon_mod_package::Content::read(path, &m)?;
    let value = json!({
        "id": m.id,
        "name": m.name,
        "version": m.version,
        "description": m.description,
        "authors": m.authors,
        "license": m.license,
        "api": m.api,
        "side": m.side,
        "capabilities": m.capabilities,
        "api_level": null,
        "minecraft": "",
        "contact": { "homepage": m.homepage.unwrap_or_default(), "sources": "", "issues": m.issues.unwrap_or_default() },
        "translations": {},
        "code": m.wasm.is_some(),
    });
    Ok((value, icon))
}

fn manifest_text(path: &Path) -> Result<String, String> {
    let bytes = horizon_mods::Package::read_file(path, "horizon-mod.toml").ok_or("horizon-mod.toml is missing")?;
    let mut text = String::new();
    bytes.as_slice().take(1 << 20).read_to_string(&mut text).map_err(|e| format!("horizon-mod.toml: {e}"))?;
    Ok(text)
}

fn run(args: &[String]) -> Result<Value, String> {
    let file = Path::new(args.first().ok_or(USAGE)?);
    // The game reads each API with its own runtime.
    let api = manifest_text(file)?.parse::<toml::Table>().map_err(|e| format!("horizon-mod.toml: {e}"))?;
    let (mut value, icon) = match api.get("api").and_then(toml::Value::as_str) {
        Some("0.1" | "0.3") => pojarush(file)?,
        _ => horizon(file)?,
    };
    let out = args.iter().position(|a| a == "--icon-out").and_then(|i| args.get(i + 1));
    value["icon"] = json!(match (out, icon) {
        (Some(out), Some(bytes)) => std::fs::write(out, bytes).is_ok(),
        _ => false,
    });
    Ok(value)
}

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    match run(&args) {
        Ok(v) => {
            println!("{}", json!({ "ok": true, "result": v }));
            ExitCode::SUCCESS
        }
        Err(e) => {
            println!("{}", json!({ "ok": false, "error": e }));
            ExitCode::FAILURE
        }
    }
}
