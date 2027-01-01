//! The pure simulation step: `(State, inputs, FixedDt) -> (State, Vec<DomainEffect>)`.
//!
//! No clocks, no randomness, no hash-order iteration. Inputs are the only
//! external influence, so a recorded input stream reproduces a run exactly.

use crate::arena::{Arena, NodeId};
use crate::hash::{hash_f32_slice, hash_u32_slice, hash_u64_slice, FNV_OFFSET};
use crate::hygiene::{cull_trigger_for_resonance, flag_for_echo, ECHO_MAX, RESONANCE_START};
use crate::lifecycle::{transition, HygieneFlag, LifecycleTrigger, NodeLifecycle};
use crate::ring::EventRing;
use crate::snapshot::{EdgeColumns, NodeColumns, PulseColumns, RenderSnapshot};
use serde::{Deserialize, Serialize};

/// A fixed simulation timestep.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct FixedDt(f32);

impl FixedDt {
    /// 20 Hz, the blueprint's default (`dt_ms = 50`).
    pub const HZ20: FixedDt = FixedDt(0.05);

    /// A timestep of `ms` milliseconds (clamped to at least 1).
    pub fn from_ms(ms: u32) -> Self {
        FixedDt(ms.max(1) as f32 / 1000.0)
    }

    /// Seconds per tick.
    pub fn seconds(self) -> f32 {
        self.0
    }
}

/// Tunable rules. Altering one changes decisions, which replay verification
/// reports as a divergence at the first affected tick.
#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
pub struct Rules {
    /// An Active node whose trust falls below this is flagged.
    pub trust_floor: f32,
    /// Minimum filament flux for an edge to count toward a reasoning cycle.
    pub cycle_flux_min: f32,
    /// Ticks a node stays Spawning before it becomes Active.
    pub spawn_ticks: u32,
    /// Flux change per second while ramping toward its target.
    pub flux_ramp_per_sec: f32,
    /// Immunity wave expansion in world units per second.
    pub wave_speed: f32,
    /// Immunity wave initial radius.
    pub wave_start_radius: f32,
    /// Node sphere radius.
    pub node_radius: f32,
    /// Echo (hundredths) a node on a strong closed loop gains per tick. NEW rule.
    pub cycle_echo_per_tick: i32,
    /// Resonance (hundredths) a flagged node loses per tick. NEW rule.
    pub resonance_drain_per_tick: i32,
    /// Capacity of the in-state event log.
    pub log_capacity: usize,
}

impl Default for Rules {
    fn default() -> Self {
        Self {
            trust_floor: 0.5,
            cycle_flux_min: 0.6,
            spawn_ticks: 2,
            flux_ramp_per_sec: 0.5,
            wave_speed: 1.0,
            wave_start_radius: 0.1,
            node_radius: 0.3,
            cycle_echo_per_tick: 400,
            resonance_drain_per_tick: 50,
            log_capacity: 256,
        }
    }
}

/// One swarm node.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Node {
    /// World position.
    pub pos: [f32; 3],
    /// Trust `0.0..=1.0`.
    pub trust: f32,
    /// Lifecycle state.
    pub lifecycle: NodeLifecycle,
    /// Ticks since spawn.
    pub age_ticks: u32,
    /// Echo in hundredths (`0..=10000`).
    pub echo: i32,
    /// Resonance in hundredths (`0..=10000`).
    pub resonance: i32,
}

/// A directed filament.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Edge {
    /// Source.
    pub from: NodeId,
    /// Destination.
    pub to: NodeId,
    /// Current signal strength.
    pub flux: f32,
    /// Value flux ramps toward.
    pub target_flux: f32,
    /// Seconds since formed.
    pub age: f32,
}

/// An expanding immunity shell.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Pulse {
    /// Center.
    pub origin: [f32; 3],
    /// Current radius.
    pub radius: f32,
    /// Radius at which it ends.
    pub max_radius: f32,
}

