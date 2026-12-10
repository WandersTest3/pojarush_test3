// Horizon's world post pass: the world, rendered at the resolution scale,
// copied (bilinear) or anti-aliased with FXAA onto the screen before the
// hand and HUD. Only used when a non-vanilla setting asks for it.
@group(0) @binding(0) var world: texture_2d<f32>;
@group(0) @binding(1) var world_sampler: sampler;

struct PostOut {
    @builtin(position) clip: vec4<f32>,
    @location(0) uv: vec2<f32>,
};

@vertex fn vs_post(@builtin(vertex_index) i: u32) -> PostOut {
    let p = vec2<f32>(f32((i << 1u) & 2u), f32(i & 2u));
    var out: PostOut;
    out.clip = vec4(p * 2.0 - 1.0, 0.0, 1.0);
    out.uv = vec2(p.x, 1.0 - p.y);
    return out;
}

override STEPS: f32 = 0.0;

fn posterize(c: vec4<f32>) -> vec4<f32> {
    if STEPS < 2.0 {
        return c;
    }
    let n = STEPS - 1.0;
    return vec4(floor(clamp(c.rgb, vec3(0.0), vec3(1.0)) * n + 0.5) / n, c.a);
}

// Sharpening after the world is scaled to the screen (PR GGTU), 0 to 1: off at 0.
override SHARP: f32 = 0.0;

@fragment fn fs_copy(in: PostOut) -> @location(0) vec4<f32> {
    // One screen pixel in uv: the pass covers the screen with one triangle.
    let px = vec2(abs(dpdx(in.uv.x)), abs(dpdy(in.uv.y)));
    // The alpha carries the emissive mark through to HDR output (hdr.wgsl).
    let c = textureSampleLevel(world, world_sampler, in.uv, 0.0);
    if SHARP <= 0.0 {
        return posterize(c);
    }
    return posterize(sharpen(in.uv, px, c));
}

// Lifts what sets a pixel apart from its four neighbours, less where the
// neighbourhood already holds a hard edge (no halos), and never by more than
// half of the neighbourhood's own range (no ringing).
fn sharpen(uv: vec2<f32>, px: vec2<f32>, c: vec4<f32>) -> vec4<f32> {
    let n = textureSampleLevel(world, world_sampler, uv - vec2(0.0, px.y), 0.0).rgb;
    let s = textureSampleLevel(world, world_sampler, uv + vec2(0.0, px.y), 0.0).rgb;
    let w = textureSampleLevel(world, world_sampler, uv - vec2(px.x, 0.0), 0.0).rgb;
    let e = textureSampleLevel(world, world_sampler, uv + vec2(px.x, 0.0), 0.0).rgb;
    let lo = min(c.rgb, min(min(n, s), min(w, e)));
    let hi = max(c.rgb, max(max(n, s), max(w, e)));
    let detail = c.rgb - 0.25 * (n + s + w + e);
    let edge = smoothstep(0.08, 0.45, luma(hi) - luma(lo));
    let amount = SHARP * 1.75 * (1.0 - 0.7 * edge);
    let limit = 0.5 * (hi - lo);
    return vec4(max(c.rgb + clamp(detail * amount, -limit, limit), vec3(0.0)), c.a);
}

fn luma(c: vec3<f32>) -> f32 {
    return dot(c, vec3(0.299, 0.587, 0.114));
}

// FXAA 3.11 (console quality): blend along the local edge direction.
@fragment fn fs_fxaa(in: PostOut) -> @location(0) vec4<f32> {
    return posterize(fxaa(in));
}

