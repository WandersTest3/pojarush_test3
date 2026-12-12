//! PR GGTU's frame generation: frames shown between two real ones, so that the screen
//! gets a new picture more often than the world is drawn.
//!
//! The real frame is drawn into a texture of its own (`real`), and the world alone, as
//! it was shown under the hand and the HUD, is copied aside (`world`, kept for two real
//! frames). A generated frame looks from a camera between the previous real frame's
//! and this one's: each pixel finds, through this frame's depth, the point of this
//! frame's world that lands there, or the previous frame's view of that point where this
//! frame does not reach (`frame_interp.wgsl`). What was drawn over the world stays as the
//! real frame drew it. Then the real frame is shown: each real frame costs one frame of
//! the display per generated frame in latency.
//!
//! What moves by itself (mobs, clouds, glass, particles) is found by matching 16-pixel
//! blocks of this frame's world in the previous one, with the camera's move taken out
//! (`fs_motion`), and carried along to the generated frame's time.

use glam::{DMat4, DVec3, Mat4};
use std::time::Duration;

/// The most pictures shown per real frame.
pub const MAX_FRAMES: u32 = 6;
/// Generated frames' uniform slots: one per generated frame.
const SLOTS: usize = (MAX_FRAMES - 1) as usize;
/// Past this much camera travel or turn between two real frames, the two are not
/// blended (a teleport, a respawn, a cut).
const MAX_TRAVEL: f64 = 16.0;
const MAX_TURN_COS: f32 = 0.5;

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
    to_prev: [[f32; 4]; 4],
    blend: [f32; 4],
}

impl Uniform {
    /// The `index`th of `frames - 1` generated frames between `previous` and `current`.
    fn new(previous: &Camera, current: &Camera, index: u32, frames: u32, blur: f32) -> Self {
        let depth = |distance: f32| {
            let c = current.projection * glam::Vec4::new(0.0, 0.0, -distance, 1.0);
            c.z / c.w
        };
        let (near, far) = (depth(ARM_DISTANCE), depth(1000.0));
        let mid = previous.between(current, index as f32 / frames as f32);
        Uniform {
            to_mid: reprojection(&mid, current).as_mat4().to_cols_array_2d(),
            to_prev: reprojection(previous, current).as_mat4().to_cols_array_2d(),
            blend: [
                index as f32 / frames as f32,
                near,
                if near < far { 1.0 } else { -1.0 },
                blur,
            ],
        }
    }
}

/// Closer than this to the camera, in blocks, is the arms or a held item: kept as drawn.
const ARM_DISTANCE: f32 = 1.0;
/// Pixels per block of the motion texture.
const BLOCK: u32 = 16;
const MOTION_FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Rgba8Unorm;

struct Pipelines {
    layout: wgpu::BindGroupLayout,
    pipeline: wgpu::RenderPipeline,
    motion_layout: wgpu::BindGroupLayout,
    motion_pipeline: wgpu::RenderPipeline,
    sampler: wgpu::Sampler,
    uniforms: [wgpu::Buffer; SLOTS],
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

pub struct FrameGen {
    pub mode: Mode,
    /// What every picture is drawn in: the swapchain's format without sRGB.
    format: wgpu::TextureFormat,
    /// Built on first use; `Some(None)` once the device could not build them.
    pipelines: Option<Option<Pipelines>>,
    targets: Option<Targets>,
    /// Which of `world` this real frame keeps its world in.
    current: usize,
    /// Whether this frame's world has been kept.
    kept: bool,
    previous: Option<Camera>,
    /// Automatic mode's count, and the frame time it follows (its own work, without
    /// the waits for the display), smoothed.
    auto: u32,
    smooth: f32,
    calm: u32,
    /// Blur along the motion of the generated frames, 0 to 1.
    pub blur: f32,
    /// The display's refresh rate.
    pub refresh_hz: f32,
    /// The count last reported in the log, and the swapchain images it could not get.
    logged: Option<u32>,
    missed: u32,
}

impl FrameGen {
    pub fn new(format: wgpu::TextureFormat) -> Self {
        Self {
            mode: Mode::Off,
            format,
            pipelines: None,
            targets: None,
            current: 0,
            kept: false,
            previous: None,
            auto: 1,
            smooth: 0.0,
            calm: 0,
            blur: 0.0,
            refresh_hz: 60.0,
            logged: None,
            missed: 0,
        }
    }

