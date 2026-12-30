//! Where the Nanny's report has got, read from the run alone, and the queen relaying it in her own voice. Silent without
//! a Nanny step. Before a freeze the notes are rows of their own; while frozen they are sentences on the freeze row,
//! since the freeze is the only row. Finding and review text is quoted on its own line and never put in a sentence.

use serde::{Deserialize, Serialize};

use super::{lines, same_ignoring_case, trim, Artifact, Run, Scene, ANTAGONIST_ROLE, NANNY_ROLE};
use crate::text::{line, note_id};

const FINDING_QUOTE_MAX: i64 = 160;
const REASON_QUOTE_MAX: i64 = 160;
const TITLE_QUOTE_MAX: i64 = 80;
const MAX_PRACTICE_NOTES: usize = 3;

/// Where the Nanny's work in a run has got.
#[derive(Serialize, Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Phase {
    /// There is no Nanny, or nothing of hers to say.
    #[serde(rename = "None")]
    Silent,
    Checking,
    AwaitingReview,
    SentBack,
    Rejected,
    Frozen,
}

/// Where an artifact is in the run.
#[derive(Serialize, Debug, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub(crate) struct At {
    task_id: String,
    index: usize,
}

/// The Nanny's newest completed report.
pub(crate) struct Found<'a> {
    pub(crate) at: At,
    artifact: &'a Artifact,
}

impl Found<'_> {
    fn report_id(&self) -> &str {
        self.artifact
            .report_id
            .as_deref()
            .unwrap_or(&self.artifact.id)
    }
}

pub(crate) fn has_nanny(scene: &Scene) -> bool {
    let nanny = |role: &Option<String>| role.as_deref() == Some(NANNY_ROLE);
    scene.steps.iter().any(|step| nanny(&step.role_id))
        || scene.run.task_runs.iter().any(|task| nanny(&task.role))
}

/// The completed artifacts of one role, in the run's order.
fn made_by<'a>(
    run: &'a Run,
    role: &'a str,
) -> impl Iterator<Item = (&'a str, usize, &'a Artifact)> {
    run.task_runs
        .iter()
        .filter(move |task| task.role.as_deref() == Some(role) && task.status == "Completed")
        .flat_map(|task| {
            task.artifacts
                .iter()
                .enumerate()
                .map(|(index, artifact)| (task.task_id.as_str(), index, artifact))
        })
}

/// The newest of `found`; of two made at once, the first.
fn newest<'a>(
    found: impl Iterator<Item = (&'a str, usize, &'a Artifact)>,
) -> Option<(&'a str, usize, &'a Artifact)> {
    found.reduce(|best, next| {
        if next.2.created_at > best.2.created_at {
            next
        } else {
            best
        }
    })
}

pub(crate) fn latest_report(run: &Run) -> Option<Found<'_>> {
    let reports =
        made_by(run, NANNY_ROLE).filter(|(_, _, artifact)| artifact.kind == "HallMonitorReport");
    newest(reports).map(|(task_id, index, artifact)| Found {
        at: At {
            task_id: task_id.to_owned(),
            index,
        },
        artifact,
    })
}

/// The latest Antagonist verdict on `report`; a review that names another report is not about it, and a `pass` must
/// name this one, as the pause requires: a pass of nothing in particular passed nothing.
fn verdict_on(run: &Run, report: &Found<'_>) -> Option<String> {
    let reviews = made_by(run, ANTAGONIST_ROLE).filter(|(_, _, review)| {
        matches!(review.kind.as_str(), "HallMonitorReview" | "Review")
            && match review.report_id.as_deref() {
                Some(id) => id == report.report_id(),
                None => !review
                    .verdict
                    .as_deref()
                    .is_some_and(|v| same_ignoring_case(trim(v), "pass")),
            }
            && review.created_at >= report.artifact.created_at
    });
    let (_, _, review) = newest(reviews)?;
    review
        .verdict
        .as_deref()
        .map(|verdict| trim(verdict).to_lowercase())
}

pub(crate) fn phase(scene: &Scene) -> Phase {
    if !has_nanny(scene) {
        return Phase::Silent;
    }
    if scene.run.frozen {
        return Phase::Frozen;
    }
    let working = scene.run.task_runs.iter().any(|task| {
        task.role.as_deref() == Some(NANNY_ROLE)
            && matches!(task.status.as_str(), "Running" | "Planning" | "Verifying")
    });
    if working {
        return Phase::Checking;
    }
    let Some(report) = latest_report(&scene.run) else {
        return Phase::Silent;
    };
    match verdict_on(&scene.run, &report).as_deref() {
        None => Phase::AwaitingReview,
        Some("pass") => Phase::Silent,
        Some("reject") => Phase::Rejected,
        Some(_) => Phase::SentBack,
    }
}

