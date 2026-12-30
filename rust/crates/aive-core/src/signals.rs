//! What a run's own records say to the hive's light: which stored memories its requests carried, which outputs reached whom, where each
//! task's context stands in the memory layer, what each task's work released there, and which tasks have burst. [`read_signals`] answers all
//! of it from one flat set of facts, once per change of the run; [`crate::live`] turns the answer into light, once per frame.
//!
//! Every signal is a pure function of the records, so light means something happened. Missing evidence is no signal: a replayed report, one
//! from an old session or one of a task that has gone back to Ready says nothing.
//!
//! The delivery rule here is Kotlin's `artifactDelivered` (`CreatureNeeds.kt`), which stays there for Echo, trophic support and the reviewer's
//! pollen: they need its "unknown" apart from its "no", and the light needs only its "yes". `NativeRunSignalsTest` holds the two together.

use crate::live::Parse;
use std::collections::{BTreeMap, BTreeSet};

/// The part of a task's status the signals turn on.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TaskState {
    /// Waiting to start (again): its earlier session's reports no longer count.
    Ready,
    /// Finished.
    Completed,
    /// Any other.
    Other,
}

/// An artifact a task holds.
#[derive(Clone, Copy, Debug)]
pub struct ArtifactIn<'a> {
    /// Its id.
    pub id: &'a str,
    /// The task's current run made it and it has text, so a provider could hand it over.
    pub deliverable: bool,
}

/// One task of the run.
#[derive(Clone, Debug)]
pub struct TaskIn<'a> {
    /// The task's id.
    pub id: &'a str,
    /// The id of its task run, which is how the memory layer names it.
    pub task_run: &'a str,
    /// Its status.
    pub state: TaskState,
    /// The provider it is assigned to.
    pub provider: Option<&'a str>,
    /// Its current provider session.
    pub session: Option<&'a str>,
    /// The tasks it takes input from.
    pub depends_on: Vec<&'a str>,
    /// What it made.
    pub artifacts: Vec<ArtifactIn<'a>>,
}

/// One usage report of the run.
#[derive(Clone, Debug)]
pub struct ReportIn<'a> {
    /// The task it is about.
    pub task: &'a str,
    /// The provider that reported.
    pub provider: &'a str,
    /// The session it reported on.
    pub session: &'a str,
    /// When, in epoch milliseconds.
    pub at_millis: i64,
    /// A replayed habit, not a model's request.
    pub replayed: bool,
    /// The artifacts the request carried.
    pub artifacts: Vec<&'a str>,
    /// The memory addresses the request carried.
    pub memory: Vec<&'a str>,
}

/// A task's completion in the run's journal.
#[derive(Clone, Copy, Debug)]
pub struct FinishIn<'a> {
    /// The task.
    pub task: &'a str,
    /// When, in epoch milliseconds.
    pub at_millis: i64,
}

/// An episode the memory layer banked.
#[derive(Clone, Copy, Debug)]
pub struct EpisodeIn<'a> {
    /// Its id.
    pub id: &'a str,
    /// The task run that made it.
    pub task_run: &'a str,
    /// Still waiting to be consolidated.
    pub queued: bool,
}

/// A note of the memory web.
#[derive(Clone, Debug)]
pub struct NoteIn<'a> {
    /// Its id.
    pub id: &'a str,
    /// When it was recorded, in epoch milliseconds.
    pub created_millis: i64,
    /// What it was made from: `<episode id> (<session id>)`, or the bare id.
    pub sources: Vec<&'a str>,
}

/// What the memory layer holds of the run.
#[derive(Clone, Debug, Default)]
pub struct MemoryIn<'a> {
    /// The episodes its tasks made.
    pub episodes: Vec<EpisodeIn<'a>>,
    /// The notes made from those.
    pub notes: Vec<NoteIn<'a>>,
}

