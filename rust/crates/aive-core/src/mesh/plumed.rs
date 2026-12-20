//! Kotlin `SpatialMeshBuilder.plumedAgent` (`SpatialHiveMesh.kt`): the plumed creature, one thin raised-lump body swept along a curve, a
//! single eye at its head, a plume of orange hair along its back, and a few hairs on every raised point. Like the other builder it draws
//! from its generator in Kotlin's order.

use super::agent::{
    has_hitchhikers, has_pores, outgoing_tissue_origin, Body, Model, Tail, TAIL_STUB,
};
use super::agent_body::{hitchhiker, pore_dish};
use super::parts::{eye, filament, rgb, EyeSpec, Filament};
use super::{
    add, catmull_rom, cross, dot, ease, expf, kmax, mix, round_even, round_to_int, scale, sinf,
    sub, unit, Builder, Tube, CATCHLIGHT, FIXED_HUE_HAIR, ORIGIN, P3, PLUMED_SKIN,
};
use crate::kotlin_random::KotlinRandom;
use std::f32::consts::PI;

/// Builds a plumed creature.
pub fn plumed_agent(b: &mut Builder, body: &Body) {
    let r = body.radius * 1.5;
    let seed = body.seed;
    let detail = body.detail;
    let mut rng = KotlinRandom::new(body.genome.map_or(seed, |g| g.arbor_seed));
    let at = |x: f32, y: f32, z: f32| add(body.position, scale([x, y, z], r));
    let mint = rgb(0.31, 0.83, 0.62);
    let pink = rgb(1.06, 0.65, 0.79);
    let orange = rgb(1.0, 0.39, 0.014);
    let head = at(0.43, 0.15, 0.16);
    let tail = Tail::of(body, Model::Plumed);
    let plumed_tail = tail.model == Model::Plumed;
    let tail_points: Vec<P3> = if plumed_tail {
        vec![
            at(-0.67, -0.54, -0.19),
            at(-0.54, -1.36, -0.04),
            at(-0.34, -2.16, 0.18),
        ]
    } else {
        [0.16_f32, 0.43, 0.72]
            .iter()
            .map(|&k| add(body.position, tail.offset(r, k * TAIL_STUB)))
            .collect()
    };
    // The body ends where the tissue begins: the tissue's origin closes the curve unless the last tail point already is it.
    let mut knots = vec![at(1.37, 0.24, 0.44), head, at(-0.25, 0.06, -0.13)];
    knots.extend(tail_points);
    if !plumed_tail {
        knots.push(outgoing_tissue_origin(body));
    }
    let curve = catmull_rom(&knots, 12);
    let sides: usize = 28;
    let last = curve.len() - 1;
    // Each raised point supplies the pink patch and the attachment point for its hairs. The rings are authored against the 73-point
    // curve; a shorter curve (the Plumed tail stub) scales them to its own length.
    let lumps: Vec<(usize, usize)> = [
        (8_usize, 14_usize),
        (13, 23),
        (19, 10),
        (25, 16),
        (32, 3),
        (38, 17),
        (44, 24),
        (50, 10),
        (57, 15),
        (63, 2),
        (68, 19),
    ]
    .iter()
    .map(|&(ring, crest)| {
        let scaled = round_to_int((ring * last) as f32 / 72.0);
        (scaled.clamp(1, curve.len() as i32 - 2) as usize, crest)
    })
    .collect();
    let relief: Vec<Vec<f32>> = (0..curve.len())
        .map(|ring| {
            (0..sides)
                .map(|side| {
                    let mut best = f32::NEG_INFINITY;
                    for &(ridge, crest) in &lumps {
                        let axial = (ring as i32 - ridge as i32) as f32 / 2.25;
                        let gap = (side as i32 - crest as i32).abs();
                        let radial = gap.min(sides as i32 - gap) as f32 / 3.15;
                        let v = expf(-(axial * axial + radial * radial));
                        best = kmax(best, v);
                    }
                    best
                })
                .collect()
        })
        .collect();
    let radial_shape = |ring: usize, angle: f32| {
        let side = (round_even(angle * sides as f32 / (2.0 * PI)) as i32 % sides as i32) as usize;
        1.0 + 0.59 * relief[ring][side] + 0.07 * sinf(3.0 * angle - ring as f32 * 0.36)
    };
    let radial_tint =
        |ring: usize, side: usize| mix(mint, pink, ease(0.08, 0.91, relief[ring][side]));
    let profile = |_: f32| 0.102;
    let skin = b.tube(
        &Tube::new(&curve, r, mint, sides)
            .material(PLUMED_SKIN)
            .follow_profile_normals()
            .radial_shape(&radial_shape)
            .radial_tint(&radial_tint)
            .profile(&profile),
    );
    let gaze = unit([0.44, 0.075, 0.90]);
    let lens = at(1.22, 0.22, 0.42);
    let eye_radius = r * 0.20;
    eye(b, &EyeSpec::new(lens, gaze, eye_radius, seed & -4, mint));
    b.sphere(
        add(
            add(lens, scale(gaze, eye_radius * 1.255)),
            [0.0, eye_radius * 0.13, 0.0],
        ),
        eye_radius * 0.064,
        rgb(0.80, 0.96, 1.0),
        6,
        CATCHLIGHT,
    );

    let sweep = unit([-1.0, 0.31, -0.16]);
    for it in 0..166_usize {
        let pick = 2 + rng.next_int_below(5) as usize;
        let up = 0.071 + rng.next_float() * 0.025;
        let depth = (rng.next_float() - 0.5) * 0.095;
        let root = add(curve[pick], scale([0.0, up, depth], r));
        let direction = [
            -0.65 - rng.next_float() * 0.82,
            0.42 + rng.next_float() * 0.56,
            (rng.next_float() - 0.5) * 0.69,
        ];
        let len = r * (0.72 + 1.64 * rng.next_float());
        let tint = mix(orange, rgb(1.0, 0.15, 0.019), rng.next_float() * 0.60);
        let mut h = Filament::new(root, direction, len, 0.53, sweep, r * 0.0085, tint);
        h.fork = it % 9 == 0;
        h.dew = 0.0;
        h.material = FIXED_HUE_HAIR;
        filament(b, &h, &mut rng);
    }
    let hot_pink = rgb(1.0, 0.022, 0.48);
    let teal_hair = rgb(0.01, 0.91, 0.74);
    for &(ring, side) in &lumps {
        let sample = skin[ring][side];
        let forward = unit(sub(curve[ring + 1], curve[ring - 1]));
        for hair in -1..=1_i32 {
            let h = hair as f32;
            let middle = add(
                sample.p,
                scale(add(scale(sample.n, 0.11), scale(forward, h * 0.06)), r),
            );
            let tip = add(
                middle,
                scale(
                    add(scale(sample.n, 0.11), scale(forward, 0.07 + h * 0.045)),
                    r,
                ),
            );
            let tint = if rng.next_boolean() {
                hot_pink
            } else {
                teal_hair
            };
            let fall = |u: f32| 1.0 - u * 0.92;
            let strand = [sample.p, middle, tip];
            b.tube(
                &Tube::new(&strand, r * 0.0058, tint, 3)
                    .material(FIXED_HUE_HAIR)
                    .profile(&fall),
            );
        }
    }
    let tube_radius = r * 0.102;
    // The plume's own thread is its stalk, so it carries what a stalk carries, scaled to its thin body.
    // A honeycomb patch of pores on some: planar hexagons laid on the tube's surface, darker than the skin, each with a faint pale rim.
    if has_pores(seed) && !detail.sparse() {
        let mut pores = KotlinRandom::new(seed ^ 0x70DE5);
        let ring0 = (16 + pores.next_int_range(0, 40)) as usize;
        let side0 = pores.next_int_below(sides as i32) as usize;
        let centre = curve[ring0];
        let axis = unit(sub(curve[ring0 + 1], curve[ring0 - 1]));
        let first = skin[ring0][side0];
        let across = unit(cross(first.n, axis));
        let lean = detail.lean();
        let rings: i32 = if lean { 1 } else { 2 };
        let pitch = tube_radius * if lean { 1.15 } else { 0.85 };
        let half = pitch * 0.5 * 0.94;
        let dish = scale(mix(mint, pink, 0.4), 0.95);
        let lip = scale(mix(mint, orange, 0.5), 0.85);
        // The nearest point on the tube's surface, and the way out from it.
        let on_tube = |q: P3| {
            let v = sub(q, centre);
            let along = scale(axis, dot(v, axis));
            let radial = unit(sub(v, along));
            let radial = if radial == ORIGIN { first.n } else { radial };
            (add(add(centre, along), scale(radial, tube_radius)), radial)
        };
        for q in -rings..=rings {
            for row in -rings..=rings {
                if (q + row).abs() > rings {
                    continue;
                }
                let flat = add(
                    add(first.p, scale(axis, pitch * row as f32 * 0.866)),
                    scale(across, pitch * (q as f32 + row as f32 * 0.5)),
                );
                let (mid, up) = on_tube(flat);
                let corners: Vec<(P3, P3)> = (0..6)
                    .map(|k| {
                        let t = PI / 6.0 + PI / 3.0 * k as f32;
                        on_tube(add(
                            mid,
                            scale(
                                add(scale(axis, sinf(t)), scale(across, super::cosf(t))),
                                half,
                            ),
                        ))
                    })
                    .collect();
                pore_dish(b, lean, mid, up, half, dish, lip, &corners);
            }
        }
    }
    // Tiny armoured hitchhikers on the thread of some (two to four, five on Cinematic; none in a Lean world).
    if has_hitchhikers(seed) && !detail.lean() {
        let mut riders = KotlinRandom::new(seed ^ 0x417C4);
        let from = curve.len() / 2;
        let count = 2 + riders.next_int_range(0, if body.cinematic { 4 } else { 3 });
        for _ in 0..count {
            let i = from + riders.next_int_below((curve.len() - 4 - from) as i32) as usize;
            let along = unit(sub(curve[i + 1], curve[i - 1]));
            hitchhiker(
                b,
                &mut riders,
                curve[i],
                along,
                tube_radius,
                tube_radius,
                [2.4, 1.0, 0.40, 0.15],
            );
        }
    }
}
