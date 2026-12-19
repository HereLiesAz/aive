In aive-ascii, the core trick is computing the screen-space Sobel gradient in physical aspect-corrected units (dx = 1.0, dy = 2.0) and rotating it by \(90^{\circ }\) to get the contour tangent before bucketing into |, /, -, and \. Without that 2:1 metric correction, a circular silhouette at \(45^{\circ }\) in world space only rises half as many rows as columns on screen, which pushes diagonal strokes into - and leaves spheres looking flattened at the shoulders.

1. Why 2:1 Monospace Cells Skew Naive Edge Angles

A typical terminal cell has width \(w_c = 1\) and height \(h_c \approx 2\) (with row index \(y\) increasing downward). A true \(45^{\circ }\) diagonal edge in world space advances \(\Delta x = 2\) columns for every \(\Delta y = 1\) row on the grid:
• Raw grid slope: \(\vert{}\Delta y / \Delta x\vert{} = 0.5\) (\(\approx 26.6^{\circ }\)), which falls inside a naive horizontal - sector (\(\vert{}\theta\vert{} < 22.5^\circ\) or \(30^{\circ }\)) instead of / or \.
• Physical metric fix: Treat one column step as 1.0 unit and one row step as cell_aspect (2.0 units). Dividing raw finite differences by step distance scales the vertical derivative by 1.0 / cell_aspect (0.5), mapping physical \(45^{\circ }\) edges back to exact \(45^{\circ }\) angles in (gx, gy).

2. Combined Depth + Normal Edge Response

Using depth alone misses creases where two fused smin agent nodes meet at the same distance from the camera; using normals alone misses background silhouettes against empty space. Combine both into a single scalar edge field edge_strength[idx] across the w * h G-buffer before angle bucketing:
1. Relative depth jump (silhouettes & overlapping hyphae): Compare center hit depth zc against 4-connected neighbors (zl, zr, zu, zd), treating background misses as f32::INFINITY. Normalize by zc.max(0.25) so foreground clusters and distant spore clusters trigger at the same visual threshold:
\(e_{z}=\frac{\max (|{}z_{r}-z_{c}|{},\ |{}z_{l}-z_{c}|{},\ |{}z_{d}-z_{c}|{},\ |{}z_{u}-z_{c}|{})}{\max (z_{c},0.25)}\)
2. Normal crease discontinuity (fused smin seams & immune shells): When both center and neighbor hit geometry, measure angular divergence with \(1 - \max(0, \mathbf{n}_c \cdot \mathbf{n}_k)\):
\(e_{n}=\max _{k\in \{l,r,u,d\}}\left(1.0-\max (0.0,\ \mathbf{n}_{c}\cdot \mathbf{n}_{k})\right)\)
3. Combined gate with hysteresis: Set score = (e_z / 0.14).max(e_n / 0.55). Emit a directional edge glyph when score >= 1.0, or when score >= 0.78 and at least one 4-neighbor already crossed 1.0. That hysteresis band keeps thin neural/fungal filaments from breaking into dotted gaps on shallow slopes.

3. Aspect-Corrected Sobel Gradient & Tangent Angle

To keep background infinity values from blowing up atan2, clamp neighbor depths to zc + clamp_span (where clamp_span = zc * 0.35 + 0.15) before applying the \(3 \times 3\) Sobel kernels:
\(G_{x}^{\text{raw}}=(z_{tr}+2z_{r}+z_{br})-(z_{tl}+2z_{l}+z_{bl})\)
\(G_{y}^{\text{raw}}=(z_{bl}+2z_{d}+z_{br})-(z_{tl}+2z_{u}+z_{tr})\)
Convert from grid-index differences to physical screen derivatives (with \(+x\) right and \(+y\) down):
\(g_{x}=G_{x}^{\text{raw}},\qquad g_{y}=\frac{G_{y}^{\text{raw}}}{\text{cell\_aspect}}\)
The gradient vector \((g_x, g_y)\) points across the edge (normal to the contour). Rotating it \(90^{\circ }\) yields the contour tangent \((t_x, t_y) = (-g_y, g_x)\). Fold \((t_x, t_y)\) into the upper/right half-plane (if \(t_x < 0\), negate both \(t_{x}\) and \(t_{y}\)) so opposite traversal directions share one angle in \([-\frac{\pi}{2}, +\frac{\pi}{2}]\):

