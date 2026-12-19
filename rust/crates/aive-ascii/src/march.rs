//! The SDF sphere tracer and per-cell shading.
//!
//! Field: polynomial smooth-min over node spheres, plain min with tapered
//! capsule filaments (traveling sine pulse along the segment parameter).
//! Culling erosion subtracts cheap 3D trig lattice noise from the radius and
//! drops cells through a Bayer 4x4 threshold. Immunity shells are intersected
//! analytically (a ray/sphere test is the exact SDF answer and cannot step
//! over a thin shell). Normals use the 4-tap tetrahedron.

use crate::camera::{CameraFrame, NEAR};
use crate::frame::{FLAG_BOLD, FLAG_DIM};
use crate::math::V3;
use crate::scene::{scaled_rgb, Capsule, Prim, Shell, Sphere, SphereKind, TileBins, PULSE_GROWTH};
use std::f32::consts::TAU;

/// Glyph ramp, darkest to brightest.
pub const RAMP: &[u8] = b" .,:;i1tfLCG08@";

const BAYER4: [[u8; 4]; 4] = [[0, 8, 2, 10], [12, 4, 14, 6], [3, 11, 1, 9], [15, 7, 13, 5]];

/// Ordered-dither threshold in `(0, 1)` for cell `(x, y)`.
#[inline]
pub fn bayer(x: usize, y: usize) -> f32 {
    (f32::from(BAYER4[y & 3][x & 3]) + 0.5) / 16.0
}

/// Picks a ramp index (`>= 1`, so lit surfaces never vanish) from `luma`.
#[inline]
pub fn ramp_index(luma: f32, b: f32) -> usize {
    let v = luma.clamp(0.0, 1.0) * (RAMP.len() - 1) as f32;
    let i = (v + 0.5 + (b - 0.5) * 0.55).floor();
    (i.max(1.0) as usize).min(RAMP.len() - 1)
}

/// What a cell shows before edge glyphs are applied.
#[derive(Clone, Copy, Debug)]
pub(crate) struct Sample {
    /// 0 none, 1 node sphere, 2 filament, 3 spore.
    pub kind: u8,
    /// 0 solid, 1 `,`, 2 `.` (erosion fade).
    pub fade: u8,
    pub luma: f32,
    pub rgb: u32,
    pub flags: u8,
    /// Sobel edge glyphs are suppressed (eroding surfaces are full of holes).
    pub no_edge: bool,
    /// Filament glyph (kind 2).
    pub glyph: char,
    /// Immunity overlay glyph, or `'\0'`.
    pub ov: char,
    pub ov_rgb: u32,
}

impl Sample {
    pub(crate) const EMPTY: Sample = Sample {
        kind: 0,
        fade: 0,
        luma: 0.0,
        rgb: 0,
        flags: 0,
        no_edge: false,
        glyph: ' ',
        ov: '\0',
        ov_rgb: 0,
    };
}

#[inline]
fn smin(a: f32, b: f32, k: f32) -> f32 {
    let h = (k - (a - b).abs()).max(0.0) / k;
    a.min(b) - h * h * k * 0.25
}

/// Cheap 3D trig lattice noise in `0..=1`.
#[inline]
fn lattice(x: f32, y: f32, z: f32) -> f32 {
    let a = (x * 1.7 + 0.3).sin() * (y * 1.3 + 1.1).sin();
    let b = (y * 1.9 + 2.0).sin() * (z * 1.5 + 0.7).sin();
    let c = (z * 1.1 + 1.3).sin() * (x * 2.3 + 2.9).sin();
    (0.5 + (a + b + c) * 0.3).clamp(0.0, 1.0)
}

#[inline]
fn sphere_d(p: V3, s: &Sphere) -> f32 {
    let q = p - s.c;
    let len = q.len();
    if s.erosion <= 0.0 {
        return len - s.r;
    }
    let f = 1.8 / s.r.max(0.05);
    let n = lattice(
        q.x * f + s.phase,
        q.y * f + s.phase * 0.7,
        q.z * f - s.phase,
    );
    let r = s.r * (1.0 - 0.5 * s.erosion * n);
    // The noise breaks the unit Lipschitz bound; shrink the step to stay safe.
    (len - r) / (1.0 + 2.0 * s.erosion)
}

