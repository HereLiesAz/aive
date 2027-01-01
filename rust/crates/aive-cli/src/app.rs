//! The interactive state machine. Pure: it is fed [`Input`]s, a clock value
//! in milliseconds and the active snapshot, and never touches a terminal.

use crate::input::{Input, Key, MouseKind};
use crate::render::{project, View};
use crate::sim::{CHECKPOINT_EVERY, TICK_MS};
use aive_core::synth::HYGIENE_CASCADE_TICKS;
use aive_core::RenderSnapshot;

/// Trailing-edge resize debounce.
pub const RESIZE_DEBOUNCE_MS: u64 = 50;
/// Manhattan distance (cells) at which a press becomes a drag.
pub const DRAG_THRESHOLD: u32 = 2;
/// Most sim ticks advanced per call, so a stall cannot cause a burst.
pub const MAX_CATCHUP_TICKS: u64 = 5;
const ORBIT_STEP: f32 = 0.12;
const PICK_RADIUS: f32 = 1.6;

/// Static configuration.
#[derive(Clone, Copy, Debug)]
pub struct AppConfig {
    /// Cell height divided by width.
    pub cell_aspect: f32,
    /// First tick of the scenario: where a forked replay branched.
    pub first_tick: u64,
    /// Last tick of the scenario.
    pub last_tick: u64,
}

impl Default for AppConfig {
    fn default() -> Self {
        Self {
            cell_aspect: 2.0,
            first_tick: 0,
            last_tick: HYGIENE_CASCADE_TICKS,
        }
    }
}

/// The interactive state.
#[derive(Debug)]
pub struct App {
    cfg: AppConfig,
    size: (u16, u16),
    pending_resize: Option<(u16, u16, u64)>,
    buf_cells: usize,
    view: View,
    paused: bool,
    tick: u64,
    acc_ms: u64,
    last_adv: Option<u64>,
    last_input_ms: u64,
    focus: Option<u64>,
    selected: Option<u64>,
    isolated: Option<u8>,
    help: bool,
    quit: bool,
    dirty: bool,
    press: Option<Press>,
}

#[derive(Clone, Copy, Debug)]
struct Press {
    anchor: (u16, u16),
    last: (u16, u16),
    dragging: bool,
}

impl App {
    /// New app at `size`, starting at `tick`.
    pub fn new(cfg: AppConfig, size: (u16, u16), tick: u64) -> Self {
        Self {
            cfg,
            size,
            pending_resize: None,
            buf_cells: usize::from(size.0) * usize::from(size.1),
            view: View::default(),
            paused: false,
            tick,
            acc_ms: 0,
            last_adv: None,
            last_input_ms: 0,
            focus: None,
            selected: None,
            isolated: None,
            help: false,
            quit: false,
            dirty: true,
            press: None,
        }
    }

    /// Applied size.
    pub fn size(&self) -> (u16, u16) {
        self.size
    }
    /// Grow-only cell-buffer capacity.
    #[allow(dead_code)] // kept for the aive-ascii / aive-core swap and tests
    pub fn buffer_cells(&self) -> usize {
        self.buf_cells
    }
    /// Camera and layer state.
    pub fn view(&self) -> &View {
        &self.view
    }
    /// Current tick.
    pub fn tick(&self) -> u64 {
        self.tick
    }
    /// Sim clock paused.
    pub fn paused(&self) -> bool {
        self.paused
    }
    /// Focused node id.
    pub fn focus(&self) -> Option<u64> {
        self.focus
    }
    /// Node chosen by the last tap.
    pub fn selected(&self) -> Option<u64> {
        self.selected
    }
    /// Layer isolation (1-4).
    #[allow(dead_code)] // kept for the aive-ascii / aive-core swap and tests
    pub fn isolated(&self) -> Option<u8> {
        self.isolated
    }
    /// Help overlay visible.
    pub fn help(&self) -> bool {
        self.help
    }
    /// Quit requested.
    pub fn quit(&self) -> bool {
        self.quit
    }
    /// True when something visible changed since the last [`App::take_dirty`].
    pub fn take_dirty(&mut self) -> bool {
        std::mem::take(&mut self.dirty)
    }
    /// No input for `idle_ms`.
    pub fn idle(&self, now_ms: u64, idle_ms: u64) -> bool {
        now_ms.saturating_sub(self.last_input_ms) >= idle_ms
    }
    /// Jumps the sim clock (replay `--from-tick`).
    #[allow(dead_code)] // kept for the aive-ascii / aive-core swap and tests
    pub fn set_tick(&mut self, tick: u64) {
        self.tick = tick.min(self.cfg.last_tick);
        self.dirty = true;
    }

