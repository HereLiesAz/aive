//! The agent, a creature of the colony: a small wet bulb on one long thin
//! stalk, glassy eyes, sparse curling hair. This module has what the two builders share (the body, its genome, the nine models, the
//! tail, the colours) and [`build`], which picks the builder: [`agent_body`](super::agent_body) or, for the plumed model,
//! [`plumed`](super::plumed).
//!
//! A creature costs most of its memory here, so the whole of it is built in one call into two ranges, opaque and translucent.

use super::{
    add, cosf, glowing, scale, sinf, sub, substrate_noise, Builder, Detail, Material, Pen, P3,
};
use crate::kotlin_random::KotlinRandom;
use std::f32::consts::PI;

/// Kotlin `SPATIAL_TAIL_STUB`: how much of its old reach a creature's tail keeps.
pub const TAIL_STUB: f32 = 0.14;

/// What a creature's pigment says about its role (`SpatialCellSignal`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Signal {
    /// `Excitatory`.
    Excitatory,
    /// `Inhibitory`.
    Inhibitory,
    /// `Modulatory`.
    Modulatory,
    /// `Unclassified`.
    Unclassified,
}

impl Signal {
    /// Kotlin `signalTint`: functional pigment follows the declared agent function.
    pub fn tint(self) -> P3 {
        match self {
            Signal::Excitatory => [0.88, 0.26, 0.10],
            Signal::Inhibitory => [0.24, 0.35, 0.86],
            Signal::Modulatory => [0.10, 0.67, 0.59],
            Signal::Unclassified => [0.36, 0.48, 0.48],
        }
    }
}

/// The inherited parts of a creature (`SpatialAgentGenome`): the seeds of its body, tendrils and tail, and its pigments.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Genome {
    /// `bodySeed`: also fixes the eyes.
    pub body_seed: i32,
    /// `arborSeed`: the hair, and the wind.
    pub arbor_seed: i32,
    /// `tailSeed`: the tail.
    pub tail_seed: i32,
    /// `pigment`.
    pub pigment: Signal,
    /// `accent`.
    pub accent: Option<Signal>,
}

/// One creature to build: `SpatialRenderBody`'s position, radius, seed, blur scale and genome, and how much of it to keep.
#[derive(Clone, Copy, Debug)]
pub struct Body {
    /// `position`.
    pub position: P3,
    /// `radius`.
    pub radius: f32,
    /// `seed`.
    pub seed: i32,
    /// `blurScale` (before `spatialBlurScale`).
    pub blur_scale: f32,
    /// `genome`, if the creature has one.
    pub genome: Option<Genome>,
    /// The body's detail (`SpatialDetail`).
    pub detail: Detail,
    /// Whether the world is built at Cinematic quality (more hitchhikers).
    pub cinematic: bool,
}

/// The portrait roster (`SpatialNeuronModel`); the order is Kotlin's, so `ordinal` is the builder's `variant`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Model {
    /// `Pear`.
    Pear,
    /// `Saucer`.
    Saucer,
    /// `Cluster`.
    Cluster,
    /// `TwinEye`.
    TwinEye,
    /// `Eyestalk`.
    Eyestalk,
    /// `ManyEye`.
    ManyEye,
    /// `Plumed`.
    Plumed,
    /// `Sail`.
    Sail,
    /// `Fan`.
    Fan,
}

impl Model {
    /// Kotlin `SpatialNeuronModel.forSeed`.
    pub fn for_seed(seed: i32) -> Model {
        let slot = (seed as u32 % 32) as usize;
        match slot {
            21 => Model::Sail,
            22 => Model::Fan,
            _ => match slot % 16 {
                13 => Model::Eyestalk,
                14 => Model::ManyEye,
                15 => Model::Plumed,
                s => [Model::Pear, Model::Saucer, Model::Cluster, Model::TwinEye][s % 4],
            },
        }
    }

    /// Kotlin `ordinal`.
    pub fn ordinal(self) -> usize {
        self as usize
    }

    /// Kotlin `bulbTop`.
    pub fn bulb_top(self) -> f32 {
        match self {
            Model::Pear => 0.79,
            Model::Saucer => 0.35,
            Model::Cluster => 1.68,
            Model::TwinEye => 2.05,
            Model::Eyestalk => 0.60,
            Model::ManyEye => 1.33,
            Model::Plumed => 0.0,
            Model::Sail => 1.39,
            Model::Fan => 1.08,
        }
    }

