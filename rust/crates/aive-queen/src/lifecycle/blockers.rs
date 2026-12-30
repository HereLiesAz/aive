//! Blockers (docs/Step-Templates.md): something that has to be created or obtained for this hive to be complete. Typed
//! data on the run, never a model's opinion: which are added, what state each is in and what she says about them.

use std::collections::HashSet;
use std::sync::LazyLock;

use regex::Regex;
use serde::{Deserialize, Serialize};

use super::{
    after_prefix, blank, same_ignoring_case, trim, Link, Note, Quote, Swarm, TaskStatus,
    CONTRACT_INPUT_MISSING,
};
use crate::text::{line, note_id};

/// The most unmet blockers one hive holds.
const MAX: usize = 8;
/// The most UTF-16 units a blocker's sentence holds.
const MAX_SENTENCE: i64 = 160;
const MAX_ID: usize = 40;
/// A Nanny finding whose subject starts with this names something the hive needs.
const NANNY_PREFIX: &str = "missing:";

static LETTER_OR_DIGIT: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"[\p{L}\p{Nd}]").expect("the pattern is fixed and valid"));

/// Whether a blocker is still wanted, being made, made or let go.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
pub(super) enum BlockerState {
    Open,
    InProgress,
    Done,
    Dropped,
}

impl BlockerState {
    /// Still holds the hive.
    fn unmet(self) -> bool {
        matches!(self, Self::Open | Self::InProgress)
    }

    /// A mark that holds, and the only ones the keeper may make: the other states follow the run.
    pub(super) fn settles(self) -> bool {
        matches!(self, Self::Done | Self::Dropped)
    }
}

/// Who put a blocker on the hive.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
pub(super) enum BlockerOrigin {
    Planner,
    Queen,
    Nanny,
    Keeper,
}

/// A blocker as the app keeps it.
#[derive(Clone, Debug, PartialEq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Blocker {
    id: String,
    sentence: String,
    template_id: Option<String>,
    step_id: Option<String>,
    state: BlockerState,
    origin: BlockerOrigin,
    /// The step that is waiting on this blocker.
    for_step: Option<String>,
}

/// A template of the closed catalog: whether it changes something outside its own output.
#[derive(Clone, Deserialize)]
pub(super) struct Template {
    id: String,
    effectful: bool,
}

/// A blocker somebody asks to add.
#[derive(Default, Deserialize)]
#[serde(rename_all = "camelCase", default)]
struct Wanted {
    id: String,
    sentence: String,
    template_id: Option<String>,
    step_id: Option<String>,
    by_keeper: bool,
    origin: Option<BlockerOrigin>,
    for_step: Option<String>,
}

/// A template id somebody names, and who names it.
#[derive(Deserialize)]
pub(super) struct Starting {
    #[serde(rename = "templateId")]
    template_id: Option<String>,
    #[serde(rename = "byKeeper")]
    by_keeper: bool,
    templates: Vec<Template>,
}

fn clean_id(raw: &str) -> String {
    trim(raw)
        .chars()
        .filter(|c| {
            matches!(c, '-' | '_' | '.')
                || (c.len_utf16() == 1 && LETTER_OR_DIGIT.is_match(c.encode_utf8(&mut [0; 4])))
        })
        .take(MAX_ID)
        .collect()
}

/// The starting template, kept only when it is in the catalog; for the queen only one that changes nothing outside its
/// own output (a keeper may name any).
fn starting_template(
    template_id: Option<&str>,
    by_keeper: bool,
    templates: &[Template],
) -> Option<String> {
    let wanted = trim(template_id?);
    let template = templates.iter().find(|t| t.id == wanted)?;
    (by_keeper || !template.effectful).then(|| template.id.clone())
}

pub(super) fn starting_template_of(ask: Starting) -> Option<String> {
    starting_template(ask.template_id.as_deref(), ask.by_keeper, &ask.templates)
}

/// A planner's blocker line in its three parts.
#[derive(Debug, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Parsed {
    sentence: String,
    template_id: Option<String>,
    step_id: Option<String>,
}

/// `sentence`, `sentence => template-id` or `sentence => template-id @ step-id` as its three parts.
pub(super) fn parse(raw: &str) -> Parsed {
    let part = |s: &str| Some(trim(s)).filter(|s| !s.is_empty()).map(str::to_owned);
    let (head, step) = raw.split_once(" @ ").unwrap_or((raw, ""));
    let (sentence, template) = head.split_once(" => ").unwrap_or((head, ""));
    Parsed {
        sentence: sentence.to_owned(),
        template_id: part(template),
        step_id: part(step),
    }
}

