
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
If you want to turn the next piece of this blueprint into concrete specs, I can draft:
The exact aive-ffi UniFFI interface definition (.udl or proc-macro signatures) for passing flat RenderSnapshot buffers to KotlinThe synthetic swarm generator + deterministic replay format for testing budding, immunity waves, and culling in aive-cliThe 2D screen-space edge-detection and directional glyph table (/, \, |, -) tuned for 2:1 monospace cells
