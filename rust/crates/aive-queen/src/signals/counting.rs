//! What the queen can count in a run with no model: the basis of her "I noticed", of her sense that the swarm stands
//! still, and of the notes on a step that is slow or was stopped at its allowance.

use std::collections::HashSet;

use serde::{Deserialize, Serialize};

use super::{Link, Note, Swarm, TaskRun};
use crate::nanny::{self, blank};
use crate::text::{line, note_id};

/// A step's name, or another short value used inside a sentence.
pub(super) fn slot(raw: &str) -> String {
    line(raw, 40)
}

/// Something counted in the run. `task_id` is the step it is about.
#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
#[serde(tag = "kind", rename_all_fields = "camelCase")]
pub(crate) enum Signal {
    /// A step failed this many times and is not done.
    RepeatedFailure {
        task_id: String,
        failed_attempts: i64,
    },
    /// A step moved to another Source after its own failed, and is not done.
    FailedOver { task_id: String },
    /// A role used this much of its token budget and has steps left.
    BudgetBurn {
        task_id: String,
        role_name: String,
        percent: i64,
        /// The role's name as the keeper reads it.
        #[serde(default)]
        role_label: String,
    },
    /// Nothing has moved for this long, nothing waits on the keeper and no creature works; the step is the first open one.
    Stalled { task_id: String, minutes: i64 },
    /// This many steps are blocked for the same reason; the step is the first of them.
    RepeatedBlock {
        task_id: String,
        code: String,
        steps: i64,
    },
    /// The known cost is this much of the run's allowance while many steps are still to do; it is about the whole run.
    CostPace {
        task_id: String,
        percent: i64,
        cap_usd: String,
    },
    /// The Nanny's report waits on its review before anything is frozen; the step is hers.
    NannyPending { task_id: String },
}

/// The run's allowance: its amount, and as the app writes money.
#[derive(Deserialize)]
pub(crate) struct Cap {
    usd: f64,
    text: String,
}

/// What a sighting of a run says.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Sighting {
    run_id: String,
    fingerprint: String,
    first_seen_at_epoch_millis: i64,
}

/// A run noted against what was seen before.
#[derive(Deserialize)]
pub(crate) struct Observing {
    sightings: Vec<Sighting>,
    swarm: Swarm,
}

/// The new sighting: which of the old ones are kept, and the fingerprint to add.
#[derive(Serialize, Debug, PartialEq, Eq)]
pub(crate) struct Observed {
    keep: Vec<usize>,
    fingerprint: String,
}

/// The run's progress as a short id: each step's status and attempt. The same progress gives the same id.
pub(crate) fn fingerprint(swarm: &Swarm) -> String {
    let progress: Vec<String> = swarm
        .steps
        .iter()
        .map(|step| {
            swarm.run.task(&step.id).map_or_else(
                || "-".to_owned(),
                |task| format!("{}{}", task.status, task.attempt),
            )
        })
        .collect();
    note_id(&[swarm.run.id.as_str(), &progress.join(",")])
}

/// The most runs she keeps a sighting of.
const SIGHTINGS_KEPT: usize = 64;

/// A new first-seen time when the run's progress changed, one per run; None when it did not.
pub(crate) fn observe(observing: &Observing) -> Option<Observed> {
    let fingerprint = fingerprint(&observing.swarm);
    let run_id = &observing.swarm.run.id;
    let mine = observing.sightings.iter().find(|s| &s.run_id == run_id);
    if mine.is_some_and(|s| s.fingerprint == fingerprint) {
        return None;
    }
    let mut keep: Vec<usize> = (0..observing.sightings.len())
        .filter(|&i| &observing.sightings[i].run_id != run_id)
        .collect();
    keep.drain(..(keep.len() + 1).saturating_sub(SIGHTINGS_KEPT));
    Some(Observed { keep, fingerprint })
}

/// What a stall is asked with.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Stalling {
    sightings: Vec<Sighting>,
    swarm: Swarm,
    now: i64,
    stall_millis: i64,
}