/// External intents (what the runtime or a user asks for).
#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
pub enum Command {
    /// Create a node, linked from `parent` when given.
    SpawnBud {
        /// Parent node, if any.
        parent: Option<NodeId>,
        /// Offset from the parent (or the origin).
        offset: [f32; 3],
    },
    /// Create or retarget a filament.
    LinkFilament {
        /// Source.
        from: NodeId,
        /// Destination.
        to: NodeId,
        /// Flux, applied immediately.
        flux: f32,
    },
    /// Start an immunity wave.
    EmitImmunityWave {
        /// Center.
        origin: [f32; 3],
        /// Final radius.
        max_radius: f32,
    },
    /// Advance a flagged or culling node toward pruning.
    AdvanceCull {
        /// Node.
        target: NodeId,
        /// Erosion steps (of 255).
        step: u8,
    },
}

/// Facts reported back by the outside world (possibly late).
#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
pub enum Event {
    /// A verifier or detector reports a trust change.
    InjectTrustDrift {
        /// Node.
        target: NodeId,
        /// Added to trust (negative lowers it).
        delta: f32,
    },
}

/// One recorded input. Serializes untagged, so JSON reads
/// `{"SpawnBud":{...}}` exactly as in the replay format.
#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
#[serde(untagged)]
pub enum Input {
    /// A command.
    Command(Command),
    /// An event.
    Event(Event),
}

/// What the step asks the outside world (and the log) to know.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub enum DomainEffect {
    /// A node was created.
    NodeSpawned {
        /// New id.
        id: NodeId,
    },
    /// A filament was created or retargeted.
    FilamentLinked {
        /// Source.
        from: NodeId,
        /// Destination.
        to: NodeId,
    },
    /// Hygiene flagged a node.
    NodeFlagged {
        /// Node.
        id: NodeId,
        /// Why.
        reason: HygieneFlag,
    },
    /// Culling began.
    NodeCullingStarted {
        /// Node.
        id: NodeId,
    },
    /// A node was pruned and its slot freed.
    NodePruned {
        /// Node (now stale).
        id: NodeId,
    },
    /// An immunity wave started.
    ImmunityWaveStarted {
        /// Center.
        origin: [f32; 3],
        /// Final radius.
        max_radius: f32,
    },
    /// An input named a node that no longer exists (old generation) and was dropped.
    StaleRejected {
        /// The stale id.
        target: NodeId,
        /// Which input was dropped.
        op: String,
    },
    /// A lifecycle transition was illegal and was refused.
    TransitionRejected {
        /// Node.
        id: NodeId,
        /// What was attempted.
        trigger: LifecycleTrigger,
    },
    /// An input was structurally invalid (for example a self-link).
    InputRejected {
        /// Which input.
        op: String,
    },
}

/// A log record: an effect stamped with the tick it happened in.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct LogEntry {
    /// Tick the effect was produced in.
    pub tick: u64,
    /// The effect.
    pub effect: DomainEffect,
}

/// The whole simulation state.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct State {
    /// Ticks stepped so far; the next step applies inputs for this tick.
    pub tick: u64,
    /// Seconds per tick (kept so snapshots know `sim_time_sec`).
    pub dt_sec: f32,
    /// Active rules.
    pub rules: Rules,
    /// Nodes.
    pub nodes: Arena<Node>,
    /// Filaments in creation order.
    pub edges: Vec<Edge>,
    /// Live immunity waves in creation order.
    pub pulses: Vec<Pulse>,
    /// Bounded record of every effect.
    pub log: EventRing<LogEntry>,
}

impl State {
    /// A fresh, empty state.
    pub fn new(rules: Rules) -> Self {
        Self {
            tick: 0,
            dt_sec: FixedDt::HZ20.seconds(),
            log: EventRing::new(rules.log_capacity),
            rules,
            nodes: Arena::new(),
            edges: Vec::new(),
            pulses: Vec::new(),
        }
    }

    /// Applies one tick of `inputs`, in order, then advances the world.
    pub fn advance(&mut self, inputs: &[Input], dt: FixedDt) -> Vec<DomainEffect> {
        self.dt_sec = dt.seconds();
        let mut fx = Vec::new();
        for input in inputs {
            match *input {
                Input::Command(c) => self.apply_command(c, &mut fx),
                Input::Event(e) => self.apply_event(e, &mut fx),
            }
        }
        self.maintain(dt.seconds(), &mut fx);
        for e in &fx {
            self.log.push(LogEntry {
                tick: self.tick,
                effect: e.clone(),
            });
        }
        self.tick += 1;
        fx
    }