/// The first reason line of the queen's own review, when it gives a verdict.
fn queen_verdict(review: Option<&str>) -> Option<(bool, Option<String>)> {
    let said: Vec<String> = lines(review?)
        .iter()
        .map(|text| trim(text).to_owned())
        .filter(|text| !text.is_empty())
        .collect();
    let first = said.first()?;
    let opening: String = first.chars().take("VERDICT:".len()).collect();
    if !same_ignoring_case(&opening, "VERDICT:") {
        return None;
    }
    let value = first.split_once(':').map_or(first.as_str(), |(_, v)| v);
    let rest = said.get(1).cloned();
    match trim(value).to_uppercase().as_str() {
        "APPROVE" => Some((true, rest)),
        "REJECT" => Some((false, rest)),
        _ => None,
    }
}

/// A practice run of one of the Nanny's solutions.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Trial {
    id: String,
    status: Option<String>,
    workflow_run_id: String,
    title: String,
}

/// The two reviews of a frozen run.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Review {
    orchestrator_status: String,
    orchestrator_review_text: Option<String>,
    user_status: String,
    trials: Vec<Trial>,
}

/// What a relay is asked with.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Relay {
    #[serde(flatten)]
    scene: Scene,
    /// The Messages row of the freeze, when the run is frozen.
    row: Option<String>,
    pause_report_artifact_id: Option<String>,
    /// The observations of the paused report's findings; null when the report cannot be read.
    observations: Option<Vec<String>>,
    review: Option<Review>,
}

/// Words taken from the run, on their own labelled line.
#[derive(Serialize, Debug, PartialEq, Eq)]
pub(crate) struct Quote {
    label: &'static str,
    text: String,
}

/// One thing the queen says.
#[derive(Serialize, Debug, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Note {
    id: String,
    voice: &'static str,
    args: Vec<String>,
    /// Leads to the Story.
    story: bool,
    /// Leads to this run.
    run_id: Option<String>,
    quotes: Vec<Quote>,
    attached_to: Option<String>,
}

fn note(parts: &[&str], voice: &'static str) -> Note {
    Note {
        id: note_id(parts),
        voice,
        ..Note::default()
    }
}

pub(crate) fn relay(ask: &Relay) -> Vec<Note> {
    let run = &ask.scene.run;
    if run.finished() {
        return Vec::new();
    }
    let report = latest_report(run).map(|found| found.artifact.id.clone());
    let report = report.as_deref().unwrap_or_default();
    let id = run.id.as_str();
    let about = |kind: &str, voice, story| Note {
        story,
        ..note(&[id, "nanny", kind, report], voice)
    };
    match phase(&ask.scene) {
        Phase::Silent | Phase::Checking => Vec::new(),
        Phase::AwaitingReview => vec![about("report", "NannyReport", false)],
        Phase::SentBack => vec![about("revise", "NannyRevise", true)],
        Phase::Rejected => vec![about("rejected", "NannyRejected", true)],
        Phase::Frozen => frozen(ask),
    }
}