fn fxaa(in: PostOut) -> vec4<f32> {
    let texel = 1.0 / vec2<f32>(textureDimensions(world));
    let centre = textureSampleLevel(world, world_sampler, in.uv, 0.0);
    let rgb_m = centre.rgb;
    let nw = luma(textureSampleLevel(world, world_sampler, in.uv + vec2(-0.5, -0.5) * texel, 0.0).rgb);
    let ne = luma(textureSampleLevel(world, world_sampler, in.uv + vec2(0.5, -0.5) * texel, 0.0).rgb);
    let sw = luma(textureSampleLevel(world, world_sampler, in.uv + vec2(-0.5, 0.5) * texel, 0.0).rgb);
    let se = luma(textureSampleLevel(world, world_sampler, in.uv + vec2(0.5, 0.5) * texel, 0.0).rgb);
    let m = luma(rgb_m);
    let lo = min(m, min(min(nw, ne), min(sw, se)));
    let hi = max(m, max(max(nw, ne), max(sw, se)));
    if hi - lo < max(0.0312, hi * 0.125) {
        return centre;
    }
    var dir = vec2(-((nw + ne) - (sw + se)), (nw + sw) - (ne + se));
    let reduce = max((nw + ne + sw + se) * 0.25 * 0.125, 1.0 / 128.0);
    let scale = 1.0 / (min(abs(dir.x), abs(dir.y)) + reduce);
    dir = clamp(dir * scale, vec2(-8.0), vec2(8.0)) * texel;
    let a = 0.5 * (textureSampleLevel(world, world_sampler, in.uv + dir * (1.0 / 3.0 - 0.5), 0.0).rgb
        + textureSampleLevel(world, world_sampler, in.uv + dir * (2.0 / 3.0 - 0.5), 0.0).rgb);
    let b = a * 0.5 + 0.25 * (textureSampleLevel(world, world_sampler, in.uv - dir * 0.5, 0.0).rgb
        + textureSampleLevel(world, world_sampler, in.uv + dir * 0.5, 0.0).rgb);
    let lb = luma(b);
    if lb < lo || lb > hi {
        return vec4(a, centre.a);
    }
    return vec4(b, centre.a);
}

// TAA (`world_post.rs`): blend this frame into the history, reprojected from the
// depth buffer through the camera's motion and clamped to this frame's 3x3
// neighbourhood so that what moved or appeared does not ghost.
struct Taa {
    reproject: mat4x4<f32>,
    // xy: this frame's jitter in clip space; z: 1 when the history is unusable.
    jitter: vec4<f32>,
};
@group(0) @binding(2) var history: texture_2d<f32>;
@group(0) @binding(3) var depth: texture_2d<f32>;
@group(0) @binding(4) var<uniform> taa: Taa;

// Catmull-Rom over the history in 5 bilinear taps: sharper than one under motion.
fn sample_history(uv: vec2<f32>) -> vec3<f32> {
    let size = vec2<f32>(textureDimensions(history));
    let pos = uv * size;
    let centre = floor(pos - 0.5) + 0.5;
    let f = pos - centre;
    let w0 = f * (-0.5 + f * (1.0 - 0.5 * f));
    let w1 = 1.0 + f * f * (-2.5 + 1.5 * f);
    let w2 = f * (0.5 + f * (2.0 - 1.5 * f));
    let w3 = f * f * (-0.5 + 0.5 * f);
    let w12 = w1 + w2;
    let t0 = (centre - 1.0) / size;
    let t3 = (centre + 2.0) / size;
    let t12 = (centre + w2 / w12) / size;
    let c = textureSampleLevel(history, world_sampler, vec2(t12.x, t0.y), 0.0).rgb * (w12.x * w0.y)
        + textureSampleLevel(history, world_sampler, vec2(t0.x, t12.y), 0.0).rgb * (w0.x * w12.y)
        + textureSampleLevel(history, world_sampler, t12, 0.0).rgb * (w12.x * w12.y)
        + textureSampleLevel(history, world_sampler, vec2(t3.x, t12.y), 0.0).rgb * (w3.x * w12.y)
        + textureSampleLevel(history, world_sampler, vec2(t12.x, t3.y), 0.0).rgb * (w12.x * w3.y);
    let weight = w12.x * w0.y + w0.x * w12.y + w12.x * w12.y + w3.x * w12.y + w12.x * w3.y;
    return max(c / weight, vec3(0.0));
}

fn to_ycocg(c: vec3<f32>) -> vec3<f32> {
    return vec3(
        0.25 * c.r + 0.5 * c.g + 0.25 * c.b,
        0.5 * c.r - 0.5 * c.b,
        -0.25 * c.r + 0.5 * c.g - 0.25 * c.b,
    );
}

fn from_ycocg(c: vec3<f32>) -> vec3<f32> {
    return vec3(c.x + c.y - c.z, c.x + c.z, c.x - c.y - c.z);
}

