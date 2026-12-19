//! Rendering seam. `aive-ascii` owns the real renderer; until its first PR
//! lands, [`StandInRenderer`] draws a plain projection behind the same
//! [`Renderer`] trait so the loop is testable. Replace it, not the loop.

use crate::profile::ColorDepth;
use aive_core::RenderSnapshot;

/// Camera and layer state.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct View {
    /// Orbit angle around the vertical axis.
    pub yaw: f32,
    /// Orbit elevation.
    pub pitch: f32,
    /// Zoom factor.
    pub zoom: f32,
    /// Isolated layer 1-4, or all layers.
    pub isolated: Option<u8>,
}

impl Default for View {
    fn default() -> Self {
        Self {
            yaw: 0.0,
            pitch: 0.0,
            zoom: 1.0,
            isolated: None,
        }
    }
}

impl View {
    /// Layer 1 nodes, 2 edges, 3 pulses, 4 hygiene (flagged/culling only).
    pub fn layer_on(&self, n: u8) -> bool {
        self.isolated.is_none_or(|i| i == n)
    }
}

/// A node projected onto the cell grid.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Projected {
    /// Fractional column.
    pub col: f32,
    /// Fractional row.
    pub row: f32,
    /// Depth (larger is farther).
    pub depth: f32,
}

fn rotate(view: &View, x: f32, y: f32, z: f32) -> (f32, f32, f32) {
    let (sy, cy) = view.yaw.sin_cos();
    let (sp, cp) = view.pitch.sin_cos();
    let x1 = x * cy + z * sy;
    let z1 = -x * sy + z * cy;
    let y2 = y * cp - z1 * sp;
    let z2 = y * sp + z1 * cp;
    (x1, y2, z2)
}

fn unit(view: &View, h: u16) -> f32 {
    view.zoom * f32::from(h.max(2)) * 0.30
}

/// Projects every node. Cells are `aspect` times taller than wide, so the
/// horizontal axis is stretched by `aspect` to keep spheres round.
pub fn project(
    snap: &RenderSnapshot,
    view: &View,
    w: u16,
    h: u16,
    aspect: f32,
) -> Vec<Option<Projected>> {
    let u = unit(view, h);
    (0..snap.node_count())
        .map(|i| {
            let (x, y, z) = rotate(view, snap.pos_x[i], snap.pos_y[i], snap.pos_z[i]);
            let col = f32::from(w) / 2.0 + x * u * aspect;
            let row = f32::from(h) / 2.0 - y * u;
            (col.is_finite() && row.is_finite()).then_some(Projected { col, row, depth: z })
        })
        .collect()
}

/// Colour class, resolved to escapes by depth.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub enum Tone {
    /// Terminal default.
    #[default]
    Plain,
    /// Healthy.
    Green,
    /// Flagged.
    Yellow,
    /// Culling.
    Red,
    /// Pulse.
    Cyan,
    /// Faint.
    Dim,
}

/// One character cell.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Cell {
    /// Glyph (ASCII).
    pub ch: char,
    /// Colour class.
    pub tone: Tone,
}

const BLANK: Cell = Cell {
    ch: ' ',
    tone: Tone::Plain,
};

/// A frame buffer whose backing storage only ever grows.
#[derive(Clone, Debug, Default)]
pub struct Frame {
    w: u16,
    h: u16,
    cells: Vec<Cell>,
}

