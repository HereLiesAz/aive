//! The parts the creatures are made of, each a Kotlin `SpatialMeshBuilder` function of the same name (`SpatialHiveMesh.kt`): the eye, a hair
//! (`filament`), a veil, the perforated sail and the trumpet. Each does its `f32` arithmetic in Kotlin's order.

use super::{
    add, cosf, cross, ease, kmin, mix, powf, scale, sinf, sqrtf, sub, unit, Builder, Material,
    Sample, Tube, CORNEA, FRILL, IRIS, MEMBRANE, NEON_HAIR, P3, SPORE, VEIL,
};
use crate::kotlin_random::KotlinRandom;
use std::f32::consts::PI;

/// Kotlin `rgb`.
pub(crate) const fn rgb(r: f32, g: f32, b: f32) -> P3 {
    [r, g, b]
}

fn axis_for(f: P3) -> P3 {
    if f[1].abs() > 0.9 {
        [1.0, 0.0, 0.0]
    } else {
        [0.0, 1.0, 0.0]
    }
}

/// An eye: Kotlin `eye(center, d, r, seed, membrane, apertureWidth, apertureHeight, roundAperture, socket)`.
#[derive(Clone, Copy)]
pub struct EyeSpec<'a> {
    /// Where it sits.
    pub center: P3,
    /// The way it looks.
    pub d: P3,
    /// Its radius.
    pub r: f32,
    /// Its seed (the iris colour and the phase of its folds).
    pub seed: i32,
    /// The colour of the tissue round it.
    pub membrane: P3,
    /// The width of the lid's opening.
    pub aperture_width: f32,
    /// The height of the lid's opening.
    pub aperture_height: f32,
    /// A round opening rather than a pointed one.
    pub round_aperture: bool,
    /// The body's surface through a point, for an eye sunk into a socket; `None` for an eye on a stalk.
    pub socket: Option<&'a dyn Fn(P3) -> P3>,
}

impl std::fmt::Debug for EyeSpec<'_> {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("EyeSpec")
            .field("center", &self.center)
            .field("r", &self.r)
            .field("seed", &self.seed)
            .finish_non_exhaustive()
    }
}

impl<'a> EyeSpec<'a> {
    /// An eye with the default opening (`.90` wide, `1` high, pointed corners) and no socket.
    pub fn new(center: P3, d: P3, r: f32, seed: i32, membrane: P3) -> Self {
        Self {
            center,
            d,
            r,
            seed,
            membrane,
            aperture_width: 0.90,
            aperture_height: 1.0,
            round_aperture: false,
            socket: None,
        }
    }
}

