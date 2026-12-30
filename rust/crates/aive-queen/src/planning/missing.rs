//! What she found missing, and what she says once about it.

use serde::{Deserialize, Serialize};

use super::gate::QueenLevel;
use crate::text::{line, note_id};

/// What she found missing. A closed set: the keeper's words for each live in the app, never in run text.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize, Deserialize)]
pub(crate) enum MissingKind {
    NoSource,
    NoPlanner,
    NoReviewer,
    PairBroken,
    SameSource,
    /// The reviewer was not asked: its model has no price under a dollar cap.
    ReviewerSkippedNoPrice,
    /// The reviewer was not asked: the hourly cap has no room.
    ReviewerSkippedOverCap,
    /// The reviewer was not asked: the Source has no room.
    ReviewerSkippedNoRoom,
    /// The reviewer was not asked: there is no second Source.
    ReviewerSkippedNoSecondSource,
    /// Her own model was needed (the tutorial's start, a dispute) and there was no usable Source for it.
    QueenAway,
}

impl MissingKind {
    /// The name the app knows it by, part of a note's id.
    fn name(self) -> &'static str {
        match self {
            Self::NoSource => "NoSource",
            Self::NoPlanner => "NoPlanner",
            Self::NoReviewer => "NoReviewer",
            Self::PairBroken => "PairBroken",
            Self::SameSource => "SameSource",
            Self::ReviewerSkippedNoPrice => "ReviewerSkippedNoPrice",
            Self::ReviewerSkippedOverCap => "ReviewerSkippedOverCap",
            Self::ReviewerSkippedNoRoom => "ReviewerSkippedNoRoom",
            Self::ReviewerSkippedNoSecondSource => "ReviewerSkippedNoSecondSource",
            Self::QueenAway => "QueenAway",
        }
    }

    /// The sentence she says about it, by the app's name for it.
    fn voice(self) -> &'static str {
        match self {
            Self::NoSource => "MissingNoSource",
            Self::NoPlanner => "MissingNoPlanner",
            Self::NoReviewer => "MissingNoReviewer",
            Self::PairBroken => "MissingPairBroken",
            Self::SameSource => "MissingSameSource",
            Self::ReviewerSkippedNoPrice => "MissingReviewerNoPrice",
            Self::ReviewerSkippedOverCap => "MissingReviewerOverCap",
            Self::ReviewerSkippedNoRoom => "MissingReviewerNoRoom",
            Self::ReviewerSkippedNoSecondSource => "MissingReviewerNoSecondSource",
            Self::QueenAway => "MissingQueenAway",
        }
    }
}

/// Where the keeper goes to get it: an existing place, never a new one.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize, Deserialize)]
pub(crate) enum MissingFix {
    ConnectSource,
    EnableRole,
    EditRole,
    RaiseCap,
}

/// One missing thing. `detail` is a role name or a short rule, never model text.
#[derive(Clone, PartialEq, Eq, Debug, Serialize, Deserialize)]
pub(crate) struct Missing {
    pub(crate) kind: MissingKind,
    pub(crate) detail: Option<String>,
    pub(crate) fix: MissingFix,
}

impl Missing {
    /// One with nothing more to name.
    pub(crate) fn plain(kind: MissingKind, fix: MissingFix) -> Self {
        Self {
            kind,
            detail: None,
            fix,
        }
    }
}

/// The Sources that can answer and the two roles' own pins.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct PlanningAsk {
    pub(crate) linked_source_ids: Vec<String>,
    pub(crate) planner_pin: Option<String>,
    pub(crate) reviewer_pin: Option<String>,
}

/// What is missing for her to plan and review (no model needed): no linked Source at all, or a planner and reviewer that
/// would both run on the same Source (only role independence then, a second Source would be a truer second opinion).
pub(crate) fn for_planning(ask: &PlanningAsk) -> Vec<Missing> {
    let Some(first) = ask.linked_source_ids.first() else {
        return vec![Missing::plain(
            MissingKind::NoSource,
            MissingFix::ConnectSource,
        )];
    };
    let planner = ask.planner_pin.as_ref().unwrap_or(first);
    let reviewer = ask
        .reviewer_pin
        .as_ref()
        .or_else(|| ask.linked_source_ids.iter().find(|id| *id != planner))
        .unwrap_or(planner);
    if planner == reviewer && ask.reviewer_pin.is_none() {
        vec![Missing {
            kind: MissingKind::SameSource,
            detail: Some(reviewer.clone()),
            fix: MissingFix::ConnectSource,
        }]
    } else {
        Vec::new()
    }
}

/// The missing things of one run, and how much she tells.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct NotesAsk {
    run_id: String,
    missing: Vec<Missing>,
    level: QueenLevel,
}

