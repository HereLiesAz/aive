//! The live swarm's per-frame render state as one whole: the beat clocks, the glow of a used memory, the motion phase and the lights, advanced
//! in ONE call per frame ([`LiveState::step`]), never per creature. This is Kotlin's `SpatialHiveField` per-tick state (`advanceBeat`,
//! `advanceSpatialMotion`, `pulseRateHz`, `queenPulseRateHz`, `blueSpores`, `spatialLights`), moved here so the renderer only draws what
//! comes back.
//!
//! What goes in is flat facts the caller already holds: each creature's body with its task's status class, reported progress and
//! context-parse stage, the run's keeper pause and status, the clocks' step in seconds, the motion scale and whether motion is reduced. What
//! comes back is the new motion phase, each beating creature's rate and phase, the rate each sender's pulses leave at, the blue mix of every
//! lit spore and the lights. The clocks stay here between frames.
//!
//! Same rules and float operations as the Kotlin it replaces (`SpatialSignals.kt`, `SpatialHiveMotion.kt`).

use crate::lights::{
    beat_light, blue_mixes, build_lights, BodyIn, BurstIn, Light, LightsIn, PulseIn, SporeIn, UseIn,
};
use std::collections::HashMap;

/// The slowest a working creature's light beats (`PULSE_MIN_HZ`).
pub const PULSE_MIN_HZ: f32 = 0.5;
/// The fastest it may beat, the most a flashing light should do (`PULSE_MAX_HZ`).
pub const PULSE_MAX_HZ: f32 = 3.0;
/// How fast the queen's light beats while she works (`QUEEN_PULSE_HZ`).
pub const QUEEN_PULSE_HZ: f32 = 1.0;
/// One local oscillator clock's period (`SPATIAL_MOTION_PERIOD`).
pub const MOTION_PERIOD: f32 = 64.0;

/// What a task's status says about its light (`TaskRunStatus`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TaskPhase {
    /// Planning, running, verifying or retrying: the creature beats with its progress.
    Working,
    /// Finished: beats at the top rate only while its context is still being parsed.
    Completed,
    /// Not started, ready, failed, cancelled or any other: no beat.
    Idle,
}

/// Where a finished task's context stands in the memory layer (`ContextParse`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Parse {
    /// No episode of its own is banked.
    Unbanked,
    /// An episode of its own is still queued.
    Parsing,
    /// All its episodes are banked and none is queued.
    Parsed,
}

/// One task as the light reads it.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct TaskIn {
    /// Its status class.
    pub phase: TaskPhase,
    /// Its reported progress, if any (a non-finite number counts as none).
    pub progress: Option<f32>,
    /// Its context parse, if the memory has been read.
    pub parse: Option<Parse>,
}

/// One body of the frame, with the task behind it if it has one.
#[derive(Clone, Debug)]
pub struct CreatureIn {
    /// The body the lights are drawn at.
    pub body: BodyIn,
    /// The task whose id is the body's id, if there is one.
    pub task: Option<TaskIn>,
}

/// The run as the queen's light reads it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct RunIn {
    /// The keeper has paused it (`keeperPause != null`).
    pub keeper_paused: bool,
    /// Its status is Created or Running.
    pub live: bool,
}

/// Everything one frame's step is worked out from.
#[derive(Clone, Debug, Default)]
pub struct StepIn {
    /// The renderer's clock, in epoch milliseconds.
    pub now_millis: i64,
    /// Seconds since the last step (already clamped by the caller).
    pub seconds: f32,
    /// Reduced motion: the resting state, no beat and no drift.
    pub reduced: bool,
    /// A copy being edited draws no beat.
    pub editing_copy: bool,
    /// The keeper's motion range scaling every rate.
    pub motion_scale: f32,
    /// The objective is being planned and the swarm made.
    pub setting_up: bool,
    /// The queen's body id.
    pub queen_id: String,
    /// The run, if there is one.
    pub run: Option<RunIn>,
    /// The frame's bodies, in the frame's order.
    pub creatures: Vec<CreatureIn>,
    /// The frame's spores.
    pub spores: Vec<SporeIn>,
    /// The scene's tethers, `(from, to)`.
    pub connections: Vec<(String, String)>,
    /// Uses of stored memory.
    pub uses: Vec<UseIn>,
    /// Deliveries.
    pub pulses: Vec<PulseIn>,
    /// Finished tasks.
    pub bursts: Vec<BurstIn>,
}

