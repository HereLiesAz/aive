//! Snapshot -> primitives: the LOD budget, spore clusters and coarse tile
//! binning.
//!
//! Everything here writes into buffers owned by [`Scene`] and reused frame to
//! frame, so a steady-state call allocates nothing.

use crate::camera::{CameraFrame, NEAR};
use crate::edge::filament_glyph;
use crate::frame::pack_rgb;
use crate::math::V3;
use aive_core::RenderSnapshot;

/// Which parts of the swarm are drawn (keys `1`-`4` in the CLI).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Default)]
pub enum Layer {
    /// Nodes, filaments and immunity waves.
    #[default]
    All,
    /// Filaments only.
    Filaments,
    /// Immunity / hygiene waves over dimmed nodes.
    Waves,
    /// Only nodes that are culling or eroding.
    Culling,
}

/// Material kind of a sphere primitive.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SphereKind {
    /// A real node.
    Node,
    /// A collapsed cluster of idle nodes.
    Spore,
}

/// A node (or spore) sphere.
#[derive(Clone, Copy, Debug)]
pub struct Sphere {
    /// Centre.
    pub c: V3,
    /// Radius.
    pub r: f32,
    /// Culling erosion `0..1`.
    pub erosion: f32,
    /// Noise phase so neighbouring nodes erode differently.
    pub phase: f32,
    /// Base colour, 0..1 per channel.
    pub rgb: [f32; 3],
    /// Activity `0..1` (brightens the diffuse term).
    pub activity: f32,
    /// Brightness multiplier (layers dim nodes).
    pub vis: f32,
    /// Node or spore.
    pub kind: SphereKind,
}

/// A tapered capsule filament.
#[derive(Clone, Copy, Debug)]
pub struct Capsule {
    /// Start point.
    pub a: V3,
    /// End point.
    pub b: V3,
    /// Radius at `a` (already inflated so the strand stays continuous).
    pub ra: f32,
    /// Radius at `b`.
    pub rb: f32,
    /// Flux `0..1+`: drives the pulse amplitude and brightness.
    pub flux: f32,
    /// Pulse phase offset (from the edge age).
    pub phase: f32,
    /// Projected, aspect-corrected direction used for the glyph.
    pub glyph: char,
    /// Base colour.
    pub rgb: [f32; 3],
    pub(crate) ba: V3,
    pub(crate) inv_ba2: f32,
}

/// A thin expanding immunity shell.
#[derive(Clone, Copy, Debug)]
pub struct Shell {
    /// Origin.
    pub o: V3,
    /// Current radius.
    pub radius: f32,
    /// Half thickness.
    pub thick: f32,
    /// Strength `0..1`.
    pub intensity: f32,
}

/// A field primitive.
#[derive(Clone, Copy, Debug)]
pub enum Prim {
    /// A node or spore.
    Sphere(Sphere),
    /// A filament.
    Capsule(Capsule),
}

/// Tunables for the LOD budget, binning and marching.
#[derive(Clone, Debug)]
pub struct SceneConfig {
    /// Full-detail node budget.
    pub max_nodes: usize,
    /// Filament budget (highest flux first).
    pub max_edges: usize,
    /// Spore cluster budget.
    pub max_spores: usize,
    /// World size of one spore bucket.
    pub spore_cell: f32,
    /// Polynomial smooth-min width.
    pub smin_k: f32,
    /// Tile width in cells.
    pub tile_w: usize,
    /// Tile height in cells.
    pub tile_h: usize,
    /// Per-tile index capacity.
    pub tile_cap: usize,
    /// Half thickness of immunity shells.
    pub shell_thick: f32,
    /// Maximum simultaneous immunity shells.
    pub max_shells: usize,
}

impl Default for SceneConfig {
    fn default() -> Self {
        Self {
            max_nodes: 96,
            max_edges: 160,
            max_spores: 48,
            spore_cell: 1.6,
            smin_k: 0.18,
            tile_w: 8,
            tile_h: 4,
            tile_cap: 128,
            shell_thick: 0.06,
            max_shells: 16,
        }
    }
}

/// Fixed-capacity per-tile `u16` index lists in one reused buffer.
#[derive(Clone, Debug, Default)]
pub struct TileBins {
    tiles_x: usize,
    tiles_y: usize,
    cap: usize,
    counts: Vec<u16>,
    items: Vec<u16>,
    dropped: usize,
}

