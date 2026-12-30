
Conceptual Architecture Blueprint: Rust Core & 3D ASCII CLI Engine for HereLiesAz/aive

This blueprint defines a Rust-first architecture for HereLiesAz/aive with no C++ in the core stack. It centers on two goals: giving the CLI client (aive-cli) a fast, zero-allocation 3D ASCII signed distance field (SDF) renderer, and shifting simulation truth, swarm orchestration, and reliability-critical state machines out of Kotlin into a single Rust workspace while keeping thin Kotlin shells where Android and JVM desktop APIs require them.

1. Strategic Architecture: Flipping the Dependency Direction

Today, aive groups cross-platform logic in shared alongside platform targets (cliApp, androidApp, desktopApp), native, mcpBridge, and relay. The highest reliability and speed gains come from inverting ownership: Rust owns state, invariants, scheduling, and terminal rendering; Kotlin owns only platform lifecycle and UI composition.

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
5. aive-ffi is the only crate allowed to generate boundary glue (via Mozilla's uniffi) for androidApp and desktopApp.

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

   **Built so far (workflow kernel, first slice):** `aive_core::workflow::graph` is `WorkflowGraphValidator` (duplicate ids, missing and self dependencies, condition targets, unbound inputs, the approval-ancestor rule, cycles), reached by `validate_workflow_graph` and called by every `WorkflowGraphValidator.validate`; parity against Kotlin is a fixture from a Java transcription (`scripts/gen-jvm-graph-fixture.java`) and `NativeCoreParityTest`. **Finding that shapes the order:** Kotlin's engine is not an event reducer. A `WorkflowRun` is rewritten in place (`WorkflowRunFactory.refreshReadiness`, `WorkflowEngine`) and `WorkflowEvent` is an audit journal chained by `EventChain`, so there is no fold to port. The pure kernels worth porting, in this order, are the graph validator (done), `refreshReadiness`'s settling of blocked tasks (done: `aive_core::workflow::readiness`, `settle_task_readiness`, `scripts/gen-jvm-readiness-fixture.java`), `deriveWorkflowStatus` (done: `aive_core::workflow::status`, `derive_workflow_status`, `scripts/gen-jvm-status-fixture.java`)/`downstreamOf` (done: `aive_core::workflow::downstream`, `tasks_downstream_of`, `scripts/gen-jvm-downstream-fixture.java`)/`cancelledRunView` (done: `aive_core::workflow::cancel`, `cancelled_task_flags`, `scripts/gen-jvm-cancel-fixture.java`)/`retryBackoffMillis` (done: `aive_core::workflow::backoff`, `retry_backoff_millis`, `scripts/gen-jvm-backoff-fixture.java`), then the `EventChain` hash fold for replay verification (done: `aive_core::workflow::chain`, `fold_event_chain`, `scripts/gen-jvm-chain-fixture.java`); the workflow kernel's pure parts are now all in Rust. The process supervisor and MCP host (step 3) wait for a Kotlin caller through `aive-ffi`.

   **Built so far (step 4, three slices):** the third is `build_mycelium_mesh`, the memory network's mesh (the largest part of the world's vertices) built in Rust (`aive_core::mesh`), read back a chunk at a time from native memory. The second is `drawn_memory_indices`, the world's choice of which memory spores and links to draw, one batch each way.

   **First slice:** `aive-ffi` exports Echo advancement and an ABI version through UniFFI, with generated Kotlin bindings, cargo-ndk builds for arm64-v8a and x86_64 and a host library for the desktop JVM; `EchoHistory.advance` calls it. **Built since:** the world's render frame (Kotlin `SpatialHiveScene.renderFrame`, what the 3D world is built from) is worked out in Rust in one crossing per build (`aive_core::frame`, `build_render_frame`), and the live world's light, the part that changes every frame, in one crossing per frame (`aive_core::live`, `NativeLiveSwarm.step`: the beat clocks, the motion phase, the glow of a used memory and the lights; the Kotlin state logic and its oracle are deleted); the frame is the Kotlin world's own frame, not `aive-core`'s terminal `RenderSnapshot`, which Kotlin does not consume. **Built since:** the live swarm's per-tick state as one snapshot (`aive_core::live::LiveSnapshot`, `NativeLiveSwarm.step`; named so because `aive_core::snapshot::RenderSnapshot` is the simulation's frame), and the Kotlin beat, glow and motion logic it superseded is deleted. **Built since:** the readers of the run's records (`aive_core::signals`, `read_run_signals`: memories in use, deliveries, context parses, released notes and bursts in one crossing per change of the run), and the Kotlin readers they superseded are deleted. `androidApp` and `desktopApp` only host the shared `App`, whose hive draws these snapshots; neither holds swarm state of its own. **Not built:** the state logic in `shared` that no Rust has replaced. See [`NATIVE-LIBRARIES.md`](NATIVE-LIBRARIES.md).

