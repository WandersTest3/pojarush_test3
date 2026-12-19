//! PR GGTU's frame generation: frames shown between two real ones, so that the screen
//! gets a new picture more often than the world is drawn.
//!
//! The real frame is drawn into a texture of its own (`real`) and goes to the GPU before
//! any swapchain image is asked for. The world alone, as it was shown under the hand and
//! the HUD, is copied aside (`world`), with its depth (Horizon's own, or a shader pack's
//! `depthtex0`, which holds the pack's terrain and hand), both kept for two real frames.
//! A generated frame looks from a camera between the previous real frame's and this
//! one's: each pixel finds, through this frame's depth, the point of this frame's world
//! that lands there, or, through the previous frame's depth, the previous frame's view of
//! that point where this frame does not see it (`frame_interp.wgsl`). What was drawn over
//! the world, and the arms, stay as the real frame drew them. Then the real frame is shown.
//!
//! What moves by itself (mobs, clouds, glass, particles) is found by matching 16-pixel
//! blocks of this frame's world in the previous one, with the camera's move taken out
//! (`fs_motion`), and carried along to the generated frame's time.

use glam::{DMat4, DVec3, Mat4};
use std::collections::VecDeque;
use std::time::{Duration, Instant};

/// The most pictures shown per real frame.
pub const MAX_FRAMES: u32 = 6;
/// Generated frames' uniform slots: one per generated frame.
const SLOTS: usize = (MAX_FRAMES - 1) as usize;
/// Past this much camera travel or turn between two real frames, the two are not
/// blended (a teleport, a respawn, a cut).
const MAX_TRAVEL: f64 = 16.0;
const MAX_TURN_COS: f32 = 0.5;
/// Closer than this to the camera, in blocks, is the arms or a held item: kept as drawn.
const ARM_DISTANCE: f32 = 1.0;
/// Pixels per block of the motion texture.
const BLOCK: u32 = 16;
/// Move (xy, in 2-pixel steps around 0.5) and the moving thing's depth (z, from the sky):
/// half floats, which every Vulkan device draws to.
const MOTION_FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Rgba16Float;
const DEPTH_FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::R32Float;
const RAISE: f32 = 1.06;
const LOWER: f32 = 1.03;
const FIRST_COST: f32 = 0.10;
const EACH_COST: f32 = 0.03;
const SETTLE: u32 = 2;
const TRIAL: u32 = 10;
const GAP_MEMORY: Duration = Duration::from_secs(60);
const SWAPCHAIN_HOLD: Duration = Duration::from_secs(2);
const LIMIT_HOLD: Duration = Duration::from_secs(45);
const PROBE_FIRST: Duration = Duration::from_secs(3);
const PROBE_LAST: Duration = Duration::from_secs(48);

/// How many pictures each real frame gives the display.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Mode {
    Off,
    /// As many as keep the display busy: the frame time over the refresh time.
    Auto,
    /// This many, 2 to 6.
    Fixed(u32),
}

impl Mode {
    /// `0` is automatic, `1` off, 2 to 6 a fixed count.
    pub fn from_frames(frames: u32) -> Self {
        match frames {
            0 => Self::Auto,
            1 => Self::Off,
            n => Self::Fixed(n.min(MAX_FRAMES)),
        }
    }
}

/// A real frame's camera: its unjittered projection, its rotation with the view bob
/// (camera-relative), and where it was.
#[derive(Clone, Copy, Debug)]
pub struct Camera {
    pub projection: Mat4,
    pub view: Mat4,
    pub position: DVec3,
}

impl Camera {
    fn view_proj(&self) -> DMat4 {
        (self.projection * self.view).as_dmat4()
    }

    /// The camera `t` of the way from `self` to `next`: rotations turn along the shortest arc.
    pub fn between(&self, next: &Camera, t: f32) -> Camera {
        let (sa, ra, ta) = self.view.to_scale_rotation_translation();
        let (sb, rb, tb) = next.view.to_scale_rotation_translation();
        let p = |a: Mat4, b: Mat4| {
            Mat4::from_cols(
                a.x_axis.lerp(b.x_axis, t),
                a.y_axis.lerp(b.y_axis, t),
                a.z_axis.lerp(b.z_axis, t),
                a.w_axis.lerp(b.w_axis, t),
            )
        };
        Camera {
            projection: p(self.projection, next.projection),
            view: Mat4::from_scale_rotation_translation(
                sa.lerp(sb, t),
                ra.slerp(rb, t),
                ta.lerp(tb, t),
            ),
            position: self.position.lerp(next.position, f64::from(t)),
        }
    }

    /// Whether `next` is close enough to blend with.
    fn near(&self, next: &Camera) -> bool {
        let forward = |v: &Mat4| {
            v.inverse()
                .transform_vector3(glam::Vec3::NEG_Z)
                .normalize_or_zero()
        };
        self.position.distance(next.position) < MAX_TRAVEL
            && forward(&self.view).dot(forward(&next.view)) > MAX_TURN_COS
    }
}

/// `p`'s clip space to `to`'s, for camera-relative projections.
fn reprojection(to: &Camera, from: &Camera) -> DMat4 {
    to.view_proj()
        * DMat4::from_translation(from.position - to.position)
        * from.view_proj().inverse()
}

/// `frame_interp.wgsl`'s `Interp`.
#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
struct Uniform {
    to_mid: [[f32; 4]; 4],
    prev_to_mid: [[f32; 4]; 4],
    to_prev: [[f32; 4]; 4],
    params: [f32; 4],
}

impl Uniform {
    fn new(previous: &Camera, current: &Camera, t: f32) -> Self {
        let depth = |distance: f32| {
            let c = current.projection * glam::Vec4::new(0.0, 0.0, -distance, 1.0);
            c.z / c.w
        };
        let (near, far) = (depth(ARM_DISTANCE), depth(1000.0));
        let mid = previous.between(current, t);
        let to_prev = reprojection(previous, current).as_mat4();
        // The camera stood still: a pixel only changes where something moved by itself.
        let still = to_prev.abs_diff_eq(glam::Mat4::IDENTITY, 1e-6);
        Uniform {
            to_mid: reprojection(&mid, current).as_mat4().to_cols_array_2d(),
            prev_to_mid: reprojection(&mid, previous).as_mat4().to_cols_array_2d(),
            to_prev: to_prev.to_cols_array_2d(),
            params: [t, near, if near < far { 1.0 } else { -1.0 }, if still { 1.0 } else { 0.0 }],
        }
    }
}

fn allowed(low: u32, high: u32) -> f32 {
    let first = if low == 1 && high > 1 { FIRST_COST } else { 0.0 };
    first + high.saturating_sub(low.max(2)) as f32 * EACH_COST
}

#[derive(Clone, Copy)]
struct Trial {
    from: u32,
    to: u32,
    base: f32,
    sum: f32,
    frames: u32,
}

struct Pacer {
    count: u32,
    interval: f32,
    reported: f32,
    gaps: VecDeque<(Instant, f32)>,
    generated_at: Option<Instant>,
    hitches: u32,
    trial: Option<Trial>,
    limit: Option<(u32, Instant, f32)>,
    probe_at: Option<Instant>,
    probe_wait: Duration,
    hold: bool,
}

