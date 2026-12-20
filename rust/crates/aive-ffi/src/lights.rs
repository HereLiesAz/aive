//! The live world's light for one frame (`aive_core::lights`, Kotlin `spatialLights`): one call per frame takes the frame's bodies and
//! spores, the scene's tethers, the run's uses, deliveries and bursts, and the renderer's clocks, and returns the lights. Kotlin keeps
//! its own objects; what crosses is ids, positions, radii, times and rates going in and positions, radii, colours and strengths coming back.

use super::PointRecord;
use aive_core::lights;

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
    fn a_quiet_world_has_no_light() {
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
