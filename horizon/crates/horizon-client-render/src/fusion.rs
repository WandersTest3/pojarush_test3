//! Fusion's connecting and continuous block textures (`"fusion"` in a texture's `.png.mcmeta`),
//! read as connected-texture rules matched by that texture: the `pieced` layout as `ctm_compact`,
//! `horizontal` and `vertical` as OptiFine's methods of the same names, and `continuous` as
//! `repeat`. A pack's `fusion` overrides folder is applied by the pack loader.

use crate::ctm::{Connect, Method, Rule, Symmetry};
use crate::sprites::Sprites;
use std::collections::HashMap;
use std::path::Path;

/// What a texture's `fusion` section asks for.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Kind {
    Pieced,
    Horizontal,
    Vertical,
    Continuous(u32, u32),
}

/// A texture's Fusion kind and grid: columns and rows of tiles, and of each tile's own
/// continuous sub-grid (whose first cell stands for the tile).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Layout {
    pub kind: Kind,
    pub columns: u32,
    pub rows: u32,
    pub sub: (u32, u32),
}

impl Layout {
    pub fn tiles(&self) -> u32 {
        self.columns * self.rows
    }
    /// The pixel rectangle of tile `i` in an image of `width` by `height`.
    pub fn rect(&self, i: u32, width: u32, height: u32) -> Option<(u32, u32, u32, u32)> {
        let cw = width / (self.columns * self.sub.0);
        let ch = height / (self.rows * self.sub.1);
        if cw == 0 || ch == 0 || i >= self.tiles() {
            return None;
        }
        let (c, r) = (i % self.columns, i / self.columns);
        Some((c * self.sub.0 * cw, r * self.sub.1 * ch, cw, ch))
    }
}

/// The layout a `.png.mcmeta` `fusion` section describes, if Horizon draws it.
pub fn layout(fusion: &serde_json::Value) -> Option<Layout> {
    let count = |v: &serde_json::Value, k: &str| v[k].as_u64().map_or(1, |n| n.clamp(1, 32) as u32);
    match fusion["type"].as_str()? {
        "continuous" => {
            let (c, r) = (count(fusion, "columns"), count(fusion, "rows"));
            Some(Layout { kind: Kind::Continuous(c, r), columns: c, rows: r, sub: (1, 1) })
        }
        "connecting" => {
            let sub = &fusion["sub_texture"];
            let sub = if sub["type"].as_str() == Some("continuous") {
                (count(sub, "columns"), count(sub, "rows"))
            } else {
                (1, 1)
            };
            let (kind, columns, rows) = match fusion["layout"].as_str().unwrap_or("full") {
                "pieced" => (Kind::Pieced, 5, 1),
                "horizontal" => (Kind::Horizontal, 4, 1),
                "vertical" => (Kind::Vertical, 1, 4),
                _ => return None,
            };
            Some(Layout { kind, columns, rows, sub })
        }
        _ => None,
    }
}

/// The `fusion` section of a texture's metadata text.
pub fn section(mcmeta: &str) -> Option<serde_json::Value> {
    let v: serde_json::Value = serde_json::from_str(mcmeta).ok()?;
    let f = v.get("fusion")?.clone();
    f.is_object().then_some(f)
}

/// The sprite name of tile `i` of a Fusion texture.
pub fn tile_name(name: &str, i: u32) -> String {
    format!("{name}#fusion{i}")
}

/// A sprite name's base texture and Fusion tile (`None`: the texture itself).
pub fn split_name(name: &str) -> (&str, Option<u32>) {
    match name.rsplit_once("#fusion") {
        Some((base, i)) => match i.parse() {
            Ok(i) => (base, Some(i)),
            Err(_) => (name, None),
        },
        None => (name, None),
    }
}

/// How the `fusion:model` models under `root` connect each texture they name: by block when a
/// model asks only for `is_same_block`, otherwise by state (Fusion's default `is_same_state`).
fn connections(root: &Path) -> HashMap<String, Connect> {
    let mut out = HashMap::new();
    for (ns, file) in json_files(root, "models") {
        let Ok(text) = std::fs::read_to_string(&file) else { continue };
        let Ok(model) = serde_json::from_str::<serde_json::Value>(&text) else { continue };
        if model["loader"].as_str() != Some("fusion:model") {
            continue;
        }
        let rules = model["connections"].to_string();
        let connect = if rules.contains("is_same_block") && !rules.contains("is_same_state") {
            Connect::Block
        } else {
            Connect::State
        };
        if let Some(textures) = model["textures"].as_object() {
            for t in textures.values().filter_map(|t| t.as_str()) {
                if t.starts_with('#') {
                    continue;
                }
                let name = if t.contains(':') { t.to_owned() } else { format!("{ns}:{t}") };
                out.entry(name).or_insert(connect);
            }
        }
    }
    out
}

