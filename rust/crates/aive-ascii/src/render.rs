//! The frame pipeline: snapshot -> scene -> march -> edges -> cells.

use crate::camera::Camera;
use crate::edge::{detect_edges, EdgeConfig};
use crate::frame::{Cell, FrameBuffer, FLAG_BOLD};
use crate::march::{bayer, ramp_index, Ctx, Sample, RAMP};
use crate::math::V3;
use crate::scene::{Layer, Scene, SceneConfig, SceneStats};
use aive_core::RenderSnapshot;

/// Cells at or below this count are always marched on the calling thread.
pub const PARALLEL_MIN_CELLS: usize = 4800;

/// Default (and `AIVE_THREADS`-less) worker cap.
pub const DEFAULT_MAX_WORKERS: usize = 3;

/// All renderer tunables.
#[derive(Clone, Debug)]
pub struct RenderConfig {
    /// Edge thresholds and the monospace cell aspect.
    pub edge: EdgeConfig,
    /// LOD budget, binning and shell settings.
    pub scene: SceneConfig,
    /// Sphere-tracing step budget (24..=32).
    pub max_steps: u32,
    /// Hit threshold at `t = 0`; grows slightly with distance.
    pub eps: f32,
    /// Fraction of the field distance taken per step.
    pub step_scale: f32,
    /// Worker threads (needs the `parallel` feature). `None` reads
    /// `AIVE_THREADS`, else uses up to [`DEFAULT_MAX_WORKERS`].
    pub threads: Option<usize>,
    /// Reference path: every cell evaluates every primitive (no binning).
    pub brute_force: bool,
}

impl Default for RenderConfig {
    fn default() -> Self {
        Self {
            edge: EdgeConfig::default(),
            scene: SceneConfig::default(),
            max_steps: 28,
            eps: 0.015,
            step_scale: 0.9,
            threads: None,
            brute_force: false,
        }
    }
}

impl RenderConfig {
    /// Sets the monospace cell height / width.
    pub fn with_cell_aspect(mut self, aspect: f32) -> Self {
        self.edge.cell_aspect = aspect;
        self
    }
}

/// Counters for the last frame.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct RenderStats {
    /// LOD and binning counters.
    pub scene: SceneStats,
    /// Cells inside occupied tiles (the only ones the marcher visits).
    pub cells_marched: usize,
    /// Cells that ended up showing a surface.
    pub cells_hit: usize,
    /// Worker threads used for marching (1 = calling thread).
    pub threads_used: usize,
}

/// Reads `AIVE_THREADS`-style values: a positive integer.
pub fn parse_threads(v: Option<&str>) -> Option<usize> {
    v.and_then(|s| s.trim().parse::<usize>().ok())
        .map(|n| n.clamp(1, 64))
}

fn resolve_threads(requested: Option<usize>) -> usize {
    if let Some(n) = requested {
        return n.clamp(1, 64);
    }
    if let Some(n) = parse_threads(std::env::var("AIVE_THREADS").ok().as_deref()) {
        return n;
    }
    std::thread::available_parallelism()
        .map_or(1, usize::from)
        .clamp(1, DEFAULT_MAX_WORKERS)
}

/// Owns every scratch buffer; reuse one across frames for zero steady-state
/// allocation on the single-threaded path.
#[derive(Debug)]
pub struct Renderer {
    cfg: RenderConfig,
    scene: Scene,
    depth: Vec<f32>,
    normals: Vec<[f32; 3]>,
    samples: Vec<Sample>,
    score: Vec<f32>,
    edges: Vec<Option<char>>,
    stats: RenderStats,
    threads: usize,
    #[cfg(feature = "parallel")]
    pool: Option<rayon::ThreadPool>,
}

impl Renderer {
    /// Builds a renderer (and, with `parallel`, its small worker pool).
    pub fn new(cfg: RenderConfig) -> Self {
        let threads = resolve_threads(cfg.threads);
        #[cfg(feature = "parallel")]
        let pool = if threads > 1 {
            rayon::ThreadPoolBuilder::new()
                .num_threads(threads)
                .thread_name(|i| format!("aive-ascii-{i}"))
                .build()
                .ok()
        } else {
            None
        };
        Self {
            cfg,
            scene: Scene::default(),
            depth: Vec::new(),
            normals: Vec::new(),
            samples: Vec::new(),
            score: Vec::new(),
            edges: Vec::new(),
            stats: RenderStats::default(),
            threads,
            #[cfg(feature = "parallel")]
            pool,
        }
    }