/// The run's facts.
#[derive(Clone, Debug, Default)]
pub struct RunFacts<'a> {
    /// Its tasks.
    pub tasks: Vec<TaskIn<'a>>,
    /// Its usage reports.
    pub reports: Vec<ReportIn<'a>>,
    /// Its completions, in the journal's order.
    pub finishes: Vec<FinishIn<'a>>,
    /// Its memory; `None` until it has been read, and then no task has a parse, a release or a burst.
    pub memory: Option<MemoryIn<'a>>,
}

/// A stored memory whose text a task's successful request carried.
#[derive(Clone, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub struct Use<'a> {
    /// When it was reported.
    pub at_millis: i64,
    /// The memory's node in the web.
    pub spore: String,
    /// The task whose request carried it.
    pub task: &'a str,
}

/// One task's output reached another's successful request.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub struct Pulse<'a> {
    /// The first report that carried any of the sender's artifacts.
    pub at_millis: i64,
    /// The sender.
    pub from: &'a str,
    /// The receiver.
    pub to: &'a str,
}

/// What the memory layer has of one task.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TaskMemory<'a> {
    /// The task.
    pub task: &'a str,
    /// Where its context stands.
    pub parse: Parse,
    /// The notes made from its own work, in the order they came in.
    pub released: Vec<&'a str>,
}

/// A task finished and all its context has been parsed.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub struct Burst<'a> {
    /// The later of its finish and the recording of its last note, so it never precedes its spores.
    pub at_millis: i64,
    /// The task.
    pub task: &'a str,
}

/// Everything the run's records say to the light.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct RunSignals<'a> {
    /// Memories in use, by time, then node, then task.
    pub uses: Vec<Use<'a>>,
    /// Deliveries, by time, then sender, then receiver.
    pub pulses: Vec<Pulse<'a>>,
    /// Every task's memory, in the tasks' order.
    pub memory: Vec<TaskMemory<'a>>,
    /// Bursts, one per task at most, by time, then task.
    pub bursts: Vec<Burst<'a>>,
}

/// The web node a recall address names: `memory-node:<id>` is drawn as `node:<id>`.
fn spore_of_address(address: &str) -> Option<String> {
    let id = address.strip_prefix("memory-node:")?;
    (!id.trim().is_empty()).then(|| format!("node:{id}"))
}

/// Reads every signal of the run.
pub fn read_signals<'a>(facts: &RunFacts<'a>) -> RunSignals<'a> {
    let tasks: BTreeMap<&str, &TaskIn<'a>> = facts.tasks.iter().map(|t| (t.id, t)).collect();
    // The reports that are evidence: a model's request, by the task's current provider session.
    let mut evidence: BTreeMap<&str, Vec<&ReportIn<'a>>> = BTreeMap::new();
    for report in facts.reports.iter().filter(|r| !r.replayed) {
        let current = tasks.get(report.task).is_some_and(|task| {
            task.state != TaskState::Ready
                && task.provider == Some(report.provider)
                && task.session == Some(report.session)
        });
        if current {
            evidence.entry(report.task).or_default().push(report);
        }
    }
    let memory = facts.memory.as_ref().map(|m| task_memory(&facts.tasks, m));
    let (memory, bursts) = match memory {
        Some(read) => {
            let bursts = bursts(&facts.finishes, &tasks, &read);
            (read.into_iter().map(|(m, _)| m).collect(), bursts)
        }
        None => (Vec::new(), Vec::new()),
    };
    RunSignals {
        uses: uses(&evidence),
        pulses: pulses(&facts.tasks, &tasks, &evidence),
        memory,
        bursts,
    }
}

/// One use per node per report, whatever kind of note it is.
fn uses<'a>(evidence: &BTreeMap<&str, Vec<&ReportIn<'a>>>) -> Vec<Use<'a>> {
    let mut uses = Vec::new();
    for report in evidence.values().flatten() {
        let spores: BTreeSet<String> = report
            .memory
            .iter()
            .filter_map(|a| spore_of_address(a))
            .collect();
        uses.extend(spores.into_iter().map(|spore| Use {
            at_millis: report.at_millis,
            spore,
            task: report.task,
        }));
    }
    uses.sort_unstable();
    uses
}

