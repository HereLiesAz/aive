//! Habit replay (`ReplayTemplate.kt`, `ProcedureLifecycle.kt`, `HabitReplay.kt`; PROCEDURAL_MEMORY.md
//! section 11). Text habits (read-only repeats) replay as a deterministic output with no model call and
//! need no keeper approval: the technical checks here are what make a replay correct. Habits with effects
//! become ordinary workflow steps, each behind a human-approval task until the keeper has approved that
//! habit's continued use. Nothing is ever erased; a decline restarts the count and never disqualifies.

use super::action::action_habits;
use super::formation::FormedHabit;
use super::kotlin::KotlinStr;
use super::kotlin::{cmp_utf16, len_utf16, lines, replace_all, split_spaces, take_utf16};
use super::redact::scrub;
use super::{cap, hit};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::{BTreeMap, HashSet};

/// Lower-case hex of the SHA-256 of `bytes` (the app's `Sha256.hex`).
pub fn sha256_hex(bytes: &[u8]) -> String {
    Sha256::digest(bytes)
        .iter()
        .map(|b| format!("{b:02x}"))
        .collect()
}

/// One text input to a task, by the label it arrives under (an upstream artifact).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ReplayContextItem {
    pub label: String,
    pub text: String,
}

/// What a task is given: the three things a slot may be bound from.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ReplayInputs {
    pub objective: String,
    #[serde(default)]
    pub criteria: Vec<String>,
    #[serde(default)]
    pub context: Vec<ReplayContextItem>,
}

/// One earlier, accepted, text-only run of a task class: what it was given and what it produced.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReplaySourceRun {
    pub workflow_run_id: String,
    pub task_run_id: String,
    pub attempt: i32,
    pub role_id: String,
    pub inputs: ReplayInputs,
    pub artifact_kind: String,
    pub output: String,
    pub prompt_tokens: i64,
    pub output_tokens: i64,
    pub at_epoch_millis: i64,
}

impl ReplaySourceRun {
    pub fn shape(&self) -> String {
        shape::parse(&self.inputs.objective).shape
    }

    pub fn criteria_shape(&self) -> String {
        shape::criteria_shape(&self.inputs.criteria)
    }

    /// Runs of one class share a role, an objective shape and a set of criteria shapes.
    pub fn class_id(&self) -> String {
        shape::class_id(&self.role_id, &self.inputs)
    }
}

/// Reads a task objective as a shape (its fixed words) and spans (the parts that vary).
pub mod shape {
    use super::*;

    #[derive(Debug, Clone, PartialEq, Eq)]
    pub struct Parsed {
        pub shape: String,
        pub spans: Vec<String>,
    }

    fn is_digit(c: char) -> bool {
        super::super::kotlin::is_digit(c)
    }

    /// A word is a varying span when it has a digit, an underscore, a dot, a slash or an at sign, is
    /// quoted, or is capitalised away from the start of a sentence. Neighbouring such words are one span.
    /// The shape is the other words in lower case with `_` where a span was.
    pub fn parse(objective: &str) -> Parsed {
        let tokens: Vec<&str> = split_spaces(objective.ktrim())
            .into_iter()
            .filter(|t| !t.is_empty())
            .collect();
        let mut shape: Vec<String> = Vec::new();
        let mut spans: Vec<String> = Vec::new();
        let mut run: Vec<String> = Vec::new();
        let flush = |run: &mut Vec<String>, shape: &mut Vec<String>, spans: &mut Vec<String>| {
            if !run.is_empty() {
                spans.push(run.join(" "));
                shape.push("_".into());
                run.clear();
            }
        };
        let mut sentence_start = true;
        for raw in tokens {
            let core = raw
                .trim_matches(|c| matches!(c, '"' | '\'' | '(' | ')' | '[' | ']'))
                .trim_end_matches(['.', ',', ';', ':', '!', '?']);
            let variable = !core.is_empty()
                && (core.chars().any(is_digit)
                    || core.contains('_')
                    || core.contains('@')
                    || core.contains('/')
                    || core.contains('.')
                    || raw.starts_with('"')
                    || (core.chars().next().is_some_and(char::is_uppercase) && !sentence_start));
            if variable {
                run.push(core.to_string());
            } else {
                flush(&mut run, &mut shape, &mut spans);
                shape.push(
                    raw.to_lowercase()
                        .trim_end_matches(['.', ',', ';', ':', '!', '?'])
                        .to_string(),
                );
            }
            sentence_start = raw.ends_with('.') || raw.ends_with('!') || raw.ends_with('?');
        }
        flush(&mut run, &mut shape, &mut spans);
        Parsed {
            shape: shape.join(" "),
            spans,
        }
    }

    /// The criteria with numbers masked, sorted: two tasks with the same checks have the same shape.
    pub fn criteria_shape(criteria: &[String]) -> String {
        let digits = find!("[0-9]+");
        let mut masked: Vec<String> = criteria
            .iter()
            .map(|c| {
                replace_all(digits, &c.to_lowercase(), "#")
                    .ktrim()
                    .to_string()
            })
            .collect();
        masked.sort_by(|a, b| cmp_utf16(a, b));
        masked.join("|")
    }