/// Kotlin `eye`: a convex iris with radially varying pigment, a dark pupil and an irregular wet eyelid.
pub fn eye(b: &mut Builder, e: &EyeSpec<'_>) {
    let (center, d, r, seed, membrane) = (e.center, e.d, e.r, e.seed, e.membrane);
    let phase = (seed as u32 % 628) as f32 / 100.0;
    let side = unit(cross(d, axis_for(d)));
    let up = cross(side, d);
    // The iris is part of what is generated, so it varies with the seed: orange, red, teal or violet.
    let iris = match seed as u32 % 4 {
        0 => rgb(0.94, 0.29, 0.065),
        1 => rgb(0.88, 0.17, 0.25),
        2 => rgb(0.13, 0.62, 0.69),
        _ => rgb(0.56, 0.23, 0.69),
    };
    let globe = add(
        center,
        scale(d, r * if e.socket.is_some() { -0.16 } else { 0.26 }),
    );
    let pupil = 0.31 + 0.07 * sinf(phase * 2.0);
    let iris_radius = pupil * 1.88;
    let glass_radius = 1.035_f32;
    let dark = rgb(0.012, 0.025, 0.038);
    if e.socket.is_none() {
        // Back of a stalk eye. The front of the lens is built only inside the opening.
        b.sphere(
            sub(globe, scale(d, r * 0.37)),
            r * 0.78,
            membrane,
            12,
            CORNEA,
        );
    }
    let aperture = |angle: f32| {
        let x = cosf(angle) / e.aperture_width;
        let half_height = if sinf(angle) > 0.0 { 0.47 } else { 0.44 };
        let y = sinf(angle) / (half_height * e.aperture_height);
        // Pull in the diagonals so the upper and lower arcs meet in pointed corners.
        (if e.round_aperture {
            1.0
        } else {
            1.0 - 0.15 * sinf(2.0 * angle).abs()
        }) / sqrtf(x * x + y * y)
    };
    let lens_position = |t: f32, angle: f32| {
        add(
            add(
                globe,
                scale(add(scale(side, cosf(angle)), scale(up, sinf(angle))), r * t),
            ),
            scale(d, r * sqrtf(glass_radius * glass_radius - t * t)),
        )
    };
    let sample = |t: f32, angle: f32, band: usize| {
        let p = lens_position(t, angle);
        let shade = match band {
            0 => dark,
            1 => scale(
                iris,
                0.74 + 0.26 * powf(sinf(angle * 37.0 + phase + t * 13.0), 2.0),
            ),
            _ => mix(dark, membrane, 0.27),
        };
        Sample::tinted(p, unit(sub(p, globe)), shade)
    };
    let angles: Vec<f32> = (0..48).map(|j| 2.0 * PI * j as f32 / 48.0).collect();
    let lid: Vec<P3> = angles
        .iter()
        .chain(std::iter::once(&angles[0]))
        .map(|&angle| add(lens_position(aperture(angle), angle), scale(d, r * 0.105)))
        .collect();
    let bands = [
        0.0,
        pupil,
        (pupil + iris_radius) * 0.5,
        iris_radius,
        glass_radius,
    ];
    let last_band = bands.len() - 1;
    for (j, &angle) in angles.iter().enumerate() {
        let next = angles[(j + 1) % angles.len()];
        let edge = aperture(angle);
        let next_edge = aperture(next);
        for i in 0..last_band {
            let band = if i == 0 {
                0
            } else if i == last_band - 1 {
                2
            } else {
                1
            };
            let material = if band == 1 { IRIS } else { CORNEA };
            let a = sample(kmin(bands[i], edge), angle, band);
            let bb = sample(kmin(bands[i + 1], edge), angle, band);
            let c = sample(kmin(bands[i + 1], next_edge), next, band);
            let ee = sample(kmin(bands[i], next_edge), next, band);
            b.triangle([a, bb, c], iris, Some(material));
            b.triangle([a, c, ee], iris, Some(material));
        }
    }
    // Folded tissue surrounds each eye, including the small ones on periscope stalks.
    let collar: Vec<Vec<Sample>> = (0..9)
        .map(|ring| {
            let t = ring as f32 / 8.0;
            (0..48)
                .map(|j| {
                    let angle = 2.0 * PI * j as f32 / 48.0;
                    let radial = add(scale(side, cosf(angle)), scale(up, sinf(angle)));
                    let outer = match e.socket {
                        Some(socket) => socket(add(center, scale(radial, r * 1.40))),
                        None => sub(add(globe, scale(radial, r * 0.88)), scale(d, r * 0.43)),
                    };
                    let inner = lid[j];
                    let folds = sinf(PI * t) * sinf(19.0 * t + 5.0 * sinf(angle * 3.0 + phase));
                    let mound = r * (0.22 * sinf(PI * t) + 0.064 * folds);
                    let p = add(mix(outer, inner, t), scale(d, mound));
                    let n = unit(add(
                        scale(radial, 0.65 - 0.29 * t),
                        scale(d, 0.63 + 0.55 * folds),
                    ));
                    let tint = mix(
                        scale(membrane, 0.77 + folds * 0.30),
                        rgb(0.72, 0.19, 0.12),
                        t * 0.36,
                    );
                    Sample::tinted(p, n, tint)
                })
                .collect()
        })
        .collect();
    for i in 0..collar.len() - 1 {
        for j in 0..48 {
            let k = (j + 1) % 48;
            let (a, bb, c, ee) = (
                collar[i][j],
                collar[i + 1][j],
                collar[i + 1][k],
                collar[i][k],
            );
            b.triangle([a, bb, c], membrane, Some(MEMBRANE));
            b.triangle([a, c, ee], membrane, Some(MEMBRANE));
        }
    }
    let profile = |t: f32| 0.85 + 0.15 * cosf(t * 20.0 * PI);
    b.tube(&Tube::new(&lid, r * 0.11, membrane, 8).profile(&profile));
}

