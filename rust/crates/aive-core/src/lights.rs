//! The live world's light for one instant: what Kotlin's `spatialLights` (`SpatialLights.kt`) works out every frame from the run's own
//! records and the clocks the renderer holds. A used memory flips blue, a creature beats at its rate, a pulse travels down the tether
//! toward whom a creature is talking, a finishing creature bursts, and a sick or waiting creature has a steady glow. This is the live
//! swarm's per-frame output, the part of Kotlin's world that changes every tick while the mesh stays static.
//!
//! One call takes the flat lists and returns the lights, sorted strongest first and cut at [`MAX_LIGHTS`]. The caller keeps its own
//! objects and sends ids, positions, radii, times and rates; the colours and strengths are decided here.
//!
//! Same rules and float operations as Kotlin (`SpatialSignals.kt` for the clocks, `SpatialHiveGeometry.kt` for the strand a pulse
//! travels), so `tests/jvm_lights_parity.rs` holds them to `docs/RUST-FLOAT-PARITY.md`.

use crate::frame::hypha_seed;
use crate::mesh::hypha::hypha_points;
use crate::mesh::{add, powf, scale, sqrtf, sub, P3};
use std::cmp::Ordering;
use std::collections::{HashMap, HashSet};

/// The most lights one frame may carry (`MAX_SPATIAL_LIGHTS`); the shader's arrays are this long.
pub const MAX_LIGHTS: usize = 48;

const BLUE_GLOW_MILLIS: i64 = 2_500;
const BLUE_RISE_MILLIS: i64 = 150;
const BLUE_HOLD_MILLIS: i64 = 1_000;
const PULSE_WINDOW_MILLIS: i64 = 4_000;
const PULSE_TRAVEL_MILLIS: i64 = 1_200;
const BURST_MILLIS: i64 = 1_800;
const BURST_RISE_MILLIS: i64 = 150;

/// One body of the frame (`SpatialRenderBody`): where it is, how big, whether it is the queen (`form == "Nucleus"`) and the two marks
/// that are a steady glow.
#[derive(Clone, Debug)]
pub struct BodyIn {
    /// `id`.
    pub id: String,
    /// `position`.
    pub position: P3,
    /// `radius`.
    pub radius: f32,
    /// The nucleus: her beat is bigger and brighter.
    pub queen: bool,
    /// `SPATIAL_MARK_INSANE in marks`.
    pub insane: bool,
    /// `SPATIAL_MARK_SURFACE in marks`.
    pub surface: bool,
}

/// One memory spore the frame draws.
#[derive(Clone, Debug)]
pub struct SporeIn {
    /// `id`.
    pub id: String,
    /// `position`.
    pub position: P3,
    /// `radius`.
    pub radius: f32,
}

/// A stored memory a task's request carried (`SporeUse`).
#[derive(Clone, Debug)]
pub struct UseIn {
    /// `sporeId`.
    pub spore: String,
    /// `atEpochMillis`.
    pub at_millis: i64,
}

/// A real delivery from one task's output to another's request (`TransferPulse`).
#[derive(Clone, Debug)]
pub struct PulseIn {
    /// `from`.
    pub from: String,
    /// `to`.
    pub to: String,
    /// `atEpochMillis`.
    pub at_millis: i64,
}

/// A finished task's burst (`CompletionBurst`; the spores it released are not needed for its light).
#[derive(Clone, Debug)]
pub struct BurstIn {
    /// `task`.
    pub task: String,
    /// `atEpochMillis`.
    pub at_millis: i64,
}

/// Everything one frame's light is worked out from.
#[derive(Clone, Debug, Default)]
pub struct LightsIn {
    /// The renderer's clock, in epoch milliseconds.
    pub now_millis: i64,
    /// The frame's bodies, in the frame's order (the order the marks' glows are added in).
    pub bodies: Vec<BodyIn>,
    /// The frame's spores.
    pub spores: Vec<SporeIn>,
    /// The scene's tethers, `(from, to)`: a pulse travels only along one of these.
    pub connections: Vec<(String, String)>,
    /// Uses of stored memory.
    pub uses: Vec<UseIn>,
    /// Deliveries.
    pub pulses: Vec<PulseIn>,
    /// Each beating creature's rate, by id, in the caller's map order (the order its lights are added in).
    pub rates: Vec<(String, f32)>,
    /// Each creature's beat phase, by id.
    pub phases: Vec<(String, f32)>,
    /// The rate each sender's pulses leave at, by id.
    pub pulse_rates: Vec<(String, f32)>,
    /// Finished tasks.
    pub bursts: Vec<BurstIn>,
}

