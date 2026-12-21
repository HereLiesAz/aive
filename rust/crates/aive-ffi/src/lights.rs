//! The live swarm's per-frame render state (`aive_core::live`, Kotlin `SpatialHiveField`'s clocks and `spatialLights`): [`NativeLiveSwarm`]
//! keeps the beat clocks and the motion phase, and ONE call per frame (`step`) takes the frame's bodies with their tasks' facts, spores,
//! tethers, uses, deliveries and bursts and returns the whole [`LiveSnapshotRecord`]: the motion phase, the rates and phases, the blue
//! glow of each used spore and the lights. Never one crossing per creature. Kotlin keeps its own objects; what crosses is ids, positions,
//! radii, times and flat task facts going in. `build_spatial_lights` is the earlier per-frame light alone, kept until Kotlin has switched to the swarm.

use super::PointRecord;
use aive_core::lights;
use aive_core::live;
use std::sync::{Arc, Mutex};

/// One body of the frame (`SpatialRenderBody`). `queen` is `form == "Nucleus"`; `insane` and `surface` are the two marks that glow.
#[derive(Clone, Debug, uniffi::Record)]
pub struct LightBodyRecord {
    /// `id`.
    pub id: String,
    /// `position`.
    pub position: PointRecord,
    /// `radius`.
    pub radius: f32,
    /// The nucleus.
    pub queen: bool,
    /// `SPATIAL_MARK_INSANE in marks`.
    pub insane: bool,
    /// `SPATIAL_MARK_SURFACE in marks`.
    pub surface: bool,
}

/// One memory spore the frame draws.
#[derive(Clone, Debug, uniffi::Record)]
pub struct LightSporeRecord {
    /// `id`.
    pub id: String,
    /// `position`.
    pub position: PointRecord,
    /// `radius`.
    pub radius: f32,
}

/// A tether of the scene (`SpatialConnection`), by the two bodies' ids.
#[derive(Clone, Debug, uniffi::Record)]
pub struct LightLinkRecord {
    /// `from`.
    pub from: String,
    /// `to`.
    pub to: String,
}

/// A stored memory a task's request carried (`SporeUse`).
#[derive(Clone, Debug, uniffi::Record)]
pub struct LightUseRecord {
    /// `sporeId`.
    pub spore: String,
    /// `atEpochMillis`.
    pub at_millis: i64,
}

/// A delivery from one task's output to another's request (`TransferPulse`).
#[derive(Clone, Debug, uniffi::Record)]
pub struct LightPulseRecord {
    /// `from`.
    pub from: String,
    /// `to`.
    pub to: String,
    /// `atEpochMillis`.
    pub at_millis: i64,
}

/// A number held for one creature by its id: a beat rate, a beat phase or the rate its pulses leave at.
#[derive(Clone, Debug, uniffi::Record)]
pub struct LightValueRecord {
    /// The creature's id.
    pub id: String,
    /// The value.
    pub value: f32,
}

/// A finished task's burst (`CompletionBurst`).
#[derive(Clone, Debug, uniffi::Record)]
pub struct LightBurstRecord {
    /// `task`.
    pub task: String,
    /// `atEpochMillis`.
    pub at_millis: i64,
}

/// A soft light the shader adds near a point (`SpatialLight`).
#[derive(Clone, Copy, Debug, PartialEq, uniffi::Record)]
pub struct LightRecord {
    /// Where.
    pub at: PointRecord,
    /// How far it reaches.
    pub radius: f32,
    /// Red.
    pub red: f32,
    /// Green.
    pub green: f32,
    /// Blue.
    pub blue: f32,
    /// How bright.
    pub strength: f32,
}

fn array(p: &PointRecord) -> [f32; 3] {
    [p.x, p.y, p.z]
}

/// What a task's status says about its light (`TaskRunStatus`): planning, running, verifying and retrying are `Working`; completed is
/// `Completed`; anything else is `Idle`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SwarmTaskPhase {
    /// Planning, running, verifying or retrying.
    Working,
    /// Finished.
    Completed,
    /// Not started, ready, failed, cancelled or any other.
    Idle,
}

