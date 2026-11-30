//! Section meshing on worker threads. Faces follow the baked blockstate models
//! with vanilla's neighbour culling; vertex light and colour follow
//! `ModelBlockRenderer`/`BlockModelLighter` (smooth light, ambient occlusion,
//! cardinal shading, tint sources, block offsets; see `lighting`). Fluids
//! follow `FluidRenderer` (see `fluid`).
mod fluid;
mod lighting;
mod sides;
use crate::{
    assets::{Assets, RenderAssets},
    biome::Biomes,
    blocks::{BlockFacts, RenderShape},
    chunk::{Chunk, MIN_Y},
    models::catalog::BakedFace,
};
use horizon_core::{
    biome::BiomeZoom, geometry::Direction, position::BlockPos, random::position_seed,
};
use horizon_world::{
    block_render::FaceVisibility,
    fluid::{FluidKind, FluidState},
    registry::BlockStateId,
};
pub use sides::Sides;
use std::sync::Arc;

/// An entity, item and effect vertex (the entity pipelines), with a face
/// normal for `entity.wgsl`'s directional light.
#[repr(C)]
#[derive(Clone, Copy, Debug, bytemuck::Pod, bytemuck::Zeroable)]
pub struct Vertex {
    pub pos: [f32; 3],
    pub uv: [f32; 2],
    pub layer: u32,
    /// RGBA8: tint multiplied by directional shade and ambient occlusion.
    pub color: u32,
    /// Smooth light, 16x fixed point: sky in bits 0..8, block in bits 8..16.
    pub light: u32,
    /// RGBA8_SNORM face normal; w = -127 for two-sided lighting, 0 to keep baked/unlit colour,
    /// [`CULL_BACK`] to keep it and also drop back-facing pixels.
    pub normal: [i8; 4],
    /// The `GLINT_TEXTURING` atlas UV for a foil item quad; zero elsewhere.
    pub glint_uv: [f32; 2],
}
/// `Vertex::normal` of a baked-colour quad of an `entitySolid` model: the render type culls
/// back faces, which the entity pipelines here do not, so `entity.wgsl` discards them.
pub const CULL_BACK: [i8; 4] = [0, 0, 0, 1];
/// A section vertex: vanilla's `DefaultVertexFormat.BLOCK` (position, colour,
/// UV0, UV2) with the sprite's array layer beside the light, in 24 bytes
/// rather than vanilla's 28: the UV is fixed point, which holds model UVs
/// (multiples of 1/16 and their halves) exactly. The position stays a float:
/// fixed point would move the edges of offset plants and rotated elements by
/// a fraction of a pixel. Terrain has no normal: `ModelBlockRenderer` bakes
/// the face shade into the colour and `terrain.vsh` only multiplies it by the
/// lightmap.
#[repr(C)]
#[derive(Clone, Copy, Debug, bytemuck::Pod, bytemuck::Zeroable)]
pub struct TerrainVertex {
    /// Section-relative position.
    pub pos: [f32; 3],
    /// UV within the sprite, `UV_STEPS` per unit (`TerrainVertex::new`,
    /// `terrain.wgsl`'s `terrain_uv`).
    pub(crate) uv: [u16; 2],
    /// Sprite array layer, with `OPAQUE_LAYER` for opaque leaves and quads over opaque texels.
    pub layer: u16,
    /// Smooth light, 16x fixed point: sky in the low byte, block in the high one.
    pub light: u16,
    /// RGBA8: tint multiplied by directional shade and ambient occlusion.
    pub color: u32,
}
/// Fixed-point steps per unit of `TerrainVertex` UVs, which span `[0, 2)`.
pub const UV_STEPS: f32 = 32768.0;
/// Fixed-point steps per block of distant-terrain UVs (`TerrainVertex::tiled`),
/// which span `[0, 2048)`: merged faces repeat their sprite once per block.
pub const TILED_UV_STEPS: f32 = 32.0;
impl TerrainVertex {
    pub fn new(pos: [f32; 3], uv: [f32; 2], layer: u16, color: u32, light: u16) -> Self {
        Self {
            pos,
            uv: uv.map(|v| (v * UV_STEPS).round().clamp(0.0, f32::from(u16::MAX)) as u16),
            layer,
            light,
            color,
        }
    }
    /// A vertex of a merged distant-terrain face, its UV in blocks from the
    /// face's corner. Drawn with an instance UV scale of `1 / TILED_UV_STEPS`.
    pub fn tiled(pos: [f32; 3], uv: [f32; 2], layer: u16, color: u32, light: u16) -> Self {
        Self {
            pos,
            uv: uv.map(|v| (v * TILED_UV_STEPS).round().clamp(0.0, f32::from(u16::MAX)) as u16),
            layer,
            light,
            color,
        }
    }
    /// The UV the GPU samples.
    pub fn uv(&self) -> [f32; 2] {
        self.uv.map(|v| f32::from(v) / UV_STEPS)
    }
}
#[cfg(test)]
mod vertex_tests {
    use super::TerrainVertex;
    #[test]
    fn model_uvs_pack_exactly() {
        for i in 0..=32 {
            let u = i as f32 / 32.0;
            let v = TerrainVertex::new([0.0; 3], [u, 1.0 - u], 0, 0, 0);
            assert_eq!(v.uv(), [u, 1.0 - u]);
        }
    }
    #[test]
    fn other_uvs_round_within_a_step() {
        // A flowing fluid's rotated UV.
        let uv = [0.5 + 0.25 * 0.3f32.sin(), 0.5 - 0.25 * 0.3f32.cos()];
        let packed = TerrainVertex::new([0.0; 3], uv, 0, 0, 0).uv();
        for (a, b) in packed.iter().zip(uv) {
            assert!((a - b).abs() <= 0.5 / 32768.0, "{a} {b}");
        }
    }
    #[test]
    fn emission_keeps_the_colour_and_the_free_bits() {
        let rgb = super::pack_rgb([0x12, 0x34, 0x56]);
        assert_eq!(super::emitting(rgb, 0), rgb);
        assert_eq!(super::emitting(rgb, super::INCANDESCENT), 0xFD56_3412);
        assert_eq!(super::emitting(rgb, super::VERY_BRIGHT), 0xFB56_3412);
        assert_eq!(
            super::emitting(rgb, super::VERY_BRIGHT) | super::EMISSION_BITS,
            rgb
        );
    }
    #[test]
    fn light_sources_shine_by_kind_not_light_level() {
        use super::{BRIGHT, INCANDESCENT, LOW, hdr_tier};
        assert_eq!(hdr_tier("glowstone", 15), BRIGHT);
        // A candle's flame is a particle: the block keeps only its wick.
        assert_eq!(hdr_tier("torch", 14), INCANDESCENT);
        assert_eq!(hdr_tier("red_candle", 3), LOW);
        assert_eq!(hdr_tier("glow_lichen", 7), 0);
        assert_eq!(hdr_tier("stone", 0), 0);
        // Unlisted ones by their light level.
        assert_eq!(hdr_tier("ochre_froglight", 15), INCANDESCENT);
        assert_eq!(hdr_tier("sculk_sensor", 1), LOW);
    }
}
pub struct SectionMesh {
    pub solid: Vec<TerrainVertex>,
    /// The buckets `solid` is sorted in by the side its quads face: empty
    /// until `sort_solid`, which the meshing workers call; `solid` is in
    /// model order before.
    pub sides: Sides,
    pub translucent: Vec<TerrainVertex>,
    /// VisGraph: bit `a * 6 + b` is set when faces `a` and `b` (Direction
    /// order) are connected through non-opaque blocks.
    pub visibility: u64,
    /// Blocks with a block-entity renderer (world position, state id), drawn
    /// each frame by `block_entity_render` like vanilla's per-section
    /// `SectionCompiler.Results.blockEntities`.
    pub block_entities: Vec<([i32; 3], u32)>,
}
impl Default for SectionMesh {
    fn default() -> Self {
        Self {
            solid: Vec::new(),
            sides: Sides::default(),
            translucent: Vec::new(),
            visibility: ALL_VISIBLE,
            block_entities: Vec::new(),
        }
    }
}
impl SectionMesh {
    /// Sorts the solid quads by the side they face, for the renderer to
    /// leave out those facing away from the eye (`sides`).
    pub fn sort_solid(&mut self) {
        self.sides = sides::sort(&mut self.solid);
    }
}
pub const ALL_VISIBLE: u64 = (1 << 36) - 1;
/// VisGraph.resolve: flood fill non-opaque cells and connect the faces each region touches.
fn visibility(pad: &Padded, info: &[Info]) -> u64 {
    // Opaque cells are already visited: resolve each state's opacity once,
    // then reuse this map for the flood fill and the uniform-section shortcuts.
    let mut seen = [false; 4096];
    let mut opaque_count = 0;
    for y in 0..16 {
        for z in 0..16 {
            let row = pi(0, y, z);
            for x in 0..16 {
                let opaque = info[pad.blocks[row + x] as usize].solid;
                seen[(y as usize) << 8 | (z as usize) << 4 | x] = opaque;
                opaque_count += usize::from(opaque);
            }
        }
    }
    if opaque_count == 0 {
        return ALL_VISIBLE;
    }
    if opaque_count == 4096 {
        return 0;
    }
    let mut result = 0u64;
    let mut stack = Vec::new();
    for start in 0..4096usize {
        if seen[start] {
            continue;
        }
        let mut faces = 0u8;
        seen[start] = true;
        stack.push(start);
        while let Some(c) = stack.pop() {
            let (x, y, z) = ((c & 15) as i32, (c >> 8) as i32, ((c >> 4) & 15) as i32);
            if y == 0 {
                faces |= 1 << 0;
            }
            if y == 15 {
                faces |= 1 << 1;
            }
            if z == 0 {
                faces |= 1 << 2;
            }
            if z == 15 {
                faces |= 1 << 3;
            }
            if x == 0 {
                faces |= 1 << 4;
            }
            if x == 15 {
                faces |= 1 << 5;
            }
            // A single connected region touching all six faces sets every
            // pair (including the diagonal); unvisited cavities cannot add more.
            if faces == 0b11_1111 {
                return ALL_VISIBLE;
            }
            for (dx, dy, dz) in [
                (1, 0, 0),
                (-1, 0, 0),
                (0, 1, 0),
                (0, -1, 0),
                (0, 0, 1),
                (0, 0, -1),
            ] {
                let (nx, ny, nz) = (x + dx, y + dy, z + dz);
                if !(0..16).contains(&nx) || !(0..16).contains(&ny) || !(0..16).contains(&nz) {
                    continue;
                }
                let n = (ny << 8 | nz << 4 | nx) as usize;
                if !seen[n] {
                    seen[n] = true;
                    stack.push(n);
                }
            }
        }
        for a in 0..6 {
            if faces & (1 << a) != 0 {
                for b in 0..6 {
                    if faces & (1 << b) != 0 {
                        result |= 1 << (a * 6 + b);
                    }
                }
            }
        }
        if result == ALL_VISIBLE {
            return result;
        }
    }
    result
}
#[cfg(test)]
mod particle_tests;
#[cfg(test)]
mod visibility_tests;
#[derive(Clone, Copy, PartialEq, Eq)]
enum Tint {
    None,
    Grass,
    /// `BlockTintSources.grassBlock`: grass in the world, none on its particles.
    GrassBlock,
    TallGrassUpper,
    SugarCane,
    LilyPad,
    Foliage,
    DryFoliage,
    Water,
    Constant(u32),
    Redstone(u8),
    Stem(u8),
}
/// Per-state data the mesher needs on every block, flattened for speed.
#[derive(Clone, Copy)]
struct Info {
    /// `isSolidRender`.
    solid: bool,
    /// `isCollisionShapeFullBlock`: AO faces flush with a full block sample outside it.
    full: bool,
    /// `isLightPermeable`: diagonal AO samples are taken through such side blocks.
    permeable: bool,
    /// `getShadeBrightness` (ambient occlusion contribution).
    shade: f32,
    emission: u8,
    /// `hdr_tier`.
    tier: u8,
    /// `emissiveRendering`: drawn and sampled at full brightness.
    emissive: bool,
    fluid: FluidState,
    model: bool,
    /// The state has a block entity (candidates for block-entity renderers).
    block_entity: bool,
    tints: [Tint; 2],
    tint_count: u8,
    /// `OffsetType` as (max horizontal, max vertical): vertical 0 for XZ.
    offset: Option<(f32, f32)>,
    /// `isSolid()` (legacy), for fluid corner heights.
    legacy_solid: bool,
    /// `HalfTransparentBlock`/`LeavesBlock`: water sides show the overlay sprite.
    overlay: bool,
    /// `LeavesBlock`: with opaque leaves the faces between two leaf blocks are skipped.
    leaves: bool,
    blocks_flow: bool,
    ice: bool,
    sturdy: u8,
    /// Occlusion face per direction: 0 empty, 1 the full-block singleton, 2 partial.
    face: [u8; 6],
    /// Height from the bottom over which face `d`, flush with the `d` side, covers
    /// the full width (vertical faces: 1 when the whole square is covered).
    cover: [f32; 6],
}
/// Derived per-state facts, exposed for the section-mesh parity gate.
#[derive(Clone, Copy, Debug)]
pub struct MeshFacts {
    pub shade: f32,
    pub emissive: bool,
    pub legacy_solid: bool,
    pub light_permeable: bool,
    pub solid_render: bool,
    pub full_collision: bool,
    pub emission: u8,
    pub overlay: bool,
    pub tint_sources: u8,
}
pub struct MeshTables {
    info: Vec<Info>,
    /// Each sprite layer's OptiFine emissive layer, `u16::MAX` for none.
    emissive: Vec<u16>,
    /// OptiFine connected textures, each state's first block rule (`u16::MAX` for none) and
    /// each state's block, for the rules that connect by block.
    ctm: std::sync::Arc<crate::ctm::Rules>,
    ctm_state: Vec<u16>,
    block_of: Vec<u32>,
    /// For CTM overlays: each state's full-face sprite layer per face (`u32::MAX`: none), the
    /// overlay rules matching each state by block, and each rule's `connectBlocks` by state.
    face_layers: Vec<[u32; 6]>,
    overlay_state: Vec<Vec<u16>>,
    overlay_connect: Vec<Option<Vec<bool>>>,
    /// OptiFine natural textures: each sprite layer's turns and flip.
    natural: std::collections::HashMap<u32, (u8, bool)>,
    pub visibility: FaceVisibility,
    water_still: u16,
    water_flow: u16,
    water_overlay: u16,
    lava_still: u16,
    lava_flow: u16,
}
fn stem_color(age: u8) -> u32 {
    let a = u32::from(age);
    (a * 32) << 16 | (255 - a * 8) << 8 | (a * 4)
}
fn redstone_color(power: u8) -> u32 {
    // RedstoneWireBlock.COLORS
    let f = f32::from(power) / 15.0;
    let r = f * 0.6 + if f > 0.0 { 0.4 } else { 0.3 };
    let g = (f * f * 0.7 - 0.5).clamp(0.0, 1.0);
    let b = (f * f * 0.6 - 0.7).clamp(0.0, 1.0);
    ((r * 255.0) as u32) << 16 | ((g * 255.0) as u32) << 8 | (b * 255.0) as u32
}
impl MeshTables {
    pub fn new(
        assets: &Assets,
        render: &RenderAssets,
        facts: &BlockFacts,
        visibility: FaceVisibility,
    ) -> crate::Result<Self> {
        // Terrain vertices keep the sprite layer below `OPAQUE_LAYER`.
        let layers = render.sprite_layers.values().max().map_or(0, |l| l + 1);
        if layers > u32::from(OPAQUE_LAYER) {
            return Err(
                format!("{layers} block sprites, terrain vertices index {OPAQUE_LAYER}").into(),
            );
        }
        let layer = |name: &str| -> crate::Result<u16> {
            render
                .sprite_layers
                .get(name)
                .map(|&l| l as u16)
                .ok_or_else(|| format!("missing fluid sprite {name}").into())
        };
        let mut covers = std::collections::HashMap::new();
        let mut info = Vec::with_capacity(facts.states.len());
        for (id, s) in facts.states.iter().enumerate() {
            let state = assets
                .registry
                .state(BlockStateId(id as u32))
                .ok_or("missing registry state")?;
            let props = &state.properties;
            let prop = |k: &str| -> u8 { props.get(k).and_then(|v| v.parse().ok()).unwrap_or(0) };
            let name = s.name.strip_prefix("minecraft:").unwrap_or(&s.name);
            // BlockColors.createDefault: tint sources by block.
            let (tints, tint_count) = match name {
                "large_fern" | "tall_grass" => {
                    if props.get("half").map(String::as_str) == Some("upper") {
                        ([Tint::TallGrassUpper; 2], 1)
                    } else {
                        ([Tint::Grass; 2], 1)
                    }
                }
                "fern" | "short_grass" | "potted_fern" | "bush" => ([Tint::Grass; 2], 1),
                "grass_block" => ([Tint::GrassBlock; 2], 1),
                "sugar_cane" => ([Tint::SugarCane; 2], 1),
                "pink_petals" | "wildflowers" => ([Tint::None, Tint::Grass], 2),
                "spruce_leaves" => ([Tint::Constant(0x61_9961); 2], 1),
                "birch_leaves" => ([Tint::Constant(0x80_A755); 2], 1),
                "oak_leaves" | "jungle_leaves" | "acacia_leaves" | "dark_oak_leaves" | "vine"
                | "mangrove_leaves" => ([Tint::Foliage; 2], 1),
                "leaf_litter" => ([Tint::DryFoliage; 2], 1),
                "water_cauldron" => ([Tint::Water; 2], 1),
                // Their in-world colour is the particle-only source's -1.
                "water" | "bubble_column" => ([Tint::None; 2], 1),
                "redstone_wire" => ([Tint::Redstone(prop("power")); 2], 1),
                "attached_melon_stem" | "attached_pumpkin_stem" => {
                    ([Tint::Constant(0xE0_C71C); 2], 1)
                }
                "melon_stem" | "pumpkin_stem" => ([Tint::Stem(prop("age")); 2], 1),
                "lily_pad" => ([Tint::LilyPad; 2], 1),
                _ => ([Tint::None; 2], 0),
            };
            // getShadeBrightness overrides; the default is 0.2 for full collision shapes.
            let overrides = [
                "TransparentBlock",
                "BarrierBlock",
                "LightBlock",
                "StructureVoidBlock",
            ];
            let shade = if overrides.iter().any(|c| s.has_class(c)) {
                1.0
            } else if s.has_class("SoulSandBlock") || s.has_class("MudBlock") {
                0.2
            } else if s.has_class("SnowLayerBlock") {
                if prop("layers") == 8 { 0.2 } else { 1.0 }
            } else if s.full_collision {
                0.2
            } else {
                1.0
            };
            let emissive = name == "magma_block"
                || (matches!(name, "sculk_sensor" | "calibrated_sculk_sensor")
                    && props.get("sculk_sensor_phase").map(String::as_str) == Some("active"));
            // OffsetType.XZ/XYZ with getMaxHorizontalOffset/getMaxVerticalOffset.
            let offset = s.random_offset.then(|| {
                let horizontal = if s.has_class("SpeleothemBlock") {
                    0.125
                } else {
                    0.25
                };
                let vertical = match name {
                    "small_dripleaf" => 0.1,
                    "short_grass" | "fern" | "short_dry_grass" | "tall_dry_grass" => 0.2,
                    _ => 0.0,
                };
                (horizontal, vertical)
            });
            let mut face = [0u8; 6];
            let mut cover = [0f32; 6];
            for d in Direction::ALL {
                let (face_id, shape) = visibility
                    .occlusion_face(BlockStateId(id as u32), d)
                    .ok_or("missing occlusion face")?;
                face[d as usize] = face_id.min(2) as u8;
                cover[d as usize] = *covers
                    .entry((face_id, d as u8))
                    .or_insert_with(|| fluid::coverage(shape, d));
            }
            info.push(Info {
                solid: s.solid_render,
                full: s.full_collision,
                permeable: !s.solid_render || s.dampening == 0,
                shade,
                emission: s.emission,
                tier: hdr_tier(name, s.emission),
                emissive,
                fluid: FluidState::from_block(state)?,
                model: s.render_shape == RenderShape::Model,
                block_entity: s.block_entity,
                tints,
                tint_count,
                offset,
                legacy_solid: s.legacy_solid,
                overlay: s.has_class("HalfTransparentBlock") || s.has_class("LeavesBlock"),
                leaves: s.has_class("LeavesBlock"),
                blocks_flow: assets.blocks_fluid_flow.contains(&*s.name),
                ice: s.has_class("IceBlock"),
                sturdy: s.sturdy_full,
                face,
                cover,
            });
        }
        let ctm = render.ctm.clone();
        let mut ctm_state = Vec::new();
        let mut block_of = Vec::with_capacity(facts.states.len());
        let mut blocks: std::collections::HashMap<&str, u32> = std::collections::HashMap::new();
        for (id, s) in facts.states.iter().enumerate() {
            let next = blocks.len() as u32;
            block_of.push(*blocks.entry(&*s.name).or_insert(next));
            if ctm.is_empty() {
                continue;
            }
            let props = assets.registry.state(BlockStateId(id as u32)).map(|st| &st.properties);
            let rule = ctm.rules.iter().position(|r| {
                r.tile_layers.is_empty()
                    && r.blocks.iter().any(|b| {
                        b.matches(&s.name, |k| props.and_then(|p| p.get(k)).map(String::as_str))
                    })
            });
            ctm_state.push(rule.map_or(u16::MAX, |r| r as u16));
        }
        let mut face_layers = Vec::new();
        let mut overlay_state = Vec::new();
        let mut overlay_connect = Vec::new();
        if !ctm.overlays.is_empty() {
            let mut models = Vec::new();
            for (id, s) in facts.states.iter().enumerate() {
                let mut layers = [u32::MAX; 6];
                if render
                    .model_catalog
                    .models_at(BlockStateId(id as u32), BlockPos::new(0, 0, 0), &mut models)
                    .is_ok()
                {
                    for face in models.iter().flat_map(|m| &m.faces) {
                        if let Some(d) = face.quad.cull {
                            let slot = &mut layers[face_index(d)];
                            if *slot == u32::MAX {
                                *slot = face.layer;
                            }
                        }
                    }
                }
                face_layers.push(layers);
                let props = assets.registry.state(BlockStateId(id as u32)).map(|st| &st.properties);
                let prop = |k: &str| props.and_then(|p| p.get(k)).map(String::as_str);
                overlay_state.push(
                    ctm.overlays
                        .iter()
                        .enumerate()
                        .filter(|(_, r)| r.blocks.iter().any(|b| b.matches(&s.name, prop)))
                        .map(|(i, _)| i as u16)
                        .collect(),
                );
            }
            for r in &ctm.overlays {
                overlay_connect.push((!r.connect_blocks.is_empty()).then(|| {
                    facts
                        .states
                        .iter()
                        .enumerate()
                        .map(|(id, s)| {
                            let props = assets.registry.state(BlockStateId(id as u32)).map(|st| &st.properties);
                            let prop = |k: &str| props.and_then(|p| p.get(k)).map(String::as_str);
                            r.connect_blocks.iter().any(|b| b.matches(&s.name, prop))
                        })
                        .collect()
                }));
            }
        }
        let mut emissive = vec![u16::MAX; layers as usize];
        for (&base, &e) in &render.emissive_layers {
            if let Some(slot) = emissive.get_mut(base as usize) {
                *slot = e as u16;
            }
        }
        Ok(Self {
            info,
            emissive,
            ctm,
            ctm_state,
            block_of,
            face_layers,
            overlay_state,
            overlay_connect,
            natural: render.natural.clone(),
            visibility,
            water_still: layer("minecraft:block/water_still")?,
            water_flow: layer("minecraft:block/water_flow")?,
            water_overlay: layer("minecraft:block/water_overlay")?,
            lava_still: layer("minecraft:block/lava_still")?,
            lava_flow: layer("minecraft:block/lava_flow")?,
        })
    }
    /// The connected-texture rule for a face drawn with sprite `layer` of block state `id`: a
    /// tile rule first, then a block rule.
    fn ctm_rule(&self, layer: u32, id: u32) -> Option<&crate::ctm::Rule> {
        if self.ctm.is_empty() {
            return None;
        }
        let i = match self.ctm.by_tile.get(&layer) {
            Some(&i) => i,
            None => match self.ctm_state.get(id as usize) {
                Some(&r) if r != u16::MAX => r as usize,
                _ => return None,
            },
        };
        self.ctm.rules.get(i)
    }
    pub fn facts(&self, state: BlockStateId) -> Option<MeshFacts> {
        let i = self.info.get(state.0 as usize)?;
        Some(MeshFacts {
            shade: i.shade,
            emissive: i.emissive,
            legacy_solid: i.legacy_solid,
            light_permeable: i.permeable,
            solid_render: i.solid,
            full_collision: i.full,
            emission: i.emission,
            overlay: i.overlay,
            tint_sources: i.tint_count,
        })
    }
    /// `BlockTintSource.color(state)`: block-model colour without a level.
    /// `grass` is `GrassColor.getDefaultColor()` from the active pack's colormap.
    /// Untinted faces, blank sources and invalid tint indices return `None`.
    pub fn default_tint(&self, state: BlockStateId, index: i32, grass: u32) -> Option<u32> {
        let info = self.info.get(state.0 as usize)?;
        if index < 0 || index >= i32::from(info.tint_count) {
            return None;
        }
        Some(match info.tints[index as usize] {
            Tint::None | Tint::SugarCane | Tint::Water => return None,
            Tint::Grass | Tint::GrassBlock | Tint::TallGrassUpper => grass & 0xFF_FFFF,
            Tint::Foliage => 0x48_B518,
            Tint::DryFoliage => 0x5C_3C32,
            Tint::LilyPad => 0x71_C35C,
            Tint::Constant(c) => c,
            Tint::Redstone(p) => redstone_color(p),
            Tint::Stem(age) => stem_color(age),
        })
    }
    /// `TerrainParticle`'s colour: tint source 0's `colorAsTerrainParticle`,
    /// which is the in-world (biome-blended) colour except on grass blocks,
    /// whose dirt crumbs stay untinted. `None` when the state has no source.
    /// `region[dz][dx]` are the chunks around `pos`'s chunk (centre 1,1).
    pub fn terrain_particle_tint(
        &self,
        state: BlockStateId,
        pos: [i32; 3],
        region: &[[Option<&Chunk>; 3]; 3],
        biomes: &Biomes,
        zoom: BiomeZoom,
        blend_radius: i32,
    ) -> Option<u32> {
        let info = self.info.get(state.0 as usize)?;
        if info.tints[0] == Tint::GrassBlock {
            return None;
        }
        let [x, y, z] = pos;
        let origin = [x >> 4, z >> 4, y & !15];
        let mut tints = Tints::new(region, biomes, zoom, blend_radius, origin);
        Mesher::tint(info, 0, &mut tints, [x & 15, y & 15, z & 15])
    }
    /// `BlockColors` for each of the state's tint indices at `pos`, as the
    /// chunk mesher tints them (grass blocks included): `None` for an
    /// untinted (-1) layer. For block models drawn outside the chunk mesh.
    pub fn block_tints(
        &self,
        state: BlockStateId,
        pos: [i32; 3],
        region: &[[Option<&Chunk>; 3]; 3],
        biomes: &Biomes,
        zoom: BiomeZoom,
        blend_radius: i32,
    ) -> impl Fn(i32) -> Option<u32> + use<> {
        let sources = self.info.get(state.0 as usize).map(|info| {
            let [x, y, z] = pos;
            let origin = [x >> 4, z >> 4, y & !15];
            let mut tints = Tints::new(region, biomes, zoom, blend_radius, origin);
            let local = [x & 15, y & 15, z & 15];
            let colors = [0, 1].map(|i| Mesher::tint(info, i, &mut tints, local));
            (colors, i32::from(info.tint_count))
        });
        move |index| {
            let (colors, count) = sources?;
            if index < 0 || index >= count {
                return None;
            }
            colors[(index as usize).min(1)]
        }
    }
    /// `ModelBlockRenderer.tesselateFlat`'s light coords (`LightCoordsUtil`
    /// packing, the quad's own emission included) for `quad` of `state`
    /// drawn as the only block at `pos`, as `MovingBlockRenderState` gives
    /// it: `light` is the world's stored light (sky << 4 | block) at a
    /// position. For block models drawn outside the chunk mesh.
    pub fn flat_light(
        &self,
        state: BlockStateId,
        pos: [i32; 3],
        quad: &horizon_assets::bake::ModelQuad,
        light: impl Fn([i32; 3]) -> u8,
    ) -> u32 {
        let own = self.info.get(state.0 as usize);
        let full = own.is_some_and(|i| i.full);
        let at = lighting::flat_position(pos, &quad.positions, quad.facing, quad.cull, full);
        let packed = light(at);
        let coords = match own {
            Some(own) => lighting::packed_coords(own, packed),
            None => u32::from(packed & 15) << 4 | u32::from(packed >> 4) << 20,
        };
        lighting::with_emission(coords, quad.light_emission)
    }
    /// `BlockState.getOffset` for blocks with a random model offset.
    pub fn offset(&self, state: BlockStateId, x: i32, z: i32) -> Option<[f64; 3]> {
        offset(self.info.get(state.0 as usize)?, x, z)
    }
}
/// `OffsetType.XZ`/`XYZ`: a per-column jitter from `Mth.getSeed(x, 0, z)`.
fn offset(info: &Info, x: i32, z: i32) -> Option<[f64; 3]> {
    let (horizontal, vertical) = info.offset?;
    let seed = position_seed(BlockPos::new(x, 0, z));
    let nibble = |shift: u32| ((seed >> shift) & 15) as f32 / 15.0;
    let h = f64::from(horizontal);
    Some([
        ((f64::from(nibble(0)) - 0.5) * 0.5).clamp(-h, h),
        (f64::from(nibble(4)) - 1.0) * f64::from(vertical),
        ((f64::from(nibble(8)) - 0.5) * 0.5).clamp(-h, h),
    ])
}
/// Border width: smooth lighting samples up to two blocks out along a face normal.
const B: i32 = 2;
const P: usize = 16 + 2 * B as usize;
#[inline]
fn pi(x: i32, y: i32, z: i32) -> usize {
    ((y + B) as usize * P + (z + B) as usize) * P + (x + B) as usize
}
/// Blocks and light of one section plus a `B`-block border.
struct Padded {
    blocks: Vec<u32>,
    light: Vec<u8>,
}
impl Padded {
    fn new(region: &[[Option<&Chunk>; 3]; 3], sy: i32) -> Self {
        let mut blocks = vec![0u32; P * P * P];
        let mut light = vec![0u8; P * P * P];
        let base_y = region[1][1].map_or(MIN_Y, Chunk::min_y) + sy * 16;
        // The section itself is unpacked in one pass; the border cells of the
        // neighbouring sections are read one by one.
        let mut own = Box::new([0u32; 4096]);
        let center = region[1][1].map(|c| &c.sections[sy as usize]);
        if let Some(section) = center {
            section.unpack(&mut own);
        }
        for y in -B..16 + B {
            let wy = base_y + y;
            for z in -B..16 + B {
                for x in -B..16 + B {
                    let chunk = region[((z + 16) >> 4) as usize][((x + 16) >> 4) as usize];
                    let i = pi(x, y, z);
                    if let Some(c) = chunk {
                        blocks[i] =
                            if (0..16).contains(&x) && (0..16).contains(&y) && (0..16).contains(&z)
                            {
                                own[(y << 8 | z << 4 | x) as usize]
                            } else {
                                c.get(x & 15, wy, z & 15)
                            };
                        light[i] = c.light(x & 15, wy, z & 15);
                    } else {
                        light[i] = 0xF0;
                    }
                }
            }
        }
        Self { blocks, light }
    }
}
/// Set on a terrain vertex's sprite layer when its texture alpha must be ignored.
pub const OPAQUE_LAYER: u16 = 1 << 15;
/// The bits of `TerrainVertex::color`'s alpha byte that hold how brightly its face shines
/// in HDR output (`gfx/hdr.rs`): 15 minus the tier, so the usual 0xFF means none. The
/// byte's other four bits stay set.
pub const EMISSION_BITS: u32 = 0x0F00_0000;
/// The bits of `TerrainVertex::color`'s alpha byte above `EMISSION_BITS` that hold the side the
/// vertex's quad faces (down, up, north, south, west, east; 7 when it has none): shader packs'
/// `gl_Normal` where terrain is drawn per section (`gfx/pack_atlas.rs`).
pub const FACE_BITS: u32 = 0x7000_0000;