fn json_files(root: &Path, kind: &str) -> Vec<(String, std::path::PathBuf)> {
    let mut out = Vec::new();
    let Ok(namespaces) = std::fs::read_dir(root.join("assets")) else { return out };
    for ns in namespaces.flatten() {
        let name = ns.file_name().to_string_lossy().into_owned();
        let mut stack = vec![ns.path().join(kind)];
        while let Some(dir) = stack.pop() {
            let Ok(entries) = std::fs::read_dir(&dir) else { continue };
            for e in entries.flatten() {
                let p = e.path();
                if p.is_dir() {
                    stack.push(p);
                } else if p.extension().is_some_and(|x| x == "json" || x == "mcmeta") {
                    out.push((name.clone(), p));
                }
            }
        }
    }
    out
}

/// The connected-texture rules of every Fusion texture a block model already uses (its sprite in
/// `sprites`), its tiles added to `sprites`.
pub fn rules(root: &Path, sprites: &mut Sprites) -> Vec<Rule> {
    let connect = connections(root);
    let mut found = Vec::new();
    for (ns, file) in json_files(root, "textures") {
        let Some(path) = file.to_str().and_then(|f| f.strip_suffix(".png.mcmeta")) else { continue };
        let Ok(text) = std::fs::read_to_string(&file) else { continue };
        let Some(layout) = section(&text).as_ref().and_then(layout) else { continue };
        let marker = format!("/assets/{ns}/textures/");
        let Some(rel) = path.split_once(&marker).map(|(_, r)| r) else { continue };
        found.push((format!("{ns}:{rel}"), layout));
    }
    found.sort_by(|a, b| a.0.cmp(&b.0));
    let mut out = Vec::new();
    for (name, layout) in found {
        let Some(&base) = sprites.layers.get(&name) else { continue };
        let tiles: Option<Vec<u32>> =
            (0..layout.tiles()).map(|i| sprites.insert(root, &tile_name(&name, i)).ok()).collect();
        let Some(t) = tiles else { continue };
        let (method, tiles) = match layout.kind {
            Kind::Pieced => (Method::Compact, t),
            Kind::Horizontal => (Method::Horizontal, vec![t[1], t[2], t[3], t[0]]),
            Kind::Vertical => (Method::Vertical, vec![t[3], t[2], t[1], t[0]]),
            Kind::Continuous(c, r) => (Method::Repeat(c, r), t),
        };
        out.push(Rule {
            method,
            tiles,
            connect: connect.get(&name).copied().unwrap_or(Connect::State),
            faces: 0b11_1111,
            blocks: Vec::new(),
            tile_layers: vec![base],
            weights: Vec::new(),
            heights: None,
            symmetry: Symmetry::None,
            inner_seams: true,
            compact_cases: HashMap::new(),
            connect_blocks: Vec::new(),
            connect_tiles: Vec::new(),
            tint_index: -1,
            tint_block: None,
            translucent: false,
        });
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn layouts_and_tiles() {
        let pieced = layout(&serde_json::json!({"type": "connecting", "layout": "pieced"})).unwrap();
        assert_eq!(pieced.rect(3, 80, 16), Some((48, 0, 16, 16)));
        let grate = layout(&serde_json::json!({
            "type": "connecting", "layout": "pieced",
            "sub_texture": {"type": "continuous", "rows": 1, "columns": 3}
        }))
        .unwrap();
        assert_eq!(grate.rect(1, 240, 16), Some((48, 0, 16, 16)));
        let vertical = layout(&serde_json::json!({"type": "connecting", "layout": "vertical"})).unwrap();
        assert_eq!(vertical.rect(2, 16, 64), Some((0, 32, 16, 16)));
        let continuous = layout(&serde_json::json!({"type": "continuous", "rows": 2, "columns": 3})).unwrap();
        assert_eq!(continuous.kind, Kind::Continuous(3, 2));
        assert_eq!(continuous.rect(4, 48, 32), Some((16, 16, 16, 16)));
        assert_eq!(layout(&serde_json::json!({"type": "connecting", "layout": "full"})), None);
        assert_eq!(split_name("minecraft:block/glass#fusion3"), ("minecraft:block/glass", Some(3)));
        assert_eq!(split_name("minecraft:block/glass"), ("minecraft:block/glass", None));
    }
}
