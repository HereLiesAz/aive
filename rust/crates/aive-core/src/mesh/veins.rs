//! The capillaries: one sparse, wandering vein tree for each Source, as the veins of an eyeball look
//! (`docs/references/capillaries/study.png`). [`grow`] is the tree's geometry, a pure function of the hive's layout and the seeds,
//! so it can be checked without drawing; [`build`] makes it into vertices.
//!
//! A tree enters from far outside the colony, forks a few times down to hairs, and passes by each creature its Source feeds: a limb
//! goes by the creature, just behind it, and carries on. Creatures are never moved. A tree keeps clear of the creatures its Source
//! does not feed and of the queen, so that passing by a creature always means feeding it. Fainter vessels lie behind everything.

use super::{
    add, cosf, cross, length, scale, sinf, sub, unit, Material, Pen, Tube, VertexSink, P3,
};
use crate::rng::DetRng;
use std::f32::consts::PI;

/// How far from the queen a trunk begins: outside the world as the camera frames it.
pub const ENTRY_DISTANCE: f32 = 24.0;
/// How far from the queen a trunk first forks.
const FORK_DISTANCE: f32 = 2.1;
/// The length over which a vessel's widest wave is measured.
const CROOKED_SPAN: f32 = 5.0;
/// The spacing of a vessel's points.
const STEP: f32 = 0.14;
/// The radius of a hair.
const TIP: f32 = 0.004;
/// How far behind a creature's centre a limb passes, in the creature's own radius.
const PASS: f32 = 0.85;
/// A limb already passing this near (in radii) feeds a creature without growing another.
const REACHED: f32 = 1.2;
/// How much of a vessel's end is too fine to feed or to fork from, in points.
const END_POINTS: usize = 10;
/// How many limbs of a tree carry twigs; a Source with many creatures stays sparse.
const TWIGGED_LIMBS: usize = 4;
/// The golden angle: entries stepped by it spread round the circle.
const GOLDEN_ANGLE: f32 = 2.399_963;
/// The vessels behind everything.
const DEEP_VESSELS: usize = 4;

/// A creature (or the queen) in the hive: where the layout put it and how big it is.
#[derive(Clone, Copy, Debug)]
pub struct Body {
    /// Its place; never changed here.
    pub position: P3,
    /// Its radius.
    pub radius: f32,
}

/// One Source and what it feeds.
#[derive(Clone, Debug)]
pub struct Source {
    /// Seeds the tree's shape.
    pub seed: i32,
    /// Which way the trunk comes in: each Source has its own, whoever else is there.
    pub slot: u32,
    /// How much work it has: a thicker trunk for more.
    pub work: u32,
    /// Indices into the bodies of the creatures it feeds.
    pub fed: Vec<usize>,
}

/// What a vessel is in its tree.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Part {
    /// From outside the world to the first fork.
    Trunk,
    /// A main branch: what creatures sit along.
    Limb,
    /// A fork off a limb, down to a hair.
    Twig,
    /// A faint vessel behind everything, of no Source.
    Deep,
}

/// One vessel: a path and its radius at each point.
#[derive(Clone, Debug, PartialEq)]
pub struct Vessel {
    /// Index into the sources; `None` for [`Part::Deep`].
    pub source: Option<usize>,
    /// What it is.
    pub part: Part,
    /// For a limb, the vessel it grows from (an index into the returned list).
    pub parent: Option<usize>,
    /// The point of [`Vessel::parent`] it grows from.
    pub parent_at: usize,
    /// The path, from its root to its tip.
    pub points: Vec<P3>,
    /// The radius at each point.
    pub radii: Vec<f32>,
}

/// The radius of a trunk with `work` tasks: thin, and thicker with more.
pub fn trunk_radius(work: u32) -> f32 {
    (0.034 + 0.012 * (work.max(1) as f32).ln()).min(0.07)
}

fn range(rng: &mut DetRng, from: f32, to: f32) -> f32 {
    from + (to - from) * rng.unit_f32()
}