impl Pacer {
    fn new() -> Self {
        Self {
            count: 1,
            interval: 0.0,
            reported: 1.0 / 60.0,
            gaps: VecDeque::new(),
            generated_at: None,
            hitches: 0,
            trial: None,
            limit: None,
            probe_at: None,
            probe_wait: PROBE_FIRST,
            hold: false,
        }
    }

    fn reset(&mut self) {
        self.count = 1;
        self.interval = 0.0;
        self.trial = None;
        self.limit = None;
        self.probe_at = None;
        self.probe_wait = PROBE_FIRST;
    }

    fn period(&self, now: Instant) -> f32 {
        let mut recent: Vec<f32> = self
            .gaps
            .iter()
            .filter(|(at, _)| now.saturating_duration_since(*at) < GAP_MEMORY)
            .map(|&(_, gap)| gap)
            .collect();
        if recent.len() < 3 {
            return self.reported;
        }
        recent.sort_by(f32::total_cmp);
        self.reported.max(recent[recent.len() / 2])
    }

    fn note_gap(&mut self, now: Instant, gap: Duration) {
        let gap = gap.as_secs_f32();
        if !(0.002..0.1).contains(&gap) {
            return;
        }
        if self.gaps.len() >= 32 {
            self.gaps.pop_front();
        }
        self.gaps.push_back((now, gap));
    }

    fn note_interval(&mut self, now: Instant, interval: Duration, most: u32) {
        let t = interval.as_secs_f32().min(0.25);
        if self.interval <= 0.0 {
            self.interval = t;
        } else if t > self.interval * 3.0 && self.hitches < 2 {
            self.hitches += 1;
        } else {
            self.hitches = 0;
            self.interval += (t - self.interval) * 0.25;
        }
        let most = most.max(1);
        if self.hold {
            self.count = most;
            self.trial = None;
            self.limit = None;
            if most > 1 {
                self.generated_at = Some(now);
            }
            return;
        }
        if let Some(mut trial) = self.trial.take() {
            trial.frames += 1;
            if trial.frames > SETTLE {
                trial.sum += t;
            }
            if trial.frames < SETTLE + TRIAL {
                self.trial = Some(trial);
                return;
            }
            self.finish(now, trial);
        } else {
            self.decide(now, most);
        }
        self.count = self.count.clamp(1, most);
        if self.count > 1 {
            self.generated_at = Some(now);
        }
    }

    fn finish(&mut self, now: Instant, trial: Trial) {
        let mean = trial.sum / TRIAL as f32;
        let raise = trial.to > trial.from;
        let (low, high) = (trial.from.min(trial.to), trial.from.max(trial.to));
        let (at_low, at_high) = if raise { (trial.base, mean) } else { (mean, trial.base) };
        if at_high > at_low * (1.0 + allowed(low, high)) {
            if raise && mean > self.period(now) * trial.to as f32 * 1.2 {
                for _ in 0..3 {
                    self.note_gap(now, Duration::from_secs_f32(mean / trial.to as f32));
                }
            }
            self.count = low;
            self.interval = at_low;
            self.limit = Some((high - 1, now + LIMIT_HOLD, at_low));
            self.probe_wait = PROBE_FIRST;
        } else {
            self.count = high;
            self.interval = at_high;
            if !raise {
                self.probe_wait = (self.probe_wait * 4).min(PROBE_LAST);
            }
        }
        self.probe_at = Some(now + self.probe_wait);
    }

    fn decide(&mut self, now: Instant, most: u32) {
        if self.limit.is_some_and(|(_, until, at)| {
            now >= until || (self.interval - at).abs() > at * 0.3
        }) {
            self.limit = None;
        }
        let period = self.period(now);
        let fit = |margin: f32| ((self.interval / (period * margin)).floor() as u32).max(1);
        let cap = self.limit.map_or(most, |(m, _, _)| m.clamp(1, most));
        let up = fit(RAISE).min(cap);
        let start = |from: u32, to: u32, base: f32| Trial {
            from,
            to,
            base,
            sum: 0.0,
            frames: 0,
        };
        if up > self.count {
            self.trial = Some(start(self.count, up, self.interval));
            self.count = up;
        } else if self.count > 1 && self.interval < self.count as f32 * period * LOWER {
            self.count = fit(LOWER).min(self.count - 1);
            self.probe_wait = PROBE_FIRST;
            self.probe_at = Some(now + PROBE_FIRST);
        } else if self.count > 1 {
            match self.probe_at {
                Some(at) if now >= at => {
                    self.trial = Some(start(self.count, self.count - 1, self.interval));
                    self.count -= 1;
                }
                None => self.probe_at = Some(now + self.probe_wait),
                _ => {}
            }
        }
    }

    fn picture_time(&self, now: Instant, index: u32, pictures: u32) -> f32 {
        let even = index as f32 / pictures as f32;
        if self.interval <= 0.0 {
            return even;
        }
        let t = 1.0 - (pictures - index) as f32 * self.period(now) / self.interval;
        t.clamp(even * 0.5, 0.98)
    }
}

struct Pipelines {
    layout: wgpu::BindGroupLayout,
    pipeline: wgpu::RenderPipeline,
    motion_layout: wgpu::BindGroupLayout,
    motion_pipeline: wgpu::RenderPipeline,
    depth_layout: wgpu::BindGroupLayout,
    depth_pipeline: wgpu::RenderPipeline,
    pack_depth_pipeline: wgpu::RenderPipeline,
    sampler: wgpu::Sampler,
    uniforms: [wgpu::Buffer; SLOTS],
    prepare_uniform: wgpu::Buffer,
    blitter: wgpu::util::TextureBlitter,
}

struct Targets {
    size: [u32; 2],
    real: wgpu::Texture,
    real_view: wgpu::TextureView,
    world: [wgpu::Texture; 2],
    world_views: [wgpu::TextureView; 2],
    motion_view: wgpu::TextureView,
}

struct Depths {
    size: [u32; 2],
    views: [wgpu::TextureView; 2],
}

pub struct FrameGen {
    pub mode: Mode,
    /// What every picture is drawn in: the swapchain's format without sRGB.
    format: wgpu::TextureFormat,
    /// Built on first use; `Some(None)` once the device could not build them.
    pipelines: Option<Option<Pipelines>>,
    /// The file that stays behind when the driver stops the game while it builds the
    /// pipelines, and what it holds for this GPU and shader ([`FrameGen::set_marker`]).
    marker: Option<std::path::PathBuf>,
    signature: String,
    targets: Option<Targets>,
    depths: Option<Depths>,
    /// Which of `world` this real frame keeps its world in.
    current: usize,
    /// Whether this frame's world has been kept.
    kept: bool,
    prepared: bool,
    previous: Option<Camera>,
    pacer: Pacer,
    /// The count last reported in the log, and the swapchain images it could not get.
    logged: Option<u32>,
    missed: u32,
    /// The bind groups of the motion pass (one per kept world) and of the generated
    /// frames (per kept world and slot): made once and kept until the textures change,
    /// instead of every frame.
    groups: std::sync::Mutex<Groups>,
}

