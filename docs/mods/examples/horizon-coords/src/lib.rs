use mod_api::{
    ClientHost, ClientTickPostEvent, GuiLayerPostEvent, Hooks, KeyRegistration, Registrar,
    RegistrationContext, SettingSpec,
};

const ID: &str = "example_coords";
const WHITE: u32 = 0xFFFF_FFFF;

#[derive(Default)]
pub struct Coords;

#[mod_api::horizon_mod]
impl Hooks for Coords {
    fn register(&self, registrar: &mut dyn Registrar, _: &RegistrationContext) {
        let shown = SettingSpec::toggle("shown", "example_coords.shown", true);
        if let Err(e) = registrar.register_setting(shown) {
            panic!("the setting was refused: {e:?}");
        }
        let mut key = KeyRegistration::new("toggle", "key.keyboard.k");
        key.label = "example_coords.key.toggle".into();
        registrar.register_key_mapping(key);
    }

    fn client_tick_post(&self, host: &mut dyn ClientHost, _: &mut ClientTickPostEvent) {
        while host.consume_click(ID, "toggle") {
            let shown = host.setting_bool("shown").unwrap_or(true);
            host.set_setting(ID, "shown", if shown { "false" } else { "true" });
        }
    }

    fn gui_layer_post(&self, host: &dyn ClientHost, event: &mut GuiLayerPostEvent<'_>) {
        if event.layer != "minecraft:hotbar" || !host.setting_bool("shown").unwrap_or(true) {
            return;
        }
        let Some(player) = host.local_player() else { return };
        let entity = player.entity();
        let (Some(eye), Some(height)) = (entity.eye_position(host), entity.eye_height(host)) else { return };
        let [x, y, z] = [eye[0], eye[1] - height, eye[2]].map(|v| v.floor() as i64);
        event.draw.text(&format!("{x} {y} {z}"), [4.0, 4.0], WHITE, true);
    }
}
