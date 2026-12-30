//! What a run's records say to the hive's light (`aive_core::signals`): one call per change of the run takes its flat facts and returns
//! every signal together. Text never crosses, only ids, times and flags: whether an artifact has text is a flag, and a note is its id, its
//! time and what it was made from. Kotlin sends only the reports and completions of the run it asks about.

use super::lights::{LightBurstRecord, LightPulseRecord, SwarmParse};
use aive_core::live::Parse;
use aive_core::signals;

/// The part of a task's status the signals turn on (`TaskRunStatus`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SignalTaskState {
    /// `Ready`.
    Ready,
    /// `Completed`.
    Completed,
    /// Any other.
    Other,
}

/// An artifact a task holds.
#[derive(Clone, Debug, uniffi::Record)]
pub struct SignalArtifactRecord {
    /// `id`.
    pub id: String,
    /// The task's current run made it and it has text.
    pub deliverable: bool,
}

/// One task of the run.
#[derive(Clone, Debug, uniffi::Record)]
pub struct SignalTaskRecord {
    /// The task's id.
    pub id: String,
    /// Its task run's id.
    pub task_run: String,
    /// Its status.
    pub state: SignalTaskState,
    /// `assignedProviderId`.
    pub provider: Option<String>,
    /// `providerRunId`.
    pub session: Option<String>,
    /// The definition's `dependsOn`.
    pub depends_on: Vec<String>,
    /// `artifacts`.
    pub artifacts: Vec<SignalArtifactRecord>,
}

/// One usage report of the run (`ProviderUsageRecorded`).
#[derive(Clone, Debug, uniffi::Record)]
pub struct SignalReportRecord {
    /// `taskDefinitionId`.
    pub task: String,
    /// `providerId`.
    pub provider: String,
    /// `providerRunId`.
    pub session: String,
    /// `occurredAtEpochMillis`.
    pub at_millis: i64,
    /// `tokensAvoided` is not 0: a replayed habit.
    pub replayed: bool,
    /// `deliveredArtifactIds`; empty when unreported.
    pub artifacts: Vec<String>,
    /// `deliveredMemoryAddresses`; empty when unreported.
    pub memory: Vec<String>,
}

/// A task's completion in the run's journal (`TaskCompleted`).
#[derive(Clone, Debug, uniffi::Record)]
pub struct SignalFinishRecord {
    /// `taskDefinitionId`.
    pub task: String,
    /// `occurredAtEpochMillis`.
    pub at_millis: i64,
}

/// An episode one of the run's tasks made (`HiveEpisode`).
#[derive(Clone, Debug, uniffi::Record)]
pub struct SignalEpisodeRecord {
    /// `id`.
    pub id: String,
    /// `taskRunId`.
    pub task_run: String,
    /// `queued`.
    pub queued: bool,
}

/// A note made from the run's episodes (`WebHead`, without its title).
#[derive(Clone, Debug, uniffi::Record)]
pub struct SignalNoteRecord {
    /// `id`.
    pub id: String,
    /// `createdAtEpochMillis`.
    pub created_millis: i64,
    /// `sources`.
    pub sources: Vec<String>,
}

/// What the memory layer holds of the run.
#[derive(Clone, Debug, uniffi::Record)]
pub struct SignalMemoryRecord {
    /// The episodes its tasks made.
    pub episodes: Vec<SignalEpisodeRecord>,
    /// The notes made from those.
    pub notes: Vec<SignalNoteRecord>,
}

/// The run's facts.
#[derive(Clone, Debug, uniffi::Record)]
pub struct RunFactsRecord {
    /// Its tasks.
    pub tasks: Vec<SignalTaskRecord>,
    /// Its usage reports.
    pub reports: Vec<SignalReportRecord>,
    /// Its completions, in the journal's order.
    pub finishes: Vec<SignalFinishRecord>,
    /// Its memory; none until it has been read.
    pub memory: Option<SignalMemoryRecord>,
}

/// A stored memory a task's request carried (`SporeUse`).
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct SignalUseRecord {
    /// `task`.
    pub task: String,
    /// `sporeId`.
    pub spore: String,
    /// `atEpochMillis`.
    pub at_millis: i64,
}

