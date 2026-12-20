//! The action fold (`ActionFrameText.kt`, `ActionFold.kt`, and `actionFolds` / the action `BridgeFold` of `MemoryConsolidation.kt`).
//!
//! An action is banked as one canonical text, read back only from a section whose source kind is `Action`:
//!
//! ```text
//! ACTION mcp:mcp-github01/search_issues ok gate=McpConsentRun effect=false
//!  query = "flaky test"
//!  limit = 5
//! RESULT
//! <the server's raw text, to the end>
//! ```
//!
//! Repeated actions of one frame (the operation, the sorted argument names, ok or error) whose arguments vary fold into one memory in
//! which the varying arguments are **slots**: the skeleton text has `_` for a slot and no result, and the variant register keeps one
//! `Variant` per value a slot took. The fold judges nothing and removes nothing. Between actions the only contrast is the same call
//! with the same values that ran and failed ([`contrast`]). Argument values are `kotlinx.serialization` JSON elements ([`Json`]).

use std::collections::{BTreeMap, HashMap, HashSet};

use super::condense::{fold_batch, Batch};
use super::contrast::{self, Contrast, Slot};
use super::json::Json;
use super::kt::{cmp_utf16, stable_hash, trim_end};
use super::model::{Bank, Edge, Episode, Node, NodeKind, Policy, Relation};
use super::variant::{attestation, derived_from_action, FILLER_KEY, FRAME_KEY, SUBJECT};

pub const MARKER: &str = "ACTION";
pub const SOURCE: &str = "action-fold";
pub const FRAME: &str = "actionFrame";
pub const SLOTS: &str = "slots";
pub const ID_PREFIX: &str = "action:";
/// An open slot, as it is written in a folded memory's text.
pub const SLOT: &str = "_";
/// The register's slot names for the two header facts that can vary.
pub const GATE: &str = "gate";
pub const EFFECT: &str = "effect";
const RESULT_LINE: &str = "RESULT";

/// `ActionGate`: what the keeper's consent rule did for one action, a fact and never a verdict.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ActionGate {
    None,
    McpConsentAlways,
    McpConsentRun,
    McpConsentEach,
}

impl ActionGate {
    pub const ALL: [ActionGate; 4] = [
        ActionGate::None,
        ActionGate::McpConsentAlways,
        ActionGate::McpConsentRun,
        ActionGate::McpConsentEach,
    ];

    pub fn name(self) -> &'static str {
        match self {
            ActionGate::None => "None",
            ActionGate::McpConsentAlways => "McpConsentAlways",
            ActionGate::McpConsentRun => "McpConsentRun",
            ActionGate::McpConsentEach => "McpConsentEach",
        }
    }
}

/// The fields of `ActionRecord` the banked text carries.
#[derive(Debug, Clone, PartialEq)]
pub struct ActionRecord {
    pub operation: String,
    /// The arguments as sent, in the order sent.
    pub args: Vec<(String, Json)>,
    pub result_text: String,
    pub is_error: bool,
    pub gate: ActionGate,
    pub effect_hint: bool,
}

/// `ActionFrameText.Parsed`: an action read back from its banked text.
#[derive(Debug, Clone, PartialEq)]
pub struct Parsed {
    pub operation: String,
    pub is_error: bool,
    pub gate: ActionGate,
    pub effect_hint: bool,
    pub args: Vec<(String, Json)>,
    pub result_text: String,
}

/// `[A-Za-z_][A-Za-z0-9_.-]*`, matched whole.
fn is_bare_name(name: &str) -> bool {
    let mut chars = name.chars();
    chars
        .next()
        .is_some_and(|c| c.is_ascii_alphabetic() || c == '_')
        && chars.all(|c| c.is_ascii_alphanumeric() || matches!(c, '_' | '.' | '-'))
}

/// How an argument's name is written on its line (bare when it is a plain word).
pub fn name_text(name: &str) -> String {
    if is_bare_name(name) {
        name.to_string()
    } else {
        Json::string(name).to_string()
    }
}

