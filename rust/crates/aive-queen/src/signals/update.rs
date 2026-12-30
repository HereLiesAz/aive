//! Everything the queen says about a run, in order: sentences on existing rows, then the Nanny's relay, her own "I
//! noticed", the digest of waits, and the one living status line last. A finished run gets its one finish note. It is
//! derived from what the run holds, so the same state gives the same notes, and nothing of it is stored.
//!
//! Some notes are made by other rules of hers (what is missing, the blockers, the Nanny's relay, the suggestions); the
//! app sends those by name only, and the answer says where each of them goes.

use serde::{Deserialize, Serialize};

use super::counting::{self, slot, working};
use super::{Link, Note, Swarm};
use crate::nanny;
use crate::text::note_id;

/// The one living status line: how far the swarm has got, who is working, and whether anything waits.
fn status_note(swarm: &Swarm, checking: bool) -> Note {
    let run = &swarm.run;
    let done = run.done().to_string();
    let total = swarm.steps.len().to_string();
    let clear = !run.task_runs.iter().any(|task| task.needs_you);
    let at_work = swarm
        .steps
        .iter()
        .find(|step| run.task(&step.id).is_some_and(working));
    let extra = checking.then_some("NannyChecking");
    // Neither the names of steps nor of roles are the keeper's own words: slots are bounded and stripped.
    let (voice, args) = match at_work {
        Some(step) => (
            if clear {
                "StatusWorkingClear"
            } else {
                "StatusWorking"
            },
            vec![
                done,
                total,
                swarm.number(&step.id).to_string(),
                slot(&step.name),
            ],
        ),
        None => (
            if clear {
                "StatusIdleClear"
            } else {
                "StatusIdle"
            },
            vec![done, total],
        ),
    };
    Note {
        id: note_id(&[
            run.id.as_str(),
            "status",
            voice,
            &args.join(","),
            extra.unwrap_or(""),
        ]),
        voice,
        args,
        extra,
        ..Note::default()
    }
}

/// What waits on the keeper, as one line: the count is the badge's own, and it leads to the first wait. None when nothing
/// waits.
fn waits_digest(swarm: &Swarm, count: i64) -> Option<Note> {
    if count == 0 {
        return None;
    }
    let run = &swarm.run;
    let first = swarm
        .steps
        .iter()
        .find(|step| run.task(&step.id).is_some_and(|task| task.needs_you))?;
    let key = first.inbox_key.as_deref()?;
    let kind = first.inbox_kind.as_deref().unwrap_or("TaskApproval");
    let count_said = count.to_string();
    Some(Note {
        id: note_id(&[run.id.as_str(), "waits", &count_said, key]),
        voice: if count == 1 { "WaitsOne" } else { "WaitsMany" },
        args: vec![
            count_said,
            kind.to_owned(),
            swarm.number(&first.id).to_string(),
        ],
        link: Link::of("Message", Some(key)),
        ..Note::default()
    })
}

/// What the digest is asked with.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Digest {
    swarm: Swarm,
    inbox_count: i64,
}

pub(crate) fn waits_digest_of(ask: &Digest) -> Option<Note> {
    waits_digest(&ask.swarm, ask.inbox_count)
}