// Pulls `p` along the line to the box's centre until it is inside the box:
// unlike a per-channel clamp, the colour keeps its hue.
fn clip_to_box(lo: vec3<f32>, hi: vec3<f32>, p: vec3<f32>) -> vec3<f32> {
    let centre = 0.5 * (lo + hi);
    let half = 0.5 * (hi - lo) + vec3(1e-5);
    let v = p - centre;
    let a = abs(v / half);
    let m = max(a.x, max(a.y, a.z));
    if m > 1.0 {
        return centre + v / m;
    }
    return p;
}

// It runs at the history's size, which upscaling makes larger than the world's.
// The history is unjittered: each output pixel takes the world pixel whose
// jittered sample lands nearest its centre, weighted by how near it lands.
// The history is clipped to a box around the 3x3 neighbourhood's mean, as wide
// as its spread allows: wider while the view holds still (no flicker), tighter
// while it moves (no ghosts). Both are mixed with weights that shrink with
// brightness, so that one bright pixel does not flash in and out.
@fragment fn fs_taa(in: PostOut) -> @location(0) vec4<f32> {
    let size = vec2<f32>(textureDimensions(world));
    // The jitter moved the scene by `jitter` in clip space: where this pixel's
    // point was drawn, in world pixels.
    let drawn = (in.uv + taa.jitter.xy * vec2(0.5, -0.5)) * size;
    let last = vec2<i32>(size) - 1;
    let p = clamp(vec2<i32>(floor(drawn)), vec2(0), last);
    let centre = textureLoad(world, p, 0);
    let current = to_ycocg(centre.rgb);
    var lo = current;
    var hi = current;
    var sum = vec3(0.0);
    var squares = vec3(0.0);
    // Reversed depth: the nearest of the 3x3 is the largest, and its motion keeps
    // the edges of what is in front from trailing.
    var near = 0.0;
    for (var y = -1; y <= 1; y++) {
        for (var x = -1; x <= 1; x++) {
            let q = clamp(p + vec2(x, y), vec2(0), last);
            let c = to_ycocg(textureLoad(world, q, 0).rgb);
            lo = min(lo, c);
            hi = max(hi, c);
            sum += c;
            squares += c * c;
            near = max(near, textureLoad(depth, q, 0).x);
        }
    }
    let ndc = vec2(in.uv.x * 2.0 - 1.0, 1.0 - in.uv.y * 2.0);
    let previous = taa.reproject * vec4(ndc, near, 1.0);
    let uv = vec2(0.5, -0.5) * previous.xy / previous.w + 0.5;
    if taa.jitter.z > 0.0 || any(uv != clamp(uv, vec2(0.0), vec2(1.0))) {
        return vec4(centre.rgb, centre.a);
    }
    let output = vec2<f32>(textureDimensions(history));
    let motion = length((uv - in.uv) * output);
    let moving = saturate(motion / 4.0);
    let mean = sum / 9.0;
    let spread = sqrt(max(squares / 9.0 - mean * mean, vec3(0.0)));
    let gamma = mix(1.25, 0.75, moving);
    let box_lo = max(mean - gamma * spread, lo);
    let box_hi = min(mean + gamma * spread, hi);
    let past = clip_to_box(box_lo, box_hi, to_ycocg(sample_history(uv)));
    // How far the sample landed from this pixel's centre, in output pixels: a
    // Gaussian of it scales the new frame's share, so that frames whose sample
    // fell far away (most of them when upscaling) barely move the pixel. What
    // moves takes a little more of the new frame, so it blurs less.
    let off = (drawn - (vec2<f32>(p) + 0.5)) * output / size;
    let share = mix(0.1, 0.18, saturate(motion / 8.0)) * exp(-2.0 * dot(off, off));
    let w_new = share / (1.0 + max(current.x, 0.0));
    let w_past = (1.0 - share) / (1.0 + max(past.x, 0.0));
    let mixed = (current * w_new + past * w_past) / (w_new + w_past);
    // The alpha carries the emissive mark through to HDR output (hdr.wgsl).
    return vec4(max(from_ycocg(mixed), vec3(0.0)), centre.a);
}
