//! The smaller creature builders (`aive_core::mesh::{tardigrade, ...}`), each one call that builds a whole body and leaves its
//! vertices in native memory, read as [`MeshChunks`] like the Antagonist's.

use super::{bad_batch, FfiError, MeshChunks};
use aive_core::mesh::{self, queen, tardigrade};
use std::sync::Arc;

fn finish(sink: mesh::VertexSink) -> Arc<MeshChunks> {
    let floats = sink.float_count() as u64;
    Arc::new(MeshChunks {
        chunks: sink.into_chunks(),
        floats,
        beads: Vec::new(),
    })
}

/// A body with a translucent part: its opaque vertices and its translucent ones (added to what is behind, never written to
/// depth), each in native memory.
#[derive(Debug, uniffi::Record)]
pub struct LayeredMesh {
    /// The opaque vertices.
    pub opaque: Arc<MeshChunks>,
    /// The translucent vertices.
    pub glass: Arc<MeshChunks>,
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

/// Builds the queen (`aive_core::mesh::queen`, Kotlin `SpatialMeshBuilder.queen`), the starburst where the links converge, in one
/// call: its position, radius, seed and blur scale, and the builder's detail (`keep_every`, 1, 2 or 3). The opaque core, hairs and
/// beads and the translucent halo, petals and rays come back as two meshes in native memory.
#[uniffi::export]
pub fn build_queen_mesh(
    x: f32,
    y: f32,
    z: f32,
    radius: f32,
    seed: i32,
    blur_scale: f32,
    keep_every: u32,
) -> Result<LayeredMesh, FfiError> {
    if keep_every == 0 {
        return Err(bad_batch("keep_every is at least 1"));
    }
    let (mut opaque, mut glass) = (mesh::VertexSink::new(), mesh::VertexSink::new());
    queen::build(
        &queen::Queen {
            position: [x, y, z],
            radius,
            seed,
            blur_scale,
            keep_every: keep_every as usize,
        },
        &mut opaque,
        &mut glass,
    );
    Ok(LayeredMesh {
        opaque: finish(opaque),
        glass: finish(glass),
    })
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

    #[test]
    fn a_queen_comes_back_as_two_whole_meshes_and_zero_detail_is_refused() {
        let mesh = build_queen_mesh(0.0, 0.0, 0.0, 0.4, 9, 1.0, 1).unwrap();
        assert!(mesh.opaque.float_count() > 0 && mesh.opaque.float_count().is_multiple_of(16));
        assert!(mesh.glass.float_count() > mesh.opaque.float_count());
        assert!(build_queen_mesh(0.0, 0.0, 0.0, 0.4, 9, 1.0, 0).is_err());
    }
}
