//! A higher-resolution pack's sprites in the HUD atlas: the packed pixels keep
//! the pack's resolution while a `Rect` carries the default resources' logical
//! size, so the GUI draws in the units its code uses whatever the pack
//! (issue #19022's Faithful 32x/64x inventory sprites).
use super::*;
use horizon_assets::resource_source::Resource;

/// A 16x16 default replaced by a 32x32 pack texture: the sprite's logical size
/// stays the default's, and the atlas holds the pack's own pixels.
#[test]
fn a_32x_pack_texture_keeps_the_default_sprite_size() {
    let defaults = index(vec![("item/test", 16)]);
    let overlay = [(
        "assets/minecraft/textures/item/test.png".to_owned(),
        Resource::bytes(grey_png(32, 32)),
    )]
    .into_iter()
    .collect();
    let root = ResourceSource::layered(overlay, defaults.clone());
    let atlas = HudAtlas::pack(
        &root,
        &defaults,
        &["item"],
        false,
        false,
        Some(MAX_ATLAS_SIZE),
    )
    .unwrap();
    let rect = atlas.sprites["item/test"];
    let (tw, th) = rect.texels((atlas.width, atlas.height));
    assert_eq!(
        (rect.w, rect.h),
        (16, 16),
        "the sprite's logical size must stay the default's, not the pack's"
    );
    assert_eq!(
        (tw, th),
        (32, 32),
        "the atlas must hold the pack's own 32x32 pixels"
    );
}

/// The production callers pass the resolved overlay as its own `defaults`
/// (`build_over_with_image(&source, &source, ..)`): the sprite's logical size
/// must then still come from the layer the pack resolved over, not from the
/// root — the root answers a replaced texture with the pack's own file, whose
/// size is no logical size at all (#19022).
#[test]
fn a_pack_over_its_own_defaults_keeps_the_default_sprite_size() {
    let base = index(vec![("item/test", 16)]);
    let overlay = [(
        "assets/minecraft/textures/item/test.png".to_owned(),
        Resource::bytes(grey_png(32, 32)),
    )]
    .into_iter()
    .collect();
    let root = ResourceSource::layered(overlay, base);
    let atlas =
        HudAtlas::pack(&root, &root, &["item"], false, false, Some(MAX_ATLAS_SIZE)).unwrap();
    let rect = atlas.sprites["item/test"];
    assert_eq!(
        (rect.w, rect.h),
        (16, 16),
        "the sprite's logical size must be the layer the pack resolved over"
    );
}

/// A pack whose sprites only fit once the atlas halves them toward their
/// logical sizes: the logical-size filter lets a 128x pack's GUI and entity
/// textures in at full resolution, past what one atlas holds (#19022's
/// review), so the layout falls back to halving them down to the logical
/// size before giving up.
#[test]
fn a_pack_that_only_fits_once_its_hires_sprites_are_reduced() {
    let mut images = vec![
        (
            "gui/sprites/container/inventory".to_owned(),
            512,
            512,
            vec![9; 512 * 512 * 4],
        ),
        ("item/test".to_owned(), 64, 64, vec![7; 64 * 64 * 4]),
    ];
    let gui_sizes = HashMap::from([
        ("gui/sprites/container/inventory".to_owned(), (256, 256)),
        ("item/test".to_owned(), (16, 16)),
    ]);
    // The unreduced shelf (512 tall) plus the glyph rows misses a 800-tall
    // atlas; the reduced one (256 tall) fits.
    let (width, placements, glyph_region) = HudAtlas::layout_reducing_hires(
        &mut images,
        &gui_sizes,
        &std::collections::HashSet::new(),
        800,
    )
    .unwrap();
    assert_eq!(width, 800);
    assert_eq!(placements.len(), 2);
    assert!(glyph_region + GLYPH_ROWS <= 800);
    let big = images
        .iter()
        .find(|i| i.0 == "gui/sprites/container/inventory")
        .unwrap();
    assert_eq!(
        (big.1, big.2),
        (256, 256),
        "reduced to the logical size, not past it"
    );
    assert_eq!(big.3.len(), 256 * 256 * 4);
    let item = images.iter().find(|i| i.0 == "item/test").unwrap();
    assert_eq!((item.1, item.2), (32, 32), "halved one step toward 16");
}

