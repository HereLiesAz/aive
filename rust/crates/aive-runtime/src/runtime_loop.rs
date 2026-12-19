//! The single owner of `State`: drains inputs, steps the pure core, hands the
//! effects to an executor. Nothing else mutates graph state.

use crate::executor::{EffectExecutor, EventSink};
use aive_core::{DomainEffect, FixedDt, Input, State};
use std::time::Duration;
use tokio::sync::mpsc;
use tokio_util::sync::CancellationToken;

/// What one tick did. `inputs` is exactly what was applied, in order, so
/// feeding them to a fresh core reproduces the run (replay).
#[derive(Clone, Debug, PartialEq)]
pub struct TickReport {
    /// Tick whose inputs these were.
    pub tick: u64,
    /// Inputs applied, scripted first, then drained from the inbox.
    pub inputs: Vec<Input>,
    /// Effects the step produced.
    pub effects: Vec<DomainEffect>,
    /// State hash after the tick.
    pub hash: u64,
}

/// Owns the core state and the inbox.
#[derive(Debug)]
pub struct RuntimeLoop<E> {
    state: State,
    dt: FixedDt,
    inbox: mpsc::Receiver<Input>,
    sink: EventSink,
    executor: E,
    max_inputs_per_tick: usize,
}

impl<E: EffectExecutor> RuntimeLoop<E> {
    /// Builds the loop and returns the sink producers send inputs through.
    /// `inbox_capacity` bounds queued inputs; senders wait when it is full.
    pub fn new(state: State, dt: FixedDt, executor: E, inbox_capacity: usize) -> (Self, EventSink) {
        let (sink, inbox) = mpsc::channel(inbox_capacity.max(1));
        let me = Self {
            state,
            dt,
            inbox,
            sink: sink.clone(),
            executor,
            max_inputs_per_tick: 1024,
        };
        (me, sink)
    }

    /// Caps how many queued inputs one tick drains (default 1024); the rest wait.
    pub fn with_max_inputs_per_tick(mut self, n: usize) -> Self {
        self.max_inputs_per_tick = n.max(1);
        self
    }

    /// Read-only view of the state.
    pub fn state(&self) -> &State {
        &self.state
    }

    /// Runs one tick: `scripted` inputs, then whatever is queued.
    pub fn tick(&mut self, scripted: &[Input]) -> TickReport {
        let mut inputs: Vec<Input> = scripted.to_vec();
        while inputs.len() < scripted.len() + self.max_inputs_per_tick {
            match self.inbox.try_recv() {
                Ok(i) => inputs.push(i),
                Err(_) => break,
            }
        }
        let tick = self.state.tick;
        let effects = self.state.advance(&inputs, self.dt);
        for e in &effects {
            self.executor.execute(e, &self.sink);
        }
        TickReport {
            tick,
            inputs,
            effects,
            hash: self.state.state_hash(),
        }
    }

    /// Ticks every `period` until `cancel` fires, then returns the loop.
    pub async fn run(mut self, period: Duration, cancel: CancellationToken) -> Self {
        let mut interval = tokio::time::interval(period);
        interval.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
        loop {
            tokio::select! {
                () = cancel.cancelled() => break,
                _ = interval.tick() => { self.tick(&[]); }
            }
        }
        self
    }
}