/// A soft light the fragment shader adds near a point (`SpatialLight`).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Light {
    /// Where.
    pub at: P3,
    /// How far it reaches.
    pub radius: f32,
    /// Red, green, blue.
    pub color: [f32; 3],
    /// How bright.
    pub strength: f32,
}

/// Kotlin `Float.coerceIn(lo, hi)`: a NaN stays a NaN.
fn coerce(v: f32, lo: f32, hi: f32) -> f32 {
    if v < lo {
        lo
    } else if v > hi {
        hi
    } else {
        v
    }
}

/// Kotlin's `Float.compareTo`: every NaN is equal and the greatest, and `-0.0` is below `0.0`.
fn compare(a: f32, b: f32) -> Ordering {
    match (a.is_nan(), b.is_nan()) {
        (true, true) => Ordering::Equal,
        (true, false) => Ordering::Greater,
        (false, true) => Ordering::Less,
        _ => a.total_cmp(&b),
    }
}

/// `blueGlow`: how far an activated memory's glow has flipped from its resting warm toward blue (0 warm, 1 blue).
pub fn blue_glow(now_millis: i64, used_at_millis: i64) -> f32 {
    let dt = now_millis.wrapping_sub(used_at_millis);
    if !(0..BLUE_GLOW_MILLIS).contains(&dt) {
        return 0.0;
    }
    if dt < BLUE_RISE_MILLIS {
        return dt as f32 / BLUE_RISE_MILLIS as f32;
    }
    if dt < BLUE_RISE_MILLIS + BLUE_HOLD_MILLIS {
        return 1.0;
    }
    let x = (dt - BLUE_RISE_MILLIS - BLUE_HOLD_MILLIS) as f32
        / (BLUE_GLOW_MILLIS - BLUE_RISE_MILLIS - BLUE_HOLD_MILLIS) as f32;
    1.0 - x * x * (3.0 - 2.0 * x)
}

/// `beatLight`: a creature's light at a beat phase, brightest as the beat crosses.
pub fn beat_light(phase: f32) -> f32 {
    powf(1.0 - coerce(phase, 0.0, 1.0), 3.0)
}

/// `burstLight`: the flash of a finishing creature, a fast rise then a long fall; 0 before and after.
pub fn burst_light(now_millis: i64, at_millis: i64) -> f32 {
    let dt = now_millis.wrapping_sub(at_millis);
    if !(0..BURST_MILLIS).contains(&dt) {
        return 0.0;
    }
    if dt < BURST_RISE_MILLIS {
        return dt as f32 / BURST_RISE_MILLIS as f32;
    }
    powf(
        1.0 - (dt - BURST_RISE_MILLIS) as f32 / (BURST_MILLIS - BURST_RISE_MILLIS) as f32,
        2.0,
    )
}

/// `pulsesInFlight`: where along the tether (0 at the sender, 1 at the receiver) each pulse is, nearest the receiver first.
pub fn pulses_in_flight(now_millis: i64, at_millis: i64, rate_hz: f32) -> Vec<f32> {
    if !rate_hz.is_finite() || rate_hz <= 0.0 {
        return Vec::new();
    }
    let interval = 1_000.0_f32 / rate_hz;
    // Kotlin: `(Long / Float).toInt() + 1`; a float-to-int cast saturates the way `toInt` does.
    let sent = ((PULSE_WINDOW_MILLIS as f32 / interval) as i32).wrapping_add(1);
    let mut out: Vec<f32> = (0..sent)
        .filter_map(|k| {
            let leaves = at_millis.wrapping_add((k as f32 * interval) as i64);
            let travelled = now_millis.wrapping_sub(leaves);
            (0..=PULSE_TRAVEL_MILLIS)
                .contains(&travelled)
                .then_some(travelled as f32 / PULSE_TRAVEL_MILLIS as f32)
        })
        .collect();
    out.sort_by(|a, b| compare(*b, *a));
    out
}