/// Whole minutes the run has been unchanged, or None when it is not stalled: under way, not rested or frozen or stopped,
/// nothing waits on the keeper, no creature is working, and it has been the same since she first saw it for long enough.
pub(crate) fn stalled_minutes(ask: &Stalling) -> Option<i64> {
    let run = &ask.swarm.run;
    if run.status != "Running" || run.global_pause || run.spend_pause || run.keeper_pause {
        return None;
    }
    if run
        .task_runs
        .iter()
        .any(|task| task.needs_you || working(task))
    {
        return None;
    }
    let now = fingerprint(&ask.swarm);
    let seen = ask
        .sightings
        .iter()
        .find(|s| s.run_id == run.id && s.fingerprint == now)?;
    let idle = ask.now.wrapping_sub(seen.first_seen_at_epoch_millis);
    (idle >= ask.stall_millis).then_some(idle / 60_000)
}

/// Whether a creature is at work on it.
pub(super) fn working(task: &TaskRun) -> bool {
    matches!(task.status.as_str(), "Running" | "Planning" | "Verifying")
}

/// The share of a role's budget at which she says it is running low.
pub(crate) const BUDGET_BURN_PERCENT: i64 = 80;

/// The failed attempts of one step from which she says it keeps failing.
pub(crate) const FAILED_ATTEMPTS: i64 = 2;

/// The steps blocked for one reason from which she says one fix may free them all.
pub(crate) const BLOCKED_STEPS: i64 = 2;

/// Attempts that failed: those that were not a failover or a spend hold, less the one still under way.
fn failed_attempts(task: &TaskRun) -> i64 {
    let used = task
        .attempt
        .saturating_sub(task.failed_providers)
        .saturating_sub(task.held_attempts)
        .max(1);
    let current = i64::from(!matches!(task.status.as_str(), "Escalated" | "Failed"));
    (used - current).max(0)
}

/// [`failed_attempts`] of each, in order.
pub(crate) fn failed_each(tasks: &[TaskRun]) -> Vec<i64> {
    tasks.iter().map(failed_attempts).collect()
}

/// What the signals are asked with.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Counting {
    swarm: Swarm,
    stalled_for_minutes: Option<i64>,
    /// The run's allowance, for the cost pace; none raises none.
    run_cap: Option<Cap>,
    scene: nanny::Scene,
}

pub(crate) fn signals_of(ask: &Counting) -> Vec<Signal> {
    signals(
        &ask.swarm,
        ask.stalled_for_minutes,
        ask.run_cap.as_ref(),
        &ask.scene,
    )
}

/// The signals in the run, in plan order. A step that already waits on the keeper (it has its own row) raises none, and
/// held attempts are not failures.
pub(super) fn signals(
    swarm: &Swarm,
    stalled_for_minutes: Option<i64>,
    cap: Option<&Cap>,
    scene: &nanny::Scene,
) -> Vec<Signal> {
    let mut found = Vec::new();
    let mut burned = HashSet::new();
    for step in &swarm.steps {
        let Some(task) = swarm.run.task(&step.id) else {
            continue;
        };
        if matches!(task.status.as_str(), "Completed" | "Cancelled")
            || task.needs_you
            || task.held_for_budget
        {
            continue;
        }
        let failed = failed_attempts(task);
        if failed >= swarm.limits.failed_attempts.unwrap_or(FAILED_ATTEMPTS) {
            found.push(Signal::RepeatedFailure {
                task_id: step.id.clone(),
                failed_attempts: failed,
            });
        }
        if task.failed_providers > 0 {
            found.push(Signal::FailedOver {
                task_id: step.id.clone(),
            });
        }
        let role = task
            .assigned_role_id
            .as_ref()
            .or(step.role_id.as_ref())
            .and_then(|id| swarm.role(id));
        let Some((role, budget)) = role.and_then(|role| Some((role, role.budget?))) else {
            continue;
        };
        if budget > 0 && burned.insert(role.id.as_str()) {
            let percent = i64::from((swarm.spent_by(&role.id).wrapping_mul(100) / budget) as i32);
            if percent >= swarm.limits.budget_percent.unwrap_or(BUDGET_BURN_PERCENT) {
                found.push(Signal::BudgetBurn {
                    task_id: step.id.clone(),
                    role_name: role.name.clone(),
                    percent: percent.min(999),
                    role_label: role.label.clone(),
                });
            }
        }
    }
    found.extend(repeated_block(swarm));
    if let Some(minutes) = stalled_for_minutes {
        let open = swarm.steps.iter().find(|step| {
            !matches!(
                swarm.run.status_of(&step.id),
                Some("Completed" | "Cancelled")
            )
        });
        found.push(Signal::Stalled {
            task_id: open.map_or_else(String::new, |step| step.id.clone()),
            minutes,
        });
    }
    found.extend(cap.and_then(|cap| cost_pace(swarm, cap)));
    found.extend(nanny_pending(swarm, scene));
    found
}

