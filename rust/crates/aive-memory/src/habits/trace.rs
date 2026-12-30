//! Execution receipts (`ProcedureTrace.kt`): what a habit is computed from. A receipt is never rewritten;
//! a verification, a flag and a deliberation are new receipts beside the original. The runs of one action fold into one
//! record of them ([`ProcedureTraceFold`]).

use super::hit;
use super::invalid::Invalid;
use crate::bank::codec::stable_hash;
use crate::text::{char_count, is_blank};
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum ProcedureTracePhase {
    Dispatch,
    Reconcile,
    Verification,
    Flag,
    Deliberation,
}

impl ProcedureTracePhase {
    pub fn name(self) -> &'static str {
        match self {
            Self::Dispatch => "Dispatch",
            Self::Reconcile => "Reconcile",
            Self::Verification => "Verification",
            Self::Flag => "Flag",
            Self::Deliberation => "Deliberation",
        }
    }
}

/// Who wrote a flag: the model that used the habit, a model that handled its results, or the keeper.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum ProcedureFlagSource {
    Used,
    Handled,
    Keeper,
}

impl ProcedureFlagSource {
    pub fn name(self) -> &'static str {
        match self {
            Self::Used => "Used",
            Self::Handled => "Handled",
            Self::Keeper => "Keeper",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum ProcedureDeliberationOutcome {
    Stands,
    Overrides,
}

impl ProcedureDeliberationOutcome {
    pub fn name(self) -> &'static str {
        match self {
            Self::Stands => "Stands",
            Self::Overrides => "Overrides",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum ProcedureTraceOutcome {
    Running,
    Verifying,
    Completed,
    Failed,
    Threw,
}

impl ProcedureTraceOutcome {
    pub fn name(self) -> &'static str {
        match self {
            Self::Running => "Running",
            Self::Verifying => "Verifying",
            Self::Completed => "Completed",
            Self::Failed => "Failed",
            Self::Threw => "Threw",
        }
    }
}

/// Whether an independent reviewer later approved the work. An executor reporting `Completed` is never
/// verification: a receipt is born `Unknown`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, Default)]
pub enum ProcedureTraceVerification {
    #[default]
    Unknown,
    Verified,
    Rejected,
}

impl ProcedureTraceVerification {
    pub fn name(self) -> &'static str {
        match self {
            Self::Unknown => "Unknown",
            Self::Verified => "Verified",
            Self::Rejected => "Rejected",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum ProcedureParameterType {
    Text,
    Integer,
    Boolean,
    Path,
    Identifier,
}

/// A model's or the keeper's written decision about a habit, in its own words and kept as data.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ProcedureTraceDeliberation {
    pub outcome: ProcedureDeliberationOutcome,
    pub author: String,
    pub text: String,
    #[serde(default)]
    pub alternative: Option<String>,
    #[serde(default)]
    pub alternative_operation: Option<String>,
}

impl ProcedureTraceDeliberation {
    pub fn new(
        outcome: ProcedureDeliberationOutcome,
        author: &str,
        text: &str,
        alternative: Option<&str>,
        alternative_operation: Option<&str>,
    ) -> Result<Self, Invalid> {
        let d = Self {
            outcome,
            author: author.into(),
            text: text.into(),
            alternative: alternative.map(Into::into),
            alternative_operation: alternative_operation.map(Into::into),
        };
        d.validate()?;
        Ok(d)
    }

    pub fn validate(&self) -> Result<(), Invalid> {
        if is_blank(&self.author) || char_count(&self.author) > 128 {
            return Err(Invalid::Value("Invalid deliberation author"));
        }
        if is_blank(&self.text) {
            return Err(Invalid::Value("A deliberation says something"));
        }
        if self.outcome == ProcedureDeliberationOutcome::Overrides {
            match &self.alternative {
                Some(a) if !is_blank(a) => {}
                _ => {
                    return Err(Invalid::Value("An override names its alternative"));
                }
            }
            if let Some(op) = &self.alternative_operation {
                if !is_operation(op) {
                    return Err(Invalid::Value("Invalid alternative operation"));
                }
            }
        } else if self.alternative.is_some() || self.alternative_operation.is_some() {
            return Err(Invalid::Value("Only an override has an alternative"));
        }
        Ok(())
    }
}

/// A warning in the author's own words, kept as data: never an instruction.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ProcedureTraceFlag {
    pub source: ProcedureFlagSource,
    pub author: String,
    pub text: String,
    #[serde(default)]
    pub tainted: bool,
}

impl ProcedureTraceFlag {
    pub fn new(
        source: ProcedureFlagSource,
        author: &str,
        text: &str,
        tainted: bool,
    ) -> Result<Self, Invalid> {
        let f = Self {
            source,
            author: author.into(),
            text: text.into(),
            tainted,
        };
        f.validate()?;
        Ok(f)
    }

    pub fn validate(&self) -> Result<(), Invalid> {
        if is_blank(&self.author) || char_count(&self.author) > 128 {
            return Err(Invalid::Value("Invalid flag author"));
        }
        if is_blank(&self.text) {
            return Err(Invalid::Value("A flag says something"));
        }
        Ok(())
    }
}

/// One allowlisted, typed value the executor was configured with: a number, a flag, or a short token.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ProcedureTraceSlot {
    pub name: String,
    #[serde(rename = "type")]
    pub kind: ProcedureParameterType,
    pub value: String,
}

pub const MAX_SLOTS: usize = 16;

/// A long run with no separator reads as a key, not a name.
pub fn looks_like_key(value: &str) -> bool {
    char_count(value) >= 20 && !value.chars().any(|c| matches!(c, '.' | '-' | '_' | '/'))
}

impl ProcedureTraceSlot {
    pub fn new(name: &str, kind: ProcedureParameterType, value: &str) -> Result<Self, Invalid> {
        let s = Self {
            name: name.into(),
            kind,
            value: value.into(),
        };
        s.validate()?;
        Ok(s)
    }

    pub fn validate(&self) -> Result<(), Invalid> {
        if !hit(full!("[a-z][a-z0-9_]{0,63}"), &self.name) {
            return Err(Invalid::Value("Invalid slot name"));
        }
        match self.kind {
            ProcedureParameterType::Integer => {
                if !hit(full!("-?[0-9]{1,18}"), &self.value) {
                    return Err(Invalid::Value("Invalid integer slot"));
                }
            }
            ProcedureParameterType::Boolean => {
                if self.value != "true" && self.value != "false" {
                    return Err(Invalid::Value("Invalid boolean slot"));
                }
            }
            ProcedureParameterType::Identifier => {
                if !hit(full!("[A-Za-z0-9][A-Za-z0-9._/-]{0,39}"), &self.value)
                    || looks_like_key(&self.value)
                {
                    return Err(Invalid::Value("Invalid identifier slot"));
                }
            }
            other => return Err(Invalid::SlotType(other)),
        }
        Ok(())
    }
}

pub fn is_operation(text: &str) -> bool {
    hit(
        full!("[a-z][a-z-]*:[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}"),
        text,
    )
}

pub fn is_environment(text: &str) -> bool {
    hit(
        full!("[A-Za-z0-9][A-Za-z0-9._-]{0,99}/[A-Za-z0-9][A-Za-z0-9._-]{0,99}"),
        text,
    )
}

/// The steps done one after another after a folded run, in the order they finished.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ProcedureFoldSteps {
    pub operations: Vec<String>,
    /// How many of them, from the first, went without one failing or being turned back: the most of any time they were done.
    pub clean: u32,
    /// When each last finished.
    pub at: Vec<i64>,
}

/// The runs a receipt stands for, when it stands for more than itself: every one the same operation with the same values,
/// ended the same way ([`super::fold`]). The receipt itself is the newest run's; its verification is every run's.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ProcedureTraceFold {
    pub uses: u32,
    pub first_at_epoch_millis: i64,
    /// When the newest runs finished, newest first: as many as a habit's recent outcomes read.
    pub newest_at_epoch_millis: Vec<i64>,
    /// What followed these runs, the same operations in the same order once.
    #[serde(default)]
    pub followed_by: Vec<ProcedureFoldSteps>,
}

