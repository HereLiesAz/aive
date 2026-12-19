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

---

Running aive-cli smoothly in Termux fits cleanly into this Rust architecture, because a native aarch64-linux-android binary skips JVM startup altogether—the main adjustments are capping thread count for big.LITTLE mobile cores, throttling ANSI bytes over Android's PTY bridge, and avoiding dependencies that assume desktop glibc or /tmp.

1. Mobile CPU & Thermal Budget (rayon on big.LITTLE)

Default rayon thread pools spawn one worker per logical core (often 8 cores on Android, mixing 1–2 prime cores with slower efficiency cores). On small terminal grids (60x20 to 100x32 on a phone screen), waking 8 threads every frame wastes battery and triggers thermal throttling faster than single-threaded marching:
• Single-thread below a cell threshold: Run row marching single-threaded whenever w * h <= 4_800 (which covers almost every portrait and landscape phone pane).
• Cap workers when parallel: Above that threshold, initialize the global pool with num_threads(2) or 3 (or honor AIVE_THREADS) so rendering stays on performance cores without spinning up efficiency cores for tiny slices.
• Adaptive frame pacing: Target 20–30 FPS when TERMUX_VERSION is set in the environment (std::env::var_os("TERMUX_VERSION").is_some()), stepping down to 10 FPS when the camera is idle and no immunity wave or culling animation is active.

2. Terminal Rendering & Touch Ergonomics in Termux

• Keep crossterm pure-Rust (no ncurses C link): Avoid linking native C terminal libraries so builds work natively inside Termux (pkg install rust) as well as cross-compiled aarch64-linux-android targets.
• Batch dirty runs aggressively: Termux renders glyphs via Android's terminal canvas over a PTY pipe. Merging adjacent changed cells into one \x1b[{row};{col}H jump and skipping redundant \x1b[38;2;r;g;bm escapes cuts PTY wakeups significantly. Also read COLORTERM (truecolor / 24bit is supported in modern Termux) and keep Ansi256 / Mono flags handy for tmux or SSH sessions nested inside Termux.
• Handle soft-keyboard resize bursts: Opening or dismissing Android's soft keyboard fires rapid SIGWINCH resize events. Debounce reallocating curr_cells, prev_cells, depth, and tile-bin buffers by ~50 ms (or grow-only capacity with logical w, h) so dragging or toggling the keyboard never stutters.
• Single-hand / tap-friendly controls: Alongside h/j/k/l and arrow keys, enable crossterm::event::EnableMouseCapture so touch-dragging on the Termux screen orbits the camera and tapping selects the nearest node without needing the extra-keys row.

3. Android & Termux Build / Filesystem Guardrails

• Never hardcode /tmp: Android does not provide a writable /tmp directory outside Termux's prefix. Resolve replay logs (.aive-replay.jsonl) and temp files using $TMPDIR first, then $PREFIX/tmp (Termux sets PREFIX=/data/data/com.termux/files/usr), falling back to the current working directory.
• Keep aive-cli decoupled from aive-ffi: Build aive-cli as a pure Rust binary with zero JNI or Android NDK glue—it only needs aive-core, aive-runtime, and aive-ascii. For pure-Rust TLS in aive-runtime (when hitting live LLM endpoints from Termux), use rustls instead of openssl-sys so cargo build --release never fails hunting for Android OpenSSL headers.
• Shared target profile: Compiling with opt-level = 3, lto = "thin", and codegen-units = 1 keeps compile times reasonable inside Termux itself (where full fat LTO can hit memory pressure on 6–8 GB phones) while still auto-vectorizing the flat SoA loops with ARM NEON.

Runtime Profile Defaults (cliApp / aive-cli)


Setting	Desktop TTY Default	Termux Detected (TERMUX_VERSION set)
Render threads
	Auto (up to 4–8)	1 when w * h <= 4_800, cap 2 above
Active / idle FPS cap
	60 / 20	24 / 10