/// `ActionFrameText.render`.
pub fn render_record(action: &ActionRecord) -> String {
    let mut out = format!(
        "{MARKER} {} {} gate={} effect={}",
        action.operation,
        if action.is_error { "error" } else { "ok" },
        action.gate.name(),
        action.effect_hint
    );
    for (name, value) in &action.args {
        out.push_str(&format!("\n {} = {value}", name_text(name)));
    }
    out.push('\n');
    out.push_str(RESULT_LINE);
    out.push('\n');
    out.push_str(&action.result_text);
    out
}

/// `\S+` of Java's `Pattern`: no ASCII white space.
fn is_token(s: &str) -> bool {
    !s.is_empty()
        && !s
            .chars()
            .any(|c| matches!(c, ' ' | '\t' | '\n' | '\u{b}' | '\u{c}' | '\r'))
}

/// `\w+` of Java's `Pattern`: ASCII letters, digits and `_`.
fn is_word(s: &str) -> bool {
    !s.is_empty() && s.chars().all(|c| c.is_ascii_alphanumeric() || c == '_')
}

/// `ACTION (\S+) (ok|error) gate=(\w+) effect=(\w+)` matched whole: the operation, ok or error, the gate and the effect text.
fn header_of(line: &str) -> Option<(&str, bool, &str, &str)> {
    let parts: Vec<&str> = line.split(' ').collect();
    let [marker, operation, status, gate, effect] = parts[..] else {
        return None;
    };
    let gate = gate.strip_prefix("gate=")?;
    let effect = effect.strip_prefix("effect=")?;
    (marker == MARKER
        && is_token(operation)
        && matches!(status, "ok" | "error")
        && is_word(gate)
        && is_word(effect))
    .then_some((operation, status == "error", gate, effect))
}

/// `ActionFrameText.splitArgument`: an argument line without its leading space split into the name and the text of its value.
pub fn split_argument(line: &str) -> Option<(String, String)> {
    let (name, name_end) = if line.starts_with('"') {
        let chars: Vec<(usize, char)> = line.char_indices().collect();
        let mut i = 1;
        while i < chars.len() && chars[i].1 != '"' {
            i += if chars[i].1 == '\\' { 2 } else { 1 };
        }
        if i >= chars.len() {
            return None;
        }
        let end = chars[i].0 + 1;
        let name = Json::parse(&line[..end]).ok()?.as_string()?.to_string();
        (name, end)
    } else {
        let end = line.find(' ').filter(|&e| e > 0)?;
        let name = &line[..end];
        if !is_bare_name(name) {
            return None;
        }
        (name.to_string(), end)
    };
    let value = line[name_end..].strip_prefix(" = ")?;
    Some((name, value.to_string()))
}

/// `ActionFrameText.parse`: reads `text` as an action, or `None` when it is not exactly the canonical form.
pub fn parse(text: &str) -> Option<Parsed> {
    let header_end = text.find('\n').unwrap_or(text.len());
    let (operation, is_error, gate, effect) = header_of(&text[..header_end])?;
    let gate = ActionGate::ALL.into_iter().find(|g| g.name() == gate)?;
    let effect_hint = match effect {
        "true" => true,
        "false" => false,
        _ => return None,
    };
    let mut args: Vec<(String, Json)> = Vec::new();
    let mut cursor = header_end;
    loop {
        // Each following line is an argument (starts with a space) or the RESULT line that ends them.
        if cursor >= text.len() {
            return None;
        }
        let line_start = cursor + 1;
        let line_end = text[line_start..]
            .find('\n')
            .map_or(text.len(), |i| line_start + i);
        let line = &text[line_start..line_end];
        if line == RESULT_LINE {
            let result = if line_end >= text.len() {
                ""
            } else {
                &text[line_end + 1..]
            };
            return Some(Parsed {
                operation: operation.to_string(),
                is_error,
                gate,
                effect_hint,
                args,
                result_text: result.to_string(),
            });
        }
        let line = line.strip_prefix(' ')?;
        let (name, value) = split_argument(line)?;
        let value = Json::parse(&value).ok()?;
        if args.iter().any(|(n, _)| *n == name) {
            return None;
        }
        args.push((name, value));
        cursor = line_end;
    }
}