/// `pointAlong`: the point `fraction` (0 to 1) of the way along a polyline, by length.
pub fn point_along(points: &[P3], fraction: f32) -> P3 {
    if points.len() < 2 {
        return points.first().copied().unwrap_or([0.0, 0.0, 0.0]);
    }
    let lengths: Vec<f32> = points
        .windows(2)
        .map(|w| {
            let d = sub(w[1], w[0]);
            sqrtf(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
        })
        .collect();
    // Kotlin `List<Float>.sum()` adds in order from `0f`.
    let total = lengths.iter().fold(0.0_f32, |sum, l| sum + l);
    if total <= 0.0 {
        return points[0];
    }
    let mut remaining = coerce(fraction, 0.0, 1.0) * total;
    for (i, &length) in lengths.iter().enumerate() {
        if remaining <= length || i == lengths.len() - 1 {
            let t = if length <= 0.0 {
                0.0
            } else {
                coerce(remaining / length, 0.0, 1.0)
            };
            return add(points[i], scale(sub(points[i + 1], points[i]), t));
        }
        remaining -= length;
    }
    points[points.len() - 1]
}

/// `blueSpores` before the world's own set is applied: the blue mix of every spore a use has lit at `now_millis`, the strongest of its uses,
/// in the order each was first used. A mix of 0 (not yet, or over) is left out.
pub fn lit_mixes(now_millis: i64, uses: &[UseIn]) -> Vec<(&str, f32)> {
    let mut order: Vec<&str> = Vec::new();
    let mut strongest: HashMap<&str, f32> = HashMap::new();
    for used in uses {
        let id = used.spore.as_str();
        let glow = blue_glow(now_millis, used.at_millis);
        if glow.is_nan() || glow <= 0.0 {
            continue;
        }
        match strongest.get_mut(id) {
            Some(best) => *best = best.max(glow),
            None => {
                order.push(id);
                strongest.insert(id, glow);
            }
        }
    }
    order.into_iter().map(|id| (id, strongest[id])).collect()
}

/// `blueSpores`: [`lit_mixes`] for the spores the frame holds only (a used memory the world does not hold draws nothing).
pub fn blue_mixes<'a>(
    now_millis: i64,
    uses: &'a [UseIn],
    spores: &HashMap<&str, &SporeIn>,
) -> Vec<(&'a str, f32)> {
    let mut lit = lit_mixes(now_millis, uses);
    lit.retain(|(id, _)| spores.contains_key(id));
    lit
}

