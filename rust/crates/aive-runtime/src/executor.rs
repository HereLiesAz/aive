//! Turns `DomainEffect`s into work and work results into `Event`s.

use crate::supervisor::{run_process, ProcessSpec, ProcessStatus};
use aive_core::{DomainEffect, Event, Input, NodeId};
use std::collections::BTreeMap;
use tokio::sync::mpsc;
use tokio_util::sync::CancellationToken;

/// Where the runtime sends typed inputs back to the core's owner.
pub type EventSink = mpsc::Sender<Input>;

/// Performs the side effects a tick asked for. Called by the loop's owner task
/// right after `State::advance`; it must not block (spawn instead) and has no
/// access to state: results return only through the [`EventSink`].
pub trait EffectExecutor: Send {
    /// Handles one effect.
    fn execute(&mut self, effect: &DomainEffect, sink: &EventSink);
}

/// Decides what (if anything) runs for a freshly spawned node.
pub trait WorkerLauncher: Send {
    /// The process to run for `id`, or `None` for a node with no worker.
    fn launch(&mut self, id: NodeId) -> Option<ProcessSpec>;
}

impl<F: FnMut(NodeId) -> Option<ProcessSpec> + Send> WorkerLauncher for F {
    fn launch(&mut self, id: NodeId) -> Option<ProcessSpec> {
        self(id)
    }
}

/// Runs one supervised process per node. A node that is flagged, starts
/// culling or is pruned has its process group killed. A worker that fails,
/// times out or never starts is reported as a trust drift on its `NodeId`,
/// generation included, so a report that outlives its node is dropped by the
/// core as stale instead of landing on a recycled slot.
#[derive(Debug)]
pub struct WorkerExecutor<L> {
    launcher: L,
    parent: CancellationToken,
    tokens: BTreeMap<NodeId, CancellationToken>,
    failure_drift: f32,
}

impl<L: WorkerLauncher> WorkerExecutor<L> {
    /// Workers run under child tokens of `parent`; cancelling it stops them all.
    pub fn new(launcher: L, parent: CancellationToken) -> Self {
        Self {
            launcher,
            parent,
            tokens: BTreeMap::new(),
            failure_drift: -0.2,
        }
    }

    /// Trust change reported for a failed worker (default `-0.2`).
    pub fn with_failure_drift(mut self, delta: f32) -> Self {
        self.failure_drift = delta;
        self
    }

    /// Number of nodes whose worker token is still tracked.
    pub fn tracked(&self) -> usize {
        self.tokens.len()
    }

    fn stop(&mut self, id: NodeId) {
        if let Some(t) = self.tokens.remove(&id) {
            t.cancel();
        }
    }
}

impl<L: WorkerLauncher> EffectExecutor for WorkerExecutor<L> {
    fn execute(&mut self, effect: &DomainEffect, sink: &EventSink) {
        match effect {
            DomainEffect::NodeSpawned { id } => {
                let Some(spec) = self.launcher.launch(*id) else {
                    return;
                };
                let token = self.parent.child_token();
                self.tokens.insert(*id, token.clone());
                let (id, sink, delta) = (*id, sink.clone(), self.failure_drift);
                tokio::spawn(async move {
                    let outcome = run_process(spec, token).await;
                    let failed = !matches!(
                        outcome.status,
                        ProcessStatus::Exited(0) | ProcessStatus::Cancelled
                    );
                    if failed {
                        let drift = Input::Event(Event::InjectTrustDrift { target: id, delta });
                        let _ = sink.send(drift).await;
                    }
                });
            }
            DomainEffect::NodeFlagged { id, .. }
            | DomainEffect::NodeCullingStarted { id }
            | DomainEffect::NodePruned { id } => self.stop(*id),
            _ => {}
        }
    }
}

/// Maps a failed hosted-LLM stream to a core input: a failure another provider
/// could cover (`should_fail_over`) is reported as a trust drift on the node
/// that asked, carrying its generation, so a report for a recycled slot is
/// dropped as stale. A failure that would fail everywhere (bad request, other)
/// is the caller's own and reports nothing. Cooldowns and retries are decided by
/// the caller from [`crate::llm::cooldown_millis`] and [`crate::llm::backoff_millis`].
pub fn stream_failure_input(
    node: NodeId,
    error: &crate::llm::LlmError,
    delta: f32,
) -> Option<Input> {
    crate::llm::should_fail_over(error.kind).then_some(Input::Event(Event::InjectTrustDrift {
        target: node,
        delta,
    }))
}