/// An action as a memory states it. `args` holds each argument's value (`None` for an open slot), sorted by name; `gate` and `effect`
/// are the header's facts, or [`SLOT`]. Two steps are equal when they state the same.
#[derive(Debug, Clone, PartialEq)]
pub struct Step {
    pub operation: String,
    pub is_error: bool,
    pub gate: String,
    pub effect: String,
    pub args: Vec<(String, Option<Json>)>,
}

fn sorted(mut args: Vec<(String, Option<Json>)>) -> Vec<(String, Option<Json>)> {
    args.sort_by(|a, b| cmp_utf16(&a.0, &b.0));
    args
}

impl Step {
    /// The frame: operation, sorted argument names, ok or error. Two steps of one frame can fold.
    pub fn frame(&self) -> String {
        let names: Vec<&str> = self.args.iter().map(|(n, _)| n.as_str()).collect();
        [
            self.operation.as_str(),
            &names.join("\u{1f}"),
            if self.is_error { "error" } else { "ok" },
        ]
        .join("\u{1e}")
    }

    /// Names of the open slots: an argument's name, or [`GATE`] and [`EFFECT`] for the header's.
    pub fn slots(&self) -> Vec<String> {
        let mut out: Vec<String> = self
            .args
            .iter()
            .filter(|(_, v)| v.is_none())
            .map(|(n, _)| n.clone())
            .collect();
        out.sort_by(|a, b| cmp_utf16(a, b));
        if self.gate == SLOT {
            out.push(GATE.to_string());
        }
        if self.effect == SLOT {
            out.push(EFFECT.to_string());
        }
        out
    }

    fn arg(&self, name: &str) -> Option<&Option<Json>> {
        self.args.iter().find(|(n, _)| n == name).map(|(_, v)| v)
    }

    /// What this step states for the slot `name`, as text, or `None` when the slot is open in it.
    pub fn value_of(&self, name: &str) -> Option<String> {
        match name {
            GATE => (self.gate != SLOT).then(|| self.gate.clone()),
            EFFECT => (self.effect != SLOT).then(|| self.effect.clone()),
            _ => self.arg(name)?.as_ref().map(Json::to_string),
        }
    }
}

/// What a fold of `members` makes: the folded `step`, its `text`, and each member's step.
#[derive(Debug, Clone)]
pub struct Plan {
    pub step: Step,
    pub text: String,
    pub members: Vec<(Node, Step)>,
}

impl Plan {
    pub fn frame(&self) -> String {
        self.step.frame()
    }
}

/// `ActionFold.raw`: a banked action as a step with no slots.
pub fn raw(action: &Parsed) -> Step {
    Step {
        operation: action.operation.clone(),
        is_error: action.is_error,
        gate: action.gate.name().to_string(),
        effect: action.effect_hint.to_string(),
        args: sorted(
            action
                .args
                .iter()
                .map(|(n, v)| (n.clone(), Some(v.clone())))
                .collect(),
        ),
    }
}

/// `ActionFold.render`: the folded text of `step`: the header and one line per argument (`_` for a slot), no result.
pub fn render(step: &Step) -> String {
    let mut out = format!(
        "{MARKER} {} {} gate={} effect={}",
        step.operation,
        if step.is_error { "error" } else { "ok" },
        step.gate,
        step.effect
    );
    for (name, value) in &step.args {
        let shown = value.as_ref().map_or(SLOT.to_string(), Json::to_string);
        out.push_str(&format!("\n {} = {shown}", name_text(name)));
    }
    out
}

