//! Kotlin `SpatialMeshBuilder.agent` for every model but the plumed one (`SpatialHiveMesh.kt`): the bulb swept along its stalk as one
//! surface, the eyes in their sockets, veils, the sail or the fan, the pores, the hitchhikers, the hair. The operations are Kotlin's, in
//! Kotlin's order, because the creature's two random generators are drawn from in that order.

use super::agent::{
    agent_colors, has_hitchhikers, has_pores, skin_material, stalk_ends, Body, Model, Tail,
    TAIL_STUB,
};
use super::parts::{
    catchlight, eye, filament, perforated_sail, rgb, trumpet, veil, EyeSpec, Filament,
};
use super::{
    add, at_least, at_most, atan2f, cosf, cross, dot, ease, expf, glowing, kmax, kmin, length, mix,
    powf, round_even, scale, sinf, sqrtf, sub, unit, Builder, Material, Sample, Tube, ARMOUR,
    MEMBRANE, NEURON_SKIN, ORIGIN, P3, PORE, SOLID, SPORE, TISSUE, VEIL,
};
use crate::kotlin_random::KotlinRandom;
use std::f32::consts::PI;

pub(crate) const UP: P3 = [0.0, 1.0, 0.0];

/// The creature's body surface: the spine and radius of every ring, and the sculpt that makes the bulb lopsided.
struct Hull {
    c: P3,
    r: f32,
    spine: Vec<P3>,
    radius: Vec<f32>,
    bulb_rings: usize,
    variant: usize,
    many_eye: bool,
    phase: f32,
    face: f32,
}

impl Hull {
    /// Lopsided lobes run around the entire bulb, including the side facing away from the lens.
    fn sculpt(&self, i: usize, angle: f32) -> f32 {
        if i > self.bulb_rings || self.variant == 1 {
            return 1.0;
        }
        let w = i as f32 / self.bulb_rings as f32;
        let a = angle + self.phase;
        let face = self.face;
        let relief = match self.variant {
            0 => {
                let seam = powf(cosf(2.0 * (a + 0.24 * sinf(w * 14.0))), 12.0);
                0.20 * cosf(a + w * 4.0) - 0.21 * seam
                    + 0.115 * sinf(8.0 * a + 1.6 * sinf(w * 19.0)) * cosf(w * 22.0 + 2.0 * a)
            }
            2 => {
                let mut lobes = 0.14 * cosf(a + w * 5.0);
                for lobe in 0..6_usize {
                    let longitude = lobe as f32 * 2.39996;
                    let latitude = 0.29 + 0.087 * ((lobe * 5) % 6) as f32;
                    let distance = (w - latitude) / 0.17;
                    let around = powf(0.5 + 0.5 * cosf(a - longitude), 9.0);
                    lobes +=
                        (0.60 + 0.105 * (lobe % 3) as f32) * around * expf(-distance * distance);
                }
                lobes
            }
            4 => 0.19 * cosf(a + w * 3.0) + 0.088 * sinf(5.0 * a - w * 7.0),
            5 => {
                0.17 * cosf(2.0 * a + w * 5.0)
                    + 0.14 * sinf(3.0 * a - w * 9.0)
                    + 0.12 * cosf(a + w * 5.0)
                    + 0.036 * sinf(14.0 * a + w * 27.0) * cosf(w * 59.0)
            }
            7 => 0.17 * cosf(a + w * 4.0) + 0.12 * sinf(3.0 * a - w * 7.0),
            8 => {
                0.12 * cosf(2.0 * angle + w)
                    + 0.28 * cosf(angle + w * 3.0)
                    + 0.19 * sinf(4.0 * a + w * 9.0)
                    + 0.13 * cosf(a * 8.0 - w * 17.0)
                    + 0.07 * sinf(a * 17.0 + w * 35.0) * cosf(w * 41.0)
                    + 0.39
                        * expf(-powf((w - 0.38) / 0.23, 2.0))
                        * powf(
                            at_least(
                                kmax(cosf(angle - face - 0.83), cosf(angle - face + 0.83)),
                                0.0,
                            ),
                            12.0,
                        )
                    + 0.42
                        * expf(-powf((w - 0.24) / 0.17, 2.0))
                        * powf(
                            at_least(
                                kmax(cosf(angle - face - 1.70), cosf(angle - face + 1.61)),
                                0.0,
                            ),
                            8.0,
                        )
            }
            _ => {
                0.18 * cosf(a - w * 3.1) + 0.11 * cosf(2.0 * a + w * 2.3)
                    - 0.055 * powf(cosf(7.0 * (a + w * 0.42)), 6.0)
            }
        };
        1.0 + relief * sinf(PI * w)
    }

    /// The onion's pointed crown leans, then rolls into a broad lower bulb and a narrow root.
    fn bulb_offset(&self, i: usize) -> P3 {
        if i > self.bulb_rings {
            return ORIGIN;
        }
        let w = i as f32 / self.bulb_rings as f32;
        let (r, phase) = (self.r, self.phase);
        if self.many_eye {
            return scale(
                [-0.48 * w * w * sinf(PI * w), 0.0, 0.15 * sinf(2.0 * PI * w)],
                r,
            );
        }
        if self.variant == 2 {
            let swell = sinf(PI * w);
            return scale(
                [
                    0.31 * sinf(w * 7.0 + phase),
                    0.0,
                    0.27 * cosf(w * 5.0 + phase),
                ],
                r * swell,
            );
        }
        if self.variant == 8 {
            return scale(
                [0.41 * sinf(w * 6.0 + 0.5), 0.0, 0.24 * sinf(4.0 * w)],
                r * sinf(PI * w),
            );
        }
        if self.variant != 3 {
            return ORIGIN;
        }
        let crown = powf(1.0 - w, 2.45);
        scale([1.11 * crown, 0.0, 0.47 * crown * cosf(phase)], r)
    }

    fn surface_point(&self, angle: f32, w: f32) -> P3 {
        let slot = w.clamp(0.0, 1.0) * self.bulb_rings as f32;
        let i = slot as usize;
        let next = (i + 1).min(self.bulb_rings);
        let t = slot - i as f32;
        let radial = [cosf(angle), 0.0, sinf(angle)];
        let a = add(
            add(self.spine[i], self.bulb_offset(i)),
            scale(radial, self.radius[i] * self.sculpt(i, angle)),
        );
        let b = add(
            add(self.spine[next], self.bulb_offset(next)),
            scale(radial, self.radius[next] * self.sculpt(next, angle)),
        );
        mix(a, b, t)
    }