/// A stream of its own for one thing in a tree, so that adding a creature does not reshape the rest.
fn stream(seed: i32, key: u64) -> DetRng {
    let mut first = DetRng::new(u64::from(seed as u32) ^ key.rotate_left(17));
    DetRng::new(first.next_u64())
}

fn key_of(position: P3) -> u64 {
    (u64::from(position[0].to_bits()) << 32)
        ^ (u64::from(position[1].to_bits()) << 11)
        ^ u64::from(position[2].to_bits())
}

/// Two directions at right angles to `along` and to each other; the first lies as near the screen's plane as it can.
fn sides(along: P3) -> (P3, P3) {
    let reference = if along[2].abs() < 0.9 {
        [0.0, 0.0, 1.0]
    } else {
        [0.0, 1.0, 0.0]
    };
    let a = unit(cross(along, reference));
    (a, unit(cross(along, a)))
}

/// A crooked way from `from` to `to`: three waves across the straight line, none at either end.
fn travel(from: P3, to: P3, r0: f32, r1: f32, rng: &mut DetRng) -> (Vec<P3>, Vec<f32>) {
    let line = sub(to, from);
    let d = length(line);
    let n = ((d / STEP).ceil() as usize).max(4);
    let (a, b) = sides(unit(line));
    // A long way is as crooked along its length as a short one: more waves, not wider ones.
    let span = d.min(CROOKED_SPAN);
    let stretch = d / span.max(0.000_01);
    let mut waves = [[0.0_f32; 3]; 3];
    for (wave, (low, high, share)) in
        waves
            .iter_mut()
            .zip([(1.4, 2.4, 0.055), (5.0, 7.0, 0.018), (12.0, 16.0, 0.005)])
    {
        *wave = [
            range(rng, low, high) * stretch,
            range(rng, 0.0, 6.0),
            span * share,
        ];
    }
    let mut points = Vec::with_capacity(n + 1);
    let mut radii = Vec::with_capacity(n + 1);
    for i in 0..=n {
        let t = i as f32 / n as f32;
        let envelope = (sinf(PI * t) * 2.2).clamp(0.0, 1.0);
        let (mut off, mut deep) = (0.0, 0.0);
        for [f, p, amplitude] in waves {
            off += amplitude * sinf(f * PI * t + p);
            deep += amplitude * cosf(f * PI * t + p) * 0.45;
        }
        let across = add(scale(a, off * envelope), scale(b, deep * envelope));
        points.push(add(add(from, scale(line, t)), across));
        radii.push(r0 + (r1 - r0) * t);
    }
    (points, radii)
}

/// Moves what lies too near a body out to its clearance, so no vessel runs into a creature it does not feed.
fn keep_clear(points: &mut [P3], bodies: &[Body], fed: &[usize]) {
    // Where it moves a point depends on that point alone, so a fork moves with the vessel it grows from and stays joined.
    for p in points.iter_mut() {
        for (i, body) in bodies.iter().enumerate() {
            if fed.contains(&i) {
                continue;
            }
            let clear = body.radius * 1.8 + 0.15;
            let away = sub(*p, body.position);
            let d = length(away);
            if d < clear {
                let direction = if d > 0.000_01 {
                    scale(away, 1.0 / d)
                } else {
                    [0.0, 0.0, -1.0]
                };
                *p = add(body.position, scale(direction, clear));
            }
        }
    }
}

/// A fork off `vessel` at `at`, wandering out to a hair, with forks of its own while `depth` lasts.
#[allow(clippy::too_many_arguments)]
fn twig(
    from: P3,
    heading: P3,
    radius: f32,
    reach: f32,
    depth: u32,
    source: Option<usize>,
    rng: &mut DetRng,
    out: &mut Vec<Vessel>,
) {
    let n = ((reach / STEP).round() as usize).max(4);
    let phase = range(rng, 0.0, 6.0);
    let turns = reach / range(rng, 0.8, 1.1);
    let swing = range(rng, 0.3, 0.6);
    let (a, b) = sides(heading);
    let mut drift = heading;
    let mut at = from;
    let mut points = Vec::with_capacity(n + 1);
    let mut radii = Vec::with_capacity(n + 1);
    for i in 0..=n {
        points.push(at);
        radii.push((radius * (1.0 - 0.75 * i as f32 / n as f32)).max(TIP));
        drift = unit(add(
            drift,
            add(
                scale(a, range(rng, -0.08, 0.08)),
                scale(b, range(rng, -0.05, 0.05)),
            ),
        ));
        let wave = swing * sinf(phase + turns * 2.0 * PI * i as f32 / n as f32);
        let direction = unit(add(scale(drift, cosf(wave)), scale(a, sinf(wave))));
        at = add(at, scale(direction, reach / n as f32));
    }
    let vessel = Vessel {
        source,
        part: Part::Twig,
        parent: None,
        parent_at: 0,
        points,
        radii,
    };
    if depth > 0 {
        forks(&vessel, depth - 1, source, rng, out);
    }
    out.push(vessel);
}

