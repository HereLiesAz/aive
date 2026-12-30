//! The world's render frame: what Kotlin's `SpatialHiveScene.renderFrame` (`SpatialHiveRenderFrame.kt`) works out each time the world
//! is built. It decides which bodies and tissue are drawn, how big each body is, what each cord is made of and which memory is drawn.
//!
//! The caller keeps its own objects (genomes, marks, journal points, memory points) and this module works on indices into the lists it is
//! sent, so one batch crosses the boundary each way and nothing the caller already holds is copied back. A body's radius, a spore's seed and
//! radius, a connection's points, width and kind, and which of the journal's branches survive are worked out here; the rest of each Kotlin
//! `SpatialRenderBody` and `SpatialRenderCord` is the caller's own value, read by the index the output gives.
//!
//! Same rules and float operations as Kotlin, so `tests/jvm_frame_parity.rs` holds them to `docs/RUST-FLOAT-PARITY.md`.

use crate::kotlin_random::spatial_seed;
use crate::memory_draw::{self, Association, Spore};
use crate::mesh::agent::{Body as AgentBody, Genome, Model, Tail, TAIL_STUB};
use crate::mesh::hypha::hypha_points;
use crate::mesh::{add, scale, Detail, P3};
use std::collections::{HashMap, HashSet};

/// Kotlin `SpatialForm`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Form {
    /// `Nucleus`.
    Nucleus,
    /// `Creature`.
    Creature,
    /// `ProgrammaticNeuron`.
    ProgrammaticNeuron,
    /// `Egg`.
    Egg,
    /// `WitheredEgg`.
    WitheredEgg,
    /// `Site`.
    Site,
    /// `Antagonist`.
    Antagonist,
}

/// One body of the hive (`SpatialCreature`): the nucleus first, then the creatures.
#[derive(Clone, Debug)]
pub struct BodyIn {
    /// `id`.
    pub id: String,
    /// `position`.
    pub position: P3,
    /// `morphologySeed`.
    pub seed: i32,
    /// `form`.
    pub form: Form,
    /// `growth`.
    pub growth: f32,
    /// `genome`.
    pub genome: Option<Genome>,
}

/// What a tether waits for (`TerrariumKnot`), as far as the frame is concerned.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Knot {
    /// On success, or none: drawn as a dependency.
    Success,
    /// `OnFailure`.
    OnFailure,
    /// `OnAnyOutcome`.
    OnAnyOutcome,
}

/// One tether between two bodies (`SpatialConnection`).
#[derive(Clone, Debug)]
pub struct ConnectionIn {
    /// `from`.
    pub from: String,
    /// `to`.
    pub to: String,
    /// What it waits for.
    pub knot: Knot,
    /// `activeTransfer`.
    pub active_transfer: bool,
}

/// The tissue the Antagonist is at (`SpatialAttackedTissue`).
#[derive(Clone, Debug)]
pub struct AttackedIn {
    /// `from`.
    pub from: String,
    /// `to`.
    pub to: String,
    /// Whether its stage is `Assessing` (burrowed in); any other stage is an attack.
    pub burrowed: bool,
}

/// One recorded branch of the tissue journal, by what it grew from (`SpatialTissueBranch`); its points stay with the caller.
#[derive(Clone, Debug)]
pub struct BranchIn {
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

/// One memory link (`SpatialAssociation`).
#[derive(Clone, Debug)]
pub struct AssociationIn {
    /// `id`.
    pub id: String,
    /// `from`.
    pub from: String,
    /// `to`.
    pub to: String,
    /// `weight`.
    pub weight: f32,
    /// The two ends, when the strand is the generated kind (`LazyHyphaPoints`): the cord then carries what makes it, not its points.
    pub hypha_ends: Option<(P3, P3)>,
}

/// Everything `renderFrame` reads.
#[derive(Clone, Debug)]
pub struct FrameIn {
    /// The nucleus, then the creatures.
    pub bodies: Vec<BodyIn>,
    /// The tether list.
    pub connections: Vec<ConnectionIn>,
    /// The tissues under attack, one for each Antagonist making a case.
    pub attacked: Vec<AttackedIn>,
    /// The journal's branches, in order.
    pub branches: Vec<BranchIn>,
    /// The whole memory's spores (id, strength, position).
    pub spores: Vec<Spore>,
    /// The whole memory's links.
    pub associations: Vec<AssociationIn>,
    /// The tether being previewed, `(from, to)`.
    pub preview: Option<(String, String)>,
    /// Where the keeper is looking.
    pub focus: Option<P3>,
    /// `workflowId`.
    pub workflow_id: String,
    /// The most spores drawn.
    pub max_spores: usize,
    /// The most links drawn.
    pub max_associations: usize,
}

/// What a generated strand is made of (`SpatialHypha`).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Hypha {
    /// One end.
    pub from: P3,
    /// The other end.
    pub to: P3,
    /// `spatialHyphaSeed(id)`.
    pub seed: i32,
}

