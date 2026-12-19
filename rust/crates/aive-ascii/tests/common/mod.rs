//! Shared test helpers: scene builders, a tiny terminal emulator and golden files.
#![allow(dead_code, unreachable_pub)]

use aive_ascii::{Camera, Cell, ColorMode, FrameBuffer, Layer, RenderConfig, Renderer};
use aive_core::{DetRng, RenderSnapshot};
use std::path::PathBuf;

/// Builds snapshots node by node.
#[derive(Default)]
pub struct SceneBuilder {
    snap: RenderSnapshot,
}

impl SceneBuilder {
    pub fn new() -> Self {
        Self::default()
    }

    #[allow(clippy::too_many_arguments)]
    pub fn node_full(
        &mut self,
        p: [f32; 3],
        r: f32,
        tag: u8,
        trust: f32,
        act: f32,
        ero: f32,
    ) -> u32 {
        let s = &mut self.snap;
        let i = s.node_ids.len() as u32;
        s.node_ids.push((1u64 << 32) | u64::from(i));
        s.pos_x.push(p[0]);
        s.pos_y.push(p[1]);
        s.pos_z.push(p[2]);
        s.radius.push(r);
        s.trust.push(trust);
        s.activity.push(act);
        s.lifecycle.push(tag);
        s.cull_erosion.push(ero);
        i
    }

    /// An active node.
    pub fn node(&mut self, p: [f32; 3], r: f32) -> u32 {
        self.node_full(p, r, 1, 0.8, 0.8, 0.0)
    }

    pub fn edge(&mut self, a: u32, b: u32, flux: f32) {
        let s = &mut self.snap;
        s.edge_from.push(a);
        s.edge_to.push(b);
        s.edge_flux.push(flux);
        s.edge_age.push(1.0);
    }

    pub fn pulse(&mut self, o: [f32; 3], radius: f32, intensity: f32) {
        let s = &mut self.snap;
        s.pulse_origin.push(o);
        s.pulse_radius.push(radius);
        s.pulse_intensity.push(intensity);
    }

    pub fn time(mut self, t: f32) -> Self {
        self.snap.sim_time_sec = t;
        self
    }

    pub fn build(self) -> RenderSnapshot {
        self.snap.validate().expect("valid snapshot");
        self.snap
    }
}

/// Deterministic random swarm.
pub fn random_scene(seed: u64, nodes: usize, edges: usize, pulses: usize) -> RenderSnapshot {
    let mut rng = DetRng::new(seed);
    let mut b = SceneBuilder::new();
    for _ in 0..nodes {
        let p = [
            rng.unit_f32() * 10.0 - 5.0,
            rng.unit_f32() * 6.0 - 3.0,
            rng.unit_f32() * 6.0 - 3.0,
        ];
        let tag = (rng.next_u64() % 7) as u8; // 0..=6, never pruned
        let ero = if tag == 6 { rng.unit_f32() * 0.8 } else { 0.0 };
        b.node_full(
            p,
            0.25 + rng.unit_f32() * 0.5,
            tag,
            rng.unit_f32(),
            rng.unit_f32(),
            ero,
        );
    }
    for _ in 0..edges {
        let a = (rng.next_u64() % nodes as u64) as u32;
        let c = (rng.next_u64() % nodes as u64) as u32;
        if a != c {
            b.edge(a, c, rng.unit_f32());
        }
    }
    for _ in 0..pulses {
        b.pulse(
            [rng.unit_f32() * 6.0 - 3.0, rng.unit_f32() * 4.0 - 2.0, 0.0],
            0.8 + rng.unit_f32() * 2.5,
            0.4 + rng.unit_f32() * 0.6,
        );
    }
    b.time(1.25).build()
}

/// Renders one frame to trimmed plain text with a fresh single-threaded renderer.
pub fn render_text(
    snap: &RenderSnapshot,
    cam: &Camera,
    layer: Layer,
    w: usize,
    h: usize,
    aspect: f32,
) -> String {
    let mut r = Renderer::new(RenderConfig {
        threads: Some(1),
        ..RenderConfig::default().with_cell_aspect(aspect)
    });
    let mut fb = FrameBuffer::new(w, h);
    r.render(snap, cam, layer, &mut fb);
    fb.plain_text(true)
}

/// Compares `actual` with `tests/golden/<name>`; `AIVE_UPDATE_GOLDEN=1` rewrites it.
pub fn assert_golden(name: &str, actual: &str) {
    let path: PathBuf = [env!("CARGO_MANIFEST_DIR"), "tests", "golden", name]
        .iter()
        .collect();
    let norm = |s: &str| s.replace("\r\n", "\n").trim_end_matches('\n').to_string();
    if std::env::var_os("AIVE_UPDATE_GOLDEN").is_some() {
        std::fs::write(&path, format!("{}\n", norm(actual))).expect("write golden");
        return;
    }
    let expected = std::fs::read_to_string(&path).unwrap_or_else(|_| {
        panic!(
            "missing golden {name}; regenerate with AIVE_UPDATE_GOLDEN=1 cargo test -p aive-ascii"
        )
    });
    assert_eq!(
        norm(&expected),
        norm(actual),
        "golden {name} differs (AIVE_UPDATE_GOLDEN=1 to regenerate)\n--- actual ---\n{actual}"
    );
}

