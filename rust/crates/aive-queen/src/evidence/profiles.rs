//! How observed specialist outcomes are counted and how many records are kept. Counts of what was seen only: never
//! agreement, accuracy, trust or authority. Counters saturate.
//!
//! Each rule is given the ledger's keys and answers with which record the new one continues (`old`, a position), what its
//! counts become and which other records stay behind it (`keep`, positions in order).

use std::collections::HashSet;

use serde::{Deserialize, Serialize};

use super::{take, trim};

/// Instances whose outcomes are kept.
const PROFILES: usize = 128;
/// Provider sessions whose instance is kept.
const BINDINGS: usize = 512;
/// Directed pairs kept.
const RELATIONSHIPS: usize = 256;
/// Kinds of task kept for one instance.
const SKILLS_PER_SPECIALIST: usize = 16;
/// Skill entries kept in all.
const SKILLS: usize = 1024;
/// Named identities kept.
const PROVISIONED: usize = 64;
/// Limited identities kept.
const RESTRICTIONS: usize = 128;
/// Tools one limit may list.
const RESTRICTED_TOOLS: usize = 32;

/// `value`, one more when the event was seen.
fn count(value: i64, seen: bool) -> i64 {
    if seen {
        value.saturating_add(1)
    } else {
        value
    }
}

/// The position of the one record that matches; none when there is none or more than one.
fn single<T>(all: &[T], matches: impl Fn(&T) -> bool) -> Option<usize> {
    let mut found = (0..all.len()).filter(|&i| matches(&all[i]));
    found.next().filter(|_| found.next().is_none())
}

/// The records that stay behind a new one at the front: those that are not replaced, up to the bound less one.
fn behind<T>(all: &[T], replaced: impl Fn(&T) -> bool, bound: usize) -> Vec<usize> {
    (0..all.len())
        .filter(|&i| !replaced(&all[i]))
        .take(bound - 1)
        .collect()
}

/// The counts of one instance.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Profile {
    id: String,
    role_id: String,
    answered: i64,
    empty: i64,
    failed: i64,
    timed_out: i64,
    managed_sessions: i64,
}

/// A session being bound to an instance.
#[derive(Deserialize)]
pub(super) struct Bound {
    profiles: Vec<Profile>,
    bindings: usize,
    id: String,
}

/// What the binding changes.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Binding {
    old: Option<usize>,
    managed_sessions: i64,
    keep: Vec<usize>,
    keep_bindings: usize,
}

/// A newly bound provider session counts once for its instance.
pub(super) fn bound(ask: Bound) -> Binding {
    let old = single(&ask.profiles, |p| p.id == ask.id);
    Binding {
        old,
        managed_sessions: count(old.map_or(0, |i| ask.profiles[i].managed_sessions), true),
        keep: behind(&ask.profiles, |p| p.id == ask.id, PROFILES),
        keep_bindings: ask.bindings.min(BINDINGS - 1),
    }
}

/// How one returned call ended.
#[derive(Clone, Copy, PartialEq, Eq, Deserialize)]
pub(super) enum Outcome {
    Answered,
    Empty,
    Failed,
    TimedOut,
}

/// A returned call to count.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Observed {
    profiles: Vec<Profile>,
    id: String,
    role_id: String,
    outcome: Outcome,
}

/// The instance's counts after it.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Counted {
    /// The instance is recorded under another role: nothing may be written.
    refused: bool,
    old: Option<usize>,
    answered: i64,
    empty: i64,
    failed: i64,
    timed_out: i64,
    keep: Vec<usize>,
}

/// Counts a returned invocation outcome under the instance's profile.
pub(super) fn observed(ask: Observed) -> Counted {
    let old = single(&ask.profiles, |p| p.id == ask.id);
    let was = old.map(|i| &ask.profiles[i]);
    let of = |field: fn(&Profile) -> i64, outcome: Outcome| {
        count(was.map_or(0, field), ask.outcome == outcome)
    };
    Counted {
        refused: was.is_some_and(|p| p.role_id != take(&ask.role_id, 128)),
        old,
        answered: of(|p| p.answered, Outcome::Answered),
        empty: of(|p| p.empty, Outcome::Empty),
        failed: of(|p| p.failed, Outcome::Failed),
        timed_out: of(|p| p.timed_out, Outcome::TimedOut),
        keep: behind(&ask.profiles, |p| p.id == ask.id, PROFILES),
    }
}

/// What happened to one peer note.
#[derive(Clone, Copy, PartialEq, Eq, Deserialize)]
pub(super) enum Event {
    Accepted,
    Rejected,
    Uncertain,
    Acknowledged,
}

/// The counts of one directed pair.
#[derive(Deserialize)]
pub(super) struct Pair {
    from: String,
    to: String,
    accepted: i64,
    rejected: i64,
    uncertain: i64,
    acknowledged: i64,
}

/// An event between two instances.
#[derive(Deserialize)]
pub(super) struct Sent {
    relationships: Vec<Pair>,
    from: String,
    to: String,
    event: Event,
}