/// The same reason blocking two or more steps (or the number set): one fix may free them all.
fn repeated_block(swarm: &Swarm) -> Option<Signal> {
    // By reason, in the order each was first met.
    let mut reasons: Vec<(&str, &str, i64)> = Vec::new();
    for step in &swarm.steps {
        let Some(task) = swarm.run.task(&step.id).filter(|t| t.status == "Blocked") else {
            continue;
        };
        let Some(code) = task.blocking_code.as_deref() else {
            continue;
        };
        match reasons.iter_mut().find(|(known, _, _)| *known == code) {
            Some(reason) => reason.2 += 1,
            None => reasons.push((code, &step.id, 1)),
        }
    }
    reasons
        .into_iter()
        .find(|(code, _, steps)| {
            !blank(code) && *steps >= swarm.limits.blocked_steps.unwrap_or(BLOCKED_STEPS)
        })
        .map(|(code, first, steps)| Signal::RepeatedBlock {
            task_id: first.to_owned(),
            code: code.to_owned(),
            steps,
        })
}

pub(crate) const COST_PACE_PERCENT: i64 = 70;
pub(crate) const COST_PACE_STEPS_LEFT_PERCENT: i64 = 40;

/// The run's known cost is close to its allowance while many steps are still to do. None once it is reached (the stop
/// speaks then).
pub(super) fn cost_pace(swarm: &Swarm, cap: &Cap) -> Option<Signal> {
    let total = swarm.steps.len();
    if total == 0 {
        return None;
    }
    let cost = swarm.run.known_cost_usd;
    if cost >= cap.usd {
        return None;
    }
    let percent = i64::from((cost * 100.0 / cap.usd) as i32);
    let left = swarm
        .steps
        .iter()
        .filter(|step| {
            !matches!(
                swarm.run.status_of(&step.id),
                Some("Completed" | "Cancelled")
            )
        })
        .count();
    let pace = swarm.limits.cost_pace_percent.unwrap_or(COST_PACE_PERCENT);
    let steps_left = swarm
        .limits
        .steps_left_percent
        .unwrap_or(COST_PACE_STEPS_LEFT_PERCENT);
    let count = |n: usize| i64::try_from(n).unwrap_or(i64::MAX / 100);
    if percent < pace || count(left) * 100 < count(total) * steps_left {
        return None;
    }
    Some(Signal::CostPace {
        task_id: String::new(),
        percent,
        cap_usd: cap.text.clone(),
    })
}

/// The Nanny's report waits on its review and the keeper has not rested the swarm. None without a Nanny, in any other
/// phase, or once rested.
pub(super) fn nanny_pending(swarm: &Swarm, scene: &nanny::Scene) -> Option<Signal> {
    if swarm.run.keeper_pause || nanny::phase(scene) != nanny::Phase::AwaitingReview {
        return None;
    }
    let step = swarm
        .steps
        .iter()
        .find(|step| step.role_id.as_deref() == Some(nanny::NANNY_ROLE));
    Some(Signal::NannyPending {
        task_id: step.map_or_else(String::new, |step| step.id.clone()),
    })
}

/// One note per step that was stopped because it used its whole token allowance: what it used, what it was allowed, and
/// that it was not tried again. Said at every level, since it explains why a step did not finish.
pub(crate) fn step_allowance_notes(swarm: &Swarm) -> Vec<Note> {
    swarm
        .steps
        .iter()
        .enumerate()
        .filter_map(|(at, step)| {
            let task = swarm.run.task(&step.id)?;
            if !task.stopped_at_allowance || !matches!(task.status.as_str(), "Failed" | "Escalated")
            {
                return None;
            }
            let allowance = step.allowance?;
            Some(Note {
                id: note_id(&[
                    swarm.run.id.as_str(),
                    "watch",
                    "stepallowance",
                    &step.id,
                    &task.attempt.to_string(),
                ]),
                voice: "StepAllowanceStopped",
                args: vec![
                    (at + 1).to_string(),
                    slot(&step.name),
                    task.tokens_used.to_string(),
                    allowance.to_string(),
                ],
                link: Link::creature(&step.id, "Work"),
                ..Note::default()
            })
        })
        .collect()
}