#[inline]
fn capsule_h(p: V3, c: &Capsule) -> f32 {
    ((p - c.a).dot(c.ba) * c.inv_ba2).clamp(0.0, 1.0)
}

#[inline]
fn pulse_at(h: f32, time: f32, c: &Capsule) -> f32 {
    0.5 + 0.5 * (TAU * (2.0 * h - 1.4 * time + c.phase)).sin()
}

#[inline]
fn capsule_d(p: V3, c: &Capsule, time: f32) -> f32 {
    let pa = p - c.a;
    let h = (pa.dot(c.ba) * c.inv_ba2).clamp(0.0, 1.0);
    let q = pa - c.ba * h;
    let r = (c.ra + (c.rb - c.ra) * h) * (1.0 + PULSE_GROWTH * c.flux * pulse_at(h, time, c));
    q.len() - r
}

#[inline]
fn pow24(x: f32) -> f32 {
    let x2 = x * x;
    let x4 = x2 * x2;
    let x8 = x4 * x4;
    let x16 = x8 * x8;
    x16 * x8
}

fn ray_sphere(ro: V3, rd: V3, c: V3, r: f32) -> Option<(f32, f32)> {
    let oc = ro - c;
    let b = oc.dot(rd);
    let disc = b * b - (oc.dot(oc) - r * r);
    if disc < 0.0 {
        return None;
    }
    let sq = disc.sqrt();
    if -b + sq < 0.0 {
        return None;
    }
    Some((-b - sq, -b + sq))
}

/// Read-only per-frame state shared by every cell (and every worker).
pub(crate) struct Ctx<'a> {
    pub fr: CameraFrame,
    pub prims: &'a [Prim],
    pub shells: &'a [Shell],
    pub bins: &'a TileBins,
    pub shell_bins: &'a TileBins,
    pub all_prims: &'a [u16],
    pub all_shells: &'a [u16],
    pub brute: bool,
    pub bound_c: V3,
    pub bound_r: f32,
    pub steps: u32,
    pub eps: f32,
    pub step_scale: f32,
    pub smin_k: f32,
    pub tile_w: usize,
    pub tile_h: usize,
    pub time: f32,
    pub light: V3,
}