/// A hair: Kotlin `filament(root, dir, length, curl, wind, rng, width, color, fork, dew, material)`.
#[derive(Clone, Copy, Debug)]
pub struct Filament {
    /// Where it grows from.
    pub root: P3,
    /// The way it starts.
    pub dir: P3,
    /// Its length.
    pub length: f32,
    /// How much it curls.
    pub curl: f32,
    /// The creature's wind.
    pub wind: P3,
    /// Its radius at the root.
    pub width: f32,
    /// Its colour.
    pub color: P3,
    /// Whether it may fork once.
    pub fork: bool,
    /// The chance it ends in a droplet.
    pub dew: f32,
    /// Its material.
    pub material: Material,
}

impl Filament {
    /// A hair that forks and has the default dew (`.6`) and the neon material.
    pub fn new(root: P3, dir: P3, length: f32, curl: f32, wind: P3, width: f32, color: P3) -> Self {
        Self {
            root,
            dir,
            length,
            curl,
            wind,
            width,
            color,
            fork: true,
            dew: 0.6,
            material: NEON_HAIR,
        }
    }
}

fn jitter(rng: &mut KotlinRandom) -> P3 {
    let x = rng.next_float() - 0.5;
    let y = rng.next_float() - 0.5;
    let z = rng.next_float() - 0.5;
    [x, y, z]
}

/// Kotlin `filament`: one hair, hair-thin, curling and drifting the way the creature's wind blows, sometimes forking once.
pub fn filament(b: &mut Builder, h: &Filament, rng: &mut KotlinRandom) {
    let mut p = h.root;
    let mut d = unit(h.dir);
    let mut points = vec![p];
    let steps: usize = if b.detail.keep_every() > 1 { 4 } else { 7 };
    for k in 1..=steps {
        d = unit(add(add(d, scale(jitter(rng), h.curl)), scale(h.wind, 0.16)));
        p = add(p, scale(d, h.length / steps as f32));
        points.push(p);
        if h.fork && k == 3 && rng.next_float() < 0.7 {
            let side = unit(add(d, scale(jitter(rng), 1.4)));
            let branch = Filament {
                root: p,
                dir: side,
                length: h.length * 0.5,
                width: h.width * 0.7,
                fork: false,
                ..*h
            };
            filament(b, &branch, rng);
        }
    }
    let profile = |u: f32| 1.0 - 0.85 * u;
    b.tube(
        &Tube::new(&points, h.width, h.color, 3)
            .material(h.material)
            .profile(&profile),
    );
    // Most hairs end in a tiny glassy droplet, like dew on a thread.
    if rng.next_float() < h.dew {
        b.sphere(
            points[points.len() - 1],
            h.width * 2.6,
            scale(h.color, 1.25),
            4,
            SPORE,
        );
    }
}

/// Kotlin `veil`: a crinkled, translucent wing of membrane flaring from a body's side, rippling as it spreads.
#[allow(clippy::too_many_arguments)]
pub fn veil(
    b: &mut Builder,
    root: P3,
    out: P3,
    up: P3,
    width: f32,
    length: f32,
    phase: f32,
    tint_a: P3,
    tint_b: P3,
) {
    let tangent = unit(cross(out, up));
    let at = |u: f32, v: f32| {
        add(
            add(
                add(root, scale(out, length * v)),
                scale(tangent, (u - 0.5) * width * (0.3 + 0.9 * v)),
            ),
            scale(
                up,
                length * 0.25 * v * v + length * 0.09 * v * sinf(u * 11.0 + v * 6.0 + phase),
            ),
        )
    };
    let (nu, nv) = (8_usize, 6_usize);
    let sample = |i: usize, j: usize| {
        let u = i as f32 / nu as f32;
        let v = j as f32 / nv as f32;
        let du = sub(at((u + 0.02).min(1.0), v), at((u - 0.02).max(0.0), v));
        let dv = sub(at(u, (v + 0.02).min(1.0)), at(u, (v - 0.02).max(0.0)));
        Sample::new(at(u, v), unit(cross(du, dv)))
    };
    b.glassly(|b| {
        for i in 0..nu {
            for j in 0..nv {
                let (a, bb, c, d) = (
                    sample(i, j),
                    sample(i + 1, j),
                    sample(i + 1, j + 1),
                    sample(i, j + 1),
                );
                let col = scale(
                    mix(
                        tint_a,
                        tint_b,
                        (i as f32 + j as f32 * 0.5) / (nu as f32 + nv as f32 * 0.5),
                    ),
                    0.16 + 0.14 * j as f32 / nv as f32,
                );
                b.triangle([a, bb, c], col, Some(VEIL));
                b.triangle([a, c, d], col, Some(VEIL));
            }
        }
    });
}