/// Where a finished task's context stands in the memory layer (`ContextParse`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SwarmParse {
    /// No episode of its own is banked.
    Unbanked,
    /// An episode of its own is still queued.
    Parsing,
    /// All its episodes are banked and none is queued.
    Parsed,
}

/// One task as the light reads it.
#[derive(Clone, Copy, Debug, PartialEq, uniffi::Record)]
pub struct SwarmTaskRecord {
    /// Its status class.
    pub phase: SwarmTaskPhase,
    /// Its reported progress, if any.
    pub progress: Option<f32>,
    /// Its context parse, if the memory has been read.
    pub parse: Option<SwarmParse>,
}

/// One body of the frame, with the task behind it (the task whose id is the body's id), if any.
#[derive(Clone, Debug, uniffi::Record)]
pub struct SwarmCreatureRecord {
    /// The body.
    pub body: LightBodyRecord,
    /// Its task.
    pub task: Option<SwarmTaskRecord>,
}

/// The run as the queen's light reads it.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SwarmRunRecord {
    /// `keeperPause != null`.
    pub keeper_paused: bool,
    /// The status is Created or Running.
    pub live: bool,
}

/// Everything one frame's step is worked out from.
#[derive(Clone, Debug, uniffi::Record)]
pub struct SwarmStepRecord {
    /// The renderer's clock, in epoch milliseconds.
    pub now_millis: i64,
    /// Seconds since the last step.
    pub seconds: f32,
    /// Reduced motion.
    pub reduced: bool,
    /// A copy being edited draws no beat.
    pub editing_copy: bool,
    /// The keeper's motion range.
    pub motion_scale: f32,
    /// The objective is being planned and the swarm made.
    pub setting_up: bool,
    /// The queen's body id.
    pub queen_id: String,
    /// The run, if there is one.
    pub run: Option<SwarmRunRecord>,
    /// The frame's bodies, in the frame's order.
    pub creatures: Vec<SwarmCreatureRecord>,
    /// The frame's spores.
    pub spores: Vec<LightSporeRecord>,
    /// The scene's tethers.
    pub connections: Vec<LightLinkRecord>,
    /// Uses of stored memory.
    pub uses: Vec<LightUseRecord>,
    /// Deliveries.
    pub pulses: Vec<LightPulseRecord>,
    /// Finished tasks.
    pub bursts: Vec<LightBurstRecord>,
}

/// One frame of the swarm's render state (`aive_core::live::LiveSnapshot`).
#[derive(Clone, Debug, uniffi::Record)]
pub struct LiveSnapshotRecord {
    /// The motion clock, in `0..2π`.
    pub motion_phase: f32,
    /// Each beating creature's rate, in the frame's order with the queen last.
    pub rates: Vec<LightValueRecord>,
    /// Each beating creature's phase after this step.
    pub phases: Vec<LightValueRecord>,
    /// The rate each sender's pulses leave at.
    pub pulse_rates: Vec<LightValueRecord>,
    /// The blue mix of every spore a use has lit.
    pub blue: Vec<LightValueRecord>,
    /// The frame's lights, strongest first, at most 48.
    pub lights: Vec<LightRecord>,
}

fn records(list: Vec<(String, f32)>) -> Vec<LightValueRecord> {
    list.into_iter()
        .map(|(id, value)| LightValueRecord { id, value })
        .collect()
}

/// The swarm's clocks, held in native memory between frames. One per hive surface.
#[derive(Debug, uniffi::Object)]
pub struct NativeLiveSwarm {
    state: Mutex<live::LiveState>,
}

#[uniffi::export]
impl NativeLiveSwarm {
    /// A swarm at rest: every clock at 0.
    #[uniffi::constructor]
    pub fn open() -> Arc<Self> {
        Arc::new(Self {
            state: Mutex::new(live::LiveState::new()),
        })
    }