/// One frame of the swarm's render state.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct LiveSnapshot {
    /// The motion clock after this step, in `0..2π`.
    pub motion_phase: f32,
    /// Each beating creature's rate, in the frame's order with the queen last.
    pub rates: Vec<(String, f32)>,
    /// Each beating creature's phase after this step, in the same order.
    pub phases: Vec<(String, f32)>,
    /// The rate each sender's pulses leave at.
    pub pulse_rates: Vec<(String, f32)>,
    /// The blue mix of every spore a use has lit, strongest use of each, in the order each was first used.
    pub blue: Vec<(String, f32)>,
    /// The frame's lights, strongest first.
    pub lights: Vec<Light>,
}

/// The clocks the swarm keeps between frames.
#[derive(Clone, Debug, Default)]
pub struct LiveState {
    motion_phase: f32,
    beats: HashMap<String, f32>,
}

/// `pulseRateHz`: how fast a working creature's light beats, rising with its own reported progress; `None` when it is not beating.
pub fn pulse_rate_hz(task: Option<&TaskIn>) -> Option<f32> {
    let task = task?;
    match task.phase {
        TaskPhase::Completed => (task.parse == Some(Parse::Parsing)).then_some(PULSE_MAX_HZ),
        TaskPhase::Idle => None,
        TaskPhase::Working => {
            let progress = task
                .progress
                .filter(|p| p.is_finite())
                .map_or(0.0, |p| p.clamp(0.0, 1.0));
            Some(PULSE_MIN_HZ + (PULSE_MAX_HZ - PULSE_MIN_HZ) * progress)
        }
    }
}

/// `queenPulseRateHz`: whether, and how fast, the queen's light beats.
pub fn queen_pulse_rate_hz(run: Option<RunIn>, setting_up: bool) -> Option<f32> {
    if setting_up {
        return Some(QUEEN_PULSE_HZ);
    }
    let live = run?;
    if live.keeper_paused {
        return None;
    }
    live.live.then_some(QUEEN_PULSE_HZ)
}

/// `advanceBeat`: one integrator per creature drives its own light and the pulses it sends, so they share a rate and a phase. Returns the
/// new phase.
pub fn advance_beat(phase: f32, rate_hz: f32, seconds: f32, reduced: bool) -> f32 {
    if reduced || !rate_hz.is_finite() || rate_hz <= 0.0 || !seconds.is_finite() || seconds <= 0.0 {
        return phase;
    }
    let next = phase + rate_hz * seconds;
    next - next.floor()
}

/// `advanceSpatialMotion`: presentation time, not workflow time; reduced motion keeps the resting geometry (phase 0).
pub fn advance_motion(phase: f32, seconds: f32, reduced: bool) -> f32 {
    if reduced {
        return 0.0;
    }
    if !seconds.is_finite() || seconds <= 0.0 {
        return phase;
    }
    let tau = 2.0 * std::f32::consts::PI;
    (phase + seconds * (tau / MOTION_PERIOD)) % tau
}

/// Kotlin's `Map + Pair`: a key already there keeps its place and takes the new value.
fn put(list: &mut Vec<(String, f32)>, id: &str, value: f32) {
    match list.iter_mut().find(|(k, _)| k == id) {
        Some(slot) => slot.1 = value,
        None => list.push((id.to_owned(), value)),
    }
}

impl LiveState {
    /// A swarm at rest.
    pub fn new() -> Self {
        Self::default()
    }