    /// Kotlin `bulbHeight`.
    pub fn bulb_height(self) -> f32 {
        match self {
            Model::Pear => 1.52,
            Model::Saucer => 0.72,
            Model::Cluster => 3.18,
            Model::TwinEye => 3.27,
            Model::Eyestalk => 1.58,
            Model::ManyEye => 2.46,
            Model::Plumed => 0.0,
            Model::Sail => 2.80,
            Model::Fan => 2.42,
        }
    }
}

/// Kotlin `NeuronTail`: the root of the connecting tissue.
#[derive(Clone, Copy, Debug)]
pub struct Tail {
    length: f32,
    bend_x: f32,
    bend_z: f32,
    /// The model the tail follows (the genome's tail seed's, else the body's).
    pub model: Model,
}

impl Tail {
    /// Kotlin `neuronTail(model)`.
    pub fn of(body: &Body, model: Model) -> Tail {
        let mut rng = KotlinRandom::new(body.genome.map_or(body.seed, |g| g.tail_seed));
        let tail_model = body.genome.map_or(model, |g| Model::for_seed(g.tail_seed));
        let many_eyed = tail_model == Model::ManyEye;
        let length = (if many_eyed { 3.25 } else { 2.4 }) + 2.2 * rng.next_float();
        let bend_x = (rng.next_float() - 0.5) * 2.2;
        let bend_z = (rng.next_float() - 0.5) * 2.0;
        Tail {
            length,
            bend_x,
            bend_z,
            model: tail_model,
        }
    }

    /// Kotlin `offset(radius, s)`.
    pub fn offset(&self, radius: f32, s: f32) -> P3 {
        let shape = match self.model {
            Model::ManyEye => [
                -0.83 * sinf(2.0 * PI * s) - 0.52 * s,
                -self.length * s,
                0.41 * sinf(PI * s),
            ],
            Model::Plumed => [-0.74 * s, -3.10 * s, 0.36 * s],
            Model::Sail => [
                -1.90 * s + 0.40 * sinf(PI * s),
                -self.length * s,
                -0.62 * sinf(PI * s),
            ],
            Model::Fan => {
                let curl = ((s - 0.58) / 0.42).clamp(0.0, 1.0);
                let turn = curl * PI * 1.85;
                let hook = sinf(curl * PI * 0.81);
                [
                    1.04 * s - 0.77 * sinf(s * PI * 1.4) + 0.76 * hook * (cosf(turn) - 1.0),
                    -self.length * s + 0.70 * hook * sinf(turn),
                    0.62 * sinf(s * PI * 2.3) * sinf(PI * s),
                ]
            }
            _ => [
                self.bend_x * sinf(s * PI * 1.7) * s * 1.6,
                -self.length * s,
                self.bend_z * sinf(s * PI * 1.2) * s * 1.2,
            ],
        };
        scale(shape, radius)
    }
}

/// Kotlin `outgoingTissueOrigin` for a plumed creature: the end of its short tail stub.
pub fn outgoing_tissue_origin(body: &Body) -> P3 {
    let r = body.radius * 1.5;
    let tail = Tail::of(body, Model::Plumed);
    if tail.model == Model::Plumed {
        add(body.position, scale([-0.34, -2.16, 0.18], r))
    } else {
        add(body.position, tail.offset(r, TAIL_STUB))
    }
}

/// Kotlin `spatialAgentHasPores`: about a quarter of the agents carry a honeycomb patch of pores.
pub fn has_pores(seed: i32) -> bool {
    substrate_noise(seed.wrapping_mul(31).wrapping_add(17)) < 0.25
}

/// Kotlin `spatialAgentHasHitchhikers`: about three in ten carry armoured hitchhikers on the thread.
pub fn has_hitchhikers(seed: i32) -> bool {
    substrate_noise(seed.wrapping_mul(37).wrapping_add(29)) < 0.3
}

const SKINS: [P3; 9] = [
    [0.12, 0.55, 0.54],
    [0.14, 0.34, 0.66],
    [0.12, 0.55, 0.54],
    [0.14, 0.34, 0.66],
    [0.40, 0.24, 0.70],
    [0.20, 0.24, 0.66],
    [0.12, 0.60, 0.38],
    [0.66, 0.22, 0.50],
    [0.10, 0.50, 0.78],
];
const WARM_POPS: [P3; 6] = [
    [1.0, 0.46, 0.12],
    [0.96, 0.20, 0.12],
    [0.96, 0.20, 0.66],
    [1.0, 0.78, 0.20],
    [1.0, 0.46, 0.76],
    [0.50, 0.95, 0.30],
];
const COOL_POPS: [P3; 3] = [[0.18, 0.90, 1.0], [0.16, 0.42, 1.0], [0.62, 0.32, 1.0]];