/// Kotlin `perforatedSail`: translucent tissue spans the thick cords of the sail, with open gaps between them.
pub fn perforated_sail(
    b: &mut Builder,
    root: P3,
    direction: P3,
    facing: P3,
    width: f32,
    reach: f32,
) {
    let axis = unit(direction);
    let span = unit(cross(facing, axis));
    let normal = cross(axis, span);
    let cyan = rgb(0.12, 0.76, 1.0);
    let rose = rgb(1.0, 0.19, 0.55);
    let point = |u: f32, t: f32| {
        let web = t.clamp(0.0, 1.0);
        let free = (t - 1.0).max(0.0);
        let length = 1.0 + 0.13 * cosf(u * PI * 2.0) - 0.18 * u;
        let spread = 0.14 + 0.96 * sinf(web * PI * 0.72);
        let flutter = 0.12 * sinf(t * 5.5 + u * 4.0) * t + 0.10 * sinf(t * 8.0 - u * 6.0) * free;
        let span_offset = width * (u * (spread + 0.55 * free) + flutter);
        let depth = reach
            * (0.19 * sinf(t * 3.7 + u * 3.2) * t + 0.18 * sinf(t * 5.0) + 0.22 * free * free);
        add(
            add(
                add(
                    root,
                    scale(
                        axis,
                        reach * (t * length + 0.15 * cosf(u * PI * 3.0) * web * web),
                    ),
                ),
                scale(span, span_offset),
            ),
            scale(normal, depth),
        )
    };
    let holes: [(f32, f32, f32); 5] = [
        (-0.37, 0.43, 0.15),
        (0.18, 0.66, 0.20),
        (-0.67, 0.77, 0.12),
        (0.51, 0.32, 0.11),
        (0.63, 0.85, 0.10),
    ];
    let open = |u: f32, t: f32| {
        holes
            .iter()
            .any(|&(x, y, radius)| powf((u - x) * 0.79, 2.0) + powf(t - y, 2.0) < radius * radius)
    };
    let columns: usize = if b.detail.sparse() {
        16
    } else if b.detail.lean() {
        24
    } else {
        40
    };
    let rows: usize = if b.detail.sparse() {
        12
    } else if b.detail.lean() {
        18
    } else {
        28
    };
    let grid: Vec<Vec<Sample>> = (0..=rows)
        .map(|i| {
            (0..=columns)
                .map(|j| {
                    let u = 2.0 * j as f32 / columns as f32 - 1.0;
                    let t = i as f32 / rows as f32;
                    let du = sub(point(u + 0.01, t), point(u - 0.01, t));
                    let dv = sub(point(u, t + 0.01), point(u, t - 0.01));
                    let n = unit(cross(du, dv));
                    let tint = scale(
                        mix(
                            rose,
                            cyan,
                            (0.48 + 0.38 * sinf(u * 5.0 - t * 7.0)).clamp(0.0, 1.0),
                        ),
                        0.32 + 0.15 * powf(cosf(u * 9.0), 2.0),
                    );
                    Sample::tinted(point(u, t), n, tint)
                })
                .collect()
        })
        .collect();
    b.glassly(|b| {
        for i in 0..rows {
            for j in 0..columns {
                let u = 2.0 * (j as f32 + 0.5) / columns as f32 - 1.0;
                let t = (i as f32 + 0.5) / rows as f32;
                if open(u, t) {
                    continue;
                }
                let (a, bb, c, d) = (
                    grid[i][j],
                    grid[i + 1][j],
                    grid[i + 1][j + 1],
                    grid[i][j + 1],
                );
                b.triangle([a, bb, c], cyan, Some(FRILL));
                b.triangle([a, c, d], cyan, Some(FRILL));
            }
        }
        let mut edge: Vec<P3> = grid.iter().map(|row| row[0].p).collect();
        edge.extend(grid[grid.len() - 1].iter().skip(1).map(|s| s.p));
        edge.extend(grid.iter().rev().skip(1).map(|row| row[row.len() - 1].p));
        b.tube(
            &Tube::new(&edge, width * 0.010, scale(mix(rose, cyan, 0.64), 0.54), 5).material(FRILL),
        );
        for &(x, y, radius) in &holes {
            let rim: Vec<P3> = (0..29)
                .map(|i| {
                    let a = i as f32 * 2.0 * PI / 28.0;
                    point(x + radius / 0.79 * cosf(a), y + radius * sinf(a))
                })
                .collect();
            b.tube(
                &Tube::new(&rim, width * 0.012, scale(mix(rose, cyan, 0.38), 0.58), 5)
                    .material(FRILL),
            );
        }
        let ribs = [-1.0_f32, -0.76, -0.49, -0.18, 0.12, 0.39, 0.69, 1.0];
        for (i, &u) in ribs.iter().enumerate() {
            let extension = 1.43 + 0.14 * ((i * 5) % 4) as f32;
            let path: Vec<P3> = (0..40)
                .map(|k| point(u, extension * k as f32 / 39.0))
                .collect();
            let tint = if i % 3 == 0 {
                scale(cyan, 0.80)
            } else {
                scale(mix(rose, rgb(1.0, 0.42, 0.10), 0.52), 0.82)
            };
            let tint_at = |t: f32| mix(tint, cyan, 0.24 * t);
            let profile = |t: f32| 0.96 - 0.94 * powf(t, 1.4);
            b.tube(
                &Tube::new(
                    &path,
                    width * if i % 3 == 0 { 0.044 } else { 0.038 },
                    tint,
                    7,
                )
                .material(FRILL)
                .tint_at(&tint_at)
                .profile(&profile),
            );
            let tip = path[path.len() - 1];
            b.sphere(tip, width * 0.024, tint, 6, SPORE);
        }
    });
}

