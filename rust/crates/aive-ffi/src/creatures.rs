//! The smaller creature builders (`aive_core::mesh::{tardigrade, ...}`), each one call that builds a whole body and leaves its
//! vertices in native memory, read as [`MeshChunks`] like the Antagonist's.

use super::{bad_batch, FfiError, MeshChunks};
use aive_core::mesh::agent::{self, Genome, Signal};
use aive_core::mesh::{self, beads, cords, queen, substrate, tardigrade, Detail};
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

/// Builds the tissue between the bodies (`aive_core::mesh::cords`, Kotlin `SpatialMeshBuilder.cord` for every kind but `Memory`) in one
/// call, in the order given: every cord's points flat (x, y, z) and how many each has, its width, blur scale, kind (Kotlin's string) and
/// whether it starts at a tail, and the builder's detail (`keep_every`, 1, 2 or 3). All opaque; the vertices stay in native memory and are
/// read a chunk at a time. A `Memory` cord (the mycelium's) is refused.
#[uniffi::export]
pub fn build_tissue_cords_mesh(
    points: Vec<f32>,
    point_counts: Vec<u32>,
    widths: Vec<f32>,
    blur_scales: Vec<f32>,
    kinds: Vec<String>,
    starts_at_tail: Vec<bool>,
    keep_every: u32,
) -> Result<Arc<MeshChunks>, FfiError> {
    if keep_every == 0 {
        return Err(bad_batch("keep_every is at least 1"));
    }
    let n = point_counts.len();
    if [
        widths.len(),
        blur_scales.len(),
        kinds.len(),
        starts_at_tail.len(),
    ]
    .iter()
    .any(|&len| len != n)
    {
        return Err(bad_batch(
            "each cord needs a width, a blur scale, a kind and a tail flag",
        ));
    }
    let total: u64 = point_counts.iter().map(|&c| u64::from(c)).sum();
    if total * 3 != points.len() as u64 {
        return Err(bad_batch(
            "the point counts do not add up to the points sent",
        ));
    }
    let (triples, _) = points.as_chunks::<3>();
    let mut built = Vec::with_capacity(n);
    let mut at = 0_usize;
    for i in 0..n {
        let end = at + point_counts[i] as usize;
        let Some(kind) = cords::Kind::parse(&kinds[i]) else {
            return Err(bad_batch(
                "a memory strand is built by the mycelium, not as tissue",
            ));
        };
        built.push(cords::Cord {
            points: &triples[at..end],
            width: widths[i],
            kind,
            blur_scale: blur_scales[i],
            starts_at_tail: starts_at_tail[i],
        });
        at = end;
    }
    let mut sink = mesh::VertexSink::new();
    cords::build(&built, keep_every as usize, &mut sink);
    Ok(finish(sink))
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

/// The far water's cells (`aive_core::mesh::substrate::deep_layout`, Kotlin `substrateDeepLayout`): the points to keep clear (x, y, z
/// each), the launch seed and the quality (`0` Lean, `1` Balanced, `2` Cinematic) in, [`substrate::CELL_FLOATS`] floats a cell out
/// (id, x, y, z, size, hue). At most 180 cells, so one list.
#[uniffi::export]
pub fn build_substrate_deep_layout(
    exclusions: Vec<f32>,
    launch_seed: i32,
    quality: i32,
) -> Result<Vec<f32>, FfiError> {
    let (points, rest) = exclusions.as_chunks::<3>();
    if !rest.is_empty() {
        return Err(bad_batch("exclusions are x, y, z each"));
    }
    let quality = substrate::Quality::from_ordinal(quality)
        .ok_or_else(|| bad_batch("quality is 0, 1 or 2"))?;
    Ok(substrate::flatten(&substrate::deep_layout(
        points,
        launch_seed,
        quality,
    )))
}

/// The bokeh (`aive_core::mesh::substrate::bokeh`, Kotlin `substrateBokeh`): the quality (`0` Lean, `1` Balanced, `2` Cinematic) and the
/// launch seed in, [`substrate::BOKEH_FLOATS`] floats a disc out (x, y, z, radius, hue, glow). At most 110 discs, so one list.
#[uniffi::export]
pub fn build_substrate_bokeh(quality: i32, launch_seed: i32) -> Result<Vec<f32>, FfiError> {
    let quality = substrate::Quality::from_ordinal(quality)
        .ok_or_else(|| bad_batch("quality is 0, 1 or 2"))?;
    Ok(substrate::flatten_bokeh(&substrate::bokeh(
        quality,
        launch_seed,
    )))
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

    #[test]
    fn the_deep_layout_and_the_bokeh_are_whole_and_a_bad_quality_or_ragged_list_is_refused() {
        let cells = build_substrate_deep_layout(vec![0.0, 0.0, 0.0], 7, 1).unwrap();
        assert!(!cells.is_empty() && cells.len().is_multiple_of(substrate::CELL_FLOATS));
        assert!(build_substrate_deep_layout(vec![0.0, 0.0], 7, 1).is_err());
        assert!(build_substrate_deep_layout(vec![], 7, 3).is_err());
        let discs = build_substrate_bokeh(1, 7).unwrap();
        assert!(!discs.is_empty() && discs.len().is_multiple_of(substrate::BOKEH_FLOATS));
        assert!(build_substrate_bokeh(-1, 7).is_err());
    }

    #[test]
    fn tissue_comes_back_whole_and_a_bad_batch_or_a_memory_strand_is_refused() {
        let pts = vec![0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 2.0, 0.5, 0.0];
        let made = |kind: &str, counts: Vec<u32>, keep| {
            build_tissue_cords_mesh(
                pts.clone(),
                counts,
                vec![0.05],
                vec![1.0],
                vec![kind.to_owned()],
                vec![false],
                keep,
            )
        };
        let mesh = made("Cord", vec![3], 1).unwrap();
        assert!(mesh.float_count() > 0 && mesh.float_count().is_multiple_of(16));
        assert!(made("Memory", vec![3], 1).is_err());
        assert!(made("Cord", vec![2], 1).is_err());
        assert!(made("Cord", vec![3], 0).is_err());
    }
}