/// One note to write: its stable id, its sentence, the slots of it and the place it leads to.
#[derive(Serialize)]
pub(crate) struct Note {
    id: String,
    voice: &'static str,
    args: Vec<String>,
    link: &'static str,
}

/// What she says once in Messages: one note per missing thing, with a link to the existing place where it is fixed. The
/// advice that a second Source would give a truer second opinion is only for Helpful; the rest block her work and are
/// always said. Stable ids, so the same state gives the same notes.
pub(crate) fn notes(ask: &NotesAsk) -> Vec<Note> {
    ask.missing
        .iter()
        .filter(|thing| thing.kind != MissingKind::SameSource || ask.level == QueenLevel::Helpful)
        .map(|thing| {
            let detail = thing.detail.as_deref().unwrap_or_default();
            let args = match thing.kind {
                MissingKind::NoPlanner | MissingKind::NoReviewer | MissingKind::PairBroken => {
                    vec![line(detail, 80)]
                }
                _ => Vec::new(),
            };
            let link = match thing.fix {
                MissingFix::ConnectSource => "Connections",
                MissingFix::EnableRole | MissingFix::EditRole => "Roster",
                MissingFix::RaiseCap => "Limits",
            };
            Note {
                id: note_id(&[&ask.run_id, "missing", thing.kind.name(), detail]),
                voice: thing.kind.voice(),
                args,
                link,
            }
        })
        .collect()
}

/// What she adds to a run's known missing things when her own model is needed (the tutorial's start) and none is usable:
/// one `QueenAway` line, leading to Connections. Nothing when she already said there is no Source (`NoSource` or
/// `QueenAway`), so it is said once per run and never repeated.
pub(crate) fn when_queen_away(known: &[Missing]) -> Option<Missing> {
    let said = known
        .iter()
        .any(|m| matches!(m.kind, MissingKind::NoSource | MissingKind::QueenAway));
    (!said).then(|| Missing::plain(MissingKind::QueenAway, MissingFix::ConnectSource))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn planning(linked: &[&str], planner: Option<&str>, reviewer: Option<&str>) -> Vec<Missing> {
        for_planning(&PlanningAsk {
            linked_source_ids: linked.iter().map(|s| (*s).to_owned()).collect(),
            planner_pin: planner.map(str::to_owned),
            reviewer_pin: reviewer.map(str::to_owned),
        })
    }

    fn said(missing: Missing, level: QueenLevel) -> Vec<Note> {
        notes(&NotesAsk {
            run_id: "run-1".to_owned(),
            missing: vec![missing],
            level,
        })
    }

    #[test]
    fn no_source_and_same_source_are_missing_things() {
        assert_eq!(
            planning(&[], None, None),
            [Missing::plain(
                MissingKind::NoSource,
                MissingFix::ConnectSource
            )]
        );
        assert_eq!(
            planning(&["a"], None, None)[0].kind,
            MissingKind::SameSource
        );
        assert!(planning(&["a", "b"], None, None).is_empty());
        assert!(planning(&["a"], Some("a"), Some("a")).is_empty());
    }

    #[test]
    fn a_note_links_to_where_it_is_fixed_and_names_the_role() {
        let planner = Missing {
            kind: MissingKind::NoPlanner,
            detail: Some("Planner".to_owned()),
            fix: MissingFix::EnableRole,
        };
        let note = said(planner, QueenLevel::Quiet).remove(0);
        assert_eq!(
            (note.voice, note.link, note.args.as_slice()),
            (
                "MissingNoPlanner",
                "Roster",
                ["Planner".to_owned()].as_slice()
            )
        );
        assert_eq!(
            note.id,
            note_id(&["run-1", "missing", "NoPlanner", "Planner"])
        );
        let none = Missing::plain(MissingKind::NoSource, MissingFix::ConnectSource);
        assert_eq!(said(none, QueenLevel::Quiet)[0].link, "Connections");
    }

    #[test]
    fn the_second_opinion_advice_is_only_for_helpful() {
        let same = planning(&["a"], None, None).remove(0);
        assert!(said(same.clone(), QueenLevel::Quiet).is_empty());
        assert_eq!(
            said(same, QueenLevel::Helpful)[0].voice,
            "MissingSameSource"
        );
    }

    #[test]
    fn a_queen_with_no_source_says_so_once() {
        let mut known = vec![Missing::plain(
            MissingKind::NoPlanner,
            MissingFix::EnableRole,
        )];
        let added = when_queen_away(&known).expect("something to add");
        assert_eq!(added.kind, MissingKind::QueenAway);
        known.push(added);
        assert_eq!(when_queen_away(&known), None);
        let none = [Missing::plain(
            MissingKind::NoSource,
            MissingFix::ConnectSource,
        )];
        assert_eq!(when_queen_away(&none), None);
    }
}