impl Frame {
    /// Resizes (clearing) without releasing capacity.
    pub fn resize(&mut self, w: u16, h: u16) {
        self.w = w;
        self.h = h;
        self.cells.clear();
        self.cells.resize(usize::from(w) * usize::from(h), BLANK);
    }
    /// Clears to blanks.
    pub fn clear(&mut self) {
        self.cells.fill(BLANK);
    }
    /// Width.
    pub fn width(&self) -> u16 {
        self.w
    }
    /// Height.
    pub fn height(&self) -> u16 {
        self.h
    }
    /// Backing capacity in cells.
    #[allow(dead_code)] // kept for the aive-ascii / aive-core swap and tests
    pub fn capacity(&self) -> usize {
        self.cells.capacity()
    }
    /// Cell at (col,row).
    pub fn get(&self, c: u16, r: u16) -> Cell {
        if c < self.w && r < self.h {
            self.cells[usize::from(r) * usize::from(self.w) + usize::from(c)]
        } else {
            BLANK
        }
    }
    /// Sets a cell; out-of-range writes are ignored.
    pub fn put(&mut self, c: i32, r: i32, ch: char, tone: Tone) {
        if c >= 0 && r >= 0 && c < i32::from(self.w) && r < i32::from(self.h) {
            self.cells[r as usize * usize::from(self.w) + c as usize] = Cell { ch, tone };
        }
    }
    /// Writes text starting at (col,row).
    pub fn text(&mut self, c: i32, r: i32, s: &str, tone: Tone) {
        for (i, ch) in s.chars().enumerate() {
            self.put(c + i as i32, r, ch, tone);
        }
    }
    /// Plain text dump, trailing blanks trimmed.
    pub fn to_text(&self) -> String {
        let mut out = String::new();
        for r in 0..self.h {
            let line: String = (0..self.w).map(|c| self.get(c, r).ch).collect();
            out.push_str(line.trim_end());
            out.push('\n');
        }
        out
    }
}

/// Everything a renderer may read.
#[derive(Clone, Copy, Debug)]
pub struct Scene<'a> {
    /// Active snapshot.
    pub snap: &'a RenderSnapshot,
    /// Camera and layers.
    pub view: &'a View,
    /// Cell height/width.
    pub aspect: f32,
    /// Tapped node.
    pub selected: Option<u64>,
    /// Focused node.
    pub focus: Option<u64>,
}