    pub fn class_id(role_id: &str, inputs: &ReplayInputs) -> String {
        let key = format!(
            "{}|{}",
            parse(&inputs.objective).shape,
            criteria_shape(&inputs.criteria)
        );
        format!("replay-{role_id}-{}", &sha256_hex(key.as_bytes())[..12])
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum ReplaySlotType {
    Number,
    Date,
    Identifier,
    Phrase,
}

pub const MAX_PHRASE_WORDS: usize = 12;

impl ReplaySlotType {
    pub const ALL: [ReplaySlotType; 4] = [Self::Number, Self::Date, Self::Identifier, Self::Phrase];

    pub fn name(self) -> &'static str {
        match self {
            Self::Number => "Number",
            Self::Date => "Date",
            Self::Identifier => "Identifier",
            Self::Phrase => "Phrase",
        }
    }

    pub fn accepts(self, value: &str) -> bool {
        match self {
            Self::Number => hit(full!(r"-?[0-9]+(?:[.,][0-9]+)*%?"), value),
            Self::Date => hit(
                full!(r"[0-9]{4}-[0-9]{2}-[0-9]{2}|[0-9]{1,2}/[0-9]{1,2}/[0-9]{2,4}"),
                value,
            ),
            Self::Identifier => hit(full!(r"[A-Za-z0-9_.:#@/-]+"), value),
            Self::Phrase => {
                !value.kblank()
                    && !value.contains('\n')
                    && split_spaces(value.ktrim()).len() <= MAX_PHRASE_WORDS
            }
        }
    }

    /// The most specific type every value fits; none when not even a phrase fits (a blank value or one with a
    /// line break, which a slot never holds).
    pub fn inferred(values: &[String]) -> Option<ReplaySlotType> {
        Self::ALL
            .into_iter()
            .find(|t| values.iter().all(|v| t.accepts(v)))
    }
}

/// Where a slot's value comes from in a new task. A binder is kept only if it reproduces every source run.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "type")]
pub enum ReplayBinder {
    #[serde(rename = "objective")]
    ObjectiveSpan { index: usize },
    #[serde(rename = "criterion")]
    CriterionToken { criterion: usize, token: usize },
    #[serde(rename = "context")]
    ContextField { label: String, key: String },
    #[serde(rename = "literal")]
    Literal { value: String },
}

impl ReplayBinder {
    /// Kotlin's data class `toString`, which the template digest is built from.
    pub fn kotlin_text(&self) -> String {
        match self {
            Self::ObjectiveSpan { index } => format!("ObjectiveSpan(index={index})"),
            Self::CriterionToken { criterion, token } => {
                format!("CriterionToken(criterion={criterion}, token={token})")
            }
            Self::ContextField { label, key } => format!("ContextField(label={label}, key={key})"),
            Self::Literal { value } => format!("Literal(value={value})"),
        }
    }

    /// The value this binder names in `inputs`, or none when the new task has none.
    pub fn resolve(&self, inputs: &ReplayInputs) -> Option<String> {
        match self {
            Self::ObjectiveSpan { index } => {
                shape::parse(&inputs.objective).spans.get(*index).cloned()
            }
            Self::CriterionToken { criterion, token } => inputs
                .criteria
                .get(*criterion)
                .and_then(|c| criterion_tokens(c).get(*token).cloned()),
            Self::ContextField { label, key } => {
                let item = inputs.context.iter().find(|c| c.label == *label)?;
                let re =
                    regex::Regex::new(&format!(r"(?imR)^\s*{}\s*:\s*(.+)$", regex::escape(key)))
                        .ok()?;
                let caps = re.captures(&item.text)?;
                Some(caps.get(1)?.as_str().ktrim().to_string())
            }
            Self::Literal { value } => Some(value.clone()),
        }
    }
}

pub(crate) fn criterion_tokens(text: &str) -> Vec<String> {
    split_spaces(text)
        .into_iter()
        .map(|t| {
            t.trim_matches(|c| matches!(c, '"' | '\'' | '(' | ')'))
                .trim_end_matches(['.', ',', ';', ':', '!', '?'])
                .to_string()
        })
        .filter(|t| !t.is_empty())
        .collect()
}

pub(crate) fn context_field_keys(text: &str) -> Vec<String> {
    let re = find!(r"(?m)^\s*([A-Za-z][A-Za-z0-9 _-]{0,30}?)\s*:\s*\S");
    let mut seen = HashSet::new();
    re.captures_iter(text)
        .filter_map(|c| c.get(1).map(|m| m.as_str().ktrim().to_string()))
        .filter(|k| seen.insert(k.clone()))
        .collect()
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ReplaySlot {
    pub index: usize,
    #[serde(rename = "type")]
    pub kind: ReplaySlotType,
    pub binder: ReplayBinder,
}

/// The text skeleton of a task class. `parts` has one more element than `slots`: the text before the first
/// slot, between slots, and after the last.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReplayTemplate {
    pub id: String,
    pub role_id: String,
    pub shape: String,
    pub criteria_shape: String,
    pub artifact_kind: String,
    pub parts: Vec<String>,
    pub slots: Vec<ReplaySlot>,
    pub source_runs: usize,
    pub avg_prompt_tokens: i64,
    pub avg_output_tokens: i64,
    pub digest: String,
}

impl ReplayTemplate {
    /// The estimate of what one replay saves: an average run's prompt plus its output.
    pub fn tokens_avoided(&self) -> i64 {
        self.avg_prompt_tokens + self.avg_output_tokens
    }

    pub fn digest_now(&self) -> String {
        Self::digest_of(
            &self.id,
            &self.role_id,
            &self.shape,
            &self.criteria_shape,
            &self.artifact_kind,
            &self.parts,
            &self.slots,
        )
    }

    /// The text for `inputs`, or none when a slot has no value or one of the wrong type.
    pub fn render(&self, inputs: &ReplayInputs) -> Option<String> {
        let mut out = self.parts.first()?.clone();
        for slot in &self.slots {
            let value = slot.binder.resolve(inputs)?;
            let value = value.ktrim();
            if !slot.kind.accepts(value) {
                return None;
            }
            out.push_str(value);
            out.push_str(self.parts.get(slot.index + 1)?);
        }
        Some(out)
    }