#[derive(Default)]
struct Groups {
    motion: [Option<wgpu::BindGroup>; 2],
    draw: [[Option<wgpu::BindGroup>; SLOTS]; 2],
}

impl FrameGen {
    pub fn new(format: wgpu::TextureFormat) -> Self {
        Self {
            mode: Mode::Off,
            format,
            pipelines: None,
            marker: None,
            signature: String::new(),
            targets: None,
            depths: None,
            current: 0,
            kept: false,
            prepared: false,
            previous: None,
            pacer: Pacer::new(),
            logged: None,
            missed: 0,
            groups: Default::default(),
        }
    }

    /// Logs the pictures per real frame whenever it changes.
    pub fn note_generated(&mut self, generated: u32) {
        if self.logged != Some(generated) {
            self.logged = Some(generated);
            log::info!(
                "Horizon renderer: frame generation shows {} picture(s) per drawn frame ({:?}, {:.1} Hz, {:.1} ms per drawn frame)",
                generated + 1,
                self.mode,
                1.0 / self.pacer.period(Instant::now()),
                self.pacer.interval * 1000.0
            );
        }
    }

    /// A swapchain image for a generated or real picture was not available.
    pub fn note_missed(&mut self) {
        self.missed += 1;
        if self.missed.is_power_of_two() {
            log::warn!("Horizon renderer: frame generation could not get a swapchain image ({} times)", self.missed);
        }
    }

    pub fn set_mode(&mut self, mode: Mode) {
        if mode != self.mode {
            self.mode = mode;
            self.previous = None;
            self.pacer.reset();
        }
        self.pacer.hold = matches!(mode, Mode::Fixed(_));
        if let Mode::Fixed(n) = mode {
            self.pacer.count = n.clamp(1, MAX_FRAMES);
        }
    }

    pub fn set_refresh(&mut self, hz: f32) {
        if hz.is_finite() && hz >= 20.0 {
            self.pacer.reported = 1.0 / hz;
        }
    }

    pub fn active(&self) -> bool {
        self.mode != Mode::Off
    }

    fn most(&self) -> u32 {
        match self.mode {
            Mode::Off => 1,
            Mode::Auto => MAX_FRAMES,
            Mode::Fixed(n) => n.clamp(1, MAX_FRAMES),
        }
    }

    /// Pictures per real frame now.
    pub fn frames(&self) -> u32 {
        if self.active() {
            self.pacer.count.min(self.most())
        } else {
            1
        }
    }

    pub fn swapchain_latency(&self, now: Instant) -> Option<u32> {
        let recent = self
            .pacer
            .generated_at
            .is_some_and(|at| now.saturating_duration_since(at) < SWAPCHAIN_HOLD);
        (self.active() && (self.frames() > 1 || recent)).then(|| self.most() + 2)
    }

    pub fn note_timing(&mut self, now: Instant, interval: Duration) {
        let most = self.most();
        self.pacer.note_interval(now, interval, most);
    }

    pub fn note_gap(&mut self, now: Instant, gap: Duration) {
        self.pacer.note_gap(now, gap);
    }

    /// Where the pipelines' build leaves a mark until it ends, and the GPU it runs on. Some
    /// drivers stop the whole game inside their shader compiler (Mali r54p1 on fs_interp):
    /// a mark left by the last start for this GPU and this shader keeps frame generation off.
    pub fn set_marker(&mut self, marker: &std::path::Path, gpu: &str) {
        self.marker = Some(marker.to_owned());
        self.signature = build_signature(gpu);
    }

    fn pipelines(&mut self, device: &wgpu::Device) -> Option<&Pipelines> {
        if self.pipelines.is_none() {
            let format = self.format;
            let marker = self.marker.clone();
            let built = match &marker {
                Some(m) if std::fs::read_to_string(m).is_ok_and(|t| t == self.signature) => {
                    log::warn!(
                        "Horizon renderer: frame generation unavailable (the game stopped while the GPU built it last time)"
                    );
                    None
                }
                Some(m) => {
                    let _ = std::fs::write(m, &self.signature);
                    let built = build(device, format);
                    let _ = std::fs::remove_file(m);
                    built
                }
                None => build(device, format),
            };
            self.pipelines = Some(built);
            self.forget_groups();
        }
        self.pipelines.as_ref()?.as_ref()
    }

    /// The texture this real frame is drawn in, `None` where the device has no frame
    /// generation (then the frame goes to the screen as usual).
    pub fn real_target(&mut self, device: &wgpu::Device, size: [u32; 2]) -> Option<wgpu::Texture> {
        self.pipelines(device)?;
        if self.targets.as_ref().is_none_or(|t| t.size != size) {
            let texture = |label| {
                device.create_texture(&wgpu::TextureDescriptor {
                    label: Some(label),
                    size: wgpu::Extent3d {
                        width: size[0],
                        height: size[1],
                        depth_or_array_layers: 1,
                    },
                    mip_level_count: 1,
                    sample_count: 1,
                    dimension: wgpu::TextureDimension::D2,
                    format: self.format,
                    usage: wgpu::TextureUsages::RENDER_ATTACHMENT
                        | wgpu::TextureUsages::TEXTURE_BINDING
                        | wgpu::TextureUsages::COPY_SRC
                        | wgpu::TextureUsages::COPY_DST,
                    view_formats: &[],
                })
            };
            let real = texture("Frame generation: real frame");
            let world = [
                texture("Frame generation: world"),
                texture("Frame generation: world"),
            ];
            let motion = device.create_texture(&wgpu::TextureDescriptor {
                label: Some("Frame generation: motion"),
                size: wgpu::Extent3d {
                    width: size[0].div_ceil(BLOCK).max(1),
                    height: size[1].div_ceil(BLOCK).max(1),
                    depth_or_array_layers: 1,
                },
                mip_level_count: 1,
                sample_count: 1,
                dimension: wgpu::TextureDimension::D2,
                format: MOTION_FORMAT,
                usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::TEXTURE_BINDING,
                view_formats: &[],
            });
            self.forget_groups();
            self.targets = Some(Targets {
                size,
                motion_view: motion.create_view(&Default::default()),
                real_view: real.create_view(&Default::default()),
                world_views: [0, 1].map(|i| world[i].create_view(&Default::default())),
                real,
                world,
            });
            self.previous = None;
        }
        self.targets.as_ref().map(|t| t.real.clone())
    }

    /// Keeps the world as the real frame shows it, before anything is drawn over it.
    pub fn keep_world(&mut self, encoder: &mut wgpu::CommandEncoder) {
        let Some(t) = &self.targets else { return };
        encoder.copy_texture_to_texture(
            t.real.as_image_copy(),
            t.world[self.current].as_image_copy(),
            wgpu::Extent3d {
                width: t.size[0],
                height: t.size[1],
                depth_or_array_layers: 1,
            },
        );
        self.kept = true;
    }