/// One agent's colours: its skin and belly, two warm pops and a cool one.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Colors {
    /// `skin`.
    pub skin: P3,
    /// `belly`.
    pub belly: P3,
    /// `pop`.
    pub pop: P3,
    /// `second`.
    pub second: P3,
    /// `cool`.
    pub cool: P3,
}

/// An agent's colours: generated, so it differs from one creature to the next; deterministic from the seed.
pub fn agent_colors(seed: i32) -> Colors {
    let n = |k: i32| substrate_noise(seed.wrapping_mul(13).wrapping_add(k * 7 + 3));
    let pick =
        |k: i32, size: usize| ((n(k) * size as f32) as i32).clamp(0, size as i32 - 1) as usize;
    let a = SKINS[pick(1, SKINS.len())];
    let b = SKINS[pick(2, SKINS.len())];
    let skin = glowing(
        add(a, scale(sub(b, a), 0.2 + 0.6 * n(3))),
        0.85 + 0.45 * n(4),
    );
    let first = pick(5, WARM_POPS.len());
    let second = (first + 1 + pick(6, WARM_POPS.len() - 1)) % WARM_POPS.len();
    let pop = glowing(WARM_POPS[first], 1.05 + 0.35 * n(7));
    let belly = add(skin, scale(sub(pop, skin), 0.45 + 0.4 * n(8)));
    Colors {
        skin,
        belly,
        pop,
        second: glowing(WARM_POPS[second], 1.0 + 0.4 * n(9)),
        cool: glowing(COOL_POPS[pick(10, COOL_POPS.len())], 1.0 + 0.3 * n(11)),
    }
}

/// The ends of the stalk: it shades from a teal at the body to an orange at the foot, nudged toward the creature's pops.
pub fn stalk_ends(colors: &Colors) -> (P3, P3) {
    let teal = [0.12, 0.55, 0.54];
    let orange = [1.0, 0.42, 0.10];
    (
        add(teal, scale(sub(colors.cool, teal), 0.2)),
        add(orange, scale(sub(colors.second, orange), 0.3)),
    )
}

/// The skin material of a ring that keeps `teal` (0 to 1) of the stalk's teal.
pub fn skin_material(teal: f32, roughness: f32) -> Material {
    Material {
        roughness,
        transmission: 0.86,
        emission: teal.clamp(0.0, 1.0),
    }
}

/// Builds `body` into a builder with its opaque and translucent vertices.
pub fn build(body: &Body) -> Builder {
    let mut b = Builder::new(
        Pen {
            optical_multiplier: blur(body.blur_scale),
            material: super::MEMBRANE,
            anchor: Some(body.position),
        },
        body.detail,
    );
    if Model::for_seed(body.seed) == Model::Plumed {
        super::plumed::plumed_agent(&mut b, body);
    } else {
        super::agent_body::agent(&mut b, body);
    }
    b
}

fn blur(value: f32) -> f32 {
    super::mycelium::blur_scale(value)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_agent_is_coloured_by_its_seed_with_pops_that_burn() {
        let all: Vec<Colors> = (0..200).map(|i| agent_colors(i * 7919 + 3)).collect();
        assert_eq!(agent_colors(42), agent_colors(42));
        let distinct = |pick: fn(&Colors) -> P3| {
            let mut seen: Vec<[u32; 3]> = all.iter().map(|c| pick(c).map(f32::to_bits)).collect();
            seen.sort_unstable();
            seen.dedup();
            seen.len()
        };
        assert!(distinct(|c| c.skin) > 150, "skins differ");
        assert!(distinct(|c| c.pop) > 150, "pops differ");
        let brightest = |c: P3| c[0].max(c[1]).max(c[2]);
        let darkest = |c: P3| c[0].min(c[1]).min(c[2]);
        for c in &all {
            assert_ne!(c.pop, c.second, "two different warm pops");
            assert!(brightest(c.pop) >= 0.95 && brightest(c.cool) >= 0.9);
            for color in [c.skin, c.belly, c.pop, c.second, c.cool] {
                assert!(brightest(color) <= 1.0 && darkest(color) >= 0.0);
            }
        }
        // Mostly the family's teal and blue: the skin's blue or green leads on most creatures.
        let cool = all
            .iter()
            .filter(|c| c.skin[2] >= c.skin[0] || c.skin[1] >= c.skin[0])
            .count();
        assert!(cool > 140, "mostly cool bodies");
    }
}
