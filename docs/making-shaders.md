# Making shaders for Pojarush

The game takes two formats in the `shaderpacks/` folder:

| Format | File | State |
|---|---|---|
| Horizon | `.hshader` (WGSL) | Checked before it runs; the recommended format |
| OptiFine/Iris | `.zip` or a folder with `shaders/` | Starling 0.7.8's translator with fixes; heavy packs may have visual glitches |

`shaders.properties` directives honoured besides programs and buffers include `clouds=off` (no game clouds),
`sun`, `moon` and `stars` (`false` leaves that part of the vanilla sky out), and `shadowNearPlane`/`shadowFarPlane`
taken as Iris takes them (unset: -100.05 and 156). The shadow pass clamps depth where the GPU allows it, so terrain
between the light and the shadow camera still casts. End portals and gateways go to the pack's `gbuffers_block`
with `end_portal.png` and their `blockEntityId`.

To check an OptiFine/Iris pack on a PC (translation and pipeline creation; it doesn't show the image), put the
`.zip` files in a folder and run, inside `horizon/`:

```
HORIZON_TEST_SHADER_PACKS=/path/to/packs cargo test -p horizon-shaders --release --test real_packs -- --ignored --nocapture
HORIZON_TEST_SHADER_PACKS=/path/to/packs cargo test -p horizon-client-render --release --lib real_packs_build -- --ignored --nocapture
```

The second needs a Vulkan GPU (Mesa's lavapipe works) and uses a phone's limit of 26 varyings; `ONLY=name` tests only
the packs with that name. `HORIZON_SHADER_DUMP=folder` writes the GLSL that goes to naga.

## 1. Tool

```sh
cd Pojarush_Test3/horizon
cargo install --path crates/horizon-shader-api
```

## 2. Create, check and pack

```sh
horizon-shader new my_pack --template post
horizon-shader check my_pack
horizon-shader pack my_pack
```

The templates are `post`, `sky` and `material`. `check` shows each stage with its cost, or each error with file, line
and column. `pack` makes `my_pack-0.1.0.hshader`.

A pack is a folder with `horizon-shaders.toml` and WGSL files:

```toml
schema = 1
id = "my_pack"
name = "My Pack"
version = "0.1.0"
api = "0.1"

[[post]]
file = "post.wgsl"

[[options]]
id = "saturation"
name = "Saturation"
type = "float"
default = 1.15
min = 0.0
max = 2.0
```

## 3. Stages

Each stage is a function your file defines. Horizon still does the culling and the world's mesh; the pack changes how
it looks.

| Stage | Function | What it does |
|---|---|---|
| `[sky]` | `fn sky(input: SkyInput) -> vec4<f32>` | The Overworld sky's color in each direction; sun, moon, stars and clouds go on top |
| `[material]` | `fn material(input: MaterialInput) -> Surface` | The lit color of each point of the blocks, before the fog |
| `[[post]]` | `fn post(input: PostInput) -> vec4<f32>` | A full-screen pass over the world's image (up to 8, in order), under the hand and the HUD |

Every stage reads `frame`: the camera's matrices and position, the sun's and the moon's direction, the time of day,
the sky and fog colors, rain and the dimension. `post` passes also read `scene_color`, `scene_depth`, `previous` and
the functions `depth_at(uv)` and `view_position(uv, depth)`.

Each option of the manifest becomes a WGSL `override` with the same name:

```wgsl
override saturation: f32 = 1.15;
```

Rules `check` enforces: the files declare no `@group`/`@binding`, no entry points and no names starting with
`horizon_`. The limit is 20,000 expressions and 64 texture reads per stage.

## 4. Install and turn on

1. Copy the pack's folder or the `.hshader` to `Pojarush_Test3/horizon/game-26.4.1/shaderpacks/`, or use Packs > Shaders >
   Import file.
2. Leave "Load shaders at startup" on in the launcher.
3. In the game: Options > Horizon Settings > Shader Packs. One pack runs at a time; tapping it again turns it off.
4. OptiFine/Iris packs: with the pack chosen, the "Shader Options..." button at the top of the list opens the pack's
   own screens, profiles and sliders (`shaders.properties` and `lang/`). The values are kept in
   `shaderpacks/<pack>.txt`, as in Iris, and the pack recompiles when you leave the page with changes.

While the pack runs, the game rereads its files twice a second: on save, it is checked and reloaded. If the new
version fails, the chat shows where and the last good version keeps drawing.

Full guide and example (`golden_hour`): `horizon/docs/shaders.md` and `horizon/crates/horizon-shader-api/packs/`.

