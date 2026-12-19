//! Glue between the interactive state and `aive-ascii`: the orbit view, point
//! projection for picking, the selection/focus overlay and the status/help
//! chrome. The renderer and ANSI diff writer are `aive_ascii`'s own.

use crate::profile::ColorDepth;
use aive_ascii::camera::Camera;
use aive_ascii::frame::{Cell, FrameBuffer, FLAG_DIM, FLAG_SELECTED};
use aive_ascii::math::V3;
use aive_ascii::{frame_snapshot, ColorMode, Layer};
use aive_core::RenderSnapshot;

/// Orbit and layer state owned by the app.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct View {
    /// Orbit angle around the vertical axis.
    pub yaw: f32,
    /// Orbit elevation.
    pub pitch: f32,
    /// Zoom factor (larger is closer).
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
    /// Keys 1-4 map to `All`, `Filaments`, `Waves`, `Culling`.
    pub fn layer(&self) -> Layer {
        match self.isolated {
            Some(2) => Layer::Filaments,
            Some(3) => Layer::Waves,
            Some(4) => Layer::Culling,
            _ => Layer::All,
        }
    }

    /// The camera for `snap`: framed on the swarm, then orbited and zoomed.
    pub fn camera(&self, snap: &RenderSnapshot) -> Camera {
        let base = Camera {
            yaw: self.yaw,
            pitch: self.pitch,
            ..Camera::default()
        };
        let mut cam = frame_snapshot(snap, &base);
        cam.distance = (cam.distance / self.zoom.max(0.05)).clamp(0.5, 500.0);
        cam
    }
}

/// A node projected onto the cell grid.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Projected {
    /// Fractional column.
    pub col: f32,
    /// Fractional row.
    pub row: f32,
    /// Distance along the view axis.
    pub depth: f32,
}

/// Projects every node with the same camera the renderer uses.
pub fn project(
    snap: &RenderSnapshot,
    view: &View,
    w: u16,
    h: u16,
    aspect: f32,
) -> Vec<Option<Projected>> {
    let fr = view
        .camera(snap)
        .frame(usize::from(w), usize::from(h), aspect);
    (0..snap.node_count())
        .map(|i| {
            fr.project(V3::new(snap.pos_x[i], snap.pos_y[i], snap.pos_z[i]))
                .map(|(col, row, depth)| Projected { col, row, depth })
        })
        .collect()
}

/// Maps the detected depth to the writer's mode (16-colour terminals get the
/// 256 cube, which they all approximate).
pub fn color_mode(depth: ColorDepth) -> ColorMode {
    match depth {
        ColorDepth::None => ColorMode::Mono,
        ColorDepth::Ansi16 | ColorDepth::Ansi256 => ColorMode::Ansi256,
        ColorDepth::TrueColor => ColorMode::TrueColor,
    }
}

const WHITE: u32 = 0x00ff_ffff;

fn put(fb: &mut FrameBuffer, c: i32, r: i32, ch: char, rgb: u32, flags: u8) {
    let (w, h) = (fb.width() as i32, fb.height() as i32);
    if c >= 0 && r >= 0 && c < w && r < h {
        fb.curr_mut()[(r * w + c) as usize] = Cell::new(ch, rgb, flags);
    }
}

fn text(fb: &mut FrameBuffer, c: i32, r: i32, s: &str, rgb: u32, flags: u8) {
    for (i, ch) in s.chars().enumerate() {
        put(fb, c + i as i32, r, ch, rgb, flags);
    }
}

/// Marks the tapped node (selected flag, `^` above) and the focused node
/// (`<` `>` beside it).
pub fn draw_markers(
    fb: &mut FrameBuffer,
    snap: &RenderSnapshot,
    view: &View,
    aspect: f32,
    selected: Option<u64>,
    focus: Option<u64>,
) {
    let (w, h) = (fb.width() as u16, fb.height() as u16);
    let pts = project(snap, view, w, h, aspect);
    for (i, p) in pts.iter().enumerate() {
        let Some(p) = p else { continue };
        let (c, r) = (p.col.round() as i32, p.row.round() as i32);
        let id = snap.node_ids[i];
        if Some(id) == focus {
            put(fb, c - 2, r, '<', WHITE, 0);
            put(fb, c + 2, r, '>', WHITE, 0);
        }
        if Some(id) == selected {
            put(fb, c, r - 1, '^', WHITE, FLAG_SELECTED);
        }
    }
}