/// Her sentence on a wait that is a failure or a spent budget: what the keeper's button will do.
fn wait_sentences(swarm: &Swarm) -> Vec<Note> {
    let run_id = swarm.run.id.as_str();
    swarm
        .steps
        .iter()
        .filter_map(|step| {
            let task = swarm.run.task(&step.id)?;
            let key = step.inbox_key.clone()?;
            let attempt = task.attempt.to_string();
            let id = |what| note_id(&[run_id, "wait", what, &step.id, &attempt]);
            if task.status == "Escalated" {
                return Some(Note {
                    id: id("escalation"),
                    voice: "WaitEscalation",
                    args: vec![
                        swarm.number(&step.id).to_string(),
                        slot(&step.name),
                        attempt.clone(),
                    ],
                    attached_to: Some(key),
                    ..Note::default()
                });
            }
            if !task.held_for_budget {
                return None;
            }
            let role = task.assigned_role_id.as_ref().or(step.role_id.as_ref());
            let name = role
                .and_then(|id| swarm.role(id))
                .map_or(step.name.as_str(), |role| role.name.as_str());
            let spent = role.map_or(0, |id| swarm.spent_by(id));
            Some(Note {
                id: id("budget"),
                voice: "WaitBudget",
                args: vec![slot(name), spent.to_string()],
                attached_to: Some(key),
                ..Note::default()
            })
        })
        .collect()
}

/// The stop an allowance made.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Spend {
    kind: String,
    unknown_cost: bool,
    /// The cap, as the app writes money.
    cap: String,
    /// What was spent, as the app writes money.
    spent: String,
    paused_at: i64,
    /// The Messages row of the stop.
    key: String,
}

/// Her sentence on the spend stop row.
fn allowance_note(run_id: &str, stop: &Spend) -> Note {
    let voice = if stop.unknown_cost {
        "AllowanceStopUnpriced"
    } else if stop.kind == "HourlySpend" {
        "AllowanceStopHour"
    } else {
        "AllowanceStopRun"
    };
    let mut args = vec![stop.cap.clone()];
    if !stop.unknown_cost {
        args.push(stop.spent.clone());
    }
    Note {
        id: note_id(&[run_id, "allowance", &stop.kind, &stop.paused_at.to_string()]),
        voice,
        args,
        link: Link::of("Limits", None),
        attached_to: Some(stop.key.clone()),
        ..Note::default()
    }
}

/// What was consulted before planning, as counts: never text from a lookup.
#[derive(Deserialize)]
pub(crate) struct Research {
    consulted: i64,
    leads: i64,
    /// Why each source that was skipped was.
    skipped: Vec<String>,
}

/// One plain line on what she consulted before planning. Quiet shows it only when something relevant was skipped;
/// Helpful always shows it.
fn research_note(run_id: &str, research: &Research, helpful: bool) -> Option<Note> {
    if research.consulted == 0 && research.skipped.is_empty() {
        return None;
    }
    let skipped = research
        .skipped
        .iter()
        .filter(|reason| *reason != "NoQuery")
        .count();
    if skipped == 0 && !helpful {
        return None;
    }
    let (what, voice, second) = if skipped > 0 {
        ("skipped", "ResearchSkipped", skipped.to_string())
    } else {
        ("consulted", "ResearchConsulted", research.leads.to_string())
    };
    Some(Note {
        id: note_id(&[run_id, "research", what]),
        voice,
        args: vec![research.consulted.to_string(), second],
        link: Link::of("Story", None),
        ..Note::default()
    })
}

/// What a completed run's record shows of the hive.
#[derive(Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Hive {
    /// How many of its signs the run does not show.
    unmet: usize,
    /// How many signs there are.
    total: usize,
    /// Where to look for the first one missing.
    look: Option<String>,
    /// The blockers still open.
    open_blockers: Vec<String>,
}