    fn stale(fx: &mut Vec<DomainEffect>, target: NodeId, op: &str) {
        fx.push(DomainEffect::StaleRejected {
            target,
            op: op.to_string(),
        });
    }

    fn apply_command(&mut self, c: Command, fx: &mut Vec<DomainEffect>) {
        match c {
            Command::SpawnBud { parent, offset } => {
                let base = match parent {
                    Some(p) => match self.nodes.get(p) {
                        Some(n) => n.pos,
                        None => return Self::stale(fx, p, "SpawnBud"),
                    },
                    None => [0.0; 3],
                };
                let id = self.nodes.insert(Node {
                    pos: [
                        base[0] + offset[0],
                        base[1] + offset[1],
                        base[2] + offset[2],
                    ],
                    trust: 1.0,
                    lifecycle: NodeLifecycle::Spawning,
                    age_ticks: 0,
                    echo: 0,
                    resonance: RESONANCE_START,
                });
                fx.push(DomainEffect::NodeSpawned { id });
                if let Some(p) = parent {
                    self.edges.push(Edge {
                        from: p,
                        to: id,
                        flux: 0.0,
                        target_flux: 1.0,
                        age: 0.0,
                    });
                }
            }
            Command::LinkFilament { from, to, flux } => {
                for id in [from, to] {
                    if !self.nodes.contains(id) {
                        return Self::stale(fx, id, "LinkFilament");
                    }
                }
                if from == to {
                    return fx.push(DomainEffect::InputRejected {
                        op: "LinkFilament self-link".to_string(),
                    });
                }
                let flux = flux.clamp(0.0, 1.0);
                match self.edges.iter_mut().find(|e| e.from == from && e.to == to) {
                    Some(e) => {
                        e.flux = flux;
                        e.target_flux = flux;
                    }
                    None => self.edges.push(Edge {
                        from,
                        to,
                        flux,
                        target_flux: flux,
                        age: 0.0,
                    }),
                }
                fx.push(DomainEffect::FilamentLinked { from, to });
            }
            Command::EmitImmunityWave { origin, max_radius } => {
                self.pulses.push(Pulse {
                    origin,
                    radius: self.rules.wave_start_radius,
                    max_radius,
                });
                fx.push(DomainEffect::ImmunityWaveStarted { origin, max_radius });
            }
            Command::AdvanceCull { target, step } => {
                let Some(node) = self.nodes.get_mut(target) else {
                    return Self::stale(fx, target, "AdvanceCull");
                };
                let mut next = node.lifecycle;
                let mut began = false;
                if matches!(next, NodeLifecycle::Flagged { .. }) {
                    next = match transition(next, LifecycleTrigger::BeginCull) {
                        Ok(n) => n,
                        Err(_) => unreachable!("Flagged -> BeginCull is always legal"),
                    };
                    began = true;
                }
                match transition(next, LifecycleTrigger::CullStep(step)) {
                    Ok(n) => {
                        node.lifecycle = n;
                        if began {
                            fx.push(DomainEffect::NodeCullingStarted { id: target });
                        }
                    }
                    Err(e) => fx.push(DomainEffect::TransitionRejected {
                        id: target,
                        trigger: e.trigger,
                    }),
                }
            }
        }
    }

    fn apply_event(&mut self, e: Event, fx: &mut Vec<DomainEffect>) {
        match e {
            Event::InjectTrustDrift { target, delta } => match self.nodes.get_mut(target) {
                Some(n) => n.trust = (n.trust + delta).clamp(0.0, 1.0),
                None => Self::stale(fx, target, "InjectTrustDrift"),
            },
        }
    }