    /// Handles every queued event, in order. Draining everything before
    /// rendering is what keeps a resize or mouse storm from queueing frames.
    pub fn handle_all<I: IntoIterator<Item = Input>>(
        &mut self,
        events: I,
        now_ms: u64,
        snap: &RenderSnapshot,
    ) {
        for ev in events {
            self.handle(ev, now_ms, snap);
        }
    }

    /// Handles one event.
    pub fn handle(&mut self, ev: Input, now_ms: u64, snap: &RenderSnapshot) {
        self.last_input_ms = now_ms;
        match ev {
            Input::Resize(w, h) => {
                self.pending_resize = Some((w, h, now_ms + RESIZE_DEBOUNCE_MS));
            }
            Input::Key(k) => self.key(k, snap),
            Input::Mouse(m) => self.mouse(m, snap),
        }
    }

    /// Time-driven work: applies a settled resize. Returns true if it did.
    pub fn poll_resize(&mut self, now_ms: u64) -> bool {
        match self.pending_resize {
            Some((w, h, due)) if now_ms >= due => {
                self.pending_resize = None;
                self.size = (w, h);
                self.buf_cells = self.buf_cells.max(usize::from(w) * usize::from(h));
                self.dirty = true;
                true
            }
            _ => false,
        }
    }

    /// Time of the pending resize deadline, if any.
    pub fn resize_due(&self) -> Option<u64> {
        self.pending_resize.map(|(_, _, d)| d)
    }

    /// Advances the sim clock by wall time. Returns true if the tick moved.
    pub fn advance(&mut self, now_ms: u64) -> bool {
        let prev = self.last_adv.replace(now_ms);
        if self.paused || self.tick >= self.cfg.last_tick {
            self.acc_ms = 0;
            return false;
        }
        let Some(prev) = prev else { return false };
        self.acc_ms += now_ms.saturating_sub(prev);
        let due = (self.acc_ms / TICK_MS).min(MAX_CATCHUP_TICKS);
        if self.acc_ms / TICK_MS > MAX_CATCHUP_TICKS {
            self.acc_ms = 0; // drop the backlog instead of bursting
        } else {
            self.acc_ms %= TICK_MS;
        }
        if due == 0 {
            return false;
        }
        self.tick = (self.tick + due).min(self.cfg.last_tick);
        self.dirty = true;
        true
    }

    fn scrub(&mut self, tick: u64) {
        self.tick = tick.clamp(self.cfg.first_tick, self.cfg.last_tick);
        self.acc_ms = 0;
    }

    fn key(&mut self, k: Key, snap: &RenderSnapshot) {
        if self.help {
            if matches!(k, Key::Char('?') | Key::Esc | Key::Char('q')) {
                self.help = false;
                self.dirty = true;
            }
            if k != Key::CtrlC {
                return;
            }
        }
        let was_dirty = self.dirty;
        self.dirty = true;
        match k {
            Key::CtrlC | Key::Esc | Key::Char('q') => self.quit = true,
            Key::Char('h') | Key::Left => self.view.yaw -= ORBIT_STEP,
            Key::Char('l') | Key::Right => self.view.yaw += ORBIT_STEP,
            Key::Char('k') | Key::Up => self.view.pitch = (self.view.pitch + ORBIT_STEP).min(1.4),
            Key::Char('j') | Key::Down => {
                self.view.pitch = (self.view.pitch - ORBIT_STEP).max(-1.4)
            }
            Key::Char('+' | '=') => self.zoom(1.1),
            Key::Char('-' | '_') => self.zoom(1.0 / 1.1),
            Key::Tab => self.cycle_focus(snap),
            Key::Char(' ') => self.paused = !self.paused,
            Key::Char('?') => self.help = true,
            // Scrub by checkpoint: back to the one before, on to the next.
            Key::Char('[') => {
                let before = self.tick.saturating_sub(1) / CHECKPOINT_EVERY;
                self.scrub(before * CHECKPOINT_EVERY);
            }
            Key::Char(']') => self.scrub((self.tick / CHECKPOINT_EVERY + 1) * CHECKPOINT_EVERY),
            Key::Char(c @ '1'..='4') => {
                let n = c as u8 - b'0';
                self.isolated = if self.isolated == Some(n) {
                    None
                } else {
                    Some(n)
                };
                self.view.isolated = self.isolated;
            }
            Key::Char(_) | Key::Enter | Key::Backspace => self.dirty = was_dirty,
        }
    }

