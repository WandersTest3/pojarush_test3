//! Source fixes for packs whose programs ask more of the GPU than phones give.

const SHARED: &str = "shared vec3 shared_memory[256][9];";
const FIRST: &str = "    for (uint band = 0u; band < 9u; ++band) {\n        shared_memory[i][band]";
const LAST: &str = "#undef PARALLEL_REDUCTION_ITER\n";
const ITER: &str = "PARALLEL_REDUCTION_ITER(128u)";

const SHARED_FIXED: &str = "shared vec3 shared_memory[1][9];\nshared float hz_sm_x[2304];\nshared float hz_sm_y[2304];\nshared float hz_sm_z[2304];";

const REDUCTION_FIXED: &str = "    for (uint band = 0u; band < 9u; ++band) {
        vec3 hz_v = radiance * coeff[band / 3u][band % 3u] * (tau / float(sample_count));
        hz_sm_x[band * 256u + i] = hz_v.x;
        hz_sm_y[band * 256u + i] = hz_v.y;
        hz_sm_z[band * 256u + i] = hz_v.z;
    }

    barrier();

    if (i < 9u) {
        vec3 hz_total = vec3(0.0);
        for (uint s = 0u; s < 256u; ++s) {
            hz_total += vec3(hz_sm_x[i * 256u + s], hz_sm_y[i * 256u + s], hz_sm_z[i * 256u + s]);
        }
        shared_memory[0][i] = hz_total;
    }

    barrier();
";

pub fn patch(path: &str, text: String) -> String {
    if !path.ends_with(".csh") || !text.contains(ITER) || !text.contains(SHARED) {
        return text;
    }
    let Some(start) = text.find(FIRST) else {
        return text;
    };
    let Some(end) = text.find(LAST).map(|e| e + LAST.len()) else {
        return text;
    };
    if end <= start {
        return text;
    }
    let mut out = String::with_capacity(text.len());
    out.push_str(&text[..start]);
    out.push_str(REDUCTION_FIXED);
    out.push_str(&text[end..]);
    out.replacen(SHARED, SHARED_FIXED, 1)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn photon_sky_sh_reduction_is_rewritten() {
        let src = format!(
            "{SHARED}\nvoid main() {{\n#else\n{FIRST}[band] = x;\n    }}\n    barrier();\n    {ITER}\n{LAST}#endif\n    if (i == 0u) {{ shared_memory[0][0]; }}\n}}\n"
        );
        let out = patch("program/d4a_generate_sky_sh.csh", src.clone());
        assert!(out.contains("hz_sm_x[2304]"));
        assert!(!out.contains(ITER));
        assert!(out.contains("shared_memory[0][i] = hz_total;"));
        assert!(out.contains("#endif\n    if (i == 0u)"));
        assert_eq!(patch("a.fsh", src.clone()), src);
    }

    #[test]
    fn other_programs_are_left_alone() {
        let src = "void main() {}\n".to_string();
        assert_eq!(patch("x.csh", src.clone()), src);
    }
}
