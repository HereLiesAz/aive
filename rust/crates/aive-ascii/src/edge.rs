//! Edge-aware glyph selection (`docs/FULL-UI-CLI.md` section 4).
//!
//! * [`pick_directional_glyph`] folds a contour tangent into `-`, `\`, `|` or
//!   `/` with +-20 and +-70 degree buckets (monospace `/` and `\` ink strokes
//!   sit near 60 degrees, so equal 45 degree cuts leave stair-stepped dashes).
//! * [`detect_edges`] scores depth and normal discontinuities, applies
//!   hysteresis, and derives the tangent from an aspect-corrected 3x3 Sobel of
//!   the depth buffer.
//! * [`filament_glyph`] is the bypass for ultra-thin strands: the projected
//!   2D capsule vector goes straight into [`pick_directional_glyph`].

/// Thresholds for [`detect_edges`].
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct EdgeConfig {
    /// Monospace cell height / width ratio (typically 1.9..=2.2).
    pub cell_aspect: f32,
    /// Relative depth jump that counts as a silhouette.
    pub depth_rel_thresh: f32,
    /// `1 - dot(n, n_neighbour)` that counts as a crease.
    pub normal_thresh: f32,
    /// Weak edges survive only when `score >= hysteresis_ratio` and touch a
    /// strong (`>= 1`) neighbour.
    pub hysteresis_ratio: f32,
}

impl Default for EdgeConfig {
    fn default() -> Self {
        Self {
            cell_aspect: 2.0,
            depth_rel_thresh: 0.14,
            normal_thresh: 0.55,
            hysteresis_ratio: 0.78,
        }
    }
}

/// Maps a contour tangent `(tx, ty)` (screen space, `+y` down, already
/// aspect-corrected so both axes are physical) to a glyph.
///
/// The tangent is folded into the right half-plane so opposite traversal
/// directions share one angle in `[-90, +90]` degrees.
#[inline]
pub fn pick_directional_glyph(tx_raw: f32, ty_raw: f32) -> char {
    // Fold into right half-plane (tx >= 0) with +y pointing downward on screen.
    let (tx, ty) = if tx_raw < 0.0 {
        (-tx_raw, -ty_raw)
    } else {
        (tx_raw, ty_raw)
    };
    let deg = ty.atan2(tx).to_degrees(); // -90.0 ..= +90.0

    if deg.abs() <= 20.0 {
        '-'
    } else if deg.abs() >= 70.0 {
        '|'
    } else if deg > 0.0 {
        '\\' // +x right, +y down
    } else {
        '/' // +x right, -y up
    }
}

/// Glyph for a thin filament from projected cell positions `p0 -> p1`
/// (columns, rows). Applies the aspect correction `(dx, dy * cell_aspect)`
/// before bucketing, exactly the bypass described in the spec.
#[inline]
pub fn filament_glyph(p0: (f32, f32), p1: (f32, f32), cell_aspect: f32) -> char {
    pick_directional_glyph(p1.0 - p0.0, (p1.1 - p0.1) * cell_aspect)
}

