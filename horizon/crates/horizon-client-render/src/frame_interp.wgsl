// PR GGTU's frame generation (gfx/frame_interp.rs): a picture shown between two
// real frames. Each of its pixels finds, through the newest real frame's depth, the
// point of that frame's world that lands there seen from the in-between camera; where
// the newest frame does not see it (it was off screen, or behind the arms), the point
// of the previous frame's world, through that frame's own depth.
// What moves by itself (mobs, clouds, glass, particles) is found by matching blocks of
// the newest frame in the previous one, once the camera's own move is taken out.
// Pixels the HUD covered, and whatever is held close to the camera (the arms), stay
// as the real frame drew them.
struct Interp {
    // The newest real frame's clip space to the generated frame's.
    to_mid: mat4x4<f32>,
    prev_to_mid: mat4x4<f32>,
    // The newest real frame's clip space to the previous real frame's.
    to_prev: mat4x4<f32>,
    params: vec4<f32>,
};
@group(0) @binding(0) var current: texture_2d<f32>;
@group(0) @binding(1) var previous: texture_2d<f32>;
@group(0) @binding(2) var shown: texture_2d<f32>;
@group(0) @binding(3) var depth: texture_2d<f32>;
@group(0) @binding(4) var smp: sampler;
@group(0) @binding(5) var<uniform> interp: Interp;
@group(0) @binding(6) var motion: texture_2d<f32>;
@group(0) @binding(7) var depth_prev: texture_2d<f32>;
@group(0) @binding(8) var source_depth: texture_2d<f32>;
@group(0) @binding(9) var pack_depth: texture_2d<f32>;

const BLOCK: f32 = 16.0;
const STILL: f32 = 0.4;
const BETTER: f32 = 0.4;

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

fn depth_in(tex: texture_2d<f32>, uv: vec2<f32>) -> f32 {
    let size = vec2<i32>(textureDimensions(tex));
    let p = clamp(vec2<i32>(floor(uv * vec2<f32>(size))), vec2(0), size - 1);
    return textureLoad(tex, p, 0).x;
}

fn to_ndc(uv: vec2<f32>) -> vec2<f32> {
    return vec2(uv.x * 2.0 - 1.0, 1.0 - uv.y * 2.0);
}

fn to_uv(clip: vec4<f32>) -> vec2<f32> {
    if clip.w <= 0.0 {
        return vec2(-4.0);
    }
    let n = clip.xy / clip.w;
    return vec2(n.x * 0.5 + 0.5, 0.5 - n.y * 0.5);
}

fn is_near(d: f32) -> bool {
    return (d - interp.params.y) * interp.params.z < 0.0;
}

fn inside(uv: vec2<f32>) -> bool {
    return all(uv >= vec2(0.0)) && all(uv <= vec2(1.0));
}

// The depth buffer's value for nothing drawn (the sky).
fn far_depth() -> f32 {
    return select(0.0, 1.0, interp.params.z > 0.0);
}

// How far `d` is from the sky in the depth buffer: larger is nearer the camera, and
// 0 is the sky itself. Small numbers keep their precision in a half float.
fn from_far(d: f32) -> f32 {
    return abs(far_depth() - d);
}

// The move of the thing in `s`'s block, for a point `z` deep: only what is as near as the
// block's moving thing moves with it, so the ground and the sky around a mob stay still
// instead of being dragged along (the "aura").
fn block_motion(s: vec2<f32>) -> vec4<f32> {
    let cells = vec2<i32>(textureDimensions(motion));
    let size = vec2<f32>(textureDimensions(current));
    let cell = clamp(vec2<i32>(floor(s * size / BLOCK)), vec2(0), cells - 1);
    let m = textureLoad(motion, cell, 0);
    return vec4((m.xy * 20.0 - 10.0) * 2.0 / size, m.z, 0.0);
}

fn object_motion(s: vec2<f32>, z: f32) -> vec2<f32> {
    let m = block_motion(s);
    if m.z <= 0.0 || from_far(z) < m.z * 0.9 {
        return vec2(0.0);
    }
    return m.xy;
}