/// Help overlay lines.
pub const HELP_LINES: &[&str] = &[
    " The Aive ",
    " h j k l / arrows  orbit",
    " + - / scroll      zoom",
    " Tab               focus next (flagged first)",
    " 1 2 3 4           layer: all, filaments, waves, culling",
    " Space             pause sim (orbit continues)",
    " click             select node; drag orbits",
    " ?                 close help",
    " q / Esc / Ctrl-C  quit",
];

/// Draws the help box and the status line over the frame.
pub fn draw_chrome(fb: &mut FrameBuffer, status: &str, help: bool) {
    let (w, h) = (fb.width() as i32, fb.height() as i32);
    if help {
        let bw = HELP_LINES.iter().map(|l| l.len()).max().unwrap_or(0) as i32 + 2;
        let bh = HELP_LINES.len() as i32 + 2;
        let (x0, y0) = ((w - bw).max(0) / 2, (h - bh).max(0) / 2);
        for (i, l) in HELP_LINES.iter().enumerate() {
            let padded = format!("|{l:<width$}|", width = (bw - 2) as usize);
            text(fb, x0, y0 + 1 + i as i32, &padded, WHITE, 0);
        }
        let rule = format!("+{}+", "-".repeat((bw - 2) as usize));
        text(fb, x0, y0, &rule, WHITE, 0);
        text(fb, x0, y0 + bh - 1, &rule, WHITE, 0);
    }
    if h > 0 {
        let mut s: String = status.chars().take(w as usize).collect();
        while (s.len() as i32) < w {
            s.push(' ');
        }
        text(fb, 0, h - 1, &s, 0x0090_9090, FLAG_DIM);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::sim::snapshot_at;
    use aive_ascii::{DiffWriter, RenderConfig, Renderer};

    fn draw(t: u64, view: View) -> FrameBuffer {
        let snap = snapshot_at(1, t);
        let mut fb = FrameBuffer::new(80, 24);
        let mut r = Renderer::new(RenderConfig::default());
        r.render(&snap, &view.camera(&snap), view.layer(), &mut fb);
        fb
    }

    #[test]
    fn renders_something_for_a_busy_tick() {
        let t = draw(100, View::default()).plain_text(true);
        assert!(t.trim().len() > 20, "frame is not blank:\n{t}");
    }

    #[test]
    fn layers_map_to_keys() {
        let v = |n| View {
            isolated: n,
            ..View::default()
        };
        assert_eq!(v(None).layer(), Layer::All);
        assert_eq!(v(Some(1)).layer(), Layer::All);
        assert_eq!(v(Some(2)).layer(), Layer::Filaments);
        assert_eq!(v(Some(3)).layer(), Layer::Waves);
        assert_eq!(v(Some(4)).layer(), Layer::Culling);
    }

    #[test]
    fn zoom_and_orbit_change_the_camera() {
        let snap = snapshot_at(1, 100);
        let a = View::default().camera(&snap);
        let z = View {
            zoom: 2.0,
            ..View::default()
        }
        .camera(&snap);
        assert!(z.distance < a.distance);
        let o = View {
            yaw: 0.5,
            ..View::default()
        }
        .camera(&snap);
        assert_ne!(o.yaw, a.yaw);
    }

    #[test]
    fn colour_depth_selects_mode() {
        assert_eq!(color_mode(ColorDepth::None), ColorMode::Mono);
        assert_eq!(color_mode(ColorDepth::Ansi16), ColorMode::Ansi256);
        assert_eq!(color_mode(ColorDepth::TrueColor), ColorMode::TrueColor);
        let mut fb = draw(100, View::default());
        let mut w = DiffWriter::new();
        let mono = w.encode(&mut fb, ColorMode::Mono).to_vec();
        assert!(!String::from_utf8_lossy(&mono).contains("38;"));
    }

    #[test]
    fn chrome_draws_status_and_help() {
        let mut fb = FrameBuffer::new(60, 20);
        draw_chrome(&mut fb, "STATUS", true);
        let t = fb.plain_text(true);
        assert!(t.lines().last().unwrap().starts_with("STATUS"));
        assert!(t.contains("orbit") && t.contains("quit"));
    }

    #[test]
    fn markers_flag_the_selected_node() {
        let snap = snapshot_at(1, 100);
        let mut fb = FrameBuffer::new(80, 24);
        let v = View::default();
        draw_markers(&mut fb, &snap, &v, 2.0, Some(snap.node_ids[0]), None);
        assert!(fb.curr().iter().any(|c| c.ch == '^'));
    }
}