/// Marks each quad of `vertices` with the side it faces (`FACE_BITS`), from its corners.
fn mark_faces(vertices: &mut [TerrainVertex]) {
    for quad in vertices.chunks_exact_mut(4) {
        let p = [quad[0].pos, quad[1].pos, quad[2].pos];
        let e1 = [p[1][0] - p[0][0], p[1][1] - p[0][1], p[1][2] - p[0][2]];
        let e2 = [p[2][0] - p[0][0], p[2][1] - p[0][1], p[2][2] - p[0][2]];
        let n = [
            e1[1] * e2[2] - e1[2] * e2[1],
            e1[2] * e2[0] - e1[0] * e2[2],
            e1[0] * e2[1] - e1[1] * e2[0],
        ];
        let a = n.map(f32::abs);
        let face: u32 = if a[0] + a[1] + a[2] < 1e-9 {
            7
        } else if a[1] >= a[0] && a[1] >= a[2] {
            if n[1] < 0.0 { 0 } else { 1 }
        } else if a[2] >= a[0] {
            if n[2] < 0.0 { 2 } else { 3 }
        } else if n[0] < 0.0 {
            4
        } else {
            5
        };
        for v in quad {
            v.color = v.color & !FACE_BITS | face << 28;
        }
    }
}
/// HDR tiers, by the kind of light rather than its level: a candle's flame is as bright as
/// a torch's, it only lights less around it. 0 stays as in SDR.
pub const LOW: u8 = 1;
pub const INCANDESCENT: u8 = 2;
pub const BRIGHT: u8 = 3;
/// The sun and lightning.
pub const VERY_BRIGHT: u8 = 4;
/// `color` marked as shining at `tier` (0 to `VERY_BRIGHT`).
pub fn emitting(color: u32, tier: u8) -> u32 {
    color & !EMISSION_BITS | u32::from(15 - tier.min(VERY_BRIGHT)) << 24
}
/// The HDR tier of block `name` (no namespace), which emits light `level`.
pub fn hdr_tier(name: &str, level: u8) -> u8 {
    match name {
        _ if level == 0 => 0,
        "glowstone" | "jack_o_lantern" | "campfire" | "soul_campfire" | "soul_lantern"
        | "soul_torch" | "soul_wall_torch" | "soul_fire" => BRIGHT,
        "torch" | "wall_torch" | "lantern" | "lava" | "crying_obsidian" | "fire"
        | "sea_lantern" => INCANDESCENT,
        "redstone_torch" | "redstone_wall_torch" | "magma_block" => LOW,
        // Its flame is a particle.
        _ if name.ends_with("candle") || name.ends_with("candle_cake") => LOW,
        // A faint glow in the dark, as in SDR.
        "glow_lichen" => 0,
        _ if level >= 10 => INCANDESCENT,
        _ => LOW,
    }
}
const UNSET: u32 = u32::MAX;
const NO_BIOME: u16 = u16::MAX;
/// The `ColorResolver`s `ClientLevel` caches block tints for.
#[derive(Clone, Copy)]
enum Resolver {
    Grass,
    Foliage,
    Dry,
    Water,
}
/// Biome tints of one block layer: the zoomed biome of every block of the
/// layer plus the blend radius around it, and the blended colours per column.
struct Layer {
    zoomed: Vec<u16>,
    colors: [[u32; 256]; 4],
}
/// `ClientLevel.calculateBlockTint` behind a per-layer `BlockTintCache`: each
/// block averages the colours of the biomes `BiomeManager.getBiome` picks (the
/// eight-corner zoom) over a `(2r+1)^2` square at the block's own height.
/// Layers and columns are only computed when a tinted block asks for them.
struct Tints<'a> {
    region: &'a [[Option<&'a Chunk>; 3]; 3],
    biomes: &'a Biomes,
    zoom: BiomeZoom,
    radius: i32,
    plains: u16,
    /// Chunk x, chunk z and the section's lowest block y.
    origin: [i32; 3],
    layers: [Option<Box<Layer>>; 16],
}
impl<'a> Tints<'a> {
    fn new(
        region: &'a [[Option<&'a Chunk>; 3]; 3],
        biomes: &'a Biomes,
        zoom: BiomeZoom,
        radius: i32,
        origin: [i32; 3],
    ) -> Self {
        Self {
            region,
            biomes,
            zoom,
            radius: radius.clamp(0, 7),
            plains: biomes.id("minecraft:plains"),
            origin,
            layers: Default::default(),
        }
    }
    /// The blended tint of block `(x, y, z)` (section-local x/z, y in 0..16).
    fn get(&mut self, resolver: Resolver, x: i32, y: i32, z: i32) -> u32 {
        let r = self.radius;
        let dim = (16 + 2 * r) as usize;
        let layer = self.layers[y as usize].get_or_insert_with(|| {
            Box::new(Layer {
                zoomed: vec![NO_BIOME; dim * dim],
                colors: [[UNSET; 256]; 4],
            })
        });
        let slot = (z * 16 + x) as usize;
        let cached = layer.colors[resolver as usize][slot];
        if cached != UNSET {
            return cached;
        }
        let [cx, cz, base_y] = self.origin;
        let (bx, by, bz) = (cx * 16, base_y + y, cz * 16);
        let (mut red, mut green, mut blue) = (0, 0, 0);
        for dz in -r..=r {
            for dx in -r..=r {
                let cell = ((z + dz + r) as usize) * dim + (x + dx + r) as usize;
                let mut biome = layer.zoomed[cell];
                if biome == NO_BIOME {
                    // BiomeManager.getBiome over the loaded chunks (plains
                    // where there is none).
                    let q = self
                        .zoom
                        .quart_at_block(BlockPos::new(bx + x + dx, by, bz + z + dz));
                    let (rx, rz) = ((q[0] >> 2) - cx + 1, (q[2] >> 2) - cz + 1);
                    biome = if (0..3).contains(&rx) && (0..3).contains(&rz) {
                        self.region[rz as usize][rx as usize].map_or(self.plains, |c| {
                            c.biome((q[0] & 3) * 4, q[1] * 4, (q[2] & 3) * 4)
                        })
                    } else {
                        self.plains
                    };
                    layer.zoomed[cell] = biome;
                }
                let c = match resolver {
                    Resolver::Grass => {
                        self.biomes
                            .grass(biome, f64::from(bx + x + dx), f64::from(bz + z + dz))
                    }
                    Resolver::Foliage => self.biomes.get(biome).foliage,
                    Resolver::Dry => self.biomes.get(biome).dry_foliage,
                    Resolver::Water => self.biomes.get(biome).water,
                };
                red += c >> 16 & 255;
                green += c >> 8 & 255;
                blue += c & 255;
            }
        }
        let n = ((2 * r + 1) * (2 * r + 1)) as u32;
        let color = (red / n) << 16 | (green / n) << 8 | (blue / n);
        layer.colors[resolver as usize][slot] = color;
        color
    }
}
/// Packs 8-bit RGB into the vertex's RGBA8 (red in the low byte), opaque.
fn pack_rgb([r, g, b]: [u32; 3]) -> u32 {
    0xFF00_0000 | b << 16 | g << 8 | r
}
/// Vanilla light coords (block*16 in the low half, sky*16 in the high half) to
/// the vertex layout (sky*16 in bits 0..8, block*16 in bits 8..16).
fn pack_coords(coords: u32) -> u16 {
    ((coords >> 16 & 0xFF) | (coords & 0xFF) << 8) as u16
}
pub struct Mesher<'a> {
    /// CardinalLighting.NETHER: brighter up/down faces.
    pub nether_shading: bool,
    /// A shader pack lights the faces (its `oldLighting` off): no face shading in the colours.
    pub shader_pack_lighting: bool,
    /// A `shaders/` pack draws the terrain: translucent CTM overlays mesh with the cutout
    /// geometry, so their clear texels leave the face's normals and material alone.
    pub shader_pack: bool,
    pub assets: &'a Assets,
    pub render: &'a RenderAssets,
    pub tables: &'a MeshTables,
    pub biomes: &'a Biomes,
    pub visibility: FaceVisibility,
    /// The client's biome zoom (the hashed world seed `BiomeManager` holds).
    pub zoom: BiomeZoom,
    /// The `biomeBlendRadius` option, 0 to 7.
    pub blend_radius: i32,
    /// The `ao` option: smooth lighting for models that allow it.
    pub smooth_lighting: bool,
    /// The `cutoutLeaves` option (fancy graphics); off makes leaves opaque.
    pub cutout_leaves: bool,
}
impl Mesher<'_> {
    /// `region[dz][dx]` are the chunks around the meshed column (centre 1,1).
    pub fn mesh(&mut self, region: &[[Option<&Chunk>; 3]; 3], sy: i32) -> SectionMesh {
        let mut out = SectionMesh::default();
        let center = region[1][1].expect("centre chunk");
        let section = &center.sections[sy as usize];
        if section.is_uniform(0) {
            return out;
        }
        let pad = Padded::new(region, sy);
        out.visibility = visibility(&pad, &self.tables.info);
        let base_y = center.min_y() + sy * 16;
        let mut tints = Tints::new(
            region,
            self.biomes,
            self.zoom,
            self.blend_radius,
            [center.x, center.z, base_y],
        );
        let info = &self.tables.info;
        let catalog = &self.render.model_catalog;
        let mut models = Vec::new();
        for y in 0..16 {
            for z in 0..16 {
                for x in 0..16 {
                    let id = pad.blocks[pi(x, y, z)];
                    if id == 0 {
                        continue;
                    }
                    let state = &info[id as usize];
                    if state.block_entity {
                        out.block_entities
                            .push(([center.x * 16 + x, base_y + y, center.z * 16 + z], id));
                    }
                    if state.solid
                        && Direction::ALL.iter().all(|d| {
                            let [dx, dy, dz] = d.normal();
                            info[pad.blocks[pi(x + dx, y + dy, z + dz)] as usize].solid
                        })
                    {
                        continue;
                    }
                    if state.fluid.kind() != FluidKind::Empty {
                        let water = tints.get(Resolver::Water, x, y, z);
                        let shade = (self.nether_shading, self.shader_pack_lighting);
                        fluid::tesselate(self.tables, shade, &pad, water, &mut out, [x, y, z]);
                    }
                    if !state.model {
                        continue;
                    }
                    let world = BlockPos::new(center.x * 16 + x, base_y + y, center.z * 16 + z);
                    if catalog
                        .models_at(BlockStateId(id), world, &mut models)
                        .is_err()
                    {
                        continue;
                    }
                    // ModelBlockRenderer: the first part decides smooth lighting
                    // for all; light-emitting blocks are always lit flat.
                    let Some(first) = models.first() else {
                        continue;
                    };
                    let ao = self.smooth_lighting && state.emission == 0 && first.ambient_occlusion;
                    let origin = match offset(state, world.x, world.z) {
                        Some(o) => [
                            x as f32 + o[0] as f32,
                            y as f32 + o[1] as f32,
                            z as f32 + o[2] as f32,
                        ],
                        None => [x as f32, y as f32, z as f32],
                    };
                    let mut visible = [false; 6];
                    for d in Direction::ALL {
                        let [dx, dy, dz] = d.normal();
                        let neighbor = pad.blocks[pi(x + dx, y + dy, z + dz)];
                        let other = &info[neighbor as usize];
                        // LeavesBlock.skipRendering with opaque leaves.
                        let opaque_leaves = !self.cutout_leaves && state.leaves && other.leaves;
                        visible[d as usize] = !opaque_leaves
                            && self
                                .visibility
                                .should_render_face(
                                    BlockStateId(id),
                                    BlockStateId(neighbor),
                                    d,
                                    true,
                                )
                                .unwrap_or(true);
                    }
                    for model in &models {
                        for face in &model.faces {
                            if face.quad.cull.is_some_and(|d| !visible[d as usize]) {
                                continue;
                            }
                            self.face(
                                &pad,
                                &mut tints,
                                &mut out,
                                [x, y, z],
                                origin,
                                face,
                                ao,
                                state,
                                id,
                                [world.x, world.y, world.z],
                            );
                        }
                    }
                }
            }
        }
        mark_faces(&mut out.solid);
        mark_faces(&mut out.translucent);
        out
    }
    /// `BlockColors` tint source `index`, or `None` for an untinted (-1) layer.
    fn tint(state: &Info, index: i32, tints: &mut Tints, [x, y, z]: [i32; 3]) -> Option<u32> {
        if index < 0 || index >= i32::from(state.tint_count) {
            return None;
        }
        Some(match state.tints[(index as usize).min(1)] {
            Tint::None => return None,
            Tint::Grass | Tint::GrassBlock | Tint::SugarCane => tints.get(Resolver::Grass, x, y, z),
            Tint::TallGrassUpper => tints.get(Resolver::Grass, x, y, z),
            Tint::Foliage => tints.get(Resolver::Foliage, x, y, z),
            Tint::DryFoliage => tints.get(Resolver::Dry, x, y, z),
            Tint::Water => tints.get(Resolver::Water, x, y, z),
            Tint::Constant(c) => c,
            Tint::LilyPad => 0x20_8030,
            Tint::Redstone(p) => redstone_color(p),
            Tint::Stem(age) => stem_color(age),
        })
    }
    #[allow(clippy::too_many_arguments)]
    fn face(
        &self,
        pad: &Padded,
        tints: &mut Tints,
        out: &mut SectionMesh,
        pos: [i32; 3],
        origin: [f32; 3],
        face: &BakedFace,
        ao: bool,
        state: &Info,
        id: u32,
        world: [i32; 3],
    ) {
        let q = &face.quad;
        let tier = state.tier.max(hdr_tier("", q.light_emission));
        let shade_face = q.shade_direction_override.unwrap_or(q.facing);
        let directional = if self.shader_pack_lighting {
            1.0
        } else {
            lighting::cardinal(self.nether_shading, shade_face)
        };
        // Grey level per vertex before tinting, and vanilla light coords.
        let (gray, coords) = if ao {
            let info = &self.tables.info;
            let (brightness, coords) =
                lighting::ambient_occlusion(pad, info, state, pos, &q.positions, q.facing);
            let gray = brightness.map(|b| lighting::scale(lighting::gray(b), directional));
            (gray, coords)
        } else {
            let coords = match q.cull {
                Some(d) => lighting::coords(pad, state, lighting::step(pos, d)),
                None => lighting::flat(pad, state, pos, &q.positions, q.facing),
            };
            ([lighting::gray(directional); 4], [coords; 4])
        };
        let tint = Self::tint(state, q.tint_index, tints, pos);
        let target = if face.translucent {
            &mut out.translucent
        } else {
            &mut out.solid
        };
        use horizon_assets::model::Direction as D;
        let f = match q.facing {
            D::Down => 0,
            D::Up => 1,
            D::North => 2,
            D::South => 3,
            D::West => 4,
            D::East => 5,
        };
        let pick = self.tables.ctm_rule(face.layer, id).and_then(|rule| {
            let block = self.tables.block_of.get(id as usize).copied();
            let connects = |o: [i32; 3]| {
                let n = pad.blocks[pi(pos[0] + o[0], pos[1] + o[1], pos[2] + o[2])];
                match rule.connect {
                    crate::ctm::Connect::State => n == id,
                    _ => n != 0 && self.tables.block_of.get(n as usize).copied() == block,
                }
            };
            rule.pick(f, world, &connects)
        });
        let positions: [[f32; 3]; 4] = std::array::from_fn(|i| {
            let p = q.positions[i];
            [p[0] + origin[0], p[1] + origin[1], p[2] + origin[2]]
        });
        let colors: [u32; 4] = std::array::from_fn(|i| {
            let g = gray[i] as u32;
            let rgb = match tint {
                Some(t) => [16, 8, 0].map(|shift| g * (t >> shift & 255) / 255),
                None => [g; 3],
            };
            emitting(pack_rgb(rgb), tier)
        });
        let lights: [u16; 4] =
            std::array::from_fn(|i| pack_coords(lighting::with_emission(coords[i], q.light_emission)));
        // Opaque leaves (forceOpaque) and quads over opaque texels draw in the solid layer: no
        // alpha cutout (a dirt path's side skips its clear top row). A connected texture's tile
        // keeps the cutout.
        let mut uvs = q.uv;
        if pick.is_none()
            && let Some(&(turns, flip)) = self.tables.natural.get(&face.layer)
        {
            natural_uvs(&mut uvs, turns, flip, world, f);
        }
        let opaque = (face.opaque && !face.translucent || !self.cutout_leaves && state.leaves) && pick.is_none();
        let flag = |layer: u32| if opaque { layer as u16 | OPAQUE_LAYER } else { layer as u16 };
        let drawn = match pick {
            None | Some(crate::ctm::Pick::Tile(_)) => {
                let layer = match pick {
                    Some(crate::ctm::Pick::Tile(t)) => t,
                    _ => face.layer,
                };
                for i in 0..4 {
                    target.push(TerrainVertex::new(positions[i], uvs[i], flag(layer), colors[i], lights[i]));
                }
                [layer; 4]
            }
            Some(crate::ctm::Pick::Quarters(layers)) => {
                let mid = [0, 1].map(|k| (0..4).map(|i| uvs[i][k]).sum::<f32>() / 4.0);
                for (a, b) in [(0.0, 0.0), (0.5, 0.0), (0.0, 0.5), (0.5, 0.5)] {
                    let corners = [(a, b), (a + 0.5, b), (a + 0.5, b + 0.5), (a, b + 0.5)];
                    let uv = corners.map(|(s, t)| bilerp_f(&uvs, s, t));
                    let centre = [0, 1].map(|k| uv.iter().map(|v| v[k]).sum::<f32>() / 4.0);
                    let quarter = usize::from(centre[1] >= mid[1]) * 2 + usize::from(centre[0] >= mid[0]);
                    let layer = layers[quarter];
                    for (k, &(s, t)) in corners.iter().enumerate() {
                        target.push(TerrainVertex::new(
                            bilerp_f(&positions, s, t),
                            uv[k],
                            flag(layer),
                            bilerp_bytes(&colors, s, t),
                            bilerp_bytes(&lights.map(u32::from), s, t) as u16,
                        ));
                    }
                }
                layers
            }
        };
        if q.cull.is_some() && !self.tables.ctm.overlays.is_empty() {
            self.overlays(pad, tints, out, pos, &positions, &gray, &lights, f, face.layer, id, tier);
        }
        let target = if face.translucent { &mut out.translucent } else { &mut out.solid };
        // OptiFine emissive textures: the `_e` sprite again over the face, at full brightness.
        let n = NORMAL_NUDGE[f];
        let rgb = match tint {
            Some(t) => [16, 8, 0].map(|shift| t >> shift & 255),
            None => [255; 3],
        };
        if drawn.iter().all(|l| *l == drawn[0]) {
            let Some(&e) = self.tables.emissive.get(drawn[0] as usize) else { return };
            if e == u16::MAX {
                return;
            }
            for i in 0..4 {
                let p = positions[i];
                target.push(TerrainVertex::new(
                    [p[0] + n[0], p[1] + n[1], p[2] + n[2]],
                    uvs[i],
                    e,
                    emitting(pack_rgb(rgb), tier),
                    pack_coords(lighting::with_emission(coords[i], 15)),
                ));
            }
        }
    }
}
/// A model face direction's index (down, up, north, south, west, east).
fn face_index(d: horizon_assets::model::Direction) -> usize {
    use horizon_assets::model::Direction as D;
    match d {
        D::Down => 0,
        D::Up => 1,
        D::North => 2,
        D::South => 3,
        D::West => 4,
        D::East => 5,
    }
}

