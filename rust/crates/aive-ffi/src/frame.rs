//! The world's render frame (`aive_core::frame`, Kotlin `SpatialHiveScene.renderFrame`): one call takes the scene's flat lists and
//! returns what the world works out from them. Kotlin keeps its own objects (genomes, marks, journal points, memory points) and reads each
//! result by the index it carries, so what crosses is the ids, positions and weights going in and numbers and indices coming back.

use super::{bad_batch, FfiError, PointRecord, SporeRecord};
use aive_core::frame::{self, Form, Knot, LinkKind};
use aive_core::mesh::agent::{Genome, Signal};

/// One body of the hive, nucleus first (Kotlin `SpatialCreature`). `form` is the ordinal of `SpatialForm`.
#[derive(Clone, Debug, uniffi::Record)]
pub struct FrameBodyRecord {
    /// `id`.
    pub id: String,
    /// `position`.
    pub position: PointRecord,
    /// `morphologySeed`.
    pub seed: i32,
    /// Ordinal of `SpatialForm`: 0 Nucleus, 1 Creature, 2 ProgrammaticNeuron, 3 Egg, 4 WitheredEgg, 5 Site, 6 Antagonist.
    pub form: u32,
    /// `growth`.
    pub growth: f32,
    /// The genome's tail seed, when the creature has a genome (the rest of the genome stays in Kotlin).
    pub tail_seed: Option<i32>,
}

/// One tether (Kotlin `SpatialConnection`). `knot`: 0 on success (or none), 1 `OnFailure`, 2 `OnAnyOutcome`.
#[derive(Clone, Debug, uniffi::Record)]
pub struct FrameConnectionRecord {
    /// `from`.
    pub from: String,
    /// `to`.
    pub to: String,
    /// What it waits for.
    pub knot: u32,
    /// `activeTransfer`.
    pub active_transfer: bool,
}

/// Two bodies, by id: the tether being previewed, or the tissue the Antagonist is at (`burrowed`: its stage is `Assessing`).
#[derive(Clone, Debug, uniffi::Record)]
pub struct FrameTetherRecord {
    /// `from`.
    pub from: String,
    /// `to`.
    pub to: String,
    /// Whether the Antagonist has burrowed in; ignored for a preview.
    pub burrowed: bool,
}

/// One branch of the tissue journal, by what it grew from; its points stay in Kotlin.
#[derive(Clone, Debug, uniffi::Record)]
pub struct FrameBranchRecord {
    /// `id`.
    pub id: i64,
    /// `from.organismId`.
    pub from_organism: Option<String>,
    /// `from.branchId`.
    pub from_branch: Option<i64>,
    /// `to.organismId`.
    pub to_organism: Option<String>,
    /// `to.branchId`.
    pub to_branch: Option<i64>,
}

/// One memory link; `ends` are its two spores' positions when it is a generated strand (`LazyHyphaPoints`).
#[derive(Clone, Debug, uniffi::Record)]
pub struct FrameAssociationRecord {
    /// `id`.
    pub id: String,
    /// `from`.
    pub from: String,
    /// `to`.
    pub to: String,
    /// `weight`.
    pub weight: f32,
    /// One end of a generated strand.
    pub hypha_from: Option<PointRecord>,
    /// The other end.
    pub hypha_to: Option<PointRecord>,
}

/// A drawn spore: where it was in the list sent, its seed and its radius.
#[derive(Clone, Copy, Debug, PartialEq, uniffi::Record)]
pub struct FrameSporeRecord {
    /// Index into the spores sent.
    pub source: u32,
    /// `spatialSeed(id)`.
    pub seed: i32,
    /// The bead's radius.
    pub radius: f32,
}

/// Where a cord comes from.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FrameCordSource {
    /// A surviving journal branch: `source` indexes the branches sent.
    Branch,
    /// A tether: `source` indexes the connections sent.
    Link,
    /// A drawn memory link: `source` indexes the associations sent.
    Memory,
}

/// What a tether is drawn as.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FrameLinkKind {
    /// `Burrowed`.
    Burrowed,
    /// `Attacked`.
    Attacked,
    /// `ConditionalFailure`.
    ConditionalFailure,
    /// `ConditionalAny`.
    ConditionalAny,
    /// `Transfer`.
    Transfer,
    /// `Dependency`.
    Dependency,
}