/// Kotlin `trumpet`: an open trumpet with a cupped throat and a rippled lip.
pub fn trumpet(
    b: &mut Builder,
    root: P3,
    direction: P3,
    length: f32,
    mouth: f32,
    phase: f32,
    root_tint: P3,
) {
    let axis = unit(direction);
    let up = [0.0, 1.0, 0.0];
    let sweep = unit(cross(axis, up));
    let path: Vec<P3> = (0..33)
        .map(|i| {
            let t = i as f32 / 32.0;
            add(
                root,
                scale(
                    add(
                        add(scale(axis, t), scale(up, 0.14 * sinf(PI * t))),
                        scale(sweep, 0.26 * sinf(PI * t + phase) * t),
                    ),
                    length,
                ),
            )
        })
        .collect();
    let violet = rgb(0.53, 0.16, 0.86);
    let rose = rgb(0.95, 0.23, 0.47);
    let cyan = rgb(0.11, 0.72, 0.96);
    let frill_sides: usize = if b.detail.lean() { 24 } else { 44 };
    b.glassly(|b| {
        let tint_at = |t: f32| scale(mix(rose, mix(violet, cyan, t), ease(0.10, 0.95, t)), 0.66);
        let radial_shape = |row: usize, a: f32| {
            let t = row as f32 / 32.0;
            let pleats = 0.14 * sinf(9.0 * a + phase - 3.0 * t) + 0.10 * cosf(13.0 * a + 2.0 * t);
            let folds = 0.25 * sinf(3.0 * a + phase + 2.0 * t) + 0.17 * cosf(2.0 * a - phase);
            1.0 + (pleats + folds) * powf(t, 1.35)
        };
        let radial_tint = |row: usize, col: usize| {
            let t = row as f32 / 32.0;
            let a = col as f32 * 2.0 * PI / frill_sides as f32;
            scale(
                mix(
                    root_tint,
                    mix(
                        rose,
                        mix(violet, cyan, 0.58 + 0.40 * sinf(a * 2.0 + phase)),
                        ease(0.14, 0.98, t),
                    ),
                    ease(0.0, 0.54, t),
                ),
                0.48 + 0.25 * powf(cosf(a * 5.0 + t * 6.0), 2.0),
            )
        };
        let profile = |t: f32| 0.36 - 0.13 * sinf(PI * t) + 0.64 * powf(t, 1.32);
        let surface = b.tube(
            &Tube::new(&path, mouth, cyan, frill_sides)
                .material(FRILL)
                .tint_at(&tint_at)
                .follow_profile_normals()
                .radial_shape(&radial_shape)
                .radial_tint(&radial_tint)
                .profile(&profile),
        );
        let Some(last) = surface.last() else {
            return;
        };
        let lip: Vec<P3> = last.iter().map(|s| s.p).collect();
        let mut closed = lip.clone();
        closed.push(lip[0]);
        b.tube(
            &Tube::new(
                &closed,
                mouth * 0.010,
                scale(mix(violet, cyan, 0.64), 0.70),
                5,
            )
            .material(FRILL),
        );
        for j in (0..lip.len()).step_by(3) {
            let rib: Vec<P3> = surface.iter().map(|ring| ring[j].p).collect();
            let tint = mix(rose, cyan, 0.54 + 0.42 * sinf(j as f32 * 0.45 + phase));
            let thin_rib = |u: f32| 1.0 - 0.70 * u;
            b.tube(
                &Tube::new(&rib, mouth * 0.012, tint, 5)
                    .material(FRILL)
                    .profile(&thin_rib),
            );
            let fork: Vec<P3> = surface
                .iter()
                .skip(13)
                .enumerate()
                .map(|(row, ring)| ring[(j + row / 5 + ring.len()) % ring.len()].p)
                .collect();
            let thin_fork = |u: f32| 1.0 - 0.90 * u;
            b.tube(
                &Tube::new(&fork, mouth * 0.006, tint, 4)
                    .material(FRILL)
                    .profile(&thin_fork),
            );
        }
    });
}