impl TileBins {
    /// Clears and re-dimensions the lists (no allocation once warmed up).
    pub fn reset(&mut self, tiles_x: usize, tiles_y: usize, cap: usize) {
        self.tiles_x = tiles_x;
        self.tiles_y = tiles_y;
        self.cap = cap.max(1);
        let n = tiles_x * tiles_y;
        self.counts.clear();
        self.counts.resize(n, 0);
        self.items.clear();
        self.items.resize(n * self.cap, 0);
        self.dropped = 0;
    }

    /// Tiles across.
    pub fn tiles_x(&self) -> usize {
        self.tiles_x
    }

    /// Tiles down.
    pub fn tiles_y(&self) -> usize {
        self.tiles_y
    }

    /// Indices that did not fit in a full tile.
    pub fn dropped(&self) -> usize {
        self.dropped
    }

    #[inline]
    fn push(&mut self, tile: usize, idx: u16) {
        let n = usize::from(self.counts[tile]);
        if n < self.cap {
            self.items[tile * self.cap + n] = idx;
            self.counts[tile] += 1;
        } else {
            self.dropped += 1;
        }
    }

    /// The index list for tile `(tx, ty)`.
    #[inline]
    pub fn list(&self, tx: usize, ty: usize) -> &[u16] {
        let t = ty * self.tiles_x + tx;
        &self.items[t * self.cap..t * self.cap + usize::from(self.counts[t])]
    }

    /// Number of tiles with at least one index.
    pub fn occupied(&self) -> usize {
        self.counts.iter().filter(|&&c| c > 0).count()
    }

    /// Adds `idx` to every tile overlapping the cell-space rectangle.
    fn add_rect(&mut self, idx: u16, x0: f32, y0: f32, x1: f32, y1: f32, tile: (usize, usize)) {
        let (tw, th) = tile;
        let (txm, tym) = (self.tiles_x as f32, self.tiles_y as f32);
        let fx0 = (x0 / tw as f32).floor().max(0.0);
        let fy0 = (y0 / th as f32).floor().max(0.0);
        let fx1 = (x1 / tw as f32).floor().min(txm - 1.0);
        let fy1 = (y1 / th as f32).floor().min(tym - 1.0);
        if fx0 > fx1 || fy0 > fy1 {
            return;
        }
        for ty in fy0 as usize..=fy1 as usize {
            for tx in fx0 as usize..=fx1 as usize {
                self.push(ty * self.tiles_x + tx, idx);
            }
        }
    }

    fn add_all(&mut self, idx: u16) {
        for t in 0..self.tiles_x * self.tiles_y {
            self.push(t, idx);
        }
    }
}

/// Where a bound lands on screen.
#[derive(Clone, Copy, Debug)]
enum Cover {
    Skip,
    All,
    Rect(f32, f32, f32, f32),
}

/// Conservative screen rectangle (cell coordinates) of a world sphere.
fn sphere_cover(fr: &CameraFrame, c: V3, r: f32) -> Cover {
    let pc = c - fr.pos;
    let z = pc.dot(fr.forward);
    if z + r <= NEAR {
        return Cover::Skip;
    }
    if z - r <= NEAR {
        return Cover::All;
    }
    let x = pc.dot(fr.right);
    let y = pc.dot(fr.up);
    let hi = |v: f32| {
        if v + r > 0.0 {
            (v + r) / (z - r)
        } else {
            (v + r) / (z + r)
        }
    };
    let lo = |v: f32| {
        if v - r > 0.0 {
            (v - r) / (z + r)
        } else {
            (v - r) / (z - r)
        }
    };
    let (hw, hh) = (fr.w as f32 * 0.5, fr.h as f32 * 0.5);
    let x0 = lo(x) * fr.focal + hw;
    let x1 = hi(x) * fr.focal + hw;
    let y0 = -hi(y) * fr.focal / fr.aspect + hh;
    let y1 = -lo(y) * fr.focal / fr.aspect + hh;
    Cover::Rect(x0, y0, x1, y1)
}

/// Extra world padding on every bound so near-miss hits stay inside the list.
const BOUND_PAD: f32 = 0.12;

/// Largest pulse growth factor of a capsule radius (see `march`).
pub const PULSE_GROWTH: f32 = 0.45;