/// One note per creature that has passed the time she allowed and is still working, or was stopped for it and is going
/// again (an Escalation has its own row and sentence).
pub(super) fn slow_notes(swarm: &Swarm) -> Vec<Note> {
    swarm
        .steps
        .iter()
        .enumerate()
        .filter_map(|(at, step)| {
            let task = swarm.run.task(&step.id)?;
            let number = (at + 1).to_string();
            let terminal = matches!(
                task.status.as_str(),
                "Completed" | "Failed" | "Escalated" | "Cancelled"
            );
            if task.timed_out_attempts > 0 && !terminal {
                return Some(Note {
                    id: note_id(&[
                        swarm.run.id.as_str(),
                        "watch",
                        "timedout",
                        &step.id,
                        &task.timed_out_attempts.to_string(),
                    ]),
                    voice: "WatchTimedOut",
                    args: vec![
                        number,
                        slot(&step.name),
                        task.timed_out_attempts.to_string(),
                    ],
                    link: Link::creature(&step.id, "Work"),
                    ..Note::default()
                });
            }
            let allowed = task.slow_minutes?.to_string();
            Some(Note {
                id: note_id(&[
                    swarm.run.id.as_str(),
                    "watch",
                    "slow",
                    &step.id,
                    &task.attempt.to_string(),
                    &allowed,
                ]),
                voice: "WatchSlow",
                args: vec![number, slot(&step.name), allowed],
                link: Link::creature(&step.id, "Work"),
                ..Note::default()
            })
        })
        .collect()
}

/// What her "I noticed" line is asked with.
#[derive(Deserialize)]
pub(crate) struct Watching {
    swarm: Swarm,
    signals: Vec<Signal>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct HiveEchoing {
    /// Each creature's cumulative Echo, in hundredths.
    readings: Vec<i64>,
    /// How many different Sources can answer now.
    sources: i64,
    /// The Echo at which a creature is septic, in hundredths.
    septic: i64,
}

/// The whole hive's Echo, `0..=100`: half is how far its creatures have come to the septic line on average, half is how
/// few Sources can answer it (one Source or none: all of that half; two: half of it).
pub(crate) fn hive_echo(ask: &HiveEchoing) -> i64 {
    let own = if ask.readings.is_empty() || ask.septic <= 0 {
        0
    } else {
        (ask.readings.iter().sum::<i64>() / ask.readings.len() as i64 * 100 / ask.septic)
            .clamp(0, 100)
    };
    let narrow = 100 / ask.sources.max(1);
    (own + narrow) / 2
}

pub(crate) fn watch_of(ask: &Watching) -> Option<Note> {
    watch(&ask.swarm, &ask.signals)
}

/// How serious a signal is, the most first; None for those that have their voice elsewhere (her offer to raise the
/// allowance; the Nanny's relay).
fn seriousness(signal: &Signal) -> Option<u8> {
    match signal {
        Signal::RepeatedFailure { .. } => Some(0),
        Signal::RepeatedBlock { .. } => Some(1),
        Signal::Stalled { .. } => Some(2),
        Signal::BudgetBurn { .. } => Some(3),
        Signal::FailedOver { .. } => Some(4),
        Signal::CostPace { .. } | Signal::NannyPending { .. } => None,
    }
}

/// Her own "I noticed": at most one note, the most serious signal first (of equals, the first). Said only for a swarm
/// with no Nanny; with one, the Nanny's relay speaks and she does not claim those findings.
pub(super) fn watch(swarm: &Swarm, signals: &[Signal]) -> Option<Note> {
    let signal = signals
        .iter()
        .filter(|signal| seriousness(signal).is_some())
        .min_by_key(|signal| seriousness(signal))?;
    let run_id = swarm.run.id.as_str();
    let note = |parts: &[&str], voice, args, link| {
        let mut id = vec![run_id, "watch"];
        id.extend_from_slice(parts);
        Note {
            id: note_id(&id),
            voice,
            args,
            link,
            ..Note::default()
        }
    };
    let step = |id: &str| (swarm.number(id).to_string(), slot(swarm.name(id)));
    Some(match signal {
        Signal::RepeatedFailure {
            task_id,
            failed_attempts,
        } => {
            let (number, name) = step(task_id);
            note(
                &["failure", task_id],
                "WatchRepeatedFailure",
                vec![number, name, failed_attempts.to_string()],
                Link::creature(task_id, "Work"),
            )
        }
        Signal::BudgetBurn {
            task_id,
            role_name,
            percent,
            role_label,
        } => note(
            &["budget", role_name],
            "WatchBudget",
            vec![slot(role_label), percent.to_string()],
            Link::creature(task_id, "Mind"),
        ),
        Signal::RepeatedBlock {
            task_id,
            code,
            steps,
        } => note(
            &["block", code],
            "WatchRepeatedBlock",
            vec![
                steps.to_string(),
                slot(code),
                swarm.number(task_id).to_string(),
            ],
            Link::creature(task_id, "Needs"),
        ),
        Signal::Stalled { minutes, .. } => note(
            &["stalled", &fingerprint(swarm)],
            "WatchStalled",
            vec![minutes.to_string()],
            Link::of("Story", None),
        ),
        Signal::FailedOver { task_id } => {
            let (number, name) = step(task_id);
            note(
                &["failover", task_id],
                "WatchFailedOver",
                vec![number, name],
                Link::creature(task_id, "Mind"),
            )
        }
        Signal::CostPace { .. } | Signal::NannyPending { .. } => return None,
    })
}

#[cfg(test)]
mod tests {
    use super::super::fixtures::*;
    use super::super::Step;
    use super::*;
    use crate::nanny::fixtures::scene;