/// Kotlin `catchlight` (a local of `agent`): the bright highlight on a glassy eye, at `at` looking along `d`.
pub fn catchlight(b: &mut Builder, at: P3, d: P3, eye_radius: f32) {
    let up = [0.0, 1.0, 0.0];
    let side = {
        let s = unit(cross(d, up));
        if s == [0.0, 0.0, 0.0] {
            [1.0, 0.0, 0.0]
        } else {
            s
        }
    };
    b.sphere(
        add(
            at,
            scale(
                unit(add(add(d, scale(up, 0.18)), scale(side, 0.18))),
                eye_radius * 1.035,
            ),
        ),
        eye_radius * 0.067,
        rgb(0.85, 1.0, 1.0),
        6,
        super::CATCHLIGHT,
    );
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::mesh::{Detail, Pen};

    fn builder(detail: Detail) -> Builder {
        Builder::new(
            Pen {
                optical_multiplier: 1.0,
                material: MEMBRANE,
                anchor: None,
            },
            detail,
        )
    }

    #[test]
    fn an_eye_is_opaque_and_whole() {
        let mut b = builder(Detail::Full);
        eye(
            &mut b,
            &EyeSpec::new([0.0; 3], [0.0, 0.0, 1.0], 0.3, 7, [0.1, 0.5, 0.5]),
        );
        assert!(b.opaque.vertex_count() > 0);
        assert_eq!(b.glass.vertex_count(), 0);
        assert!(b.opaque.to_vec().iter().all(|v| v.is_finite()));
    }

    #[test]
    fn a_veil_a_sail_and_a_trumpet_are_translucent() {
        let mut b = builder(Detail::Full);
        veil(
            &mut b,
            [0.0; 3],
            [1.0, 0.0, 0.0],
            [0.0, 1.0, 0.0],
            1.0,
            1.0,
            0.5,
            [0.5; 3],
            [0.2; 3],
        );
        perforated_sail(&mut b, [0.0; 3], [1.0, 0.0, 0.0], [0.0, 0.0, 1.0], 1.0, 2.0);
        trumpet(&mut b, [0.0; 3], [0.0, 1.0, 0.0], 1.0, 0.3, 0.4, [0.3; 3]);
        assert!(b.glass.vertex_count() > 0);
        assert!(b.glass.to_vec().iter().all(|v| v.is_finite()));
    }

    #[test]
    fn a_hair_with_no_fork_and_no_dew_is_one_tube() {
        let mut b = builder(Detail::Full);
        let mut rng = KotlinRandom::new(3);
        let mut h = Filament::new(
            [0.0; 3],
            [0.0, 1.0, 0.0],
            1.0,
            0.5,
            [1.0, 0.0, 0.0],
            0.01,
            [1.0; 3],
        );
        h.fork = false;
        h.dew = 0.0;
        filament(&mut b, &h, &mut rng);
        // Seven segments of a three-sided tube, two triangles of three vertices each.
        assert_eq!(b.opaque.vertex_count(), 7 * 3 * 6);
    }
}