    fn outward(&self, angle: f32, w: f32) -> P3 {
        let direction = [cosf(angle), 0.0, sinf(angle)];
        let height = w.clamp(0.025, 0.975);
        let around = sub(
            self.surface_point(angle + 0.014, height),
            self.surface_point(angle - 0.014, height),
        );
        let along = sub(
            self.surface_point(angle, height + 0.018),
            self.surface_point(angle, height - 0.018),
        );
        let normal = unit(cross(around, along));
        if normal == ORIGIN {
            direction
        } else if dot(normal, direction) < 0.0 {
            scale(normal, -1.0)
        } else {
            normal
        }
    }
}

/// What the eyes need of the body.
struct Eyes<'a> {
    hull: &'a Hull,
    bulb_top: f32,
    bulb_height: f32,
    plain_iris: bool,
}

#[allow(clippy::too_many_arguments)]
fn portrait_eye(
    b: &mut Builder,
    e: &Eyes<'_>,
    rng: &mut KotlinRandom,
    angle: f32,
    height: f32,
    eye_radius: f32,
    tint: P3,
    iris_color: Option<i32>,
    turret: bool,
) {
    let hull = e.hull;
    let face = hull.face;
    let at = hull.surface_point(angle, height);
    let radial = [cosf(angle), 0.0, sinf(angle)];
    let normal = mix(radial, hull.outward(angle, height), 0.38);
    let forward = [cosf(face), 0.0, sinf(face)];
    let d = unit(if turret {
        mix(normal, forward, 0.54)
    } else {
        normal
    });
    let eye_seed = rng.next_int();
    let palette_slot = iris_color.unwrap_or(if e.plain_iris { 0 } else { eye_seed & 3 });
    let socket = |p: P3| {
        let local = sub(p, hull.c);
        let w = ((e.bulb_top - local[1]) / e.bulb_height).clamp(0.0, 1.0);
        let slot = w * hull.bulb_rings as f32;
        let ring = slot as usize;
        let lean = mix(
            hull.bulb_offset(ring),
            hull.bulb_offset((ring + 1).min(hull.bulb_rings)),
            slot - ring as f32,
        );
        let radial_point = sub(local, lean);
        let socket_angle = atan2f(radial_point[2], radial_point[0]);
        sub(
            hull.surface_point(socket_angle, w),
            scale(d, eye_radius * 0.06),
        )
    };
    let mut spec = EyeSpec::new(at, d, eye_radius, (eye_seed & -4) | palette_slot, tint);
    spec.aperture_width = if turret { 0.55 } else { 0.90 };
    spec.aperture_height = if turret { 1.21 } else { 1.0 };
    spec.round_aperture = turret;
    spec.socket = Some(&socket);
    eye(b, &spec);
    catchlight(b, sub(at, scale(d, eye_radius * 0.16)), d, eye_radius);
}

fn hex_pores_clear(taken: &[f32], a: f32) -> f32 {
    taken
        .iter()
        .map(|&t| atan2f(sinf(a - t), cosf(a - t)).abs())
        .fold(f32::INFINITY, |m, v| if v < m { v } else { m })
}

/// The dish of a pore on a body's surface, Kotlin's inline pore: `corners` are the six points of the hexagon on the surface and the way
/// out from each, `mid` and `up` its centre and the way out from it. The floor rests just above the skin and the lip a little higher, so
/// the pore reads as sunk within its rim.
#[allow(clippy::too_many_arguments)]
pub(crate) fn pore_dish(
    b: &mut Builder,
    lean: bool,
    mid: P3,
    up: P3,
    half: f32,
    dish: P3,
    lip: P3,
    corners: &[(P3, P3)],
) {
    let lift = half * 0.35;
    let lip_height = half * 0.14;
    let samples: Vec<Sample> = corners
        .iter()
        .map(|&(p, n)| {
            // The wall leans in toward the pore's axis, so the shading reads as a dish.
            Sample::tinted(
                add(p, scale(up, lift + lip_height)),
                unit(add(n, scale(unit(sub(mid, p)), 0.55))),
                scale(dish, 1.25),
            )
        })
        .collect();
    let floor = Sample::tinted(add(mid, scale(up, lift)), up, scale(dish, 0.7));
    if lean {
        for k in 0..6 {
            b.triangle([samples[k], samples[(k + 1) % 6], floor], dish, Some(PORE));
        }
    } else {
        let inner: Vec<Sample> = corners
            .iter()
            .map(|&(p, _)| {
                Sample::tinted(
                    add(mix(p, mid, 0.45), scale(up, lift + lip_height * 0.3)),
                    unit(add(up, scale(unit(sub(mid, p)), 0.25))),
                    scale(dish, 0.85),
                )
            })
            .collect();
        for k in 0..6 {
            let n = (k + 1) % 6;
            b.triangle([samples[k], samples[n], inner[n]], dish, Some(PORE));
            b.triangle([samples[k], inner[n], inner[k]], dish, Some(PORE));
            b.triangle([inner[k], inner[n], floor], dish, Some(PORE));
        }
    }
    let rim: Vec<P3> = (0..=6)
        .map(|k| add(corners[k % 6].0, scale(up, lift + lip_height * 1.1)))
        .collect();
    b.tube(&Tube::new(&rim, half * 0.11, lip, if lean { 3 } else { 4 }).material(MEMBRANE));
}

/// One armoured hitchhiker on a thread at `at` (Kotlin's inline one): a dark-teal shell of scalloped plates running along the thread,
/// gripped on by two small feet, a lit rim round it and a cyan bead at its head. `dims` are the length's base and spread and the
/// width's base and spread, all times `unit_length`; `radius` is the thread's.
pub(crate) fn hitchhiker(
    b: &mut Builder,
    riders: &mut KotlinRandom,
    at: P3,
    along: P3,
    radius: f32,
    unit_length: f32,
    dims: [f32; 4],
) {
    let shell = rgb(0.05, 0.20, 0.22);
    let glint = rgb(0.18, 0.8, 0.95);
    let reference = if along[1].abs() > 0.9 {
        [1.0, 0.0, 0.0]
    } else {
        UP
    };
    let s1 = unit(cross(along, reference));
    let s2 = cross(along, s1);
    let angle = riders.next_float() * 2.0 * PI;
    let out = add(scale(s1, cosf(angle)), scale(s2, sinf(angle)));
    let len = unit_length * (dims[0] + dims[1] * riders.next_float());
    let width = unit_length * (dims[2] + dims[3] * riders.next_float());
    let base = add(at, scale(out, radius + width * 0.45));
    let sign = if riders.next_boolean() { 1.0 } else { -1.0 };
    let heading = unit(add(scale(along, sign), scale(out, 0.28)));
    let path: Vec<P3> = (0..=16)
        .map(|k| {
            let t = k as f32 / 16.0;
            add(
                add(base, scale(heading, len * t)),
                scale(out, width * 0.3 * sinf(PI * t)),
            )
        })
        .collect();
    let plates = (4 + riders.next_int_range(0, 2)) as f32;
    let scallop = |u: f32| {
        powf(sinf(PI * (0.06 + 0.88 * u)), 0.55)
            * (0.7 + 0.3 * powf(sinf(PI * plates * u).abs(), 0.6))
    };
    let tint_at = |u: f32| {
        mix(
            scale(shell, 0.7),
            scale(shell, 1.5),
            sinf(PI * plates * u).abs(),
        )
    };
    b.tube(
        &Tube::new(&path, width, shell, 6)
            .material(ARMOUR)
            .tint_at(&tint_at)
            .profile(&scallop),
    );
    b.glassly(|b| {
        b.tube(
            &Tube::new(&path, width * 1.25, scale(glint, 0.22), 6)
                .material(VEIL)
                .profile(&scallop),
        );
    });
    for k in [5_usize, 11] {
        let leg = [path[k], add(at, scale(out, radius * 0.9))];
        b.tube(&Tube::new(&leg, width * 0.2, shell, 3).material(ARMOUR));
    }
    b.sphere(
        add(path[path.len() - 1], scale(heading, width * 0.3)),
        width * 0.45,
        glowing(glint, 1.1),
        5,
        SPORE,
    );
}