/// `ActionFold.readFolded`: a folded text read back, or `None` when `text` is not exactly [`render`]'s form. A raw action is not one.
pub fn read_folded(text: &str) -> Option<Step> {
    let trimmed = trim_end(text);
    let mut lines = trimmed.split('\n');
    let (operation, is_error, gate, effect) = header_of(lines.next()?)?;
    let gate =
        (gate == SLOT || ActionGate::ALL.iter().any(|g| g.name() == gate)).then_some(gate)?;
    let effect = matches!(effect, SLOT | "true" | "false").then_some(effect)?;
    let mut args: Vec<(String, Option<Json>)> = Vec::new();
    for line in lines {
        let line = line.strip_prefix(' ')?;
        let (name, value) = split_argument(line)?;
        let element = if value == SLOT {
            None
        } else {
            Some(Json::parse(&value).ok()?)
        };
        if args.iter().any(|(n, _)| *n == name) {
            return None;
        }
        args.push((name, element));
    }
    Some(Step {
        operation: operation.to_string(),
        is_error,
        gate: gate.to_string(),
        effect: effect.to_string(),
        args: sorted(args),
    })
}

/// `ActionFold.fold`: folds `steps` of one frame into one: an argument stays a value when every step states the same value and is a
/// slot otherwise (an open slot stays open); the gate and the effect likewise. `None` for no steps or steps of more than one frame.
pub fn fold(steps: &[Step]) -> Option<Step> {
    let first = steps.first()?;
    let frame = first.frame();
    if steps.iter().any(|s| s.frame() != frame) {
        return None;
    }
    fn merged<T: PartialEq + Clone>(values: Vec<Option<T>>) -> Option<T> {
        let head = values.first()?.clone()?;
        values
            .iter()
            .all(|v| v.as_ref() == Some(&head))
            .then_some(head)
    }
    let text = |pick: fn(&Step) -> &String| {
        merged(
            steps
                .iter()
                .map(|s| Some(pick(s).clone()).filter(|v| v != SLOT))
                .collect(),
        )
        .unwrap_or_else(|| SLOT.to_string())
    };
    Some(Step {
        operation: first.operation.clone(),
        is_error: first.is_error,
        gate: text(|s| &s.gate),
        effect: text(|s| &s.effect),
        args: first
            .args
            .iter()
            .map(|(name, _)| {
                let value = merged(
                    steps
                        .iter()
                        .map(|s| s.arg(name).cloned().flatten())
                        .collect(),
                );
                (name.clone(), value)
            })
            .collect(),
    })
}

/// `ActionFold.plan`: the plan for folding `members` (nodes with their steps), or `None` when they do not share one frame or are fewer than two.
pub fn plan(members: Vec<(Node, Step)>) -> Option<Plan> {
    if members.len() < 2 {
        return None;
    }
    let steps: Vec<Step> = members.iter().map(|(_, s)| s.clone()).collect();
    let step = fold(&steps)?;
    let text = render(&step);
    Some(Plan {
        step,
        text,
        members,
    })
}

/// A banked section: only its id and metadata are read.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Section {
    pub id: String,
    pub metadata: BTreeMap<String, String>,
}

/// `ActionFold.actionSections`: the sections whose source kind is `Action`: only a part banked from an action event has one.
pub fn action_sections(sections: &[Section]) -> HashSet<String> {
    sections
        .iter()
        .filter(|s| s.metadata.get("sourceKind").map(String::as_str) == Some("Action"))
        .map(|s| s.id.clone())
        .collect()
}

/// `ActionFold.stepsOf`: the step of each Context memory that states an action: a memory made from an action's own section whose text
/// is the canonical action, or one this engine folded. A message that types the same words makes neither.
pub fn steps_of(bank: &Bank, sections: &HashSet<String>) -> HashMap<String, Step> {
    let mut steps = HashMap::new();
    for node in &bank.nodes {
        if node.kind != NodeKind::Context {
            continue;
        }
        let step = if node.id.starts_with(ID_PREFIX)
            && node.metadata.get("semanticSource").map(String::as_str) == Some(SOURCE)
        {
            read_folded(&node.text)
        } else if derived_from_action(node, sections) {
            parse(&node.text).map(|p| raw(&p))
        } else {
            None
        };
        if let Some(step) = step {
            steps.insert(node.id.clone(), step);
        }
    }
    steps
}