---

To test budding, immunity waves, and culling in aive-cli without calling live LLMs, drive aive-core with a seeded fixed-timestep generator (dt = 1/20 s) that emits the exact same Command / Event stream as aive-runtime, paired with an append-only JSON Lines (.aive-replay.jsonl) journal and periodic checkpoint hashes. Because aive-core is pure and deterministic, replaying the log (or rewinding to a checkpoint node to fork a branch, matching your checkpoint-graph design) reproduces identical RenderSnapshot buffers down to the last bit. [1] (https://drive.google.com/file/d/1x3S96RcK0idX71EolDxkhLY7VekkBXF-mwFj9EcvW6M/view?authuser=0)

1. Deterministic Replay Format (.aive-replay.jsonl)

Use newline-delimited JSON with one header record, typed tick records, and periodic state hashes. Line-oriented text diffs cleanly in Git, streams line-by-line without loading whole runs into RAM, and lets you slice or fork a transcript at any tick:
json
{"kind":"header","schema":1,"seed":424242,"dt_ms":50,"scenario":"hygiene_cascade","parent_fork":null}
{"kind":"tick","tick":1,"inputs":[{"SpawnBud":{"parent":{"index":0,"generation":1},"offset":[0.42,-0.18,0.31],"role":"worker"}}],"hash":"9f2c41e0b8a17d03"}
{"kind":"tick","tick":24,"inputs":[{"InjectTrustDrift":{"target":{"index":2,"generation":1},"delta":-0.45,"reason":"CircularReasoning"}}],"hash":"3a71d0c9124e881b"}
{"kind":"checkpoint","tick":40,"hash":"7c0e991a4b2210ff","arena_blob_b64":"..."}
Use code with caution.

Design Rules That Keep Replay Bit-Exact

• Record inputs, never derived state: Only store external Command and Event inputs per tick. Derived values (pos_x, cull_erosion, filament flux, pulse_radius) come solely from stepping aive-core.
• Fixed PRNG (SplitMix64 / ChaCha8): Avoid rand::thread_rng() and HashMap iteration order anywhere inside aive-core or the generator. Iterate arenas in dense slot order (0..slots.len()).
• Canonical float hashing: Hash f32::to_bits() (after normalizing -0.0 to +0.0) across RenderSnapshot arrays using FNV-1a or BLAKE3 at every tick. If a refactor changes culling math or smin clustering, replay immediately flags the exact first tick where the hash diverges.
• Checkpoint rewinding & branching: Embedding periodic serialized arena snapshots every N ticks (such as every 40 ticks / 2 seconds) lets aive-cli scrub backward, rewind to an immutable checkpoint node, and fork a new replay with "parent_fork": {"tick": 40, "hash": "7c0e991a4b2210ff"} to test an alternate hygiene threshold or verifier response without re-running earlier ticks. [1] (https://drive.google.com/file/d/1x3S96RcK0idX71EolDxkhLY7VekkBXF-mwFj9EcvW6M/view?authuser=0)

2. Scripted Scenario Phases for Visual & Logic Testing

A single 240-tick (12 s at 20 Hz) synthetic scenario exercises every primitive in aive-ascii on a predictable timeline so you can visually inspect frames or assert invariants headlessly:

Tick Window	Scenario Phase	Generator Inputs	What to Verify in aive-ascii
0..60
	Budding & fusion	Spawn root node at origin; bud 6 child nodes along a golden-angle spiral with edge_flux ramping 0.0 -> 1.0	Smooth-min (smin) necking pulls cleanly apart into distinct spheres while capsule filaments stay unbroken across /, \, |, -
60..115
	Circular reasoning drift	Link nodes 2, 3, and 4 into a closed 3-cycle with high reciprocal flux and falling trust	Trust score drops across the cycle; aive-core transitions all three from Active to Flagged { reason: CircularReasoning }
115..165
	Immunity wave	Trigger an immune pulse centered on the flagged cluster centroid (pulse_radius expanding 0.1 -> 2.4)	Expanding spherical shell renders *, +, : overlays cleanly without washing out interior node silhouettes
165..220
	Culling & erosion	Advance flagged nodes into Culling { progress: 0..=255 }, then Pruned	3D noise erosion + Bayer 4x4 dithering dissolves nodes smoothly through . and , to ' ' with zero sudden pop-out
220..240
	Slot reuse check	Spawn a fresh node into a recycled arena slot (generation increments from 1 to 2)	Late injected events referencing generation: 1 are ignored cleanly and never attach to the new node


3. Minimal Rust Generator & Replay Harness (#![forbid(unsafe_code)])

Drop this directly into aive-core (behind a synth module or feature flag) so both aive-cli --scenario hygiene_cascade and cargo test share the exact same driver:
rust
use std::f32::consts::TAU;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct NodeId {
    pub index: u32,
    pub generation: u32,
}

#[derive(Clone, Copy, Debug)]
pub enum SynthInput {
    SpawnBud {
        parent: Option<NodeId>,
        offset: [f32; 3],
    },
    LinkFilament {
        from: NodeId,
        to: NodeId,
        flux: f32,
    },
    InjectTrustDrift {
        target: NodeId,
        delta: f32,
    },
    EmitImmunityWave {
        origin: [f32; 3],
        max_radius: f32,
    },
    AdvanceCull {
        target: NodeId,
        step: u8,
    },
}

/// Zero-dependency deterministic PRNG (SplitMix64).
#[derive(Clone, Copy, Debug)]
pub struct DetRng(u64);

impl DetRng {
    pub const fn new(seed: u64) -> Self {
        Self(seed)
    }

    pub fn next_u64(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }

    pub fn unit_f32(&mut self) -> f32 {
        ((self.next_u64() >> 40) as u32) as f32 / ((1u32 << 24) as f32)
    }
}

/// Generates deterministic per-tick inputs for the 240-tick lifecycle test.
pub fn generate_tick_inputs(tick: u64, rng: &mut DetRng, out: &mut Vec<SynthInput>) {
    out.clear();

    match tick {
        0 => {
            out.push(SynthInput::SpawnBud {
                parent: None,
                offset: [0.0, 0.0, 0.0],
            });
        }
        10 | 18 | 26 | 34 | 42 | 50 => {
            let k = ((tick - 10) / 8) as f32;
            let theta = k * (TAU / 6.0) + (rng.unit_f32() - 0.5) * 0.12;
            let y = (k - 2.5) * 0.16;
            out.push(SynthInput::SpawnBud {
                parent: Some(NodeId { index: 0, generation: 1 }),
                offset: [theta.cos() * 1.15, y, theta.sin() * 1.15],
            });
        }
        62 => {
            // Form an incestuous 3-cycle across nodes 2 -> 3 -> 4 -> 2.
            for (a, b) in [(2, 3), (3, 4), (4, 2)] {
                out.push(SynthInput::LinkFilament {
                    from: NodeId { index: a, generation: 1 },
                    to: NodeId { index: b, generation: 1 },
                    flux: 0.95,
                });
            }
        }
        65..=110 if tick % 5 == 0 => {
            for idx in 2..=4 {
                out.push(SynthInput::InjectTrustDrift {
                    target: NodeId { index: idx, generation: 1 },
                    delta: -0.09,
                });
            }
        }
        116 => {
            out.push(SynthInput::EmitImmunityWave {
                origin: [-0.35, 0.0, 0.45],
                max_radius: 2.4,
            });
        }
        166..=216 if tick % 2 == 0 => {
            for idx in 2..=4 {
                out.push(SynthInput::AdvanceCull {
                    target: NodeId { index: idx, generation: 1 },
                    step: 11,
                });
            }
        }
        224 => {
            // Re-spawn into a recycled slot (generation 2) and send a stale gen-1 drift.
            out.push(SynthInput::SpawnBud {
                parent: Some(NodeId { index: 0, generation: 1 }),
                offset: [-0.8, 0.35, 0.25],
            });
            out.push(SynthInput::InjectTrustDrift {
                target: NodeId { index: 2, generation: 1 },
                delta: -0.99, // Must be rejected as stale generation.
            });
        }
        _ => {}
    }
}

/// Canonical FNV-1a hash over float slices with -0.0 normalized to +0.0.
pub fn hash_f32_slice(mut hash: u64, values: &[f32]) -> u64 {
    for &v in values {
        let canonical = if v == 0.0 { 0.0_f32 } else { v };
        for byte in canonical.to_bits().to_le_bytes() {
            hash ^= u64::from(byte);
            hash = hash.wrapping_mul(0x0100_0000_01B3);
        }
    }
    hash
}
Use code with caution.

CLI Flags That Wire This Into aive-cli

• aive-cli --scenario hygiene_cascade --seed 424242 --record run.aive-replay.jsonl: Runs the synthetic swarm live in the terminal while writing the replay log and checkpoint hashes.
• aive-cli --replay run.aive-replay.jsonl --verify --headless: Runs with no TTY or sleep delays, asserting every tick's hash matches and exiting non-zero on the exact divergent tick.
• aive-cli --replay run.aive-replay.jsonl --from-tick 116: Restores the nearest prior checkpoint, fast-forwards deterministically to tick 116, and opens interactive orbit right as the immunity wave fires.

---