/// The blocker `existing` gains, or none when the sentence is blank, already there, or the list is full. An empty id
/// gets the next free `b<n>`.
fn addition(existing: &[Blocker], wanted: Wanted, templates: &[Template]) -> Option<Blocker> {
    let sentence = line(&wanted.sentence, MAX_SENTENCE);
    // Only what still holds the hive counts against the limit: a settled blocker makes room.
    if blank(&sentence) || existing.iter().filter(|b| b.state.unmet()).count() >= MAX {
        return None;
    }
    if existing
        .iter()
        .any(|b| same_ignoring_case(&b.sentence, &sentence) && b.state != BlockerState::Dropped)
    {
        return None;
    }
    let taken: HashSet<&str> = existing.iter().map(|b| b.id.as_str()).collect();
    let mut id = clean_id(&wanted.id);
    if id.is_empty() || taken.contains(id.as_str()) {
        let mut n = existing.len() + 1;
        while taken.contains(format!("b{n}").as_str()) {
            n += 1;
        }
        id = format!("b{n}");
    }
    let kept = |s: Option<String>| s.map(|s| trim(&s).to_owned()).filter(|s| !s.is_empty());
    Some(Blocker {
        id,
        sentence,
        template_id: starting_template(wanted.template_id.as_deref(), wanted.by_keeper, templates),
        step_id: kept(wanted.step_id),
        state: BlockerState::Open,
        origin: wanted.origin.unwrap_or(if wanted.by_keeper {
            BlockerOrigin::Keeper
        } else {
            BlockerOrigin::Planner
        }),
        for_step: kept(wanted.for_step),
    })
}

/// A list of blockers and one more asked for.
#[derive(Deserialize)]
pub(super) struct Add {
    existing: Vec<Blocker>,
    wanted: Wanted,
    templates: Vec<Template>,
}

pub(super) fn add_one(ask: Add) -> Option<Blocker> {
    addition(&ask.existing, ask.wanted, &ask.templates)
}

/// The planner's plan: its steps' ids and its blockers as written.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Planned {
    step_ids: Vec<String>,
    blockers: Vec<String>,
    templates: Vec<Template>,
}

/// The blockers the planner named: bounded, cleaned, no repeats; unknown templates and steps are dropped.
pub(super) fn nominated(ask: Planned) -> Vec<Blocker> {
    let steps: HashSet<&str> = ask.step_ids.iter().map(String::as_str).collect();
    let mut all = Vec::new();
    for raw in &ask.blockers {
        let parsed = parse(raw);
        let wanted = Wanted {
            sentence: parsed.sentence,
            template_id: parsed.template_id,
            step_id: parsed.step_id.filter(|s| steps.contains(s.as_str())),
            ..Wanted::default()
        };
        if let Some(added) = addition(&all, wanted, &ask.templates) {
            all.push(added);
        }
    }
    all
}

/// What became of the blocker at `at`: its state, and the step it now follows when that is new.
#[derive(Debug, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Change {
    at: usize,
    state: BlockerState,
    step_id: Option<String>,
}

/// What each blocker's state is now, from the run. Done and Dropped hold. A blocker with a step follows that step; one
/// with none is answered by what the creatures hand in.
fn changes(blockers: &[Blocker], swarm: &Swarm) -> Vec<Change> {
    // A finished step answers one blocker: the steps blockers already follow are not offered again.
    let mut claimed: HashSet<&str> = blockers
        .iter()
        .filter_map(|b| b.step_id.as_deref())
        .collect();
    let mut out = Vec::new();
    for (at, blocker) in blockers.iter().enumerate() {
        if blocker.state.settles() {
            continue;
        }
        let change = match blocker.step_id.as_deref() {
            None => without_step(blocker, swarm, &mut claimed),
            Some(step_id) => {
                if !swarm.has_step(step_id) {
                    continue;
                }
                let state = match swarm.of_step(step_id).map(|r| r.status) {
                    Some(TaskStatus::Completed) => BlockerState::Done,
                    Some(
                        TaskStatus::Running
                        | TaskStatus::Planning
                        | TaskStatus::Verifying
                        | TaskStatus::Retrying,
                    ) => BlockerState::InProgress,
                    Some(TaskStatus::Failed | TaskStatus::Escalated | TaskStatus::Cancelled) => {
                        BlockerState::Open
                    }
                    _ => blocker.state,
                };
                (state != blocker.state).then_some((state, None))
            }
        };
        if let Some((state, step_id)) = change {
            out.push(Change { at, state, step_id });
        }
    }
    out
}