/// Writes `Some(glyph)` into `out_edges` for silhouette/crease cells.
/// `depth` holds hit distance `t` (`f32::INFINITY` on background miss).
///
/// `scratch_score` and `out_edges` are reused: they are cleared and resized to
/// `w * h`, so a steady-state caller allocates nothing.
pub fn detect_edges(
    w: usize,
    h: usize,
    depth: &[f32],
    normals: &[[f32; 3]],
    cfg: EdgeConfig,
    scratch_score: &mut Vec<f32>,
    out_edges: &mut Vec<Option<char>>,
) {
    let len = w * h;
    scratch_score.clear();
    scratch_score.resize(len, 0.0);
    out_edges.clear();
    out_edges.resize(len, None);

    if w < 3 || h < 3 {
        return;
    }

    // Pass 1: Normalized depth + normal discontinuity score.
    for y in 1..(h - 1) {
        let row = y * w;
        for x in 1..(w - 1) {
            let idx = row + x;
            let zc = depth[idx];
            if !zc.is_finite() {
                continue;
            }
            let nc = normals[idx];
            let denom = zc.max(0.25);
            let mut max_dz = 0.0_f32;
            let mut max_dn = 0.0_f32;

            for n_idx in [idx - 1, idx + 1, idx - w, idx + w] {
                let zn = depth[n_idx];
                if zn.is_finite() {
                    max_dz = max_dz.max((zn - zc).abs() / denom);
                    let nn = normals[n_idx];
                    let dot = (nc[0] * nn[0] + nc[1] * nn[1] + nc[2] * nn[2]).clamp(0.0, 1.0);
                    max_dn = max_dn.max(1.0 - dot);
                } else {
                    max_dz = max_dz.max(1.0);
                }
            }

            scratch_score[idx] = (max_dz / cfg.depth_rel_thresh).max(max_dn / cfg.normal_thresh);
        }
    }

    // Pass 2: Hysteresis gate + aspect-corrected 3x3 Sobel tangent selection.
    let low_thresh = cfg.hysteresis_ratio;
    let inv_aspect = 1.0 / cfg.cell_aspect.max(0.5);

    for y in 1..(h - 1) {
        let row = y * w;
        for x in 1..(w - 1) {
            let idx = row + x;
            let s = scratch_score[idx];
            if s < low_thresh {
                continue;
            }
            let strong_neighbor = scratch_score[idx - 1] >= 1.0
                || scratch_score[idx + 1] >= 1.0
                || scratch_score[idx - w] >= 1.0
                || scratch_score[idx + w] >= 1.0;
            if s < 1.0 && !strong_neighbor {
                continue;
            }

            let zc = depth[idx];
            let clamp_hi = zc + zc * 0.35 + 0.15;
            let sample = |i: usize| -> f32 {
                let z = depth[i];
                if z.is_finite() {
                    z.min(clamp_hi)
                } else {
                    clamp_hi
                }
            };

            let tl = sample(idx - w - 1);
            let t = sample(idx - w);
            let tr = sample(idx - w + 1);
            let l = sample(idx - 1);
            let r = sample(idx + 1);
            let bl = sample(idx + w - 1);
            let b = sample(idx + w);
            let br = sample(idx + w + 1);

            let gx = (tr + 2.0 * r + br) - (tl + 2.0 * l + bl);
            let gy = ((bl + 2.0 * b + br) - (tl + 2.0 * t + tr)) * inv_aspect;

            if gx * gx + gy * gy > 1e-6 {
                // Rotate normal gradient (gx, gy) by 90 deg to get contour tangent (-gy, gx).
                out_edges[idx] = Some(pick_directional_glyph(-gy, gx));
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bucket_boundaries() {
        // Exactly +-20 degrees is still horizontal; just past it is diagonal.
        let t20 = 20.0_f32.to_radians();
        assert_eq!(pick_directional_glyph(t20.cos(), t20.sin()), '-');
        let t21 = 21.0_f32.to_radians();
        assert_eq!(pick_directional_glyph(t21.cos(), t21.sin()), '\\');
        let t69 = 69.0_f32.to_radians();
        assert_eq!(pick_directional_glyph(t69.cos(), t69.sin()), '\\');
        let t71 = 71.0_f32.to_radians();
        assert_eq!(pick_directional_glyph(t71.cos(), t71.sin()), '|');
        assert_eq!(pick_directional_glyph(t21.cos(), -t21.sin()), '/');
        assert_eq!(pick_directional_glyph(t71.cos(), -t71.sin()), '|');
        assert_eq!(pick_directional_glyph(0.0, 1.0), '|');
        assert_eq!(pick_directional_glyph(0.0, -1.0), '|');
        assert_eq!(pick_directional_glyph(1.0, 0.0), '-');
    }

    #[test]
    fn opposite_directions_share_a_glyph() {
        for deg in (-89..=89).step_by(7) {
            let a = (deg as f32).to_radians();
            let (c, s) = (a.cos(), a.sin());
            assert_eq!(pick_directional_glyph(c, s), pick_directional_glyph(-c, -s));
        }
    }

    #[test]
    fn tiny_buffers_produce_no_edges() {
        let mut score = Vec::new();
        let mut out = Vec::new();
        detect_edges(
            2,
            2,
            &[1.0; 4],
            &[[0.0, 0.0, 1.0]; 4],
            EdgeConfig::default(),
            &mut score,
            &mut out,
        );
        assert_eq!(out, vec![None; 4]);
    }

    #[test]
    fn flat_plane_has_no_edges() {
        let (w, h) = (9, 7);
        let depth = vec![5.0; w * h];
        let normals = vec![[0.0, 0.0, 1.0]; w * h];
        let (mut s, mut o) = (Vec::new(), Vec::new());
        detect_edges(
            w,
            h,
            &depth,
            &normals,
            EdgeConfig::default(),
            &mut s,
            &mut o,
        );
        assert!(o.iter().all(Option::is_none));
    }
}
