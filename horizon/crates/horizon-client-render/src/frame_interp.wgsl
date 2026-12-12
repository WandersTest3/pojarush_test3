// PR GGTU's frame generation (gfx/frame_interp.rs): a frame shown between two
// real ones. Each of its pixels finds the point of the newest real frame's world
// that lands there seen from the in-between camera, through that frame's depth;
// where the newest frame does not reach, the previous one's view of the point.
// What moves by itself (mobs, clouds, glass, particles) is found by matching blocks of
// the newest frame in the previous one, once the camera's own move is taken out.
// Whatever is held close to the camera (the arms) stays as the real frame drew it.
// Pixels the hand, the HUD or a screen effect covered stay as the real frame drew them.
struct Interp {
    // The newest real frame's clip space to the generated frame's.
    to_mid: mat4x4<f32>,
    // The newest real frame's clip space to the previous real frame's.
    to_prev: mat4x4<f32>,
    blend: vec4<f32>,
};
@group(0) @binding(0) var current: texture_2d<f32>;
@group(0) @binding(1) var previous: texture_2d<f32>;
@group(0) @binding(2) var shown: texture_2d<f32>;
@group(0) @binding(3) var depth: texture_2d<f32>;
@group(0) @binding(4) var smp: sampler;
@group(0) @binding(5) var<uniform> interp: Interp;
@group(0) @binding(6) var motion: texture_2d<f32>;

const BLOCK: f32 = 8.0;
const RANGE: i32 = 6;
const STEP: f32 = 2.0;

struct InterpOut {
    @builtin(position) clip: vec4<f32>,
    @location(0) uv: vec2<f32>,
};

@vertex fn vs_interp(@builtin(vertex_index) i: u32) -> InterpOut {
    let p = vec2<f32>(f32((i << 1u) & 2u), f32(i & 2u));
    var out: InterpOut;
    out.clip = vec4(p * 2.0 - 1.0, 0.0, 1.0);
    out.uv = vec2(p.x, 1.0 - p.y);
    return out;
}

fn depth_at(uv: vec2<f32>) -> f32 {
    let size = vec2<i32>(textureDimensions(depth));
    let p = clamp(vec2<i32>(floor(uv * vec2<f32>(size))), vec2(0), size - 1);
    return textureLoad(depth, p, 0).x;
}

fn to_ndc(uv: vec2<f32>) -> vec2<f32> {
    return vec2(uv.x * 2.0 - 1.0, 1.0 - uv.y * 2.0);
}

fn to_uv(clip: vec4<f32>) -> vec2<f32> {
    let n = clip.xy / clip.w;
    return vec2(n.x * 0.5 + 0.5, 0.5 - n.y * 0.5);
}

fn is_near(d: f32) -> bool {
    return (d - interp.blend.y) * interp.blend.z < 0.0;
}

fn inside(uv: vec2<f32>) -> bool {
    return all(uv == clamp(uv, vec2(0.0), vec2(1.0)));
}

@fragment fn fs_interp(in: InterpOut) -> @location(0) vec4<f32> {
    let q = vec2<i32>(floor(in.clip.xy));
    // Colour alone: passes over the world may rewrite the alpha (the emissive mark)
    // without drawing anything.
    let drawn = textureLoad(shown, q, 0);
    if any(drawn.rgb != textureLoad(current, q, 0).rgb) {
        return drawn;
    }
    if is_near(depth_at(in.uv)) {
        return textureLoad(current, q, 0);
    }
    // The point of the real frame whose move lands on this pixel: start here and
    // step by what is still missing.
    var s = in.uv;
    for (var i = 0; i < 4; i++) {
        let moved = to_uv(interp.to_mid * vec4(to_ndc(s), depth_at(s), 1.0));
        s += in.uv - moved;
    }
    let z = depth_at(s);
    if inside(s) {
        if is_near(z) {
            return textureSampleLevel(previous, smp, in.uv, 0.0);
        }
        let cells = vec2<f32>(textureDimensions(motion));
        let size = vec2<f32>(textureDimensions(current));
        let m = textureSampleLevel(motion, smp, s * size / (BLOCK * cells), 0.0).xy;
        let step = (m * f32(2 * RANGE) - f32(RANGE)) * STEP / size;
        let at = clamp(s - step * (1.0 - interp.blend.x), vec2(0.0), vec2(1.0));
        if interp.blend.w <= 0.0 {
            return textureSampleLevel(current, smp, at, 0.0);
        }
        var vel = step;
        let back = interp.to_prev * vec4(to_ndc(s), z, 1.0);
        if back.w > 0.0 {
            vel += to_uv(back) - s;
        }
        var sum = vec4(0.0);
        for (var k = 0; k < 5; k++) {
            let o = (f32(k) - 2.0) * 0.25;
            sum += textureSampleLevel(current, smp, clamp(at + vel * interp.blend.w * o, vec2(0.0), vec2(1.0)), 0.0);
        }
        return sum / 5.0;
    }
    let before = interp.to_prev * vec4(to_ndc(s), z, 1.0);
    let t = to_uv(before);
    if before.w > 0.0 && inside(t) {
        return textureSampleLevel(previous, smp, t, 0.0);
    }
    return textureSampleLevel(current, smp, clamp(s, vec2(0.0), vec2(1.0)), 0.0);
}

fn luma(c: vec3<f32>) -> f32 {
    return dot(c, vec3(0.299, 0.587, 0.114));
}

@fragment fn fs_motion(in: InterpOut) -> @location(0) vec4<f32> {
    let size = vec2<f32>(textureDimensions(current));
    let block = floor(in.clip.xy);
    let center = (block * BLOCK + BLOCK * 0.5) / size;
    var now: array<f32, 16>;
    var back: array<vec2<f32>, 16>;
    for (var k = 0; k < 16; k++) {
        let o = vec2(f32(k % 4) * 2.0 - 3.0, f32(k / 4) * 2.0 - 3.0);
        let at = center + o / size;
        now[k] = luma(textureSampleLevel(current, smp, at, 0.0).rgb);
        let before = interp.to_prev * vec4(to_ndc(at), depth_at(at), 1.0);
        back[k] = at;
        if before.w > 0.0 {
            back[k] = to_uv(before);
        }
    }
    var cost0 = 0.0;
    for (var k = 0; k < 16; k++) {
        cost0 += abs(now[k] - luma(textureSampleLevel(previous, smp, back[k], 0.0).rgb));
    }
    var best = cost0 * 0.5 - 0.12;
    var found = vec2(0, 0);
    for (var dy = -RANGE; dy <= RANGE; dy++) {
        for (var dx = -RANGE; dx <= RANGE; dx++) {
            if dx == 0 && dy == 0 {
                continue;
            }
            let shift = vec2(f32(dx), f32(dy)) * STEP / size;
            var cost = 0.0;
            for (var k = 0; k < 16; k++) {
                cost += abs(now[k] - luma(textureSampleLevel(previous, smp, back[k] + shift, 0.0).rgb));
            }
            if cost < best {
                best = cost;
                found = vec2(dx, dy);
            }
        }
    }
    return vec4((vec2<f32>(found) + f32(RANGE)) / f32(2 * RANGE), 0.0, 1.0);
}