/// What a tether is drawn as, by the kind name Kotlin gives it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum LinkKind {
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

/// One cord of the frame, in drawing order.
#[derive(Clone, Debug, PartialEq)]
pub enum CordOut {
    /// A journal branch that survived: the index into [`FrameIn::branches`]; width `.065`, its own points and style.
    Branch {
        /// Index.
        source: usize,
    },
    /// A tether.
    Link {
        /// Index into [`FrameIn::connections`].
        source: usize,
        /// What it is drawn as.
        kind: LinkKind,
        /// Its width.
        width: f32,
        /// Its thirteen points.
        points: Vec<P3>,
        /// Whether it starts at the creature's tail, not its centre.
        starts_at_tail: bool,
    },
    /// A drawn memory link.
    Memory {
        /// Index into [`FrameIn::associations`].
        source: usize,
        /// Its width.
        width: f32,
        /// What makes it, if generated.
        hypha: Option<Hypha>,
    },
}

/// A body's computed size; everything else is the caller's body at `source`.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct BodyOut {
    /// Index into [`FrameIn::bodies`].
    pub source: usize,
    /// Its radius.
    pub radius: f32,
}

/// A drawn spore's computed values; the rest is the caller's spore at `source`.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct SporeOut {
    /// Index into [`FrameIn::spores`].
    pub source: usize,
    /// `spatialSeed(id)`.
    pub seed: i32,
    /// Its radius.
    pub radius: f32,
}

/// The frame.
#[derive(Clone, Debug, PartialEq)]
pub struct FrameOut {
    /// One for each input body, in order.
    pub bodies: Vec<BodyOut>,
    /// The drawn spores, strongest first.
    pub spores: Vec<SporeOut>,
    /// Branches, then tethers, then memory links.
    pub cords: Vec<CordOut>,
    /// `spatialSeed(workflowId)`.
    pub substrate_seed: i32,
}

/// Kotlin's `Float` in a data class compares with `Float.compare`: `-0.0` is not `0.0` and NaN is NaN.
fn same(a: P3, b: P3) -> bool {
    let eq = |x: f32, y: f32| (x.is_nan() && y.is_nan()) || x.to_bits() == y.to_bits();
    eq(a[0], b[0]) && eq(a[1], b[1]) && eq(a[2], b[2])
}

/// The body's radius (`renderFrame`'s `when`).
fn radius_of(body: &BodyIn) -> f32 {
    match body.form {
        Form::Nucleus => 0.42,
        Form::Site => 0.19,
        Form::Antagonist => 0.5,
        Form::Egg => 0.26 + 0.15 * body.growth.clamp(0.0, 1.0),
        Form::WitheredEgg => 0.29,
        _ => (0.43 + ((body.seed & 255) as f32 / 255.0) * 0.2) * 0.65,
    }
}