/// A blocker with no step of its own: the step waiting on it is no longer held for the input, or a finished step made
/// from its starting template has output. It then follows that step.
fn without_step<'a>(
    blocker: &Blocker,
    swarm: &'a Swarm,
    claimed: &mut HashSet<&'a str>,
) -> Option<(BlockerState, Option<String>)> {
    if let Some(for_step) = blocker.for_step.as_deref() {
        let waiting = swarm.of_step(for_step)?;
        let held = waiting.blocking_code.as_deref() == Some(CONTRACT_INPUT_MISSING);
        return (!held).then_some((BlockerState::Done, None));
    }
    let template_id = blocker.template_id.as_deref()?;
    let made = swarm.tasks.iter().find(|task| {
        !claimed.contains(task.id.as_str())
            && task.template_id.as_deref() == Some(template_id)
            && swarm
                .filed(&task.id)
                .is_some_and(|r| r.status == TaskStatus::Completed && r.has_artifacts)
    })?;
    claimed.insert(made.id.as_str());
    Some((BlockerState::Done, Some(made.id.clone())))
}

fn apply(blockers: &mut [Blocker], changes: &[Change]) {
    for change in changes {
        let blocker = &mut blockers[change.at];
        blocker.state = change.state;
        if change.step_id.is_some() {
            blocker.step_id.clone_from(&change.step_id);
        }
    }
}

/// Whether nothing still holds the hive once each blocker is brought up to date with the run.
pub(super) fn all_met(mut blockers: Vec<Blocker>, swarm: &Swarm) -> bool {
    let found = changes(&blockers, swarm);
    apply(&mut blockers, &found);
    !blockers.iter().any(|b| b.state.unmet())
}

/// Blockers against a run.
#[derive(Deserialize)]
pub(super) struct InRun {
    swarm: Swarm,
    blockers: Vec<Blocker>,
}

pub(super) fn resolve(ask: InRun) -> Vec<Change> {
    changes(&ask.blockers, &ask.swarm)
}

/// The blockers gained by `existing` for the steps held because a required input has no value: one per step, never
/// added again.
fn held(existing: &[Blocker], swarm: &Swarm) -> Vec<Blocker> {
    let mut all = existing.to_vec();
    for task in &swarm.tasks {
        let Some(task_run) = swarm.filed(&task.id) else {
            continue;
        };
        if task_run.blocking_code.as_deref() != Some(CONTRACT_INPUT_MISSING)
            || task_run.status.terminal()
        {
            continue;
        }
        let Some(sentence) = &task.held_sentence else {
            continue;
        };
        if all.iter().any(|b| b.for_step.as_deref() == Some(&task.id)) {
            continue;
        }
        let wanted = Wanted {
            sentence: sentence.clone(),
            origin: Some(BlockerOrigin::Queen),
            for_step: Some(task.id.clone()),
            ..Wanted::default()
        };
        if let Some(added) = addition(&all, wanted, &[]) {
            all.push(added);
        }
    }
    all.split_off(existing.len())
}

pub(super) fn from_held_steps(ask: InRun) -> Vec<Blocker> {
    held(&ask.blockers, &ask.swarm)
}

/// A finding of the Nanny's, as far as these rules read it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Finding {
    subject: String,
    observation: String,
    task_id: Option<String>,
}

/// The blockers gained by `existing` for the Nanny's findings that name something missing, once each.
fn nanny(existing: &[Blocker], findings: &[Finding], step_ids: &[&str]) -> Vec<Blocker> {
    let mut all = existing.to_vec();
    for finding in findings {
        if after_prefix(trim(&finding.subject), NANNY_PREFIX).is_none() {
            continue;
        }
        let sentence = line(&finding.observation, MAX_SENTENCE);
        if blank(&sentence)
            || all
                .iter()
                .any(|b| same_ignoring_case(&b.sentence, &sentence))
        {
            continue;
        }
        // A finding about one of the swarm's steps follows that step, so the blocker has a way to be resolved.
        let step_id = finding
            .task_id
            .clone()
            .filter(|id| step_ids.contains(&id.as_str()));
        let wanted = Wanted {
            sentence,
            step_id,
            origin: Some(BlockerOrigin::Nanny),
            ..Wanted::default()
        };
        if let Some(added) = addition(&all, wanted, &[]) {
            all.push(added);
        }
    }
    all.split_off(existing.len())
}