    /// A swarm with no Nanny of its own: the scene says nothing.
    fn quiet() -> nanny::Scene {
        serde_json::from_str(
            r#"{"steps":[],"run":{"id":"r1","status":"Running","frozen":false,"taskRuns":[]}}"#,
        )
        .expect("a scene")
    }

    fn counted(swarm: &Swarm) -> Vec<Signal> {
        signals(swarm, None, None, &quiet())
    }

    fn two(task_runs: Vec<TaskRun>) -> Swarm {
        swarm(&["a", "b"], task_runs)
    }

    fn failure(task_id: &str, failed_attempts: i64) -> Signal {
        Signal::RepeatedFailure {
            task_id: task_id.to_owned(),
            failed_attempts,
        }
    }

    #[test]
    fn two_failed_attempts_raise_a_repeated_failure_and_held_ones_do_not() {
        let failing = two(vec![attempts("a", "Running", 3), task_run("b", "Ready")]);
        assert_eq!(counted(&failing), [failure("a", 2)]);
        let held = two(vec![TaskRun {
            held_attempts: 2,
            ..attempts("a", "Running", 3)
        }]);
        assert!(counted(&held).is_empty());
    }

    #[test]
    fn a_failover_raises_a_source_signal_and_a_waiting_step_nothing() {
        let moved = two(vec![TaskRun {
            failed_providers: 1,
            ..attempts("a", "Running", 2)
        }]);
        assert_eq!(
            counted(&moved),
            [Signal::FailedOver {
                task_id: "a".to_owned()
            }]
        );
        let waiting = two(vec![TaskRun {
            needs_you: true,
            ..attempts("a", "Escalated", 3)
        }]);
        assert!(counted(&waiting).is_empty());
    }

    #[test]
    fn a_role_at_eighty_percent_of_its_budget_burns_it() {
        let mut burning = two(vec![task_run("a", "Running"), task_run("b", "Ready")]);
        burning.roles = vec![engineer(Some(1000))];
        burning.spent.insert("engineer".to_owned(), 850);
        assert_eq!(
            counted(&burning),
            [Signal::BudgetBurn {
                task_id: "a".to_owned(),
                role_name: "Engineer".to_owned(),
                percent: 85,
                role_label: "Engineer".to_owned(),
            }]
        );
        burning.spent.insert("engineer".to_owned(), 0);
        assert!(counted(&burning).is_empty());
    }