    /// The active configuration.
    pub fn config(&self) -> &RenderConfig {
        &self.cfg
    }

    /// Mutable configuration (takes effect next frame; thread count is fixed
    /// at construction).
    pub fn config_mut(&mut self) -> &mut RenderConfig {
        &mut self.cfg
    }

    /// Counters of the last [`Renderer::render`].
    pub fn stats(&self) -> RenderStats {
        self.stats
    }

    /// The last frame's scene (primitives, bins).
    pub fn scene(&self) -> &Scene {
        &self.scene
    }

    /// Per-cell hit distance of the last frame (`INFINITY` = background).
    pub fn depth(&self) -> &[f32] {
        &self.depth
    }

    /// Renders `snap` into `fb.curr`, overwriting every cell.
    pub fn render(
        &mut self,
        snap: &RenderSnapshot,
        cam: &Camera,
        layer: Layer,
        fb: &mut FrameBuffer,
    ) {
        let (w, h) = (fb.width(), fb.height());
        if w == 0 || h == 0 {
            self.stats = RenderStats::default();
            return;
        }
        let aspect = self.cfg.edge.cell_aspect;
        let fr = cam.frame(w, h, aspect);
        let n = w * h;

        self.scene.build(snap, &fr, &self.cfg.scene, layer);
        self.depth.resize(n, f32::INFINITY);
        self.normals.resize(n, [0.0; 3]);
        self.samples.resize(n, Sample::EMPTY);

        let light = (fr.right * -0.45 + fr.up * 0.65 - fr.forward * 0.62).normalized();
        let ctx = Ctx {
            fr,
            prims: &self.scene.prims,
            shells: &self.scene.shells,
            bins: &self.scene.bins,
            shell_bins: &self.scene.shell_bins,
            all_prims: &self.scene.all_prims,
            all_shells: &self.scene.all_shells,
            brute: self.cfg.brute_force,
            bound_c: self.scene.bound_c,
            bound_r: self.scene.bound_r,
            steps: self.cfg.max_steps.clamp(8, 64),
            eps: self.cfg.eps,
            step_scale: self.cfg.step_scale,
            smin_k: self.cfg.scene.smin_k,
            tile_w: self.cfg.scene.tile_w.max(1),
            tile_h: self.cfg.scene.tile_h.max(1),
            time: snap.sim_time_sec,
            light,
        };

        #[cfg(feature = "parallel")]
        let ran_parallel = if n > PARALLEL_MIN_CELLS {
            if let Some(pool) = &self.pool {
                use rayon::prelude::*;
                let (depth, normals, samples) =
                    (&mut self.depth, &mut self.normals, &mut self.samples);
                pool.install(|| {
                    depth
                        .par_chunks_mut(w)
                        .zip(normals.par_chunks_mut(w))
                        .zip(samples.par_chunks_mut(w))
                        .enumerate()
                        .for_each(|(y, ((d, nm), s))| ctx.row(y, d, nm, s));
                });
                true
            } else {
                false
            }
        } else {
            false
        };
        #[cfg(not(feature = "parallel"))]
        let ran_parallel = false;
        if !ran_parallel {
            for (y, ((d, nm), s)) in self
                .depth
                .chunks_mut(w)
                .zip(self.normals.chunks_mut(w))
                .zip(self.samples.chunks_mut(w))
                .enumerate()
            {
                ctx.row(y, d, nm, s);
            }
        }

        let threads_used = if ran_parallel { self.threads } else { 1 };
        let marched = marched_cells(&self.scene, w, h, &self.cfg.scene);

        detect_edges(
            w,
            h,
            &self.depth,
            &self.normals,
            self.cfg.edge,
            &mut self.score,
            &mut self.edges,
        );

        let cells = fb.curr_mut();
        let mut hits = 0;
        for y in 0..h {
            for x in 0..w {
                let i = y * w + x;
                let s = self.samples[i];
                if s.kind != 0 {
                    hits += 1;
                }
                cells[i] = resolve_cell(&s, self.edges[i], x, y);
            }
        }

        self.stats = RenderStats {
            scene: self.scene.stats,
            cells_marched: marched,
            cells_hit: hits,
            threads_used,
        };
    }
}