/// Works out the frame's lights: spores in use flip blue, beating creatures glow, pulses travel, bursts flash, marks glow; strongest first,
/// at most [`MAX_LIGHTS`].
pub fn build_lights(input: &LightsIn) -> Vec<Light> {
    let now = input.now_millis;
    // `associateBy { it.id }`: the last of two with one id.
    let bodies: HashMap<&str, &BodyIn> = input.bodies.iter().map(|b| (b.id.as_str(), b)).collect();
    let spores: HashMap<&str, &SporeIn> = input.spores.iter().map(|s| (s.id.as_str(), s)).collect();
    let connections: HashSet<(&str, &str)> = input
        .connections
        .iter()
        .map(|(from, to)| (from.as_str(), to.as_str()))
        .collect();
    let phases: HashMap<&str, f32> = input
        .phases
        .iter()
        .map(|(id, p)| (id.as_str(), *p))
        .collect();
    let pulse_rates: HashMap<&str, f32> = input
        .pulse_rates
        .iter()
        .map(|(id, r)| (id.as_str(), *r))
        .collect();
    let mut lights = Vec::new();

    // A used memory flips from its warm glow to blue, and only that memory: the spores in the frame, the strongest use of each, in the order
    // each was first used (`blueSpores` groups into a map that keeps it).
    for (id, mix) in blue_mixes(now, &input.uses, &spores) {
        let spore = spores[id];
        let reach = spore.radius * 2.4;
        lights.push(Light {
            at: spore.position,
            // Kotlin `maxOf(.2f, x)` is `Math.max`: a NaN gives NaN.
            radius: if reach.is_nan() {
                reach
            } else {
                reach.max(0.2)
            },
            color: [0.25, 0.55, 1.0],
            strength: 1.7 * mix,
        });
    }

    // A creature's own light beats at its rate; the queen's is the whole hive's, bigger and brighter.
    for (id, rate) in &input.rates {
        let Some(body) = bodies.get(id.as_str()) else {
            continue;
        };
        if *rate <= 0.0 {
            continue;
        }
        let glow = beat_light(phases.get(id.as_str()).copied().unwrap_or(0.0));
        if glow > 0.01 {
            lights.push(Light {
                at: body.position,
                radius: body.radius * if body.queen { 3.2 } else { 2.2 },
                color: [1.0, 0.72, 0.35],
                strength: (if body.queen { 1.4 } else { 0.5 }) * glow,
            });
        }
    }

    // Pulses leave on the sender's beats and travel down the tether toward the one it is talking to.
    for pulse in &input.pulses {
        let (Some(a), Some(b)) = (
            bodies.get(pulse.from.as_str()),
            bodies.get(pulse.to.as_str()),
        ) else {
            continue;
        };
        if !connections.contains(&(pulse.from.as_str(), pulse.to.as_str())) {
            continue;
        }
        let Some(&rate) = pulse_rates.get(pulse.from.as_str()) else {
            continue;
        };
        let flying = pulses_in_flight(now, pulse.at_millis, rate);
        if flying.is_empty() {
            continue;
        }
        let path = hypha_points(
            hypha_seed(&format!("link:{}:{}", pulse.from, pulse.to)),
            a.position,
            b.position,
        );
        for fraction in flying {
            lights.push(Light {
                at: point_along(&path, fraction),
                radius: 0.42,
                color: [1.0, 0.86, 0.55],
                strength: 1.3,
            });
        }
    }

    // A finishing creature's light bursts.
    for burst in &input.bursts {
        let Some(body) = bodies.get(burst.task.as_str()) else {
            continue;
        };
        let flash = burst_light(now, burst.at_millis);
        if flash > 0.01 {
            lights.push(Light {
                at: body.position,
                radius: body.radius * 3.4,
                color: [1.0, 0.85, 0.6],
                strength: 1.0 * flash,
            });
        }
    }

    // A sick Echo spreads a green halo and a creature waiting on the keeper has a warm glow: steady, not beating.
    for body in &input.bodies {
        if body.insane {
            lights.push(Light {
                at: body.position,
                radius: body.radius * 3.2,
                color: [0.5, 0.64, 0.29],
                strength: 0.9,
            });
        }
        if body.surface {
            lights.push(Light {
                at: body.position,
                radius: body.radius * 2.6,
                color: [1.0, 0.78, 0.2],
                strength: 1.1,
            });
        }
    }

    // `sortedByDescending` is stable.
    lights.sort_by(|a, b| compare(b.strength, a.strength));
    lights.truncate(MAX_LIGHTS);
    lights
}

/// Tests ported from Kotlin's `SpatialSignalsTest` and `SpatialLightsTest` (the behaviour of the light), which the Kotlin oracle used to hold.
#[cfg(test)]
mod tests {
    use super::*;

    fn body(id: &str, x: f32, radius: f32) -> BodyIn {
        BodyIn {
            id: id.into(),
            position: [x, 0.0, 0.0],
            radius,
            queen: false,
            insane: false,
            surface: false,
        }
    }

    fn spore(id: &str, x: f32) -> SporeIn {
        SporeIn {
            id: id.into(),
            position: [x, 3.0, 0.0],
            radius: 0.1,
        }
    }

