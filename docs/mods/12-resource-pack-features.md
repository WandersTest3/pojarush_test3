# 12. Resource pack features

The game reads these OptiFine, FabricSkyboxes and Entity Model Features formats from ordinary resource packs. They need no mod.

## Sky

Custom sky: the engine reads `assets/minecraft/optifine/sky/world0/skyN.properties` (and `mcpatcher/sky`, and
`world1` for the End) and FabricSkyboxes' `square-textured` skies in `assets/fabricskyboxes/sky/*.json`, with fading
by time of day, rotation with the sun, weather and OptiFine's blend modes. Shader packs that draw their own sky win.

## Textures and mobs

- **Emissive textures:** with `optifine/emissive.properties` (`suffix.emissive=_e`), `textures/block/<name>_e.png` is
  drawn over the block at full brightness; mobs already used `<texture>_e`.
- **Connected Textures** (`optifine/ctm/**/*.properties`): the `ctm` (47 tiles), `ctm_compact`, `horizontal`,
  `vertical`, `top`, `random`, `repeat` and `fixed` methods, with `matchTiles`/`matchBlocks`, `connect`, `faces`,
  `heights`, `weights`, `symmetry` and `innerSeams`. The `overlay*`, `horizontal+vertical` and `vertical+horizontal`
  methods and rules limited by `biomes` are left out.
- **Natural Textures** (`optifine/natural.properties`): rotation and mirroring per block.
- **Random Entities** (`optifine/random/entity/...`): `<texture>2.png`, `3`... per mob, with the `textures`/`skins`,
  `weights`, `name`/`names`, `heights`, `baby`, `health` (also in `%`), `biomes`, `blocks`, `weather`, `dayTime` and
  `moonPhase` rules (rules with other tests, such as `professions` or `nbt`, are skipped).
- **Custom Entity Models** (`optifine/cem/*.jem`): reloaded with the resource packs, without a restart, and for baby
  models too (`zombie_baby.jem`), as Fresh Animations uses them.
- **Player models** (`player.jem`, `player_slim.jem`): the player's own model and other players', as Fresh Animations:
  Player Extension ships them; also drawn by the first-person body.

## Entity models

Resource packs with `assets/minecraft/optifine/cem/<entity>.jem` (and `.jpm`) replace or add parts of
the mobs' models and animate them with expressions (`cem_animation.txt`: functions, `var.*`, `this`/`part`/ids,
`limb_swing`, `head_pitch`, `health`, `is_on_ground`...). The jem's textures must be in `textures/entity/`.
`var.*` and `varb.*` belong to the mob and are shared by all its models (body and layers: wool, saddle, armour,
charged creeper), as in OptiFine; `global_var.*` and `global_varb.*` are shared by every mob. `frame_time`,
`frame_counter`, `day_time`, `day_count`, `dimension`, `player_pos_*`, `player_rot_*` and `rule_index` (the Random
Entities rule that matched) come from the real frame. Entity Model Features' variables work too: `is_climbing`, `is_crawling`, `is_gliding`,
`is_swimming`, `is_jumping`, `is_blocking`, `is_using_item`, `is_right_handed`, `is_holding_item_right`/`left`,
`is_swinging_right_arm`/`left_arm` (the arm of the hand in use, as EMF reads it), `is_player_first_person`,
`is_player_third_person(_reversed)`, `distance`, `move_forward`, `move_strafing`, `is_paused`, `is_in_gui`,
`is_first_person_hand`, `is_in_hand`, `fluid_depth`, `fluid_depth_up`, `fluid_depth_down`, `height_above_ground`
(measured only for mobs whose model reads them) and `frame_count`; `rot_x` and `rot_y` are radians, and `pos_x`,
`pos_y` and `pos_z` follow the frame, as in EMF. `nbt()` reads the held items, `Inventory` (the off-hand slot),
`RootVehicle.Entity.id` (a boat, a minecart or a mob ridden), sleeping and `abilities.flying`. The inventory's
player and the first-person hand keep variables of their own, starting as a copy of the world's, and the hand is
drawn through the player model's arm, so Fresh Animations' first-person animations (`fp_*`) play and Detailed
Animations keeps the vanilla arm, as in EMF. Its functions: `wrapdeg`, `wraprad`, `degdiff`, `raddiff`, `randomb`,
`catmullrom`, `hermite`, `quadbezier`, `cubicbezier`, `keyframe`, `keyframeloop` and the easings
(`easein<curve>`, `easeout<curve>`, `easeinout<curve>` with `quad`, `cubic`, `quart`, `quint`, `sine`, `expo`,
`circ`, `back`, `elastic`, `bounce`; called as `easeinoutcubic(t, from, to)`). Layer models take OptiFine's names (`creeper_charge`,
`sheep_wool`, `puffer_fish_*`, `tropical_fish_a/b`...).
