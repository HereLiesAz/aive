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
                .then(|| travelled as f32 / PULSE_TRAVEL_MILLIS as f32)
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
    let mut order: Vec<&str> = Vec::new();
    let mut strongest: HashMap<&str, f32> = HashMap::new();
    for used in &input.uses {
        let id = used.spore.as_str();
        if !spores.contains_key(id) {
            continue;
        }
        let glow = blue_glow(now, used.at_millis);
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
    for id in order {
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
            strength: 1.7 * strongest[id],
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