    #[test]
    fn a_cost_near_the_allowance_with_many_steps_left_is_a_pace() {
        let mut three = swarm(
            &["a", "b", "c"],
            vec![
                task_run("a", "Completed"),
                task_run("b", "Running"),
                task_run("c", "Blocked"),
            ],
        );
        three.run.known_cost_usd = 0.8;
        let cap = |usd| Cap {
            usd,
            text: "$1.00".to_owned(),
        };
        assert_eq!(
            signals(&three, None, Some(&cap(1.0)), &quiet()),
            [Signal::CostPace {
                task_id: String::new(),
                percent: 80,
                cap_usd: "$1.00".to_owned()
            }]
        );
        assert!(counted(&three).is_empty());
        assert!(signals(&three, None, Some(&cap(0.5)), &quiet()).is_empty());
    }

    #[test]
    fn i_noticed_is_said_at_most_once_and_the_most_serious_first() {
        let both = two(vec![
            TaskRun {
                failed_providers: 1,
                ..attempts("a", "Running", 2)
            },
            attempts("b", "Running", 4),
        ]);
        let note = watch(&both, &counted(&both)).expect("a note");
        assert_eq!(note.voice, "WatchRepeatedFailure");
        assert_eq!(note.args[0], "2");
        let silent = [
            Signal::CostPace {
                task_id: String::new(),
                percent: 80,
                cap_usd: "$1.00".to_owned(),
            },
            Signal::NannyPending {
                task_id: "n".to_owned(),
            },
        ];
        assert_eq!(watch(&both, &silent), None);
    }

    fn blocked(ids: &[&str]) -> Swarm {
        let tasks = ids
            .iter()
            .map(|id| TaskRun {
                blocking_code: Some("no-source".to_owned()),
                ..task_run(id, "Blocked")
            })
            .collect();
        swarm(&["a", "b", "c"], tasks)
    }

    #[test]
    fn a_stall_and_a_repeated_block_are_signals_and_said() {
        let two = blocked(&["a", "b"]);
        let found = signals(&two, Some(12), None, &quiet());
        assert!(found.contains(&Signal::RepeatedBlock {
            task_id: "a".to_owned(),
            code: "no-source".to_owned(),
            steps: 2
        }));
        let stall = Signal::Stalled {
            task_id: "a".to_owned(),
            minutes: 12,
        };
        assert!(found.contains(&stall));
        let said = watch(&two, &found).expect("a note");
        assert_eq!(said.voice, "WatchRepeatedBlock");
        assert_eq!(watch(&two, &[stall]).map(|n| n.voice), Some("WatchStalled"));
    }

    #[test]
    fn one_thing_noticed_keeps_one_id_however_its_count_moves() {
        let id = |swarm: &Swarm, signals: &[Signal]| watch(swarm, signals).expect("a note").id;
        let two = blocked(&["a", "b"]);
        let three = blocked(&["a", "b", "c"]);
        assert_eq!(id(&two, &counted(&two)), id(&three, &counted(&three)));
        let stall = |minutes| {
            [Signal::Stalled {
                task_id: "a".to_owned(),
                minutes,
            }]
        };
        assert_eq!(id(&two, &stall(10)), id(&two, &stall(11)));
        assert_eq!(id(&two, &[failure("a", 2)]), id(&two, &[failure("a", 3)]));
    }

    fn seen(swarm: &Swarm, at: i64) -> Sighting {
        Sighting {
            run_id: swarm.run.id.clone(),
            fingerprint: fingerprint(swarm),
            first_seen_at_epoch_millis: at,
        }
    }

    #[test]
    fn the_first_sighting_is_kept_and_progress_resets_it() {
        let still = blocked(&["a", "b"]);
        let mut observing = Observing {
            sightings: Vec::new(),
            swarm: blocked(&["a", "b"]),
        };
        assert!(observe(&observing).is_some_and(|o| o.keep.is_empty()));
        observing.sightings.push(seen(&still, 1000));
        assert_eq!(observe(&observing), None);
        observing.swarm = blocked(&["a"]);
        assert_eq!(
            observe(&observing),
            Some(Observed {
                keep: Vec::new(),
                fingerprint: fingerprint(&blocked(&["a"]))
            })
        );
    }