/// Forks along `vessel`: few and far apart, so there is dark between the branches.
fn forks(
    vessel: &Vessel,
    depth: u32,
    source: Option<usize>,
    rng: &mut DetRng,
    out: &mut Vec<Vessel>,
) {
    let n = vessel.points.len();
    let mut side = if rng.unit_f32() < 0.5 { -1.0 } else { 1.0 };
    let mut i = (range(rng, 0.6, 1.5) / STEP) as usize;
    while i + 5 < n {
        let radius = vessel.radii[i] * range(rng, 0.5, 0.66);
        if radius > TIP * 1.4 {
            side = -side;
            let along = unit(sub(
                vessel.points[i + 3],
                vessel.points[i.saturating_sub(3)],
            ));
            let (a, b) = sides(along);
            let turn = range(rng, 0.6, 1.15);
            let out_of_plane = range(rng, -0.5, 0.5);
            let across = unit(add(scale(a, side), scale(b, out_of_plane)));
            let heading = unit(add(scale(along, cosf(turn)), scale(across, sinf(turn))));
            let reach = range(rng, 0.45, 1.0) + radius * 16.0;
            twig(
                vessel.points[i],
                heading,
                radius,
                reach,
                depth,
                source,
                rng,
                out,
            );
        }
        i += ((range(rng, 1.3, 2.4) / STEP) as usize).max(1);
    }
}

/// The nearest a vessel of `limbs` comes to `to`, as (vessel, point, distance), its fine end aside.
fn nearest(out: &[Vessel], limbs: &[usize], to: P3) -> Option<(usize, usize, f32)> {
    let mut best: Option<(usize, usize, f32)> = None;
    for &v in limbs {
        let points = &out[v].points;
        for (i, &p) in points
            .iter()
            .enumerate()
            .take(points.len().saturating_sub(END_POINTS))
        {
            let d = length(sub(p, to));
            if best.is_none_or(|(_, _, shortest)| d < shortest) {
                best = Some((v, i, d));
            }
        }
    }
    best
}

