//! The lines of hers that are kept for a run (the tutorial's) and the revision gate's advisories: closed facts, never
//! text from a model.

use std::collections::HashSet;

use serde::Deserialize;
use serde::Serialize;

use super::{Link, Note};
use crate::text::{line, note_id};

/// How many tutorial lines one run keeps.
const TUTORIAL_NOTES_KEPT: usize = 4;

/// One closed fact about the tutorial.
#[derive(Clone, Copy, Deserialize)]
#[serde(tag = "type")]
pub(super) enum Say {
    /// The keeper has done `done` of `total` steps.
    Progress { done: i64, total: i64 },
    /// The keeper answered that they were lost.
    Slower,
    /// The tour is over.
    Finished { reached: bool },
}

/// A line the run already keeps.
#[derive(Deserialize)]
pub(super) struct Known {
    id: String,
    voice: String,
}

/// A run's kept lines and what there is now to say.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct After {
    known: Vec<Known>,
    run_id: String,
    say: Say,
}

/// The known lines that stay, by place, and the line that goes after them.
#[derive(Serialize)]
pub(super) struct Kept {
    keep: Vec<usize>,
    note: Note,
}

fn tutorial_note(run_id: &str, say: Say) -> Note {
    let (kind, voice, args) = match say {
        // One living row: the same id with new counts replaces the old line.
        Say::Progress { done, total } => (
            "progress",
            "TutorialProgress",
            vec![done.max(0).to_string(), total.max(0).to_string()],
        ),
        Say::Slower => ("slower", "TutorialSlower", Vec::new()),
        Say::Finished { reached } => (
            "finished",
            if reached {
                "TutorialHiveYours"
            } else {
                "TutorialHiveYoursShaky"
            },
            Vec::new(),
        ),
    };
    Note {
        id: note_id(&[run_id, "tutorial", kind]),
        voice,
        args,
        link: Some(Link::story()),
        quotes: Vec::new(),
    }
}

/// A repeat of a line replaces it, the closing line takes the progress line's place, and at most
/// [`TUTORIAL_NOTES_KEPT`] are kept.
pub(super) fn tutorial_after(ask: After) -> Kept {
    let note = tutorial_note(&ask.run_id, ask.say);
    let finished = matches!(ask.say, Say::Finished { .. });
    let mut keep: Vec<usize> = ask
        .known
        .iter()
        .enumerate()
        .filter(|(_, k)| k.id != note.id && !(finished && k.voice == "TutorialProgress"))
        .map(|(at, _)| at)
        .collect();
    keep.drain(..keep.len().saturating_sub(TUTORIAL_NOTES_KEPT - 1));
    Kept { keep, note }
}

/// The voices of a run's kept lines and the level she speaks at.
#[derive(Deserialize)]
pub(super) struct Shown {
    voices: Vec<String>,
    level: String,
}

/// The places of the lines that show at this level: the progress line is Helpful's.
pub(super) fn tutorial_shown(ask: Shown) -> Vec<usize> {
    ask.voices
        .iter()
        .enumerate()
        .filter(|(_, voice)| *voice != "TutorialProgress" || ask.level == "Helpful")
        .map(|(at, _)| at)
        .collect()
}

/// A run and what the revision gate flagged in its amendments.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Revision {
    run_id: String,
    findings: Vec<String>,
}

/// One advisory note per distinct thing the revision gate flagged: it asks nothing and blocks nothing.
pub(super) fn revision(ask: Revision) -> Vec<Note> {
    let mut seen = HashSet::new();
    ask.findings
        .iter()
        .filter(|text| seen.insert(text.as_str()))
        .map(|text| Note {
            id: note_id(&[&ask.run_id, "revision", text]),
            voice: "RevisionNeedsKeeper",
            args: vec![line(text, 160)],
            link: None,
            quotes: Vec::new(),
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn after(known: &[Note], say: Say) -> Vec<Note> {
        let kept = tutorial_after(After {
            known: known
                .iter()
                .map(|n| Known {
                    id: n.id.clone(),
                    voice: n.voice.to_owned(),
                })
                .collect(),
            run_id: "run".to_owned(),
            say,
        });
        let mut out: Vec<Note> = kept
            .keep
            .iter()
            .map(|&at| Note {
                id: known[at].id.clone(),
                voice: known[at].voice,
                args: known[at].args.clone(),
                link: Some(Link::story()),
                quotes: Vec::new(),
            })
            .collect();
        out.push(kept.note);
        out
    }

    fn progress(done: i64, total: i64) -> Say {
        Say::Progress { done, total }
    }

    fn voices(notes: &[Note]) -> Vec<&str> {
        notes.iter().map(|n| n.voice).collect()
    }

    #[test]
    fn progress_is_one_living_line_and_the_closing_line_takes_its_place() {
        let notes = after(&after(&[], progress(1, 5)), progress(3, 5));
        assert_eq!(voices(&notes), ["TutorialProgress"]);
        assert_eq!(notes[0].args, ["3", "5"]);
        let notes = after(&notes, Say::Finished { reached: true });
        assert_eq!(voices(&notes), ["TutorialHiveYours"]);
        let shaky = after(&[], Say::Finished { reached: false });
        assert_eq!(voices(&shaky), ["TutorialHiveYoursShaky"]);
        assert_eq!(shaky[0].link, Some(Link::story()));
    }

    #[test]
    fn quiet_keeps_to_the_slower_and_closing_lines() {
        let notes = after(&after(&[], progress(1, 4)), Say::Slower);
        let notes = after(&notes, Say::Slower);
        assert_eq!(voices(&notes), ["TutorialProgress", "TutorialSlower"]);
        let shown = |level: &str| {
            tutorial_shown(Shown {
                voices: voices(&notes).into_iter().map(str::to_owned).collect(),
                level: level.to_owned(),
            })
        };
        assert_eq!(shown("Quiet"), [1]);
        assert_eq!(shown("Helpful"), [0, 1]);
    }

    #[test]
    fn each_distinct_finding_is_one_stable_advisory_note() {
        let ask = |findings: &[&str]| {
            revision(Revision {
                run_id: "r1".to_owned(),
                findings: findings.iter().map(|s| (*s).to_owned()).collect(),
            })
        };
        let notes = ask(&["gains web", "gains web", "gains X"]);
        assert_eq!(notes.len(), 2);
        assert!(notes.iter().all(|n| n.voice == "RevisionNeedsKeeper"));
        let ids = |n: &[Note]| n.iter().map(|n| n.id.clone()).collect::<Vec<_>>();
        assert_eq!(ids(&notes), ids(&ask(&["gains web", "gains X"])));
        assert!(ask(&[]).is_empty());
    }
}