impl Ctx<'_> {
    /// Marches one row of cells.
    pub(crate) fn row(
        &self,
        y: usize,
        depth: &mut [f32],
        normals: &mut [[f32; 3]],
        samples: &mut [Sample],
    ) {
        let ty = y / self.tile_h;
        for x in 0..depth.len() {
            let tx = x / self.tile_w;
            let (list, slist) = if self.brute {
                (self.all_prims, self.all_shells)
            } else {
                (self.bins.list(tx, ty), self.shell_bins.list(tx, ty))
            };
            if list.is_empty() && slist.is_empty() {
                depth[x] = f32::INFINITY;
                normals[x] = [0.0; 3];
                samples[x] = Sample::EMPTY;
                continue;
            }
            let (d, n, s) = self.trace(x, y, list, slist);
            depth[x] = d;
            normals[x] = n;
            samples[x] = s;
        }
    }

    #[inline]
    fn map(&self, p: V3, list: &[u16]) -> f32 {
        let mut ds = f32::INFINITY;
        let mut dc = f32::INFINITY;
        for &i in list {
            match &self.prims[usize::from(i)] {
                Prim::Sphere(s) => ds = smin(ds, sphere_d(p, s), self.smin_k),
                Prim::Capsule(c) => dc = dc.min(capsule_d(p, c, self.time)),
            }
        }
        ds.min(dc)
    }

    /// Index (into `prims`) of the primitive nearest `p` by raw distance.
    fn nearest(&self, p: V3, list: &[u16]) -> Option<usize> {
        let mut best = f32::INFINITY;
        let mut id = None;
        for &i in list {
            let d = match &self.prims[usize::from(i)] {
                Prim::Sphere(s) => sphere_d(p, s),
                Prim::Capsule(c) => capsule_d(p, c, self.time),
            };
            if d < best {
                best = d;
                id = Some(usize::from(i));
            }
        }
        id
    }

    fn march(&self, ro: V3, rd: V3, t0: f32, t1: f32, list: &[u16]) -> Option<f32> {
        let mut t = t0;
        for _ in 0..self.steps {
            let d = self.map(ro + rd * t, list);
            let eps = self.eps * (1.0 + 0.06 * t);
            if d < eps {
                return Some(t);
            }
            t += d * self.step_scale;
            if t > t1 {
                return None;
            }
        }
        // Budget spent: accept grazing near-misses so strands do not flicker.
        let d = self.map(ro + rd * t, list);
        (d < self.eps * (1.0 + 0.06 * t) * 6.0).then_some(t)
    }

    /// 4-tap tetrahedron normal.
    fn normal(&self, p: V3, h: f32, list: &[u16]) -> V3 {
        const K0: V3 = V3::new(1.0, -1.0, -1.0);
        const K1: V3 = V3::new(-1.0, -1.0, 1.0);
        const K2: V3 = V3::new(-1.0, 1.0, -1.0);
        const K3: V3 = V3::new(1.0, 1.0, 1.0);
        let e = h * 0.577_350_3;
        (K0 * self.map(p + K0 * e, list)
            + K1 * self.map(p + K1 * e, list)
            + K2 * self.map(p + K2 * e, list)
            + K3 * self.map(p + K3 * e, list))
        .normalized()
    }

    fn trace(&self, x: usize, y: usize, list: &[u16], slist: &[u16]) -> (f32, [f32; 3], Sample) {
        let ro = self.fr.pos;
        let rd = self.fr.ray_dir(x, y);
        let mut depth = f32::INFINITY;
        let mut normal = [0.0; 3];
        let mut sample = Sample::EMPTY;

        if !list.is_empty() && self.bound_r > 0.0 {
            if let Some((t0, t1)) = ray_sphere(ro, rd, self.bound_c, self.bound_r) {
                let t0 = t0.max(NEAR);
                if t1 > t0 {
                    if let Some(t) = self.march(ro, rd, t0, t1, list) {
                        let p = ro + rd * t;
                        let h = (0.5 * self.eps * (1.0 + 0.06 * t)).max(0.004);
                        let n = self.normal(p, h, list);
                        if let Some(id) = self.nearest(p, list) {
                            if let Some(s) = self.shade(&self.prims[id], p, n, rd, x, y) {
                                depth = t;
                                normal = [n.x, n.y, n.z];
                                sample = s;
                            }
                        }
                    }
                }
            }
        }

        if !slist.is_empty() {
            self.shell_overlay(ro, rd, depth, x, y, slist, &mut sample);
        }
        (depth, normal, sample)
    }

    /// Lights a hit. `None` when culling erosion dithers the cell away.
    fn shade(&self, prim: &Prim, p: V3, n: V3, rd: V3, x: usize, y: usize) -> Option<Sample> {
        match prim {
            Prim::Sphere(s) => {
                let mut fade = 0u8;
                if s.erosion > 0.0 {
                    let delta = (1.0 - s.erosion * s.erosion.sqrt()) - bayer(x, y);
                    if delta < 0.0 {
                        return None;
                    }
                    fade = if delta < 0.10 {
                        2
                    } else if delta < 0.22 {
                        1
                    } else {
                        0
                    };
                }
                let v = -rd;
                let ndl = n.dot(self.light).max(0.0);
                let hv = (self.light + v).normalized();
                let spec = pow24(n.dot(hv).max(0.0));
                let rim = 1.0 - n.dot(v).max(0.0);
                let rim = rim * rim * rim;
                let act = 0.6 + 0.4 * s.activity;
                let luma =
                    ((0.10 + 0.62 * ndl * act + 0.45 * spec + 0.30 * rim) * s.vis).clamp(0.0, 1.0);
                let spore = s.kind == SphereKind::Spore;
                Some(Sample {
                    kind: if spore { 3 } else { 1 },
                    fade,
                    luma,
                    rgb: scaled_rgb(s.rgb, 0.30 + 0.70 * luma),
                    flags: if spore || s.vis < 0.9 { FLAG_DIM } else { 0 },
                    no_edge: s.erosion > 0.05,
                    glyph: ' ',
                    ov: '\0',
                    ov_rgb: 0,
                })
            }
            Prim::Capsule(c) => {
                let h = capsule_h(p, c);
                let pulse = pulse_at(h, self.time, c);
                let luma = (0.45 + 0.35 * c.flux + 0.25 * pulse * c.flux).clamp(0.0, 1.0);
                Some(Sample {
                    kind: 2,
                    fade: 0,
                    luma,
                    rgb: scaled_rgb(c.rgb, 0.55 + 0.45 * luma),
                    flags: if pulse * c.flux > 0.8 { FLAG_BOLD } else { 0 },
                    no_edge: true,
                    glyph: c.glyph,
                    ov: '\0',
                    ov_rgb: 0,
                })
            }
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn shell_overlay(
        &self,
        ro: V3,
        rd: V3,
        depth: f32,
        x: usize,
        y: usize,
        slist: &[u16],
        sample: &mut Sample,
    ) {
        let mut best = 0.0f32;
        for &si in slist {
            let s = &self.shells[usize::from(si)];
            let oc = ro - s.o;
            let b = oc.dot(rd);
            let disc = b * b - (oc.dot(oc) - s.radius * s.radius);
            let mut a = 0.0f32;
            if disc > 0.0 {
                let tf = -b - disc.sqrt();
                if tf > NEAR && tf <= depth + s.thick * 2.0 {
                    let nrm = (ro + rd * tf - s.o) * (1.0 / s.radius.max(1e-4));
                    let ring = 1.0 - nrm.dot(rd).abs();
                    a = s.intensity * ring * ring * 1.3;
                }
            }
            if depth.is_finite() {
                let hp = ro + rd * depth;
                let dd = ((hp - s.o).len() - s.radius).abs();
                if dd < s.thick * 2.5 + 0.04 {
                    a = a.max(s.intensity);
                }
            }
            best = best.max(a);
        }
        if best > bayer(x, y) {
            sample.ov = if best > 0.8 {
                '*'
            } else if best > 0.45 {
                '+'
            } else {
                ':'
            };
            sample.ov_rgb = scaled_rgb([0.63, 1.0, 1.0], 0.6 + 0.4 * best.min(1.0));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn smin_blends_and_matches_min_far_apart() {
        assert!((smin(1.0, 5.0, 0.18) - 1.0).abs() < 1e-6);
        assert!(smin(1.0, 1.0, 0.18) < 1.0);
        assert!((smin(f32::INFINITY, 2.0, 0.18) - 2.0).abs() < 1e-6);
    }

    #[test]
    fn bayer_is_a_permutation() {
        let mut seen = [false; 16];
        for y in 0..4 {
            for x in 0..4 {
                let i = (bayer(x, y) * 16.0 - 0.5).round() as usize;
                seen[i] = true;
            }
        }
        assert!(seen.iter().all(|&s| s));
    }

    #[test]
    fn ramp_is_monotone_and_never_blank_for_lit_cells() {
        let mut last = 0;
        for i in 0..=100 {
            let r = ramp_index(i as f32 / 100.0, 0.5);
            assert!(r >= last && r >= 1);
            last = r;
        }
        assert_eq!(RAMP[ramp_index(1.0, 0.5)], b'@');
    }

    #[test]
    fn lattice_is_unit_range() {
        for i in 0..200 {
            let v = lattice(i as f32 * 0.37, i as f32 * 0.11, -(i as f32) * 0.23);
            assert!((0.0..=1.0).contains(&v));
        }
    }
}