/// One pulse per dependency whose finished producer's text reached its consumer.
fn pulses<'a>(
    consumers: &[TaskIn<'a>],
    tasks: &BTreeMap<&str, &TaskIn<'a>>,
    evidence: &BTreeMap<&str, Vec<&ReportIn<'a>>>,
) -> Vec<Pulse<'a>> {
    let mut pulses = Vec::new();
    for consumer in consumers {
        let Some(reports) = evidence.get(consumer.id) else {
            continue;
        };
        for source in consumer.depends_on.iter().filter_map(|id| tasks.get(id)) {
            if source.state != TaskState::Completed {
                continue;
            }
            // Only a deliverable artifact shows a delivery; the pulse is then at the first report that carried any of the producer's.
            let carries = |report: &ReportIn<'_>, deliverable_only: bool| {
                source.artifacts.iter().any(|a| {
                    (a.deliverable || !deliverable_only) && report.artifacts.contains(&a.id)
                })
            };
            if !reports.iter().any(|r| carries(r, true)) {
                continue;
            }
            let first = reports
                .iter()
                .filter(|r| carries(r, false))
                .map(|r| r.at_millis)
                .min();
            pulses.extend(first.map(|at_millis| Pulse {
                at_millis,
                from: source.id,
                to: consumer.id,
            }));
        }
    }
    pulses.sort_unstable();
    pulses
}

/// Each task's memory, with when the last of its notes was recorded. Linked through the episode's task run, never by time or proximity.
fn task_memory<'a>(
    tasks: &[TaskIn<'a>],
    memory: &MemoryIn<'a>,
) -> Vec<(TaskMemory<'a>, Option<i64>)> {
    let mut queued: BTreeMap<&str, bool> = BTreeMap::new();
    let mut makers: BTreeMap<&str, BTreeSet<&str>> = BTreeMap::new();
    for episode in &memory.episodes {
        *queued.entry(episode.task_run).or_default() |= episode.queued;
        makers
            .entry(episode.id)
            .or_default()
            .insert(episode.task_run);
    }
    let mut released: BTreeMap<&str, Vec<&NoteIn<'a>>> = BTreeMap::new();
    for note in &memory.notes {
        let runs: BTreeSet<&str> = note
            .id
            .strip_prefix("episode:")
            .into_iter()
            .chain(note.sources.iter().flat_map(|s| episodes_of_source(s)))
            .filter_map(|episode| makers.get(episode))
            .flatten()
            .copied()
            .collect();
        for run in runs {
            released.entry(run).or_default().push(note);
        }
    }
    tasks
        .iter()
        .map(|task| {
            let notes = released
                .get(task.task_run)
                .map(Vec::as_slice)
                .unwrap_or_default();
            let read = TaskMemory {
                task: task.id,
                parse: match queued.get(task.task_run) {
                    None => Parse::Unbanked,
                    Some(true) => Parse::Parsing,
                    Some(false) => Parse::Parsed,
                },
                released: notes.iter().map(|n| n.id).collect(),
            };
            (read, notes.iter().map(|n| n.created_millis).max())
        })
        .collect()
}

/// The episode ids a note's source may name: the bare id, or what stands before a ` (<session id>)`.
fn episodes_of_source(source: &str) -> impl Iterator<Item = &str> {
    std::iter::once(source).chain(source.match_indices(" (").map(|(at, _)| &source[..at]))
}