/// The renderer seam `aive-ascii` will fill.
pub trait Renderer {
    /// Draws the scene into `frame` (already cleared and sized).
    fn render(&mut self, scene: &Scene<'_>, frame: &mut Frame);
}

/// Minimal projection renderer used until `aive-ascii` lands.
#[derive(Debug, Default)]
pub struct StandInRenderer;

fn hot(l: u8) -> bool {
    (2..=6).contains(&l)
}

fn line(frame: &mut Frame, a: (f32, f32), b: (f32, f32), ch: char, tone: Tone) {
    let (dx, dy) = (b.0 - a.0, b.1 - a.1);
    let steps = dx.abs().max(dy.abs()).ceil().clamp(1.0, 400.0) as i32;
    for s in 0..=steps {
        let t = s as f32 / steps as f32;
        frame.put(
            (a.0 + dx * t).round() as i32,
            (a.1 + dy * t).round() as i32,
            ch,
            tone,
        );
    }
}

impl Renderer for StandInRenderer {
    fn render(&mut self, sc: &Scene<'_>, frame: &mut Frame) {
        let (w, h) = (frame.width(), frame.height());
        let snap = sc.snap;
        let pts = project(snap, sc.view, w, h, sc.aspect);
        let only_hot = sc.view.isolated == Some(4);
        if sc.view.layer_on(2) && !only_hot {
            for e in 0..snap.edge_count() {
                let (a, b) = (snap.edge_from[e] as usize, snap.edge_to[e] as usize);
                if let (Some(Some(pa)), Some(Some(pb))) = (pts.get(a), pts.get(b)) {
                    let ch = if snap.edge_flux[e] > 0.6 { '=' } else { '.' };
                    line(frame, (pa.col, pa.row), (pb.col, pb.row), ch, Tone::Dim);
                }
            }
        }
        if sc.view.layer_on(3) && !only_hot {
            let u = unit(sc.view, h);
            for p in 0..snap.pulse_count() {
                let o = snap.pulse_origin[p];
                let (x, y, _) = rotate(sc.view, o[0], o[1], o[2]);
                let (cx, cy) = (
                    f32::from(w) / 2.0 + x * u * sc.aspect,
                    f32::from(h) / 2.0 - y * u,
                );
                let r = snap.pulse_radius[p] * u;
                for k in 0..64 {
                    let a = k as f32 / 64.0 * std::f32::consts::TAU;
                    frame.put(
                        (cx + a.cos() * r * sc.aspect).round() as i32,
                        (cy + a.sin() * r).round() as i32,
                        if snap.pulse_intensity[p] > 0.5 {
                            '*'
                        } else {
                            ':'
                        },
                        Tone::Cyan,
                    );
                }
            }
        }
        let mut order: Vec<usize> = (0..snap.node_count()).collect();
        order.sort_by(|&a, &b| {
            let da = pts[a].map_or(0.0, |p| p.depth);
            let db = pts[b].map_or(0.0, |p| p.depth);
            db.total_cmp(&da)
        });
        for i in order {
            let Some(p) = pts[i] else { continue };
            let l = snap.lifecycle[i];
            let show = if only_hot {
                hot(l)
            } else {
                sc.view.layer_on(1)
            };
            if !show || l == 7 {
                continue;
            }
            let (ch, tone) = match l {
                0 => ('+', Tone::Green),
                1 => ('O', Tone::Green),
                6 => (
                    if snap.cull_erosion[i] > 0.66 {
                        '.'
                    } else {
                        ','
                    },
                    Tone::Red,
                ),
                _ => ('!', Tone::Yellow),
            };
            let (c, r) = (p.col.round() as i32, p.row.round() as i32);
            frame.put(c, r, ch, tone);
            if Some(snap.node_ids[i]) == sc.focus {
                frame.put(c - 1, r, '<', Tone::Plain);
                frame.put(c + 1, r, '>', Tone::Plain);
            }
            if Some(snap.node_ids[i]) == sc.selected {
                frame.put(c, r - 1, '^', Tone::Plain);
            }
        }
    }
}

/// Help overlay lines.
pub const HELP_LINES: &[&str] = &[
    " The Aive ",
    " h j k l / arrows  orbit",
    " + - / scroll      zoom",
    " Tab               focus next (flagged first)",
    " 1 2 3 4           isolate layer",
    " Space             pause sim (orbit continues)",
    " click             select node; drag orbits",
    " ?                 close help",
    " q / Esc / Ctrl-C  quit",
];

/// Draws the help box and the status line.
pub fn draw_chrome(frame: &mut Frame, status: &str, help: bool) {
    let (w, h) = (i32::from(frame.width()), i32::from(frame.height()));
    if help {
        let bw = HELP_LINES.iter().map(|l| l.len()).max().unwrap_or(0) as i32 + 2;
        let bh = HELP_LINES.len() as i32 + 2;
        let (x0, y0) = ((w - bw).max(0) / 2, (h - bh).max(0) / 2);
        for (i, l) in HELP_LINES.iter().enumerate() {
            let padded = format!("|{l:<width$}|", width = (bw - 2) as usize);
            frame.text(x0, y0 + 1 + i as i32, &padded, Tone::Plain);
        }
        let rule = format!("+{}+", "-".repeat((bw - 2) as usize));
        frame.text(x0, y0, &rule, Tone::Plain);
        frame.text(x0, y0 + bh - 1, &rule, Tone::Plain);
    }
    if h > 0 {
        let mut s: String = status.chars().take(w as usize).collect();
        while (s.len() as i32) < w {
            s.push(' ');
        }
        frame.text(0, h - 1, &s, Tone::Dim);
    }
}

fn sgr(tone: Tone, depth: ColorDepth) -> Option<&'static str> {
    use ColorDepth::*;
    match depth {
        None => Option::None,
        Ansi16 => Some(match tone {
            Tone::Plain => "0",
            Tone::Green => "32",
            Tone::Yellow => "33",
            Tone::Red => "31",
            Tone::Cyan => "36",
            Tone::Dim => "90",
        }),
        Ansi256 => Some(match tone {
            Tone::Plain => "0",
            Tone::Green => "38;5;77",
            Tone::Yellow => "38;5;220",
            Tone::Red => "38;5;203",
            Tone::Cyan => "38;5;80",
            Tone::Dim => "38;5;244",
        }),
        TrueColor => Some(match tone {
            Tone::Plain => "0",
            Tone::Green => "38;2;80;200;120",
            Tone::Yellow => "38;2;240;200;60",
            Tone::Red => "38;2;240;90;80",
            Tone::Cyan => "38;2;70;200;210",
            Tone::Dim => "38;2;130;130;130",
        }),
    }
}