fn marched_cells(scene: &Scene, w: usize, h: usize, cfg: &SceneConfig) -> usize {
    let (tw, th) = (cfg.tile_w.max(1), cfg.tile_h.max(1));
    let mut total = 0;
    for ty in 0..scene.bins.tiles_y() {
        for tx in 0..scene.bins.tiles_x() {
            if !scene.bins.list(tx, ty).is_empty() || !scene.shell_bins.list(tx, ty).is_empty() {
                total += tw.min(w - tx * tw) * th.min(h - ty * th);
            }
        }
    }
    total
}

fn resolve_cell(s: &Sample, edge: Option<char>, x: usize, y: usize) -> Cell {
    let mut cell = match s.kind {
        0 => Cell::BLANK,
        2 => Cell::new(s.glyph, s.rgb, s.flags),
        _ => {
            let edge = if s.kind == 1 && s.fade == 0 && !s.no_edge {
                edge
            } else {
                None
            };
            let (ch, flags) = match (s.fade, edge) {
                (2, _) => ('.', s.flags),
                (1, _) => (',', s.flags),
                (_, Some(g)) => (g, s.flags | FLAG_BOLD),
                _ => (RAMP[ramp_index(s.luma, bayer(x, y))] as char, s.flags),
            };
            Cell::new(ch, s.rgb, flags)
        }
    };
    if s.ov != '\0' {
        cell = Cell::new(s.ov, s.ov_rgb, FLAG_BOLD);
    }
    cell
}

/// A camera that frames every node of `snap` (centred on their bounding box,
/// distance chosen from the vertical field of view). Handy for tools and tests.
pub fn frame_snapshot(snap: &RenderSnapshot, base: &Camera) -> Camera {
    let n = snap.node_count().min(snap.pos_x.len());
    if n == 0 {
        return *base;
    }
    let mut lo = V3::new(f32::INFINITY, f32::INFINITY, f32::INFINITY);
    let mut hi = V3::new(f32::NEG_INFINITY, f32::NEG_INFINITY, f32::NEG_INFINITY);
    for i in 0..n {
        let r = snap.radius.get(i).copied().unwrap_or(0.0);
        let p = V3::new(snap.pos_x[i], snap.pos_y[i], snap.pos_z[i]);
        lo = V3::new(lo.x.min(p.x - r), lo.y.min(p.y - r), lo.z.min(p.z - r));
        hi = V3::new(hi.x.max(p.x + r), hi.y.max(p.y + r), hi.z.max(p.z + r));
    }
    let radius = ((hi - lo).len() * 0.5).max(0.5);
    let mut cam = *base;
    cam.target = (lo + hi) * 0.5;
    cam.distance = radius / (cam.fov_y_deg.to_radians() * 0.5).sin().max(0.1) * 1.05;
    cam
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn thread_parsing() {
        assert_eq!(parse_threads(Some("2")), Some(2));
        assert_eq!(parse_threads(Some(" 3 ")), Some(3));
        assert_eq!(parse_threads(Some("0")), Some(1));
        assert_eq!(parse_threads(Some("many")), None);
        assert_eq!(parse_threads(None), None);
        assert_eq!(resolve_threads(Some(2)), 2);
        assert!(resolve_threads(None) >= 1);
    }

    #[test]
    fn empty_snapshot_renders_blank() {
        let mut r = Renderer::new(RenderConfig::default());
        let mut fb = FrameBuffer::new(20, 8);
        r.render(
            &RenderSnapshot::empty(0, 0.0),
            &Camera::default(),
            Layer::All,
            &mut fb,
        );
        assert!(fb.curr().iter().all(|c| *c == Cell::BLANK));
        assert_eq!(r.stats().cells_marched, 0);
    }
}
