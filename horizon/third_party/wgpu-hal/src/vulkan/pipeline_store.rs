//! Pojarush: the pipelines the driver compiled, kept on disk from one run to the next.
//!
//! A phone's driver compiles every pipeline again at each start (and every program of a shader pack
//! each time it loads) unless the app hands it back its `VkPipelineCache`. Pipelines created without
//! a cache of their own go through this one. Off until [`keep_in`] names a folder.

use alloc::{format, string::String, sync::Arc, vec::Vec};
use ash::vk;
use core::hash::Hasher as _;
use core::sync::atomic::{AtomicUsize, Ordering};
use std::{
    fs,
    hash::DefaultHasher,
    path::PathBuf,
    sync::OnceLock,
    time::Duration,
};

const MAGIC: &[u8; 8] = b"PJPIPES1";
/// Past this the driver starts over: packs tried once would stay in it for good.
const LIMIT: usize = 96 << 20;

static FOLDER: OnceLock<PathBuf> = OnceLock::new();

/// Keeps the compiled pipelines of the devices opened from now on in `folder`.
pub fn keep_in(folder: PathBuf) {
    let _ = FOLDER.set(folder);
}

pub(super) struct PipelineStore {
    pub raw: vk::PipelineCache,
    path: PathBuf,
    /// Where the last run's file is until this run has worked with it for a while.
    trying: PathBuf,
    /// How much of the driver's data the file holds.
    saved: AtomicUsize,
}

fn checksum(data: &[u8]) -> [u8; 8] {
    let mut hasher = DefaultHasher::new();
    hasher.write(data);
    hasher.finish().to_le_bytes()
}

impl PipelineStore {
    /// The store of this driver and GPU, or `None` when it is off or the driver has no cache. The
    /// file goes by another name until the first [`Self::save`]: one that makes the driver crash is
    /// not read twice.
    pub fn open(device: &ash::Device, properties: &vk::PhysicalDeviceProperties) -> Option<Self> {
        let folder = FOLDER.get()?;
        fs::create_dir_all(folder).ok()?;
        let mut name = String::new();
        for byte in properties.pipeline_cache_uuid {
            name.push_str(&format!("{byte:02x}"));
        }
        let name = format!(
            "{:x}-{:x}-{:x}-{name}.bin",
            properties.vendor_id, properties.device_id, properties.driver_version
        );
        // Another driver's, or one the last run ended with before it had worked for a while.
        for old in fs::read_dir(folder).into_iter().flatten().flatten() {
            if old.file_name().to_str() != Some(name.as_str()) {
                let _ = fs::remove_file(old.path());
            }
        }
        let path = folder.join(name);
        let trying = path.with_extension("trying");
        let _ = fs::rename(&path, &trying);
        let file = fs::read(&trying).unwrap_or_default();
        let data = file
            .strip_prefix(MAGIC.as_slice())
            .and_then(|rest| rest.split_at_checked(8))
            .filter(|(sum, data)| data.len() <= LIMIT && *sum == checksum(data))
            .map_or(&[][..], |(_, data)| data);
        let create = |data: &[u8]| {
            let info = vk::PipelineCacheCreateInfo::default().initial_data(data);
            unsafe { device.create_pipeline_cache(&info, None) }
        };
        let (raw, kept) = match create(data) {
            Ok(raw) => (raw, data.len()),
            Err(_) => (create(&[]).ok()?, 0),
        };
        log::info!("Compiled pipelines kept from the last run: {} KB", kept / 1024);
        Some(Self {
            raw,
            path,
            trying,
            saved: AtomicUsize::new(kept),
        })
    }

    /// Writes what the driver holds now, when that changed since the last time.
    fn save(&self, device: &ash::Device) {
        let mut size = 0;
        // Asks for the size alone.
        let asked = unsafe {
            (device.fp_v1_0().get_pipeline_cache_data)(device.handle(), self.raw, &mut size, core::ptr::null_mut())
        };
        if asked != vk::Result::SUCCESS || size == 0 || size > LIMIT {
            return;
        }
        if size == self.saved.load(Ordering::Relaxed) {
            let _ = fs::rename(&self.trying, &self.path);
            return;
        }
        let Ok(data) = (unsafe { device.get_pipeline_cache_data(self.raw) }) else {
            return;
        };
        let mut file = Vec::with_capacity(data.len() + 16);
        file.extend_from_slice(MAGIC);
        file.extend_from_slice(&checksum(&data));
        file.extend_from_slice(&data);
        let part = self.path.with_extension("part");
        if fs::write(&part, &file).and_then(|()| fs::rename(&part, &self.path)).is_ok() {
            let _ = fs::remove_file(&self.trying);
            self.saved.store(data.len(), Ordering::Relaxed);
            log::info!("Compiled pipelines saved: {} KB", data.len() / 1024);
        }
    }
}

/// Saves the store of `shared` now and then, from a thread that ends with the device.
pub(super) fn keep_saving(shared: &Arc<super::DeviceShared>) {
    if shared.pipelines.is_none() {
        return;
    }
    let device = Arc::downgrade(shared);
    let _ = std::thread::Builder::new()
        .name("pipeline-store".into())
        .spawn(move || {
            let mut wait = 10;
            loop {
                std::thread::sleep(Duration::from_secs(wait));
                let Some(shared) = device.upgrade() else {
                    return;
                };
                if let Some(pipelines) = &shared.pipelines {
                    pipelines.save(&shared.raw);
                }
                wait = (wait * 2).min(60);
            }
        });
}
