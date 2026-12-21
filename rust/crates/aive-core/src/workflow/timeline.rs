//! Replay: the run's state at any tick, rebuilt from its journal alone.
//!
//! A pure fold. The journal is the run's events in order (reduced to the few facts a view needs, [`ReplayEvent`]) and its UI
//! records ([`ui_journal`]). The state at tick `t` is the fold of the first `t` events, plus the UI records written at or
//! before `t` (a record's `tick` is the number of run events before it). `t` past the end is the whole journal.
//!
//! What it reconstructs: the run's status, each task's status, attempt, role, artifacts and last reason (the plan and its
//! progress), the tokens spent, the memory addresses delivered into requests so far (the memory state the run saw) and the
//! UI records that had been written. It decides nothing; it reads what was written.

use super::ui_journal::UiRecord;
use std::collections::{BTreeMap, BTreeSet};

/// The facts of one run event a replay reads. A field that does not apply to the kind is empty or 0.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct ReplayEvent {
    /// The kind, as Kotlin names its `WorkflowEvent`.
    pub kind: String,
    /// The task, empty for the run.
    pub task: String,
    /// `AgentAssigned`: the role.
    pub role: String,
    /// `TaskStarted`: the attempt; `RetryScheduled`: the next attempt.
    pub attempt: u32,
    /// `ArtifactCreated`: the artifact id.
    pub artifact: String,
    /// `TaskFailed`, `TaskEscalated`, `HumanDecisionRequired`, `VerificationFailed`, `RetryScheduled`, `WorkflowFailed`.
    pub reason: String,
    /// `ProviderUsageRecorded`: input plus output tokens.
    pub tokens: u64,
    /// `ProviderUsageRecorded`: the memory addresses the request carried.
    pub memory: Vec<String>,
}

/// Where a task stands.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TaskStatus {
    /// Named by the journal but not yet ready.
    Pending,
    /// Ready to start.
    Ready,
    /// A session works on it.
    Running,
    /// Waiting for a retry.
    Retrying,
    /// Waiting for a person.
    AwaitingHuman,
    /// Done.
    Completed,
    /// Failed for good.
    Failed,
    /// Cancelled.
    Cancelled,
}

/// Where the run stands.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum RunStatus {
    /// No end event yet.
    Running,
    /// `WorkflowCompleted`.
    Completed,
    /// `WorkflowFailed`.
    Failed,
    /// `WorkflowCancelled`.
    Cancelled,
}

/// One task as the journal shows it at a tick.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TaskView {
    /// Its status.
    pub status: TaskStatus,
    /// The attempt last started or scheduled, 0 before any.
    pub attempt: u32,
    /// The role last assigned, empty for none.
    pub role: String,
    /// Artifact ids made, in order.
    pub artifacts: Vec<String>,
    /// The last reason written for it (a failure, an escalation, a failed check), empty for none.
    pub reason: String,
    /// Tokens its usage reports summed.
    pub tokens: u64,
}

impl TaskView {
    fn new() -> Self {
        Self {
            status: TaskStatus::Pending,
            attempt: 0,
            role: String::new(),
            artifacts: Vec::new(),
            reason: String::new(),
            tokens: 0,
        }
    }
}

/// The run at a tick.
#[derive(Clone, Debug, PartialEq)]
pub struct ReplayState {
    /// The tick this state is at: how many events were applied.
    pub tick: u64,
    /// The run's status.
    pub run: RunStatus,
    /// The run's failure reason, empty for none.
    pub run_reason: String,
    /// The tasks by id.
    pub tasks: BTreeMap<String, TaskView>,
    /// Tokens spent so far.
    pub tokens: u64,
    /// The memory addresses delivered so far, sorted and unique.
    pub memory: BTreeSet<String>,
    /// The UI records written at or before the tick, in order.
    pub ui: Vec<UiRecord>,
}

impl ReplayState {
    /// The state before any event.
    pub fn start() -> Self {
        Self {
            tick: 0,
            run: RunStatus::Running,
            run_reason: String::new(),
            tasks: BTreeMap::new(),
            tokens: 0,
            memory: BTreeSet::new(),
            ui: Vec::new(),
        }
    }

    fn task(&mut self, id: &str) -> &mut TaskView {
        self.tasks
            .entry(id.to_owned())
            .or_insert_with(TaskView::new)
    }

