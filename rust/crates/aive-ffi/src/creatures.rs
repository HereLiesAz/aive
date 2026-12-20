//! The smaller creature builders (`aive_core::mesh::{tardigrade, ...}`), each one call that builds a whole body and leaves its
//! vertices in native memory, read as [`MeshChunks`] like the Antagonist's.

use super::{bad_batch, FfiError, MeshChunks};
use aive_core::mesh::{self, tardigrade};
use std::sync::Arc;

fn finish(sink: mesh::VertexSink) -> Arc<MeshChunks> {
    let floats = sink.float_count() as u64;
    Arc::new(MeshChunks {
        chunks: sink.into_chunks(),
        floats,
        beads: Vec::new(),
    })
}

/// Builds a memory clerk (`aive_core::mesh::tardigrade`, Kotlin `SpatialMeshBuilder.tardigrade`) in one call: its position,
/// radius, seed and blur scale, whether it is collecting (it carries the spores it is fetching), and the builder's detail
/// (`keep_every`, 1, 2 or 3). The opaque vertices stay in native memory and are read a chunk at a time.
#[uniffi::export]
#[allow(clippy::too_many_arguments)]
pub fn build_tardigrade_mesh(
    x: f32,
    y: f32,
    z: f32,
    radius: f32,
    seed: i32,
    blur_scale: f32,
    collecting: bool,
    keep_every: u32,
) -> Result<Arc<MeshChunks>, FfiError> {
    if keep_every == 0 {
        return Err(bad_batch("keep_every is at least 1"));
    }
    let mut sink = mesh::VertexSink::new();
    tardigrade::build(
        &tardigrade::Clerk {
            position: [x, y, z],
            radius,
            seed,
            blur_scale,
            collecting,
            keep_every: keep_every as usize,
        },
        &mut sink,
    );
    Ok(finish(sink))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_clerk_comes_back_in_whole_vertices_and_zero_detail_is_refused() {
        let mesh = build_tardigrade_mesh(0.0, 0.0, 0.0, 0.4, 9, 1.0, true, 1).unwrap();
        assert!(mesh.float_count() > 0 && mesh.float_count().is_multiple_of(16));
        assert!(build_tardigrade_mesh(0.0, 0.0, 0.0, 0.4, 9, 1.0, false, 0).is_err());
    }
}