/// Everything the marcher needs for one frame.
#[derive(Clone, Debug, Default)]
pub struct Scene {
    /// Spheres (priority order) then capsules (flux order).
    pub prims: Vec<Prim>,
    /// Immunity shells.
    pub shells: Vec<Shell>,
    /// Per-tile lists of `prims` indices.
    pub bins: TileBins,
    /// Per-tile lists of `shells` indices.
    pub shell_bins: TileBins,
    /// Every prim index, for the brute-force reference path.
    pub all_prims: Vec<u16>,
    /// Every shell index, for the brute-force reference path.
    pub all_shells: Vec<u16>,
    /// Centre of the sphere bounding every field primitive.
    pub bound_c: V3,
    /// Radius of that sphere (`< 0` when there are no primitives).
    pub bound_r: f32,
    /// Counters for the last build.
    pub stats: SceneStats,
    order: Vec<u64>,
    spore_keys: Vec<(u64, u32)>,
    spore_groups: Vec<(V3, u32)>,
}

/// What the LOD pass kept and dropped.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct SceneStats {
    /// Full-detail nodes drawn.
    pub nodes: usize,
    /// Idle nodes collapsed into spores.
    pub collapsed_nodes: usize,
    /// Spore spheres drawn.
    pub spores: usize,
    /// Filaments drawn.
    pub edges: usize,
    /// Edges left out by the budget.
    pub edges_dropped: usize,
    /// Immunity shells drawn.
    pub shells: usize,
    /// Tile-list overflows.
    pub tile_overflow: usize,
    /// Tiles with at least one primitive.
    pub occupied_tiles: usize,
    /// Total tiles.
    pub total_tiles: usize,
}

fn node_color(tag: u8, trust: f32) -> [f32; 3] {
    match tag {
        0 => [0.78, 0.86, 1.0],
        1 => {
            let t = trust.clamp(0.0, 1.0);
            [1.0 - 0.65 * t, 0.67 + 0.25 * t, 0.24 + 0.43 * t]
        }
        2..=5 => [1.0, 0.45, 0.22],
        _ => [0.80, 0.35, 0.80],
    }
}

/// `0xRRGGBB` of `rgb` scaled by `k` (clamped).
#[inline]
pub(crate) fn scaled_rgb(rgb: [f32; 3], k: f32) -> u32 {
    let q = |v: f32| (v * k * 255.0).clamp(0.0, 255.0) as u8;
    pack_rgb(q(rgb[0]), q(rgb[1]), q(rgb[2]))
}