    pub fn digest_of(
        id: &str,
        role_id: &str,
        shape: &str,
        criteria_shape: &str,
        artifact_kind: &str,
        parts: &[String],
        slots: &[ReplaySlot],
    ) -> String {
        let slots_text = slots
            .iter()
            .map(|s| format!("{}:{}:{}", s.index, s.kind.name(), s.binder.kotlin_text()))
            .collect::<Vec<_>>()
            .join("\u{2}");
        let all = [
            id,
            role_id,
            shape,
            criteria_shape,
            artifact_kind,
            &parts.join("\u{2}"),
            &slots_text,
        ]
        .join("\u{1}");
        sha256_hex(all.as_bytes())
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ReplayRejectionReason {
    TooFewRuns,
    MixedRuns,
    NotTextOnly,
    TooLong,
    OptionalSpan,
    FreeFormSpan,
    SkeletonTooSmall,
    UnboundSlot,
    CodeOrCommand,
    UrlNotNamed,
    SecretLooking,
    SlashCommand,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ReplayGeneralization {
    Made(ReplayTemplate),
    Rejected(ReplayRejectionReason, String),
}

/// What a text must not contain to be replayed (shared by formation and by every replay).
pub mod guards {
    use super::*;

    macro_rules! heads {
        () => {
            "sudo|rm|curl|wget|git|npm|npx|pip3?|apt-get|apt|brew|chmod|chown|ssh|scp|docker|kubectl|gradle|bash|sh|zsh|powershell|python3?|node|make|mv|cp|dd|kill"
        };
    }

    /// The first reason `text` must not be replayed, or none. `task` is the text the task itself names (its
    /// URLs are allowed).
    pub fn violation(text: &str, task: &str) -> Option<(ReplayRejectionReason, String)> {
        use ReplayRejectionReason::*;
        if text.contains("```") || text.contains("~~~") {
            return Some((CodeOrCommand, "a code fence".into()));
        }
        let prompted = find!(concat!(
            r"(?m)^\s*(?:[-*>]\s+)?(?:[$]\s+|`)(?:",
            heads!(),
            r")(?-u:\b)"
        ));
        let bare = find!(concat!(
            r"(?m)^\s*(?:[-*>]\s+)?(?:",
            heads!(),
            r")\s+(?:-{1,2}[A-Za-z]\S*|\./\S+|/\S+|\S*://\S+)"
        ));
        let chained = find!(r"&&|\|\|\s*\S|\|\s*(?:sh|bash|zsh)(?-u:\b)|[$]\(");
        if hit(prompted, text) || hit(bare, text) || hit(chained, text) {
            return Some((CodeOrCommand, "command-like text".into()));
        }
        if scrub(text) != text || hit(find!(r"[A-Za-z0-9+/_=-]{40,}"), text) {
            return Some((SecretLooking, "secret-looking text".into()));
        }
        let url = find!(r"(?i)(?-u:\b)(?:https?|ftp)://[^\s)>\]]+|(?-u:\b)www\.[^\s)>\]]+");
        for m in url.find_iter(text) {
            let named = m.as_str().trim_end_matches(['.', ',', ';', ':', '!', '?']);
            if !task.contains(named) {
                return Some((UrlNotNamed, named.to_string()));
            }
        }
        let slash = find!(r"(?:^|\s)/([A-Za-z][A-Za-z0-9_-]*)");
        for caps in slash.captures_iter(text) {
            let (Some(whole), Some(name)) = (caps.get(0), caps.get(1)) else {
                continue;
            };
            // A command name ends at a space, punctuation or the end of the text.
            let ends = text[whole.end()..]
                .chars()
                .next()
                .is_none_or(|c| c.is_whitespace() || ".,;:!?".contains(c));
            let name = name.as_str();
            if ends && name != "remindme" {
                return Some((SlashCommand, format!("/{name}")));
            }
        }
        None
    }
}

/// Builds a [`ReplayTemplate`] from at least `min_runs` accepted runs of one task class, with no model.
///
/// 1. Each output becomes atoms: its words, and one newline atom per line break.
/// 2. The skeleton is the longest common ordered subsequence of all the outputs, folded pairwise in order
///    (a heuristic; ties go to the earlier atom, so the result is deterministic).
/// 3. Each run is aligned to the skeleton by its leftmost embedding; what lies between two skeleton atoms
///    in a run is that run's span. A span the same in every run is fixed text. A span empty in some runs and
///    not others, one with a line break, or one longer than [`MAX_PHRASE_WORDS`] words rejects the
///    template. Every other span is a slot, typed by the most specific type all its values fit.
/// 4. Each slot gets the first binder that reproduces its value in every source run: a span of the
///    objective, a criterion word, a `key: value` field of an upstream text, and last a literal that more
///    than half the runs (and at least two) share.
/// 5. The template is rejected when the skeleton is under the share of the average output, or when its
///    fixed text has a code fence, a command, a URL, a secret, or a slash command other than `/remindme`.
pub mod generalizer {
    use super::*;

    pub const MIN_RUNS: usize = 3;
    pub const MIN_SKELETON_SHARE: f64 = 0.40;
    pub const MAX_ATOMS: usize = 1500;
    const NL: &str = "\n";
    const MARK: &str = "\u{1}";

    pub fn atoms(text: &str) -> Vec<String> {
        let mut out: Vec<String> = Vec::new();
        let normalized = text.ktrim().replace("\r\n", "\n");
        for line in lines(&normalized) {
            out.extend(
                split_spaces(line.ktrim())
                    .into_iter()
                    .filter(|p| !p.is_empty())
                    .map(String::from),
            );
            out.push(NL.into());
        }
        while out.last().is_some_and(|a| a == NL) {
            out.pop();
        }
        out
    }

    pub fn join(units: &[String]) -> String {
        let mut out = String::new();
        let mut at_line_start = true;
        for unit in units {
            if unit == NL {
                out.push('\n');
                at_line_start = true;
            } else {
                if !at_line_start {
                    out.push(' ');
                }
                out.push_str(unit);
                at_line_start = false;
            }
        }
        out
    }

    fn lcs(a: &[String], b: &[String]) -> Vec<String> {
        let (n, m) = (a.len(), b.len());
        let mut dp = vec![vec![0u32; m + 1]; n + 1];
        for i in (0..n).rev() {
            for j in (0..m).rev() {
                dp[i][j] = if a[i] == b[j] {
                    dp[i + 1][j + 1] + 1
                } else {
                    dp[i + 1][j].max(dp[i][j + 1])
                };
            }
        }
        let mut out = Vec::new();
        let (mut i, mut j) = (0, 0);
        while i < n && j < m {
            if a[i] == b[j] {
                out.push(a[i].clone());
                i += 1;
                j += 1;
            } else if dp[i + 1][j] >= dp[i][j + 1] {
                i += 1;
            } else {
                j += 1;
            }
        }
        out
    }

    fn embed(skeleton: &[String], run: &[String]) -> Vec<usize> {
        let mut at = Vec::with_capacity(skeleton.len());
        let mut j = 0;
        for atom in skeleton {
            while run[j] != *atom {
                j += 1;
            }
            at.push(j);
            j += 1;
        }
        at
    }

    pub fn generalize(
        runs: &[ReplaySourceRun],
        min_runs: usize,
        min_skeleton_share: f64,
    ) -> ReplayGeneralization {
        use ReplayRejectionReason::*;
        let no = |reason, detail: &str| ReplayGeneralization::Rejected(reason, detail.to_string());
        if runs.len() < min_runs {
            return no(TooFewRuns, &format!("{} of {min_runs} runs", runs.len()));
        }
        let first = &runs[0];
        if runs
            .iter()
            .any(|r| r.class_id() != first.class_id() || r.artifact_kind != first.artifact_kind)
        {
            return no(
                MixedRuns,
                "runs differ in role, objective shape, criteria or artifact kind",
            );
        }
        let texts: Vec<Vec<String>> = runs.iter().map(|r| atoms(&r.output)).collect();
        if texts.iter().any(Vec::is_empty) {
            return no(SkeletonTooSmall, "an output was empty");
        }
        if texts.iter().any(|t| t.len() > MAX_ATOMS) {
            return no(TooLong, &format!("an output has over {MAX_ATOMS} words"));
        }

        let mut skeleton = texts[0].clone();
        for next in &texts[1..] {
            skeleton = lcs(&skeleton, next);
        }
        if skeleton.iter().all(|a| a == NL) {
            return no(SkeletonTooSmall, "nothing is common to every output");
        }
        let embeddings: Vec<Vec<usize>> = texts.iter().map(|t| embed(&skeleton, t)).collect();

        // Gap g lies before skeleton atom g (g == skeleton.len() is the tail).
        let mut units: Vec<String> = Vec::new();
        let mut slot_values: Vec<Vec<String>> = Vec::new();
        for g in 0..=skeleton.len() {
            let gaps: Vec<&[String]> = (0..texts.len())
                .map(|r| {
                    let from = if g == 0 { 0 } else { embeddings[r][g - 1] + 1 };
                    let to = if g == skeleton.len() {
                        texts[r].len()
                    } else {
                        embeddings[r][g]
                    };
                    &texts[r][from..to]
                })
                .collect();
            if gaps.iter().any(|gap| !gap.is_empty()) {
                if gaps.iter().all(|gap| *gap == gaps[0]) {
                    units.extend(gaps[0].iter().cloned());
                } else {
                    if gaps.iter().any(|gap| gap.is_empty()) {
                        return no(OptionalSpan, "a span is missing from some outputs");
                    }
                    if gaps
                        .iter()
                        .any(|gap| gap.iter().any(|a| a == NL) || gap.len() > MAX_PHRASE_WORDS)
                    {
                        return no(FreeFormSpan, "a varying span is free-form");
                    }
                    units.push(MARK.into());
                    slot_values.push(gaps.iter().map(|gap| gap.join(" ")).collect());
                }
            }
            if g < skeleton.len() {
                units.push(skeleton[g].clone());
            }
        }

        let fixed_length: usize = units
            .iter()
            .filter(|u| *u != MARK && *u != NL)
            .map(|u| len_utf16(u) + 1)
            .sum();
        let average_length = texts
            .iter()
            .map(|t| len_utf16(&join(t)) as f64)
            .sum::<f64>()
            / texts.len() as f64;
        if (fixed_length as f64) < min_skeleton_share * average_length {
            return no(
                SkeletonTooSmall,
                "the common text is under 40% of an average output",
            );
        }

        let parts: Vec<String> = join(&units).split(MARK).map(String::from).collect();
        if parts.len() != slot_values.len() + 1 {
            return no(FreeFormSpan, "a slot marker was lost");
        }
        if let Some((reason, detail)) = guards::violation(&parts.join("\n"), "") {
            return ReplayGeneralization::Rejected(reason, detail);
        }

        let inputs: Vec<&ReplayInputs> = runs.iter().map(|r| &r.inputs).collect();
        let mut slots = Vec::new();
        for (index, values) in slot_values.iter().enumerate() {
            let Some(kind) = ReplaySlotType::inferred(values) else {
                return no(FreeFormSpan, "a varying span is free-form");
            };
            let Some(binder) = bind(values, &inputs, kind) else {
                return no(
                    UnboundSlot,
                    &format!("slot {} cannot be bound from a new task", index + 1),
                );
            };
            if let ReplayBinder::Literal { value } = &binder {
                if let Some((reason, detail)) = guards::violation(value, "") {
                    return ReplayGeneralization::Rejected(reason, detail);
                }
            }
            slots.push(ReplaySlot {
                index,
                kind,
                binder,
            });
        }

        let id = first.class_id();
        let (shape, criteria_shape) = (first.shape(), first.criteria_shape());
        let digest = ReplayTemplate::digest_of(
            &id,
            &first.role_id,
            &shape,
            &criteria_shape,
            &first.artifact_kind,
            &parts,
            &slots,
        );
        ReplayGeneralization::Made(ReplayTemplate {
            id,
            role_id: first.role_id.clone(),
            shape,
            criteria_shape,
            artifact_kind: first.artifact_kind.clone(),
            parts,
            slots,
            source_runs: runs.len(),
            avg_prompt_tokens: runs.iter().map(|r| r.prompt_tokens).sum::<i64>()
                / runs.len() as i64,
            avg_output_tokens: runs.iter().map(|r| r.output_tokens).sum::<i64>()
                / runs.len() as i64,
            digest,
        })
    }

    fn bind(
        values: &[String],
        inputs: &[&ReplayInputs],
        kind: ReplaySlotType,
    ) -> Option<ReplayBinder> {
        let head = inputs[0];
        let mut candidates: Vec<ReplayBinder> = Vec::new();
        for index in 0..shape::parse(&head.objective).spans.len() {
            candidates.push(ReplayBinder::ObjectiveSpan { index });
        }
        for (criterion, text) in head.criteria.iter().enumerate() {
            for token in 0..criterion_tokens(text).len() {
                candidates.push(ReplayBinder::CriterionToken { criterion, token });
            }
        }
        for item in &head.context {
            for key in context_field_keys(&item.text) {
                candidates.push(ReplayBinder::ContextField {
                    label: item.label.clone(),
                    key,
                });
            }
        }
        for candidate in candidates {
            if inputs.iter().enumerate().all(|(i, inp)| {
                candidate.resolve(inp).map(|v| v.ktrim().to_string())
                    == Some(values[i].ktrim().to_string())
            }) {
                return Some(candidate);
            }
        }
        let mut counts: BTreeMap<&str, usize> = BTreeMap::new();
        for v in values {
            *counts.entry(v.as_str()).or_default() += 1;
        }
        let mut ranked: Vec<(&str, usize)> = counts.into_iter().collect();
        ranked.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| cmp_utf16(a.0, b.0)));
        let (best, n) = ranked[0];
        (n >= 2 && n * 2 > values.len() && kind.accepts(best)).then(|| ReplayBinder::Literal {
            value: best.to_string(),
        })
    }
}

/// A minimal checker for the acceptance criteria a machine can read: a word limit, a phrase to include,
/// one to leave out.
pub mod criteria {
    use super::*;