/// Where outgoing tissue leaves a body.
pub fn outgoing_tissue_origin(body: &BodyIn, radius: f32) -> P3 {
    if body.form != Form::Creature && body.form != Form::ProgrammaticNeuron {
        return body.position;
    }
    let r = radius * 1.5;
    let model = Model::for_seed(body.seed);
    let agent = AgentBody {
        position: body.position,
        radius,
        seed: body.seed,
        blur_scale: 1.0,
        genome: body.genome,
        detail: Detail::Full,
        cinematic: false,
    };
    match model {
        Model::Plumed => {
            let tail = Tail::of(&agent, model);
            if tail.model == Model::Plumed {
                add(body.position, scale([-0.34, -2.16, 0.18], r))
            } else {
                add(body.position, tail.offset(r, TAIL_STUB))
            }
        }
        Model::Eyestalk | Model::ManyEye | Model::Sail | Model::Fan => {
            let lift = [0.0, (model.bulb_top() - model.bulb_height()) * r, 0.0];
            add(
                add(body.position, lift),
                Tail::of(&agent, model).offset(r, TAIL_STUB),
            )
        }
        _ => body.position,
    }
}

/// Kotlin `withoutAntagonist`: the indices of the branches that neither touch the Antagonist nor grow from one that does.
pub fn branches_without_antagonist(branches: &[BranchIn], antagonist_id: &str) -> Vec<usize> {
    let mut dropped: HashSet<i64> = HashSet::new();
    loop {
        let before = dropped.len();
        for b in branches {
            let touches = b.from_organism.as_deref() == Some(antagonist_id)
                || b.to_organism.as_deref() == Some(antagonist_id)
                || b.from_branch.is_some_and(|id| dropped.contains(&id))
                || b.to_branch.is_some_and(|id| dropped.contains(&id));
            if !dropped.contains(&b.id) && touches {
                dropped.insert(b.id);
            }
        }
        if dropped.len() == before {
            break;
        }
    }
    branches
        .iter()
        .enumerate()
        .filter(|(_, b)| !dropped.contains(&b.id))
        .map(|(i, _)| i)
        .collect()
}

/// The Antagonist's id in the scene (`SPATIAL_ANTAGONIST_ID`).
pub const ANTAGONIST_ID: &str = "role:antagonist";

/// `spatialHyphaSeed(id)`.
pub fn hypha_seed(id: &str) -> i32 {
    spatial_seed(&format!("hypha\u{0}{id}"))
}