impl Scene {
    /// Rebuilds the frame's primitives, LOD, bins and bounds from `snap`.
    pub fn build(
        &mut self,
        snap: &RenderSnapshot,
        fr: &CameraFrame,
        cfg: &SceneConfig,
        layer: Layer,
    ) {
        self.prims.clear();
        self.shells.clear();
        self.all_prims.clear();
        self.all_shells.clear();
        self.stats = SceneStats::default();
        let aspect = fr.aspect;

        let n = [
            snap.node_ids.len(),
            snap.pos_x.len(),
            snap.pos_y.len(),
            snap.pos_z.len(),
            snap.radius.len(),
            snap.trust.len(),
            snap.activity.len(),
            snap.lifecycle.len(),
            snap.cull_erosion.len(),
        ]
        .into_iter()
        .min()
        .unwrap_or(0);

        let draw_nodes = layer != Layer::Filaments;
        let draw_edges = matches!(layer, Layer::All | Layer::Filaments);
        let draw_shells = matches!(layer, Layer::All | Layer::Waves);
        let vis = if layer == Layer::Waves { 0.45 } else { 1.0 };

        // --- LOD: rank nodes, keep the top budget, collapse the rest. ---
        self.order.clear();
        if draw_nodes {
            for i in 0..n {
                let tag = snap.lifecycle[i];
                if tag == 7 {
                    continue;
                }
                let ero = snap.cull_erosion[i].clamp(0.0, 1.0);
                if ero >= 0.995 {
                    continue;
                }
                if layer == Layer::Culling && !(tag == 6 || ero > 0.001) {
                    continue;
                }
                let act = snap.activity[i].clamp(0.0, 1.0);
                let score = match tag {
                    6 => 3.5,
                    2..=5 => 3.0 + (1.0 - snap.trust[i].clamp(0.0, 1.0)),
                    0 => 2.5,
                    _ if act < 0.12 => act,
                    _ => 1.0 + act,
                };
                let q = (score.max(0.0) * 4096.0) as u64;
                self.order.push((q << 32) | u64::from(u32::MAX - i as u32));
            }
            self.order.sort_unstable_by(|a, b| b.cmp(a));
        }
        let full = self.order.len().min(cfg.max_nodes);
        for k in 0..full {
            let i = (u32::MAX - (self.order[k] as u32)) as usize;
            let tag = snap.lifecycle[i];
            let ero = snap.cull_erosion[i].clamp(0.0, 1.0);
            self.prims.push(Prim::Sphere(Sphere {
                c: V3::new(snap.pos_x[i], snap.pos_y[i], snap.pos_z[i]),
                r: snap.radius[i].max(0.02),
                erosion: ero,
                phase: (i as f32) * 1.618,
                rgb: node_color(tag, snap.trust[i]),
                activity: snap.activity[i].clamp(0.0, 1.0),
                vis,
                kind: SphereKind::Node,
            }));
        }
        self.stats.nodes = full;
        self.stats.collapsed_nodes = self.order.len() - full;

        // Collapsed idle nodes become a few low-density spores.
        if full < self.order.len() && cfg.max_spores > 0 {
            self.spore_keys.clear();
            let cs = cfg.spore_cell.max(0.05);
            for k in full..self.order.len() {
                let i = (u32::MAX - (self.order[k] as u32)) as usize;
                let q = |v: f32| ((v / cs).floor() as i32 as i16 as u16) as u64;
                let key = (q(snap.pos_x[i]) << 32) | (q(snap.pos_y[i]) << 16) | q(snap.pos_z[i]);
                self.spore_keys.push((key, i as u32));
            }
            self.spore_keys.sort_unstable();
            self.spore_groups.clear();
            let mut g = 0;
            while g < self.spore_keys.len() {
                let key = self.spore_keys[g].0;
                let mut sum = V3::ZERO;
                let mut cnt = 0u32;
                while g < self.spore_keys.len() && self.spore_keys[g].0 == key {
                    let i = self.spore_keys[g].1 as usize;
                    sum = sum + V3::new(snap.pos_x[i], snap.pos_y[i], snap.pos_z[i]);
                    cnt += 1;
                    g += 1;
                }
                self.spore_groups.push((sum * (1.0 / cnt as f32), cnt));
            }
            // Biggest clusters first; ties keep bucket order (stable index).
            let mut ranked = std::mem::take(&mut self.order);
            ranked.clear();
            for (gi, &(_, cnt)) in self.spore_groups.iter().enumerate() {
                ranked.push((u64::from(u32::MAX - cnt) << 32) | gi as u64);
            }
            ranked.sort_unstable();
            for &r in ranked.iter().take(cfg.max_spores) {
                let (c, cnt) = self.spore_groups[(r & 0xFFFF_FFFF) as usize];
                self.prims.push(Prim::Sphere(Sphere {
                    c,
                    r: (0.09 + 0.035 * (cnt as f32).sqrt()).min(0.5),
                    erosion: 0.0,
                    phase: 0.0,
                    rgb: [0.43, 0.55, 0.50],
                    activity: 0.0,
                    vis: 0.8 * vis,
                    kind: SphereKind::Spore,
                }));
                self.stats.spores += 1;
            }
            self.order = ranked;
        }

        // --- Filaments: highest flux first. ---
        if draw_edges {
            let m = [
                snap.edge_from.len(),
                snap.edge_to.len(),
                snap.edge_flux.len(),
                snap.edge_age.len(),
            ]
            .into_iter()
            .min()
            .unwrap_or(0);
            self.order.clear();
            for e in 0..m {
                let (a, b) = (snap.edge_from[e] as usize, snap.edge_to[e] as usize);
                if a >= n || b >= n || a == b {
                    continue;
                }
                if snap.lifecycle[a] == 7 || snap.lifecycle[b] == 7 {
                    continue;
                }
                let q = (snap.edge_flux[e].clamp(0.0, 8.0) * 4096.0) as u64;
                self.order.push((q << 32) | u64::from(u32::MAX - e as u32));
            }
            self.order.sort_unstable_by(|a, b| b.cmp(a));
            let take = self.order.len().min(cfg.max_edges);
            self.stats.edges_dropped = self.order.len() - take;
            for k in 0..take {
                let e = (u32::MAX - (self.order[k] as u32)) as usize;
                let (ia, ib) = (snap.edge_from[e] as usize, snap.edge_to[e] as usize);
                let a = V3::new(snap.pos_x[ia], snap.pos_y[ia], snap.pos_z[ia]);
                let b = V3::new(snap.pos_x[ib], snap.pos_y[ib], snap.pos_z[ib]);
                let flux = snap.edge_flux[e].clamp(0.0, 1.0);
                let base = 0.045 + 0.03 * flux;
                self.prims.push(Prim::Capsule(make_capsule(
                    fr,
                    a,
                    b,
                    base * 1.5,
                    base * 0.7,
                    flux,
                    snap.edge_age[e],
                    aspect,
                    vis,
                )));
                self.stats.edges += 1;
            }
        }

        // --- Immunity shells. ---
        if draw_shells {
            let p = snap
                .pulse_origin
                .len()
                .min(snap.pulse_radius.len())
                .min(snap.pulse_intensity.len())
                .min(cfg.max_shells);
            for k in 0..p {
                if snap.pulse_radius[k] <= 0.0 || snap.pulse_intensity[k] <= 0.0 {
                    continue;
                }
                self.shells.push(Shell {
                    o: V3::from(snap.pulse_origin[k]),
                    radius: snap.pulse_radius[k],
                    thick: cfg.shell_thick,
                    intensity: snap.pulse_intensity[k].clamp(0.0, 1.0),
                });
            }
            self.stats.shells = self.shells.len();
        }

        // --- Bounds + bins. ---
        let tiles_x = fr.w.div_ceil(cfg.tile_w.max(1));
        let tiles_y = fr.h.div_ceil(cfg.tile_h.max(1));
        let (tw, th) = (cfg.tile_w.max(1), cfg.tile_h.max(1));
        self.bins.reset(tiles_x, tiles_y, cfg.tile_cap);
        self.shell_bins
            .reset(tiles_x, tiles_y, cfg.max_shells.max(1));

        let mut lo = V3::new(f32::INFINITY, f32::INFINITY, f32::INFINITY);
        let mut hi = V3::new(f32::NEG_INFINITY, f32::NEG_INFINITY, f32::NEG_INFINITY);
        let mut grow = |c: V3, r: f32| {
            lo = V3::new(lo.x.min(c.x - r), lo.y.min(c.y - r), lo.z.min(c.z - r));
            hi = V3::new(hi.x.max(c.x + r), hi.y.max(c.y + r), hi.z.max(c.z + r));
        };
        let prim_total = self.prims.len().min(usize::from(u16::MAX));
        for pi in 0..prim_total {
            let cover = match self.prims[pi] {
                Prim::Sphere(s) => {
                    let r = s.r + cfg.smin_k + BOUND_PAD;
                    grow(s.c, r);
                    sphere_cover(fr, s.c, r)
                }
                Prim::Capsule(c) => {
                    let r = c.ra.max(c.rb) * (1.0 + PULSE_GROWTH) + BOUND_PAD;
                    grow(c.a, r);
                    grow(c.b, r);
                    merge_cover(sphere_cover(fr, c.a, r), sphere_cover(fr, c.b, r))
                }
            };
            self.all_prims.push(pi as u16);
            match cover {
                Cover::Skip => {}
                Cover::All => self.bins.add_all(pi as u16),
                Cover::Rect(x0, y0, x1, y1) => {
                    self.bins.add_rect(pi as u16, x0, y0, x1, y1, (tw, th))
                }
            }
        }
        if prim_total > 0 {
            self.bound_c = (lo + hi) * 0.5;
            self.bound_r = (hi - lo).len() * 0.5 + 0.05;
        } else {
            self.bound_c = V3::ZERO;
            self.bound_r = -1.0;
        }
        for si in 0..self.shells.len() {
            let s = self.shells[si];
            self.all_shells.push(si as u16);
            match sphere_cover(fr, s.o, s.radius + s.thick * 2.0 + BOUND_PAD) {
                Cover::Skip => {}
                Cover::All => self.shell_bins.add_all(si as u16),
                Cover::Rect(x0, y0, x1, y1) => {
                    self.shell_bins
                        .add_rect(si as u16, x0, y0, x1, y1, (tw, th))
                }
            }
        }
        self.stats.tile_overflow = self.bins.dropped();
        self.stats.occupied_tiles = self.bins.occupied();
        self.stats.total_tiles = tiles_x * tiles_y;
    }
}