/// A list of blockers and the findings that may add to it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Findings {
    existing: Vec<Blocker>,
    findings: Vec<Finding>,
    step_ids: Vec<String>,
}

pub(super) fn from_nanny(ask: Findings) -> Vec<Blocker> {
    let steps: Vec<&str> = ask.step_ids.iter().map(String::as_str).collect();
    nanny(&ask.existing, &ask.findings, &steps)
}

/// A list of blockers, the run they are held against and the Nanny's findings.
#[derive(Deserialize)]
pub(super) struct Live {
    swarm: Swarm,
    blockers: Vec<Blocker>,
    findings: Vec<Finding>,
}

/// What is added, and then what changes in the list with the additions on its end.
#[derive(Serialize)]
pub(super) struct Lived {
    added: Vec<Blocker>,
    changes: Vec<Change>,
}

/// The blockers as the run stands now: what she and the Nanny found added, then what the creatures made resolved.
pub(super) fn live(ask: Live) -> Lived {
    let mut all = ask.blockers;
    let before = all.len();
    let found = held(&all, &ask.swarm);
    all.extend(found);
    let steps: Vec<&str> = ask.swarm.tasks.iter().map(|t| t.id.as_str()).collect();
    let found = nanny(&all, &ask.findings, &steps);
    all.extend(found);
    Lived {
        changes: changes(&all, &ask.swarm),
        added: all.split_off(before),
    }
}

/// The places of the blockers a finished hive hands to the next one: every one still unmet, at most [`MAX`].
pub(super) fn carry_forward(finished: &[Blocker]) -> Vec<usize> {
    finished
        .iter()
        .enumerate()
        .filter(|(_, b)| b.state.unmet())
        .map(|(at, _)| at)
        .take(MAX)
        .collect()
}

/// An input of a template.
#[derive(Deserialize)]
pub(super) struct Port {
    name: String,
    required: bool,
}

/// What the queen needs to know of a starting template to make a step of it.
#[derive(Deserialize)]
pub(super) struct StartingStep {
    effectful: bool,
    inputs: Vec<Port>,
}

/// A blocker that is to get a step.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Assign {
    blocker: Blocker,
    /// The catalog's template of the blocker's starting template id, when it has one.
    template: Option<StartingStep>,
    step_ids: Vec<String>,
    by_keeper: bool,
}

/// Either why no step is made, or the step to make: its id, its name and the port that takes the blocker's sentence.
#[derive(Debug, Default, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Assigned {
    refused: Option<&'static str>,
    step_id: String,
    name: String,
    port: Option<String>,
}

fn refused(why: &'static str) -> Assigned {
    Assigned {
        refused: Some(why),
        ..Assigned::default()
    }
}

/// Whether a blocker gets a step from its starting template, and as what. An effectful template is the keeper's.
pub(super) fn step_for(ask: Assign) -> Assigned {
    let blocker = &ask.blocker;
    if blocker.template_id.is_none() {
        return refused("NoTemplate");
    }
    let Some(template) = ask.template else {
        return refused("UnknownTemplate");
    };
    if template.effectful && !ask.by_keeper {
        return refused("Effectful");
    }
    if blocker
        .step_id
        .as_ref()
        .is_some_and(|id| ask.step_ids.contains(id))
    {
        return refused("HasStep");
    }
    let clean = clean_id(&blocker.id);
    let stem = format!("blocker-{}", if clean.is_empty() { "step" } else { &clean });
    let mut step_id = stem.clone();
    let mut n = 2;
    while ask.step_ids.contains(&step_id) {
        step_id = format!("{stem}-{n}");
        n += 1;
    }
    Assigned {
        refused: None,
        step_id,
        name: line(&blocker.sentence, 40),
        port: template
            .inputs
            .into_iter()
            .find(|p| p.required)
            .map(|p| p.name),
    }
}