    /// Logs the pictures per real frame whenever it changes.
    pub fn note_generated(&mut self, generated: u32) {
        if self.logged != Some(generated) {
            self.logged = Some(generated);
            log::info!(
                "Horizon renderer: frame generation shows {} picture(s) per drawn frame ({:?}, {} Hz)",
                generated + 1,
                self.mode,
                self.refresh_hz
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
            self.auto = 1;
        }
    }

    pub fn active(&self) -> bool {
        self.mode != Mode::Off
    }

    /// Pictures per real frame now.
    pub fn frames(&self) -> u32 {
        match self.mode {
            Mode::Off => 1,
            Mode::Auto => self.auto,
            Mode::Fixed(n) => n.clamp(1, MAX_FRAMES).min(self.auto),
        }
    }

    /// A real frame took `interval` since the last one while it showed `pictures`. A
    /// frame that outlasts its pictures' refreshes is slow by its own work, so more
    /// pictures are due; one that does not may be held to the display's pace, so the
    /// count is lowered now and then to find out.
    pub fn note_timing(&mut self, interval: Duration, pictures: u32) {
        let t = interval.as_secs_f32().min(0.25);
        self.smooth = if self.smooth == 0.0 { t } else { self.smooth + (t - self.smooth) * 0.25 };
        let hz = self.refresh_hz.max(1.0);
        if self.smooth > pictures as f32 / hz * 1.15 {
            self.calm = 0;
            self.auto = ((self.smooth * hz - 0.15).ceil().max(1.0) as u32).min(MAX_FRAMES);
        } else {
            self.calm += 1;
            if self.calm >= 60 && pictures >= self.auto && self.auto > 1 {
                self.calm = 0;
                self.auto -= 1;
                self.smooth = 0.0;
            }
        }
    }

    fn pipelines(&mut self, device: &wgpu::Device) -> Option<&Pipelines> {
        let format = self.format;
        self.pipelines
            .get_or_insert_with(|| build(device, format))
            .as_ref()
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

    /// How many frames to generate before this real frame, whose camera is `camera`.
    pub fn generated(&self, camera: &Camera) -> u32 {
        match &self.previous {
            Some(previous) if self.kept && previous.near(camera) => self.frames() - 1,
            _ => 0,
        }
    }

    /// Draws the `index`th (from 1) of `frames - 1` generated frames onto `target`, with
    /// `depth` the real frame's world depth.
    #[allow(clippy::too_many_arguments)]
    pub fn draw(
        &self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        encoder: &mut wgpu::CommandEncoder,
        target: &wgpu::TextureView,
        depth: &wgpu::TextureView,
        camera: &Camera,
        index: u32,
        frames: u32,
    ) {
        let (Some(previous), Some(t)) = (self.previous, &self.targets) else {
            return;
        };
        let Some(Some(p)) = &self.pipelines else {
            return;
        };
        let slot = (index as usize - 1).min(SLOTS - 1);
        let uniform = Uniform::new(&previous, camera, index, frames, self.blur);
        queue.write_buffer(&p.uniforms[slot], 0, bytemuck::bytes_of(&uniform));
        let view = |v| wgpu::BindingResource::TextureView(v);
        if index == 1 {
            let group = device.create_bind_group(&wgpu::BindGroupDescriptor {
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
                        resource: view(depth),
                    },
                    wgpu::BindGroupEntry {
                        binding: 4,
                        resource: wgpu::BindingResource::Sampler(&p.sampler),
                    },
                    wgpu::BindGroupEntry {
                        binding: 5,
                        resource: p.uniforms[slot].as_entire_binding(),
                    },
                ],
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
            pass.set_bind_group(0, &group, &[]);
            pass.draw(0..3, 0..1);
        }
        let group = device.create_bind_group(&wgpu::BindGroupDescriptor {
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
                    resource: view(depth),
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
            ],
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
        pass.set_bind_group(0, &group, &[]);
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
        if self.kept {
            self.previous = camera;
            self.current = 1 - self.current;
        } else {
            self.previous = None;
        }
        self.kept = false;
    }
}

fn build(device: &wgpu::Device, format: wgpu::TextureFormat) -> Option<Pipelines> {
    let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("Frame generation"),
        source: wgpu::ShaderSource::Wgsl(include_str!("../frame_interp.wgsl").into()),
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
    let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
        label: Some("Frame generation"),
        bind_group_layouts: &[Some(&layout)],
        ..Default::default()
    });
    let motion_pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
        label: Some("Frame generation: motion"),
        bind_group_layouts: &[Some(&motion_layout)],
        ..Default::default()
    });
    // Like TAA, it reads the depth with textureLoad, which the OpenGL backend lacks.
    let validation = device.push_error_scope(wgpu::ErrorFilter::Validation);
    let internal = device.push_error_scope(wgpu::ErrorFilter::Internal);
    let pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("Frame generation"),
        layout: Some(&pipeline_layout),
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
            entry_point: Some("fs_interp"),
            compilation_options: Default::default(),
            targets: &[Some(wgpu::ColorTargetState {
                format,
                blend: None,
                write_mask: wgpu::ColorWrites::ALL,
            })],
        }),
        multiview_mask: None,
        cache: None,
    });
    let motion_pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("Frame generation: motion"),
        layout: Some(&motion_pipeline_layout),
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
            entry_point: Some("fs_motion"),
            compilation_options: Default::default(),
            targets: &[Some(wgpu::ColorTargetState {
                format: MOTION_FORMAT,
                blend: None,
                write_mask: wgpu::ColorWrites::ALL,
            })],
        }),
        multiview_mask: None,
        cache: None,
    });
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
    let uniforms = std::array::from_fn(|_| {
        device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("Frame generation"),
            size: std::mem::size_of::<Uniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        })
    });
    Some(Pipelines {
        layout,
        pipeline,
        motion_layout,
        motion_pipeline,
        sampler,
        uniforms,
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
        // Halfway on screen as well: the turn and the step are small.
        let halfway = (clip(&a).truncate().truncate() + now.truncate().truncate()) * 0.5;
        assert!((expected - halfway).length() < 0.01);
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

    #[test]
    fn automatic_frames_follow_the_frame_time() {
        let mut fg = FrameGen::new(wgpu::TextureFormat::Rgba8Unorm);
        fg.refresh_hz = 120.0;
        fg.set_mode(Mode::Auto);
        for _ in 0..30 {
            fg.note_timing(Duration::from_millis(33), fg.frames());
        }
        assert_eq!(fg.frames(), 4);
        for _ in 0..30 {
            fg.note_timing(Duration::from_millis(4), fg.frames());
        }
        assert_eq!(fg.frames(), 4);
        for _ in 0..400 {
            fg.note_timing(Duration::from_secs_f32(fg.frames() as f32 / 120.0), fg.frames());
        }
        assert_eq!(fg.frames(), 1);
        fg.set_mode(Mode::Fixed(6));
        for _ in 0..30 {
            fg.note_timing(Duration::from_millis(100), fg.frames());
        }
        assert_eq!(fg.frames(), 6);
        assert_eq!(Mode::from_frames(0), Mode::Auto);
        assert_eq!(Mode::from_frames(1), Mode::Off);
        assert_eq!(Mode::from_frames(6), Mode::Fixed(6));
        assert_eq!(Mode::from_frames(7), Mode::Fixed(6));
    }

    fn test_device() -> Option<(wgpu::Device, wgpu::Queue)> {
        let instance =
            wgpu::Instance::new(wgpu::InstanceDescriptor::new_without_display_handle().with_env());
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).ok()?;
        pollster::block_on(adapter.request_device(&Default::default())).ok()
    }

    /// A real frame whose world is a gradient across the screen at one depth, and a
    /// HUD pixel drawn over it: the generated frame moves the world and keeps the HUD.
    #[test]
    fn a_generated_frame_moves_the_world_and_keeps_the_hud() {
        let Some((device, queue)) = test_device() else {
            return;
        };
        let format = wgpu::TextureFormat::Rgba8Unorm;
        let mut fg = FrameGen::new(format);
        let size = [64u32, 32];
        let Some(real) = fg.real_target(&device, size) else {
            return;
        };
        let (w, h) = (size[0] as usize, size[1] as usize);
        let mut pixels = vec![0u8; w * h * 4];
        for y in 0..h {
            for x in 0..w {
                let i = (y * w + x) * 4;
                pixels[i] = (x * 4) as u8;
                pixels[i + 3] = 255;
            }
        }
        let extent = wgpu::Extent3d {
            width: size[0],
            height: size[1],
            depth_or_array_layers: 1,
        };
        let layout = wgpu::TexelCopyBufferLayout {
            offset: 0,
            bytes_per_row: Some(size[0] * 4),
            rows_per_image: None,
        };
        queue.write_texture(real.as_image_copy(), &pixels, layout, extent);
        let depth = device.create_texture(&wgpu::TextureDescriptor {
            label: None,
            size: extent,
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::R32Float,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
            view_formats: &[],
        });
        let previous = camera(0.0, DVec3::ZERO);
        let current = camera(0.5, DVec3::ZERO);
        // Everything 10 blocks away.
        let d = {
            let c = current.view_proj() * glam::DVec4::new(0.0, 0.0, -10.0, 1.0);
            (c.z / c.w) as f32
        };
        let depths = vec![d; w * h];
        let depth_layout = wgpu::TexelCopyBufferLayout {
            offset: 0,
            bytes_per_row: Some(size[0] * 4),
            rows_per_image: None,
        };
        queue.write_texture(
            depth.as_image_copy(),
            bytemuck::cast_slice(&depths),
            depth_layout,
            extent,
        );
        let mut encoder = device.create_command_encoder(&Default::default());
        fg.keep_world(&mut encoder);
        queue.submit([encoder.finish()]);
        let hud = [255u8, 255, 255, 255];
        let hud_at = wgpu::TexelCopyTextureInfo {
            texture: &real,
            mip_level: 0,
            origin: wgpu::Origin3d { x: 32, y: 16, z: 0 },
            aspect: wgpu::TextureAspect::All,
        };
        let one = wgpu::Extent3d {
            width: 1,
            height: 1,
            depth_or_array_layers: 1,
        };
        queue.write_texture(
            hud_at,
            &hud,
            wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(4),
                rows_per_image: None,
            },
            one,
        );
        fg.end_frame(Some(previous));
        fg.current = 0;
        fg.kept = true;
        let out = device.create_texture(&wgpu::TextureDescriptor {
            label: None,
            size: extent,
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format,
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC,
            view_formats: &[],
        });
        let out_view = out.create_view(&Default::default());
        let depth_view = depth.create_view(&Default::default());
        let mut encoder = device.create_command_encoder(&Default::default());
        fg.draw(
            &device,
            &queue,
            &mut encoder,
            &out_view,
            &depth_view,
            &current,
            1,
            2,
        );
        let buffer = device.create_buffer(&wgpu::BufferDescriptor {
            label: None,
            size: (w * h * 4) as u64,
            usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
            mapped_at_creation: false,
        });
        encoder.copy_texture_to_buffer(
            out.as_image_copy(),
            wgpu::TexelCopyBufferInfo {
                buffer: &buffer,
                layout,
            },
            extent,
        );
        queue.submit([encoder.finish()]);
        buffer.slice(..).map_async(wgpu::MapMode::Read, |_| {});
        let _ = device.poll(wgpu::PollType::wait_indefinitely());
        let data = buffer.slice(..).get_mapped_range().unwrap().to_vec();
        let red = |x: usize, y: usize| data[(y * w + x) * 4];
        assert_eq!(&data[(16 * w + 32) * 4..(16 * w + 32) * 4 + 4], &hud);
        // Where each pixel of the frame between finds this frame's world, as the shader does.
        let mid = previous.between(&current, 0.5);
        let to_mid = reprojection(&mid, &current);
        let mut moved_any = false;
        for x in [20usize, 32, 40] {
            let u = (x as f64 + 0.5) / w as f64;
            let mut s = u;
            for _ in 0..8 {
                let c = ndc(to_mid, glam::DVec4::new(s * 2.0 - 1.0, 0.0, f64::from(d), 1.0));
                s += u - (c.x * 0.5 + 0.5);
            }
            let expected = (s * w as f64 - 0.5) * 4.0;
            moved_any |= (s - u).abs() * w as f64 > 2.0;
            let got = f64::from(red(x, 8));
            assert!((got - expected).abs() <= 6.0, "{x}: {got} against {expected}");
        }
        assert!(moved_any);
    }

    /// A square with a gradient that moves 8 pixels between two real frames under a still
    /// camera: halfway, it is 4 pixels from both.
    #[test]
    fn a_generated_frame_moves_what_moves_by_itself() {
        let Some((device, queue)) = test_device() else {
            return;
        };
        let format = wgpu::TextureFormat::Rgba8Unorm;
        let mut fg = FrameGen::new(format);
        let size = [64u32, 32];
        let Some(real) = fg.real_target(&device, size) else {
            return;
        };
        let (w, h) = (size[0] as usize, size[1] as usize);
        let extent = wgpu::Extent3d {
            width: size[0],
            height: size[1],
            depth_or_array_layers: 1,
        };
        let layout = wgpu::TexelCopyBufferLayout {
            offset: 0,
            bytes_per_row: Some(size[0] * 4),
            rows_per_image: None,
        };
        let frame = |left: usize| {
            let mut pixels = vec![0u8; w * h * 4];
            for y in 0..h {
                for x in 0..w {
                    let i = (y * w + x) * 4;
                    if (left..left + 16).contains(&x) && (8..24).contains(&y) {
                        pixels[i] = (100 + (x - left) * 4) as u8;
                    }
                    pixels[i + 3] = 255;
                }
            }
            pixels
        };
        let camera = camera(0.0, DVec3::ZERO);
        let d = {
            let c = camera.view_proj() * glam::DVec4::new(0.0, 0.0, -10.0, 1.0);
            (c.z / c.w) as f32
        };
        let depth = device.create_texture(&wgpu::TextureDescriptor {
            label: None,
            size: extent,
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::R32Float,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
            view_formats: &[],
        });
        queue.write_texture(
            depth.as_image_copy(),
            bytemuck::cast_slice(&vec![d; w * h]),
            layout,
            extent,
        );
        for left in [16, 24] {
            queue.write_texture(real.as_image_copy(), &frame(left), layout, extent);
            let mut encoder = device.create_command_encoder(&Default::default());
            fg.keep_world(&mut encoder);
            queue.submit([encoder.finish()]);
            if left == 16 {
                fg.end_frame(Some(camera));
            }
        }
        let out = device.create_texture(&wgpu::TextureDescriptor {
            label: None,
            size: extent,
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format,
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC,
            view_formats: &[],
        });
        let out_view = out.create_view(&Default::default());
        let depth_view = depth.create_view(&Default::default());
        let mut encoder = device.create_command_encoder(&Default::default());
        fg.draw(&device, &queue, &mut encoder, &out_view, &depth_view, &camera, 1, 2);
        let buffer = device.create_buffer(&wgpu::BufferDescriptor {
            label: None,
            size: (w * h * 4) as u64,
            usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
            mapped_at_creation: false,
        });
        encoder.copy_texture_to_buffer(
            out.as_image_copy(),
            wgpu::TexelCopyBufferInfo {
                buffer: &buffer,
                layout,
            },
            extent,
        );
        queue.submit([encoder.finish()]);
        buffer.slice(..).map_async(wgpu::MapMode::Read, |_| {});
        let _ = device.poll(wgpu::PollType::wait_indefinitely());
        let data = buffer.slice(..).get_mapped_range().unwrap().to_vec();
        let red = |x: usize, y: usize| i32::from(data[(y * w + x) * 4]);
        for x in [28usize, 30] {
            let expected = 100 + (x as i32 - 20) * 4;
            assert!((red(x, 16) - expected).abs() <= 12, "{x}: {}", red(x, 16));
        }
        assert!(red(8, 16) < 20);
        assert!(red(44, 16) < 20);
    }
}