// Where the newest frame's point at `s`, `z` deep, is in the picture.
fn landing(s: vec2<f32>, z: f32) -> vec2<f32> {
    let camera = to_uv(interp.to_mid * vec4(to_ndc(s), z, 1.0));
    return camera + object_motion(s, z) * (1.0 - interp.params.x);
}

fn landing_prev(p: vec2<f32>, z: f32) -> vec2<f32> {
    return to_uv(interp.prev_to_mid * vec4(to_ndc(p), z, 1.0));
}

@fragment fn fs_interp(in: InterpOut) -> @location(0) vec4<f32> {
    let q = vec2<i32>(floor(in.clip.xy));
    // Colour alone: passes over the world may rewrite the alpha (the emissive mark)
    // without drawing anything.
    let drawn = textureLoad(shown, q, 0);
    let here = textureLoad(current, q, 0);
    if any(drawn.rgb != here.rgb) {
        return drawn;
    }
    // A still camera and nothing moving in this pixel's block: the newest frame as it is.
    let m = block_motion(in.uv);
    if interp.params.w > 0.0 && m.z <= 0.0 {
        return here;
    }
    var z = depth_in(depth, in.uv);
    if is_near(z) {
        return here;
    }
    let size = vec2<f32>(textureDimensions(current));
    // The point of the newest frame whose move lands on this pixel: start here and
    // step by what is still missing.
    // Three steps at most, written out: a loop here stops some Mali compilers.
    // The moving thing of this pixel's block, carried here: it is in front of what it
    // uncovers, so it is drawn when it is there.
    if m.z > 0.0 {
        let o = in.uv - m.xy * (1.0 - interp.params.x);
        let zo = depth_in(depth, o);
        let lands = to_uv(interp.to_mid * vec4(to_ndc(o), zo, 1.0)) + m.xy * (1.0 - interp.params.x);
        if inside(o) && !is_near(zo) && from_far(zo) >= m.z * 0.9
            && all(abs(lands - in.uv) * size < vec2(1.5)) {
            return textureSampleLevel(current, smp, o, 0.0);
        }
    }
    var s = in.uv;
    var miss = landing(s, z) - in.uv;
    if any(abs(miss) * size >= vec2(0.25)) {
        s -= miss;
        z = depth_in(depth, s);
        miss = landing(s, z) - in.uv;
    }
    if any(abs(miss) * size >= vec2(0.25)) {
        s -= miss;
        z = depth_in(depth, s);
        miss = landing(s, z) - in.uv;
    }
    if any(abs(miss) * size >= vec2(0.25)) {
        s -= miss;
        z = depth_in(depth, s);
        miss = landing(s, z) - in.uv;
    }
    let seen = inside(s) && !is_near(z);
    if seen && all(abs(miss) * size < vec2(1.5)) {
        return textureSampleLevel(current, smp, s, 0.0);
    }
    var p = in.uv;
    var zp = depth_in(depth_prev, p);
    var missp = landing_prev(p, zp) - in.uv;
    if any(abs(missp) * size >= vec2(0.25)) {
        p -= missp;
        zp = depth_in(depth_prev, p);
        missp = landing_prev(p, zp) - in.uv;
    }
    if any(abs(missp) * size >= vec2(0.25)) {
        p -= missp;
        zp = depth_in(depth_prev, p);
        missp = landing_prev(p, zp) - in.uv;
    }
    if any(abs(missp) * size >= vec2(0.25)) {
        p -= missp;
        zp = depth_in(depth_prev, p);
        missp = landing_prev(p, zp) - in.uv;
    }
    // The previous frame fills what the newest one does not show: off screen, behind the
    // arms, or behind something nearer that has moved away. A point of the previous frame
    // nearer than what the newest frame has there is something that has moved since (a mob):
    // taking it would draw a second, ghost copy of it.
    let behind = !seen || from_far(zp) <= from_far(z) * 1.05;
    if inside(p) && all(abs(missp) * size < vec2(1.5)) && !is_near(zp) && behind {
        return textureSampleLevel(previous, smp, p, 0.0);
    }
    if seen {
        return textureSampleLevel(current, smp, s, 0.0);
    }
    return here;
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
    var cost0 = 0.0;
    var held = 0;
    // The nearest point of the block (the sky is 0): what a found move belongs to.
    var nearest = 0.0;
    for (var k = 0; k < 16; k++) {
        let o = vec2(f32(k % 4) * 4.0 - 6.0, f32(k / 4) * 4.0 - 6.0);
        let at = center + o / size;
        now[k] = luma(textureSampleLevel(current, smp, at, 0.0).rgb);
        let z = depth_in(depth, at);
        if is_near(z) {
            held += 1;
        } else {
            nearest = max(nearest, from_far(z));
        }
        back[k] = to_uv(interp.to_prev * vec4(to_ndc(at), z, 1.0));
        cost0 += abs(now[k] - luma(textureSampleLevel(previous, smp, back[k], 0.0).rgb));
    }
    let still = vec4(0.5, 0.5, 0.0, 1.0);
    // Sky only, the arms, or nothing changed: nothing to search.
    if nearest <= 0.0 || held >= 8 || cost0 <= STILL {
        return still;
    }
    var best = cost0 * BETTER;
    var found = vec2(0, 0);
    var coarse = vec2(0.0);
    // A match this close cannot be beaten by much: the rest of the search is skipped.
    let enough = cost0 * 0.05;
    for (var dy = -3; dy <= 3; dy++) {
        if best <= enough {
            break;
        }
        for (var dx = -3; dx <= 3; dx++) {
            if (dx == 0 && dy == 0) || best <= enough {
                continue;
            }
            let shift = vec2(f32(dx), f32(dy)) * 4.0 / size;
            var cost = 0.0;
            for (var k = 0; k < 16; k++) {
                cost += abs(now[k] - luma(textureSampleLevel(previous, smp, back[k] + shift, 0.0).rgb));
            }
            if cost < best {
                best = cost;
                coarse = vec2(f32(dx), f32(dy)) * 4.0;
                found = vec2(dx, dy) * 2;
            }
        }
    }
    if all(found == vec2(0, 0)) {
        return still;
    }
    var fine = vec2(0, 0);
    for (var dy = -1; dy <= 1; dy++) {
        for (var dx = -1; dx <= 1; dx++) {
            if dx == 0 && dy == 0 {
                continue;
            }
            let shift = (coarse + vec2(f32(dx), f32(dy)) * 2.0) / size;
            var cost = 0.0;
            for (var k = 0; k < 16; k++) {
                cost += abs(now[k] - luma(textureSampleLevel(previous, smp, back[k] + shift, 0.0).rgb));
            }
            if cost < best {
                best = cost;
                fine = vec2(dx, dy);
            }
        }
    }
    found += fine;
    if all(found == vec2(0, 0)) {
        return still;
    }
    return vec4((vec2<f32>(clamp(found, vec2(-10), vec2(10))) + 10.0) / 20.0, nearest, 1.0);
}

@fragment fn fs_depth(in: InterpOut) -> @location(0) vec4<f32> {
    let size = vec2<i32>(textureDimensions(source_depth));
    let at = min(vec2<i32>(floor(in.clip.xy)), size - 1);
    return vec4(textureLoad(source_depth, at, 0).x, 0.0, 0.0, 0.0);
}

@fragment fn fs_depth_pack(in: InterpOut) -> @location(0) vec4<f32> {
    let size = vec2<i32>(textureDimensions(source_depth));
    let at = min(vec2<i32>(floor(in.clip.xy)), size - 1);
    let own = textureLoad(source_depth, at, 0).x;
    let psize = vec2<i32>(textureDimensions(pack_depth));
    let uv = (vec2<f32>(at) + 0.5) / vec2<f32>(size);
    let row = psize.y - 1 - i32(uv.y * f32(psize.y));
    let pp = clamp(vec2<i32>(i32(uv.x * f32(psize.x)), row), vec2(0), psize - 1);
    let pack = 1.0 - textureLoad(pack_depth, pp, 0).x;
    return vec4(max(own, pack), 0.0, 0.0, 0.0);
}