/// What she says once about each blocker: what is still missing, or what has been made. Its words are on a quoted line.
pub(super) fn notes(ask: InRun) -> Vec<Note> {
    let InRun {
        swarm,
        mut blockers,
    } = ask;
    let found = changes(&blockers, &swarm);
    apply(&mut blockers, &found);
    blockers
        .iter()
        .filter_map(|blocker| {
            let has = |id: &Option<String>| id.clone().filter(|id| swarm.has_step(id));
            let link = has(&blocker.step_id)
                .or_else(|| has(&blocker.for_step))
                .map_or_else(Link::story, |id| Link::creature(&id, "Work"));
            let (voice, label, state) = match blocker.state {
                BlockerState::Done => ("BlockerMade", "NowMade", "Done"),
                BlockerState::Dropped => return None,
                BlockerState::Open | BlockerState::InProgress => (
                    match blocker.origin {
                        BlockerOrigin::Queen => "BlockerAddedQueen",
                        BlockerOrigin::Nanny => "BlockerAddedNanny",
                        BlockerOrigin::Planner | BlockerOrigin::Keeper => "MissingBlocker",
                    },
                    "StillMissing",
                    if blocker.state == BlockerState::Open {
                        "Open"
                    } else {
                        "InProgress"
                    },
                ),
            };
            Some(Note {
                id: note_id(&[&swarm.run_id, "missing", "blocker", &blocker.id, state]),
                voice,
                args: Vec::new(),
                link: Some(link),
                quotes: vec![Quote {
                    label,
                    text: line(&blocker.sentence, MAX_SENTENCE),
                }],
            })
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::super::fixtures::*;
    use super::super::{RunStatus, Task};
    use super::*;

    fn catalog() -> Vec<Template> {
        [
            ("design-page", false),
            ("sheet-table", false),
            ("prepare-files-for-repository", true),
            ("remove-in-connected-source", true),
        ]
        .into_iter()
        .map(|(id, effectful)| Template {
            id: id.to_owned(),
            effectful,
        })
        .collect()
    }

    fn blocker(id: &str, sentence: &str) -> Blocker {
        Blocker {
            id: id.to_owned(),
            sentence: sentence.to_owned(),
            template_id: None,
            step_id: None,
            state: BlockerState::Open,
            origin: BlockerOrigin::Planner,
            for_step: None,
        }
    }

    fn templated(id: &str, sentence: &str) -> Blocker {
        Blocker {
            template_id: Some("sheet-table".to_owned()),
            ..blocker(id, sentence)
        }
    }

    fn keeper(sentence: &str) -> Wanted {
        Wanted {
            sentence: sentence.to_owned(),
            by_keeper: true,
            ..Wanted::default()
        }
    }

    fn one_step(status: TaskStatus) -> Swarm {
        swarm(
            vec![task("a")],
            RunStatus::Running,
            vec![state("a", status)],
        )
    }

    fn resolved(blockers: &[Blocker], swarm: &Swarm) -> Vec<Blocker> {
        let mut out = blockers.to_vec();
        let found = changes(&out, swarm);
        apply(&mut out, &found);
        out
    }

    fn states(blockers: &[Blocker]) -> Vec<BlockerState> {
        blockers.iter().map(|b| b.state).collect()
    }

    #[test]
    fn the_words_of_a_plan_are_read_and_anything_unknown_is_dropped() {
        let parsed = parse("a page => make-page @ a");
        assert_eq!(parsed.sentence, "a page");
        assert_eq!(parsed.template_id.as_deref(), Some("make-page"));
        assert_eq!(parsed.step_id.as_deref(), Some("a"));
        assert_eq!(parse("a page").template_id, None);
        let found = nominated(Planned {
            step_ids: vec!["a".to_owned()],
            blockers: [
                "The landing page => design-page @ a",
                "A table => nope @ zzz",
                "  ",
                "The landing page",
                "Files => prepare-files-for-repository",
            ]
            .map(str::to_owned)
            .to_vec(),
            templates: catalog(),
        });
        let sentences: Vec<&str> = found.iter().map(|b| b.sentence.as_str()).collect();
        assert_eq!(sentences, ["The landing page", "A table", "Files"]);
        assert_eq!(found[0].template_id.as_deref(), Some("design-page"));
        assert_eq!(found[0].step_id.as_deref(), Some("a"));
        assert_eq!(found[1].template_id, None);
        assert_eq!(found[1].step_id, None);
        // The queen's own pick may not be a step that changes something outside its output.
        assert_eq!(found[2].template_id, None);
        let ids: Vec<&str> = found.iter().map(|b| b.id.as_str()).collect();
        assert_eq!(ids, ["b1", "b2", "b3"]);
    }

    #[test]
    fn the_keeper_may_name_any_template_of_the_catalog_and_the_list_is_bounded() {
        let wanted = Wanted {
            template_id: Some("remove-in-connected-source".to_owned()),
            ..keeper("Remove the old row")
        };
        let added = addition(&[], wanted, &catalog()).unwrap();
        assert_eq!(
            added.template_id.as_deref(),
            Some("remove-in-connected-source")
        );
        assert_eq!(added.origin, BlockerOrigin::Keeper);
        let mut many = Vec::new();
        for i in 0..20 {
            many.extend(addition(&many, keeper(&format!("Thing {i}")), &[]));
        }
        assert_eq!(many.len(), MAX);
        assert_eq!(addition(&many, keeper("Another"), &[]), None);
        let one = [blocker("b1", "A comparison table")];
        assert_eq!(addition(&one, keeper("a comparison TABLE"), &[]), None);
    }

    #[test]
    fn a_blocker_follows_its_step_and_a_mark_holds() {
        let open = [
            Blocker {
                step_id: Some("a".to_owned()),
                ..blocker("b1", "The page")
            },
            Blocker {
                state: BlockerState::Dropped,
                ..blocker("b2", "Dropped one")
            },
        ];
        let running = one_step(TaskStatus::Running);
        assert_eq!(resolved(&open, &running)[0].state, BlockerState::InProgress);
        let done = one_step(TaskStatus::Completed);
        assert_eq!(resolved(&open, &done)[0].state, BlockerState::Done);
        assert_eq!(resolved(&open, &done)[1].state, BlockerState::Dropped);
        let failed = one_step(TaskStatus::Failed);
        assert_eq!(resolved(&open, &failed)[0].state, BlockerState::Open);
        assert!(!all_met(open.to_vec(), &running));
        assert!(all_met(open.to_vec(), &done));
        assert!(BlockerState::Done.settles() && BlockerState::Dropped.settles());
        assert!(!BlockerState::Open.settles() && !BlockerState::InProgress.settles());
    }

    #[test]
    fn a_blocker_with_a_starting_template_becomes_a_step() {
        let ask = |blocker: Blocker, template: Option<bool>| {
            step_for(Assign {
                blocker,
                template: template.map(|effectful| StartingStep {
                    effectful,
                    inputs: vec![Port {
                        name: "brief".to_owned(),
                        required: true,
                    }],
                }),
                step_ids: vec!["a".to_owned(), "blocker-b1".to_owned()],
                by_keeper: false,
            })
        };
        let made = ask(templated("b1", "A comparison table"), Some(false));
        assert_eq!(made.refused, None);
        assert_eq!(made.step_id, "blocker-b1-2");
        assert_eq!(made.port.as_deref(), Some("brief"));
        assert_eq!(made.name, "A comparison table");
        assert_eq!(ask(blocker("b1", "x"), None).refused, Some("NoTemplate"));
        assert_eq!(
            ask(templated("b1", "x"), None).refused,
            Some("UnknownTemplate")
        );
        assert_eq!(
            ask(templated("b1", "x"), Some(true)).refused,
            Some("Effectful")
        );
        let has = Blocker {
            step_id: Some("a".to_owned()),
            ..templated("b1", "x")
        };
        assert_eq!(ask(has, Some(false)).refused, Some("HasStep"));
    }

    #[test]
    fn what_is_still_missing_is_carried_to_the_next_hive() {
        let finished = [
            Blocker {
                state: BlockerState::InProgress,
                ..templated("b1", "A table")
            },
            Blocker {
                state: BlockerState::Done,
                ..blocker("b2", "A page")
            },
            Blocker {
                state: BlockerState::Dropped,
                ..blocker("b3", "A diagram")
            },
        ];
        assert_eq!(carry_forward(&finished), [0]);
    }

    fn held_swarm(status: TaskStatus, is_held: bool) -> Swarm {
        let held_task = Task {
            held_sentence: is_held.then(|| "The table needs its source".to_owned()),
            ..task("held")
        };
        let mut run = state("held", status);
        if is_held {
            run = because(run, CONTRACT_INPUT_MISSING, "needs its input");
        }
        swarm(
            vec![task("a"), held_task],
            RunStatus::Running,
            vec![state("a", TaskStatus::Running), run],
        )
    }

    fn living(existing: &[Blocker], swarm: Swarm) -> Vec<Blocker> {
        let lived = live(Live {
            swarm,
            blockers: existing.to_vec(),
            findings: Vec::new(),
        });
        let mut all = existing.to_vec();
        all.extend(lived.added);
        apply(&mut all, &lived.changes);
        all
    }

    #[test]
    fn a_step_held_for_an_input_adds_one_blocker_and_it_is_resolved_when_the_input_is_there() {
        let added = living(&[], held_swarm(TaskStatus::Blocked, true));
        assert_eq!(added.len(), 1);
        assert_eq!(added[0].origin, BlockerOrigin::Queen);
        assert_eq!(added[0].for_step.as_deref(), Some("held"));
        assert_eq!(added[0].state, BlockerState::Open);
        assert_eq!(living(&added, held_swarm(TaskStatus::Blocked, true)), added);
        let fed = living(&added, held_swarm(TaskStatus::Running, false));
        assert_eq!(states(&fed), [BlockerState::Done]);
        let mut dropped = added.clone();
        dropped[0].state = BlockerState::Dropped;
        assert_eq!(
            living(&dropped, held_swarm(TaskStatus::Blocked, true)),
            dropped
        );
        let said = notes(InRun {
            swarm: held_swarm(TaskStatus::Blocked, true),
            blockers: added,
        });
        assert_eq!(said[0].voice, "BlockerAddedQueen");
        assert_eq!(said[0].link, Some(Link::creature("held", "Work")));
        assert_eq!(said[0].quotes[0].label, "StillMissing");
    }

    fn finding(subject: &str, observation: &str, task_id: Option<&str>) -> Finding {
        Finding {
            subject: subject.to_owned(),
            observation: observation.to_owned(),
            task_id: task_id.map(str::to_owned),
        }
    }

    #[test]
    fn a_nanny_finding_that_names_something_missing_becomes_a_blocker_once() {
        let findings = [
            finding(
                "Missing: the pricing page",
                "The pricing page does not exist yet",
                None,
            ),
            finding("a", "Something else the Nanny saw", None),
        ];
        let added = nanny(&[], &findings, &["a"]);
        assert_eq!(added.len(), 1);
        assert_eq!(added[0].sentence, "The pricing page does not exist yet");
        assert_eq!(added[0].origin, BlockerOrigin::Nanny);
        assert!(nanny(&added, &findings, &["a"]).is_empty());
        let said = notes(InRun {
            swarm: one_step(TaskStatus::Running),
            blockers: added,
        });
        assert_eq!(said[0].voice, "BlockerAddedNanny");
        assert_eq!(said[0].link, Some(Link::story()));
        let about = nanny(
            &[],
            &[finding("missing: the totals", "No totals", Some("a"))],
            &["a"],
        );
        assert_eq!(about[0].step_id.as_deref(), Some("a"));
    }

    #[test]
    fn a_finished_output_of_the_starting_template_answers_one_blocker() {
        let made = Task {
            template_id: Some("sheet-table".to_owned()),
            ..task("made")
        };
        let run = |artifact: bool| {
            let mut finished = state("made", TaskStatus::Completed);
            if artifact {
                finished = left_artifact(finished);
            }
            swarm(
                vec![
                    task("a"),
                    Task {
                        template_id: made.template_id.clone(),
                        ..task("made")
                    },
                ],
                RunStatus::Running,
                vec![state("a", TaskStatus::Running), finished],
            )
        };
        let two = [
            templated("b1", "A pricing table"),
            templated("b2", "A feature table"),
        ];
        assert_eq!(
            states(&resolved(&two, &run(false))),
            [BlockerState::Open, BlockerState::Open]
        );
        let first = resolved(&two, &run(true));
        assert_eq!(states(&first), [BlockerState::Done, BlockerState::Open]);
        assert_eq!(first[0].step_id.as_deref(), Some("made"));
        assert_eq!(states(&resolved(&first, &run(true))), states(&first));
        let said = notes(InRun {
            swarm: run(true),
            blockers: two.to_vec(),
        });
        assert_eq!(said[0].voice, "BlockerMade");
        assert_eq!(said[0].quotes[0].label, "NowMade");
    }
}