/// One cord, in drawing order. A branch carries only its place; a tether its kind, width, points (x, y, z flat) and whether it starts
/// at the tail; a memory link its width and, if generated, the strand's ends and seed.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct FrameCordRecord {
    /// Which list `source` indexes.
    pub from: FrameCordSource,
    /// Index into that list.
    pub source: u32,
    /// A tether's kind.
    pub link_kind: Option<FrameLinkKind>,
    /// A tether's or memory link's width (a branch's is Kotlin's own).
    pub width: f32,
    /// Whether a tether starts at the creature's tail.
    pub starts_at_tail: bool,
    /// A tether's points, flat.
    pub points: Vec<f32>,
    /// A generated strand's end.
    pub hypha_from: Option<PointRecord>,
    /// A generated strand's other end.
    pub hypha_to: Option<PointRecord>,
    /// A generated strand's seed.
    pub hypha_seed: Option<i32>,
}

/// The frame.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct FrameRecord {
    /// Each body's radius, in the order sent.
    pub radii: Vec<f32>,
    /// The drawn spores, strongest first.
    pub spores: Vec<FrameSporeRecord>,
    /// Branches, then tethers, then memory links.
    pub cords: Vec<FrameCordRecord>,
    /// `spatialSeed(workflowId)`.
    pub substrate_seed: i32,
}

fn point(p: [f32; 3]) -> PointRecord {
    PointRecord {
        x: p[0],
        y: p[1],
        z: p[2],
    }
}

fn array(p: &PointRecord) -> [f32; 3] {
    [p.x, p.y, p.z]
}

fn form(n: u32) -> Result<Form, FfiError> {
    Ok(match n {
        0 => Form::Nucleus,
        1 => Form::Creature,
        2 => Form::ProgrammaticNeuron,
        3 => Form::Egg,
        4 => Form::WitheredEgg,
        5 => Form::Site,
        6 => Form::Antagonist,
        _ => return Err(bad_batch("a form is 0 to 6")),
    })
}

fn knot(n: u32) -> Result<Knot, FfiError> {
    Ok(match n {
        0 => Knot::Success,
        1 => Knot::OnFailure,
        2 => Knot::OnAnyOutcome,
        _ => return Err(bad_batch("a knot is 0 to 2")),
    })
}

fn link_kind(kind: LinkKind) -> FrameLinkKind {
    match kind {
        LinkKind::Burrowed => FrameLinkKind::Burrowed,
        LinkKind::Attacked => FrameLinkKind::Attacked,
        LinkKind::ConditionalFailure => FrameLinkKind::ConditionalFailure,
        LinkKind::ConditionalAny => FrameLinkKind::ConditionalAny,
        LinkKind::Transfer => FrameLinkKind::Transfer,
        LinkKind::Dependency => FrameLinkKind::Dependency,
    }
}

fn index(n: usize) -> u32 {
    // Lists longer than u32::MAX cannot cross; indices below the lengths always fit.
    n as u32
}