/// Builds an agent that is not plumed.
pub fn agent(b: &mut Builder, body: &Body) {
    // The inherited body seed also fixes the eyes. Functional pigment remains a property of the role.
    let mut rng = KotlinRandom::new(body.genome.map_or(body.seed, |g| g.body_seed));
    let mut arbor_rng = KotlinRandom::new(body.genome.map_or(body.seed, |g| g.arbor_seed));
    let pigment = body.genome.map(|g| g.pigment.tint());
    let accent = body.genome.and_then(|g| g.accent).map(|s| s.tint());
    let r = body.radius * 1.5;
    let c = body.position;
    let seed = body.seed;
    let model = Model::for_seed(seed);
    let variant = model.ordinal();
    let has_crooked_eyestalk = model == Model::Eyestalk;
    let many_eye = model == Model::ManyEye;
    let finned = model == Model::Sail || model == Model::Fan;
    let phase = (seed as u32 % 628) as f32 / 100.0;
    let detail = body.detail;
    let keep_every = detail.keep_every();
    // Colour is generated per creature (see `agent_colors`).
    let colors = agent_colors(seed);
    let skin = match model {
        Model::Sail => rgb(0.055, 0.68, 0.65),
        Model::Fan => rgb(0.11, 0.40, 0.91),
        _ => colors.skin,
    };
    let warm = if finned {
        rgb(1.0, 0.29, 0.042)
    } else {
        colors.pop
    };
    let ember = if finned {
        rgb(0.95, 0.082, 0.32)
    } else {
        colors.second
    };
    let cyan = if finned {
        rgb(0.062, 0.84, 1.0)
    } else {
        colors.cool
    };
    let belly = if variant == 2 || finned {
        warm
    } else {
        colors.belly
    };
    let skin_roughness = match model {
        Model::Sail => 0.158,
        Model::Fan => 0.184,
        _ => 0.17,
    };
    let body_material = Material {
        roughness: skin_roughness,
        ..NEURON_SKIN
    };
    let wind_draw = rng.next_float();
    let wind_angle = body
        .genome
        .map_or(wind_draw, |g| KotlinRandom::new(g.arbor_seed).next_float())
        * 2.0
        * PI;
    let wind = unit([cosf(wind_angle), 0.25, sinf(wind_angle)]);
    b.pen.material = MEMBRANE;

    // The spine runs from the top of the bulb down the stalk; the skin is one surface swept along it, so bulb and stalk are one piece.
    let bulb_top = r * model.bulb_top();
    let bulb_height = r * model.bulb_height();
    let tail = Tail::of(body, model);
    let bulb_rings: usize = if variant == 1 { 16 } else { 34 };
    let stalk_rings: usize = 40;
    let mut spine: Vec<P3> = Vec::new();
    let mut radius: Vec<f32> = Vec::new();
    let mut tint: Vec<P3> = Vec::new();
    let mut skins: Vec<Material> = Vec::new();
    // The stalk shades teal at the body to orange at the foot.
    let (stalk_teal, stalk_foot) = stalk_ends(&colors);
    let bulb_r = r * match variant {
        0 => 1.26,
        1 => 1.76,
        2 => 1.24,
        4 => 1.39,
        5 => 1.35,
        7 => 0.91,
        8 => 1.36,
        _ => 1.12,
    };
    let neck = r * if finned { 0.29 } else { 0.20 };
    for i in 0..=bulb_rings {
        let w = i as f32 / bulb_rings as f32;
        spine.push(add(c, [0.0, bulb_top - bulb_height * w, 0.0]));
        let dome = if w < 0.5 {
            sqrtf(at_least(1.0 - ((0.5 - w) / 0.5) * ((0.5 - w) / 0.5), 0.0))
        } else {
            1.0
        };
        let taper = if w < 0.5 {
            1.0
        } else {
            (1.0 - powf(ease(0.5, 1.0, w), if variant == 1 { 0.6 } else { 0.85 }))
                * (1.0 - neck / bulb_r)
                + neck / bulb_r
        };
        let skirt = match variant {
            0 => powf(at_least(sinf(PI * w), 0.0), 0.46),
            2 => powf(at_least(sinf(PI * w), 0.0), 0.67) * (0.94 + 0.07 * sinf(w * 8.0 + phase)),
            3 => powf(at_least(sinf(PI * powf(w, 2.05)), 0.0), 0.79),
            4 => powf(at_least(sinf(PI * w), 0.0), 1.4) * (1.0 - ease(0.38, 1.0, w) * 0.62),
            5 => powf(at_least(sinf(PI * w), 0.0), 0.53) * (1.03 + 0.09 * sinf(w * 7.0)),
            7 => powf(at_least(sinf(PI * powf(w, 0.77)), 0.0), 0.72),
            8 => powf(at_least(sinf(PI * w), 0.0), 0.72) * (1.06 - 0.23 * w),
            _ => dome * taper,
        };
        let bulb_radius = bulb_r * skirt * (1.0 + 0.04 * sinf(w * 9.0 + phase));
        let funnel = if variant == 1 {
            bulb_radius
        } else {
            bulb_radius + neck * ease(0.78, 1.0, w)
        };
        radius.push(at_least(funnel, 0.02 * r));
        let joined = ease(0.9, 1.0, w);
        tint.push(mix(
            mix(skin, belly, ease(0.4, 1.0, w) * 0.9),
            stalk_teal,
            joined,
        ));
        skins.push(skin_material(joined, skin_roughness));
    }
    for j in 1..=stalk_rings {
        let s = j as f32 / stalk_rings as f32;
        spine.push(add(
            add(c, [0.0, bulb_top - bulb_height, 0.0]),
            tail.offset(r, s * TAIL_STUB),
        ));
        radius.push(
            neck * powf(1.0 - s, 1.7) * (1.0 + 0.3 * sinf(s * 11.0 + phase) * (1.0 - s))
                + 0.012 * r,
        );
        tint.push(mix(stalk_teal, stalk_foot, ease(0.12, 0.85, s)));
        skins.push(skin_material(1.0 - ease(0.12, 0.7, s), skin_roughness));
    }
    let face = PI / 2.0
        + (rng.next_float() - 0.5)
            * if has_crooked_eyestalk || many_eye || finned {
                0.34
            } else {
                1.8
            };
    let hull = Hull {
        c,
        r,
        spine,
        radius,
        bulb_rings,
        variant,
        many_eye,
        phase,
        face,
    };
    let spine = &hull.spine;
    let radius = &hull.radius;

    let skin_surface = |b: &mut Builder, inner: bool| {
        let tint_at = |u: f32| {
            scale(
                tint[round_even(u * (tint.len() - 1) as f32) as usize],
                if inner { 0.24 } else { 1.0 },
            )
        };
        let radial_shape = |ring: usize, angle: f32| hull.sculpt(ring, PI / 2.0 - angle);
        let lateral = |ring: usize| hull.bulb_offset(ring);
        let material_at = |u: f32| skins[round_even(u * (skins.len() - 1) as f32) as usize];
        let profile = |u: f32| {
            radius[round_even(u * (radius.len() - 1) as f32) as usize]
                * if inner { 0.70 } else { 1.0 }
        };
        let mut t = Tube::new(spine, 1.0, skin, if variant == 1 { 22 } else { 54 })
            .material(if inner { TISSUE } else { NEURON_SKIN })
            .tint_at(&tint_at)
            .follow_profile_normals()
            .radial_shape(&radial_shape)
            .profile(&profile);
        if variant == 2 || variant == 3 || variant == 8 || many_eye {
            t = t.lateral_offset(&lateral);
        }
        if !inner {
            t = t.material_at(&material_at);
        }
        b.tube(&t);
    };
    if finned {
        skin_surface(b, true);
        b.glassly(|b| skin_surface(b, false));

        // The denser inner tissue writes depth. The membrane then catches light over it.
        let interior = |angle: f32, w: f32, depth: f32| {
            let ring = ((w * bulb_rings as f32) as i32).clamp(0, bulb_rings as i32) as usize;
            add(
                add(spine[ring], hull.bulb_offset(ring)),
                scale(
                    [cosf(angle), 0.0, sinf(angle)],
                    radius[ring] * hull.sculpt(ring, angle) * depth,
                ),
            )
        };
        let mut organs = KotlinRandom::new(seed ^ 0x51A11);
        let tissue = rgb(0.82, 0.19, 0.34);
        let luminous_tissue = Material {
            emission: 0.76,
            ..TISSUE
        };
        for i in 0..8_usize {
            let angle = i as f32 * PI / 4.0 + 0.3 * organs.next_float();
            let height = 0.62 + 0.11 * organs.next_float();
            let lo = interior(angle + 0.43, 0.81, 0.78);
            let hi = interior(angle - 0.35, 0.34, 0.83);
            let organ = interior(angle, height, 0.82);
            let branch = super::catmull_rom(
                &[
                    lo,
                    interior(angle + 0.24, 0.68, 0.86),
                    organ,
                    interior(angle - 0.19, 0.43, 0.86),
                    hi,
                ],
                5,
            );
            let profile = |t: f32| 0.48 + 0.52 * sinf(PI * t);
            b.tube(
                &Tube::new(&branch, r * 0.051, tissue, 7)
                    .material(luminous_tissue)
                    .profile(&profile),
            );
            let color = if i % 3 == 0 {
                rgb(1.0, 0.38, 0.052)
            } else {
                mix(tissue, cyan, 0.42)
            };
            b.sphere(
                organ,
                super::kmin(
                    r * 0.135,
                    length(sub(organ, interior(angle, height, 1.0))) * 0.82,
                ),
                color,
                10,
                luminous_tissue,
            );
        }
    } else {
        skin_surface(b, false);
    }
    // Small bead swellings along the stalk, like drops strung on a thread.
    let swellings: &[usize] = if finned {
        &[6, 14, 23, 29, 35]
    } else if many_eye {
        &[3, 8, 12, 18, 25, 31]
    } else if has_crooked_eyestalk {
        &[7, 14, 22]
    } else {
        &[9, 19, 29]
    };
    for &j in swellings {
        let i = bulb_rings + j;
        let swell = if has_crooked_eyestalk || many_eye || finned {
            radius[i] * 1.26
        } else {
            radius[i] * 1.9 + 0.01 * r
        };
        b.sphere(
            spine[i],
            swell,
            glowing(tint[i], 1.15 + 0.6 * (1.0 - j as f32 / stalk_rings as f32)),
            8,
            MEMBRANE,
        );
    }
    // Veils: crinkled translucent wings, on every saucer and on about a third of the others.
    let veiled = !has_crooked_eyestalk
        && !many_eye
        && !finned
        && (variant == 1 || (seed as u32).is_multiple_of(3));
    if veiled {
        let violet = mix(colors.second, cyan, 0.5);
        let aqua = mix(skin, cyan, 0.4);
        for k in [-1.0_f32, 1.0] {
            let a = face + k * (PI / 2.0 + 0.25 * (rng.next_float() - 0.5));
            let root = hull.surface_point(a, if variant == 1 { 0.5 } else { 0.4 });
            let out = hull.outward(a, 0.45);
            let width = r * (0.9 + 0.4 * rng.next_float());
            let long = r * (1.0 + 0.5 * rng.next_float());
            let ripple = rng.next_float() * 6.0;
            veil(
                b,
                root,
                unit([out[0], out[1] * 0.3 + 0.15, out[2]]),
                UP,
                width,
                long,
                ripple,
                violet,
                aqua,
            );
        }
    }

    match model {
        Model::Sail => {
            let front = [cosf(face), 0.0, sinf(face)];
            let left = [-front[2], 0.0, front[0]];
            let rear = face + PI;
            let root = sub(
                hull.surface_point(rear, 0.38),
                scale(hull.outward(rear, 0.38), r * 0.06),
            );
            perforated_sail(
                b,
                root,
                add(
                    sub(scale(left, 0.91), scale(front, 0.56)),
                    [0.0, -0.22, 0.0],
                ),
                front,
                r * 1.56,
                r * 3.13,
            );
        }
        Model::Fan => {
            let frills: [(f32, f32, P3); 2] = [
                (-1.61, 0.23, [0.65, 0.88, 0.20]),
                (1.70, 0.18, [-0.53, 1.0, 0.17]),
            ];
            for (i, &(angle, height, direction)) in frills.iter().enumerate() {
                let size = r * if i == 0 { 0.98 } else { 0.82 };
                let reach = (if i == 0 { 1.52 } else { 1.28 }) * r;
                let at = face + angle;
                let root = sub(
                    hull.surface_point(at, height),
                    scale(hull.outward(at, height), size * 0.18),
                );
                let root_tint = mix(skin, belly, ease(0.4, 1.0, height));
                trumpet(
                    b,
                    root,
                    direction,
                    reach,
                    size,
                    i as f32 * 1.96 + 0.49,
                    root_tint,
                );
            }

            let root = hull.surface_point(face, 0.53);
            let forward = [cosf(face), 0.0, sinf(face)];
            let snout = super::catmull_rom(
                &[
                    sub(root, scale(forward, r * 0.13)),
                    add(root, scale(sub(scale(forward, 0.27), scale(UP, 0.12)), r)),
                    add(root, scale(sub(scale(forward, 0.60), scale(UP, 0.22)), r)),
                    add(root, scale(sub(scale(forward, 0.91), scale(UP, 0.24)), r)),
                ],
                5,
            );
            let wall = r * 0.145;
            let bore = b.tube(
                &Tube::new(&snout, wall * 0.70, scale(skin, 0.23), 24)
                    .material(TISSUE)
                    .not_thinnable(),
            );
            b.glassly(|b| {
                let tint_at = |t: f32| mix(skin, cyan, 0.24 * t);
                let profile = |t: f32| 1.0 + 0.50 * (1.0 - ease(0.0, 0.29, t));
                let shell = b.tube(
                    &Tube::new(&snout, wall, skin, 24)
                        .material(body_material)
                        .tint_at(&tint_at)
                        .follow_profile_normals()
                        .profile(&profile),
                );
                let (Some(outside), Some(inside)) = (shell.last(), bore.last()) else {
                    return;
                };
                let end = unit(sub(snout[snout.len() - 1], snout[snout.len() - 2]));
                for j in 0..outside.len() {
                    let next = (j + 1) % outside.len();
                    let a = Sample::new(outside[j].p, end);
                    let bb = Sample::new(outside[next].p, end);
                    let cc = Sample::new(inside[next].p, end);
                    let d = Sample::new(inside[j].p, end);
                    b.triangle([a, bb, cc], skin, Some(body_material));
                    b.triangle([a, cc, d], skin, Some(body_material));
                }
            });
        }
        _ => {}
    }

    // Eyes: large and glassy, in a fleshy lid, each with a bright catchlight.
    let eyes = Eyes {
        hull: &hull,
        bulb_top,
        bulb_height,
        plain_iris: has_crooked_eyestalk || many_eye || finned,
    };
    let colony_eyes: &[(f32, f32, f32)] = if many_eye {
        &[
            (-0.65, 0.27, 0.45),
            (0.50, 0.43, 0.35),
            (0.11, 0.57, 0.22),
            (-1.21, 0.59, 0.34),
            (1.08, 0.27, 0.25),
            (0.61, 0.70, 0.22),
            (-0.29, 0.75, 0.18),
            (1.75, 0.52, 0.33),
            (2.30, 0.30, 0.22),
            (2.98, 0.58, 0.32),
            (3.58, 0.38, 0.34),
            (4.37, 0.55, 0.23),
        ]
    } else {
        &[]
    };
    macro_rules! portrait {
        ($angle:expr, $height:expr, $size:expr, $tint:expr) => {
            portrait_eye(
                b, &eyes, &mut rng, $angle, $height, $size, $tint, None, false,
            )
        };
        ($angle:expr, $height:expr, $size:expr, $tint:expr, $iris:expr, $turret:expr) => {
            portrait_eye(
                b,
                &eyes,
                &mut rng,
                $angle,
                $height,
                $size,
                $tint,
                Some($iris),
                $turret,
            )
        };
    }
    match variant {
        3 => {
            portrait!(face - 0.50, 0.51, r * 0.38, skin);
            portrait!(face + 0.55, 0.62, r * 0.33, skin);
        }
        2 => {
            portrait!(face, 0.41, r * 0.42, warm);
            portrait!(face - 0.84, 0.25, r * 0.31, skin);
            portrait!(face - 0.90, 0.69, r * 0.29, warm);
            portrait!(face + 0.93, 0.57, r * 0.37, warm);
            portrait!(face + 1.48, 0.30, r * 0.29, skin);
            portrait!(face + 2.24, 0.62, r * 0.34, warm);
            portrait!(face + 3.10, 0.38, r * 0.32, skin);
            portrait!(face + 4.17, 0.57, r * 0.31, warm);
        }
        4 => portrait!(face + 0.32, 0.27, r * 0.39, skin),
        5 => {
            for &(angle, height, size) in colony_eyes {
                portrait!(face + angle, height, r * size, mix(skin, belly, height));
            }
        }
        7 => {
            portrait!(face - 0.20, 0.43, r * 0.66, skin);
            portrait!(face + 0.74, 0.29, r * 0.26, warm);
            portrait!(face - 1.14, 0.58, r * 0.21, skin);
        }
        8 => {
            portrait!(face - 0.83, 0.38, r * 0.77, skin, 0, true);
            portrait!(face + 0.83, 0.38, r * 0.70, skin, 2, true);
            portrait!(face - 1.38, 0.57, r * 0.27, skin, 3, false);
            portrait!(face + 1.44, 0.58, r * 0.25, skin, 1, false);
        }
        _ => {
            let size = r * (0.38 + 0.10 * rng.next_float());
            portrait!(face, 0.42, size, skin);
        }
    }
    let front = [cosf(face), 0.0, sinf(face)];
    if has_crooked_eyestalk {
        let root = hull.surface_point(face - 0.65, 0.09);
        let across = [front[2], 0.0, -front[0]];
        let at = |a: f32, u: f32, f: f32| add(add(scale(across, a), scale(UP, u)), scale(front, f));
        let curve = super::catmull_rom(
            &[
                sub(root, scale(UP, r * 0.07)),
                add(root, scale(at(0.37, 0.69, 0.0), r)),
                add(root, scale(at(0.63, 1.40, 0.08), r)),
                add(root, scale(at(0.12, 1.75, 0.15), r)),
                add(root, scale(at(-0.31, 2.07, 0.29), r)),
                add(root, scale(at(-0.34, 2.58, 0.47), r)),
            ],
            5,
        );
        let tint_at = |t: f32| mix(skin, cyan, 0.26 * t);
        let profile = |t: f32| 1.0 + 0.38 * powf(sinf(t * 9.0), 2.0) - 0.49 * t;
        b.tube(
            &Tube::new(&curve, r * 0.10, skin, 14)
                .material(VEIL)
                .tint_at(&tint_at)
                .follow_profile_normals()
                .profile(&profile),
        );
        let gaze = unit(sub(add(front, scale(UP, 0.17)), scale(across, 0.19)));
        let eye_radius = r * 0.27;
        let tip = curve[curve.len() - 1];
        eye(
            b,
            &EyeSpec::new(tip, gaze, eye_radius, rng.next_int() & -4, skin),
        );
        catchlight(
            b,
            add(tip, scale(gaze, eye_radius * 0.26)),
            gaze,
            eye_radius,
        );
    }
    if finned {
        let stalks: &[(f32, f32)] = if model == Model::Sail {
            &[(-0.94, 1.47), (1.31, 1.00)]
        } else {
            &[]
        };
        for &(angle, reach) in stalks {
            let across = [cosf(face + angle), 0.0, sinf(face + angle)];
            let root = hull.surface_point(face + angle, if reach < 0.7 { 0.39 } else { 0.17 });
            let path = super::catmull_rom(
                &[
                    root,
                    add(
                        root,
                        scale(add(scale(UP, 0.32 * reach), scale(across, 0.14)), r),
                    ),
                    add(
                        root,
                        scale(add(scale(UP, 0.69 * reach), scale(across, 0.34)), r),
                    ),
                    add(
                        root,
                        scale(
                            add(
                                add(scale(UP, reach), scale(across, 0.26)),
                                scale(front, 0.19),
                            ),
                            r,
                        ),
                    ),
                ],
                5,
            );
            let tint_at = |t: f32| mix(skin, warm, 0.44 * t);
            let profile = |t: f32| 1.0 - 0.38 * t;
            b.tube(
                &Tube::new(&path, r * 0.095, skin, 12)
                    .material(body_material)
                    .tint_at(&tint_at)
                    .follow_profile_normals()
                    .profile(&profile),
            );
            let gaze = unit(add(add(front, scale(across, 0.3)), scale(UP, 0.22)));
            let size = r * if reach < 0.7 { 0.18 } else { 0.24 };
            let tip = path[path.len() - 1];
            eye(b, &EyeSpec::new(tip, gaze, size, rng.next_int() & -4, skin));
            catchlight(b, add(tip, scale(gaze, size * 0.26)), gaze, size);
        }
    }
    // Periscope eyes: thin curved stalks ending in a small bead of an eye.
    let periscopes = if variant == 2 || has_crooked_eyestalk || many_eye || finned {
        0
    } else {
        rng.next_int_range(0, 3)
    };
    for _ in 0..periscopes {
        let a = face + PI * (0.5 + rng.next_float());
        let root = hull.surface_point(a, 0.12);
        let out = [cosf(a), 0.0, sinf(a)];
        let path: Vec<P3> = (0..=10)
            .map(|s| {
                let t = s as f32 / 10.0;
                add(
                    add(
                        add(root, scale(UP, r * 1.5 * t)),
                        scale(out, r * 0.45 * sinf(t * PI * 0.9)),
                    ),
                    ORIGIN,
                )
            })
            .collect();
        let profile = |u: f32| 1.0 - 0.45 * u;
        b.tube(
            &Tube::new(&path, r * 0.075, skin, 6)
                .material(MEMBRANE)
                .profile(&profile),
        );
        let tip = path[path.len() - 1];
        let d = unit(sub(tip, path[path.len() - 2]));
        eye(b, &EyeSpec::new(tip, d, r * 0.17, rng.next_int(), skin));
    }
    // A honeycomb patch of pores on the flank of some (about a quarter, by seed).
    if has_pores(seed) && !detail.sparse() {
        let mut pores = KotlinRandom::new(seed ^ 0x70DE5);
        let mut taken: Vec<f32> = match variant {
            3 => vec![face - 0.50, face + 0.55],
            2 => vec![
                face,
                face - 0.84,
                face - 0.90,
                face + 0.93,
                face + 1.48,
                face + 2.24,
                face + 3.10,
                face + 4.17,
            ],
            _ => vec![face],
        };
        if veiled {
            taken.push(face - PI / 2.0);
            taken.push(face + PI / 2.0);
        }
        let turn = |a: f32| atan2f(sinf(a - face), cosf(a - face)).abs();
        let start = pores.next_float() * 2.0 * PI;
        // Clear of the eyes and veils, but on the face's side of the body, not behind it.
        let mut a0 = face;
        let mut best = f32::NEG_INFINITY;
        for k in 0..24 {
            let a = start + 2.0 * PI * k as f32 / 24.0;
            let score = kmin(hex_pores_clear(&taken, a), 0.9) - 0.1 * turn(a);
            if best < score || k == 0 {
                best = score;
                a0 = a;
            }
        }
        let w0 = if variant == 1 {
            0.32
        } else {
            0.58 + 0.1 * pores.next_float()
        };
        // How far the body's own surface runs for a radian round it and for a unit of height.
        let scale_at = |a: f32, w: f32| {
            let e = 0.01_f32;
            let round = length(sub(
                hull.surface_point(a + e, w),
                hull.surface_point(a - e, w),
            )) / (2.0 * e);
            let down = length(sub(
                hull.surface_point(a, at_most(w + e, 1.0)),
                hull.surface_point(a, at_least(w - e, 0.0)),
            )) / (2.0 * e);
            (at_least(round, 0.05 * r), at_least(down, 0.05 * r))
        };
        let lean = detail.lean();
        let rings: i32 = if lean { 1 } else { 2 };
        let pitch = r * if lean { 0.15 } else { 0.115 };
        let half = pitch * 0.5 * 0.94;
        let dish = scale(mix(skin, belly, 0.4), 0.95);
        let lip = scale(mix(cyan, warm, 0.5), 0.85);
        let (round_scale, down_scale) = scale_at(a0, w0);
        for q in -rings..=rings {
            for row in -rings..=rings {
                if (q + row).abs() > rings {
                    continue;
                }
                let cx = pitch * (q as f32 + row as f32 * 0.5);
                let cy = pitch * row as f32 * 0.866;
                let ca = a0 + cx / round_scale;
                let cw = w0 + cy / down_scale;
                let mid = hull.surface_point(ca, cw);
                let up = hull.outward(ca, cw);
                let (round, down) = scale_at(ca, cw);
                let corners: Vec<(P3, P3)> = (0..6)
                    .map(|k| {
                        let t = PI / 6.0 + PI / 3.0 * k as f32;
                        let ka = ca + half * cosf(t) / round;
                        let kw = cw + half * sinf(t) / down;
                        (hull.surface_point(ka, kw), hull.outward(ka, kw))
                    })
                    .collect();
                pore_dish(b, lean, mid, up, half, dish, lip, &corners);
            }
        }
    }
    // Tiny armoured hitchhikers on the stalk of some (about three in ten, by seed).
    if has_hitchhikers(seed) && !detail.lean() {
        let mut riders = KotlinRandom::new(seed ^ 0x417C4);
        let slots: Vec<usize> = (5..=30)
            .filter(|&j: &usize| ![9_usize, 19, 29].iter().any(|&k| k.abs_diff(j) < 3))
            .collect();
        let count = 2 + riders.next_int_range(0, if body.cinematic { 4 } else { 3 });
        for _ in 0..count {
            let i = bulb_rings + slots[riders.next_int_below(slots.len() as i32) as usize];
            let along = unit(sub(spine[i + 1], spine[i - 1]));
            hitchhiker(
                b,
                &mut riders,
                spine[i],
                along,
                radius[i],
                r,
                [0.25, 0.10, 0.04, 0.015],
            );
        }
    }
    // A small pink-purple horn on some.
    if variant != 1 && !has_crooked_eyestalk && !many_eye && !finned && rng.next_float() < 0.35 {
        let horn: Vec<P3> = [
            [0.0, -r * 0.05, 0.0],
            [r * 0.12, r * 0.55, 0.0],
            [r * 0.3, r * 1.0, 0.0],
        ]
        .iter()
        .map(|&p| add(add(spine[0], hull.bulb_offset(0)), p))
        .collect();
        let profile = |u: f32| 1.0 - 0.95 * u;
        b.tube(
            &Tube::new(&horn, r * 0.13, rgb(0.78, 0.42, 0.74), 7)
                .material(TISSUE)
                .profile(&profile),
        );
    }

    // Hair, sparse and hair-thin: a crest on top, a plume swept the wind's way, and a fine splay at the stalk's end.
    let hair_width = r * 0.02;
    let hair_color = |rng: &mut KotlinRandom| -> P3 {
        let pick = rng.next_float();
        let c = if pigment.is_some() && pick < 0.2 {
            pigment.unwrap_or(ORIGIN)
        } else if accent.is_some() && pick < 0.4 {
            accent.unwrap_or(ORIGIN)
        } else if pick < 0.6 {
            mix(warm, ember, rng.next_float())
        } else if pick < 0.8 {
            mix(cyan, rgb(0.55, 0.55, 0.95), rng.next_float())
        } else {
            mix(ember, cyan, rng.next_float() * 0.5)
        };
        // Fine hair catches the light, so it is lit brighter than the skin, and a pop burns.
        if Some(c) == pigment || Some(c) == accent {
            c
        } else {
            glowing(c, 1.25)
        }
    };
    let arbor_model = body.genome.map_or(model, |g| Model::for_seed(g.arbor_seed));
    let crown_hairs = match arbor_model {
        Model::Saucer => 18,
        Model::Eyestalk => 11,
        Model::ManyEye => 14,
        Model::Plumed => 42,
        _ => 30,
    };
    let crown = detail.hairs((crown_hairs + arbor_rng.next_int_range(0, 14)) as usize);
    for _ in 0..crown {
        let a = arbor_rng.next_float() * 2.0 * PI;
        let len = r * (0.6 + 0.6 * arbor_rng.next_float());
        let color = hair_color(&mut arbor_rng);
        let mut h = Filament::new(
            hull.surface_point(a, 0.1),
            [cosf(a) * 0.5, 1.0, sinf(a) * 0.5],
            len,
            0.95,
            wind,
            hair_width,
            color,
        );
        h.dew = if has_crooked_eyestalk || many_eye {
            0.06
        } else {
            0.6
        };
        filament(b, &h, &mut arbor_rng);
    }
    let plume = detail.hairs((12 + arbor_rng.next_int_range(0, 8)) as usize);
    for _ in 0..plume {
        let a = face + PI + (arbor_rng.next_float() - 0.5) * 1.6;
        let w = 0.3 + 0.4 * arbor_rng.next_float();
        let len = r * (1.2 + 0.9 * arbor_rng.next_float());
        let color = hair_color(&mut arbor_rng);
        let mut h = Filament::new(
            hull.surface_point(a, w),
            [cosf(a) * 0.7, -0.25, sinf(a) * 0.7],
            len,
            0.8,
            wind,
            hair_width,
            color,
        );
        h.dew = if many_eye { 0.06 } else { 0.6 };
        filament(b, &h, &mut arbor_rng);
    }
    if variant == 1 {
        let rim: Vec<P3> = (0..=96)
            .map(|j| {
                let t = 2.0 * PI * j as f32 / 96.0;
                add(
                    spine[(bulb_rings as f32 * 0.5) as usize],
                    [
                        cosf(t) * (bulb_r * 0.99),
                        sinf(t * 9.0) * r * 0.05,
                        sinf(t) * (bulb_r * 0.99),
                    ],
                )
            })
            .collect();
        b.tube(&Tube::new(&rim, r * 0.07, mix(skin, cyan, 0.55), 6).material(MEMBRANE));
        for j in 0..40_usize {
            if j % keep_every != 0 {
                continue;
            }
            let t = 2.0 * PI * j as f32 / 40.0;
            let color = if j % 2 == 0 {
                accent.unwrap_or(cyan)
            } else {
                pigment.unwrap_or(ember)
            };
            let mut h = Filament::new(
                rim[j * 2],
                [cosf(t), -0.35, sinf(t)],
                r * 0.32,
                0.3,
                wind,
                hair_width * 0.8,
                color,
            );
            h.fork = false;
            filament(b, &h, &mut arbor_rng);
        }
    }
    if arbor_model == Model::Eyestalk {
        for _ in 0..detail.hairs(260) {
            let angle = arbor_rng.next_float() * 2.0 * PI;
            let height = 0.33 + 0.31 * arbor_rng.next_float();
            let outward = [
                cosf(angle),
                -0.30 + 0.47 * arbor_rng.next_float(),
                sinf(angle),
            ];
            let len = r * (0.29 + 0.62 * arbor_rng.next_float());
            let fringe_tint = if sinf(angle * 2.0 + phase) > 0.37 {
                rgb(0.025, 0.82, 1.0)
            } else if cosf(angle * 2.0 + phase) < -0.42 {
                rgb(0.66, 0.04, 0.94)
            } else if height > 0.53 {
                rgb(1.0, 0.24, 0.019)
            } else {
                hair_color(&mut arbor_rng)
            };
            let mut h = Filament::new(
                hull.surface_point(angle, height),
                outward,
                len,
                0.82,
                wind,
                r * 0.0085,
                fringe_tint,
            );
            h.fork = false;
            h.dew = 0.025;
            filament(b, &h, &mut arbor_rng);
        }
    }
    if many_eye || model == Model::Fan {
        // Dark, recessed-looking pores interrupt the skin between the larger eyes.
        let mut pores = KotlinRandom::new(seed);
        for _ in 0..detail.hairs(87) {
            let angle = face + pores.next_float() * 2.0 * PI;
            let w = if many_eye {
                0.23 + 0.53 * pores.next_float()
            } else {
                0.57 + 0.38 * pores.next_float()
            };
            if colony_eyes.iter().any(|&(eye_angle, height, size)| {
                (w - height).abs() < 0.17 * size + 0.02 && cosf(angle - face - eye_angle) > 0.96
            }) {
                continue;
            }
            let normal = hull.outward(angle, w);
            let size = r * (0.020 + 0.049 * pores.next_float());
            let center = add(hull.surface_point(angle, w), scale(normal, size * 0.20));
            let side = unit(cross(normal, UP));
            let up = cross(side, normal);
            let rim: Vec<P3> = (0..13)
                .map(|i| {
                    let a = 2.0 * PI * i as f32 / 12.0;
                    add(
                        center,
                        scale(add(scale(side, cosf(a)), scale(up, sinf(a))), size),
                    )
                })
                .collect();
            b.tube(&Tube::new(&rim, size * 0.21, mix(skin, belly, w), 4).material(MEMBRANE));
            for i in 0..rim.len() - 1 {
                b.triangle(
                    [
                        Sample::new(center, normal),
                        Sample::new(rim[i], normal),
                        Sample::new(rim[i + 1], normal),
                    ],
                    rgb(0.049, 0.012, 0.022),
                    Some(SOLID),
                );
            }
        }
    }
    if arbor_model == Model::ManyEye {
        for it in 0..detail.hairs(405) {
            let angle = arbor_rng.next_float() * 2.0 * PI;
            let w = 0.12 + 0.76 * arbor_rng.next_float();
            let spread = arbor_rng.next_float();
            let direction = [cosf(angle), 0.85 - w * 1.5, sinf(angle)];
            let blue = rgb(0.055, 0.29, 1.0);
            let rust = rgb(1.0, 0.19, 0.025);
            let color = mix(
                blue,
                rust,
                ease(0.40, 0.76, w + 0.18 * sinf(angle * 2.0 + phase)),
            );
            let len = r * (0.21 + 1.18 * spread * spread);
            let mut h = Filament::new(
                hull.surface_point(angle, w),
                direction,
                len,
                1.1,
                wind,
                r * 0.0075,
                color,
            );
            h.fork = it % 5 == 0;
            h.dew = 0.015;
            filament(b, &h, &mut arbor_rng);
        }
    }
    if finned {
        // Thin glass cords spiral around the tail and taper into its connection.
        for strand in 0..=1_usize {
            let wrap: Vec<P3> = (1..=stalk_rings)
                .map(|j| {
                    let t = j as f32 / stalk_rings as f32;
                    let turn = t * 13.5 + strand as f32 * PI;
                    let i = bulb_rings + j;
                    let reach =
                        (radius[i] * 1.36 + r * 0.06 * sinf(PI * t)) * (1.0 - ease(0.78, 1.0, t));
                    add(spine[i], scale([cosf(turn), 0.0, sinf(turn)], reach))
                })
                .collect();
            let cool = if strand == 0 {
                rgb(0.13, 0.73, 1.0)
            } else {
                rgb(0.83, 0.20, 0.69)
            };
            let tint_at = |t: f32| mix(cool, warm, 0.24 + 0.18 * sinf(t * 11.0));
            let profile = |t: f32| 1.0 - 0.92 * t;
            b.tube(
                &Tube::new(&wrap, r * 0.034, cool, 7)
                    .material(VEIL)
                    .tint_at(&tint_at)
                    .profile(&profile),
            );
        }
        for it in 0..19_usize {
            let i = bulb_rings + 2 + arbor_rng.next_int_below(stalk_rings as i32 - 4) as usize;
            let angle = arbor_rng.next_float() * 2.0 * PI;
            let direction = [cosf(angle), -0.35, sinf(angle)];
            let root = add(
                spine[i],
                scale([direction[0], 0.0, direction[2]], radius[i]),
            );
            let len = r * (0.17 + 0.41 * arbor_rng.next_float());
            let mut h = Filament::new(
                root,
                direction,
                len,
                0.71,
                wind,
                r * 0.0058,
                if it % 3 == 0 { cyan } else { warm },
            );
            h.fork = false;
            h.dew = 0.34;
            filament(b, &h, &mut arbor_rng);
        }
    }
    if arbor_model == Model::Sail || arbor_model == Model::Fan {
        for it in 0..detail.hairs(145) {
            let a = arbor_rng.next_float() * 2.0 * PI;
            let h_ = 0.15 + 0.63 * arbor_rng.next_float();
            let direction = [cosf(a), 0.64 - h_, sinf(a)];
            let color = if it % 3 == 0 {
                rgb(0.13, 0.80, 1.0)
            } else {
                rgb(1.0, 0.30, 0.038)
            };
            let len = r * (0.23 + 1.49 * powf(arbor_rng.next_float(), 1.42));
            let mut h = Filament::new(
                hull.surface_point(a, h_),
                direction,
                len,
                0.87,
                wind,
                r * 0.0068,
                color,
            );
            h.fork = it % 6 == 0;
            h.dew = 0.20;
            filament(b, &h, &mut arbor_rng);
        }
    }
    let tip = spine[spine.len() - 1];
    // Dense blue root fuzz at the stalk's end: the creature's cool pop, drifting toward electric blue and violet.
    let fuzz = if many_eye || has_crooked_eyestalk || finned {
        0
    } else {
        detail.hairs(24)
    };
    for _ in 0..fuzz {
        let a = arbor_rng.next_float() * 2.0 * PI;
        let len = r * (0.9 + 0.6 * arbor_rng.next_float());
        let color = glowing(
            mix(cyan, rgb(0.30, 0.42, 1.0), arbor_rng.next_float() * 0.8),
            1.2,
        );
        let h = Filament::new(
            tip,
            [cosf(a) * 0.9, -0.5, sinf(a) * 0.9],
            len,
            0.5,
            wind,
            hair_width,
            color,
        );
        filament(b, &h, &mut arbor_rng);
    }
}
