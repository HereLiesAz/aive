//! Seeded synthetic generator for the 240-tick `hygiene_cascade` scenario.
//! `aive-cli --scenario` and `cargo test` share this one driver.

use crate::arena::NodeId;
use crate::rng::DetRng;
use crate::sim::{Command, Event, Input};
use std::f32::consts::TAU;

/// Name of the built-in scenario.
pub const HYGIENE_CASCADE: &str = "hygiene_cascade";
/// Length of the scenario in ticks (12 s at 20 Hz).
pub const HYGIENE_CASCADE_TICKS: u64 = 240;

/// One generated input.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum SynthInput {
    /// Create a node.
    SpawnBud {
        /// Parent, if any.
        parent: Option<NodeId>,
        /// Offset from the parent.
        offset: [f32; 3],
    },
    /// Create a filament.
    LinkFilament {
        /// Source.
        from: NodeId,
        /// Destination.
        to: NodeId,
        /// Flux.
        flux: f32,
    },
    /// Lower or raise a node's trust.
    InjectTrustDrift {
        /// Node.
        target: NodeId,
        /// Trust change.
        delta: f32,
    },
    /// Start an immunity wave.
    EmitImmunityWave {
        /// Center.
        origin: [f32; 3],
        /// Final radius.
        max_radius: f32,
    },
    /// Advance culling.
    AdvanceCull {
        /// Node.
        target: NodeId,
        /// Steps of 255.
        step: u8,
    },
}

impl From<SynthInput> for Input {
    fn from(s: SynthInput) -> Self {
        match s {
            SynthInput::SpawnBud { parent, offset } => {
                Input::Command(Command::SpawnBud { parent, offset })
            }
            SynthInput::LinkFilament { from, to, flux } => {
                Input::Command(Command::LinkFilament { from, to, flux })
            }
            SynthInput::InjectTrustDrift { target, delta } => {
                Input::Event(Event::InjectTrustDrift { target, delta })
            }
            SynthInput::EmitImmunityWave { origin, max_radius } => {
                Input::Command(Command::EmitImmunityWave { origin, max_radius })
            }
            SynthInput::AdvanceCull { target, step } => {
                Input::Command(Command::AdvanceCull { target, step })
            }
        }
    }
}

fn id(index: u32) -> NodeId {
    NodeId {
        index,
        generation: 1,
    }
}

/// Generates deterministic per-tick inputs for the 240-tick lifecycle test.
pub fn generate_tick_inputs(tick: u64, rng: &mut DetRng, out: &mut Vec<SynthInput>) {
    out.clear();

    match tick {
        0 => out.push(SynthInput::SpawnBud {
            parent: None,
            offset: [0.0, 0.0, 0.0],
        }),
        10 | 18 | 26 | 34 | 42 | 50 => {
            let k = ((tick - 10) / 8) as f32;
            let theta = k * (TAU / 6.0) + (rng.unit_f32() - 0.5) * 0.12;
            let y = (k - 2.5) * 0.16;
            out.push(SynthInput::SpawnBud {
                parent: Some(id(0)),
                offset: [theta.cos() * 1.15, y, theta.sin() * 1.15],
            });
        }
        62 => {
            // Form an incestuous 3-cycle across nodes 2 -> 3 -> 4 -> 2.
            for (a, b) in [(2, 3), (3, 4), (4, 2)] {
                out.push(SynthInput::LinkFilament {
                    from: id(a),
                    to: id(b),
                    flux: 0.95,
                });
            }
        }
        65..=110 if tick.is_multiple_of(5) => {
            for idx in 2..=4 {
                out.push(SynthInput::InjectTrustDrift {
                    target: id(idx),
                    delta: -0.09,
                });
            }
        }
        116 => out.push(SynthInput::EmitImmunityWave {
            origin: [-0.35, 0.0, 0.45],
            max_radius: 2.4,
        }),
        166..=216 if tick.is_multiple_of(2) => {
            for idx in 2..=4 {
                out.push(SynthInput::AdvanceCull {
                    target: id(idx),
                    step: 11,
                });
            }
        }
        224 => {
            // Re-spawn into a recycled slot (generation 2) and send a stale gen-1 drift.
            out.push(SynthInput::SpawnBud {
                parent: Some(id(0)),
                offset: [-0.8, 0.35, 0.25],
            });
            out.push(SynthInput::InjectTrustDrift {
                target: id(2),
                delta: -0.99, // Must be rejected as stale generation.
            });
        }
        _ => {}
    }
}

/// Convenience: the inputs for `tick` already converted to replay [`Input`]s.
pub fn inputs_for_tick(tick: u64, rng: &mut DetRng, out: &mut Vec<Input>) {
    let mut synth = Vec::new();
    generate_tick_inputs(tick, rng, &mut synth);
    out.clear();
    out.extend(synth.into_iter().map(Input::from));
}