/// A completed task bursts once none of its episodes is still queued, so the spores it releases are all of them. One with no banked episode
/// does not wait. A second completion of the same task adds nothing.
fn bursts<'a>(
    finishes: &[FinishIn<'a>],
    tasks: &BTreeMap<&str, &TaskIn<'a>>,
    memory: &[(TaskMemory<'a>, Option<i64>)],
) -> Vec<Burst<'a>> {
    let memory: BTreeMap<&str, (Parse, Option<i64>)> = memory
        .iter()
        .map(|(read, last)| (read.task, (read.parse, *last)))
        .collect();
    let mut burst = BTreeSet::new();
    let mut bursts = Vec::new();
    for finish in finishes {
        let completed = tasks
            .get(finish.task)
            .is_some_and(|t| t.state == TaskState::Completed);
        let Some((parse, last_note)) = memory.get(finish.task) else {
            continue;
        };
        if completed && *parse != Parse::Parsing && burst.insert(finish.task) {
            bursts.push(Burst {
                at_millis: last_note.map_or(finish.at_millis, |at| at.max(finish.at_millis)),
                task: finish.task,
            });
        }
    }
    bursts.sort_unstable();
    bursts
}

#[cfg(test)]
mod tests {
    use super::*;

    /// `check` depends on `build`; both have finished, each with one text artifact `a-<id>` and a session `s-<id>` at provider `p`.
    fn run() -> RunFacts<'static> {
        let task = |id, task_run, session, depends_on, artifact| TaskIn {
            id,
            task_run,
            state: TaskState::Completed,
            provider: Some("p"),
            session: Some(session),
            depends_on,
            artifacts: vec![ArtifactIn {
                id: artifact,
                deliverable: true,
            }],
        };
        RunFacts {
            tasks: vec![
                task("build", "tr-build", "s-build", vec![], "a-build"),
                task("check", "tr-check", "s-check", vec!["build"], "a-check"),
            ],
            ..RunFacts::default()
        }
    }

    fn report(task: &'static str, at_millis: i64) -> ReportIn<'static> {
        ReportIn {
            task,
            provider: "p",
            session: if task == "build" {
                "s-build"
            } else {
                "s-check"
            },
            at_millis,
            replayed: false,
            artifacts: vec![],
            memory: vec![],
        }
    }

    fn carrying(at_millis: i64, artifacts: &[&'static str]) -> ReportIn<'static> {
        ReportIn {
            artifacts: artifacts.to_vec(),
            ..report("check", at_millis)
        }
    }

    fn recalling(task: &'static str, at_millis: i64, memory: &[&'static str]) -> ReportIn<'static> {
        ReportIn {
            memory: memory.to_vec(),
            ..report(task, at_millis)
        }
    }

    fn episode(id: &'static str, task_run: &'static str, queued: bool) -> EpisodeIn<'static> {
        EpisodeIn {
            id,
            task_run,
            queued,
        }
    }

    fn note(id: &'static str, created_millis: i64, sources: &[&'static str]) -> NoteIn<'static> {
        NoteIn {
            id,
            created_millis,
            sources: sources.to_vec(),
        }
    }

    fn finished(at_millis: i64, memory: MemoryIn<'static>) -> RunFacts<'static> {
        RunFacts {
            finishes: vec![FinishIn {
                task: "build",
                at_millis,
            }],
            memory: Some(memory),
            ..run()
        }
    }

    #[test]
    fn carried_memory_of_every_kind_is_used_and_an_unreported_one_is_not() {
        let facts = RunFacts {
            reports: vec![
                recalling(
                    "check",
                    5_000,
                    &[
                        "memory-node:tag-1",
                        "memory-node:sum-2",
                        "memory-node:tag-1",
                    ],
                ),
                report("build", 1_000),
                recalling(
                    "build",
                    1_000,
                    &["artifact:x", "memory-node:", "memory-node: "],
                ),
            ],
            ..run()
        };
        let uses = read_signals(&facts).uses;
        let seen: Vec<_> = uses
            .iter()
            .map(|u| (u.at_millis, u.spore.as_str(), u.task))
            .collect();
        assert_eq!(
            seen,
            [
                (5_000, "node:sum-2", "check"),
                (5_000, "node:tag-1", "check")
            ]
        );
    }

    #[test]
    fn uses_come_by_time_then_node_then_task() {
        let facts = RunFacts {
            reports: vec![
                recalling("check", 2, &["memory-node:a"]),
                recalling("check", 1, &["memory-node:b", "memory-node:a"]),
                recalling("build", 1, &["memory-node:b"]),
            ],
            ..run()
        };
        let uses = read_signals(&facts).uses;
        let seen: Vec<_> = uses
            .iter()
            .map(|u| (u.at_millis, u.spore.as_str(), u.task))
            .collect();
        assert_eq!(
            seen,
            [
                (1, "node:a", "check"),
                (1, "node:b", "build"),
                (1, "node:b", "check"),
                (2, "node:a", "check")
            ]
        );
    }

    #[test]
    fn a_replay_an_old_session_a_ready_task_and_a_strangers_report_say_nothing() {
        let good = ReportIn {
            memory: vec!["memory-node:m"],
            ..carrying(1, &["a-build"])
        };
        let read = |facts: &RunFacts<'static>| {
            let signals = read_signals(facts);
            (signals.uses.len(), signals.pulses.len())
        };
        let with = |report| RunFacts {
            reports: vec![report],
            ..run()
        };
        assert_eq!(read(&with(good.clone())), (1, 1));
        for silent in [
            ReportIn {
                replayed: true,
                ..good.clone()
            },
            ReportIn {
                session: "older",
                ..good.clone()
            },
            ReportIn {
                provider: "other",
                ..good.clone()
            },
            ReportIn {
                task: "nobody",
                ..good.clone()
            },
        ] {
            assert_eq!(read(&with(silent)), (0, 0));
        }
        let mut ready = with(good.clone());
        ready.tasks[1].state = TaskState::Ready;
        assert_eq!(read(&ready), (0, 0));
        let mut unassigned = with(good);
        unassigned.tasks[1].session = None;
        assert_eq!(read(&unassigned), (0, 0));
    }

    #[test]
    fn a_delivery_is_a_pulse_from_the_sender_to_the_receiver() {
        let pulses = |facts: RunFacts<'static>| read_signals(&facts).pulses;
        let with = |reports| RunFacts { reports, ..run() };
        assert_eq!(
            pulses(with(vec![carrying(7_000, &["a-build"])])),
            [Pulse {
                at_millis: 7_000,
                from: "build",
                to: "check"
            }]
        );
        assert!(pulses(with(vec![carrying(7_000, &[])])).is_empty());
        assert!(pulses(with(vec![carrying(7_000, &["unrelated"])])).is_empty());
        // A producer that has not finished has delivered nothing yet, whatever a report carried.
        let mut unfinished = with(vec![carrying(7_000, &["a-build"])]);
        unfinished.tasks[0].state = TaskState::Other;
        assert!(pulses(unfinished).is_empty());
    }

    #[test]
    fn a_pulse_needs_text_and_is_at_the_first_report_that_carried_any_of_the_senders_work() {
        let mut facts = RunFacts {
            reports: vec![
                carrying(9_000, &["a-build"]),
                carrying(8_000, &["a-link"]),
                carrying(1_000, &["unrelated"]),
            ],
            ..run()
        };
        facts.tasks[0].artifacts.push(ArtifactIn {
            id: "a-link",
            deliverable: false,
        });
        assert_eq!(read_signals(&facts).pulses[0].at_millis, 8_000);
        facts.reports.remove(0);
        assert!(read_signals(&facts).pulses.is_empty());
    }

    #[test]
    fn a_finish_bursts_and_releases_only_the_spores_made_from_its_own_work() {
        let notes = vec![
            note("episode:ep-1", 1, &[]),
            note("node:own", 1, &["ep-1 (sess)"]),
            note("node:bare", 1, &["ep-1"]),
            note("node:theirs", 1, &["ep-2 (sess)"]),
            note("node:near", 1, &["ep-10", "ep-1(sess)"]),
            note("node:stray", 1, &[]),
        ];
        let mut facts = finished(
            9_000,
            MemoryIn {
                episodes: vec![
                    episode("ep-1", "tr-build", false),
                    episode("ep-2", "tr-check", false),
                ],
                notes,
            },
        );
        let signals = read_signals(&facts);
        assert_eq!(
            signals.bursts,
            [Burst {
                at_millis: 9_000,
                task: "build"
            }]
        );
        assert_eq!(
            signals.memory[0].released,
            ["episode:ep-1", "node:own", "node:bare"]
        );
        assert_eq!(signals.memory[1].released, ["node:theirs"]);
        // A completion of a task the run does not show as completed bursts nothing.
        facts.tasks[0].state = TaskState::Other;
        assert!(read_signals(&facts).bursts.is_empty());
    }

    #[test]
    fn a_note_made_from_two_tasks_work_is_released_by_both_and_a_session_may_hold_a_bracket() {
        let facts = finished(
            1,
            MemoryIn {
                episodes: vec![
                    episode("ep-1", "tr-build", false),
                    episode("ep (2)", "tr-check", false),
                ],
                notes: vec![note("node:both", 1, &["ep-1 (a (b))", "ep (2) (sess)"])],
            },
        );
        for task in read_signals(&facts).memory {
            assert_eq!(task.released, ["node:both"], "{}", task.task);
        }
    }

    #[test]
    fn a_finish_waits_until_all_its_context_is_parsed_and_then_bursts_with_every_spore() {
        let memory = |queued| MemoryIn {
            episodes: vec![
                episode("ep-0", "tr-build", false),
                episode("ep-1", "tr-build", queued),
            ],
            notes: vec![
                note("episode:ep-1", 1, &[]),
                note("node:a", 20_000, &["ep-1"]),
                note("node:b", 25_000, &["ep-1"]),
            ],
        };
        let waiting = finished(9_000, memory(true));
        let waiting = read_signals(&waiting);
        assert_eq!(waiting.memory[0].parse, Parse::Parsing);
        assert!(waiting.bursts.is_empty());

        let done = finished(9_000, memory(false));
        let done = read_signals(&done);
        assert_eq!(done.memory[0].parse, Parse::Parsed);
        assert_eq!(
            done.memory[0].released,
            ["episode:ep-1", "node:a", "node:b"]
        );
        assert_eq!(done.bursts[0].at_millis, 25_000);
    }

    #[test]
    fn a_task_with_nothing_banked_bursts_at_its_finish_with_no_spores() {
        let facts = finished(9_000, MemoryIn::default());
        let signals = read_signals(&facts);
        assert_eq!(signals.memory[0].parse, Parse::Unbanked);
        assert!(signals.memory[0].released.is_empty());
        assert_eq!(signals.bursts[0].at_millis, 9_000);
    }

    #[test]
    fn until_the_memory_is_read_nothing_is_said_of_it() {
        let facts = RunFacts {
            memory: None,
            ..finished(9_000, MemoryIn::default())
        };
        let signals = read_signals(&facts);
        assert!(signals.memory.is_empty() && signals.bursts.is_empty());
    }

    #[test]
    fn a_task_bursts_once_and_bursts_come_by_time_then_task() {
        let finish = |task, at_millis| FinishIn { task, at_millis };
        let facts = RunFacts {
            finishes: vec![
                finish("check", 5),
                finish("build", 5),
                finish("check", 1),
                finish("nobody", 0),
            ],
            memory: Some(MemoryIn::default()),
            ..run()
        };
        let bursts = read_signals(&facts).bursts;
        let seen: Vec<_> = bursts.iter().map(|b| (b.at_millis, b.task)).collect();
        assert_eq!(seen, [(5, "build"), (5, "check")]);
    }
}