/// What the memory layer has of one task.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct SignalTaskMemoryRecord {
    /// The task's id.
    pub task: String,
    /// Where its context stands.
    pub parse: SwarmParse,
    /// The notes made from its own work.
    pub released: Vec<String>,
}

/// Everything the run's records say to the light (`aive_core::signals::RunSignals`). A burst's spores are its task's `released`.
#[derive(Clone, Debug, uniffi::Record)]
pub struct RunSignalsRecord {
    /// Memories in use, by time, then node, then task.
    pub uses: Vec<SignalUseRecord>,
    /// Deliveries, by time, then sender, then receiver.
    pub pulses: Vec<LightPulseRecord>,
    /// Every task's memory; empty until the memory has been read.
    pub memory: Vec<SignalTaskMemoryRecord>,
    /// Bursts, by time, then task.
    pub bursts: Vec<LightBurstRecord>,
}

fn strs(owned: &[String]) -> Vec<&str> {
    owned.iter().map(String::as_str).collect()
}

fn borrowed(facts: &RunFactsRecord) -> signals::RunFacts<'_> {
    signals::RunFacts {
        tasks: facts
            .tasks
            .iter()
            .map(|t| signals::TaskIn {
                id: &t.id,
                task_run: &t.task_run,
                state: match t.state {
                    SignalTaskState::Ready => signals::TaskState::Ready,
                    SignalTaskState::Completed => signals::TaskState::Completed,
                    SignalTaskState::Other => signals::TaskState::Other,
                },
                provider: t.provider.as_deref(),
                session: t.session.as_deref(),
                depends_on: strs(&t.depends_on),
                artifacts: t
                    .artifacts
                    .iter()
                    .map(|a| signals::ArtifactIn {
                        id: &a.id,
                        deliverable: a.deliverable,
                    })
                    .collect(),
            })
            .collect(),
        reports: facts
            .reports
            .iter()
            .map(|r| signals::ReportIn {
                task: &r.task,
                provider: &r.provider,
                session: &r.session,
                at_millis: r.at_millis,
                replayed: r.replayed,
                artifacts: strs(&r.artifacts),
                memory: strs(&r.memory),
            })
            .collect(),
        finishes: facts
            .finishes
            .iter()
            .map(|f| signals::FinishIn {
                task: &f.task,
                at_millis: f.at_millis,
            })
            .collect(),
        memory: facts.memory.as_ref().map(|m| signals::MemoryIn {
            episodes: m
                .episodes
                .iter()
                .map(|e| signals::EpisodeIn {
                    id: &e.id,
                    task_run: &e.task_run,
                    queued: e.queued,
                })
                .collect(),
            notes: m
                .notes
                .iter()
                .map(|n| signals::NoteIn {
                    id: &n.id,
                    created_millis: n.created_millis,
                    sources: strs(&n.sources),
                })
                .collect(),
        }),
    }
}

/// Every signal of the run, from its flat facts (`aive_core::signals::read_signals`). One crossing per change of the run.
#[uniffi::export]
pub fn read_run_signals(facts: RunFactsRecord) -> RunSignalsRecord {
    let read = signals::read_signals(&borrowed(&facts));
    RunSignalsRecord {
        uses: read
            .uses
            .into_iter()
            .map(|u| SignalUseRecord {
                task: u.task.to_owned(),
                spore: u.spore,
                at_millis: u.at_millis,
            })
            .collect(),
        pulses: read
            .pulses
            .into_iter()
            .map(|p| LightPulseRecord {
                from: p.from.to_owned(),
                to: p.to.to_owned(),
                at_millis: p.at_millis,
            })
            .collect(),
        memory: read
            .memory
            .into_iter()
            .map(|m| SignalTaskMemoryRecord {
                task: m.task.to_owned(),
                parse: match m.parse {
                    Parse::Unbanked => SwarmParse::Unbanked,
                    Parse::Parsing => SwarmParse::Parsing,
                    Parse::Parsed => SwarmParse::Parsed,
                },
                released: m.released.into_iter().map(str::to_owned).collect(),
            })
            .collect(),
        bursts: read
            .bursts
            .into_iter()
            .map(|b| LightBurstRecord {
                task: b.task.to_owned(),
                at_millis: b.at_millis,
            })
            .collect(),
    }
}