    /// Applies the next event. An unknown kind changes nothing but the tick (a journal may carry events a view ignores).
    pub fn apply(&mut self, e: &ReplayEvent) {
        self.tick += 1;
        match e.kind.as_str() {
            "TaskBecameReady" => self.task(&e.task).status = TaskStatus::Ready,
            "TaskStarted" => {
                let t = self.task(&e.task);
                t.status = TaskStatus::Running;
                t.attempt = e.attempt;
            }
            "AgentAssigned" => self.task(&e.task).role = e.role.clone(),
            "ArtifactCreated" => self.task(&e.task).artifacts.push(e.artifact.clone()),
            "VerificationFailed" => self.task(&e.task).reason = e.reason.clone(),
            "RetryScheduled" => {
                let t = self.task(&e.task);
                t.status = TaskStatus::Retrying;
                t.attempt = e.attempt;
                t.reason = e.reason.clone();
            }
            "TaskEscalated" | "HumanDecisionRequired" if !e.task.is_empty() => {
                let t = self.task(&e.task);
                t.status = TaskStatus::AwaitingHuman;
                t.reason = e.reason.clone();
            }
            "TaskCompleted" => self.task(&e.task).status = TaskStatus::Completed,
            "TaskFailed" => {
                let t = self.task(&e.task);
                t.status = TaskStatus::Failed;
                t.reason = e.reason.clone();
            }
            "TaskCancelled" => self.task(&e.task).status = TaskStatus::Cancelled,
            "ProviderUsageRecorded" => {
                self.tokens = self.tokens.saturating_add(e.tokens);
                if !e.task.is_empty() {
                    let t = self.task(&e.task);
                    t.tokens = t.tokens.saturating_add(e.tokens);
                }
                self.memory.extend(e.memory.iter().cloned());
            }
            "WorkflowCompleted" => self.run = RunStatus::Completed,
            "WorkflowCancelled" => self.run = RunStatus::Cancelled,
            "WorkflowFailed" => {
                self.run = RunStatus::Failed;
                self.run_reason = e.reason.clone();
            }
            _ => {}
        }
    }
}

/// The run's state at `tick`: the first `tick` events folded, and the UI records written at or before it. A `tick` past the end
/// is the end. `ui` must be in journal order (a [`super::ui_journal::UiJournal`] keeps it so).
pub fn replay_at(events: &[ReplayEvent], ui: &[UiRecord], tick: u64) -> ReplayState {
    let end = usize::try_from(tick).map_or(events.len(), |t| t.min(events.len()));
    let mut state = ReplayState::start();
    for e in &events[..end] {
        state.apply(e);
    }
    let shown = ui.partition_point(|r| r.tick <= state.tick);
    state.ui = ui[..shown].to_vec();
    state
}

/// Where the journal can be scrubbed to: `0..=len` for `len` events.
pub fn last_tick(events: &[ReplayEvent]) -> u64 {
    events.len() as u64
}