    #[test]
    fn only_the_newest_sightings_are_kept() {
        let observing = Observing {
            sightings: (0..70)
                .map(|i| Sighting {
                    run_id: format!("run{i}"),
                    fingerprint: String::new(),
                    first_seen_at_epoch_millis: 0,
                })
                .collect(),
            swarm: blocked(&["a"]),
        };
        let observed = observe(&observing).expect("a new sighting");
        assert_eq!(observed.keep.len(), 63);
        assert_eq!(observed.keep[0], 7);
    }

    #[test]
    fn only_a_still_run_with_nothing_working_or_waiting_is_stalled() {
        const STALL: i64 = 600_000;
        let minutes = |swarm: Swarm, now| {
            let sightings = vec![seen(&swarm, 0)];
            stalled_minutes(&Stalling {
                sightings,
                swarm,
                now,
                stall_millis: STALL,
            })
        };
        assert_eq!(minutes(blocked(&["a", "b"]), STALL - 1), None);
        assert_eq!(minutes(blocked(&["a", "b"]), STALL), Some(10));
        assert_eq!(
            minutes(two(vec![task_run("a", "Running")]), STALL * 3),
            None
        );
        let waiting = TaskRun {
            needs_you: true,
            ..task_run("a", "AwaitingApproval")
        };
        assert_eq!(minutes(two(vec![waiting]), STALL * 3), None);
        let mut done = blocked(&["a"]);
        done.run.status = "Completed".to_owned();
        assert_eq!(minutes(done, STALL * 3), None);
    }

    #[test]
    fn a_report_awaiting_review_is_pending_until_the_keeper_rests_the_swarm() {
        let mut asked = swarm(&["work"], Vec::new());
        asked.steps.push(Step {
            role_id: Some(nanny::NANNY_ROLE.to_owned()),
            ..step("nanny")
        });
        assert_eq!(
            nanny_pending(&asked, &scene(None)),
            Some(Signal::NannyPending {
                task_id: "nanny".to_owned()
            })
        );
        assert_eq!(nanny_pending(&asked, &scene(Some("pass"))), None);
        asked.run.keeper_pause = true;
        assert_eq!(nanny_pending(&asked, &scene(None)), None);
    }

    #[test]
    fn a_step_stopped_at_its_allowance_says_what_it_used() {
        let mut stopped = two(vec![TaskRun {
            stopped_at_allowance: true,
            tokens_used: 120,
            ..task_run("a", "Failed")
        }]);
        assert!(step_allowance_notes(&stopped).is_empty());
        stopped.steps[0].allowance = Some(100);
        assert_eq!(
            step_allowance_notes(&stopped)[0].args,
            ["1", "Task a", "120", "100"]
        );
    }

    #[test]
    fn a_slow_creature_and_a_timed_out_step_get_one_note_each() {
        let mut slow = two(vec![
            TaskRun {
                slow_minutes: Some(8),
                ..task_run("a", "Running")
            },
            TaskRun {
                timed_out_attempts: 1,
                ..attempts("b", "Running", 2)
            },
        ]);
        let notes = slow_notes(&slow);
        assert_eq!(notes[0].args, ["1", "Task a", "8"]);
        assert_eq!(notes[1].voice, "WatchTimedOut");
        slow.run.task_runs[1].status = "Escalated".to_owned();
        assert_eq!(slow_notes(&slow).len(), 1);
    }

    #[test]
    fn the_hive_echoes_more_the_fewer_sources_can_answer_it() {
        let echo = |readings: &[i64], sources: i64| {
            hive_echo(&HiveEchoing {
                readings: readings.to_vec(),
                sources,
                septic: 8_500,
            })
        };
        assert_eq!(echo(&[], 1), 50);
        assert_eq!(echo(&[], 2), 25);
        assert_eq!(echo(&[], 10), 5);
        assert_eq!(echo(&[], 0), 50);
        assert_eq!(echo(&[8_500], 1), 100);
        assert_eq!(echo(&[10_000, 10_000], 5), 60);
        assert_eq!(echo(&[0, 8_500], 4), 37);
    }
}