fn tree(bodies: &[Body], source: &Source, index: usize, turn: f32, out: &mut Vec<Vessel>) {
    let w = trunk_radius(source.work);
    let mut rng = stream(source.seed, 1);
    let angle = turn + source.slot as f32 * GOLDEN_ANGLE;
    let direction = unit([cosf(angle), sinf(angle), range(&mut rng, -0.14, 0.14)]);
    let (a, b) = sides(direction);
    let root = scale(direction, ENTRY_DISTANCE);
    let mut fork = add(
        scale(direction, FORK_DISTANCE),
        add(
            scale(a, range(&mut rng, -0.8, 0.8)),
            scale(b, range(&mut rng, -0.5, 0.5)),
        ),
    );
    // The fork itself keeps clear of what this Source does not feed, before anything grows from it.
    keep_clear(std::slice::from_mut(&mut fork), bodies, &source.fed);
    let (mut points, radii) = travel(root, fork, w, w * 0.8, &mut rng);
    keep_clear(&mut points, bodies, &source.fed);
    let trunk = out.len();
    let trunk_end = points.len() - 1;
    let fork = points[trunk_end];
    out.push(Vessel {
        source: Some(index),
        part: Part::Trunk,
        parent: None,
        parent_at: 0,
        points,
        radii,
    });

    // The nearest creature first, so one fed later and farther off only adds to the tree.
    let mut order: Vec<usize> = source
        .fed
        .iter()
        .copied()
        .filter(|&i| i < bodies.len())
        .collect();
    order.sort_by(|&x, &y| {
        length(sub(bodies[x].position, fork))
            .total_cmp(&length(sub(bodies[y].position, fork)))
            .then(x.cmp(&y))
    });
    let mut limbs: Vec<usize> = Vec::new();
    for i in order {
        let body = bodies[i];
        let near = nearest(out, &limbs, body.position);
        if near.is_some_and(|(_, _, d)| d <= body.radius * REACHED) {
            continue;
        }
        let mut rng = stream(source.seed, key_of(body.position));
        // From the fork, or from wherever a limb already runs nearer.
        let from_fork = length(sub(fork, body.position));
        let (parent, at, start, radius) = match near {
            Some((v, p, d)) if d < from_fork && d > 0.6 && out[v].radii[p] > TIP * 3.0 => {
                (v, p, out[v].points[p], out[v].radii[p] * 0.8)
            }
            _ => (trunk, trunk_end, fork, w * 0.66),
        };
        // Behind the creature, so its body is in front of the vein as in the study.
        let behind = unit([range(&mut rng, -0.4, 0.4), range(&mut rng, -0.4, 0.4), -1.0]);
        let by = add(body.position, scale(behind, body.radius * PASS));
        let coming = unit(sub(by, start));
        let (u, v) = sides(coming);
        let onward = unit(add(
            coming,
            add(
                scale(u, range(&mut rng, -0.6, 0.6)),
                scale(v, range(&mut rng, -0.3, 0.3)),
            ),
        ));
        let end = add(by, scale(onward, range(&mut rng, 2.4, 4.6)));
        let passing = (radius * 0.65).max(TIP * 2.0);
        let (mut points, mut radii) = travel(start, by, radius, passing, &mut rng);
        let (rest, thinning) = travel(by, end, passing, TIP, &mut rng);
        points.extend_from_slice(&rest[1..]);
        radii.extend_from_slice(&thinning[1..]);
        keep_clear(&mut points, bodies, &source.fed);
        limbs.push(out.len());
        out.push(Vessel {
            source: Some(index),
            part: Part::Limb,
            parent: Some(parent),
            parent_at: at,
            points,
            radii,
        });
    }

    // One limb goes off into open water and feeds no one: a tree, not a wire to each creature.
    let mut rng = stream(source.seed, 2);
    let side = if rng.unit_f32() < 0.5 { -1.0 } else { 1.0 };
    let onward = unit(add(
        scale(direction, -0.35),
        add(scale(a, side), scale(b, range(&mut rng, -0.4, 0.4))),
    ));
    let end = add(fork, scale(onward, range(&mut rng, 3.2, 5.2)));
    let (mut points, radii) = travel(fork, end, w * 0.6, TIP, &mut rng);
    keep_clear(&mut points, bodies, &source.fed);
    limbs.push(out.len());
    out.push(Vessel {
        source: Some(index),
        part: Part::Limb,
        parent: Some(trunk),
        parent_at: trunk_end,
        points,
        radii,
    });

    let first = limbs.iter().take(TWIGGED_LIMBS - 1).chain(limbs.last());
    let twigged: std::collections::BTreeSet<usize> = first.copied().collect();
    let mut twigs = Vec::new();
    for v in twigged {
        let mut rng = stream(source.seed, key_of(out[v].points[out[v].points.len() - 1]));
        forks(&out[v], 1, Some(index), &mut rng, &mut twigs);
    }
    for mut t in twigs {
        keep_clear(&mut t.points, bodies, &source.fed);
        out.push(t);
    }
}