fn merge_cover(a: Cover, b: Cover) -> Cover {
    match (a, b) {
        (Cover::Skip, Cover::Skip) => Cover::Skip,
        (Cover::Rect(a0, a1, a2, a3), Cover::Rect(b0, b1, b2, b3)) => {
            Cover::Rect(a0.min(b0), a1.min(b1), a2.max(b2), a3.max(b3))
        }
        _ => Cover::All,
    }
}

/// Builds a capsule, inflating its radii so the projected strand is at least
/// as wide as the cell grid needs to stay unbroken, and computing the
/// projected, aspect-corrected glyph vector.
#[allow(clippy::too_many_arguments)]
fn make_capsule(
    fr: &CameraFrame,
    a: V3,
    b: V3,
    ra: f32,
    rb: f32,
    flux: f32,
    age: f32,
    aspect: f32,
    vis: f32,
) -> Capsule {
    let pa = fr.project(a);
    let pb = fr.project(b);
    // Projected 2D direction in physical (cell-width) units.
    let (gx, gy) = match (pa, pb) {
        (Some(p), Some(q)) => (q.0 - p.0, (q.1 - p.1) * aspect),
        _ => {
            let d = b - a;
            (d.dot(fr.right), -d.dot(fr.up))
        }
    };
    let glyph = match (pa, pb) {
        (Some(p), Some(q)) => filament_glyph((p.0, p.1), (q.0, q.1), aspect),
        _ => crate::edge::pick_directional_glyph(gx, gy),
    };
    // Perpendicular half-width (cell widths) that keeps a one-sample-per-cell
    // strand connected: rows are `aspect` apart, columns 1 apart.
    let len = (gx * gx + gy * gy).sqrt().max(1e-6);
    let (c, s) = (gx.abs() / len, gy.abs() / len);
    let need = if gy.abs() < aspect * gx.abs() {
        0.5 * aspect * c
    } else {
        0.5 * s
    } * 1.1;
    let world = |z: Option<f32>| need * z.unwrap_or(1.0).max(0.5) / fr.focal;
    let ra = ra.max(world(pa.map(|p| p.2)));
    let rb = rb.max(world(pb.map(|p| p.2)));
    let ba = b - a;
    let l2 = ba.dot(ba);
    let k = 0.45 + 0.4 * flux;
    Capsule {
        a,
        b,
        ra,
        rb,
        flux,
        phase: age * 0.7,
        glyph,
        rgb: [0.24 * vis, 0.78 * vis, 0.82 * vis].map(|v| (v * (0.7 + 0.5 * k)).min(1.0)),
        ba,
        inv_ba2: if l2 > 1e-12 { 1.0 / l2 } else { 0.0 },
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::camera::Camera;

    #[test]
    fn bins_respect_capacity() {
        let mut b = TileBins::default();
        b.reset(2, 1, 2);
        for i in 0..5 {
            b.push(0, i);
        }
        assert_eq!(b.list(0, 0), &[0, 1]);
        assert_eq!(b.dropped(), 3);
        assert!(b.list(1, 0).is_empty());
        assert_eq!(b.occupied(), 1);
    }

    #[test]
    fn sphere_cover_contains_projection() {
        let fr = Camera::default().frame(80, 24, 2.0);
        let c = V3::new(1.0, 0.5, 0.0);
        if let Cover::Rect(x0, y0, x1, y1) = sphere_cover(&fr, c, 0.6) {
            let (px, py, _) = fr.project(c).unwrap();
            assert!(x0 < px && px < x1 && y0 < py && py < y1);
        } else {
            panic!("expected a rect");
        }
    }

    #[test]
    fn capsule_glyph_follows_world_slope() {
        let fr = Camera::default().frame(80, 24, 2.0);
        let up45 = make_capsule(
            &fr,
            V3::new(-2.0, -2.0, 0.0),
            V3::new(2.0, 2.0, 0.0),
            0.05,
            0.05,
            0.5,
            0.0,
            2.0,
            1.0,
        );
        assert_eq!(up45.glyph, '/');
        let down45 = make_capsule(
            &fr,
            V3::new(-2.0, 2.0, 0.0),
            V3::new(2.0, -2.0, 0.0),
            0.05,
            0.05,
            0.5,
            0.0,
            2.0,
            1.0,
        );
        assert_eq!(down45.glyph, '\\');
        // Radii were inflated past the requested 0.05.
        assert!(up45.ra > 0.05);
    }
}