/// Works out the frame.
pub fn build_frame(input: &FrameIn) -> FrameOut {
    let radii: Vec<f32> = input.bodies.iter().map(radius_of).collect();
    let bodies = radii
        .iter()
        .enumerate()
        .map(|(source, &radius)| BodyOut { source, radius })
        .collect();

    let memory_associations: Vec<Association> = input
        .associations
        .iter()
        .map(|a| Association {
            id: a.id.clone(),
            from: a.from.clone(),
            to: a.to.clone(),
            weight: a.weight,
        })
        .collect();
    let drawn = memory_draw::drawn_memory(
        &input.spores,
        &memory_associations,
        input.focus,
        input.max_spores,
        input.max_associations,
    );
    let spores = drawn
        .spores
        .iter()
        .map(|&source| {
            let spore = &input.spores[source];
            SporeOut {
                source,
                seed: spatial_seed(&spore.id),
                radius: 0.055 + 0.09 * spore.weight.clamp(0.0, 1.5).sqrt(),
            }
        })
        .collect();

    // `associateBy`: a later body with the same id replaces an earlier one.
    let mut by_id: HashMap<&str, usize> = HashMap::new();
    for (i, body) in input.bodies.iter().enumerate() {
        by_id.insert(body.id.as_str(), i);
    }
    let mut cords: Vec<CordOut> = branches_without_antagonist(&input.branches, ANTAGONIST_ID)
        .into_iter()
        .map(|source| CordOut::Branch { source })
        .collect();
    for (source, link) in input.connections.iter().enumerate() {
        let Some(&from) = by_id.get(link.from.as_str()) else {
            continue;
        };
        let Some(&to) = by_id.get(link.to.as_str()) else {
            continue;
        };
        let origin = outgoing_tissue_origin(&input.bodies[from], radii[from]);
        let end = input.bodies[to].position;
        let tissue = input
            .attacked
            .iter()
            .filter(|t| t.from == link.from && t.to == link.to)
            .max_by_key(|t| t.burrowed);
        let previewed = input
            .preview
            .as_ref()
            .is_some_and(|(a, b)| *a == link.from && *b == link.to);
        let kind = match tissue {
            Some(t) if t.burrowed => LinkKind::Burrowed,
            Some(_) => LinkKind::Attacked,
            None => match link.knot {
                Knot::OnFailure => LinkKind::ConditionalFailure,
                Knot::OnAnyOutcome => LinkKind::ConditionalAny,
                Knot::Success if link.active_transfer => LinkKind::Transfer,
                Knot::Success => LinkKind::Dependency,
            },
        };
        let id = format!("link:{}:{}", link.from, link.to);
        cords.push(CordOut::Link {
            source,
            kind,
            width: if previewed { 0.095 } else { 0.06 },
            points: hypha_points(hypha_seed(&id), origin, end),
            starts_at_tail: !same(origin, input.bodies[from].position),
        });
    }
    for &source in &drawn.associations {
        let a = &input.associations[source];
        cords.push(CordOut::Memory {
            source,
            width: 0.015 + 0.032 * a.weight,
            hypha: a.hypha_ends.map(|(from, to)| Hypha {
                from,
                to,
                seed: hypha_seed(&a.id),
            }),
        });
    }
    FrameOut {
        bodies,
        spores,
        cords,
        substrate_seed: spatial_seed(&input.workflow_id),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn body(id: &str, form: Form, seed: i32) -> BodyIn {
        BodyIn {
            id: id.into(),
            position: [1.0, 2.0, 3.0],
            seed,
            form,
            growth: 0.5,
            genome: None,
        }
    }

    fn input() -> FrameIn {
        FrameIn {
            bodies: vec![body("n", Form::Nucleus, 1), body("a", Form::Site, 2)],
            connections: vec![],
            attacked: Vec::new(),
            branches: vec![],
            spores: vec![],
            associations: vec![],
            preview: None,
            focus: None,
            workflow_id: "wf".into(),
            max_spores: 1_200,
            max_associations: 3_000,
        }
    }

    #[test]
    fn radii_follow_the_form() {
        let mut frame = input();
        frame.bodies.push(body("e", Form::Egg, 3));
        frame.bodies.push(body("c", Form::Creature, 255));
        let out = build_frame(&frame);
        assert_eq!(out.bodies[0].radius, 0.42);
        assert_eq!(out.bodies[1].radius, 0.19);
        assert_eq!(out.bodies[2].radius, 0.26 + 0.15 * 0.5);
        assert_eq!(out.bodies[3].radius, (0.43 + 1.0 * 0.2) * 0.65);
        assert_eq!(out.substrate_seed, spatial_seed("wf"));
    }

    #[test]
    fn a_branch_that_grew_from_the_antagonist_is_dropped_with_its_offspring() {
        let branch = |id, from: Option<&str>, parent: Option<i64>| BranchIn {
            id,
            from_organism: from.map(str::to_owned),
            from_branch: parent,
            to_organism: None,
            to_branch: None,
        };
        let branches = vec![
            branch(1, Some("a"), None),
            branch(2, Some(ANTAGONIST_ID), None),
            branch(3, None, Some(2)),
            branch(4, None, Some(3)),
            branch(5, None, Some(1)),
        ];
        assert_eq!(
            branches_without_antagonist(&branches, ANTAGONIST_ID),
            [0, 4]
        );
    }

    #[test]
    fn a_tether_to_a_body_that_is_not_there_is_skipped() {
        let mut frame = input();
        frame.bodies[1].position = [4.0, -1.0, 2.0];
        frame.connections = vec![
            ConnectionIn {
                from: "n".into(),
                to: "a".into(),
                knot: Knot::Success,
                active_transfer: true,
            },
            ConnectionIn {
                from: "n".into(),
                to: "gone".into(),
                knot: Knot::Success,
                active_transfer: false,
            },
        ];
        let out = build_frame(&frame);
        assert_eq!(out.cords.len(), 1);
        let CordOut::Link {
            kind,
            width,
            points,
            starts_at_tail,
            ..
        } = &out.cords[0]
        else {
            panic!("not a link");
        };
        assert_eq!(*kind, LinkKind::Transfer);
        assert_eq!(*width, 0.06);
        assert_eq!(points.len(), 13);
        assert!(!starts_at_tail);
    }
}