    fn input(now_millis: i64) -> LightsIn {
        LightsIn {
            now_millis,
            bodies: vec![body("a", 0.0, 0.5), body("b", 4.0, 0.5)],
            spores: vec![spore("node:1", 0.0), spore("node:2", 1.0)],
            ..LightsIn::default()
        }
    }

    fn used(spore: &str, at: i64) -> UseIn {
        UseIn {
            spore: spore.into(),
            at_millis: at,
        }
    }

    #[test]
    fn a_memory_flips_from_warm_to_blue_holds_and_returns() {
        assert_eq!(blue_glow(1_000, 1_000), 0.0);
        assert_eq!(blue_glow(1_150, 1_000), 1.0);
        assert_eq!(blue_glow(2_000, 1_000), 1.0);
        assert!((0.01..0.99).contains(&blue_glow(2_800, 1_000)));
        assert_eq!(blue_glow(1_000 + BLUE_GLOW_MILLIS, 1_000), 0.0);
        assert_eq!(blue_glow(500, 1_000), 0.0);
    }

    #[test]
    fn only_the_used_memory_the_frame_holds_flips_blue_and_only_for_a_while() {
        let mut frame = input(1_300);
        frame.uses = vec![used("node:1", 1_000)];
        let lit = build_lights(&frame);
        assert_eq!(lit.len(), 1);
        assert_eq!(lit[0].at, [0.0, 3.0, 0.0]);
        assert!(lit[0].color[2] > lit[0].color[0] && lit[0].strength > 0.0);
        frame.now_millis = 1_000 + BLUE_GLOW_MILLIS;
        assert!(build_lights(&frame).is_empty());
        frame.now_millis = 900;
        assert!(build_lights(&frame).is_empty());
        frame.now_millis = 1_300;
        frame.uses = vec![used("node:9", 1_000)];
        assert!(build_lights(&frame).is_empty());
    }

    #[test]
    fn a_creature_beats_only_while_it_has_a_rate_and_eases_out_between_beats() {
        let mut frame = input(0);
        frame.rates = vec![("a".into(), 1.0)];
        frame.phases = vec![("a".into(), 0.0)];
        let bright = build_lights(&frame);
        assert_eq!(bright.len(), 1);
        assert_eq!(bright[0].at, [0.0, 0.0, 0.0]);
        frame.phases = vec![("a".into(), 0.6)];
        assert!(build_lights(&frame)[0].strength < bright[0].strength);
        frame.phases = vec![("a".into(), 0.95)];
        assert!(build_lights(&frame).is_empty(), "dark just before the next");
        frame.rates.clear();
        frame.phases = vec![("a".into(), 0.0)];
        assert!(build_lights(&frame).is_empty());
        assert_eq!(beat_light(0.0), 1.0);
        assert!(beat_light(0.9) < beat_light(0.1));
    }

    #[test]
    fn a_pulse_travels_a_real_connection_from_the_sender_at_its_rate() {
        let pulse = PulseIn {
            from: "a".into(),
            to: "b".into(),
            at_millis: 1_000,
        };
        let mut frame = input(1_600);
        frame.pulses = vec![pulse];
        frame.connections = vec![("a".into(), "b".into())];
        frame.pulse_rates = vec![("a".into(), 1.0)];
        let halfway = build_lights(&frame);
        assert_eq!(halfway.len(), 1);
        assert!(
            (0.5..3.5).contains(&halfway[0].at[0]),
            "{:?}",
            halfway[0].at
        );
        let mut none = frame.clone();
        none.connections.clear();
        assert!(build_lights(&none).is_empty(), "no connection");
        let mut none = frame.clone();
        none.pulse_rates.clear();
        assert!(build_lights(&none).is_empty(), "no sender rate");
        let mut none = frame.clone();
        none.now_millis = 900;
        assert!(build_lights(&none).is_empty(), "before the delivery");
    }

