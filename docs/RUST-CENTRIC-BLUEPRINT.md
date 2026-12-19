
Conceptual Architecture Blueprint: Rust Core & 3D ASCII CLI Engine for HereLiesAz/aive

This blueprint defines a Rust-first architecture for HereLiesAz/aive with no C++ in the core stack. It centers on two goals: giving the CLI client (aive-cli) a fast, zero-allocation 3D ASCII signed distance field (SDF) renderer, and shifting simulation truth, swarm orchestration, and reliability-critical state machines out of Kotlin into a single Rust workspace while keeping thin Kotlin shells where Android and JVM desktop APIs require them.

1. Strategic Architecture: Flipping the Dependency Direction

Today, aive groups cross-platform logic in shared alongside platform targets (cliApp, androidApp, desktopApp, webApp), native, mcpBridge, and relay. The highest reliability and speed gains come from inverting ownership: Rust owns state, invariants, scheduling, and terminal rendering; Kotlin owns only platform lifecycle and UI composition.

Where Rust Delivers Measurable Gains vs. Where It Does Not


Subsystem	Owner	Primary Gain	Why
Swarm graph, trust scoring & culling
	Rust (aive-core)	Reliability & deterministic replay	Generational arena IDs eliminate dangling edge references; exhaustive enum state machines prevent silent lifecycle drift.
3D ASCII SDF renderer & terminal I/O
	Rust (aive-ascii, aive-cli)	Speed, startup & frame pacing	Native binary startup (no JVM warm-up), contiguous cache-friendly arrays, zero GC pauses, and row-parallel rendering.
MCP bridge, tool subprocesses & relay
	Rust (aive-runtime)	Lower idle RAM & clean cancellation	Structured tokio task cancellation and strict serde schema validation avoid leaked child processes and loose maps.
LLM token streaming
	Rust (aive-runtime)	Lower per-stream memory	Time-to-first-token is network- and model-bound, not CPU-bound; Rust mainly trims heap churn across many concurrent SSE streams.
Android & Desktop UI chrome
	Thin Kotlin (androidApp, desktopApp)	Platform reliability	Native Android lifecycle, permissions, accessibility, and Compose rendering stay intact without cross-platform GUI friction.


2. Cargo Workspace & Crate Boundaries

Place a single Cargo workspace at rust/ (replacing any C++ build targets inside native/) and forbid unsafe code in every domain and rendering crate.
text
rust/
├── Cargo.toml
├── crates/
│   ├── aive-core/       # #![forbid(unsafe_code)] Pure state machine, arena graph, replay log
│   ├── aive-runtime/    # #![forbid(unsafe_code)] Tokio orchestrator, LLM SSE, MCP & subprocess supervision
│   ├── aive-ascii/      # #![forbid(unsafe_code)] Spatial binning, 3D SDF raymarcher, ANSI diff encoder
│   ├── aive-cli/        # #![forbid(unsafe_code)] Native CLI binary, TTY lifecycle, camera & inspection input
│   └── aive-ffi/        # Isolated UniFFI boundary exporting coarse commands + flat snapshots to Kotlin
Use code with caution.

Dependency Rules