/// The finish note: all done (with its cost only when every cost is known), finished but not reached, could not finish,
/// or stopped.
fn finish_note(swarm: &Swarm, hive: &Hive) -> Note {
    let run = &swarm.run;
    let run_id = run.id.as_str();
    let story = |parts: &[&str], voice, args| {
        let mut id = vec![run_id, "finish"];
        id.extend_from_slice(parts);
        Note {
            id: note_id(&id),
            voice,
            args,
            link: Link::of("Story", None),
            ..Note::default()
        }
    };
    match run.status.as_str() {
        "Completed" => {
            let look = hive.look.as_deref().filter(|_| hive.unmet > 0);
            if let Some(look) = look {
                // Finished is not reached: she says which signs the run does not show, and where to look.
                let unmet = hive.unmet.to_string();
                return Note {
                    id: note_id(&[run_id, "finish", "not-reached", &unmet, look]),
                    voice: "FinishedNotReached",
                    args: vec![
                        unmet,
                        hive.total.to_string(),
                        swarm.number(look).to_string(),
                        slot(swarm.name(look)),
                    ],
                    link: Link::creature(look, "Work"),
                    ..Note::default()
                };
            }
            if !hive.open_blockers.is_empty() {
                // Every sign shows, but something the hive needs is still missing: finished is not reached.
                return story(
                    &["blockers", &hive.open_blockers.join(",")],
                    "FinishedBlockersOpen",
                    vec![hive.open_blockers.len().to_string()],
                );
            }
            if run.known_cost_usd > 0.0 && !run.unpriced {
                story(&["cost"], "FinishedAllCost", vec![run.cost_text.clone()])
            } else {
                story(&["all"], "FinishedAll", Vec::new())
            }
        }
        "Failed" => {
            let failed =
                swarm.steps.iter().enumerate().find(|(_, step)| {
                    matches!(run.status_of(&step.id), Some("Failed" | "Escalated"))
                });
            match failed {
                None => story(&["failed"], "FinishedFailedNoStep", Vec::new()),
                Some((at, step)) => Note {
                    id: note_id(&[run_id, "finish", "failed", &step.id]),
                    voice: "FinishedFailed",
                    args: vec![
                        (at + 1).to_string(),
                        slot(&step.name),
                        run.task(&step.id)
                            .map_or(1, |task| task.attempt)
                            .to_string(),
                    ],
                    link: Link::creature(&step.id, "Needs"),
                    ..Note::default()
                },
            }
        }
        _ => story(
            &["stopped"],
            "FinishedStopped",
            vec![run.done().to_string(), swarm.steps.len().to_string()],
        ),
    }
}

/// A note another rule of hers made, as far as the order needs it.
#[derive(Deserialize, Default)]
#[serde(default)]
pub(crate) struct Given {
    voice: String,
    /// The action of a suggestion.
    action: Option<String>,
}

/// The notes the other rules made, each group in its own order.
#[derive(Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub(crate) struct Others {
    /// Already only those shown at this level.
    tutorial: Vec<Given>,
    missing: Vec<Given>,
    blockers: Vec<Given>,
    disputes: Vec<Given>,
    tutorial_failures: Vec<Given>,
    /// Why the hive rested, can go no further, was stopped or failed.
    lifecycle: Vec<Given>,
    nanny: Vec<Given>,
    suggestions: Vec<Given>,
}

/// What she says about a run is asked with.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Update {
    swarm: Swarm,
    scene: nanny::Scene,
    level: String,
    essential_status: bool,
    stalled_for_minutes: Option<i64>,
    research: Option<Research>,
    spend: Option<Spend>,
    /// Sent for a completed run.
    hive: Option<Hive>,
    inbox_count: i64,
    given: Others,
}

/// One place in what she says: a note of her own, or the one at `index` of a group the app holds.
#[derive(Serialize, Debug, PartialEq, Eq)]
pub(crate) struct Part {
    group: Option<&'static str>,
    index: usize,
    note: Option<Note>,
}

#[derive(Default)]
struct Parts(Vec<Part>);

impl Parts {
    fn own(&mut self, notes: impl IntoIterator<Item = Note>) {
        self.0.extend(notes.into_iter().map(|note| Part {
            group: None,
            index: 0,
            note: Some(note),
        }));
    }

    fn all(&mut self, group: &'static str, notes: &[Given]) {
        self.some(group, notes, |_| true);
    }

    fn some(&mut self, group: &'static str, notes: &[Given], keep: impl Fn(&Given) -> bool) {
        let kept = notes.iter().enumerate().filter(|(_, note)| keep(note));
        self.0.extend(kept.map(|(index, _)| Part {
            group: Some(group),
            index,
            note: None,
        }));
    }
}