    #[test]
    fn pulses_leave_on_the_senders_beats_and_travel_toward_the_receiver() {
        assert!(pulses_in_flight(9_999, 10_000, 2.0).is_empty());
        assert_eq!(pulses_in_flight(10_000, 10_000, 2.0), vec![0.0]);
        let mid = pulses_in_flight(10_700, 10_000, 2.0);
        // 2 a second: a pulse every 500 ms, each in flight for 1.2 s, nearest the receiver first.
        assert_eq!(mid.len(), 2);
        assert!(mid[0] > mid[1] && mid.iter().all(|f| (0.0..=1.0).contains(f)));
        let gone = 10_000 + PULSE_WINDOW_MILLIS + PULSE_TRAVEL_MILLIS + 600;
        assert!(pulses_in_flight(gone, 10_000, 2.0).is_empty());
        assert!(pulses_in_flight(10_100, 10_000, 0.0).is_empty());
        assert!(
            pulses_in_flight(10_700, 10_000, 3.0).len()
                > pulses_in_flight(10_700, 10_000, 0.5).len()
        );
    }

    #[test]
    fn a_burst_rises_fast_falls_slowly_and_is_bounded_with_the_frame() {
        assert_eq!(burst_light(999, 1_000), 0.0);
        assert_eq!(burst_light(1_000, 1_000), 0.0);
        assert_eq!(burst_light(1_150, 1_000), 1.0);
        assert!((0.01..0.99).contains(&burst_light(2_000, 1_000)));
        assert_eq!(burst_light(1_000 + BURST_MILLIS, 1_000), 0.0);
        let mut frame = input(5_300);
        frame.bursts = vec![BurstIn {
            task: "b".into(),
            at_millis: 5_000,
        }];
        assert_eq!(build_lights(&frame)[0].at, [4.0, 0.0, 0.0]);
        frame.now_millis = 5_000 + BURST_MILLIS;
        assert!(build_lights(&frame).is_empty());
        // However many things glow, a frame carries at most the shader's lights, strongest first.
        let mut many = input(1_300);
        many.spores = (0..100).map(|i| spore(&format!("node:{i}"), 0.0)).collect();
        many.uses = (0..100)
            .map(|i| used(&format!("node:{i}"), 1_000))
            .collect();
        let capped = build_lights(&many);
        assert_eq!(capped.len(), MAX_LIGHTS);
        assert!(capped.windows(2).all(|w| w[0].strength >= w[1].strength));
    }

    #[test]
    fn a_sick_echo_and_a_waiting_creature_glow_and_nothing_else_does() {
        let mut frame = input(0);
        frame.bodies = vec![
            BodyIn {
                insane: true,
                ..body("sick", 3.0, 0.5)
            },
            BodyIn {
                surface: true,
                ..body("waits", -3.0, 0.5)
            },
            body("fine", 0.0, 0.5),
        ];
        let lights = build_lights(&frame);
        assert_eq!(lights.len(), 2);
        let green: Vec<_> = lights
            .iter()
            .filter(|l| l.color[1] > l.color[0] && l.color[1] > l.color[2])
            .collect();
        let warm: Vec<_> = lights
            .iter()
            .filter(|l| l.color[0] >= 0.99 && l.color[1] > 0.7)
            .collect();
        assert_eq!(green.len(), 1);
        assert_eq!(green[0].at, [3.0, 0.0, 0.0]);
        assert_eq!(warm.len(), 1);
        assert_eq!(warm[0].at, [-3.0, 0.0, 0.0]);
    }

    #[test]
    fn a_point_along_a_line_is_by_length() {
        let line = [[0.0, 0.0, 0.0], [4.0, 0.0, 0.0]];
        assert_eq!(point_along(&line, 0.5), [2.0, 0.0, 0.0]);
        assert_eq!(point_along(&line, 9.0), [4.0, 0.0, 0.0]);
        let bent = [[0.0, 0.0, 0.0], [2.0, 0.0, 0.0], [2.0, 6.0, 0.0]];
        assert_eq!(point_along(&bent, 0.5), [2.0, 2.0, 0.0]);
        assert_eq!(point_along(&[[1.0, 1.0, 1.0]], 0.5), [1.0, 1.0, 1.0]);
        assert_eq!(point_along(&[], 0.5), [0.0, 0.0, 0.0]);
    }
}