    fn zoom(&mut self, f: f32) {
        self.view.zoom = (self.view.zoom * f).clamp(0.3, 8.0);
    }

    fn cycle_focus(&mut self, snap: &RenderSnapshot) {
        let order = focus_order(snap);
        if order.is_empty() {
            self.focus = None;
            return;
        }
        let next = self
            .focus
            .and_then(|f| order.iter().position(|id| *id == f))
            .map_or(0, |i| (i + 1) % order.len());
        self.focus = Some(order[next]);
    }

    fn mouse(&mut self, m: MouseKind, snap: &RenderSnapshot) {
        match m {
            MouseKind::ScrollUp => {
                self.zoom(1.1);
                self.dirty = true;
            }
            MouseKind::ScrollDown => {
                self.zoom(1.0 / 1.1);
                self.dirty = true;
            }
            MouseKind::Down(c, r) => {
                self.press = Some(Press {
                    anchor: (c, r),
                    last: (c, r),
                    dragging: false,
                });
            }
            MouseKind::Drag(c, r) => {
                let aspect = self.cfg.cell_aspect;
                if let Some(p) = self.press.as_mut() {
                    let dist =
                        u32::from(c.abs_diff(p.anchor.0)) + u32::from(r.abs_diff(p.anchor.1));
                    if dist >= DRAG_THRESHOLD {
                        p.dragging = true;
                    }
                    if p.dragging {
                        // Cells are `aspect` times taller than wide, so a
                        // horizontal cell is worth 1/aspect of a vertical one.
                        let dx = (f32::from(c) - f32::from(p.last.0)) / aspect;
                        let dy = f32::from(r) - f32::from(p.last.1);
                        self.view.yaw += dx * ORBIT_STEP;
                        self.view.pitch = (self.view.pitch + dy * ORBIT_STEP).clamp(-1.4, 1.4);
                        self.dirty = true;
                    }
                    p.last = (c, r);
                }
            }
            MouseKind::Up(c, r) => {
                if let Some(p) = self.press.take() {
                    if !p.dragging {
                        self.select_cell(c, r, snap);
                    }
                }
            }
        }
    }

    /// SelectCell: picks the nearest node to a cell in the active snapshot.
    pub fn select_cell(&mut self, col: u16, row: u16, snap: &RenderSnapshot) {
        let (w, h) = self.size;
        let mut best: Option<(f32, u64)> = None;
        for (i, p) in project(snap, &self.view, w, h, self.cfg.cell_aspect)
            .iter()
            .enumerate()
        {
            let Some(p) = p else { continue };
            // Compare in isotropic space: horizontal cells count 1/aspect.
            let dx = (p.col - f32::from(col)) / self.cfg.cell_aspect;
            let dy = p.row - f32::from(row);
            let d = (dx * dx + dy * dy).sqrt();
            if d <= PICK_RADIUS && best.is_none_or(|(bd, _)| d < bd) {
                best = Some((d, snap.node_ids[i]));
            }
        }
        self.selected = best.map(|(_, id)| id);
        self.dirty = true;
    }

    /// One-line status.
    pub fn status_line(&self, hash: u64, fps: u32) -> String {
        let mode = if self.tick >= self.cfg.last_tick {
            "END"
        } else if self.paused {
            "PAUSED"
        } else {
            "RUN"
        };
        let focus = self
            .focus
            .map_or_else(|| "-".to_string(), |f| format!("#{}", f & 0xffff_ffff));
        let sel = self
            .selected
            .map_or_else(|| "-".to_string(), |f| format!("#{}", f & 0xffff_ffff));
        let layers = self
            .isolated
            .map_or_else(|| "all".to_string(), |n| format!("only {n}"));
        format!(
            "tick {:>3}/{} | hash {hash:016x} | {fps:>2} fps | {mode} | focus {focus} | sel {sel} | layers {layers}",
            self.tick, self.cfg.last_tick
        )
    }
}