struct OverlayView<'a> {
    at: &'a dyn Fn([i32; 3]) -> u32,
    applies: &'a dyn Fn(u32) -> bool,
    same: &'a dyn Fn(u32) -> bool,
    opaque: &'a dyn Fn(u32) -> bool,
    dirs: [[i32; 3]; 4],
    normal: [i32; 3],
}

impl OverlayView<'_> {
    fn open(&self, o: [i32; 3]) -> bool {
        let n = self.normal;
        !(self.opaque)((self.at)([o[0] + n[0], o[1] + n[1], o[2] + n[2]]))
    }
}

impl crate::ctm::OverlaySides for OverlayView<'_> {
    fn applies(&self, i: usize) -> bool {
        self.open(self.dirs[i]) && (self.applies)((self.at)(self.dirs[i]))
    }
    fn same(&self, i: usize) -> bool {
        self.open(self.dirs[i]) && (self.same)((self.at)(self.dirs[i]))
    }
    fn corner(&self, i: usize, j: usize) -> bool {
        let (a, b) = (self.dirs[i], self.dirs[j]);
        let o = [a[0] + b[0], a[1] + b[1], a[2] + b[2]];
        (self.applies)((self.at)(o)) && self.open(o)
    }
}

impl Mesher<'_> {
    /// OptiFine `overlay` rules: the tiles over face `f` of the block at `pos`, from the full
    /// blocks beside it that the rules connect to, nudged off the face like emissive layers.
    #[allow(clippy::too_many_arguments)]
    fn overlays(
        &self,
        pad: &Padded,
        tints: &mut Tints,
        out: &mut SectionMesh,
        pos: [i32; 3],
        positions: &[[f32; 3]; 4],
        gray: &[i32; 4],
        lights: &[u16; 4],
        f: usize,
        layer: u32,
        id: u32,
        tier: u8,
    ) {
        let t = self.tables;
        let rules = &t.ctm.overlays;
        let by_state = t.overlay_state.get(id as usize).map_or(&[][..], Vec::as_slice);
        let by_tile = t.ctm.overlays_by_tile.get(&layer).map_or(&[][..], Vec::as_slice);
        if by_state.is_empty() && by_tile.is_empty() {
            return;
        }
        let (right, down) = crate::ctm::AXES[f];
        let neg = |v: [i32; 3]| v.map(|c| -c);
        let at = |o: [i32; 3]| pad.blocks[pi(pos[0] + o[0], pos[1] + o[1], pos[2] + o[2])];
        let info = &t.info;
        let face_layer = |n: u32| t.face_layers.get(n as usize).map_or(u32::MAX, |l| l[f]);
        let mut done = Vec::new();
        for ri in by_tile.iter().copied().chain(by_state.iter().map(|&i| usize::from(i))) {
            if done.contains(&ri) {
                continue;
            }
            done.push(ri);
            let rule = &rules[ri];
            if rule.faces & (1 << f) == 0 {
                continue;
            }
            let applies = |n: u32| {
                if n == 0 || !info[n as usize].full {
                    return false;
                }
                if let Some(Some(set)) = t.overlay_connect.get(ri)
                    && !set.get(n as usize).copied().unwrap_or(false)
                {
                    return false;
                }
                if !rule.connect_tiles.is_empty() && !rule.connect_tiles.contains(&face_layer(n)) {
                    return false;
                }
                !match rule.connect {
                    crate::ctm::Connect::State => n == id,
                    crate::ctm::Connect::Tile => face_layer(n) == layer,
                    crate::ctm::Connect::Block => t.block_of.get(n as usize) == t.block_of.get(id as usize),
                }
            };
            let same = |n: u32| {
                n != 0
                    && (rule.tile_layers.contains(&face_layer(n))
                        || t.overlay_state.get(n as usize).is_some_and(|v| v.contains(&(ri as u16))))
            };
            let opaque = |n: u32| n != 0 && info[n as usize].solid;
            let view = OverlayView {
                at: &at,
                applies: &applies,
                same: &same,
                opaque: &opaque,
                dirs: [neg(right), down, right, neg(down)],
                normal: crate::ctm::NORMALS[f],
            };
            let picked = crate::ctm::overlay_tiles(&view);
            if picked.is_empty() {
                continue;
            }
            let tint = if rule.tint_index >= 0 {
                match rule.tint_block.as_deref().map(|b| b.strip_prefix("minecraft:").unwrap_or(b)) {
                    Some(
                        "grass_block" | "short_grass" | "tall_grass" | "fern" | "large_fern" | "sugar_cane",
                    ) => Some(tints.get(Resolver::Grass, pos[0], pos[1], pos[2])),
                    Some(b) if b.ends_with("leaves") || b == "vine" => {
                        Some(tints.get(Resolver::Foliage, pos[0], pos[1], pos[2]))
                    }
                    Some("water") => Some(tints.get(Resolver::Water, pos[0], pos[1], pos[2])),
                    _ => None,
                }
            } else {
                None
            };
            let colors: [u32; 4] = std::array::from_fn(|i| {
                let g = gray[i] as u32;
                let rgb = match tint {
                    Some(c) => [16, 8, 0].map(|shift| g * (c >> shift & 255) / 255),
                    None => [g; 3],
                };
                emitting(pack_rgb(rgb), tier)
            });
            let n = NORMAL_NUDGE[f].map(|c| c * 0.5);
            let uvs = face_uvs(positions, f);
            // A pack's gbuffers_water writes every buffer for every texel of the quad, the clear
            // ones too: an overlay there would repaint the whole face below it as translucent.
            let target = if rule.translucent && !self.shader_pack { &mut out.translucent } else { &mut out.solid };
            for tile in picked {
                let Some(&sprite) = rule.tiles.get(tile) else { continue };
                if sprite == crate::ctm::SKIP {
                    continue;
                }
                for i in 0..4 {
                    let p = positions[i];
                    target.push(TerrainVertex::new(
                        [p[0] + n[0], p[1] + n[1], p[2] + n[2]],
                        uvs[i],
                        sprite as u16,
                        colors[i],
                        lights[i],
                    ));
                }
            }
        }
    }
}