fn frozen(ask: &Relay) -> Vec<Note> {
    let (Some(row), Some(report)) = (&ask.row, &ask.pause_report_artifact_id) else {
        return Vec::new();
    };
    let id = ask.scene.run.id.as_str();
    let mut notes = Vec::new();
    let observations = ask.observations.as_deref();
    notes.push(Note {
        quotes: observations
            .and_then(<[String]>::first)
            .map(|top| Quote {
                label: "NannyFinding",
                text: line(top, FINDING_QUOTE_MAX),
            })
            .into_iter()
            .collect(),
        ..note(&[id, "nanny", "froze", report], "NannyFroze")
    });
    let more = observations.map_or(0, |found| found.len().saturating_sub(1));
    if more > 0 {
        let more = more.to_string();
        notes.push(Note {
            args: vec![more.clone()],
            ..note(&[id, "nanny", "more", &more], "NannyMoreFindings")
        });
    }
    if let Some(review) = &ask.review {
        notes.push(match review.orchestrator_status.as_str() {
            "Approved" => note(&[id, "queen", "approves"], "QueenApproves"),
            "Rejected" => match queen_verdict(review.orchestrator_review_text.as_deref()) {
                Some((false, reason)) => Note {
                    quotes: reason
                        .map(|reason| Quote {
                            label: "QueenReason",
                            text: line(&reason, REASON_QUOTE_MAX),
                        })
                        .into_iter()
                        .collect(),
                    ..note(&[id, "queen", "rejects"], "QueenRejects")
                },
                _ => note(&[id, "queen", "failed"], "QueenCouldNotRead"),
            },
            _ => note(&[id, "queen", "reading"], "QueenReading"),
        });
        let first = review.trials.len().saturating_sub(MAX_PRACTICE_NOTES);
        for trial in &review.trials[first..] {
            let voice = match trial.status.as_deref() {
                Some("Completed") => "PracticeDone",
                Some("Failed" | "Cancelled") => "PracticeEnded",
                _ => "PracticeRunning",
            };
            notes.push(Note {
                run_id: Some(trial.workflow_run_id.clone()),
                quotes: vec![Quote {
                    label: "PracticeSolution",
                    text: line(&trial.title, TITLE_QUOTE_MAX),
                }],
                ..note(&[id, "practice", &trial.id, voice], voice)
            });
        }
        if !matches!(review.user_status.as_str(), "Approved" | "Rejected") {
            notes.push(note(&[id, "nanny", "decide"], "NannyYouDecide"));
        }
    }
    for said in &mut notes {
        said.attached_to = Some(row.clone());
    }
    notes
}

/// One way the dispute can end.
#[derive(Serialize)]
pub(crate) struct Choice {
    id: &'static str,
    summary: &'static str,
    safe: bool,
}

/// A fact a ruling may cite.
#[derive(Serialize)]
pub(crate) struct Fact {
    id: &'static str,
    text: &'static str,
}

/// A disagreement between the Nanny and the Antagonist, stable for one report.
#[derive(Serialize)]
pub(crate) struct Case {
    key: String,
    question: &'static str,
    options: [Choice; 3],
    facts: [Fact; 2],
}

/// The Antagonist has rejected the Nanny's report: two creatures disagree about whether it stands. Nothing in every
/// other phase (a revise request is the normal back and forth between them, not a dispute). Options and facts are fixed
/// words, never the report's own text; only setting the report aside or asking for a revision keeps every gate.
pub(crate) fn dispute(scene: &Scene) -> Option<Case> {
    if phase(scene) != Phase::Rejected {
        return None;
    }
    let report = latest_report(&scene.run)?;
    Some(Case {
        key: format!("{}:{}", scene.run.id, report.report_id()),
        question: "The Antagonist rejected the Nanny's report. Does it stand?",
        options: [
            Choice {
                id: "set-aside",
                summary: "Set the Nanny's report aside and let the swarm go on",
                safe: true,
            },
            Choice {
                id: "revise",
                summary: "Ask the Nanny for a revised report for the Antagonist to review again",
                safe: true,
            },
            Choice {
                id: "override",
                summary: "Pass the Nanny's report to you without the Antagonist's pass",
                safe: false,
            },
        ],
        facts: [
            Fact {
                id: "f1",
                text: "The Antagonist's latest review of the Nanny's report is a rejection.",
            },
            Fact {
                id: "f2",
                text: "A report reaches the user's freeze only after the Antagonist has passed it.",
            },
        ],
    })
}

#[cfg(test)]
mod tests {
    use super::super::fixtures::*;
    use super::*;

    fn asked(review: Option<Review>, observations: &[&str]) -> Relay {
        let mut scene = scene(Some("pass"));
        scene.run.frozen = true;
        Relay {
            scene,
            row: Some("pause|r1|report".to_owned()),
            pause_report_artifact_id: Some("report".to_owned()),
            observations: Some(observations.iter().map(|&o| o.to_owned()).collect()),
            review,
        }
    }

    fn review(orchestrator: &str, text: Option<&str>, user: &str) -> Option<Review> {
        Some(Review {
            orchestrator_status: orchestrator.to_owned(),
            orchestrator_review_text: text.map(str::to_owned),
            user_status: user.to_owned(),
            trials: Vec::new(),
        })
    }

    fn voices(notes: &[Note]) -> Vec<&str> {
        notes.iter().map(|n| n.voice).collect()
    }

    fn unfrozen(scene: Scene) -> Vec<Note> {
        relay(&Relay {
            scene,
            row: None,
            pause_report_artifact_id: None,
            observations: None,
            review: None,
        })
    }

