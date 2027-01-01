//! The capillaries (`aive_core::mesh::veins`): the trees are grown in one call, from the hive's bodies and each Source's creatures, and
//! a vessel is built into vertices in another, read as [`MeshChunks`] like every other part of the world. Kotlin keeps the paths it was
//! given: the name sits beside the trunk and the pulses travel them.

use super::{bad_batch, FfiError, MeshChunks, PointRecord};
use aive_core::mesh::{self, veins};
use std::sync::Arc;

/// A creature, or the queen, as the trees see it.
#[derive(Clone, Copy, Debug, uniffi::Record)]
pub struct VeinBodyRecord {
    /// Its place.
    pub position: PointRecord,
    /// Its radius.
    pub radius: f32,
}

/// One Source and the creatures it feeds.
#[derive(Clone, Debug, uniffi::Record)]
pub struct VeinSourceRecord {
    /// Seeds the tree's shape.
    pub seed: i32,
    /// Which way the trunk comes in.
    pub slot: u32,
    /// How much work it has.
    pub work: u32,
    /// Indices into the bodies sent.
    pub fed: Vec<u32>,
}

/// What a vessel is in its tree.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum VesselPart {
    /// From outside the world to the first fork.
    Trunk,
    /// A main branch.
    Limb,
    /// A fork down to a hair.
    Twig,
    /// Behind everything, of no Source.
    Deep,
}

/// One grown vessel.
#[derive(Clone, Debug, uniffi::Record)]
pub struct VesselRecord {
    /// Index into the sources sent; none for a deep vessel.
    pub source: Option<u32>,
    /// What it is.
    pub part: VesselPart,
    /// The vessel a limb grows from, by index into the returned list.
    pub parent: Option<u32>,
    /// The point of the parent it grows from.
    pub parent_at: u32,
    /// x, y, z for every point, root to tip.
    pub points: Vec<f32>,
    /// The radius at each point.
    pub radii: Vec<f32>,
}

/// How a vessel is coloured (`veins::Tone`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum VesselTone {
    /// Of a Source with work.
    Live,
    /// Of a Source that has finished.
    Finished,
    /// Behind everything.
    Deep,
}

fn index(value: usize) -> u32 {
    u32::try_from(value).unwrap_or(u32::MAX)
}

/// Grows every Source's tree through `bodies`, and the faint vessels behind them.
#[uniffi::export]
pub fn grow_veins(
    bodies: Vec<VeinBodyRecord>,
    sources: Vec<VeinSourceRecord>,
    seed: i32,
) -> Vec<VesselRecord> {
    let bodies: Vec<veins::Body> = bodies
        .iter()
        .map(|b| veins::Body {
            position: [b.position.x, b.position.y, b.position.z],
            radius: b.radius,
        })
        .collect();
    let sources: Vec<veins::Source> = sources
        .iter()
        .map(|s| veins::Source {
            seed: s.seed,
            slot: s.slot,
            work: s.work,
            fed: s.fed.iter().map(|&i| i as usize).collect(),
        })
        .collect();
    veins::grow(&bodies, &sources, seed)
        .into_iter()
        .map(|v| VesselRecord {
            source: v.source.map(index),
            part: match v.part {
                veins::Part::Trunk => VesselPart::Trunk,
                veins::Part::Limb => VesselPart::Limb,
                veins::Part::Twig => VesselPart::Twig,
                veins::Part::Deep => VesselPart::Deep,
            },
            parent: v.parent.map(index),
            parent_at: index(v.parent_at),
            points: v.points.into_iter().flatten().collect(),
            radii: v.radii,
        })
        .collect()
}

/// Builds the vessels into opaque vertices, in the order given: every vessel's points flat (x, y, z), a radius for each point, how many
/// points each has and its tone, and the builder's detail (`keep_every`, 1, 2 or 3).
#[uniffi::export]
pub fn build_veins_mesh(
    points: Vec<f32>,
    radii: Vec<f32>,
    point_counts: Vec<u32>,
    tones: Vec<VesselTone>,
    keep_every: u32,
) -> Result<Arc<MeshChunks>, FfiError> {
    if keep_every == 0 {
        return Err(bad_batch("keep_every is at least 1"));
    }
    if tones.len() != point_counts.len() {
        return Err(bad_batch("each vessel needs a tone"));
    }
    let total: u64 = point_counts.iter().map(|&c| u64::from(c)).sum();
    if total * 3 != points.len() as u64 || total != radii.len() as u64 {
        return Err(bad_batch(
            "the point counts do not add up to the points and radii sent",
        ));
    }
    let (triples, _) = points.as_chunks::<3>();
    let mut sink = mesh::VertexSink::new();
    let mut at = 0_usize;
    for (&count, tone) in point_counts.iter().zip(&tones) {
        let end = at + count as usize;
        let tone = match tone {
            VesselTone::Live => veins::Tone::Live,
            VesselTone::Finished => veins::Tone::Finished,
            VesselTone::Deep => veins::Tone::Deep,
        };
        veins::build(
            &triples[at..end],
            &radii[at..end],
            tone,
            keep_every as usize,
            &mut sink,
        );
        at = end;
    }
    let floats = sink.float_count() as u64;
    Ok(Arc::new(MeshChunks {
        chunks: sink.into_chunks(),
        floats,
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn body(x: f32, y: f32) -> VeinBodyRecord {
        VeinBodyRecord {
            position: PointRecord { x, y, z: 0.0 },
            radius: 0.35,
        }
    }

    #[test]
    fn grown_vessels_build_into_a_mesh() {
        let grown = grow_veins(
            vec![body(0.0, 0.0), body(3.0, 1.0)],
            vec![VeinSourceRecord {
                seed: 5,
                slot: 0,
                work: 1,
                fed: vec![1],
            }],
            9,
        );
        assert_eq!(grown[0].part, VesselPart::Trunk);
        assert!(grown.iter().any(|v| v.part == VesselPart::Deep));
        let points = grown.iter().flat_map(|v| v.points.clone()).collect();
        let radii = grown.iter().flat_map(|v| v.radii.clone()).collect();
        let counts: Vec<u32> = grown.iter().map(|v| index(v.radii.len())).collect();
        let tones = vec![VesselTone::Live; grown.len()];
        let mesh = build_veins_mesh(points, radii, counts, tones, 1).unwrap();
        assert!(mesh.float_count() > 0);
    }

    #[test]
    fn a_short_batch_is_refused() {
        assert!(
            build_veins_mesh(vec![0.0; 3], vec![], vec![1], vec![VesselTone::Live], 1).is_err()
        );
    }
}