/// `ActionFold.contrast`: the contrast between two actions: the same operation, the same argument names and values, ok against error.
/// `None` for anything else (different values fold into slots; a different result of one call is evidence, not a contrast).
pub fn contrast(left: &Step, right: &Step) -> Option<Contrast> {
    if left.operation != right.operation
        || left.is_error == right.is_error
        || left.args != right.args
        || left.args.iter().any(|(_, v)| v.is_none())
    {
        return None;
    }
    let mut skeleton = left.operation.clone();
    for (name, value) in &left.args {
        skeleton.push_str(&format!(
            " {name} {}",
            value.as_ref().expect("no open slot")
        ));
    }
    // The frame key is words (the bridge reads it as words); the outcome is its one slot.
    let words: Vec<String> = contrast::tokens(&skeleton)
        .into_iter()
        .map(|t| t.norm)
        .collect();
    let outcome = |step: &Step| if step.is_error { "error" } else { "ok" }.to_string();
    Some(Contrast {
        frame_key: format!("{} _", words.join(" ")),
        frame_text: format!("{skeleton} _"),
        subject: left.operation.clone(),
        slots: vec![Slot {
            left: vec![outcome(left)],
            right: vec![outcome(right)],
        }],
        left_filler: outcome(left),
        right_filler: outcome(right),
        left_filler_text: outcome(left),
        right_filler_text: outcome(right),
    })
}

/// `ActionFold.register`: the variant register of a fold (`plan` made `version` from the memories `source_ids`): a `Frame` for the folded
/// frame and a `Variant` per value each slot took, with an `Attests` edge from every member that stated the value (carrying age and
/// context as the contrast step's do) and from the version where the sources' own attestations will not already be inherited. Add-only
/// and keyed by content, so what the bank holds is not written twice.
pub fn register(
    bank: &Bank,
    plan: &Plan,
    version: &Node,
    source_ids: &HashSet<String>,
    now: i64,
) -> Batch {
    let slots = plan.step.slots();
    if slots.is_empty() {
        return Batch::default();
    }
    let existing_nodes: HashSet<&str> = bank.nodes.iter().map(|n| n.id.as_str()).collect();
    let existing_edges: HashSet<&str> = bank.edges.iter().map(|e| e.id.as_str()).collect();
    // The generic condensation edges copy the sources' attestations to the version; those variants need no edge of ours.
    let inherited: HashSet<&str> = bank
        .edges
        .iter()
        .filter(|e| e.relation == Relation::Attests && source_ids.contains(&e.from))
        .map(|e| e.to.as_str())
        .collect();
    let episodes_by_id: HashMap<String, &Episode> =
        bank.episodes.iter().map(|e| (e.id.clone(), e)).collect();
    let mut batch = Batch::default();
    let mut new_nodes: HashSet<String> = HashSet::new();
    let mut new_edges: HashSet<String> = HashSet::new();
    let mut add_node = |batch: &mut Batch, node: Node| {
        if !existing_nodes.contains(node.id.as_str()) && new_nodes.insert(node.id.clone()) {
            batch.nodes.push(node);
        }
    };
    let mut add_edge = |batch: &mut Batch, edge: Edge| {
        if !existing_edges.contains(edge.id.as_str()) && new_edges.insert(edge.id.clone()) {
            batch.edges.push(edge);
        }
    };

    let frame_key = plan.frame();
    let frame_id = format!("frame:{}", stable_hash(&frame_key));
    let skeleton = Step {
        gate: SLOT.to_string(),
        effect: SLOT.to_string(),
        args: plan
            .step
            .args
            .iter()
            .map(|(n, _)| (n.clone(), None))
            .collect(),
        ..plan.step.clone()
    };
    let mut frame = Node::new(&frame_id, NodeKind::Frame, &render(&skeleton), now);
    frame.metadata = BTreeMap::from([
        (FRAME_KEY.to_string(), frame_key.clone()),
        (SUBJECT.to_string(), plan.step.operation.clone()),
    ]);
    add_node(&mut batch, frame);

    let mut attested_by_version: Vec<String> = Vec::new();
    for (member, step) in &plan.members {
        for slot in &slots {
            // an open slot in the member is attested already
            let Some(value) = step.value_of(slot) else {
                continue;
            };
            let key = format!("{slot} = {value}");
            let variant_id = format!("variant:{}", stable_hash(&format!("{frame_key}\u{0}{key}")));
            let mut variant = Node::new(&variant_id, NodeKind::Variant, &key, now);
            variant.metadata = BTreeMap::from([
                (FRAME_KEY.to_string(), frame_key.clone()),
                (FILLER_KEY.to_string(), key.clone()),
            ]);
            add_node(&mut batch, variant);
            add_edge(
                &mut batch,
                Edge::new(
                    &format!("variantof:{variant_id}"),
                    &variant_id,
                    &frame_id,
                    Relation::VariantOf,
                    1.0,
                    now,
                ),
            );
            let mut attests = Edge::new(
                &format!("attests:{}|{variant_id}", member.id),
                &member.id,
                &variant_id,
                Relation::Attests,
                1.0,
                now,
            );
            attests.metadata = attestation(member, &plan.step.operation, &episodes_by_id);
            add_edge(&mut batch, attests);
            if !inherited.contains(variant_id.as_str())
                && !attested_by_version.contains(&variant_id)
            {
                attested_by_version.push(variant_id);
            }
        }
    }
    for variant_id in attested_by_version {
        let mut attests = Edge::new(
            &format!("attests:{}|{variant_id}", version.id),
            &version.id,
            &variant_id,
            Relation::Attests,
            1.0,
            now,
        );
        attests.metadata = attestation(version, &plan.step.operation, &episodes_by_id);
        add_edge(&mut batch, attests);
    }
    batch
}