/// The activity in each of `buckets` equal slices of the journal, for a histogram above the scrubber: events plus tokens
/// (in thousands, rounded up) per slice. Empty for no events or no buckets.
pub fn activity(events: &[ReplayEvent], buckets: usize) -> Vec<u64> {
    if events.is_empty() || buckets == 0 {
        return Vec::new();
    }
    let mut out = vec![0u64; buckets];
    for (i, e) in events.iter().enumerate() {
        let b = (i * buckets / events.len()).min(buckets - 1);
        out[b] = out[b].saturating_add(1 + e.tokens.div_ceil(1000));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use proptest::prelude::*;

    fn ev(kind: &str, task: &str) -> ReplayEvent {
        ReplayEvent {
            kind: kind.into(),
            task: task.into(),
            ..ReplayEvent::default()
        }
    }

    fn sample() -> Vec<ReplayEvent> {
        let mut usage = ev("ProviderUsageRecorded", "a");
        usage.tokens = 1500;
        usage.memory = vec!["m2".into(), "m1".into()];
        let mut started = ev("TaskStarted", "a");
        started.attempt = 1;
        let mut art = ev("ArtifactCreated", "a");
        art.artifact = "art1".into();
        let mut failed = ev("TaskFailed", "b");
        failed.reason = "boom".into();
        vec![
            ev("TaskBecameReady", "a"),
            started,
            usage,
            art,
            ev("TaskCompleted", "a"),
            ev("TaskBecameReady", "b"),
            failed,
            ev("WorkflowCompleted", ""),
        ]
    }

    #[test]
    fn the_state_at_a_tick_is_the_events_before_it() {
        let events = sample();
        let s0 = replay_at(&events, &[], 0);
        assert_eq!(s0, ReplayState::start());
        let s3 = replay_at(&events, &[], 3);
        assert_eq!(s3.tasks["a"].status, TaskStatus::Running);
        assert_eq!(s3.tokens, 1500);
        assert_eq!(s3.memory.iter().collect::<Vec<_>>(), ["m1", "m2"]);
        let s5 = replay_at(&events, &[], 5);
        assert_eq!(s5.tasks["a"].status, TaskStatus::Completed);
        assert_eq!(s5.tasks["a"].artifacts, ["art1"]);
        assert_eq!(s5.run, RunStatus::Running);
        let end = replay_at(&events, &[], 99);
        assert_eq!(end.tick, 8);
        assert_eq!(end.run, RunStatus::Completed);
        assert_eq!(end.tasks["b"].status, TaskStatus::Failed);
        assert_eq!(end.tasks["b"].reason, "boom");
    }

    #[test]
    fn ui_records_show_once_their_tick_is_reached() {
        let events = sample();
        let rec = |seq, tick| UiRecord {
            seq,
            tick,
            kind: "card.shown".into(),
            payload: "{}".into(),
            x: 0.0,
            y: 0.0,
        };
        let ui = [rec(0, 0), rec(1, 3), rec(2, 3), rec(3, 8)];
        assert_eq!(replay_at(&events, &ui, 0).ui.len(), 1);
        assert_eq!(replay_at(&events, &ui, 2).ui.len(), 1);
        assert_eq!(replay_at(&events, &ui, 3).ui.len(), 3);
        assert_eq!(replay_at(&events, &ui, 8).ui.len(), 4);
    }

    #[test]
    fn retries_escalations_and_unknown_kinds() {
        let mut retry = ev("RetryScheduled", "a");
        retry.attempt = 2;
        retry.reason = "slow".into();
        let mut esc = ev("TaskEscalated", "a");
        esc.reason = "ask".into();
        let s = replay_at(&[retry, ev("Mystery", "a")], &[], 9);
        assert_eq!(s.tasks["a"].status, TaskStatus::Retrying);
        assert_eq!(s.tasks["a"].attempt, 2);
        assert_eq!(s.tick, 2);
        let s = replay_at(&[esc], &[], 1);
        assert_eq!(s.tasks["a"].status, TaskStatus::AwaitingHuman);
    }

    #[test]
    fn activity_covers_every_event_once() {
        let a = activity(&sample(), 4);
        assert_eq!(a.len(), 4);
        // 8 events, one tick of weight each, plus 2 for the 1500-token report.
        assert_eq!(a.iter().sum::<u64>(), 8 + 2);
        assert!(activity(&[], 4).is_empty());
        assert!(activity(&sample(), 0).is_empty());
    }

    fn arb_event() -> impl Strategy<Value = ReplayEvent> {
        let kinds = prop::sample::select(vec![
            "TaskBecameReady",
            "TaskStarted",
            "AgentAssigned",
            "ArtifactCreated",
            "RetryScheduled",
            "TaskEscalated",
            "TaskCompleted",
            "TaskFailed",
            "TaskCancelled",
            "ProviderUsageRecorded",
            "WorkflowFailed",
            "Other",
        ]);
        (
            kinds,
            "[abc]",
            0u32..4,
            0u64..5000,
            prop::collection::vec("m[0-3]", 0..3),
        )
            .prop_map(|(kind, task, attempt, tokens, memory)| ReplayEvent {
                kind: kind.into(),
                task,
                attempt,
                tokens,
                memory,
                artifact: "x".into(),
                role: "r".into(),
                reason: "why".into(),
            })
    }

    proptest! {
        /// Replaying to a tick is the same as folding event by event: a prefix of the journal is replayed by its own events.
        #[test]
        fn replay_at_a_tick_is_the_fold_of_its_prefix(events in prop::collection::vec(arb_event(), 0..40), cut in 0usize..50) {
            let state = replay_at(&events, &[], cut as u64);
            let end = cut.min(events.len());
            prop_assert_eq!(state.tick, end as u64);
            prop_assert_eq!(&state, &replay_at(&events[..end], &[], u64::MAX));
        }

        /// Deterministic, and the tokens never decrease as the tick advances.
        #[test]
        fn replay_is_deterministic_and_spend_only_grows(events in prop::collection::vec(arb_event(), 0..40)) {
            let mut last = 0;
            for t in 0..=events.len() as u64 {
                let a = replay_at(&events, &[], t);
                prop_assert_eq!(&a, &replay_at(&events, &[], t));
                prop_assert!(a.tokens >= last);
                last = a.tokens;
            }
        }
    }
}