    fn maintain(&mut self, dt: f32, fx: &mut Vec<DomainEffect>) {
        let spawn_ticks = self.rules.spawn_ticks;
        for (_, n) in self.nodes.iter_mut() {
            n.age_ticks = n.age_ticks.saturating_add(1);
            if n.lifecycle == NodeLifecycle::Spawning && n.age_ticks >= spawn_ticks {
                if let Ok(next) = transition(n.lifecycle, LifecycleTrigger::Activate) {
                    n.lifecycle = next;
                }
            }
        }
        let ramp = self.rules.flux_ramp_per_sec * dt;
        for e in &mut self.edges {
            e.age += dt;
            if e.flux < e.target_flux {
                e.flux = (e.flux + ramp).min(e.target_flux);
            } else if e.flux > e.target_flux {
                e.flux = (e.flux - ramp).max(e.target_flux);
            }
        }
        let speed = self.rules.wave_speed * dt;
        for p in &mut self.pulses {
            p.radius += speed;
        }
        self.pulses.retain(|p| p.radius < p.max_radius);

        self.hygiene(fx);

        let done: Vec<NodeId> = self
            .nodes
            .iter()
            .filter(|(_, n)| n.lifecycle == NodeLifecycle::Culling { progress: 255 })
            .map(|(id, _)| id)
            .collect();
        for id in done {
            self.nodes.remove(id);
            self.edges.retain(|e| e.from != id && e.to != id);
            fx.push(DomainEffect::NodePruned { id });
        }
    }

    /// Hygiene pass (NEW rules, not Kotlin ports; see `docs/RUST-HYGIENE-RULES.md`):
    /// 1. Active nodes on a closed loop of strong filaments accrue Echo
    ///    (`cycle_echo_per_tick`); at septic Echo they are flagged via
    ///    [`flag_for_echo`] (`CircularReasoning`).
    /// 2. Remaining Active nodes whose trust is below the floor get `TrustDrift`.
    /// 3. Flagged nodes lose Resonance each tick; at zero
    ///    [`cull_trigger_for_resonance`] begins a cull.
    fn hygiene(&mut self, fx: &mut Vec<DomainEffect>) {
        let floor = self.rules.trust_floor;
        let rate = self.rules.cycle_echo_per_tick;
        let drain = self.rules.resonance_drain_per_tick;
        let slots = self.nodes.slot_count();
        let mut adj: Vec<Vec<u32>> = vec![Vec::new(); slots];
        for e in &self.edges {
            if e.flux >= self.rules.cycle_flux_min
                && self.nodes.contains(e.from)
                && self.nodes.contains(e.to)
            {
                adj[e.from.index as usize].push(e.to.index);
            }
        }
        let ids: Vec<NodeId> = self.nodes.iter().map(|(id, _)| id).collect();
        for id in ids {
            let looped = self
                .nodes
                .get(id)
                .is_some_and(|n| n.lifecycle == NodeLifecycle::Active && on_cycle(&adj, id.index));
            let Some(n) = self.nodes.get_mut(id) else {
                continue;
            };
            match n.lifecycle {
                NodeLifecycle::Active => {
                    if looped {
                        n.echo = (n.echo + rate).clamp(0, ECHO_MAX);
                    }
                    let flag = flag_for_echo(n.echo)
                        .or((n.trust < floor).then_some(HygieneFlag::TrustDrift));
                    if let Some(reason) = flag {
                        if let Ok(next) = transition(n.lifecycle, LifecycleTrigger::Flag(reason)) {
                            n.lifecycle = next;
                            fx.push(DomainEffect::NodeFlagged { id, reason });
                        }
                    }
                }
                NodeLifecycle::Flagged { .. } => {
                    n.resonance = (n.resonance - drain).max(0);
                    if let Some(t) = cull_trigger_for_resonance(n.resonance) {
                        if let Ok(next) = transition(n.lifecycle, t) {
                            n.lifecycle = next;
                            fx.push(DomainEffect::NodeCullingStarted { id });
                        }
                    }
                }
                _ => {}
            }
        }
    }