/// What the contrast step asks of the action fold: the action sections of the bank and the step of each memory that states an action.
#[derive(Debug, Default)]
pub struct ActionIndex {
    sections: HashSet<String>,
    steps: HashMap<String, Step>,
}

impl ActionIndex {
    /// A bank with no action sections, so no steps: every pair is compared by its text.
    pub fn none() -> Self {
        Self::default()
    }

    /// The contrast step's view of `bank`: with no action sections there are no steps, as `MemoryVariantRegister` reads them.
    pub fn of(bank: &Bank, sections: HashSet<String>) -> Self {
        let steps = if sections.is_empty() {
            HashMap::new()
        } else {
            steps_of(bank, &sections)
        };
        ActionIndex { sections, steps }
    }

    /// The sections whose source kind is `Action`.
    pub fn sections(&self) -> &HashSet<String> {
        &self.sections
    }

    /// `None` when `left` or `right` does not state an action as a memory; else [`contrast`] of their steps.
    pub fn contrast(&self, left: &str, right: &str) -> Option<Option<Contrast>> {
        Some(contrast(self.steps.get(left)?, self.steps.get(right)?))
    }
}

/// `ActionCluster`: one frame's current action memories and the fold they make.
#[derive(Debug, Clone)]
pub struct ActionCluster {
    pub members: Vec<Node>,
    pub plan: Plan,
}