1. aive-core has zero async, network, or terminal dependencies. Every simulation step is a pure transition (State, Command | Event, FixedDt) -> (State, Vec<DomainEffect>). You can run thousands of simulated ticks per second in unit tests, fuzz trust/culling rules, and replay recorded runs identically.
2. aive-runtime executes DomainEffect values (spawning an LLM stream, calling an MCP tool, terminating a stalled worker) and feeds typed Event values back into aive-core. No background task mutates graph state directly.
3. aive-ascii depends only on aive-core's read-only RenderSnapshot types. It never touches tokio, HTTP clients, or stdin/stdout, making frame output deterministic and snapshot-testable as plain UTF-8 strings.
4. aive-cli links aive-core, aive-runtime, and aive-ascii directly in-process with zero serialization or FFI overhead.
5. aive-ffi is the only crate allowed to generate boundary glue (via Mozilla's uniffi) for androidApp and desktopApp (and optionally wasm32 bindings later if webApp consumes the same snapshot contract).

3. Core Simulation & Reliability Design (aive-core)

aive's core metaphor—neural and fungal networking paired with hygiene, immunity, and culling of incestuous reasoning or trust mutations—maps directly to strict data invariants.

Generational Arena Storage

Avoid pointer-heavy graphs and Arc<Mutex<Node>> webs. Store nodes and filaments in flat generational arenas:
rust
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct NodeId {
    pub index: u32,
    pub generation: u32,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum NodeLifecycle {
    Spawning,
    Active,
    Flagged { reason: HygieneFlag },
    Culling { progress: u8 }, // 0..=255 erosion ramp
    Pruned,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum HygieneFlag {
    CircularReasoning,
    TrustDrift,
    StalledExecution,
    PolicyViolation,
}
Use code with caution.
• No stale edge bugs: When a node reaches Pruned and its slot is later reused, generation increments. Any filament, immune event, or UI selection holding the old NodeId fails lookup cleanly instead of attaching to an unrelated agent.
• Explicit lifecycle transitions: Gate every state change through a single transition(current, trigger) -> Result<NodeLifecycle, InvalidTransition> function. A Pruned node can never silently return to Active from a late async callback; late tokens carrying an old generation are dropped and logged.
• Bounded event ring buffer: Record every command, hygiene flag, and transition in a fixed-capacity append-only log so any run can be inspected or replayed offline without unbounded memory growth.

Double-Buffered RenderSnapshot Contract

Both aive-cli and Kotlin (aive-ffi) consume the exact same immutable, Structure-of-Arrays (SoA) frame snapshot published at the end of each simulation tick (for example, 10–20 Hz simulation ticks interpolated smoothly at 30–60 FPS in the renderer):
rust
pub struct RenderSnapshot {
    pub tick: u64,
    pub sim_time_sec: f32,

    // Node SoA buffers (all share length == node_count)
    pub node_ids: Vec<u64>,       // packed (generation << 32) | index for picking
    pub pos_x: Vec<f32>,
    pub pos_y: Vec<f32>,
    pub pos_z: Vec<f32>,
    pub radius: Vec<f32>,
    pub trust: Vec<f32>,          // 0.0..=1.0
    pub activity: Vec<f32>,       // 0.0..=1.0
    pub lifecycle: Vec<u8>,       // packed NodeLifecycle tag
    pub cull_erosion: Vec<f32>,   // 0.0 (intact) .. 1.0 (dissolved)

    // Filament / synapse SoA buffers (all share length == edge_count)
    pub edge_from: Vec<u32>,      // dense index into current snapshot's node arrays
    pub edge_to: Vec<u32>,
    pub edge_flux: Vec<f32>,      // traveling signal strength
    pub edge_age: Vec<f32>,

    // Active hygiene / immune wave events
    pub pulse_origin: Vec<[f32; 3]>,
    pub pulse_radius: Vec<f32>,
    pub pulse_intensity: Vec<f32>,
}
Use code with caution.
• Zero lock contention: aive-core writes into the back snapshot buffer and swaps an atomic slot (arc-swap or triple-buffered index). Renderers read freely without holding locks across frame drawing.
• Single FFI crossing per tick: Across aive-ffi, Kotlin pulls one snapshot object per tick rather than calling getters per node or edge.

4. Deep Dive: The 3D ASCII SDF Shader Engine (aive-ascii)

Static triangle meshes work poorly for an organism that continuously buds, fuses, pulses, and decays. A signed distance field (SDF) raymarcher represents those behaviors directly in math and keeps terminal silhouettes clean at low character resolutions (80x24 up to 200x60).

4.1 Visual Mapping of Swarm State


Swarm Element	SDF Primitive & Operator	Glyph & Shading Rule
Agent / Model Node
	Sphere SDF (length(p - c) - r), combined with polynomial smooth-min (smin, k ≈ 0.18) when budding or handing off work	Dense core ramp ( .,:;i1tfLCG08@) driven by diffuse + Blinn-Phong specular + Fresnel rim light
Neural / Fungal Filament
	Tapered capsule SDF between edge_from and edge_to with traveling sine pulse along segment parameter h ∈ [0, 1]	Directional tangent glyphs (/, \, |, -) selected from projected 2D edge slope so thin strands stay unbroken
Hygiene & Immunity Wave
	Thin expanding spherical shell (abs(length(p - o) - R) - thickness)	High-contrast punctuation (*, +, :) overlaid where the shell intersects nearby nodes or empty field
Culling & Decay
	Subtract cheap 3D trigonometric lattice noise scaled by cull_erosion from node radius	Ordered Bayer 4x4 dithering drops cells cleanly through . and , to ' ' instead of popping out abruptly


4.2 Coarse Tile Binning (Keeping Frame Time Flat)

Evaluating every node and edge inside every raymarch step scales poorly as a swarm grows. Divide the terminal grid into coarse tiles (for example, 8x4 character cells per tile):
1. Project each node's bounding sphere (c, r + smin_pad) and each capsule's bounding sphere into screen-space cell coordinates, accounting for monospace cell aspect ratio (cell_aspect ≈ 2.0, since terminal cells are roughly twice as tall as wide).
2. Append the primitive index to each overlapping tile's fixed-capacity index list (u16 indices inside a reused scratch buffer).
3. During raymarching, each cell only evaluates primitives listed in its tile. If a tile list is empty, skip raymarching completely and write background cells in one pass.
4. Enforce a visual LOD budget before binning (for example, top 96 active/flagged nodes and top 160 highest-flux edges), collapsing older idle nodes into low-density spore clusters so large runs never saturate the viewport into solid @ blocks.

4.3 Shading, Normals & Edge-Aware Glyph Selection

1. March budget: Cap raymarching at 24–32 sphere-tracing steps per occupied cell with hit threshold eps = 0.015 (scaled slightly with distance t so far clusters converge in fewer steps).
2. 4-tap tetrahedron normal: On hit position p, compute the surface normal with 4 SDF evaluations (k = [1,-1,-1], [-1,-1,1], [-1,1,-1], [1,1,1]) instead of 6 central-difference taps—33% fewer field calls per hit.
3. Edge-aware glyph override: After populating depth: Vec<f32> and normal: Vec<[f32; 3]> across the frame, run a fast neighbor comparison (left/right/up/down):
	• If depth jump |dz| exceeds a silhouette threshold or dot(n, n_neighbor) < 0.45, compute the screen-space gradient (gx, gy) of depth and map its angle into |, /, -, or \.
	• Otherwise, sample the luminance ramp using luma = ambient + diffuse + specular + rim, biased with a 4x4 Bayer matrix threshold so mid-tones do not band into flat blocks.
4. Optional row parallelism: Each cell row is independent during marching and shading; chunking rows with rayon keeps high-resolution terminal panes (160x50+) fast without sharing mutable state.

4.4 Dirty-Cell ANSI Diff Writer

Terminal flicker and SSH/mux latency usually come from rewriting unchanged bytes, not from math:
• Maintain curr_cells: Vec<Cell> and prev_cells: Vec<Cell>, where Cell packs ch: char (or u32), fg_rgb: u32 (0x00RRGGBB), and flags: u8 (bold/dim/selected).
• Walk rows left to right, skipping runs that match prev_cells.
• When emitting a dirty run, jump once with \x1b[{row};{col}H (1-indexed), emit \x1b[38;2;{r};{g};{b}m only when fg_rgb differs from the active terminal pen state, and write characters into a single pre-allocated Vec<u8>.
• Flush stdout.lock() once per frame, then swap curr_cells and prev_cells.

5. CLI Experience & Operational Guardrails (aive-cli)

• Windows & POSIX terminal safety: Use crossterm to enable raw mode, enter the alternate screen (EnterAlternateScreen), and hide the cursor. Register both a Drop guard and a panic hook that restore terminal state unconditionally so a crash never leaves the user's shell stuck in raw mode. (On Windows consoles, crossterm enables ENABLE_VIRTUAL_TERMINAL_PROCESSING automatically.)
• Non-TTY & CI degradation: Check std::io::stdout().is_terminal(). When piped or redirected, disable alternate screen, raw mode, and cursor movement; emit structured progress lines or periodic plain-text ASCII frame dumps.
• Color-depth fallback: Support three modes from the exact same curr_cells buffer: TrueColor (24-bit RGB), Ansi256 (nearest 6x6x6 color cube index), and Mono (honoring NO_COLOR, relying solely on luminance ramp + directional edge glyphs).
• Minimal interactive controls:
	• h/j/k/l or arrow keys: orbit camera yaw/pitch
	• + / - or scroll: zoom between macro swarm view and single-cluster inspection
	• Tab: cycle focus across Flagged and Culling nodes first, then active nodes
	• 1–4: isolate layers (all, filaments only, hygiene/immunity waves, culling overlay)
	• Space: pause live simulation clock while continuing to orbit the frozen snapshot

6. Incremental Migration Order (Without Breaking Existing Apps)

1. Stand up rust/ with aive-core (snapshot schema + lifecycle enum) and aive-ascii + aive-cli driven by a synthetic swarm generator. Validate 3D SDF readability, tile binning, ANSI diffing, and TTY/non-TTY modes before touching live orchestration.
2. Move hygiene, trust scoring, and culling rules into aive-core. Port existing edge cases into deterministic replay tests and verify identical decisions across saved swarm transcripts.
3. Move MCP bridge and tool-runner supervision into aive-runtime. Replace long-lived subprocess and stream orchestration in Kotlin/JVM with structured tokio task trees wired into aive-core's command/event loop.
4. Expose aive-ffi via uniffi and switch androidApp and desktopApp to thin snapshot consumers. Keep Compose UI, Android permissions, and desktop windowing in Kotlin while deleting duplicated state-management logic from shared.

---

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