/// The faint vessels behind the colony, crossing it from edge to edge.
fn deep(seed: i32, out: &mut Vec<Vessel>) {
    let mut rng = stream(seed, 3);
    for i in 0..DEEP_VESSELS {
        let angle = i as f32 * GOLDEN_ANGLE + range(&mut rng, 0.0, 1.0);
        let across = [cosf(angle), sinf(angle), 0.0];
        let aside = [-across[1], across[0], 0.0];
        let offset = range(&mut rng, -4.5, 4.5);
        let depth = range(&mut rng, -10.5, -6.5);
        let from = add(
            add(scale(across, -16.0), scale(aside, offset)),
            [0.0, 0.0, depth],
        );
        let to = add(
            add(
                scale(across, range(&mut rng, 1.0, 6.0)),
                scale(aside, offset + range(&mut rng, -3.0, 3.0)),
            ),
            [0.0, 0.0, depth - 1.0],
        );
        let radius = range(&mut rng, 0.05, 0.08);
        let (points, radii) = travel(from, to, radius, TIP, &mut rng);
        let vessel = Vessel {
            source: None,
            part: Part::Deep,
            parent: None,
            parent_at: 0,
            points,
            radii,
        };
        let mut twigs = Vec::new();
        forks(&vessel, 0, None, &mut rng, &mut twigs);
        out.push(vessel);
        for mut t in twigs {
            t.part = Part::Deep;
            out.push(t);
        }
    }
}

/// Grows every Source's tree through `bodies`, and the faint vessels behind them; nothing at all without a Source.
/// The same `seed` and the same hive give the same trees.
pub fn grow(bodies: &[Body], sources: &[Source], seed: i32) -> Vec<Vessel> {
    let mut out = Vec::new();
    if sources.is_empty() {
        return out;
    }
    let turn = range(&mut stream(seed, 4), 0.0, 2.0 * PI);
    for (index, source) in sources.iter().enumerate() {
        tree(bodies, source, index, turn, &mut out);
    }
    deep(seed, &mut out);
    out
}

/// How a vessel is coloured.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Tone {
    /// Of a Source that still has work: red, and faintly lit from within.
    Live,
    /// Of a Source that has finished: dim, and without the slow breathing light.
    Finished,
    /// Far behind everything, where the lens has it out of focus.
    Deep,
}

impl Tone {
    fn tint(self) -> P3 {
        match self {
            Tone::Live => [0.52, 0.08, 0.11],
            Tone::Finished => [0.34, 0.13, 0.17],
            Tone::Deep => [0.24, 0.08, 0.15],
        }
    }

    fn material(self) -> Material {
        let emission = match self {
            Tone::Live => 0.55,
            Tone::Finished | Tone::Deep => 0.0,
        };
        Material {
            roughness: 0.58,
            transmission: 0.04,
            emission,
        }
    }
}

/// Builds one vessel into `sink`: a tube whose radius follows `radii` (`keep_every` is the builder's detail, 1, 2 or 3).
pub fn build(points: &[P3], radii: &[f32], tone: Tone, keep_every: usize, sink: &mut VertexSink) {
    if points.len() < 2 || radii.len() != points.len() {
        return;
    }
    let last = radii.len() - 1;
    let profile = |u: f32| {
        let at = u.clamp(0.0, 1.0) * last as f32;
        let i = (at as usize).min(last - 1);
        radii[i] + (radii[i + 1] - radii[i]) * (at - i as f32)
    };
    let pen = Pen {
        optical_multiplier: 1.0,
        material: tone.material(),
        anchor: None,
    };
    let thick = radii.iter().copied().fold(0.0_f32, f32::max);
    let sides = if thick > 0.02 { 7 } else { 5 };
    // The width is 1, so the profile is the radius itself.
    pen.tube_with(
        sink,
        keep_every,
        &Tube::new(points, 1.0, tone.tint(), sides).profile(&profile),
    );
}

#[cfg(test)]
mod tests {
    use super::*;

    fn body(x: f32, y: f32, z: f32) -> Body {
        Body {
            position: [x, y, z],
            radius: 0.35,
        }
    }

    /// The queen, then four creatures.
    fn hive() -> Vec<Body> {
        vec![
            body(0.0, 0.0, 0.0),
            body(3.0, 1.0, 0.0),
            body(-2.5, -1.5, 1.0),
            body(1.0, -3.0, -1.0),
            body(-3.0, 2.0, 0.5),
        ]
    }