/// Works out the world's render frame (`aive_core::frame::build_frame`, Kotlin `SpatialHiveScene.renderFrame`): the bodies' radii, which
/// of the memory is drawn (`max_spores` and `max_associations` are the budget, 1,200 and 3,000 in the app), the cords in drawing order
/// and the substrate seed. One crossing per build of the world.
#[uniffi::export]
#[allow(clippy::too_many_arguments)]
pub fn build_render_frame(
    bodies: Vec<FrameBodyRecord>,
    connections: Vec<FrameConnectionRecord>,
    attacked: Vec<FrameTetherRecord>,
    preview: Option<FrameTetherRecord>,
    branches: Vec<FrameBranchRecord>,
    spores: Vec<SporeRecord>,
    associations: Vec<FrameAssociationRecord>,
    focus: Option<PointRecord>,
    workflow_id: String,
    max_spores: u32,
    max_associations: u32,
) -> Result<FrameRecord, FfiError> {
    let input = frame::FrameIn {
        bodies: bodies
            .into_iter()
            .map(|b| {
                Ok(frame::BodyIn {
                    id: b.id,
                    position: array(&b.position),
                    seed: b.seed,
                    form: form(b.form)?,
                    growth: b.growth,
                    // Only the tail seed matters to the frame (where outgoing tissue leaves a creature).
                    genome: b.tail_seed.map(|tail_seed| Genome {
                        body_seed: 0,
                        arbor_seed: 0,
                        tail_seed,
                        pigment: Signal::Unclassified,
                        accent: None,
                    }),
                })
            })
            .collect::<Result<_, FfiError>>()?,
        connections: connections
            .into_iter()
            .map(|c| {
                Ok(frame::ConnectionIn {
                    from: c.from,
                    to: c.to,
                    knot: knot(c.knot)?,
                    active_transfer: c.active_transfer,
                })
            })
            .collect::<Result<_, FfiError>>()?,
        attacked: attacked
            .into_iter()
            .map(|t| frame::AttackedIn {
                from: t.from,
                to: t.to,
                burrowed: t.burrowed,
            })
            .collect(),
        branches: branches
            .into_iter()
            .map(|b| frame::BranchIn {
                id: b.id,
                from_organism: b.from_organism,
                from_branch: b.from_branch,
                to_organism: b.to_organism,
                to_branch: b.to_branch,
            })
            .collect(),
        spores: spores
            .into_iter()
            .map(|s| aive_core::memory_draw::Spore {
                id: s.id,
                weight: s.weight,
                position: [s.x, s.y, s.z],
            })
            .collect(),
        associations: associations
            .into_iter()
            .map(|a| frame::AssociationIn {
                id: a.id,
                from: a.from,
                to: a.to,
                weight: a.weight,
                hypha_ends: match (&a.hypha_from, &a.hypha_to) {
                    (Some(from), Some(to)) => Some((array(from), array(to))),
                    _ => None,
                },
            })
            .collect(),
        preview: preview.map(|t| (t.from, t.to)),
        focus: focus.as_ref().map(array),
        workflow_id,
        max_spores: max_spores as usize,
        max_associations: max_associations as usize,
    };
    let built = frame::build_frame(&input);
    Ok(FrameRecord {
        radii: built.bodies.iter().map(|b| b.radius).collect(),
        spores: built
            .spores
            .iter()
            .map(|s| FrameSporeRecord {
                source: index(s.source),
                seed: s.seed,
                radius: s.radius,
            })
            .collect(),
        cords: built
            .cords
            .into_iter()
            .map(|c| match c {
                frame::CordOut::Branch { source } => FrameCordRecord {
                    from: FrameCordSource::Branch,
                    source: index(source),
                    link_kind: None,
                    width: 0.0,
                    starts_at_tail: false,
                    points: Vec::new(),
                    hypha_from: None,
                    hypha_to: None,
                    hypha_seed: None,
                },
                frame::CordOut::Link {
                    source,
                    kind,
                    width,
                    points,
                    starts_at_tail,
                } => FrameCordRecord {
                    from: FrameCordSource::Link,
                    source: index(source),
                    link_kind: Some(link_kind(kind)),
                    width,
                    starts_at_tail,
                    points: points.into_iter().flatten().collect(),
                    hypha_from: None,
                    hypha_to: None,
                    hypha_seed: None,
                },
                frame::CordOut::Memory {
                    source,
                    width,
                    hypha,
                } => FrameCordRecord {
                    from: FrameCordSource::Memory,
                    source: index(source),
                    link_kind: None,
                    width,
                    starts_at_tail: false,
                    points: Vec::new(),
                    hypha_from: hypha.map(|h| point(h.from)),
                    hypha_to: hypha.map(|h| point(h.to)),
                    hypha_seed: hypha.map(|h| h.seed),
                },
            })
            .collect(),
        substrate_seed: built.substrate_seed,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn body(id: &str, form: u32) -> FrameBodyRecord {
        FrameBodyRecord {
            id: id.into(),
            position: point([1.0, 0.0, 0.0]),
            seed: 7,
            form,
            growth: 0.0,
            tail_seed: None,
        }
    }

    #[test]
    fn an_empty_world_is_a_nucleus_and_a_seed() {
        let out = build_render_frame(
            vec![body("n", 0)],
            vec![],
            vec![],
            None,
            vec![],
            vec![],
            vec![],
            None,
            "wf".into(),
            1_200,
            3_000,
        )
        .unwrap();
        assert_eq!(out.radii, vec![0.42]);
        assert!(out.spores.is_empty() && out.cords.is_empty());
        assert_eq!(
            out.substrate_seed,
            aive_core::kotlin_random::spatial_seed("wf")
        );
    }

    #[test]
    fn a_form_or_knot_out_of_range_is_refused() {
        let call = |form, knot| {
            build_render_frame(
                vec![body("n", form)],
                vec![FrameConnectionRecord {
                    from: "n".into(),
                    to: "n".into(),
                    knot,
                    active_transfer: false,
                }],
                vec![],
                None,
                vec![],
                vec![],
                vec![],
                None,
                "wf".into(),
                1,
                1,
            )
        };
        assert!(matches!(call(7, 0), Err(FfiError::BadMeshBatch { .. })));
        assert!(matches!(call(0, 3), Err(FfiError::BadMeshBatch { .. })));
        assert!(call(0, 2).is_ok());
    }
}