/// Appends the escapes that turn `prev` into `cur`. A size change or
/// `full` clears the screen and repaints everything.
pub fn write_diff(prev: &Frame, cur: &Frame, depth: ColorDepth, full: bool, out: &mut Vec<u8>) {
    let repaint = full || prev.width() != cur.width() || prev.height() != cur.height();
    if repaint {
        out.extend_from_slice(b"\x1b[2J");
    }
    for r in 0..cur.height() {
        let mut c = 0;
        while c < cur.width() {
            let now = cur.get(c, r);
            let changed = if repaint {
                now != BLANK
            } else {
                now != prev.get(c, r)
            };
            if !changed {
                c += 1;
                continue;
            }
            out.extend_from_slice(format!("\x1b[{};{}H", r + 1, c + 1).as_bytes());
            let mut tone = Tone::Plain;
            let mut styled = false;
            while c < cur.width() {
                let n = cur.get(c, r);
                let ch = if repaint {
                    n != BLANK
                } else {
                    n != prev.get(c, r)
                };
                if !ch {
                    break;
                }
                if n.tone != tone {
                    if let Some(code) = sgr(n.tone, depth) {
                        out.extend_from_slice(format!("\x1b[{code}m").as_bytes());
                        styled = n.tone != Tone::Plain;
                    }
                    tone = n.tone;
                }
                let mut buf = [0u8; 4];
                out.extend_from_slice(n.ch.encode_utf8(&mut buf).as_bytes());
                c += 1;
            }
            if styled {
                out.extend_from_slice(b"\x1b[0m");
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::sim::snapshot_at;

    fn scene_frame(t: u64, view: View) -> Frame {
        let snap = snapshot_at(1, t);
        let mut f = Frame::default();
        f.resize(80, 24);
        let sc = Scene {
            snap: &snap,
            view: &view,
            aspect: 2.0,
            selected: None,
            focus: None,
        };
        StandInRenderer.render(&sc, &mut f);
        f
    }

    #[test]
    fn draws_nodes_and_hygiene_glyphs() {
        let t = scene_frame(100, View::default()).to_text();
        assert!(t.contains('O') || t.contains('!'));
        assert!(t.contains('!'), "flagged nodes show as !");
    }

    #[test]
    fn isolating_layers_changes_output() {
        let all = scene_frame(130, View::default()).to_text();
        let v = View {
            isolated: Some(3),
            ..View::default()
        };
        let pulses = scene_frame(130, v).to_text();
        assert!(pulses.contains('*') || pulses.contains(':'));
        assert!(!pulses.contains('O'));
        assert!(all.contains('O'));
        let v4 = View {
            isolated: Some(4),
            ..View::default()
        };
        let hyg = scene_frame(130, v4).to_text();
        assert!(!hyg.contains('O') && hyg.contains('!'));
    }

    #[test]
    fn frame_capacity_never_shrinks() {
        let mut f = Frame::default();
        f.resize(100, 50);
        let cap = f.capacity();
        f.resize(10, 5);
        assert!(f.capacity() >= cap);
        assert_eq!(f.to_text().lines().count(), 5);
    }

    #[test]
    fn diff_writes_only_changes() {
        let mut a = Frame::default();
        a.resize(10, 2);
        let mut b = a.clone();
        b.put(3, 1, 'X', Tone::Plain);
        let mut out = Vec::new();
        write_diff(&a, &b, ColorDepth::None, false, &mut out);
        assert_eq!(String::from_utf8(out).unwrap(), "\x1b[2;4HX");
        let mut same = Vec::new();
        write_diff(&b, &b, ColorDepth::None, false, &mut same);
        assert!(same.is_empty());
    }

    #[test]
    fn colour_depth_selects_escapes() {
        let mut a = Frame::default();
        a.resize(4, 1);
        let mut b = a.clone();
        b.put(0, 0, 'O', Tone::Green);
        let mut none = Vec::new();
        write_diff(&a, &b, ColorDepth::None, false, &mut none);
        assert!(!String::from_utf8(none).unwrap().contains("38"));
        let mut t = Vec::new();
        write_diff(&a, &b, ColorDepth::TrueColor, false, &mut t);
        assert!(String::from_utf8(t).unwrap().contains("38;2;80;200;120"));
        let mut s = Vec::new();
        write_diff(&a, &b, ColorDepth::Ansi16, false, &mut s);
        assert!(String::from_utf8(s).unwrap().contains("\x1b[32m"));
    }

    #[test]
    fn chrome_draws_status_and_help() {
        let mut f = Frame::default();
        f.resize(60, 20);
        draw_chrome(&mut f, "STATUS", true);
        let t = f.to_text();
        assert!(t.lines().last().unwrap().starts_with("STATUS"));
        assert!(t.contains("orbit") && t.contains("quit"));
    }
}