    fn source(slot: u32, fed: &[usize]) -> Source {
        Source {
            seed: 11 + slot as i32,
            slot,
            work: fed.len() as u32,
            fed: fed.to_vec(),
        }
    }

    fn nearest_to(vessels: &[Vessel], source: usize, to: P3) -> f32 {
        vessels
            .iter()
            .filter(|v| v.source == Some(source))
            .flat_map(|v| v.points.iter())
            .map(|&p| length(sub(p, to)))
            .fold(f32::INFINITY, f32::min)
    }

    #[test]
    fn a_tree_passes_by_each_creature_it_feeds_and_carries_on() {
        let bodies = hive();
        let trees = grow(&bodies, &[source(0, &[1, 2]), source(1, &[3, 4])], 7);
        for (s, fed) in [(0, [1, 2]), (1, [3, 4])] {
            for i in fed {
                let limb = trees
                    .iter()
                    .filter(|v| v.source == Some(s) && v.part == Part::Limb)
                    .find_map(|v| {
                        v.points
                            .iter()
                            .position(|&p| {
                                length(sub(p, bodies[i].position)) <= bodies[i].radius * REACHED
                            })
                            .map(|at| (v, at))
                    });
                let (limb, at) = limb.expect("no limb passes the creature");
                assert!(limb.points.len() - at > END_POINTS / 2, "it ends there");
            }
        }
    }

    #[test]
    fn a_tree_keeps_clear_of_what_its_source_does_not_feed() {
        let bodies = hive();
        let trees = grow(&bodies, &[source(0, &[1, 2]), source(1, &[3, 4])], 7);
        for (s, others) in [(0, [0, 3, 4]), (1, [0, 1, 2])] {
            for i in others {
                assert!(nearest_to(&trees, s, bodies[i].position) > bodies[i].radius * 1.5);
            }
        }
    }

    #[test]
    fn the_same_hive_grows_the_same_trees_and_no_source_grows_none() {
        let bodies = hive();
        let sources = [source(0, &[1, 2])];
        assert_eq!(grow(&bodies, &sources, 7), grow(&bodies, &sources, 7));
        assert_ne!(grow(&bodies, &sources, 7), grow(&bodies, &sources, 8));
        assert!(grow(&bodies, &[], 7).is_empty());
    }

    #[test]
    fn a_trunk_enters_from_outside_and_every_radius_narrows_to_a_hair() {
        let trees = grow(&hive(), &[source(0, &[1, 2])], 7);
        let trunk = &trees[0];
        assert_eq!(trunk.part, Part::Trunk);
        assert!((length(trunk.points[0]) - ENTRY_DISTANCE).abs() < 0.01);
        for v in &trees {
            assert_eq!(v.points.len(), v.radii.len());
            assert!(v.points.iter().all(|p| p.iter().all(|c| c.is_finite())));
            assert!(v.radii.first() >= v.radii.last());
        }
    }

    #[test]
    fn more_work_makes_a_thicker_vein_up_to_a_bound() {
        assert!(trunk_radius(6) > trunk_radius(1));
        assert_eq!(trunk_radius(0), trunk_radius(1));
        assert_eq!(trunk_radius(100_000), 0.07);
    }

    #[test]
    fn a_limb_says_what_it_grows_from() {
        let trees = grow(&hive(), &[source(0, &[1, 2, 4])], 7);
        for v in trees.iter().filter(|v| v.part == Part::Limb) {
            let parent = &trees[v.parent.expect("a limb has a parent")];
            assert!(length(sub(parent.points[v.parent_at], v.points[0])) < 0.001);
        }
    }

    #[test]
    fn a_vessel_builds_whole_vertices_and_a_single_point_builds_none() {
        let mut sink = VertexSink::new();
        build(&[[0.0; 3]], &[0.1], Tone::Live, 1, &mut sink);
        assert_eq!(sink.vertex_count(), 0);
        build(
            &[[0.0; 3], [1.0, 0.0, 0.0]],
            &[0.05, 0.01],
            Tone::Finished,
            1,
            &mut sink,
        );
        assert_eq!(sink.vertex_count(), 7 * 6);
    }
}
