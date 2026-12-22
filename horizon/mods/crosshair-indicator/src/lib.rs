//! Crosshair Indicator: four corners around the crosshair while it is on another player.
use mod_api::{CameraType, ClientHost, CrosshairTarget, EntityRef, GuiLayerPostEvent, Hooks};

/// The corners' pixels from the crosshair's middle one.
const PIXELS: [[f32; 2]; 12] = [
    [-3.0, -3.0],
    [-2.0, -3.0],
    [2.0, -3.0],
    [3.0, -3.0],
    [-3.0, -2.0],
    [3.0, -2.0],
    [-3.0, 2.0],
    [3.0, 2.0],
    [-3.0, 3.0],
    [-2.0, 3.0],
    [2.0, 3.0],
    [3.0, 3.0],
];
const WHITE: u32 = 0xFFFF_FFFF;

#[derive(Default)]
pub struct CrosshairIndicator;

fn on_player(host: &dyn ClientHost) -> bool {
    let Some(CrosshairTarget::Entity { entity, .. }) = host.crosshair_target() else {
        return false;
    };
    is_player(host, entity)
}
fn is_player(host: &dyn ClientHost, entity: EntityRef) -> bool {
    entity.kind(host).is_some_and(|kind| kind.id(host) == "minecraft:player")
}

#[mod_api::horizon_mod]
impl Hooks for CrosshairIndicator {
    fn gui_layer_post(&self, host: &dyn ClientHost, event: &mut GuiLayerPostEvent<'_>) {
        if event.layer != "minecraft:crosshair"
            || host.camera_type() != CameraType::FirstPerson
            || !on_player(host)
        {
            return;
        }
        // The crosshair's 15 px sprite is centred on the screen, its middle pixel at 7.
        let [x, y] = event.draw.size().map(|side| ((side - 15.0) / 2.0).floor() + 7.0);
        for [dx, dy] in PIXELS {
            event.draw.fill([x + dx, y + dy, 1.0, 1.0], WHITE);
        }
    }
}