    /// Advances every clock by `seconds` and returns the frame's whole render state (`aive_core::live::LiveState::step`). One crossing per
    /// frame.
    pub fn step(&self, frame: SwarmStepRecord) -> LiveSnapshotRecord {
        let input = live::StepIn {
            now_millis: frame.now_millis,
            seconds: frame.seconds,
            reduced: frame.reduced,
            editing_copy: frame.editing_copy,
            motion_scale: frame.motion_scale,
            setting_up: frame.setting_up,
            queen_id: frame.queen_id,
            run: frame.run.map(|r| live::RunIn {
                keeper_paused: r.keeper_paused,
                live: r.live,
            }),
            creatures: frame
                .creatures
                .into_iter()
                .map(|c| live::CreatureIn {
                    body: lights::BodyIn {
                        position: array(&c.body.position),
                        id: c.body.id,
                        radius: c.body.radius,
                        queen: c.body.queen,
                        insane: c.body.insane,
                        surface: c.body.surface,
                    },
                    task: c.task.map(|t| live::TaskIn {
                        phase: match t.phase {
                            SwarmTaskPhase::Working => live::TaskPhase::Working,
                            SwarmTaskPhase::Completed => live::TaskPhase::Completed,
                            SwarmTaskPhase::Idle => live::TaskPhase::Idle,
                        },
                        progress: t.progress,
                        parse: t.parse.map(|p| match p {
                            SwarmParse::Unbanked => live::Parse::Unbanked,
                            SwarmParse::Parsing => live::Parse::Parsing,
                            SwarmParse::Parsed => live::Parse::Parsed,
                        }),
                    }),
                })
                .collect(),
            spores: frame
                .spores
                .into_iter()
                .map(|s| lights::SporeIn {
                    position: array(&s.position),
                    id: s.id,
                    radius: s.radius,
                })
                .collect(),
            connections: frame
                .connections
                .into_iter()
                .map(|c| (c.from, c.to))
                .collect(),
            uses: frame
                .uses
                .into_iter()
                .map(|u| lights::UseIn {
                    spore: u.spore,
                    at_millis: u.at_millis,
                })
                .collect(),
            pulses: frame
                .pulses
                .into_iter()
                .map(|p| lights::PulseIn {
                    from: p.from,
                    to: p.to,
                    at_millis: p.at_millis,
                })
                .collect(),
            bursts: frame
                .bursts
                .into_iter()
                .map(|b| lights::BurstIn {
                    task: b.task,
                    at_millis: b.at_millis,
                })
                .collect(),
        };
        let snapshot = self
            .state
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner)
            .step(&input);
        LiveSnapshotRecord {
            motion_phase: snapshot.motion_phase,
            rates: records(snapshot.rates),
            phases: records(snapshot.phases),
            pulse_rates: records(snapshot.pulse_rates),
            blue: records(snapshot.blue),
            lights: snapshot
                .lights
                .into_iter()
                .map(|l| LightRecord {
                    at: PointRecord {
                        x: l.at[0],
                        y: l.at[1],
                        z: l.at[2],
                    },
                    radius: l.radius,
                    red: l.color[0],
                    green: l.color[1],
                    blue: l.color[2],
                    strength: l.strength,
                })
                .collect(),
        }
    }
}

fn values(list: Vec<LightValueRecord>) -> Vec<(String, f32)> {
    list.into_iter().map(|v| (v.id, v.value)).collect()
}