    #[allow(clippy::too_many_arguments)]
    pub fn prepare(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        encoder: &mut wgpu::CommandEncoder,
        size: [u32; 2],
        world_depth: &wgpu::TextureView,
        pack_depth: Option<&wgpu::TextureView>,
        camera: &Camera,
    ) {
        if !self.kept || self.pipelines(device).is_none() {
            return;
        }
        if self.depths.as_ref().is_none_or(|d| d.size != size) {
            let view = |_| {
                device
                    .create_texture(&wgpu::TextureDescriptor {
                        label: Some("Frame generation: depth"),
                        size: wgpu::Extent3d {
                            width: size[0].max(1),
                            height: size[1].max(1),
                            depth_or_array_layers: 1,
                        },
                        mip_level_count: 1,
                        sample_count: 1,
                        dimension: wgpu::TextureDimension::D2,
                        format: DEPTH_FORMAT,
                        usage: wgpu::TextureUsages::RENDER_ATTACHMENT
                            | wgpu::TextureUsages::TEXTURE_BINDING,
                        view_formats: &[],
                    })
                    .create_view(&Default::default())
            };
            self.forget_groups();
            self.depths = Some(Depths {
                size,
                views: [0, 1].map(view),
            });
            self.previous = None;
        }
        let (Some(Some(p)), Some(t), Some(d)) = (&self.pipelines, &self.targets, &self.depths)
        else {
            return;
        };
        let view = |v| wgpu::BindingResource::TextureView(v);
        let group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("Frame generation: depth"),
            layout: &p.depth_layout,
            entries: &[
                wgpu::BindGroupEntry {
                    binding: 8,
                    resource: view(world_depth),
                },
                wgpu::BindGroupEntry {
                    binding: 9,
                    resource: view(pack_depth.unwrap_or(world_depth)),
                },
            ],
        });
        let attachments = [Some(wgpu::RenderPassColorAttachment {
            view: &d.views[self.current],
            resolve_target: None,
            depth_slice: None,
            ops: wgpu::Operations {
                load: wgpu::LoadOp::Clear(wgpu::Color::BLACK),
                store: wgpu::StoreOp::Store,
            },
        })];
        {
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: Some("Frame generation: depth"),
                color_attachments: &attachments,
                ..Default::default()
            });
            pass.set_pipeline(if pack_depth.is_some() {
                &p.pack_depth_pipeline
            } else {
                &p.depth_pipeline
            });
            pass.set_bind_group(0, &group, &[]);
            pass.draw(0..3, 0..1);
        }
        self.prepared = true;
        let Some(previous) = self.previous.filter(|previous| previous.near(camera)) else {
            return;
        };
        let uniform = Uniform::new(&previous, camera, 1.0);
        queue.write_buffer(&p.prepare_uniform, 0, bytemuck::bytes_of(&uniform));
        let mut groups = self.groups.lock().unwrap_or_else(|e| e.into_inner());
        let group = groups.motion[self.current].get_or_insert_with(|| {
            device.create_bind_group(&wgpu::BindGroupDescriptor {
                label: Some("Frame generation: motion"),
                layout: &p.motion_layout,
                entries: &[
                    wgpu::BindGroupEntry {
                        binding: 0,
                        resource: view(&t.world_views[self.current]),
                    },
                    wgpu::BindGroupEntry {
                        binding: 1,
                        resource: view(&t.world_views[1 - self.current]),
                    },
                    wgpu::BindGroupEntry {
                        binding: 3,
                        resource: view(&d.views[self.current]),
                    },
                    wgpu::BindGroupEntry {
                        binding: 4,
                        resource: wgpu::BindingResource::Sampler(&p.sampler),
                    },
                    wgpu::BindGroupEntry {
                        binding: 5,
                        resource: p.prepare_uniform.as_entire_binding(),
                    },
                ],
            })
        });
        let attachments = [Some(wgpu::RenderPassColorAttachment {
            view: &t.motion_view,
            resolve_target: None,
            depth_slice: None,
            ops: wgpu::Operations {
                load: wgpu::LoadOp::Clear(wgpu::Color::BLACK),
                store: wgpu::StoreOp::Store,
            },
        })];
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("Frame generation: motion"),
            color_attachments: &attachments,
            ..Default::default()
        });
        pass.set_pipeline(&p.motion_pipeline);
        pass.set_bind_group(0, &*group, &[]);
        pass.draw(0..3, 0..1);
    }

    fn forget_groups(&self) {
        *self.groups.lock().unwrap_or_else(|e| e.into_inner()) = Groups::default();
    }

    /// How many frames to generate before this real frame, whose camera is `camera`.
    pub fn generated(&self, camera: &Camera) -> u32 {
        match &self.previous {
            Some(previous) if self.kept && self.prepared && previous.near(camera) => {
                self.frames() - 1
            }
            _ => 0,
        }
    }

    /// Draws the `index`th (from 1) of `frames - 1` generated frames onto `target`.
    #[allow(clippy::too_many_arguments)]
    pub fn draw(
        &self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        encoder: &mut wgpu::CommandEncoder,
        target: &wgpu::TextureView,
        camera: &Camera,
        index: u32,
        frames: u32,
    ) {
        let (Some(previous), Some(t), Some(d)) = (self.previous, &self.targets, &self.depths)
        else {
            return;
        };
        let Some(Some(p)) = &self.pipelines else {
            return;
        };
        let slot = (index as usize - 1).min(SLOTS - 1);
        let time = self.pacer.picture_time(Instant::now(), index, frames);
        let uniform = Uniform::new(&previous, camera, time);
        queue.write_buffer(&p.uniforms[slot], 0, bytemuck::bytes_of(&uniform));
        let view = |v| wgpu::BindingResource::TextureView(v);
        let mut groups = self.groups.lock().unwrap_or_else(|e| e.into_inner());
        let group = groups.draw[self.current][slot].get_or_insert_with(|| {
            device.create_bind_group(&wgpu::BindGroupDescriptor {
                label: Some("Frame generation"),
                layout: &p.layout,
                entries: &[
                    wgpu::BindGroupEntry {
                        binding: 0,
                        resource: view(&t.world_views[self.current]),
                    },
                    wgpu::BindGroupEntry {
                        binding: 1,
                        resource: view(&t.world_views[1 - self.current]),
                    },
                    wgpu::BindGroupEntry {
                        binding: 2,
                        resource: view(&t.real_view),
                    },
                    wgpu::BindGroupEntry {
                        binding: 3,
                        resource: view(&d.views[self.current]),
                    },
                    wgpu::BindGroupEntry {
                        binding: 4,
                        resource: wgpu::BindingResource::Sampler(&p.sampler),
                    },
                    wgpu::BindGroupEntry {
                        binding: 5,
                        resource: p.uniforms[slot].as_entire_binding(),
                    },
                    wgpu::BindGroupEntry {
                        binding: 6,
                        resource: view(&t.motion_view),
                    },
                    wgpu::BindGroupEntry {
                        binding: 7,
                        resource: view(&d.views[1 - self.current]),
                    },
                ],
            })
        });
        let attachments = [Some(wgpu::RenderPassColorAttachment {
            view: target,
            resolve_target: None,
            depth_slice: None,
            ops: wgpu::Operations {
                load: wgpu::LoadOp::Clear(wgpu::Color::BLACK),
                store: wgpu::StoreOp::Store,
            },
        })];
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("Frame generation"),
            color_attachments: &attachments,
            ..Default::default()
        });
        pass.set_pipeline(&p.pipeline);
        pass.set_bind_group(0, &*group, &[]);
        pass.draw(0..3, 0..1);
    }

    /// Copies the real frame onto `target`.
    pub fn show_real(
        &self,
        device: &wgpu::Device,
        encoder: &mut wgpu::CommandEncoder,
        target: &wgpu::TextureView,
    ) {
        if let (Some(Some(p)), Some(t)) = (&self.pipelines, &self.targets) {
            p.blitter.copy(device, encoder, &t.real_view, target);
        }
    }

    /// Ends a real frame: `camera` is the one the next real frame blends with, `None`
    /// when this frame's world was not kept.
    pub fn end_frame(&mut self, camera: Option<Camera>) {
        if self.kept && self.prepared {
            self.previous = camera;
            self.current = 1 - self.current;
        } else {
            self.previous = None;
        }
        self.kept = false;
        self.prepared = false;
    }
}