Tangent Angle \(\theta = \operatorname{atan2}(t_y, t_x)\) (+y down)	Physical Screen Direction	Glyph	Equivalent Grid Step (\(\Delta x : \Delta y\) at 2:1)
\([-20^\circ,\ +20^\circ]\)
	Horizontal run	-	Wide flat run (3+ cols per row)
\((+20^\circ,\ +70^\circ)\)
	Down-right diagonal (+x, +y)	\	~2 cols per 1 row down
\([+70^\circ,\ +90^\circ]\) or \([-90^\circ,\ -70^\circ]\)
	Vertical column	|	0–1 col per 2+ rows
\((-70^\circ,\ -20^\circ)\)
	Up-right diagonal (+x, -y)	/	~2 cols per 1 row up


Why ±20° and ±70° Beat Equal 45° Cuts

In monospace fonts (JetBrains Mono, Cascadia Code, Iosevka, DejaVu Sans Mono), the drawn ink stroke of / and \ spans roughly \(58^\circ\text{–}66^\circ\) from horizontal inside a 1:2 glyph box—closer to vertical than a geometric \(45^{\circ }\) line. Narrowing - slightly to 40° total width ([-20°, +20°]) and giving / and \ 50° each (20°..70°) aligns the ink stroke visually with curved node rims and diagonal filaments instead of leaving stair-stepped dashes on the sides of spheres.
• Row-alignment refinement for horizontal edges: When a cell lands in - ([-20°, +20°]), you can optionally split vertical sub-cell position v_sub (from the ray hit's screen-space y fraction in 0.0..1.0) into _ for bottom rims (v_sub > 0.68) and - for mid-line filaments, tightening underside silhouettes without adding extra SDF evaluations.

4. Reference Implementation for aive-ascii (#![forbid(unsafe_code)])

rust
#[derive(Clone, Copy, Debug)]
pub struct EdgeConfig {
    /// Monospace cell height / width ratio (typically 1.9..=2.2).
    pub cell_aspect: f32,
    pub depth_rel_thresh: f32,
    pub normal_thresh: f32,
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
        '/'  // +x right, -y up
    }
}

/// Writes `Some(glyph)` into `out_edges` for silhouette/crease cells.
/// `depth` holds hit distance `t` (`f32::INFINITY` on background miss).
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

            scratch_score[idx] =
                (max_dz / cfg.depth_rel_thresh).max(max_dn / cfg.normal_thresh);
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
                if z.is_finite() { z.min(clamp_hi) } else { clamp_hi }
            };

            let tl = sample(idx - w - 1);
            let t  = sample(idx - w);
            let tr = sample(idx - w + 1);
            let l  = sample(idx - 1);
            let r  = sample(idx + 1);
            let bl = sample(idx + w - 1);
            let b  = sample(idx + w);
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
Use code with caution.

Integration Note for Tapered Filaments

For ultra-thin capsule filaments whose projected radius is narrower than 0.6 cells (so neighboring rays occasionally step cleanly past both sides), bypass Sobel on filament hits and pass the projected 2D capsule vector (p1_x - p0_x, (p1_y - p0_y) * cfg.cell_aspect) directly into pick_directional_glyph. That guarantees unbroken /, \, |, and - strands between linked swarm nodes at any zoom level.
If you want to continue fleshing out the aive blueprint specs, I can draft:
The aive-ffi UniFFI interface signatures for streaming flat RenderSnapshot buffers to KotlinThe synthetic swarm generator + deterministic replay format for testing budding, immunity waves, and culling in aive-cliA unit-test suite of golden ASCII sphere and filament frames verifying pick_directional_glyph across 1.8, 2.0, and 2.2 cell aspect ratios

---

• aive-cli --scenario hygiene_cascade --seed 424242 --record run.aive-replay.jsonl: Runs the synthetic swarm live in the terminal while writing the replay log and checkpoint hashes.
• aive-cli --replay run.aive-replay.jsonl --verify --headless: Runs with no TTY or sleep delays, asserting every tick's hash matches and exiting non-zero on the exact divergent tick.
• aive-cli --replay run.aive-replay.jsonl --from-tick 116: Restores the nearest prior checkpoint, fast-forwards deterministically to tick 116, and opens interactive orbit right as the immunity wave fires.
If you want to round out the remaining spec pieces, I can write:
The aive-ffi UniFFI interface definition for exposing flat RenderSnapshot buffers and checkpoint rewind commands to KotlinA headless golden-frame test harness that checks aive-ascii output at 80x24 and 120x36 across key ticks (30, 122, 190)