/// Works out one frame's lights (`aive_core::lights::build_lights`, Kotlin `spatialLights`): strongest first, at most 48. `rates`,
/// `phases` and `pulse_rates` are the maps the renderer holds, in their iteration order (the order the lights are added in, which decides
/// ties). One crossing per frame.
#[uniffi::export]
#[allow(clippy::too_many_arguments)]
pub fn build_spatial_lights(
    now_millis: i64,
    bodies: Vec<LightBodyRecord>,
    spores: Vec<LightSporeRecord>,
    connections: Vec<LightLinkRecord>,
    uses: Vec<LightUseRecord>,
    pulses: Vec<LightPulseRecord>,
    rates: Vec<LightValueRecord>,
    phases: Vec<LightValueRecord>,
    pulse_rates: Vec<LightValueRecord>,
    bursts: Vec<LightBurstRecord>,
) -> Vec<LightRecord> {
    let input = lights::LightsIn {
        now_millis,
        bodies: bodies
            .into_iter()
            .map(|b| lights::BodyIn {
                position: array(&b.position),
                id: b.id,
                radius: b.radius,
                queen: b.queen,
                insane: b.insane,
                surface: b.surface,
            })
            .collect(),
        spores: spores
            .into_iter()
            .map(|s| lights::SporeIn {
                position: array(&s.position),
                id: s.id,
                radius: s.radius,
            })
            .collect(),
        connections: connections.into_iter().map(|c| (c.from, c.to)).collect(),
        uses: uses
            .into_iter()
            .map(|u| lights::UseIn {
                spore: u.spore,
                at_millis: u.at_millis,
            })
            .collect(),
        pulses: pulses
            .into_iter()
            .map(|p| lights::PulseIn {
                from: p.from,
                to: p.to,
                at_millis: p.at_millis,
            })
            .collect(),
        rates: values(rates),
        phases: values(phases),
        pulse_rates: values(pulse_rates),
        bursts: bursts
            .into_iter()
            .map(|b| lights::BurstIn {
                task: b.task,
                at_millis: b.at_millis,
            })
            .collect(),
    };
    lights::build_lights(&input)
        .into_iter()
        .map(|l| LightRecord {
            at: PointRecord {
                x: l.at[0],
                y: l.at[1],
                z: l.at[2],
            },
            radius: l.radius,
            red: l.color[0],
            green: l.color[1],
            blue: l.color[2],
            strength: l.strength,
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn at(x: f32) -> PointRecord {
        PointRecord { x, y: 0.0, z: 0.0 }
    }

    fn creature(id: &str, queen: bool, task: Option<SwarmTaskRecord>) -> SwarmCreatureRecord {
        SwarmCreatureRecord {
            body: LightBodyRecord {
                id: id.into(),
                position: at(1.0),
                radius: 0.5,
                queen,
                insane: false,
                surface: false,
            },
            task,
        }
    }

    fn frame(creatures: Vec<SwarmCreatureRecord>) -> SwarmStepRecord {
        SwarmStepRecord {
            now_millis: 0,
            seconds: 0.1,
            reduced: false,
            editing_copy: false,
            motion_scale: 1.0,
            setting_up: false,
            queen_id: "queen".into(),
            run: None,
            creatures,
            spores: vec![],
            connections: vec![],
            uses: vec![],
            pulses: vec![],
            bursts: vec![],
        }
    }

    fn working(progress: f32) -> Option<SwarmTaskRecord> {
        Some(SwarmTaskRecord {
            phase: SwarmTaskPhase::Working,
            progress: Some(progress),
            parse: None,
        })
    }

    #[test]
    fn a_quiet_world_has_no_light_and_a_clock_that_still_turns() {
        let swarm = NativeLiveSwarm::open();
        let out = swarm.step(frame(vec![creature("n", true, None)]));
        assert!(out.lights.is_empty() && out.rates.is_empty());
        assert!(out.motion_phase > 0.0);
    }

    #[test]
    fn the_clocks_stay_in_native_memory_between_steps() {
        let swarm = NativeLiveSwarm::open();
        let one = swarm.step(frame(vec![creature("a", false, working(1.0))]));
        let two = swarm.step(frame(vec![creature("a", false, working(1.0))]));
        assert!((one.phases[0].value - 0.3).abs() < 1e-6);
        assert!((two.phases[0].value - 0.6).abs() < 1e-6);
        assert!(two.motion_phase > one.motion_phase);
        assert_eq!(two.rates[0].value, 3.0);
    }

    #[test]
    fn a_beating_queen_is_bigger_and_brighter_and_a_run_that_is_live_beats_her() {
        let mut f = frame(vec![
            creature("queen", true, None),
            creature("a", false, working(0.0)),
        ]);
        f.run = Some(SwarmRunRecord {
            keeper_paused: false,
            live: true,
        });
        f.seconds = 0.0;
        let out = NativeLiveSwarm::open().step(f);
        assert_eq!(out.rates.len(), 2);
        let queen = out.lights.iter().find(|l| l.radius > 1.0).unwrap();
        let creature = out.lights.iter().find(|l| l.radius < 1.5).unwrap();
        assert!(queen.radius > creature.radius && queen.strength > creature.strength);
        assert_eq!(creature.strength, 0.5);
    }

    #[test]
    fn a_used_spore_in_the_frame_flips_blue_and_one_that_is_not_does_not() {
        let mut f = frame(vec![]);
        f.now_millis = 200;
        f.spores = vec![LightSporeRecord {
            id: "s".into(),
            position: at(2.0),
            radius: 0.1,
        }];
        f.uses = vec![
            LightUseRecord {
                spore: "s".into(),
                at_millis: 0,
            },
            LightUseRecord {
                spore: "elsewhere".into(),
                at_millis: 0,
            },
        ];
        let out = NativeLiveSwarm::open().step(f);
        assert_eq!(out.lights.len(), 1);
        assert_eq!((out.lights[0].red, out.lights[0].blue), (0.25, 1.0));
        assert_eq!(out.lights[0].strength, 1.7);
        assert_eq!(out.blue.len(), 1);
        assert_eq!(out.blue[0].id, "s");
    }
}

#[cfg(test)]
mod build_tests {
    use super::*;

    fn at(x: f32) -> PointRecord {
        PointRecord { x, y: 0.0, z: 0.0 }
    }

    fn body(id: &str, queen: bool) -> LightBodyRecord {
        LightBodyRecord {
            id: id.into(),
            position: at(1.0),
            radius: 0.5,
            queen,
            insane: false,
            surface: false,
        }
    }

    #[test]
    fn a_quiet_frame_has_no_light() {
        let out = build_spatial_lights(
            1_000,
            vec![body("n", true)],
            vec![],
            vec![],
            vec![],
            vec![],
            vec![],
            vec![],
            vec![],
            vec![],
        );
        assert!(out.is_empty());
    }

    #[test]
    fn a_beating_queen_is_bigger_and_brighter() {
        let beat = |queen| {
            build_spatial_lights(
                0,
                vec![body("a", queen)],
                vec![],
                vec![],
                vec![],
                vec![],
                vec![LightValueRecord {
                    id: "a".into(),
                    value: 1.0,
                }],
                vec![LightValueRecord {
                    id: "a".into(),
                    value: 0.0,
                }],
                vec![],
                vec![],
            )
            .remove(0)
        };
        let (queen, creature) = (beat(true), beat(false));
        assert!(queen.radius > creature.radius && queen.strength > creature.strength);
        assert_eq!(creature.strength, 0.5);
    }

    #[test]
    fn a_used_spore_in_the_frame_flips_blue_and_one_that_is_not_does_not() {
        let out = build_spatial_lights(
            200,
            vec![],
            vec![LightSporeRecord {
                id: "s".into(),
                position: at(2.0),
                radius: 0.1,
            }],
            vec![],
            vec![
                LightUseRecord {
                    spore: "s".into(),
                    at_millis: 0,
                },
                LightUseRecord {
                    spore: "elsewhere".into(),
                    at_millis: 0,
                },
            ],
            vec![],
            vec![],
            vec![],
            vec![],
            vec![],
        );
        assert_eq!(out.len(), 1);
        assert_eq!((out[0].red, out[0].blue), (0.25, 1.0));
        assert_eq!(out[0].strength, 1.7);
    }
}