    #[derive(Debug, Clone, PartialEq, Eq)]
    pub struct CriteriaResult {
        pub passed: bool,
        pub failures: Vec<String>,
    }

    pub fn check(criteria: &[String], text: &str) -> CriteriaResult {
        let max_words = find!(
            r"(?i)\b(no more than|at most|maximum of|maximum|max|under|fewer than|less than|up to|within)\s+([0-9]+)\s+words?\b"
        );
        let words_or_fewer = find!(r"(?i)\b([0-9]+)\s+words?\s+or\s+(?:fewer|less)\b");
        let must_not = find!(
            r#"(?i)\b(?:must not|should not|do not|don't|never|without)\s+(?:to\s+)?(?:include|mention|contain|use|say)\s+["“]([^"”]+)["”]"#
        );
        let must_include = find!(r#"(?i)\b(?:include|mention|contain)s?\s+["“]([^"”]+)["”]"#);
        let mut failures: Vec<String> = Vec::new();
        let words = split_spaces(text.ktrim())
            .into_iter()
            .filter(|w| !w.is_empty())
            .count() as i64;
        let lower = text.to_lowercase();
        let number = |s: &str| s.parse::<i64>().unwrap_or(i64::MAX);
        for criterion in criteria.iter().map(String::as_str) {
            for caps in max_words.captures_iter(criterion) {
                let limit = number(cap(&caps, 2));
                let strict = matches!(
                    cap(&caps, 1).to_lowercase().as_str(),
                    "under" | "fewer than" | "less than"
                );
                if if strict {
                    words >= limit
                } else {
                    words > limit
                } {
                    failures.push(format!(
                        "more than {} words",
                        if strict { limit - 1 } else { limit }
                    ));
                }
            }
            for caps in words_or_fewer.captures_iter(criterion) {
                if words > number(cap(&caps, 1)) {
                    failures.push(format!("more than {} words", cap(&caps, 1)));
                }
            }
            for caps in must_not.captures_iter(criterion) {
                if lower.contains(&cap(&caps, 1).to_lowercase()) {
                    failures.push(format!("includes \"{}\"", cap(&caps, 1)));
                }
            }
            for caps in must_include.captures_iter(replace_all(must_not, criterion, " ").as_str()) {
                if !lower.contains(&cap(&caps, 1).to_lowercase()) {
                    failures.push(format!("lacks \"{}\"", cap(&caps, 1)));
                }
            }
        }
        CriteriaResult {
            passed: failures.is_empty(),
            failures,
        }
    }
}

/// How serious a step's effect is, in the order of Kotlin's `ProcedureSideEffect`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
pub enum ProcedureSideEffect {
    ReadOnly,
    Reversible,
    Mutating,
    Privileged,
}

/// Bounds on what a habit may do. `max_side_effect` is a ceiling and `allowed_executor_kinds` (empty means
/// no executor restriction) a whitelist. Bounds only narrow: [`narrowed_by`](Self::narrowed_by) returns the
/// intersection, so a proposal wider than the current bounds cannot replace them.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReplayPermissions {
    #[serde(default = "privileged")]
    pub max_side_effect: ProcedureSideEffect,
    #[serde(default)]
    pub allowed_executor_kinds: Vec<String>,
}

fn privileged() -> ProcedureSideEffect {
    ProcedureSideEffect::Privileged
}

impl Default for ReplayPermissions {
    fn default() -> Self {
        Self {
            max_side_effect: ProcedureSideEffect::Privileged,
            allowed_executor_kinds: Vec::new(),
        }
    }
}

impl ReplayPermissions {
    pub fn permits(&self, side_effect: ProcedureSideEffect, executor_kind: &str) -> bool {
        side_effect <= self.max_side_effect
            && (self.allowed_executor_kinds.is_empty()
                || self
                    .allowed_executor_kinds
                    .iter()
                    .any(|k| k == executor_kind))
    }