    /// Builds the read-only render frame (dense slot order).
    pub fn snapshot(&self) -> RenderSnapshot {
        let mut dense = vec![u32::MAX; self.nodes.slot_count()];
        let mut nodes = NodeColumns::default();
        for (i, (id, n)) in self.nodes.iter().enumerate() {
            dense[id.index as usize] = i as u32;
            nodes.node_ids.push(id.pack());
            nodes.pos_x.push(n.pos[0]);
            nodes.pos_y.push(n.pos[1]);
            nodes.pos_z.push(n.pos[2]);
            nodes.radius.push(self.rules.node_radius);
            nodes.trust.push(n.trust);
            nodes.lifecycle.push(n.lifecycle.tag());
            nodes.cull_erosion.push(n.lifecycle.erosion());
            nodes.activity.push(0.0);
        }
        let mut edges = EdgeColumns::default();
        for e in &self.edges {
            let (a, b) = (dense[e.from.index as usize], dense[e.to.index as usize]);
            if a == u32::MAX || b == u32::MAX {
                continue;
            }
            edges.from.push(a);
            edges.to.push(b);
            edges.flux.push(e.flux);
            edges.age.push(e.age);
            for end in [a, b] {
                let act = &mut nodes.activity[end as usize];
                *act = act.max(e.flux);
            }
        }
        let mut pulses = PulseColumns::default();
        for p in &self.pulses {
            pulses.origin.push(p.origin);
            pulses.radius.push(p.radius);
            pulses
                .intensity
                .push((1.0 - p.radius / p.max_radius).clamp(0.0, 1.0));
        }
        RenderSnapshot {
            tick: self.tick,
            sim_time_sec: self.tick as f32 * self.dt_sec,
            node_ids: nodes.node_ids,
            pos_x: nodes.pos_x,
            pos_y: nodes.pos_y,
            pos_z: nodes.pos_z,
            radius: nodes.radius,
            trust: nodes.trust,
            activity: nodes.activity,
            lifecycle: nodes.lifecycle,
            cull_erosion: nodes.cull_erosion,
            edge_from: edges.from,
            edge_to: edges.to,
            edge_flux: edges.flux,
            edge_age: edges.age,
            pulse_origin: pulses.origin,
            pulse_radius: pulses.radius,
            pulse_intensity: pulses.intensity,
        }
    }

    /// Hash of everything that influences future ticks: the snapshot plus slot
    /// generations (so slot reuse is visible), node ages and edge targets.
    pub fn state_hash(&self) -> u64 {
        let mut h = hash_u64_slice(FNV_OFFSET, &[self.snapshot().canonical_hash()]);
        let gens: Vec<u32> = (0..self.nodes.slot_count() as u32)
            .map(|i| self.nodes.slot_generation(i).unwrap_or(0))
            .collect();
        h = hash_u32_slice(h, &gens);
        let ages: Vec<u32> = self.nodes.iter().map(|(_, n)| n.age_ticks).collect();
        h = hash_u32_slice(h, &ages);
        let ledgers: Vec<u32> = self
            .nodes
            .iter()
            .flat_map(|(_, n)| [n.echo as u32, n.resonance as u32])
            .collect();
        h = hash_u32_slice(h, &ledgers);
        let targets: Vec<f32> = self.edges.iter().map(|e| e.target_flux).collect();
        h = hash_f32_slice(h, &targets);
        let maxes: Vec<f32> = self.pulses.iter().map(|p| p.max_radius).collect();
        hash_f32_slice(h, &maxes)
    }

    /// Serializes the full state (used by replay checkpoints).
    pub fn to_blob(&self) -> Vec<u8> {
        serde_json::to_vec(self).expect("state serializes")
    }

    /// Restores a state from [`State::to_blob`].
    pub fn from_blob(bytes: &[u8]) -> Result<Self, serde_json::Error> {
        serde_json::from_slice(bytes)
    }
}

fn on_cycle(adj: &[Vec<u32>], start: u32) -> bool {
    let mut seen = vec![false; adj.len()];
    let mut stack: Vec<u32> = adj[start as usize].clone();
    while let Some(n) = stack.pop() {
        if n == start {
            return true;
        }
        if !std::mem::replace(&mut seen[n as usize], true) {
            stack.extend(adj[n as usize].iter().copied());
        }
    }
    false
}

/// The pure transition: consumes a state, returns the next state and effects.
pub fn step(mut state: State, inputs: &[Input], dt: FixedDt) -> (State, Vec<DomainEffect>) {
    let fx = state.advance(inputs, dt);
    (state, fx)
}