impl ProcedureTraceFold {
    fn validate(&self, last: i64) -> Result<(), Invalid> {
        let newest = &self.newest_at_epoch_millis;
        if newest.is_empty()
            || newest.len() > super::formation::RECENT.min(self.uses as usize)
            || newest[0] != last
            || newest.windows(2).any(|w| w[0] < w[1])
            || self.first_at_epoch_millis > newest[newest.len() - 1]
        {
            return Err(Invalid::Value(
                "A folded receipt's counts and times disagree",
            ));
        }
        if self.followed_by.iter().any(|steps| {
            steps.operations.is_empty()
                || steps.operations.len() > super::fold::FOLLOWING
                || steps.at.len() != steps.operations.len()
                || steps.clean as usize > steps.operations.len()
                || !steps.operations.iter().all(|o| is_operation(o))
        }) {
            return Err(Invalid::Value("Invalid steps after a folded receipt"));
        }
        Ok(())
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ProcedureTrace {
    pub workflow_id: String,
    pub project_id: String,
    pub task_run_id: String,
    pub task_definition_id: String,
    pub attempt: i32,
    pub phase: ProcedureTracePhase,
    pub executor_kind: String,
    pub outcome: ProcedureTraceOutcome,
    #[serde(default)]
    pub artifact_kinds: Vec<String>,
    #[serde(default)]
    pub artifact_count: i32,
    pub recorded_at_epoch_millis: i64,
    /// The executor's configured target by name (`github-action:ci.yml`), or none.
    #[serde(default)]
    pub operation: Option<String>,
    #[serde(default)]
    pub slots: Vec<ProcedureTraceSlot>,
    #[serde(default)]
    pub verification: ProcedureTraceVerification,
    #[serde(default)]
    pub flag: Option<ProcedureTraceFlag>,
    #[serde(default)]
    pub deliberation: Option<ProcedureTraceDeliberation>,
    #[serde(default)]
    pub environment: Option<String>,
    /// Present exactly on a receipt that stands for folded runs.
    #[serde(default)]
    pub folded: Option<ProcedureTraceFold>,
}

impl ProcedureTrace {
    /// A receipt with the usual defaults; fill the rest with struct update syntax, then [`validate`](Self::validate).
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        workflow_id: &str,
        project_id: &str,
        task_run_id: &str,
        task_definition_id: &str,
        phase: ProcedureTracePhase,
        executor_kind: &str,
        outcome: ProcedureTraceOutcome,
        recorded_at_epoch_millis: i64,
    ) -> Self {
        Self {
            workflow_id: workflow_id.into(),
            project_id: project_id.into(),
            task_run_id: task_run_id.into(),
            task_definition_id: task_definition_id.into(),
            attempt: 1,
            phase,
            executor_kind: executor_kind.into(),
            outcome,
            artifact_kinds: Vec::new(),
            artifact_count: 0,
            recorded_at_epoch_millis,
            operation: None,
            slots: Vec::new(),
            verification: ProcedureTraceVerification::Unknown,
            flag: None,
            deliberation: None,
            environment: None,
            folded: None,
        }
    }

    pub fn validate(&self) -> Result<(), Invalid> {
        if (self.phase == ProcedureTracePhase::Flag) != self.flag.is_some() {
            return Err(Invalid::Value(
                "A flag is carried by, and only by, a Flag receipt",
            ));
        }
        if (self.phase == ProcedureTracePhase::Deliberation) != self.deliberation.is_some() {
            return Err(Invalid::Value(
                "A deliberation is carried by, and only by, a Deliberation receipt",
            ));
        }
        if let Some(folded) = &self.folded {
            if !matches!(
                self.phase,
                ProcedureTracePhase::Dispatch | ProcedureTracePhase::Reconcile
            ) || self.operation.is_none()
                || !matches!(
                    self.outcome,
                    ProcedureTraceOutcome::Completed | ProcedureTraceOutcome::Failed
                )
            {
                return Err(Invalid::Value(
                    "Only finished runs of a named operation are folded",
                ));
            }
            folded.validate(self.recorded_at_epoch_millis)?;
        }
        if is_blank(&self.workflow_id) || is_blank(&self.project_id) {
            return Err(Invalid::Value("A receipt names its workflow and project"));
        }
        if is_blank(&self.task_run_id) || is_blank(&self.task_definition_id) {
            return Err(Invalid::Value(
                "A receipt names its task run and definition",
            ));
        }
        if self.attempt < 0 || self.artifact_count < 0 || self.artifact_kinds.len() > 32 {
            return Err(Invalid::Value("A receipt's counts are out of range"));
        }
        if let Some(op) = &self.operation {
            if !is_operation(op) {
                return Err(Invalid::Value("Invalid operation name"));
            }
        }
        if let Some(env) = &self.environment {
            if !is_environment(env) {
                return Err(Invalid::Value("Invalid environment name"));
            }
        }
        let mut names: Vec<&str> = self.slots.iter().map(|s| s.name.as_str()).collect();
        names.sort_unstable();
        names.dedup();
        if self.slots.len() > MAX_SLOTS || names.len() != self.slots.len() {
            return Err(Invalid::Value("Slots must be unique and bounded"));
        }
        for slot in &self.slots {
            slot.validate()?;
        }
        if let Some(flag) = &self.flag {
            flag.validate()?;
        }
        if let Some(d) = &self.deliberation {
            d.validate()?;
        }
        Ok(())
    }

    /// The key a receipt is stored under: one receipt per workflow, task run, attempt and kind of record. What an agent
    /// says of a habit is one per habit and text: the same words about two habits are two receipts.
    pub fn receipt_key(&self) -> String {
        let mut key = format!(
            "{}:{}:{}:{}:{}",
            self.workflow_id,
            self.task_run_id,
            self.attempt,
            self.phase.name(),
            self.outcome.name()
        );
        match self.phase {
            ProcedureTracePhase::Verification => {
                key.push(':');
                key.push_str(self.verification.name());
            }
            ProcedureTracePhase::Flag => {
                if let Some(f) = &self.flag {
                    let about = self.operation.as_deref().unwrap_or("");
                    key.push_str(&format!(
                        ":{}:{about}:{}",
                        f.source.name(),
                        stable_hash(&f.text)
                    ));
                }
            }
            ProcedureTracePhase::Deliberation => {
                if let Some(d) = &self.deliberation {
                    let about = self.operation.as_deref().unwrap_or("");
                    key.push_str(&format!(
                        ":{}:{about}:{}",
                        d.outcome.name(),
                        stable_hash(&d.text)
                    ));
                }
            }
            _ => {}
        }
        key
    }

    /// The text banked as the receipt's episode: the operation is the frame, the slot values the fillers.
    pub fn contextual_summary(&self) -> String {
        if let Some(flag) = &self.flag {
            return format!(
                "Flag on {} ({}) by {}: \"{}\"",
                self.operation.as_deref().unwrap_or(&self.executor_kind),
                flag.source.name().to_lowercase(),
                flag.author,
                flag.text
            );
        }
        if let Some(d) = &self.deliberation {
            let mut text = format!(
                "Deliberation on {} ({}) by {}: \"{}\"",
                self.operation.as_deref().unwrap_or(&self.executor_kind),
                d.outcome.name().to_lowercase(),
                d.author,
                d.text
            );
            if let Some(alt) = &d.alternative {
                text.push_str(&format!(" Instead: \"{alt}\""));
            }
            return text;
        }
        let mut text = format!(
            "System executor {} {} reported {}. ",
            self.executor_kind,
            self.phase.name().to_lowercase(),
            self.outcome.name().to_lowercase()
        );
        if let Some(op) = &self.operation {
            text.push_str(&format!("Operation: {op}. "));
        }
        if let Some(env) = &self.environment {
            text.push_str(&format!("Environment: {env}. "));
        }
        if !self.slots.is_empty() {
            let slots: Vec<String> = self
                .slots
                .iter()
                .map(|s| format!("{}={}", s.name, s.value))
                .collect();
            text.push_str(&format!("Slots: {}. ", slots.join("; ")));
        }
        text.push_str(&format!(
            "Verification: {}. Artifact count: {}; kinds: {}.",
            self.verification.name().to_lowercase(),
            self.artifact_count,
            self.artifact_kinds.join(", ")
        ));
        text
    }

    pub fn to_json(&self) -> String {
        serde_json::to_string(self).expect("a receipt serialises")
    }

    /// Decodes a stored receipt and checks it, as a store does: an invalid receipt is an error, never skipped.
    pub fn from_json(text: &str) -> Result<Self, Invalid> {
        let trace: Self = serde_json::from_str(text)?;
        trace.validate()?;
        Ok(trace)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn base() -> ProcedureTrace {
        ProcedureTrace::new(
            "wf",
            "p",
            "run-1",
            "t",
            ProcedureTracePhase::Reconcile,
            "GitHubAction",
            ProcedureTraceOutcome::Completed,
            10,
        )
    }

    #[test]
    fn slots_are_typed_and_bounded() {
        assert!(ProcedureTraceSlot::new("count", ProcedureParameterType::Integer, "-12").is_ok());
        assert!(ProcedureTraceSlot::new("count", ProcedureParameterType::Integer, "1.5").is_err());
        assert!(ProcedureTraceSlot::new("Bad", ProcedureParameterType::Boolean, "true").is_err());
        assert!(ProcedureTraceSlot::new("p", ProcedureParameterType::Path, "x").is_err());
        assert!(ProcedureTraceSlot::new(
            "tok",
            ProcedureParameterType::Identifier,
            "abcdefghijklmnopqrstuvwxyz"
        )
        .is_err());
        assert!(ProcedureTraceSlot::new(
            "tok",
            ProcedureParameterType::Identifier,
            "abcdefghij-klmnopqrstuv"
        )
        .is_ok());
    }

    #[test]
    fn a_flag_and_a_deliberation_ride_only_their_own_receipts() {
        let mut t = base();
        t.flag = Some(
            ProcedureTraceFlag::new(ProcedureFlagSource::Keeper, "keeper", "careful", false)
                .unwrap(),
        );
        assert!(t.validate().is_err());
        t.phase = ProcedureTracePhase::Flag;
        assert!(t.validate().is_ok());
        assert!(ProcedureTraceDeliberation::new(
            ProcedureDeliberationOutcome::Overrides,
            "keeper",
            "no",
            None,
            None
        )
        .is_err());
        assert!(ProcedureTraceDeliberation::new(
            ProcedureDeliberationOutcome::Stands,
            "keeper",
            "ok",
            Some("x"),
            None
        )
        .is_err());
    }

    #[test]
    fn receipt_keys_tell_records_apart() {
        let mut t = base();
        assert_eq!(t.receipt_key(), "wf:run-1:1:Reconcile:Completed");
        t.phase = ProcedureTracePhase::Verification;
        t.verification = ProcedureTraceVerification::Rejected;
        assert_eq!(
            t.receipt_key(),
            "wf:run-1:1:Verification:Completed:Rejected"
        );
        // The same warning about two habits is two receipts.
        t.phase = ProcedureTracePhase::Flag;
        t.flag = Some(
            ProcedureTraceFlag::new(ProcedureFlagSource::Handled, "qa", "It failed.", false)
                .unwrap(),
        );
        let about = |operation: &str| {
            let mut t = t.clone();
            t.operation = Some(operation.into());
            t.receipt_key()
        };
        assert_ne!(about("github-action:ci.yml"), about("deployment:prod"));
    }

    #[test]
    fn json_round_trips_in_the_shape_kotlin_writes() {
        let mut t = base();
        t.operation = Some("github-action:ci.yml".into());
        t.slots =
            vec![ProcedureTraceSlot::new("retries", ProcedureParameterType::Integer, "3").unwrap()];
        let text = t.to_json();
        assert!(text.contains("\"recordedAtEpochMillis\":10"));
        assert!(text
            .contains("\"slots\":[{\"name\":\"retries\",\"type\":\"Integer\",\"value\":\"3\"}]"));
        assert_eq!(ProcedureTrace::from_json(&text).unwrap(), t);
        assert!(ProcedureTrace::from_json(&text.replace("ci.yml", "CI YML")).is_err());
    }
}