/// A minimal terminal model: cursor jumps, SGR (reset, bold, dim, reverse,
/// 38;2 and 38;5 foregrounds), erase-screen and printable ASCII.
pub struct MiniTerm {
    pub w: usize,
    pub h: usize,
    pub ch: Vec<char>,
    pub fg: Vec<Option<u32>>,
    pub flags: Vec<u8>,
    row: usize,
    col: usize,
    pen_fg: Option<u32>,
    pen_flags: u8,
    pub sgr_count: usize,
    pub jump_count: usize,
}

impl MiniTerm {
    pub fn new(w: usize, h: usize) -> Self {
        Self {
            w,
            h,
            ch: vec![' '; w * h],
            fg: vec![None; w * h],
            flags: vec![0; w * h],
            row: 0,
            col: 0,
            pen_fg: None,
            pen_flags: 0,
            sgr_count: 0,
            jump_count: 0,
        }
    }

    pub fn feed(&mut self, bytes: &[u8]) {
        let mut i = 0;
        while i < bytes.len() {
            let b = bytes[i];
            if b == 0x1b {
                assert_eq!(
                    bytes.get(i + 1),
                    Some(&b'['),
                    "only CSI sequences are expected"
                );
                let mut j = i + 2;
                while !(0x40..=0x7e).contains(&bytes[j]) {
                    j += 1;
                }
                let params = std::str::from_utf8(&bytes[i + 2..j]).unwrap();
                self.csi(params, bytes[j]);
                i = j + 1;
            } else {
                assert!((0x20..0x7f).contains(&b), "unexpected control byte {b:#x}");
                assert!(
                    self.row < self.h && self.col < self.w,
                    "write past the edge at ({},{})",
                    self.row,
                    self.col
                );
                let k = self.row * self.w + self.col;
                self.ch[k] = b as char;
                self.fg[k] = self.pen_fg;
                self.flags[k] = self.pen_flags;
                self.col += 1;
                i += 1;
            }
        }
    }

    fn csi(&mut self, params: &str, fin: u8) {
        let nums: Vec<usize> = params
            .split(';')
            .map(|p| if p.is_empty() { 0 } else { p.parse().unwrap() })
            .collect();
        match fin {
            b'H' => {
                self.row = nums.first().copied().unwrap_or(1).max(1) - 1;
                self.col = nums.get(1).copied().unwrap_or(1).max(1) - 1;
                self.jump_count += 1;
            }
            b'J' => {
                self.ch.fill(' ');
                self.fg.fill(None);
                self.flags.fill(0);
            }
            b'm' => {
                self.sgr_count += 1;
                let mut k = 0;
                while k < nums.len() {
                    match nums[k] {
                        0 => {
                            self.pen_fg = None;
                            self.pen_flags = 0;
                        }
                        1 => self.pen_flags |= aive_ascii::FLAG_BOLD,
                        2 => self.pen_flags |= aive_ascii::FLAG_DIM,
                        7 => self.pen_flags |= aive_ascii::FLAG_SELECTED,
                        38 if nums.get(k + 1) == Some(&2) => {
                            self.pen_fg = Some(
                                ((nums[k + 2] as u32) << 16)
                                    | ((nums[k + 3] as u32) << 8)
                                    | nums[k + 4] as u32,
                            );
                            k += 4;
                        }
                        38 if nums.get(k + 1) == Some(&5) => {
                            self.pen_fg = Some(nums[k + 2] as u32);
                            k += 2;
                        }
                        other => panic!("unexpected SGR {other}"),
                    }
                    k += 1;
                }
            }
            other => panic!("unexpected CSI final {}", other as char),
        }
    }

    /// Asserts the emulated screen shows exactly `cells` under `mode`.
    pub fn assert_matches(&self, cells: &[Cell], mode: ColorMode) {
        assert_eq!(cells.len(), self.w * self.h);
        for (k, c) in cells.iter().enumerate() {
            let (x, y) = (k % self.w, k / self.w);
            assert_eq!(self.ch[k], c.ch, "glyph at ({x},{y})");
            if c.ch == ' ' || mode == ColorMode::Mono {
                continue;
            }
            let want = match mode {
                ColorMode::TrueColor => c.fg_rgb,
                _ => u32::from(aive_ascii::rgb_to_ansi256(c.fg_rgb)),
            };
            assert_eq!(self.fg[k], Some(want), "colour at ({x},{y}) {:?}", c);
            assert_eq!(self.flags[k], c.flags, "flags at ({x},{y})");
        }
    }
}