/// Everything she says about the run at this level.
pub(crate) fn update(ask: &Update) -> Vec<Part> {
    let swarm = &ask.swarm;
    let run = &swarm.run;
    let given = &ask.given;
    let helpful = ask.level == "Helpful";
    let mut parts = Parts::default();
    // A run that has just finished still carries the training offer (the one suggestion made at the end of a run).
    if run.finished() {
        let none = Hive::default();
        let finish = finish_note(swarm, ask.hive.as_ref().unwrap_or(&none));
        // A stop or a failure that has its reason says that instead of the plainer finish note, so the ending is said
        // once.
        if given.lifecycle.is_empty()
            || !matches!(finish.voice, "FinishedStopped" | "FinishedFailed")
        {
            parts.own([finish]);
        }
        parts.all("lifecycle", &given.lifecycle);
        parts.own(counting::step_allowance_notes(swarm));
        // What the run made for its blockers and why a lesson or an optional step ended stay said after it finishes.
        parts.some("blockers", &given.blockers, |n| n.voice == "BlockerMade");
        parts.all("tutorialFailures", &given.tutorial_failures);
        parts.some("suggestions", &given.suggestions, |n| {
            n.action.as_deref() == Some("TrainSpecialist")
        });
        parts.all("tutorial", &given.tutorial);
        return parts.0;
    }
    parts.all("missing", &given.missing);
    parts.all("blockers", &given.blockers);
    parts.all("disputes", &given.disputes);
    parts.all("tutorialFailures", &given.tutorial_failures);
    parts.all("tutorial", &given.tutorial);
    parts.all("lifecycle", &given.lifecycle);
    if run.spend_pause {
        parts.own(ask.spend.iter().map(|stop| allowance_note(&run.id, stop)));
        return parts.0;
    }
    if run.global_pause {
        parts.all("nanny", &given.nanny);
        return parts.0;
    }
    parts.own(
        ask.research
            .as_ref()
            .and_then(|research| research_note(&run.id, research, helpful)),
    );
    parts.own(wait_sentences(swarm));
    parts.own(counting::step_allowance_notes(swarm));
    parts.all("nanny", &given.nanny);
    parts.all("suggestions", &given.suggestions);
    let phase = nanny::phase(&ask.scene);
    // A suggestion already says what she noticed, so her "I noticed" line does not say it twice.
    if given.suggestions.is_empty() && phase == nanny::Phase::Silent {
        let signals = counting::signals(swarm, ask.stalled_for_minutes, None, &ask.scene);
        parts.own(counting::watch(swarm, &signals));
    }
    let checking = phase == nanny::Phase::Checking;
    if helpful {
        parts.own(counting::slow_notes(swarm));
        parts.own(waits_digest(swarm, ask.inbox_count));
        parts.own([status_note(swarm, checking)]);
    } else if ask.essential_status {
        parts.own([status_note(swarm, checking)]);
    }
    parts.0
}

#[cfg(test)]
mod tests {
    use super::super::fixtures::*;
    use super::super::{Step, TaskRun};
    use super::*;

    fn three(task_runs: Vec<TaskRun>) -> Swarm {
        swarm(&["a", "b", "c"], task_runs)
    }

    fn quiet_nanny() -> nanny::Scene {
        serde_json::from_str(
            r#"{"steps":[],"run":{"id":"r1","status":"Running","frozen":false,"taskRuns":[]}}"#,
        )
        .expect("a scene")
    }

    fn asked(swarm: Swarm, level: &str) -> Update {
        Update {
            swarm,
            scene: quiet_nanny(),
            level: level.to_owned(),
            essential_status: false,
            stalled_for_minutes: None,
            research: None,
            spend: None,
            hive: None,
            inbox_count: 0,
            given: Others::default(),
        }
    }

