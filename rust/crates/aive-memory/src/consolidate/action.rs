//! Actions as memories state them (`ActionFrameText.kt`), and the one contrast between two of them.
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
//! Two actions contrast when the same call with the same values once ran and once failed ([`contrast`]). Actions are consolidated by
//! similarity like every other memory. Argument values are `kotlinx.serialization` JSON elements ([`Jv`](crate::habits::json::Jv)).

use std::collections::{BTreeMap, HashMap, HashSet};

use super::contrast::{self, Contrast, Slot};
use super::kt::cmp_utf16;
use super::model::{Bank, NodeKind};
use super::variant::derived_from_action;

pub use crate::habits::action::frame_text::{
    name_text, parse, render as render_record, split_argument, Parsed,
};
pub use crate::habits::action::{ActionGate, ActionRecord};
use crate::habits::json::Jv;

/// An action as a memory states it. `args` holds each argument's value, sorted by name; `gate` and `effect` are the header's facts.
#[derive(Debug, Clone, PartialEq)]
pub struct Step {
    pub operation: String,
    pub is_error: bool,
    pub gate: String,
    pub effect: String,
    pub args: Vec<(String, Jv)>,
}

fn sorted(mut args: Vec<(String, Jv)>) -> Vec<(String, Jv)> {
    args.sort_by(|a, b| cmp_utf16(&a.0, &b.0));
    args
}

/// `ActionFold.raw`: a banked action as a step.
pub fn raw(action: &Parsed) -> Step {
    Step {
        operation: action.operation.clone(),
        is_error: action.is_error,
        gate: action.gate.name().to_string(),
        effect: action.effect_hint.to_string(),
        args: sorted(
            action
                .args
                .as_obj()
                .unwrap_or(&[])
                .iter()
                .map(|(n, v)| (n.clone(), v.clone()))
                .collect(),
        ),
    }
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
/// is the canonical action. A message that types the same words makes neither.
pub fn steps_of(bank: &Bank, sections: &HashSet<String>) -> HashMap<String, Step> {
    let mut steps = HashMap::new();
    for node in &bank.nodes {
        if node.kind != NodeKind::Context {
            continue;
        }
        let step = if derived_from_action(node, sections) {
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
/// `None` for anything else (different values or a different result of one call are not a contrast).
pub fn contrast(left: &Step, right: &Step) -> Option<Contrast> {
    if left.operation != right.operation
        || left.is_error == right.is_error
        || left.args != right.args
    {
        return None;
    }
    let mut skeleton = left.operation.clone();
    for (name, value) in &left.args {
        skeleton.push_str(&format!(" {name} {}", value));
    }
    // The frame key is words ; the outcome is its one slot.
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