    #[test]
    fn no_nanny_step_is_silent() {
        let plain = Scene {
            steps: vec![step("a", "engineer")],
            run: Run {
                id: "r1".to_owned(),
                status: "Running".to_owned(),
                frozen: false,
                task_runs: vec![task_run("a", "Running", "engineer")],
            },
        };
        assert_eq!(phase(&plain), Phase::Silent);
        assert!(dispute(&plain).is_none());
        assert!(unfrozen(plain).is_empty());
    }

    #[test]
    fn the_report_is_followed_through_its_review() {
        let waiting = unfrozen(scene(None));
        assert_eq!(voices(&waiting), ["NannyReport"]);
        assert_eq!(waiting[0].attached_to, None);
        let revise = unfrozen(scene(Some(" Revise ")));
        assert_eq!(voices(&revise), ["NannyRevise"]);
        assert!(revise[0].story);
        assert_eq!(voices(&unfrozen(scene(Some("reject")))), ["NannyRejected"]);
        assert!(unfrozen(scene(Some("pass"))).is_empty());
        let mut over = scene(None);
        over.run.status = "Completed".to_owned();
        assert!(unfrozen(over).is_empty());
    }

    #[test]
    fn of_two_reports_made_at_once_the_first_is_the_latest() {
        let mut two = scene(None);
        two.run.task_runs[1].artifacts.push(report_artifact());
        let found = latest_report(&two.run).map(|f| f.at);
        assert_eq!(
            found,
            Some(At {
                task_id: "nanny".to_owned(),
                index: 0
            })
        );
    }

    #[test]
    fn a_freeze_quotes_the_top_finding_bounded() {
        let long = "A".repeat(400);
        let notes = relay(&asked(None, &[&long, "two", "three"]));
        assert_eq!(voices(&notes), ["NannyFroze", "NannyMoreFindings"]);
        assert_eq!(notes[0].quotes[0].text.encode_utf16().count(), 160);
        assert_eq!(notes[1].args, ["2"]);
        assert!(notes
            .iter()
            .all(|n| n.attached_to.as_deref() == Some("pause|r1|report")));
    }

    #[test]
    fn the_queens_verdict_quotes_its_first_reason_line_only() {
        let text = "VERDICT: REJECT\nOne bad run is not a trend.\nSecond line stays out.";
        let notes = relay(&asked(review("Rejected", Some(text), "Pending"), &["x"]));
        assert_eq!(
            voices(&notes),
            ["NannyFroze", "QueenRejects", "NannyYouDecide"]
        );
        assert_eq!(notes[1].quotes[0].text, "One bad run is not a trend.");
        let approves = relay(&asked(
            review("Approved", Some("VERDICT: APPROVE"), "Approved"),
            &["x"],
        ));
        assert_eq!(voices(&approves), ["NannyFroze", "QueenApproves"]);
        let reading = relay(&asked(review("Pending", None, "Rejected"), &["x"]));
        assert_eq!(voices(&reading), ["NannyFroze", "QueenReading"]);
        let failed = relay(&asked(
            review(
                "Rejected",
                Some("Orchestrator review session failed."),
                "Pending",
            ),
            &["x"],
        ));
        assert!(voices(&failed).contains(&"QueenCouldNotRead"));
    }

    #[test]
    fn only_the_last_three_practice_runs_are_shown() {
        let mut with = review("Pending", None, "Pending").expect("a review");
        with.trials = ["Completed", "Failed", "Cancelled", "Running"]
            .iter()
            .enumerate()
            .map(|(i, status)| Trial {
                id: format!("t{i}"),
                status: Some((*status).to_owned()),
                workflow_run_id: format!("run{i}"),
                title: "a way".to_owned(),
            })
            .collect();
        let notes = relay(&asked(Some(with), &["x"]));
        assert_eq!(
            voices(&notes)[2..5],
            ["PracticeEnded", "PracticeEnded", "PracticeRunning"]
        );
        assert_eq!(notes[2].run_id.as_deref(), Some("run1"));
    }

    #[test]
    fn a_rejected_report_is_a_dispute() {
        let case = dispute(&scene(Some("reject"))).expect("a case");
        assert_eq!(case.key, "r1:rep");
        assert_eq!(case.options.iter().filter(|o| o.safe).count(), 2);
        for verdict in [Some("revise"), Some("pass"), None] {
            assert!(dispute(&scene(verdict)).is_none());
        }
    }
}
