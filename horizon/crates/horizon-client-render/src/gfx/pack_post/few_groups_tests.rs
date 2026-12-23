//! Pojarush: packs on a GPU that binds fewer sets than the pack's programs name (phones: four).

use std::io::{Cursor, Write as _};

use super::destination_tests::Fixture;
use super::*;

const VERTEX: &str = "#version 120\nvoid main() { gl_Position=ftransform(); }\n";

fn pack(shaders: &[(&str, &str)]) -> Post {
    let mut zip = zip::ZipWriter::new(Cursor::new(Vec::new()));
    for (name, source) in shaders.iter().copied().chain([
        ("shaders.properties", "bufferObject.2=16\n"),
        ("final.vsh", VERTEX),
        ("composite.vsh", VERTEX),
    ]) {
        zip.start_file(
            format!("shaders/{name}"),
            zip::write::SimpleFileOptions::default(),
        )
        .unwrap();
        zip.write_all(source.as_bytes()).unwrap();
    }
    let pack = horizon_shaders::Pack::from_zip_bytes(
        "few-bind-groups",
        zip.finish().unwrap().into_inner(),
    )
    .unwrap();
    let mut macros = horizon_shaders::Macros::standard();
    let (properties, _) = horizon_shaders::read_properties(&pack, &mut macros);
    horizon_shaders::load_post(&pack, "", &properties, &macros, &Default::default())
}

fn fixture(groups: u32) -> Option<Fixture> {
    let adapter = crate::gfx::test_gpu::adapter()?;
    let mut limits = adapter.limits();
    limits.max_bind_groups = groups;
    let (device, queue) = crate::gfx::test_gpu::request_device(
        &adapter,
        &wgpu::DeviceDescriptor {
            required_limits: limits,
            ..Default::default()
        },
    )?;
    Some(Fixture {
        adapter,
        device,
        queue,
    })
}

const FINAL: &str = "#version 430 compatibility\nlayout(std430,binding=2) buffer State { uint v[]; };\nuniform sampler2D colortex1;\nvoid main(){gl_FragColor=vec4(0.0, v[0]==7u?1.0:0.0, texelFetch(colortex1,ivec2(0),0).b, 1.0);}\n";

#[test]
fn a_compute_and_its_readers_fit_four_bind_groups() {
    let Some(gpu) = fixture(4) else { return };
    let post = pack(&[
        (
            "composite.csh",
            "#version 430\nlayout(local_size_x=1) in;\nconst ivec3 workGroups=ivec3(1);\nlayout(std430,binding=2) buffer State { uint v[]; };\nlayout(rgba8) writeonly uniform image2D colorimg1;\nvoid main(){v[0]=7u;imageStore(colorimg1,ivec2(0),vec4(0,0,1,1));}\n",
        ),
        ("final.fsh", FINAL),
    ]);
    let mut post = gpu.build(post);
    assert_eq!(gpu.render(&mut post, [8, 8])[0], [0, 255, 255, 255]);
}

#[test]
fn storage_buffers_join_the_textures_where_no_set_is_free() {
    let Some(gpu) = fixture(1) else { return };
    let post = pack(&[
        (
            "composite.fsh",
            "#version 430 compatibility\nlayout(std430,binding=2) buffer State { uint v[]; };\n/* DRAWBUFFERS:1 */\nvoid main(){v[0]=7u;gl_FragColor=vec4(0,0,1,1);}\n",
        ),
        ("final.fsh", FINAL),
    ]);
    let mut post = gpu.build(post);
    assert_eq!(gpu.render(&mut post, [8, 8])[0], [0, 255, 255, 255]);
}