/// The pair's counts after it.
#[derive(Serialize)]
pub(super) struct Related {
    old: Option<usize>,
    accepted: i64,
    rejected: i64,
    uncertain: i64,
    acknowledged: i64,
    keep: Vec<usize>,
}

/// Counts one observed event in the one direction it happened.
pub(super) fn relationship(ask: Sent) -> Related {
    let same = |p: &Pair| p.from == ask.from && p.to == ask.to;
    let old = single(&ask.relationships, same);
    let was = old.map(|i| &ask.relationships[i]);
    let of =
        |field: fn(&Pair) -> i64, event: Event| count(was.map_or(0, field), ask.event == event);
    Related {
        old,
        accepted: of(|p| p.accepted, Event::Accepted),
        rejected: of(|p| p.rejected, Event::Rejected),
        uncertain: of(|p| p.uncertain, Event::Uncertain),
        acknowledged: of(|p| p.acknowledged, Event::Acknowledged),
        keep: behind(&ask.relationships, same, RELATIONSHIPS),
    }
}

/// The counts of one kind of task for one instance.
#[derive(Deserialize)]
pub(super) struct Skill {
    specialist: String,
    kind: String,
    completed: i64,
    verified: i64,
}

/// A completed task.
#[derive(Deserialize)]
pub(super) struct Done {
    skills: Vec<Skill>,
    specialist: String,
    kind: String,
    verified: bool,
}

/// The kind's counts after it.
#[derive(Serialize)]
pub(super) struct Skilled {
    kind: String,
    old: Option<usize>,
    completed: i64,
    verified: i64,
    keep: Vec<usize>,
}

/// Counts one completed task; verified only when an independent check passed. The kinds kept for an instance are
/// bounded, the least recently seen dropped first.
pub(super) fn skill(ask: Done) -> Skilled {
    let kind = take(trim(&ask.kind), 64).into_owned();
    let same = |s: &Skill| s.specialist == ask.specialist && s.kind == kind;
    let old = single(&ask.skills, same);
    let was = old.map(|i| &ask.skills[i]);
    let others = || (0..ask.skills.len()).filter(|&i| !same(&ask.skills[i]));
    let mine = others()
        .filter(|&i| ask.skills[i].specialist == ask.specialist)
        .take(SKILLS_PER_SPECIALIST - 1);
    let rest = others().filter(|&i| ask.skills[i].specialist != ask.specialist);
    let keep = mine.chain(rest).take(SKILLS - 1).collect();
    Skilled {
        old,
        completed: count(was.map_or(0, |s| s.completed), true),
        verified: count(was.map_or(0, |s| s.verified), ask.verified),
        keep,
        kind,
    }
}

/// The identities held and the one provisioned.
#[derive(Deserialize)]
pub(super) struct Named {
    ids: Vec<String>,
    id: String,
}

/// Where it goes.
#[derive(Serialize)]
pub(super) struct Provisioned {
    old: Option<usize>,
    keep: Vec<usize>,
}

/// Where a provisioned identity goes among the others.
pub(super) fn provisioned(ask: Named) -> Provisioned {
    Provisioned {
        old: single(&ask.ids, |id| *id == ask.id),
        keep: behind(&ask.ids, |id| *id == ask.id, PROVISIONED),
    }
}

/// A limit the keeper sets on an identity.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Limit {
    ids: Vec<String>,
    id: String,
    no_tools: bool,
    tools: Vec<String>,
}

/// The limit as stored.
#[derive(Serialize)]
pub(super) struct Limited {
    /// Whether the identity has a limit at all; setting nothing removes it.
    set: bool,
    tools: Vec<String>,
    keep: Vec<usize>,
}

/// The keeper's limit on one identity as it is stored.
pub(super) fn restricted(ask: Limit) -> Limited {
    let mut seen = HashSet::new();
    let tools: Vec<String> = ask
        .tools
        .iter()
        .map(|t| take(trim(t), 64).into_owned())
        .filter(|t| !t.is_empty() && seen.insert(t.clone()))
        .take(RESTRICTED_TOOLS)
        .collect();
    let set = ask.no_tools || !tools.is_empty();
    let bound = if set { RESTRICTIONS } else { usize::MAX };
    Limited {
        set,
        keep: behind(&ask.ids, |id| *id == ask.id, bound),
        tools,
    }
}

/// A role and the check its task passed.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Check {
    role_id: Option<String>,
    validator_id: String,
}

/// The kind of a task that passed an independent deterministic check: the role and the check.
pub(super) fn skill_kind(ask: Check) -> String {
    let role = ask
        .role_id
        .as_deref()
        .filter(|r| !super::blank(r))
        .unwrap_or("unassigned");
    take(&format!("{role}:{}", ask.validator_id), 64).into_owned()
}

/// Whose verified completions are wanted.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Asked {
    skills: Vec<Skill>,
    specialist: String,
    role_id: String,
}