/// A pack the reduction cannot fit (its sprites are at their logical sizes
/// already) keeps the layout error.
#[test]
fn a_pack_its_reduction_cannot_fit_still_fails() {
    let mut images = vec![("item/test".to_owned(), 16, 16, vec![7; 16 * 16 * 4])];
    let gui_sizes = HashMap::from([("item/test".to_owned(), (16, 16))]);
    let error = HudAtlas::layout_reducing_hires(
        &mut images,
        &gui_sizes,
        &std::collections::HashSet::new(),
        64,
    )
    .unwrap_err();
    assert!(error.to_string().contains("do not fit"), "{error}");
}

/// An index with one grey PNG per entry.
fn index(files: Vec<(&str, u32)>) -> ResourceSource {
    let map = files
        .into_iter()
        .map(|(name, side)| {
            let path = format!("assets/minecraft/textures/{name}.png");
            (path, Resource::bytes(grey_png(side, side)))
        })
        .collect();
    ResourceSource::indexed(map)
}

/// Pojarush: PowerVR's phones take textures of 4096 a side at most. Vanilla's own textures and
/// the run-time slots fit there, with the mobs' and the GUI's pixels as they are.
#[test]
#[ignore = "daily"]
fn vanilla_fits_the_smallest_atlas_of_phones() {
    let root = std::env::var_os("HORIZON_TEST_RESOURCES")
        .map(std::path::PathBuf::from)
        .unwrap_or_else(|| {
            std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../.local/horizon-client/26.3")
        });
    let root = ResourceSource::directory(root);
    for mod_image in [false, true] {
        let atlas =
            HudAtlas::pack(&root, &root, WALKED_TEXTURE_FOLDERS, true, mod_image, Some(4096)).unwrap();
        assert!(atlas.width <= 4096 && atlas.height <= 4096);
        let texels = |name: &str| atlas.sprites[name].texels((atlas.width, atlas.height));
        assert_eq!(texels("entity/player/wide/steve"), (64, 64));
        assert_eq!(texels("horizon/map0"), (128, 128));
        assert!(atlas.sprites.contains_key("horizon/map63"));
        assert!(!atlas.sprites.contains_key("horizon/map64"));
    }
}

/// The run-time slots only shrink on the small atlas.
#[test]
fn run_time_slots_are_fewer_only_on_small_atlases() {
    let slots = || -> Vec<PackedImage> {
        (0..100)
            .map(|i| (format!("horizon/map{i}"), 128, 128, Vec::new()))
            .collect()
    };
    let (mut small, mut large) = (slots(), slots());
    fewer_slots(&mut small, 4096);
    fewer_slots(&mut large, 8192);
    assert_eq!((small.len(), large.len()), (64, 100));
}

/// Pojarush: the tighter packing keeps every image inside the atlas, apart from the others, in
/// fewer rows than the shelves when a few are much taller than the rest.
#[test]
fn the_skyline_packs_without_overlaps_and_tighter() {
    let mut images: Vec<PackedImage> = (0..600u32)
        .map(|i| (format!("i{i}"), 8 + i * 37 % 150, 8 + i * i % 61, Vec::new()))
        .chain([("tall".into(), 144, 900, Vec::new()), ("wide".into(), 700, 300, Vec::new())])
        .collect();
    images.sort_by(|a, b| b.2.cmp(&a.2).then(b.1.cmp(&a.1)));
    let (places, rows) = HudAtlas::skyline(&images, 1024);
    let mut taken = vec![false; 1024 * rows as usize];
    for ((_, w, h, _), (x, y)) in images.iter().zip(places) {
        assert!(x + w < 1024 && y + h < rows);
        for row in y..y + h {
            for column in x..x + w {
                let at = (row * 1024 + column) as usize;
                assert!(!std::mem::replace(&mut taken[at], true));
            }
        }
    }
    assert!(rows < HudAtlas::shelves(&images, 1024, true).1);
}