    /// Advances every clock by `input.seconds` and works out the frame's rates, glow and lights, all at once.
    pub fn step(&mut self, input: &StepIn) -> LiveSnapshot {
        let still = input.reduced || input.editing_copy;
        let mut rates: Vec<(String, f32)> = Vec::new();
        let mut pulse_rates: Vec<(String, f32)> = Vec::new();
        if !still {
            for c in &input.creatures {
                let id = c.body.id.as_str();
                if let Some(r) = pulse_rate_hz(c.task.as_ref()) {
                    put(&mut rates, id, r * input.motion_scale);
                }
                // A sender that has finished still sends at the top rate it reached when its pulses were delivered.
                let sending = pulse_rate_hz(c.task.as_ref()).or_else(|| {
                    c.task
                        .filter(|t| t.phase == TaskPhase::Completed)
                        .map(|_| PULSE_MAX_HZ)
                });
                if let Some(r) = sending {
                    put(&mut pulse_rates, id, r * input.motion_scale);
                }
            }
            if let Some(r) = queen_pulse_rate_hz(input.run, input.setting_up) {
                put(&mut rates, &input.queen_id, r * input.motion_scale);
            }
        }

        self.motion_phase = advance_motion(self.motion_phase, input.seconds, input.reduced);
        let mut phases = Vec::with_capacity(rates.len());
        for (id, rate) in &rates {
            let phase = self.beats.get(id).copied().unwrap_or(0.0);
            let next = advance_beat(phase, *rate, input.seconds, input.reduced);
            self.beats.insert(id.clone(), next);
            phases.push((id.clone(), next));
        }

        let lights_in = LightsIn {
            now_millis: input.now_millis,
            bodies: input.creatures.iter().map(|c| c.body.clone()).collect(),
            spores: input.spores.clone(),
            connections: input.connections.clone(),
            uses: input.uses.clone(),
            pulses: input.pulses.clone(),
            rates: rates.clone(),
            phases: phases.clone(),
            pulse_rates: pulse_rates.clone(),
            bursts: input.bursts.clone(),
        };
        let spore_map: HashMap<&str, &SporeIn> =
            input.spores.iter().map(|s| (s.id.as_str(), s)).collect();
        let blue = blue_mixes(input.now_millis, &input.uses, &spore_map)
            .into_iter()
            .map(|(id, mix)| (id.to_owned(), mix))
            .collect();
        LiveSnapshot {
            motion_phase: self.motion_phase,
            rates,
            phases,
            pulse_rates,
            blue,
            lights: build_lights(&lights_in),
        }
    }

    /// The clocks as they stand: the motion phase and one creature's beat phase.
    pub fn beat_of(&self, id: &str) -> f32 {
        self.beats.get(id).copied().unwrap_or(0.0)
    }
}