/// Verified completions of an instance under any kind recorded for the role.
pub(super) fn skill_count(ask: Asked) -> i64 {
    let prefix = format!("{}:", ask.role_id);
    ask.skills
        .iter()
        .filter(|s| s.specialist == ask.specialist && s.kind.starts_with(&prefix))
        .fold(0i64, |total, s| total.saturating_add(s.verified))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn profile(id: &str) -> Profile {
        Profile {
            id: id.to_owned(),
            role_id: "architect".to_owned(),
            answered: 1,
            empty: 0,
            failed: 0,
            timed_out: 0,
            managed_sessions: i64::MAX,
        }
    }

    #[test]
    fn outcomes_count_once_saturate_and_stay_bounded() {
        let all: Vec<Profile> = (0..PROFILES).map(|i| profile(&i.to_string())).collect();
        let out = observed(Observed {
            profiles: all,
            id: "new".to_owned(),
            role_id: "architect".to_owned(),
            outcome: Outcome::TimedOut,
        });
        assert_eq!((out.old, out.timed_out, out.answered), (None, 1, 0));
        assert_eq!(out.keep.len(), PROFILES - 1);
        let out = bound(Bound {
            profiles: vec![profile("a"), profile("b")],
            bindings: 600,
            id: "b".to_owned(),
        });
        assert_eq!(
            (out.old, out.managed_sessions, out.keep),
            (Some(1), i64::MAX, vec![0])
        );
        assert_eq!(out.keep_bindings, BINDINGS - 1);
        let out = observed(Observed {
            profiles: vec![profile("a")],
            id: "a".to_owned(),
            role_id: "reviewer".to_owned(),
            outcome: Outcome::Empty,
        });
        assert!(out.refused);
    }

    #[test]
    fn relationships_are_directional() {
        let out = relationship(Sent {
            relationships: vec![Pair {
                from: "a".to_owned(),
                to: "b".to_owned(),
                accepted: 2,
                rejected: 0,
                uncertain: 0,
                acknowledged: 0,
            }],
            from: "b".to_owned(),
            to: "a".to_owned(),
            event: Event::Rejected,
        });
        assert_eq!((out.old, out.accepted, out.rejected), (None, 0, 1));
        assert_eq!(out.keep, [0]);
    }

    #[test]
    fn skills_are_bounded_per_instance_and_verified_only_by_a_check() {
        let entry = |specialist: &str, kind: String| Skill {
            specialist: specialist.to_owned(),
            kind,
            completed: 1,
            verified: 0,
        };
        let mut skills: Vec<Skill> = (0..20).map(|i| entry("a", format!("k{i}"))).collect();
        skills.push(entry("b", "k".to_owned()));
        let out = skill(Done {
            skills,
            specialist: "a".to_owned(),
            kind: " new ".to_owned(),
            verified: true,
        });
        assert_eq!(
            (out.kind.as_str(), out.completed, out.verified),
            ("new", 1, 1)
        );
        assert_eq!(out.keep.len(), SKILLS_PER_SPECIALIST);
        assert_eq!(out.keep.last(), Some(&20));
    }

    #[test]
    fn kinds_name_role_and_check_and_counts_match_the_role_only() {
        let kind = |role: Option<&str>| {
            skill_kind(Check {
                role_id: role.map(str::to_owned),
                validator_id: "json".to_owned(),
            })
        };
        assert_eq!(kind(Some("reviewer")), "reviewer:json");
        assert_eq!(kind(None), "unassigned:json");
        assert_eq!(kind(Some(&"r".repeat(100))).len(), 64);
        let entry = |specialist: &str, kind: &str, verified| Skill {
            specialist: specialist.to_owned(),
            kind: kind.to_owned(),
            completed: 1,
            verified,
        };
        let total = skill_count(Asked {
            skills: vec![
                entry("e", "a:json", 2),
                entry("e", "a:md", 1),
                entry("e", "ab:json", 9),
                entry("f", "a:json", 7),
            ],
            specialist: "e".to_owned(),
            role_id: "a".to_owned(),
        });
        assert_eq!(total, 3);
    }

    #[test]
    fn a_limit_is_cleaned_and_setting_nothing_removes_it() {
        let run = |no_tools, tools: &[&str]| {
            restricted(Limit {
                ids: vec!["x".to_owned(), "y".to_owned()],
                id: "x".to_owned(),
                no_tools,
                tools: tools.iter().map(|t| (*t).to_owned()).collect(),
            })
        };
        let set = run(false, &[" read ", "read", "  "]);
        assert!(set.set);
        assert_eq!(set.tools, ["read"]);
        assert_eq!(set.keep, [1]);
        assert!(!run(false, &[]).set);
        assert!(run(true, &[]).set);
        let out = provisioned(Named {
            ids: vec!["x".to_owned()],
            id: "x".to_owned(),
        });
        assert_eq!((out.old, out.keep.len()), (Some(0), 0));
    }
}
