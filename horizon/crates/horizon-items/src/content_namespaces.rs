//! The namespaces content mods add to a resource root, which loaders read
//! besides `minecraft`.
use std::{fs, path::Path};

/// In a root built here: the namespaces the content mods own (their ids and
/// listed namespaces), which loaders read besides `minecraft`.
pub const MARKER: &str = "horizon-mod-content.json";

/// The content mods' namespaces in a root built by `mod_content::build`; none in any
/// other root, so vanilla's loaders read exactly what they did.
pub fn namespaces(root: &Path) -> Vec<String> {
    fs::read(root.join(MARKER))
        .ok()
        .map(|bytes| decode_namespaces(&bytes))
        .unwrap_or_default()
}

/// Namespaces from the generated content marker, shared with resource-source loaders.
/// Never `minecraft`, which a root built before that was left out could list.
pub fn decode_namespaces(bytes: &[u8]) -> Vec<String> {
    let mut namespaces: Vec<String> = serde_json::from_slice(bytes).unwrap_or_default();
    namespaces.retain(|namespace| namespace != "minecraft");
    namespaces
}

/// Pojarush: takes the errors about recipe files of the content mods in `root` out of `errors`
/// (`recipe data/<namespace>/...`) and logs them. A mod's bad recipe is left out; it doesn't
/// keep the game from opening. Vanilla's and the data packs' stay.
pub fn leave_out_recipe_errors(root: &Path, errors: &mut Vec<String>) {
    if errors.is_empty() {
        return;
    }
    let owned = namespaces(root);
    errors.retain(|error| {
        let of_mod = error
            .strip_prefix("recipe data/")
            .and_then(|rest| rest.split_once('/'))
            .is_some_and(|(namespace, _)| owned.iter().any(|ns| ns == namespace));
        if of_mod {
            log::error!("left out: {error}");
        }
        !of_mod
    });
}

/// Vanilla, shared convention namespaces, and the content mods' own.
pub fn tag_namespaces(root: &Path) -> Vec<String> {
    let mut out = vec![
        "minecraft".to_owned(),
        "c".to_owned(),
        "neoforge".to_owned(),
    ];
    out.extend(
        namespaces(root)
            .into_iter()
            .filter(|ns| !matches!(ns.as_str(), "c" | "neoforge")),
    );
    out
}

#[cfg(test)]
mod tests {
    /// A content mod's bad recipe is left out; a data pack's still refuses the load.
    #[test]
    fn only_content_mods_recipe_errors_are_left_out() {
        let root = tempfile::tempdir().unwrap();
        std::fs::write(root.path().join(super::MARKER), br#"["voltz"]"#).unwrap();
        let mut errors = vec![
            "recipe data/voltz/recipe/orig/drum.json: unused key symbol 'T'".to_owned(),
            "recipe data/minecraft/recipe/stick.json: empty pattern".to_owned(),
        ];
        super::leave_out_recipe_errors(root.path(), &mut errors);
        assert_eq!(
            errors,
            ["recipe data/minecraft/recipe/stick.json: empty pattern"]
        );
    }

    /// A root built while a mod's `data/minecraft/...` files still listed
    /// vanilla's namespace reads as if they hadn't.
    #[test]
    fn vanilla_is_never_a_content_namespace() {
        assert_eq!(
            super::decode_namespaces(br#"["minecraft", "salvage"]"#),
            ["salvage"]
        );
    }
}
