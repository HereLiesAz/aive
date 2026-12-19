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
If you want to round out the remaining spec pieces, I can write:
The aive-ffi UniFFI interface definition for exposing flat RenderSnapshot buffers and checkpoint rewind commands to KotlinA headless golden-frame test harness that checks aive-ascii output at 80x24 and 120x36 across key ticks (30, 122, 190)