    pub fn narrowed_by(&self, other: &ReplayPermissions) -> ReplayPermissions {
        let allowed = if self.allowed_executor_kinds.is_empty() {
            other.allowed_executor_kinds.clone()
        } else if other.allowed_executor_kinds.is_empty() {
            self.allowed_executor_kinds.clone()
        } else {
            self.allowed_executor_kinds
                .iter()
                .filter(|k| other.allowed_executor_kinds.contains(k))
                .cloned()
                .collect()
        };
        ReplayPermissions {
            max_side_effect: if other.max_side_effect < self.max_side_effect {
                other.max_side_effect
            } else {
                self.max_side_effect
            },
            allowed_executor_kinds: allowed,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ReplayVersionCause {
    Regenerated,
    RolledBack,
}

/// A version that was replaced. Kept whole so a rollback can restore it exactly.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReplayVersionRecord {
    pub version: u32,
    pub template: ReplayTemplate,
    #[serde(default)]
    pub approved_digest: Option<String>,
    pub replaced_at_epoch_millis: i64,
    pub cause: ReplayVersionCause,
}

/// `Revoked` is the keeper's own act and the only way a text habit stops replaying for good.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ReplayStatus {
    Active,
    Revoked,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReplayHabit {
    pub template: ReplayTemplate,
    #[serde(default = "one")]
    pub version: u32,
    #[serde(default = "active")]
    pub status: ReplayStatus,
    #[serde(default)]
    pub reason: Option<String>,
    /// When a replayed result was last turned back or failed a check.
    #[serde(default)]
    pub last_decline_at_epoch_millis: Option<i64>,
    /// How many times a replayed result was turned back: history, never reset.
    #[serde(default)]
    pub declines: u32,
    #[serde(default)]
    pub replays: u32,
    #[serde(default)]
    pub tokens_avoided: i64,
    #[serde(default)]
    pub matcher_misses: u32,
    #[serde(default)]
    pub history: Vec<ReplayVersionRecord>,
    #[serde(default)]
    pub permissions: Option<ReplayPermissions>,
}

fn one() -> u32 {
    1
}

fn active() -> ReplayStatus {
    ReplayStatus::Active
}

impl ReplayHabit {
    pub fn new(template: ReplayTemplate) -> Self {
        Self {
            template,
            version: 1,
            status: ReplayStatus::Active,
            reason: None,
            last_decline_at_epoch_millis: None,
            declines: 0,
            replays: 0,
            tokens_avoided: 0,
            matcher_misses: 0,
            history: Vec::new(),
            permissions: None,
        }
    }

    pub fn id(&self) -> &str {
        &self.template.id
    }

    pub fn reference(&self) -> String {
        format!("proc:{}@{}", self.template.id, self.version)
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReplayLedgerState {
    #[serde(default)]
    pub sources: Vec<ReplaySourceRun>,
    #[serde(default)]
    pub habits: Vec<ReplayHabit>,
    /// Operations (any version) whose continued use the keeper approved.
    #[serde(default)]
    pub continued_use_operations: Vec<String>,
    #[serde(default)]
    pub operation_matcher_misses: u32,
    /// Keeper bounds on executor habits by operation. They only narrow.
    #[serde(default)]
    pub operation_bounds: BTreeMap<String, ReplayPermissions>,
    /// Task runs already read, so a restart does not count one twice.
    #[serde(default)]
    pub seen: Vec<String>,
}

impl ReplayLedgerState {
    pub fn continued_use_approved(&self, operation: &str) -> bool {
        self.continued_use_operations.iter().any(|o| o == operation)
    }

    pub fn tokens_avoided(&self) -> i64 {
        self.habits.iter().map(|h| h.tokens_avoided).sum()
    }

    pub fn replays(&self) -> u32 {
        self.habits.iter().map(|h| h.replays).sum()
    }
}

/// What the keeper can change about how a text habit forms. The defaults are the long-standing rules: at
/// least 3 accepted runs of one class, a skeleton of at least 40% of the average output, and a template
/// built from the newest 8 runs of a class. Every run stays in the ledger.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HabitFormationSettings {
    pub min_runs: usize,
    pub min_skeleton_share: f64,
    pub runs_per_class: usize,
}

pub const DEFAULT_MIN_RUNS: usize = 3;
pub const DEFAULT_MIN_SKELETON_SHARE: f64 = 0.40;
pub const DEFAULT_RUNS_PER_CLASS: usize = 8;

impl Default for HabitFormationSettings {
    fn default() -> Self {
        Self {
            min_runs: DEFAULT_MIN_RUNS,
            min_skeleton_share: DEFAULT_MIN_SKELETON_SHARE,
            runs_per_class: DEFAULT_RUNS_PER_CLASS,
        }
    }
}

impl HabitFormationSettings {
    pub fn new(
        min_runs: usize,
        min_skeleton_share: f64,
        runs_per_class: usize,
    ) -> Result<Self, String> {
        if min_runs < 2 {
            return Err("A template needs at least 2 runs".into());
        }
        if !(0.05..=1.0).contains(&min_skeleton_share) {
            return Err("The skeleton share is between 5% and 100%".into());
        }
        if runs_per_class < min_runs {
            return Err("The window cannot be smaller than the minimum of runs".into());
        }
        Ok(Self {
            min_runs,
            min_skeleton_share,
            runs_per_class,
        })
    }
}

type SaveFn = Box<dyn FnMut(&str) -> Result<(), String>>;

/// Keeps the replay state. `save` is the durable store; a failed save never fails the caller.
pub struct HabitReplayLedger {
    state: ReplayLedgerState,
    save: SaveFn,
    formation: Box<dyn Fn() -> HabitFormationSettings>,
}

impl std::fmt::Debug for HabitReplayLedger {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("HabitReplayLedger")
            .field("state", &self.state)
            .finish_non_exhaustive()
    }
}

impl HabitReplayLedger {
    /// Opens the ledger from `encoded` (its stored text). An unreadable ledger is not treated as empty and
    /// then overwritten: its raw text is handed to `keep_unreadable` first.
    pub fn open(
        encoded: Option<&str>,
        mut keep_unreadable: impl FnMut(&str),
        save: impl FnMut(&str) -> Result<(), String> + 'static,
        formation: impl Fn() -> HabitFormationSettings + 'static,
    ) -> Self {
        let state = match encoded {
            None => ReplayLedgerState::default(),
            Some(text) => serde_json::from_str(text).unwrap_or_else(|_| {
                keep_unreadable(text);
                ReplayLedgerState::default()
            }),
        };
        Self {
            state,
            save: Box::new(save),
            formation: Box::new(formation),
        }
    }

    pub fn state(&self) -> &ReplayLedgerState {
        &self.state
    }

    fn change(&mut self, transform: impl FnOnce(&mut ReplayLedgerState)) {
        transform(&mut self.state);
        if let Ok(text) = serde_json::to_string(&self.state) {
            let _ = (self.save)(&text);
        }
    }

    pub fn has_seen(&self, key: &str) -> bool {
        self.state.seen.iter().any(|s| s == key)
    }

    /// Nothing is dropped: every task run read stays in the ledger.
    pub fn mark_seen(&mut self, key: &str) {
        if !self.has_seen(key) {
            self.change(|s| s.seen.push(key.to_string()));
        }
    }

    /// Adds an accepted run and regenerates its class. Every source run is kept; the keeper's setting only
    /// chooses how many of the newest runs of a class the template is built from. Never revives a revoked habit.
    pub fn record_source(&mut self, run: ReplaySourceRun) {
        if self
            .state
            .sources
            .iter()
            .any(|s| s.task_run_id == run.task_run_id && s.attempt == run.attempt)
        {
            return;
        }
        let class_id = run.class_id();
        let settings = (self.formation)();
        let mut of_class: Vec<ReplaySourceRun> = self
            .state
            .sources
            .iter()
            .filter(|s| s.class_id() == class_id)
            .cloned()
            .collect();
        of_class.push(run.clone());
        let window: Vec<ReplaySourceRun> =
            of_class[of_class.len().saturating_sub(settings.runs_per_class)..].to_vec();
        let made = generalizer::generalize(&window, settings.min_runs, settings.min_skeleton_share);
        self.change(|state| {
            state.sources.push(run.clone());
            let ReplayGeneralization::Made(template) = made else {
                return;
            };
            match state.habits.iter_mut().find(|h| h.id() == class_id) {
                None => state.habits.push(ReplayHabit::new(template)),
                Some(existing)
                    if existing.status == ReplayStatus::Revoked
                        || existing.template.digest == template.digest => {}
                Some(existing) => {
                    let kept = ReplayVersionRecord {
                        version: existing.version,
                        template: existing.template.clone(),
                        approved_digest: None,
                        replaced_at_epoch_millis: run.at_epoch_millis,
                        cause: ReplayVersionCause::Regenerated,
                    };
                    existing.template = template;
                    existing.version += 1;
                    existing.history.push(kept);
                }
            }
        });
    }

    fn edit(&mut self, id: &str, transform: impl FnOnce(&mut ReplayHabit)) {
        self.change(|s| {
            if let Some(h) = s.habits.iter_mut().find(|h| h.id() == id) {
                transform(h);
            }
        });
    }

    /// The keeper switches a text habit off. It stays, with its history; only `reinstate` turns it back on.
    pub fn revoke(&mut self, id: &str) {
        self.edit(id, |h| {
            h.status = ReplayStatus::Revoked;
            h.reason = Some("the keeper switched it off".into());
        });
    }

    /// The keeper switches a text habit back on. Its declines stay in its history.
    pub fn reinstate(&mut self, id: &str) {
        self.edit(id, |h| {
            h.status = ReplayStatus::Active;
            h.reason = None;
        });
    }

    /// Restores an earlier version's template as a NEW version: the current one goes to history and the
    /// version number only grows. Returns false if `to_version` is not in history.
    pub fn rollback(&mut self, id: &str, to_version: u32, at_epoch_millis: i64) -> bool {
        let Some(target) = self
            .state
            .habits
            .iter()
            .find(|h| h.id() == id)
            .and_then(|h| h.history.iter().find(|r| r.version == to_version))
            .cloned()
        else {
            return false;
        };
        self.edit(id, |h| {
            let kept = ReplayVersionRecord {
                version: h.version,
                template: h.template.clone(),
                approved_digest: None,
                replaced_at_epoch_millis: at_epoch_millis,
                cause: ReplayVersionCause::RolledBack,
            };
            h.template = target.template.clone();
            h.version += 1;
            h.history.push(kept);
        });
        true
    }

    /// A replayed result was turned back or failed a check. This restarts the count: the habit replays again
    /// only after the formation minimum of accepted source runs has been read after `at_epoch_millis`. It
    /// never disqualifies for good, and nothing is erased.
    pub fn decline(&mut self, id: &str, reason: &str, at_epoch_millis: i64) {
        self.edit(id, |h| {
            h.last_decline_at_epoch_millis =
                Some(at_epoch_millis.max(h.last_decline_at_epoch_millis.unwrap_or(i64::MIN)));
            h.declines += 1;
            h.reason = Some(take_utf16(reason, 200));
        });
    }

    /// Applies bounds that may only narrow the existing ones. Returns false (and changes nothing) if they would widen.
    pub fn bound(&mut self, id: &str, bounds: ReplayPermissions) -> bool {
        let Some(habit) = self.state.habits.iter().find(|h| h.id() == id) else {
            return false;
        };
        let narrowed = habit
            .permissions
            .as_ref()
            .map_or_else(|| bounds.clone(), |p| p.narrowed_by(&bounds));
        if habit.permissions.is_some() && narrowed != bounds {
            return false;
        }
        self.edit(id, |h| h.permissions = Some(narrowed));
        true
    }

    pub fn record_replay(&mut self, id: &str, tokens_avoided: i64) {
        self.edit(id, |h| {
            h.replays += 1;
            h.tokens_avoided += tokens_avoided.max(0);
        });
    }

    pub fn record_miss(&mut self, reference: &str) {
        self.change(|s| {
            let known = s.habits.iter().any(|h| h.reference() == reference);
            for h in s.habits.iter_mut().filter(|h| h.reference() == reference) {
                h.matcher_misses += 1;
            }
            if !known {
                s.operation_matcher_misses += 1;
            }
        });
    }

    /// The keeper approves `operation`'s continued use (the first time it reruns a procedure that needed approval).
    pub fn approve_continued_use(&mut self, operation: &str) {
        self.change(|s| {
            if !s.continued_use_approved(operation) {
                s.continued_use_operations.push(operation.to_string());
            }
        });
    }

    /// Back to asking each time. Nothing is deleted: the habit, its uses and its other state stay.
    pub fn revoke_continued_use(&mut self, operation: &str) {
        self.change(|s| s.continued_use_operations.retain(|o| o != operation));
    }

    /// Narrow-only bounds on an executor habit's operation. False (nothing changed) if they would widen.
    pub fn bound_operation(&mut self, operation: &str, bounds: ReplayPermissions) -> bool {
        let current = self.state.operation_bounds.get(operation).cloned();
        let narrowed = current
            .as_ref()
            .map_or_else(|| bounds.clone(), |c| c.narrowed_by(&bounds));
        if current.is_some() && narrowed != bounds {
            return false;
        }
        self.change(|s| {
            s.operation_bounds.insert(operation.to_string(), narrowed);
        });
        true
    }

    pub fn formation_settings(&self) -> HabitFormationSettings {
        (self.formation)()
    }

    pub fn is_continued_use_approved(&self, operation: &str) -> bool {
        self.state.continued_use_approved(operation)
    }
}

/// What the planner needs to know about one task about to start.
#[derive(Debug, Clone)]
pub struct ReplayQuery {
    pub role_id: String,
    pub inputs: ReplayInputs,
    pub required_artifact_kinds: HashSet<String>,
    /// The task names a provider by constraint: a replay never overrides that.
    pub constrained: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ReplayDecision {
    Replay {
        habit: Box<ReplayHabit>,
        text: String,
    },
    NotApplicable(String),
}

impl ReplayDecision {
    pub fn provenance(habit: &ReplayHabit) -> String {
        format!(
            "Replayed from {} earlier runs (habit {}@{})",
            habit.template.source_runs,
            habit.id(),
            habit.version
        )
    }
}

/// The one place that decides whether a task may be answered by replay. Only technical checks remain:
/// learning on, no named provider, a matching active habit, an unchanged digest, the same output kind,
/// every slot bound, the content guards and the acceptance criteria. It asks for no approval.
pub fn decide(ledger: &HabitReplayLedger, allowed: bool, query: &ReplayQuery) -> ReplayDecision {
    let no = |reason: String| ReplayDecision::NotApplicable(reason);
    if !allowed {
        return no("habit learning is off".into());
    }
    if query.constrained {
        return no("the task names its provider".into());
    }
    let class = shape::class_id(&query.role_id, &query.inputs);
    let state = ledger.state();
    let Some(habit) = state.habits.iter().find(|h| h.id() == class) else {
        return no("no habit matches".into());
    };
    if habit.status != ReplayStatus::Active {
        return no("the keeper switched the habit off".into());
    }
    if let Some(declined_at) = habit.last_decline_at_epoch_millis {
        let since = state
            .sources
            .iter()
            .filter(|s| s.class_id() == habit.id() && s.at_epoch_millis > declined_at)
            .count();
        let needed = ledger.formation_settings().min_runs;
        if since < needed {
            return no(format!(
                "a replayed result was turned back; {since} of {needed} accepted runs since"
            ));
        }
    }
    if habit.template.digest_now() != habit.template.digest {
        return no("the version digest does not match".into());
    }
    if query
        .required_artifact_kinds
        .iter()
        .any(|k| *k != habit.template.artifact_kind)
    {
        return no("the task wants another kind of output".into());
    }
    let Some(text) = habit.template.render(&query.inputs) else {
        return no("a slot did not bind".into());
    };
    let mut named = format!("{}\n", query.inputs.objective);
    for c in &query.inputs.criteria {
        named.push_str(c);
        named.push('\n');
    }
    for c in &query.inputs.context {
        named.push_str(&c.text);
        named.push('\n');
    }
    if let Some((_, detail)) = guards::violation(&text, &named) {
        return no(format!("the text has {detail}"));
    }
    let checked = criteria::check(&query.inputs.criteria, &text);
    if !checked.passed {
        return no(format!("it fails: {}", checked.failures.join("; ")));
    }
    ReplayDecision::Replay {
        habit: Box::new(habit.clone()),
        text,
    }
}

/// `/habit proc:<ref>` on a line of its own: how a small model that has no tool channel chooses an offered habit.
pub mod invoke_command {
    use super::*;

    pub const MAX: usize = 3;

    /// The distinct references written as the command, at most [`MAX`]. Anything that is not exactly the
    /// grammar is ignored.
    pub fn refs_in(text: &str) -> Vec<String> {
        let re = find!(r"(?mR)^[ \t]*/habit[ \t]+(proc:[A-Za-z0-9._:/-]+@[0-9]+)[ \t]*$");
        let mut seen = HashSet::new();
        re.captures_iter(text)
            .filter_map(|c| c.get(1).map(|m| m.as_str().to_string()))
            .filter(|r| seen.insert(r.clone()))
            .take(MAX)
            .collect()
    }
}

/// Turns an approved executor habit or sequence into ordinary tasks. Adds no permission of its own.
pub const MIN_VERIFIED_USES: usize = 3;

/// Whether an executor habit may be proposed as a step: offered, enough approved uses since the last
/// decline, no recent failure, no open contrast, no standing override, not placed on another node, and the
/// keeper's bounds permit a mutating step of its executor kind.
pub fn eligible(habit: &FormedHabit, state: &ReplayLedgerState) -> bool {
    // Counted since the last decline: a turned-back use or a declined approval restarts the count and never
    // disqualifies for good. An agent's own tool calls have no reviewing task to verify them: their
    // completed uses since the last decline count.
    let counted = if action_habits::is_action(&habit.operation) {
        habit.uses_since_decline
    } else {
        habit.verified_uses
    };
    habit.offered()
        && counted >= MIN_VERIFIED_USES
        && habit.recent_failed_uses == 0
        && habit.open_contrasts.is_empty()
        && habit.active_override().is_none()
        && habit.executor_kind != "Distributed"
        // An executor operation has outside effects, so it counts as Mutating against the keeper's bounds.
        && state.operation_bounds.get(&habit.operation).is_none_or(|p| p.permits(ProcedureSideEffect::Mutating, &habit.executor_kind))
}

/// The operation and version a `proc:<operation>@<version>` reference names.
pub fn parse_ref(reference: &str) -> Option<(String, u32)> {
    let body = reference.strip_prefix("proc:").unwrap_or(reference);
    let at = body.rfind('@')?;
    let version = body[at + 1..].parse().ok()?;
    Some((body[..at].to_string(), version))
}

/// The compact catalogue of approved habits an agent is shown, with how to choose one.
pub const MAX_CATALOGUE_ENTRIES: usize = 5;

pub fn catalogue(state: &ReplayLedgerState, executor_habits: &[FormedHabit]) -> Option<String> {
    let text = state
        .habits
        .iter()
        .filter(|h| h.status == ReplayStatus::Active)
        .map(|h| {
            format!(
                "- {}: text for tasks like \"{}\", from {} accepted runs, {} inputs.",
                h.reference(),
                take_utf16(&h.template.shape, 80),
                h.template.source_runs,
                h.template.slots.len()
            )
        });
    let steps = executor_habits
        .iter()
        .filter(|h| eligible(h, state))
        .map(|h| {
            format!(
                "- proc:{}@{}: {}, {} reviewed and approved uses since the last decline.",
                h.operation, h.version, h.operation, h.verified_uses
            )
        });
    let all: Vec<String> = text.chain(steps).take(MAX_CATALOGUE_ENTRIES).collect();
    if all.is_empty() {
        return None;
    }
    Some(format!(
        "Habits that have formed. To use one, write a line of its own: /habit <ref>. It runs only if its checks pass; a step that has effects still asks a person first until the keeper has approved that habit's continued use.\n{}",
        all.join("\n")
    ))
}

#[cfg(test)]
mod tests;