/// The light of the queen alone, before there is a run to draw (`EmptyHive`): her beat at a phase, as the shader draws it.
pub fn resting_queen_light(radius: f32, phase: f32) -> Light {
    Light {
        at: [0.0, 0.0, 0.0],
        radius: radius * 3.2,
        color: [1.0, 0.72, 0.35],
        strength: 1.4 * beat_light(phase),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn body(id: &str, x: f32, queen: bool) -> BodyIn {
        BodyIn {
            id: id.into(),
            position: [x, 0.0, 0.0],
            radius: 0.5,
            queen,
            insane: false,
            surface: false,
        }
    }

    fn working(progress: Option<f32>) -> Option<TaskIn> {
        Some(TaskIn {
            phase: TaskPhase::Working,
            progress,
            parse: None,
        })
    }

    fn input() -> StepIn {
        StepIn {
            now_millis: 0,
            seconds: 0.1,
            motion_scale: 1.0,
            queen_id: "queen".into(),
            creatures: vec![
                CreatureIn {
                    body: body("a", 0.0, false),
                    task: working(Some(1.0)),
                },
                CreatureIn {
                    body: body("queen", 1.0, true),
                    task: None,
                },
            ],
            ..StepIn::default()
        }
    }

    #[test]
    fn a_working_task_beats_with_its_progress_and_never_faster_than_the_top_rate() {
        assert_eq!(pulse_rate_hz(working(None).as_ref()), Some(PULSE_MIN_HZ));
        assert_eq!(
            pulse_rate_hz(working(Some(f32::NAN)).as_ref()),
            Some(PULSE_MIN_HZ)
        );
        assert_eq!(
            pulse_rate_hz(working(Some(9.0)).as_ref()),
            Some(PULSE_MAX_HZ)
        );
        assert_eq!(pulse_rate_hz(working(Some(0.5)).as_ref()), Some(1.75));
        assert_eq!(pulse_rate_hz(None), None);
        let idle = TaskIn {
            phase: TaskPhase::Idle,
            progress: Some(1.0),
            parse: None,
        };
        assert_eq!(pulse_rate_hz(Some(&idle)), None);
    }

    #[test]
    fn a_finished_task_beats_at_the_top_rate_only_while_its_context_is_parsed() {
        let done = |parse| TaskIn {
            phase: TaskPhase::Completed,
            progress: None,
            parse,
        };
        assert_eq!(
            pulse_rate_hz(Some(&done(Some(Parse::Parsing)))),
            Some(PULSE_MAX_HZ)
        );
        assert_eq!(pulse_rate_hz(Some(&done(Some(Parse::Parsed)))), None);
        assert_eq!(pulse_rate_hz(Some(&done(Some(Parse::Unbanked)))), None);
        assert_eq!(pulse_rate_hz(Some(&done(None))), None);
    }

    #[test]
    fn the_queen_beats_while_setting_up_and_while_a_run_is_live_but_not_when_paused() {
        let live = RunIn {
            keeper_paused: false,
            live: true,
        };
        assert_eq!(queen_pulse_rate_hz(None, true), Some(1.0));
        assert_eq!(queen_pulse_rate_hz(None, false), None);
        assert_eq!(queen_pulse_rate_hz(Some(live), false), Some(1.0));
        let paused = RunIn {
            keeper_paused: true,
            ..live
        };
        assert_eq!(queen_pulse_rate_hz(Some(paused), false), None);
        assert_eq!(queen_pulse_rate_hz(Some(paused), true), Some(1.0));
        let over = RunIn {
            live: false,
            ..live
        };
        assert_eq!(queen_pulse_rate_hz(Some(over), false), None);
    }

    #[test]
    fn a_beat_integrates_its_rate_and_wraps() {
        assert_eq!(advance_beat(0.0, 1.0, 0.25, false), 0.25);
        assert!((advance_beat(0.9, 1.0, 0.25, false) - 0.15).abs() < 1e-6);
        assert_eq!(advance_beat(0.3, 1.0, 0.25, true), 0.3);
        assert_eq!(advance_beat(0.3, 0.0, 0.25, false), 0.3);
        assert_eq!(advance_beat(0.3, f32::NAN, 0.25, false), 0.3);
        assert_eq!(advance_beat(0.3, 1.0, f32::INFINITY, false), 0.3);
        assert_eq!(advance_beat(0.3, 1.0, -1.0, false), 0.3);
    }

    #[test]
    fn the_motion_clock_rests_when_reduced_ignores_bad_steps_and_wraps_at_a_period() {
        assert_eq!(advance_motion(1.0, 2.0, true), 0.0);
        assert_eq!(advance_motion(1.0, f32::NAN, false), 1.0);
        assert_eq!(advance_motion(1.0, 0.0, false), 1.0);
        assert!((advance_motion(0.5, 64.0, false) - 0.5).abs() < 1e-5);
        let tau = 2.0 * std::f32::consts::PI;
        assert!(advance_motion(tau - 0.001, 1.0, false) < 0.1);
    }

    #[test]
    fn one_step_advances_every_clock_and_lights_the_beating() {
        let mut state = LiveState::new();
        let first = state.step(&input());
        // The creature's rate is 3 Hz, the queen's 1 Hz (setting up is off, no run): only the creature beats.
        assert_eq!(first.rates, vec![("a".to_owned(), 3.0)]);
        assert!((first.phases[0].1 - 0.3).abs() < 1e-6);
        assert!(first.motion_phase > 0.0);
        let second = state.step(&input());
        assert!((second.phases[0].1 - 0.6).abs() < 1e-6);
        assert!((state.beat_of("a") - 0.6).abs() < 1e-6);
        assert!(second.motion_phase > first.motion_phase);
        // At phase 0.6 the light is (1 - 0.6)^3 = 0.064 of 0.5: a light at the creature.
        let light = second.lights.first().unwrap();
        assert_eq!(light.at, [0.0, 0.0, 0.0]);
        assert!((light.strength - 0.5 * 0.064).abs() < 1e-5);
    }

    #[test]
    fn the_queen_joins_the_beats_last_and_a_motion_scale_scales_every_rate() {
        let mut state = LiveState::new();
        let mut frame = input();
        frame.setting_up = true;
        frame.motion_scale = 0.5;
        let got = state.step(&frame);
        assert_eq!(
            got.rates,
            vec![("a".to_owned(), 1.5), ("queen".to_owned(), 0.5)]
        );
    }

    #[test]
    fn reduced_motion_and_a_copy_being_edited_do_not_beat() {
        for (reduced, editing) in [(true, false), (false, true)] {
            let mut state = LiveState::new();
            let mut frame = input();
            frame.reduced = reduced;
            frame.editing_copy = editing;
            frame.setting_up = true;
            let got = state.step(&frame);
            assert!(got.rates.is_empty() && got.phases.is_empty() && got.pulse_rates.is_empty());
            assert!(got.lights.is_empty());
            if reduced {
                assert_eq!(got.motion_phase, 0.0);
            } else {
                assert!(got.motion_phase > 0.0);
            }
        }
    }

    #[test]
    fn a_finished_sender_keeps_sending_at_the_top_rate() {
        let mut state = LiveState::new();
        let mut frame = input();
        frame.creatures[0].task = Some(TaskIn {
            phase: TaskPhase::Completed,
            progress: None,
            parse: Some(Parse::Parsed),
        });
        let got = state.step(&frame);
        assert!(got.rates.is_empty());
        assert_eq!(got.pulse_rates, vec![("a".to_owned(), PULSE_MAX_HZ)]);
    }

    #[test]
    fn only_a_spore_the_frame_holds_flips_blue_and_the_strongest_use_wins() {
        let mut state = LiveState::new();
        let mut frame = input();
        frame.now_millis = 1_300;
        frame.spores = vec![SporeIn {
            id: "node:1".into(),
            position: [0.0, 3.0, 0.0],
            radius: 0.1,
        }];
        let use_at = |spore: &str, at| UseIn {
            spore: spore.into(),
            at_millis: at,
        };
        frame.uses = vec![
            use_at("node:1", 1_000),
            use_at("node:1", 1_200),
            use_at("node:9", 1_000),
        ];
        let got = state.step(&frame);
        assert_eq!(got.blue.len(), 1);
        assert_eq!(got.blue[0].0, "node:1");
        // 300 ms after the first use is in the hold (1.0), 100 ms after the second is still rising.
        assert_eq!(got.blue[0].1, 1.0);
        frame.now_millis = 1_000 + 2_500;
        frame.uses = vec![use_at("node:1", 1_000)];
        assert!(state.step(&frame).blue.is_empty());
    }

    #[test]
    fn the_resting_queen_beats_at_the_origin_and_is_dark_before_the_next_beat() {
        let lit = resting_queen_light(0.42, 0.0);
        assert_eq!(lit.at, [0.0, 0.0, 0.0]);
        assert!((lit.radius - 0.42 * 3.2).abs() < 1e-6);
        assert_eq!(lit.strength, 1.4);
        assert!(resting_queen_light(0.42, 0.5).strength < lit.strength);
    }
}