/// Focus order: Flagged and Culling nodes first, then the rest.
pub fn focus_order(snap: &RenderSnapshot) -> Vec<u64> {
    let hot = |l: u8| (2..=6).contains(&l);
    let mut v: Vec<u64> = (0..snap.node_count())
        .filter(|i| hot(snap.lifecycle[*i]))
        .map(|i| snap.node_ids[i])
        .collect();
    v.extend(
        (0..snap.node_count())
            .filter(|i| !hot(snap.lifecycle[*i]) && snap.lifecycle[*i] != 7)
            .map(|i| snap.node_ids[i]),
    );
    v
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::sim::snapshot_at;

    fn snap(t: u64) -> RenderSnapshot {
        snapshot_at(1, t)
    }
    fn app() -> App {
        App::new(AppConfig::default(), (80, 24), 0)
    }
    fn ch(c: char) -> Input {
        Input::Key(Key::Char(c))
    }

    #[test]
    fn resize_burst_collapses_to_one_trailing_apply() {
        let mut a = app();
        let s = snap(0);
        for i in 0..10u16 {
            a.handle(Input::Resize(100 + i, 30), 1000 + u64::from(i) * 4, &s);
            assert!(!a.poll_resize(1000 + u64::from(i) * 4));
        }
        // last event at t=1036, due at 1086
        assert_eq!(a.resize_due(), Some(1086));
        assert!(!a.poll_resize(1085));
        assert!(a.poll_resize(1086));
        assert_eq!(a.size(), (109, 30));
        assert!(!a.poll_resize(2000));
    }

    #[test]
    fn buffers_only_grow() {
        let mut a = app();
        let s = snap(0);
        a.handle(Input::Resize(200, 60), 0, &s);
        a.poll_resize(60);
        assert_eq!(a.buffer_cells(), 12_000);
        a.handle(Input::Resize(20, 10), 100, &s);
        a.poll_resize(200);
        assert_eq!(a.size(), (20, 10));
        assert_eq!(a.buffer_cells(), 12_000);
    }

    #[test]
    fn drag_orbits_and_does_not_pick() {
        let mut a = app();
        let s = snap(100);
        let yaw0 = a.view().yaw;
        a.handle(Input::Mouse(MouseKind::Down(40, 12)), 0, &s);
        a.handle(Input::Mouse(MouseKind::Drag(41, 12)), 1, &s); // dist 1: still a tap
        assert_eq!(a.view().yaw, yaw0);
        a.handle(Input::Mouse(MouseKind::Drag(44, 12)), 2, &s);
        assert!(a.view().yaw > yaw0);
        a.handle(Input::Mouse(MouseKind::Up(44, 12)), 3, &s);
        assert_eq!(a.selected(), None);
    }

    #[test]
    fn horizontal_drag_is_scaled_by_cell_aspect() {
        let s = snap(100);
        let mut a = app();
        a.handle(Input::Mouse(MouseKind::Down(10, 10)), 0, &s);
        a.handle(Input::Mouse(MouseKind::Drag(12, 10)), 1, &s);
        let h = a.view().yaw;
        let mut b = app();
        b.handle(Input::Mouse(MouseKind::Down(10, 10)), 0, &s);
        b.handle(Input::Mouse(MouseKind::Drag(10, 12)), 1, &s);
        let v = b.view().pitch;
        assert!((h - v * 0.5).abs() < 1e-6, "yaw {h} pitch {v}");
    }

    #[test]
    fn tap_selects_the_node_under_the_cell() {
        let mut a = app();
        let s = snap(100);
        let pts = project(&s, a.view(), 80, 24, 2.0);
        let p = pts[3].unwrap();
        let (c, r) = (p.col.round() as u16, p.row.round() as u16);
        a.handle(Input::Mouse(MouseKind::Down(c, r)), 0, &s);
        a.handle(Input::Mouse(MouseKind::Up(c, r)), 1, &s);
        assert_eq!(a.selected(), Some(s.node_ids[3]));
        // Far away taps select nothing.
        a.handle(Input::Mouse(MouseKind::Down(0, 0)), 2, &s);
        a.handle(Input::Mouse(MouseKind::Up(0, 0)), 3, &s);
        assert_eq!(a.selected(), None);
    }

    #[test]
    fn keys_orbit_zoom_layers_pause_quit() {
        let mut a = app();
        let s = snap(100);
        a.handle_all([ch('l'), ch('l'), ch('h')], 0, &s);
        assert!((a.view().yaw - ORBIT_STEP).abs() < 1e-6);
        a.handle_all([ch('+'), ch('+')], 0, &s);
        assert!(a.view().zoom > 1.2);
        a.handle(Input::Mouse(MouseKind::ScrollDown), 0, &s);
        a.handle(ch('2'), 0, &s);
        assert_eq!(a.isolated(), Some(2));
        a.handle(ch('2'), 0, &s);
        assert_eq!(a.isolated(), None);
        a.handle(ch(' '), 0, &s);
        assert!(a.paused());
        assert!(!a.quit());
        a.handle(ch('q'), 0, &s);
        assert!(a.quit());
    }

    #[test]
    fn tab_visits_flagged_first_then_wraps() {
        let mut a = app();
        let s = snap(100); // slots 2,3,4 flagged
        let order = focus_order(&s);
        assert_eq!(order.len(), 7);
        for id in &order[..3] {
            let i = s.node_ids.iter().position(|n| n == id).unwrap();
            assert!((2..=6).contains(&s.lifecycle[i]));
        }
        let mut seen = Vec::new();
        for _ in 0..8 {
            a.handle(Input::Key(Key::Tab), 0, &s);
            seen.push(a.focus().unwrap());
        }
        assert_eq!(&seen[..7], &order[..]);
        assert_eq!(seen[7], order[0]);
    }

    #[test]
    fn pause_freezes_sim_but_orbit_continues() {
        let mut a = app();
        let s = snap(0);
        a.advance(0);
        assert!(a.advance(100));
        assert_eq!(a.tick(), 2);
        a.handle(ch(' '), 100, &s);
        assert!(!a.advance(1000));
        a.handle(ch('l'), 1000, &s);
        assert_eq!(a.tick(), 2);
        assert!(a.view().yaw > 0.0);
        a.handle(ch(' '), 1000, &s);
        assert!(!a.advance(1000)); // acc was cleared; no catch-up burst
        assert!(a.advance(1050));
        assert_eq!(a.tick(), 3);
    }

    #[test]
    fn stalls_do_not_burst() {
        let mut a = app();
        a.advance(0);
        assert!(a.advance(10_000));
        assert_eq!(a.tick(), MAX_CATCHUP_TICKS);
    }

    #[test]
    fn clamps_at_scenario_end() {
        let mut a = App::new(AppConfig::default(), (80, 24), 238);
        a.advance(0);
        a.advance(1000);
        assert_eq!(a.tick(), 240);
        assert!(a.status_line(0, 1).contains("END"));
    }

    #[test]
    fn unbound_key_keeps_a_pending_redraw() {
        let mut a = app();
        let s = snap(0);
        a.take_dirty();
        a.handle(ch('l'), 0, &s);
        a.handle(ch('x'), 0, &s);
        assert!(a.take_dirty(), "x must not cancel l's redraw");
        a.handle(ch('x'), 0, &s);
        assert!(!a.take_dirty(), "x alone changes nothing");
    }

    #[test]
    fn help_overlay_swallows_keys() {
        let mut a = app();
        let s = snap(0);
        a.handle(ch('?'), 0, &s);
        assert!(a.help());
        a.handle(ch('l'), 0, &s);
        assert_eq!(a.view().yaw, 0.0);
        a.handle(ch('?'), 0, &s);
        assert!(!a.help());
        a.handle(Input::Key(Key::CtrlC), 0, &s);
        assert!(a.quit());
    }

    #[test]
    fn golden_status_line() {
        let mut a = App::new(AppConfig::default(), (80, 24), 120);
        let s = snap(120);
        a.handle(Input::Key(Key::Tab), 0, &s);
        a.handle(ch('3'), 0, &s);
        a.handle(ch(' '), 0, &s);
        let line = a.status_line(0x9f2c_41e0_b8a1_7d03, 59);
        assert_eq!(
            line,
            "tick 120/240 | hash 9f2c41e0b8a17d03 | 59 fps | PAUSED | focus #2 | sel - | layers only 3"
        );
    }

    #[test]
    fn brackets_scrub_by_checkpoint() {
        let snap = crate::sim::snapshot_at(1, 0);
        let cfg = AppConfig {
            first_tick: 80,
            ..AppConfig::default()
        };
        let mut app = App::new(cfg, (80, 24), 100);
        let press = |app: &mut App, c| {
            app.handle(Input::Key(Key::Char(c)), 0, &snap);
            app.tick()
        };
        assert_eq!(press(&mut app, ']'), 120);
        assert_eq!(press(&mut app, '['), 80);
        assert_eq!(press(&mut app, '['), 80, "nothing before the fork");
    }
}