/// `MemorySnapshot.actionFolds`: the clusters of current action memories (Context memories that state an action, or that this engine
/// folded from some) of one frame, at least one of them from the episode being condensed. Deterministic and judgment-free: the frame
/// is the operation, the sorted argument names and ok or error; an earlier fold comes first, then the rest by time, up to the batch
/// size, and the next pass folds what is left into the version. Repeats count: members that state the same values fold too.
pub fn action_folds(
    bank: &Bank,
    sections: &HashSet<String>,
    policy: &Policy,
    episode_id: &str,
    protected_episode_ids: &HashSet<String>,
    project_id: Option<&str>,
) -> Vec<ActionCluster> {
    let steps = steps_of(bank, sections);
    if steps.is_empty() {
        return Vec::new();
    }
    let episodes_by_id: HashMap<&str, &Episode> =
        bank.episodes.iter().map(|e| (e.id.as_str(), e)).collect();
    let superseded: HashSet<&str> = bank
        .edges
        .iter()
        .filter(|e| e.relation == Relation::Supersedes)
        .map(|e| e.to.as_str())
        .collect();
    let folded: HashSet<&str> = bank
        .edges
        .iter()
        .filter(|e| e.relation == Relation::CondensedFrom)
        .map(|e| e.to.as_str())
        .collect();
    let current = bank.nodes.iter().filter(|node| {
        steps.contains_key(&node.id)
            && !superseded.contains(node.id.as_str())
            && !folded.contains(node.id.as_str())
            && !node.source_episode_ids.is_empty()
            && !node
                .source_episode_ids
                .iter()
                .any(|e| protected_episode_ids.contains(e))
            && node.source_episode_ids.iter().all(|e| {
                episodes_by_id
                    .get(e.as_str())
                    .and_then(|ep| ep.project_id.as_deref())
                    == project_id
            })
    });
    let latest = |node: &Node| -> i64 {
        node.source_episode_ids
            .iter()
            .filter_map(|e| episodes_by_id.get(e.as_str()).map(|ep| ep.created_at))
            .max()
            .unwrap_or(i64::MAX)
    };
    let batch = policy.condensation_batch_size.max(3);
    // `groupBy`: first appearance order; the entries are then sorted by frame.
    let mut order: Vec<String> = Vec::new();
    let mut groups: HashMap<String, Vec<&Node>> = HashMap::new();
    for node in current {
        let frame = steps[&node.id].frame();
        if !groups.contains_key(&frame) {
            order.push(frame.clone());
        }
        groups.entry(frame).or_default().push(node);
    }
    order.sort_by(|a, b| cmp_utf16(a, b));
    order
        .into_iter()
        .filter_map(|frame| {
            let mut group = groups.remove(&frame)?;
            if group.len() < 2
                || !group
                    .iter()
                    .any(|n| n.source_episode_ids.iter().any(|e| e == episode_id))
            {
                return None;
            }
            let is_fold =
                |n: &Node| n.metadata.get("semanticSource").map(String::as_str) == Some(SOURCE);
            group.sort_by(|a, b| {
                is_fold(b)
                    .cmp(&is_fold(a))
                    .then_with(|| latest(a).cmp(&latest(b)))
                    .then_with(|| cmp_utf16(&a.id, &b.id))
            });
            let members: Vec<Node> = group.into_iter().take(batch).cloned().collect();
            let plan = plan(
                members
                    .iter()
                    .map(|n| (n.clone(), steps[&n.id].clone()))
                    .collect(),
            )?;
            Some(ActionCluster { members, plan })
        })
        .collect()
}

/// `BridgeFold.batch` of an action fold: the version a cluster folds into (an `action:` memory whose text is the plan's skeleton),
/// linked (`CondensedFrom`) to every member.
pub fn action_batch(plan: &Plan, now: i64) -> Batch {
    let members: Vec<Node> = plan.members.iter().map(|(n, _)| n.clone()).collect();
    fold_batch(
        &members,
        &plan.text,
        now,
        ID_PREFIX,
        vec![
            ("semanticSource".to_string(), SOURCE.to_string()),
            (FRAME.to_string(), plan.frame()),
            (SLOTS.to_string(), plan.step.slots().join(",")),
        ],
    )
}

/// The size-limit check of the condensation step: an action fold fitted to its size limit must still be its frame's skeleton, or it is
/// declined and its members stay side by side.
pub fn keeps_frame(fitted_text: &str, plan: &Plan) -> bool {
    read_folded(fitted_text).map(|s| s.frame()) == Some(plan.frame())
}