const SHADER: &str = include_str!("../frame_interp.wgsl");

/// What a build mark holds: the GPU and driver, and the shader's hash, so a new driver
/// or a changed shader tries again.
fn build_signature(gpu: &str) -> String {
    let hash = SHADER.bytes().fold(0xcbf2_9ce4_8422_2325u64, |h, b| {
        (h ^ u64::from(b)).wrapping_mul(0x0100_0000_01b3)
    });
    format!("{gpu}\nframe_interp.wgsl {hash:016x}\n")
}

fn build(device: &wgpu::Device, format: wgpu::TextureFormat) -> Option<Pipelines> {
    let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("Frame generation"),
        source: wgpu::ShaderSource::Wgsl(SHADER.into()),
    });
    let texture = |binding, filterable| wgpu::BindGroupLayoutEntry {
        binding,
        visibility: wgpu::ShaderStages::FRAGMENT,
        ty: wgpu::BindingType::Texture {
            sample_type: wgpu::TextureSampleType::Float { filterable },
            view_dimension: wgpu::TextureViewDimension::D2,
            multisampled: false,
        },
        count: None,
    };
    let sampler_entry = wgpu::BindGroupLayoutEntry {
        binding: 4,
        visibility: wgpu::ShaderStages::FRAGMENT,
        ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
        count: None,
    };
    let uniform_entry = wgpu::BindGroupLayoutEntry {
        binding: 5,
        visibility: wgpu::ShaderStages::FRAGMENT,
        ty: wgpu::BindingType::Buffer {
            ty: wgpu::BufferBindingType::Uniform,
            has_dynamic_offset: false,
            min_binding_size: None,
        },
        count: None,
    };
    let layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some("Frame generation"),
        entries: &[
            texture(0, true),
            texture(1, true),
            texture(2, true),
            texture(3, false),
            sampler_entry,
            uniform_entry,
            texture(6, true),
            texture(7, false),
        ],
    });
    let motion_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some("Frame generation: motion"),
        entries: &[
            texture(0, true),
            texture(1, true),
            texture(3, false),
            sampler_entry,
            uniform_entry,
        ],
    });
    let depth_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some("Frame generation: depth"),
        entries: &[texture(8, false), texture(9, false)],
    });
    let pipeline_layout = |label, layout| {
        device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some(label),
            bind_group_layouts: &[Some(layout)],
            ..Default::default()
        })
    };
    let interp_layout = pipeline_layout("Frame generation", &layout);
    let motion_pipeline_layout = pipeline_layout("Frame generation: motion", &motion_layout);
    let depth_pipeline_layout = pipeline_layout("Frame generation: depth", &depth_layout);
    // Like TAA, it reads the depth with textureLoad, which the OpenGL backend lacks.
    let validation = device.push_error_scope(wgpu::ErrorFilter::Validation);
    let internal = device.push_error_scope(wgpu::ErrorFilter::Internal);
    let pipeline = |label, layout: &wgpu::PipelineLayout, entry, format| {
        device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some(label),
            layout: Some(layout),
            vertex: wgpu::VertexState {
                module: &shader,
                entry_point: Some("vs_interp"),
                compilation_options: Default::default(),
                buffers: &[],
            },
            primitive: Default::default(),
            depth_stencil: None,
            multisample: Default::default(),
            fragment: Some(wgpu::FragmentState {
                module: &shader,
                entry_point: Some(entry),
                compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState {
                    format,
                    blend: None,
                    write_mask: wgpu::ColorWrites::ALL,
                })],
            }),
            multiview_mask: None,
            cache: None,
        })
    };
    let interp = pipeline("Frame generation", &interp_layout, "fs_interp", format);
    let motion_pipeline = pipeline(
        "Frame generation: motion",
        &motion_pipeline_layout,
        "fs_motion",
        MOTION_FORMAT,
    );
    let depth_pipeline = pipeline(
        "Frame generation: depth",
        &depth_pipeline_layout,
        "fs_depth",
        DEPTH_FORMAT,
    );
    let pack_depth_pipeline = pipeline(
        "Frame generation: shader pack depth",
        &depth_pipeline_layout,
        "fs_depth_pack",
        DEPTH_FORMAT,
    );
    let internal = pollster::block_on(internal.pop());
    if let Some(e) = internal.or(pollster::block_on(validation.pop())) {
        log::warn!("Horizon renderer: frame generation unavailable ({e})");
        return None;
    }
    let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
        label: Some("Frame generation"),
        mag_filter: wgpu::FilterMode::Linear,
        min_filter: wgpu::FilterMode::Linear,
        ..Default::default()
    });
    let uniform_buffer = || {
        device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("Frame generation"),
            size: std::mem::size_of::<Uniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        })
    };
    Some(Pipelines {
        layout,
        pipeline: interp,
        motion_layout,
        motion_pipeline,
        depth_layout,
        depth_pipeline,
        pack_depth_pipeline,
        sampler,
        uniforms: std::array::from_fn(|_| uniform_buffer()),
        prepare_uniform: uniform_buffer(),
        blitter: wgpu::util::TextureBlitter::new(device, format),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use glam::Vec3;

    fn camera(yaw: f32, position: DVec3) -> Camera {
        Camera {
            projection: Mat4::perspective_infinite_reverse_rh(1.2, 16.0 / 9.0, 0.05),
            view: Mat4::from_rotation_y(yaw),
            position,
        }
    }

    fn ndc(m: DMat4, p: glam::DVec4) -> glam::DVec2 {
        let c = m * p;
        c.truncate().truncate() / c.w
    }

    #[test]
    fn the_middle_frame_sees_a_block_halfway() {
        let (a, b) = (
            camera(0.2, DVec3::new(0.0, 64.0, 0.0)),
            camera(0.3, DVec3::new(1.0, 64.0, 0.0)),
        );
        let block = DVec3::new(3.0, 65.0, -12.0);
        let clip = |c: &Camera| {
            let v = c.view_proj() * (block - c.position).extend(1.0);
            v / v.w
        };
        let mid = a.between(&b, 0.5);
        let now = clip(&b);
        let moved = ndc(reprojection(&mid, &b), now);
        let expected = clip(&mid).truncate().truncate();
        assert!((moved - expected).length() < 1e-6);
        let back = ndc(reprojection(&a, &b), now);
        assert!((back - clip(&a).truncate().truncate()).length() < 1e-6);
        let from_previous = ndc(reprojection(&mid, &a), clip(&a));
        assert!((from_previous - expected).length() < 1e-6);
        // Halfway on screen as well: the turn and the step are small.
        let halfway = (clip(&a).truncate().truncate() + now.truncate().truncate()) * 0.5;
        assert!((expected - halfway).length() < 0.01);
    }

    #[test]
    fn a_build_that_stopped_the_game_keeps_frame_generation_off() {
        let Some((device, _queue)) = test_device() else {
            return;
        };
        let dir = std::env::temp_dir().join(format!("horizon-fg-mark-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let mark = dir.join("mark");
        std::fs::write(&mark, build_signature("Mali-G57 r54p1")).unwrap();
        let mut stopped = FrameGen::new(wgpu::TextureFormat::Rgba8Unorm);
        stopped.set_marker(&mark, "Mali-G57 r54p1");
        assert!(stopped.real_target(&device, SIZE).is_none());
        assert!(mark.exists(), "the mark stays for the next start");
        let mut updated = FrameGen::new(wgpu::TextureFormat::Rgba8Unorm);
        updated.set_marker(&mark, "Mali-G57 r55p0");
        let _ = updated.real_target(&device, SIZE);
        assert!(!mark.exists(), "a build that ends takes its mark away");
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn the_sky_moves_with_the_turn_alone() {
        let (a, b) = (
            camera(0.0, DVec3::ZERO),
            camera(0.4, DVec3::new(5.0, 0.0, 0.0)),
        );
        let mid = a.between(&b, 0.5);
        // Depth 0 is infinitely far: the step between the cameras does not move it.
        let p = reprojection(&mid, &b) * glam::DVec4::new(0.0, 0.0, 0.0, 1.0);
        let dir = (b.view_proj().inverse() * glam::DVec4::new(0.0, 0.0, 0.0, 1.0)).truncate();
        let seen = mid.view_proj() * dir.extend(0.0);
        assert!(
            (p.truncate().truncate() / p.w - seen.truncate().truncate() / seen.w).length() < 1e-6
        );
    }

    #[test]
    fn far_jumps_and_big_turns_are_not_blended() {
        let a = camera(0.0, DVec3::ZERO);
        assert!(a.near(&camera(0.3, DVec3::new(1.0, 0.0, 0.0))));
        assert!(!a.near(&camera(0.0, DVec3::new(40.0, 0.0, 0.0))));
        assert!(!a.near(&camera(2.0, DVec3::ZERO)));
        let forward = a.view.inverse().transform_vector3(Vec3::NEG_Z);
        assert!((forward - Vec3::NEG_Z).length() < 1e-6);
    }

    struct Screen {
        hz: f32,
        work: f32,
        overhead: f32,
        picture: f32,
        held_back_seen: bool,
    }

    fn play(p: &mut Pacer, screen: &Screen, frames: usize, most: u32, now: &mut Instant) -> Vec<(u32, f32)> {
        (0..frames)
            .map(|_| {
                let k = p.count;
                let gpu = if k > 1 {
                    screen.work + screen.overhead + (k - 1) as f32 * screen.picture
                } else {
                    screen.work
                };
                let held = k as f32 / screen.hz;
                let interval = gpu.max(held);
                if screen.held_back_seen && held > gpu && k > 1 {
                    for _ in 1..k {
                        p.note_gap(*now, Duration::from_secs_f32(1.0 / screen.hz));
                    }
                }
                *now += Duration::from_secs_f32(interval);
                p.note_interval(*now, Duration::from_secs_f32(interval), most);
                (k, interval)
            })
            .collect()
    }

    fn pacer(hz: f32) -> Pacer {
        let mut p = Pacer::new();
        p.reported = 1.0 / hz;
        p
    }

    fn mean(frames: &[(u32, f32)]) -> f32 {
        frames.iter().map(|f| f.1).sum::<f32>() / frames.len() as f32
    }

    #[test]
    fn cheap_pictures_fill_the_display_without_slowing_the_real_frames() {
        let mut now = Instant::now();
        let mut p = pacer(120.0);
        let screen = Screen {
            hz: 120.0,
            work: 0.040,
            overhead: 0.002,
            picture: 0.0008,
            held_back_seen: true,
        };
        let frames = play(&mut p, &screen, 600, MAX_FRAMES, &mut now);
        assert!(p.count >= 4, "{}", p.count);
        assert!(mean(&frames[300..]) < 0.040 * 1.15);
        p.note_interval(now, Duration::from_millis(250), MAX_FRAMES);
        assert!(p.count >= 4);
        let fixed = play(&mut p, &screen, 300, 2, &mut now);
        assert_eq!(p.count, 2);
        assert!(fixed[100..].iter().all(|f| f.0 == 2));
        let light = Screen {
            work: 0.012,
            ..screen
        };
        let frames = play(&mut p, &light, 300, MAX_FRAMES, &mut now);
        assert_eq!(p.count, 1);
        assert!(mean(&frames[100..]) < 0.0125);
    }

    #[test]
    fn a_fixed_count_is_kept_whatever_the_pictures_cost() {
        let mut now = Instant::now();
        let mut p = pacer(60.0);
        p.hold = true;
        p.count = 3;
        let screen = Screen {
            hz: 60.0,
            work: 0.055,
            overhead: 0.004,
            picture: 0.012,
            held_back_seen: false,
        };
        let frames = play(&mut p, &screen, 600, 3, &mut now);
        assert!(frames.iter().all(|f| f.0 == 3));
        assert_eq!(p.count, 3);
        p.note_interval(now, Duration::from_millis(250), 3);
        assert_eq!(p.count, 3);
        let quick = Screen {
            work: 0.004,
            ..screen
        };
        let frames = play(&mut p, &quick, 300, 3, &mut now);
        assert!(frames.iter().all(|f| f.0 == 3));
    }

    #[test]
    fn pictures_that_cost_too_much_are_given_up() {
        let mut now = Instant::now();
        let mut p = pacer(60.0);
        let screen = Screen {
            hz: 60.0,
            work: 0.036,
            overhead: 0.004,
            picture: 0.006,
            held_back_seen: false,
        };
        let frames = play(&mut p, &screen, 600, MAX_FRAMES, &mut now);
        assert_eq!(p.count, 1);
        assert!(mean(&frames[200..]) < 0.036 * 1.03);
    }

    #[test]
    fn a_display_slower_than_it_says_does_not_hold_the_real_frames_back() {
        for held_back_seen in [false, true] {
            let mut now = Instant::now();
            let mut p = pacer(144.0);
            let screen = Screen {
                hz: 60.0,
                work: 0.040,
                overhead: 0.002,
                picture: 0.0008,
                held_back_seen,
            };
            let frames = play(&mut p, &screen, 800, MAX_FRAMES, &mut now);
            assert_eq!(p.count, 2, "{held_back_seen}");
            assert!(mean(&frames[400..]) < 0.040 * 1.1, "{held_back_seen}");
            let slow = frames[200..].iter().filter(|f| f.1 > 0.050).count();
            assert!(slow < 40, "{held_back_seen}: {slow}");
        }
        assert_eq!(Mode::from_frames(0), Mode::Auto);
        assert_eq!(Mode::from_frames(1), Mode::Off);
        assert_eq!(Mode::from_frames(6), Mode::Fixed(6));
        assert_eq!(Mode::from_frames(7), Mode::Fixed(6));
    }

    #[test]
    fn generated_frames_are_timed_to_the_display() {
        let now = Instant::now();
        let mut p = Pacer::new();
        p.reported = 1.0 / 120.0;
        p.interval = 0.040;
        let step = 1.0 / 120.0 / 0.040;
        let times: Vec<f32> = (1..4).map(|i| p.picture_time(now, i, 4)).collect();
        assert!((times[2] - (1.0 - step)).abs() < 1e-4);
        assert!((times[1] - times[0] - step).abs() < 1e-4);
        assert!(times[0] > 0.0);
        p.interval = 0.0;
        assert_eq!(p.picture_time(now, 1, 2), 0.5);
    }

    fn test_device() -> Option<(wgpu::Device, wgpu::Queue)> {
        let instance =
            wgpu::Instance::new(wgpu::InstanceDescriptor::new_without_display_handle().with_env());
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).ok()?;
        pollster::block_on(adapter.request_device(&Default::default())).ok()
    }

    const SIZE: [u32; 2] = [64, 32];
    const W: usize = SIZE[0] as usize;
    const H: usize = SIZE[1] as usize;

    fn extent() -> wgpu::Extent3d {
        wgpu::Extent3d {
            width: SIZE[0],
            height: SIZE[1],
            depth_or_array_layers: 1,
        }
    }

    fn rows() -> wgpu::TexelCopyBufferLayout {
        wgpu::TexelCopyBufferLayout {
            offset: 0,
            bytes_per_row: Some(SIZE[0] * 4),
            rows_per_image: None,
        }
    }

    fn float_texture(device: &wgpu::Device) -> wgpu::Texture {
        device.create_texture(&wgpu::TextureDescriptor {
            label: None,
            size: extent(),
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::R32Float,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
            view_formats: &[],
        })
    }

    fn depth_of(camera: &Camera, distance: f32) -> f32 {
        let c = camera.projection * glam::Vec4::new(0.0, 0.0, -distance, 1.0);
        c.z / c.w
    }

    fn black() -> Vec<u8> {
        let mut pixels = vec![0u8; W * H * 4];
        for p in pixels.chunks_mut(4) {
            p[3] = 255;
        }
        pixels
    }

    fn gradient() -> Vec<u8> {
        let mut pixels = black();
        for y in 0..H {
            for x in 0..W {
                pixels[(y * W + x) * 4] = (x * 4) as u8;
            }
        }
        pixels
    }

    struct Rig {
        device: wgpu::Device,
        queue: wgpu::Queue,
        fg: FrameGen,
        real: wgpu::Texture,
        depth: wgpu::Texture,
        pack: wgpu::Texture,
    }

    impl Rig {
        fn new() -> Option<Self> {
            let (device, queue) = test_device()?;
            let mut fg = FrameGen::new(wgpu::TextureFormat::Rgba8Unorm);
            let real = fg.real_target(&device, SIZE)?;
            let depth = float_texture(&device);
            let pack = float_texture(&device);
            Some(Self {
                device,
                queue,
                fg,
                real,
                depth,
                pack,
            })
        }

        fn frame(&mut self, pixels: &[u8], depths: &[f32], pack: Option<&[f32]>, camera: &Camera) {
            self.queue
                .write_texture(self.real.as_image_copy(), pixels, rows(), extent());
            self.queue.write_texture(
                self.depth.as_image_copy(),
                bytemuck::cast_slice(depths),
                rows(),
                extent(),
            );
            if let Some(pack) = pack {
                self.queue.write_texture(
                    self.pack.as_image_copy(),
                    bytemuck::cast_slice(pack),
                    rows(),
                    extent(),
                );
            }
            let mut encoder = self.device.create_command_encoder(&Default::default());
            self.fg.keep_world(&mut encoder);
            let depth = self.depth.create_view(&Default::default());
            let pack_view = pack.map(|_| self.pack.create_view(&Default::default()));
            self.fg.prepare(
                &self.device,
                &self.queue,
                &mut encoder,
                SIZE,
                &depth,
                pack_view.as_ref(),
                camera,
            );
            self.queue.submit([encoder.finish()]);
        }

        fn generate(&self, camera: &Camera, index: u32, frames: u32) -> Vec<u8> {
            let out = self.device.create_texture(&wgpu::TextureDescriptor {
                label: None,
                size: extent(),
                mip_level_count: 1,
                sample_count: 1,
                dimension: wgpu::TextureDimension::D2,
                format: wgpu::TextureFormat::Rgba8Unorm,
                usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC,
                view_formats: &[],
            });
            let view = out.create_view(&Default::default());
            let mut encoder = self.device.create_command_encoder(&Default::default());
            self.fg
                .draw(&self.device, &self.queue, &mut encoder, &view, camera, index, frames);
            let buffer = self.device.create_buffer(&wgpu::BufferDescriptor {
                label: None,
                size: (W * H * 4) as u64,
                usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
                mapped_at_creation: false,
            });
            encoder.copy_texture_to_buffer(
                out.as_image_copy(),
                wgpu::TexelCopyBufferInfo {
                    buffer: &buffer,
                    layout: rows(),
                },
                extent(),
            );
            self.queue.submit([encoder.finish()]);
            buffer.slice(..).map_async(wgpu::MapMode::Read, |_| {});
            let _ = self.device.poll(wgpu::PollType::wait_indefinitely());
            buffer.slice(..).get_mapped_range().unwrap().to_vec()
        }
    }

    fn pixel(data: &[u8], x: usize, y: usize) -> [u8; 4] {
        let i = (y * W + x) * 4;
        [data[i], data[i + 1], data[i + 2], data[i + 3]]
    }

    /// A real frame whose world is a gradient across the screen at one depth, and a
    /// HUD pixel drawn over it: the generated frame moves the world and keeps the HUD.
    #[test]
    fn a_generated_frame_moves_the_world_and_keeps_the_hud() {
        let Some(mut rig) = Rig::new() else {
            return;
        };
        let previous = camera(0.0, DVec3::ZERO);
        let current = camera(0.5, DVec3::ZERO);
        let d = depth_of(&current, 10.0);
        rig.frame(&black(), &vec![d; W * H], None, &previous);
        rig.fg.end_frame(Some(previous));
        rig.frame(&gradient(), &vec![d; W * H], None, &current);
        let hud = [255u8, 255, 255, 255];
        rig.queue.write_texture(
            wgpu::TexelCopyTextureInfo {
                texture: &rig.real,
                mip_level: 0,
                origin: wgpu::Origin3d { x: 32, y: 16, z: 0 },
                aspect: wgpu::TextureAspect::All,
            },
            &hud,
            wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(4),
                rows_per_image: None,
            },
            wgpu::Extent3d {
                width: 1,
                height: 1,
                depth_or_array_layers: 1,
            },
        );
        let data = rig.generate(&current, 1, 2);
        assert_eq!(pixel(&data, 32, 16), hud);
        // Where each pixel of the frame between finds this frame's world, as the shader does.
        let mid = previous.between(&current, 0.5);
        let to_mid = reprojection(&mid, &current);
        let mut moved_any = false;
        for x in [20usize, 32, 40] {
            let u = (x as f64 + 0.5) / W as f64;
            let mut s = u;
            for _ in 0..8 {
                let c = ndc(to_mid, glam::DVec4::new(s * 2.0 - 1.0, 0.0, f64::from(d), 1.0));
                s += u - (c.x * 0.5 + 0.5);
            }
            let expected = (s * W as f64 - 0.5) * 4.0;
            moved_any |= (s - u).abs() * W as f64 > 2.0;
            let got = f64::from(pixel(&data, x, 8)[0]);
            assert!((got - expected).abs() <= 6.0, "{x}: {got} against {expected}");
        }
        assert!(moved_any);
    }

    /// A square with a gradient that moves 8 pixels between two real frames under a still
    /// camera: halfway, it is 4 pixels from both.
    #[test]
    fn a_generated_frame_moves_what_moves_by_itself() {
        let Some(mut rig) = Rig::new() else {
            return;
        };
        let frame = |left: usize| {
            let mut pixels = black();
            for y in 8..24 {
                for x in left..left + 16 {
                    pixels[(y * W + x) * 4] = (100 + (x - left) * 4) as u8;
                }
            }
            pixels
        };
        let still = camera(0.0, DVec3::ZERO);
        let d = depth_of(&still, 10.0);
        rig.frame(&frame(16), &vec![d; W * H], None, &still);
        rig.fg.end_frame(Some(still));
        rig.frame(&frame(24), &vec![d; W * H], None, &still);
        let data = rig.generate(&still, 1, 2);
        let red = |x: usize, y: usize| i32::from(pixel(&data, x, y)[0]);
        for x in [28usize, 30] {
            let expected = 100 + (x as i32 - 20) * 4;
            assert!((red(x, 16) - expected).abs() <= 12, "{x}: {}", red(x, 16));
        }
        assert!(red(8, 16) < 20);
        assert!(red(44, 16) < 20);
    }

    fn mob_red(x: usize) -> u8 {
        (60 + (x * 37 + x * x * 5) % 190) as u8
    }

    #[test]
    fn a_moving_mob_leaves_the_world_behind_it_still() {
        let Some(mut rig) = Rig::new() else {
            return;
        };
        let still = camera(0.0, DVec3::ZERO);
        let (world, mob) = (depth_of(&still, 30.0), depth_of(&still, 5.0));
        let scene = |left: usize| {
            let mut pixels = black();
            let mut depths = vec![world; W * H];
            for y in 0..H {
                for x in 0..W {
                    pixels[(y * W + x) * 4 + 1] = (x + y) as u8;
                }
            }
            for y in 4..28 {
                for x in left..left + 20 {
                    let i = y * W + x;
                    pixels[i * 4] = mob_red(x - left);
                    pixels[i * 4 + 1] = 0;
                    depths[i] = mob;
                }
            }
            (pixels, depths)
        };
        let (pixels, depths) = scene(18);
        rig.frame(&pixels, &depths, None, &still);
        rig.fg.end_frame(Some(still));
        let (pixels, depths) = scene(26);
        rig.frame(&pixels, &depths, None, &still);
        let data = rig.generate(&still, 1, 2);
        for x in [23usize, 30, 37, 40] {
            let expected = i32::from(mob_red(x - 22));
            assert!((i32::from(pixel(&data, x, 16)[0]) - expected).abs() <= 25, "mob {x}: {:?}", pixel(&data, x, 16));
        }
        for (x, y) in [(20usize, 1usize), (30, 1), (20, 30), (50, 12), (14, 18), (44, 8), (44, 24), (10, 12)] {
            let expected = (x + y) as i32;
            let got = pixel(&data, x, y);
            assert!(i32::from(got[0]) < 20, "{x}, {y}: {got:?}");
            assert!((i32::from(got[1]) - expected).abs() <= 1, "{x}, {y}: {got:?}");
        }
        for y in 4..28 {
            for x in [16usize, 18, 20, 21] {
                assert!(pixel(&data, x, y)[0] < 20, "ghost at {x}, {y}: {:?}", pixel(&data, x, y));
            }
        }
    }

    #[test]
    fn the_arms_stay_where_they_are_drawn_and_leave_no_trace() {
        let Some(mut rig) = Rig::new() else {
            return;
        };
        let previous = camera(0.0, DVec3::ZERO);
        let current = camera(0.2, DVec3::ZERO);
        let (world, arm) = (depth_of(&current, 10.0), depth_of(&current, 0.5));
        let scene = |inner: usize, base: Vec<u8>| {
            let mut pixels = base;
            let mut depths = vec![world; W * H];
            for y in 0..H {
                for x in (0..inner).chain(W - inner..W) {
                    let i = y * W + x;
                    pixels[i * 4..i * 4 + 4].copy_from_slice(&[0, 255, 0, 255]);
                    depths[i] = arm;
                }
            }
            (pixels, depths)
        };
        let (pixels, depths) = scene(20, black());
        rig.frame(&pixels, &depths, None, &previous);
        rig.fg.end_frame(Some(previous));
        let (pixels, depths) = scene(12, gradient());
        rig.frame(&pixels, &depths, None, &current);
        let data = rig.generate(&current, 1, 2);
        for y in [4usize, 16, 28] {
            for x in (0..12).chain(W - 12..W) {
                assert_eq!(pixel(&data, x, y), [0, 255, 0, 255], "{x}, {y}");
            }
            for x in (13..20).chain(W - 20..W - 13) {
                assert!(pixel(&data, x, y)[1] < 200, "{x}, {y}: {:?}", pixel(&data, x, y));
            }
        }
    }

    #[test]
    fn a_shader_packs_hand_stays_where_it_is_drawn() {
        let Some(mut rig) = Rig::new() else {
            return;
        };
        let previous = camera(0.0, DVec3::ZERO);
        let current = camera(0.3, DVec3::ZERO);
        let (world, hand) = (depth_of(&current, 10.0), depth_of(&current, 0.3));
        let mut pixels = gradient();
        let mut pack = vec![1.0f32; W * H];
        for y in 0..12 {
            for x in 0..20 {
                let i = y * W + x;
                pixels[i * 4..i * 4 + 4].copy_from_slice(&[0, 0, 255, 255]);
                pack[(H - 1 - y) * W + x] = 1.0 - hand;
            }
        }
        rig.frame(&black(), &vec![world; W * H], Some(&vec![1.0; W * H]), &previous);
        rig.fg.end_frame(Some(previous));
        rig.frame(&pixels, &vec![world; W * H], Some(&pack), &current);
        let data = rig.generate(&current, 1, 2);
        for y in 0..12 {
            for x in 0..20 {
                assert_eq!(pixel(&data, x, y), [0, 0, 255, 255], "{x}, {y}");
            }
        }
        let warped = (20..32).any(|y| (0..20).any(|x| pixel(&data, x, y) != pixel(&pixels, x, y)));
        assert!(warped);
    }
}