Default cell_aspect
	2.0	2.0 (overridable via --cell-aspect for custom Termux fonts)
Temp / replay dir
	std::env::temp_dir()	$TMPDIR, then $PREFIX/tmp, then .
TLS backend (aive-runtime)
	rustls	rustls (no native OpenSSL dependency)

---

For aive-cli running in Termux, the cleanest loop combines a non-blocking crossterm::event::poll drain, a 50 ms trailing-edge resize debounce over grow-only buffers, and a drag-vs-tap threshold (manhattan_dist >= 2 cells) on left mouse events. That stops Android's soft keyboard animations from thrashing allocations, turns finger drags into smooth camera orbits, and switches cleanly between active (24 FPS) and idle (10 FPS) frame pacing without waking efficiency cores unnecessarily.

Key Event-Loop Mechanics for Termux

• Drain every queued event before rendering: Touch dragging in Termux emits bursts of MouseEventKind::Drag events inside a single frame window. Accumulating all pending deltas in a tight while event::poll(Duration::ZERO)? loop before marching one frame keeps camera rotation responsive without queueing stale frames.
• Distinguish touch taps from drags: Record the press cell (press_col, press_row) on MouseEventKind::Down(MouseButton::Left). Only orbit once |col - press_col| + |row - press_row| >= 2; if Up(MouseButton::Left) arrives within 1 cell, emit a SelectCell { col, row } pick against the active RenderSnapshot instead.
• Account for 2:1 cell aspect in drag sensitivity: Because monospace cells are twice as tall as they are wide, scale horizontal dcol by 0.5 relative to vertical drow so circular finger gestures orbit evenly in yaw and pitch.
• Debounce resize bursts with grow-only capacity: When Event::Resize(cols, rows) fires (such as opening or hiding Android's soft keyboard), store pending_size = Some((cols, rows)) and reset resize_deadline = now + 50 ms. Once settled, update logical (w, h) and only grow backing Vec capacity when w * h > buf.capacity()—never shrinking on keyboard pop-up.
• Guarantee terminal restoration on exit or panic: Enable EnableMouseCapture alongside EnterAlternateScreen and raw mode, and tear both down (DisableMouseCapture, LeaveAlternateScreen, Show, disable_raw_mode) inside a Drop guard plus a panic hook so a crash never dumps raw SGR mouse codes (\x1b[<...M) into the Termux prompt.

Reference Implementation (rust/crates/aive-cli/src/event_loop.rs)

rust
#![forbid(unsafe_code)]

use std::env;
use std::io::{self, Write};
use std::panic;
use std::time::{Duration, Instant};

use crossterm::cursor::{Hide, Show};
use crossterm::event::{
    self, DisableMouseCapture, EnableMouseCapture, Event, KeyCode, KeyEventKind, MouseButton,
    MouseEventKind,
};
use crossterm::execute;
use crossterm::terminal::{
    self, disable_raw_mode, enable_raw_mode, EnterAlternateScreen, LeaveAlternateScreen,
};

#[derive(Clone, Copy, Debug)]
pub struct LoopProfile {
    pub active_interval: Duration,
    pub idle_interval: Duration,
    pub resize_debounce: Duration,
    pub cell_aspect: f32,
}

impl LoopProfile {
    pub fn detect(cell_aspect: f32) -> Self {
        let is_termux = env::var_os("TERMUX_VERSION").is_some();
        if is_termux {
            Self {
                active_interval: Duration::from_nanos(1_000_000_000 / 24),
                idle_interval: Duration::from_millis(100), // 10 FPS idle
                resize_debounce: Duration::from_millis(50),
                cell_aspect,
            }
        } else {
            Self {
                active_interval: Duration::from_nanos(1_000_000_000 / 60),
                idle_interval: Duration::from_millis(50), // 20 FPS idle
                resize_debounce: Duration::from_millis(35),
                cell_aspect,
            }
        }
    }
}

#[derive(Clone, Copy, Debug)]
pub struct CameraOrbit {
    pub yaw: f32,
    pub pitch: f32,
    pub distance: f32,
}

impl CameraOrbit {
    pub fn apply_cell_drag(&mut self, dcol: i32, drow: i32, cell_aspect: f32) {
        let base_sens = 0.045_f32;
        let inv_aspect = 1.0 / cell_aspect.max(0.5);
        self.yaw += (dcol as f32) * base_sens * inv_aspect;
        self.pitch = (self.pitch + (drow as f32) * base_sens).clamp(-1.42, 1.42);
    }
}

#[derive(Clone, Copy, Debug)]
pub enum UiAction {
    SelectCell { col: u16, row: u16 },
    CycleFlaggedNode,
    SetLayerMask(u8),
    TogglePause,
}

#[derive(Default)]
struct PointerState {
    down_origin: Option<(u16, u16)>,
    last_pos: Option<(u16, u16)>,
    dragging: bool,
}

pub struct ResizeDebouncer {
    active: (usize, usize),
    pending: Option<((usize, usize), Instant)>,
    delay: Duration,
}

impl ResizeDebouncer {
    pub fn new(cols: u16, rows: u16, delay: Duration) -> Self {
        Self {
            active: (cols.max(1) as usize, rows.max(1) as usize),
            pending: None,
            delay,
        }
    }

    pub fn record(&mut self, cols: u16, rows: u16, now: Instant) {
        let next = (cols.max(1) as usize, rows.max(1) as usize);
        self.pending = Some((next, now + self.delay));
    }

    /// Returns `Some((w, h))` once the resize burst settles past `delay`.
    pub fn poll_commit(&mut self, now: Instant) -> Option<(usize, usize)> {
        let (target, deadline) = self.pending?;
        if now >= deadline {
            self.pending = None;
            if target != self.active {
                self.active = target;
                return Some(target);
            }
        }
        None
    }

    pub fn active_size(&self) -> (usize, usize) {
        self.active
    }
}

/// Restores raw mode, alternate screen, cursor visibility, and mouse capture unconditionally.
pub struct TerminalGuard;

impl TerminalGuard {
    pub fn enter() -> io::Result<Self> {
        let prev_hook = panic::take_hook();
        panic::set_hook(Box::new(move |info| {
            let _ = restore_terminal();
            prev_hook(info);
        }));

        enable_raw_mode()?;
        let mut stdout = io::stdout();
        execute!(stdout, EnterAlternateScreen, EnableMouseCapture, Hide)?;
        Ok(Self)
    }
}

impl Drop for TerminalGuard {
    fn drop(&mut self) {
        let _ = restore_terminal();
    }
}

fn restore_terminal() -> io::Result<()> {
    let mut stdout = io::stdout();
    execute!(stdout, DisableMouseCapture, Show, LeaveAlternateScreen)?;
    disable_raw_mode()
}

pub fn run_interactive_loop<F>(
    profile: LoopProfile,
    camera: &mut CameraOrbit,
    mut on_frame: F,
) -> io::Result<()>
where
    F: FnMut(usize, usize, bool, CameraOrbit, &[UiAction], &mut dyn Write) -> io::Result<bool>,
{
    let _guard = TerminalGuard::enter()?;
    let (cols, rows) = terminal::size()?;
    let mut resizer = ResizeDebouncer::new(cols, rows, profile.resize_debounce);
    let mut pointer = PointerState::default();
    let mut actions = Vec::with_capacity(8);
    let mut stdout = io::stdout().lock();
    let mut last_input = Instant::now();
    let mut sim_animating = true;

    loop {
        let frame_start = Instant::now();
        actions.clear();

        // Drain all queued keyboard, touch/mouse, and resize events before rendering.
        while event::poll(Duration::ZERO)? {
            match event::read()? {
                Event::Key(key) if key.kind == KeyEventKind::Press => {
                    last_input = frame_start;
                    match key.code {
                        KeyCode::Char('q') | KeyCode::Esc => return Ok(()),
                        KeyCode::Char('h') | KeyCode::Left => {
                            camera.apply_cell_drag(-2, 0, profile.cell_aspect);
                        }
                        KeyCode::Char('l') | KeyCode::Right => {
                            camera.apply_cell_drag(2, 0, profile.cell_aspect);
                        }
                        KeyCode::Char('k') | KeyCode::Up => {
                            camera.apply_cell_drag(0, -1, profile.cell_aspect);
                        }
                        KeyCode::Char('j') | KeyCode::Down => {
                            camera.apply_cell_drag(0, 1, profile.cell_aspect);
                        }
                        KeyCode::Char('+') | KeyCode::Char('=') => {
                            camera.distance = (camera.distance * 0.88).clamp(1.2, 16.0);
                        }
                        KeyCode::Char('-') => {
                            camera.distance = (camera.distance * 1.14).clamp(1.2, 16.0);
                        }
                        KeyCode::Tab => actions.push(UiAction::CycleFlaggedNode),
                        KeyCode::Char(' ') => actions.push(UiAction::TogglePause),
                        KeyCode::Char(c @ '1'..='4') => {
                            actions.push(UiAction::SetLayerMask((c as u8) - b'0'));
                        }
                        _ => {}
                    }
                }
                Event::Mouse(m) => {
                    last_input = frame_start;
                    match m.kind {
                        MouseEventKind::Down(MouseButton::Left) => {
                            pointer.down_origin = Some((m.column, m.row));
                            pointer.last_pos = Some((m.column, m.row));
                            pointer.dragging = false;
                        }
                        MouseEventKind::Drag(MouseButton::Left) => {
                            if let (Some((ox, oy)), Some((lx, ly))) =
                                (pointer.down_origin, pointer.last_pos)
                            {
                                let moved = m.column.abs_diff(ox) + m.row.abs_diff(oy);
                                if moved >= 2 {
                                    pointer.dragging = true;
                                }
                                if pointer.dragging {
                                    let dcol = i32::from(m.column) - i32::from(lx);
                                    let drow = i32::from(m.row) - i32::from(ly);
                                    camera.apply_cell_drag(dcol, drow, profile.cell_aspect);
                                }
                                pointer.last_pos = Some((m.column, m.row));
                            }
                        }
                        MouseEventKind::Up(MouseButton::Left) => {
                            if !pointer.dragging {
                                actions.push(UiAction::SelectCell {
                                    col: m.column,
                                    row: m.row,
                                });
                            }
                            pointer = PointerState::default();
                        }
                        MouseEventKind::ScrollUp => {
                            camera.distance = (camera.distance * 0.90).clamp(1.2, 16.0);
                        }
                        MouseEventKind::ScrollDown => {
                            camera.distance = (camera.distance * 1.11).clamp(1.2, 16.0);
                        }
                        _ => {}
                    }
                }
                Event::Resize(c, r) => {
                    last_input = frame_start;
                    resizer.record(c, r, frame_start);
                }
                _ => {}
            }
        }

        let resized = resizer.poll_commit(frame_start).is_some();
        let (w, h) = resizer.active_size();
        sim_animating = on_frame(w, h, resized, *camera, &actions, &mut stdout)?;

        let recently_active = frame_start.duration_since(last_input) < Duration::from_millis(400);
        let budget = if sim_animating || recently_active {
            profile.active_interval
        } else {
            profile.idle_interval
        };

        if let Some(remaining) = budget.checked_sub(frame_start.elapsed()) {
            // Wake early on incoming touch/key/resize input without busy-spinning.
            let _ = event::poll(remaining)?;
        }
    }
}
Use code with caution.

Grow-Only Scratch Buffer Rule in on_frame

When resized == true, update logical w and h and call ensure_len(buf, w * h, default) (using Vec::resize without shrink_to_fit). Opening the Termux keyboard temporarily shrinks h, and dismissing it restores h with zero heap reallocations.

---




