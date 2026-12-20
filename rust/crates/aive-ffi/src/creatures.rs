//! The smaller creature builders (`aive_core::mesh::{tardigrade, ...}`), each one call that builds a whole body and leaves its
//! vertices in native memory, read as [`MeshChunks`] like the Antagonist's.

use super::{bad_batch, FfiError, MeshChunks};
use aive_core::mesh::agent::{self, Genome, Signal};
use aive_core::mesh::{self, beads, queen, substrate, tardigrade, Detail};
use std::sync::Arc;

fn finish(sink: mesh::VertexSink) -> Arc<MeshChunks> {
    let floats = sink.float_count() as u64;
    Arc::new(MeshChunks {
        chunks: sink.into_chunks(),
        floats,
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

fn signal(n: i32) -> Result<Signal, FfiError> {
    match n {
        0 => Ok(Signal::Excitatory),
        1 => Ok(Signal::Inhibitory),
        2 => Ok(Signal::Modulatory),
        3 => Ok(Signal::Unclassified),
        _ => Err(bad_batch("a cell signal is 0 to 3")),
    }
}

/// Builds an agent (`aive_core::mesh::agent`, Kotlin `SpatialMeshBuilder.agent` and `plumedAgent`) in one call: its position, radius,
/// seed and blur scale; its genome if it has one (`has_genome`, then the body, arbor and tail seeds, the pigment `0..=3` and the accent
/// `0..=3` or `-1` for none; the ordinal of Kotlin's `SpatialCellSignal`); whether the world is built at Cinematic quality (more
/// hitchhikers); and the body's detail (`keep_every`, 1 Full, 2 Reduced, 3 Sparse). The opaque vertices and the translucent ones (veils,
/// the sail's and fan's glass, the hitchhikers' rims) come back as two meshes in native memory, read a chunk at a time.
#[uniffi::export]
#[allow(clippy::too_many_arguments)]
pub fn build_agent_mesh(
    x: f32,
    y: f32,
    z: f32,
    radius: f32,
    seed: i32,
    blur_scale: f32,
    has_genome: bool,
    body_seed: i32,
    arbor_seed: i32,
    tail_seed: i32,
    pigment: i32,
    accent: i32,
    cinematic: bool,
    keep_every: u32,
) -> Result<LayeredMesh, FfiError> {
    let detail = match keep_every {
        1 => Detail::Full,
        2 => Detail::Reduced,
        3 => Detail::Sparse,
        _ => return Err(bad_batch("keep_every is 1, 2 or 3")),
    };
    let genome = if has_genome {
        Some(Genome {
            body_seed,
            arbor_seed,
            tail_seed,
            pigment: signal(pigment)?,
            accent: if accent < 0 {
                None
            } else {
                Some(signal(accent)?)
            },
        })
    } else {
        None
    };
    let built = agent::build(&agent::Body {
        position: [x, y, z],
        radius,
        seed,
        blur_scale,
        genome,
        detail,
        cinematic,
    });
    Ok(LayeredMesh {
        opaque: finish(built.opaque),
        glass: finish(built.glass),
    })
}

/// Builds the selection marker (`aive_core::mesh::beads::marker`, Kotlin `SpatialMeshBuilder.marker`): three crossed rings about the
/// origin, whose optical anchor is the given position. `keep_every` is the builder's detail (1, 2 or 3).
#[uniffi::export]
pub fn build_marker_mesh(
    x: f32,
    y: f32,
    z: f32,
    radius: f32,
    blur_scale: f32,
    keep_every: u32,
) -> Result<Arc<MeshChunks>, FfiError> {
    if keep_every == 0 {
        return Err(bad_batch("keep_every is at least 1"));
    }
    let mut sink = mesh::VertexSink::new();
    beads::marker(
        &beads::Bead {
            position: [x, y, z],
            radius,
            blur_scale,
            keep_every: keep_every as usize,
        },
        &mut sink,
    );
    Ok(finish(sink))
}

/// Builds a spore bead (`aive_core::mesh::beads::spore_bead`, Kotlin `SpatialMeshBuilder.sporeBead`) of the given colour: the
/// opaque bead and its translucent halo.
#[uniffi::export]
#[allow(clippy::too_many_arguments)]
pub fn build_spore_bead_mesh(
    x: f32,
    y: f32,
    z: f32,
    radius: f32,
    blur_scale: f32,
    red: f32,
    green: f32,
    blue: f32,
) -> LayeredMesh {
    let (mut opaque, mut glass) = (mesh::VertexSink::new(), mesh::VertexSink::new());
    beads::spore_bead(
        &beads::Bead {
            position: [x, y, z],
            radius,
            blur_scale,
            keep_every: 1,
        },
        [red, green, blue],
        &mut opaque,
        &mut glass,
    );
    LayeredMesh {
        opaque: finish(opaque),
        glass: finish(glass),
    }
}

/// The near biosphere's layout (`aive_core::mesh::substrate`, Kotlin `substrateLayout`): the points to keep clear (`exclusions`, x, y, z
/// each) and the launch seed in, [`substrate::CELL_FLOATS`] floats a cell out (id, x, y, z, size, hue; the id and hue as exact floats).
/// A few dozen cells, so one list, not native memory read in chunks like a mesh.
#[uniffi::export]
pub fn build_substrate_layout(
    exclusions: Vec<f32>,
    launch_seed: i32,
) -> Result<Vec<f32>, FfiError> {
    let (points, rest) = exclusions.as_chunks::<3>();
    if !rest.is_empty() {
        return Err(bad_batch("exclusions are x, y, z each"));
    }
    Ok(substrate::flatten(&substrate::layout(points, launch_seed)))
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

    #[test]
    fn an_agent_comes_back_as_two_whole_meshes_and_a_bad_detail_or_signal_is_refused() {
        // Seed 21 is a sail (translucent glass), seed 15 a plumed creature.
        for seed in [0, 21, 15] {
            let mesh = build_agent_mesh(
                0.0, 0.0, 0.0, 0.4, seed, 1.0, false, 0, 0, 0, 0, -1, false, 1,
            )
            .unwrap();
            assert!(mesh.opaque.float_count() > 0 && mesh.opaque.float_count().is_multiple_of(16));
            assert!(mesh.glass.float_count().is_multiple_of(16));
        }
        let sail =
            build_agent_mesh(0.0, 0.0, 0.0, 0.4, 21, 1.0, true, 5, 6, 7, 1, 2, false, 2).unwrap();
        assert!(sail.glass.float_count() > 0);
        assert!(
            build_agent_mesh(0.0, 0.0, 0.0, 0.4, 1, 1.0, false, 0, 0, 0, 0, -1, false, 0).is_err()
        );
        assert!(
            build_agent_mesh(0.0, 0.0, 0.0, 0.4, 1, 1.0, true, 0, 0, 0, 4, -1, false, 1).is_err()
        );
    }

    #[test]
    fn a_marker_and_a_spore_come_back_whole_and_zero_detail_is_refused() {
        let marker = build_marker_mesh(0.0, 0.0, 0.0, 0.4, 1.0, 1).unwrap();
        assert!(marker.float_count() > 0 && marker.float_count().is_multiple_of(16));
        assert!(build_marker_mesh(0.0, 0.0, 0.0, 0.4, 1.0, 0).is_err());
        let spore = build_spore_bead_mesh(0.0, 0.0, 0.0, 0.1, 1.0, 1.1, 0.8, 0.3);
        assert!(spore.opaque.float_count() > 0 && spore.glass.float_count() > 0);
    }

    #[test]
    fn a_layout_is_whole_cells_and_a_ragged_exclusion_list_is_refused() {
        let cells = build_substrate_layout(vec![0.0, 0.0, 0.0], 7).unwrap();
        assert!(!cells.is_empty() && cells.len().is_multiple_of(substrate::CELL_FLOATS));
        assert!(build_substrate_layout(vec![0.0, 0.0], 7).is_err());
    }
}