    fn said(ask: &Update) -> Vec<Note> {
        update(ask).into_iter().filter_map(|p| p.note).collect()
    }

    fn voices(ask: &Update) -> Vec<&'static str> {
        said(ask).into_iter().map(|n| n.voice).collect()
    }

    fn working_swarm() -> Swarm {
        three(vec![
            task_run("a", "Completed"),
            task_run("b", "Running"),
            task_run("c", "Created"),
        ])
    }

    fn finished(status: &str, task_runs: Vec<TaskRun>) -> Swarm {
        let mut swarm = three(task_runs);
        swarm.run.status = status.to_owned();
        swarm
    }

    #[test]
    fn the_status_line_names_done_of_total_and_quiet_shows_it_only_when_asked() {
        let helpful = asked(working_swarm(), "Helpful");
        let status = said(&helpful).pop().expect("a status");
        assert_eq!(status.voice, "StatusWorkingClear");
        assert_eq!(status.args, ["1", "3", "2", "Task b"]);
        let mut quiet = asked(working_swarm(), "Quiet");
        assert!(voices(&quiet).is_empty());
        quiet.essential_status = true;
        assert_eq!(voices(&quiet), ["StatusWorkingClear"]);
    }

    #[test]
    fn a_finished_run_says_its_cost_only_when_it_is_known() {
        let finish = |cost, unpriced| {
            let mut swarm = finished("Completed", vec![task_run("a", "Completed")]);
            swarm.run.known_cost_usd = cost;
            swarm.run.unpriced = unpriced;
            swarm.run.cost_text = "$0.42".to_owned();
            said(&asked(swarm, "Quiet")).remove(0)
        };
        assert_eq!(finish(0.42, false).voice, "FinishedAllCost");
        assert_eq!(finish(0.42, false).args, ["$0.42"]);
        assert_eq!(finish(0.42, true).voice, "FinishedAll");
        assert_eq!(finish(0.0, false).voice, "FinishedAll");
    }

    #[test]
    fn a_failed_run_names_the_step_unless_its_reason_is_said() {
        let failed = || {
            finished(
                "Failed",
                vec![task_run("a", "Completed"), attempts("b", "Failed", 2)],
            )
        };
        let mut ask = asked(failed(), "Quiet");
        assert_eq!(said(&ask)[0].args, ["2", "Task b", "2"]);
        ask.given.lifecycle = vec![Given::default()];
        assert!(voices(&ask).is_empty());
        assert_eq!(update(&ask)[0].group, Some("lifecycle"));
    }

    #[test]
    fn an_unmet_sign_and_an_open_blocker_keep_a_hive_from_being_reached() {
        let done = || finished("Completed", vec![task_run("a", "Completed")]);
        let mut ask = asked(done(), "Quiet");
        ask.hive = Some(Hive {
            unmet: 1,
            total: 2,
            look: Some("b".to_owned()),
            open_blockers: vec!["b1".to_owned()],
        });
        assert_eq!(said(&ask)[0].args, ["1", "2", "2", "Task b"]);
        ask.hive = Some(Hive {
            open_blockers: vec!["b1".to_owned()],
            ..Hive::default()
        });
        assert_eq!(voices(&ask), ["FinishedBlockersOpen"]);
    }

    #[test]
    fn a_finished_run_keeps_the_training_offer_and_what_was_made_for_blockers() {
        let mut ask = asked(finished("Completed", Vec::new()), "Quiet");
        let given = |voice: &str, action: Option<&str>| Given {
            voice: voice.to_owned(),
            action: action.map(str::to_owned),
        };
        ask.given.blockers = vec![given("MissingBlocker", None), given("BlockerMade", None)];
        ask.given.suggestions = vec![
            given("SuggestRedoStep", Some("RedoFromStep")),
            given("x", Some("TrainSpecialist")),
        ];
        ask.given.nanny = vec![given("NannyReport", None)];
        let groups: Vec<_> = update(&ask)
            .iter()
            .filter_map(|p| p.group.map(|g| (g, p.index)))
            .collect();
        assert_eq!(groups, [("blockers", 1), ("suggestions", 1)]);
    }

    fn waiting() -> Swarm {
        let mut swarm = three(vec![
            TaskRun {
                needs_you: true,
                ..task_run("a", "AwaitingApproval")
            },
            TaskRun {
                needs_you: true,
                ..attempts("b", "Escalated", 2)
            },
            task_run("c", "Running"),
        ]);
        swarm.steps[0].inbox_key = Some("key-a".to_owned());
        swarm.steps[1].inbox_key = Some("key-b".to_owned());
        swarm
    }

    #[test]
    fn the_digest_counts_as_the_badge_and_an_escalation_has_her_sentence_on_its_row() {
        let mut ask = asked(waiting(), "Helpful");
        ask.inbox_count = 2;
        let notes = said(&ask);
        assert_eq!(notes[0].voice, "WaitEscalation");
        assert_eq!(notes[0].attached_to.as_deref(), Some("key-b"));
        let digest = notes
            .iter()
            .find(|n| n.voice == "WaitsMany")
            .expect("a digest");
        assert_eq!(digest.args, ["2", "TaskApproval", "1"]);
        assert_eq!(digest.link, Link::of("Message", Some("key-a")));
        assert_eq!(waits_digest(&working_swarm(), 0), None);
    }

    #[test]
    fn a_spent_role_budget_is_said_on_its_row_with_what_was_spent() {
        let mut swarm = three(vec![TaskRun {
            held_for_budget: true,
            needs_you: true,
            ..task_run("a", "Blocked")
        }]);
        swarm.steps[0] = Step {
            inbox_key: Some("key".to_owned()),
            ..step("a")
        };
        swarm.spent.insert("engineer".to_owned(), 900);
        assert_eq!(wait_sentences(&swarm)[0].args, ["Engineer", "900"]);
    }

    #[test]
    fn a_spend_stop_says_only_itself_and_links_to_the_limits() {
        let mut swarm = three(vec![task_run("a", "Blocked")]);
        swarm.run.spend_pause = true;
        let mut ask = asked(swarm, "Quiet");
        ask.spend = Some(Spend {
            kind: "RunCost".to_owned(),
            unknown_cost: false,
            cap: "$1.00".to_owned(),
            spent: "$1.02".to_owned(),
            paused_at: 4,
            key: "stop".to_owned(),
        });
        let notes = said(&ask);
        assert_eq!(notes[0].voice, "AllowanceStopRun");
        assert_eq!(notes[0].args, ["$1.00", "$1.02"]);
        assert_eq!(notes[0].link, Link::of("Limits", None));
        assert_eq!(notes.len(), 1);
    }

    #[test]
    fn without_a_nanny_or_a_suggestion_she_says_what_she_noticed() {
        let failing = || three(vec![attempts("a", "Running", 3)]);
        let mut ask = asked(failing(), "Quiet");
        assert_eq!(voices(&ask), ["WatchRepeatedFailure"]);
        ask.given.suggestions = vec![Given::default()];
        assert!(voices(&ask).is_empty());
    }

    #[test]
    fn research_shows_at_quiet_only_when_something_relevant_was_skipped() {
        let shown = |skipped: &[&str], helpful| {
            let research = Research {
                consulted: 1,
                leads: 1,
                skipped: skipped.iter().map(|&s| s.to_owned()).collect(),
            };
            research_note("r1", &research, helpful).map(|n| n.voice)
        };
        assert_eq!(shown(&[], false), None);
        assert_eq!(shown(&["NoQuery"], false), None);
        assert_eq!(shown(&["Declined"], false), Some("ResearchSkipped"));
        assert_eq!(shown(&[], true), Some("ResearchConsulted"));
    }
}
