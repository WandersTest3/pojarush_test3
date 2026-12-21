//! Server mods of Pojarush's runtime (api 0.1 capabilities `players`, `world` and
//! `server-commands`) no longer run: since Pojarush took Horizon 0.2's mod host, server-side
//! mods are 0.2 mods (Vein Miner and the others), which the engine runs. Client mods still
//! read empty server views, and a server output is logged and dropped.
#[cfg(feature = "mods")]
use super::Game;

#[cfg(feature = "mods")]
impl Game<'_> {
    pub(in crate::game) fn mod_mobs(&mut self) -> std::sync::Arc<[horizon_mods::ServerEntity]> {
        std::sync::Arc::from([])
    }
    pub(in crate::game) fn mod_carried(&mut self) -> std::sync::Arc<[horizon_mods::Carried]> {
        std::sync::Arc::from([])
    }
    pub(in crate::game) fn mod_stack_sizes(
        &mut self,
    ) -> std::sync::Arc<std::collections::HashMap<String, u32>> {
        Default::default()
    }
    pub(in crate::game) fn route_server_output(&mut self, output: horizon_mods::Output) {
        log::debug!("Horizon: a server output of a 0.1 mod was dropped: {output:?}");
    }
}