/// UVs for a full face's corners from where they sit on the face, so that a tile laid over it
/// keeps the face's texture axes (`AXES`) whatever the model's own UVs are.
fn face_uvs(positions: &[[f32; 3]; 4], f: usize) -> [[f32; 2]; 4] {
    let (right, down) = crate::ctm::AXES[f];
    let dot = |p: [f32; 3], a: [i32; 3]| p[0] * a[0] as f32 + p[1] * a[1] as f32 + p[2] * a[2] as f32;
    let us = positions.map(|p| dot(p, right));
    let vs = positions.map(|p| dot(p, down));
    let (u0, v0) = (us.iter().copied().fold(f32::MAX, f32::min), vs.iter().copied().fold(f32::MAX, f32::min));
    std::array::from_fn(|i| [(us[i] - u0).clamp(0.0, 1.0), (vs[i] - v0).clamp(0.0, 1.0)])
}

/// OptiFine natural textures: a full face's UVs turned by a quarter (or half) turn and flipped,
/// chosen by the block's position and the face.
fn natural_uvs(uvs: &mut [[f32; 2]; 4], turns: u8, flip: bool, world: [i32; 3], f: usize) {
    let full = |k: usize| {
        let lo = uvs.iter().map(|v| v[k]).fold(f32::MAX, f32::min);
        let hi = uvs.iter().map(|v| v[k]).fold(f32::MIN, f32::max);
        lo <= 0.001 && hi >= 0.999
    };
    if !full(0) || !full(1) {
        return;
    }
    let mut h = (world[0] as u32).wrapping_mul(0x9E37_79B1)
        ^ (world[1] as u32).wrapping_mul(0x85EB_CA77)
        ^ (world[2] as u32).wrapping_mul(0xC2B2_AE3D)
        ^ (f as u32).wrapping_mul(0x27D4_EB2F);
    h ^= h >> 16;
    h = h.wrapping_mul(0x7FEB_352D);
    h ^= h >> 15;
    let turn = match turns {
        4 => h & 3,
        2 => (h & 1) * 2,
        _ => 0,
    };
    let mirror = flip && h & 4 != 0;
    for uv in uvs.iter_mut() {
        let (mut u, mut v) = (uv[0], uv[1]);
        if mirror {
            u = 1.0 - u;
        }
        for _ in 0..turn {
            (u, v) = (1.0 - v, u);
        }
        *uv = [u, v];
    }
}
const NORMAL_NUDGE: [[f32; 3]; 6] = [
    [0.0, -0.002, 0.0],
    [0.0, 0.002, 0.0],
    [0.0, 0.0, -0.002],
    [0.0, 0.0, 0.002],
    [-0.002, 0.0, 0.0],
    [0.002, 0.0, 0.0],
];
/// The point at (`s`, `t`) of a quad whose corners run 0 (0, 0), 1 (1, 0), 2 (1, 1), 3 (0, 1).
fn bilerp_f<const N: usize>(c: &[[f32; N]; 4], s: f32, t: f32) -> [f32; N] {
    std::array::from_fn(|k| {
        let top = c[0][k] + (c[1][k] - c[0][k]) * s;
        let bottom = c[3][k] + (c[2][k] - c[3][k]) * s;
        top + (bottom - top) * t
    })
}
/// `bilerp_f` over each byte of packed values (colours, light).
fn bilerp_bytes(c: &[u32; 4], s: f32, t: f32) -> u32 {
    (0..4).fold(0, |out, b| {
        let byte = |v: u32| (v >> (b * 8) & 255) as f32;
        let v = bilerp_f(&[[byte(c[0])], [byte(c[1])], [byte(c[2])], [byte(c[3])]], s, t)[0];
        out | (v.round().clamp(0.0, 255.0) as u32) << (b * 8)
    })
}
/// Snapshot of the 3x3 chunk neighbourhood used by a worker job.
pub type Region = [[Option<Arc<Chunk>>; 3]; 3];
pub fn borrow(region: &Region) -> [[Option<&Chunk>; 3]; 3] {
    std::array::from_fn(|z| std::array::from_fn(|x| region[z][x].as_deref()))
}
