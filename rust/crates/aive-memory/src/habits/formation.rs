//! When a habit forms (`HabitFormation.kt`): a habit is the counted view of repeated, finished
//! executions of one named operation. Nothing here judges: the counts are facts, and strength says only
//! how often the habit has been used. A decline restarts the count and never disqualifies for good.

use super::group_by;
use super::invalid::Invalid;
use super::trace::*;
use crate::bank::codec::cmp_utf16;
use std::collections::HashSet;

/// The keeper's decision on formation (HABITS_AS_MEMORY.md section 9): a habit is offered at three uses.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct HabitSettings {
    pub offer_at_uses: usize,
}

impl Default for HabitSettings {
    fn default() -> Self {
        Self { offer_at_uses: 3 }
    }
}

impl HabitSettings {
    pub fn new(offer_at_uses: usize) -> Result<Self, Invalid> {
        if offer_at_uses < 1 {
            return Err(Invalid::Value("The threshold is at least 1"));
        }
        Ok(Self { offer_at_uses })
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum HabitStrength {
    /// Seen, but not often enough to be offered.
    #[default]
    Forming,
    /// Used often enough to be offered; the lowest strength that is.
    Low,
}

impl HabitStrength {
    pub fn name(self) -> &'static str {
        match self {
            Self::Forming => "Forming",
            Self::Low => "Low",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HabitSlotValue {
    pub value: String,
    pub count: usize,
    pub first_seen_at_epoch_millis: i64,
    pub last_seen_at_epoch_millis: i64,
}

/// A configured value that varies across uses; `values` is its register, none ranked as correct.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HabitSlot {
    pub name: String,
    pub kind: ProcedureParameterType,
    pub values: Vec<HabitSlotValue>,
}

/// Flags counted by who wrote them, and every one quoted, newest first: counts and quotes, never a score.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct HabitFlags {
    pub used: usize,
    pub handled: usize,
    pub keeper: usize,
    pub newest: Vec<ProcedureTraceFlag>,
}

impl HabitFlags {
    pub fn total(&self) -> usize {
        self.used + self.handled + self.keeper
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HabitEnvironment {
    pub name: String,
    pub uses: usize,
}

/// The same configured values have both completed and been failed or turned back: a fact, not a ruling.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HabitContrast {
    pub signature: String,
    pub completed: usize,
    pub turned_back: usize,
}

/// A written decision with what to do instead, shown with the habit for as long as the habit is. It informs; it
/// never blocks and never retires anything.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HabitOverride {
    pub author: String,
    pub text: String,
    pub alternative: String,
    pub alternative_operation: Option<String>,
    pub at_epoch_millis: i64,
    pub uses_since: usize,
    /// Every use of the alternative since, and how many of those completed: two facts.
    pub alternative_uses: Option<usize>,
    pub alternative_completed_uses: Option<usize>,
}

#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct FormedHabit {
    pub executor_kind: String,
    pub operation: String,
    /// Finished executions of the frame: completed plus failed.
    pub uses: usize,
    pub completed_uses: usize,
    pub failed_uses: usize,
    /// Uses a reviewing task approved since the last decline (all when there has been none).
    pub verified_uses: usize,
    pub rejected_uses: usize,
    pub slots: Vec<HabitSlot>,
    pub first_used_at_epoch_millis: i64,
    pub last_used_at_epoch_millis: i64,
    pub strength: HabitStrength,
    pub recent_uses: usize,
    pub recent_failed_uses: usize,
    pub flags: HabitFlags,
    pub open_contrasts: Vec<HabitContrast>,
    pub contrasts_before_decline: Vec<HabitContrast>,
    pub last_deliberation: Option<ProcedureTraceDeliberation>,
    pub habit_override: Option<HabitOverride>,
    pub environments: Vec<HabitEnvironment>,
    pub verified_uses_before_decline: usize,
    pub last_decline_at_epoch_millis: Option<i64>,
    pub keeper_declines: usize,
    pub uses_since_decline: usize,
}

impl FormedHabit {
    /// A habit with the counts of its uses and nothing else said: nothing flagged or decided.
    pub fn blank(executor_kind: &str, operation: &str, uses: usize, failed_uses: usize) -> Self {
        Self {
            executor_kind: executor_kind.into(),
            operation: operation.into(),
            uses,
            completed_uses: uses - failed_uses,
            failed_uses,
            strength: if uses >= HabitSettings::default().offer_at_uses {
                HabitStrength::Low
            } else {
                HabitStrength::Forming
            },
            ..Self::default()
        }
    }

    pub fn offered(&self) -> bool {
        self.strength != HabitStrength::Forming
    }

    /// How a task or a model names this habit.
    pub fn reference(&self) -> String {
        format!("proc:{}@1", self.operation)
    }

    /// Uses no reviewing task has approved or turned back.
    pub fn unreviewed_uses(&self) -> i64 {
        self.uses as i64
            - self.verified_uses as i64
            - self.verified_uses_before_decline as i64
            - self.rejected_uses as i64
    }
}

/// The executor kind of a keeper-decline receipt: the approval task in front of a habit's step, declined.
pub const KEEPER_DECLINE_KIND: &str = "HumanApproval";
/// How many of the newest uses make up a habit's recent outcomes.
pub const RECENT: usize = 3;

/// Most used first, then by name: the order [`form`] returns habits in.
pub fn habit_order(a: &FormedHabit, b: &FormedHabit) -> std::cmp::Ordering {
    b.uses
        .cmp(&a.uses)
        .then_with(|| cmp_utf16(&a.operation, &b.operation))
}

/// `count` finished executions that are alike in everything a habit counts by; one, unless they were folded.
#[derive(Debug, Clone)]
pub(super) struct Use {
    pub workflow_id: String,
    pub operation: String,
    pub executor_kind: String,
    pub failed: bool,
    pub verification: ProcedureTraceVerification,
    pub slots: Vec<ProcedureTraceSlot>,
    pub at: i64,
    pub environment: Option<String>,
    pub count: usize,
}

impl Use {
    /// Failed, or completed but turned back by a reviewer.
    pub(super) fn turned_back(&self) -> bool {
        self.failed || self.verification == ProcedureTraceVerification::Rejected
    }

    fn signature(&self) -> String {
        let mut slots: Vec<&ProcedureTraceSlot> = self.slots.iter().collect();
        slots.sort_by(|a, b| cmp_utf16(&a.name, &b.name));
        let text = slots
            .iter()
            .map(|s| format!("{}={}", s.name, s.value))
            .collect::<Vec<_>>()
            .join("; ");
        if text.is_empty() {
            "(no values)".into()
        } else {
            text
        }
    }
}

fn is_execution(t: &ProcedureTrace) -> bool {
    !matches!(
        t.phase,
        ProcedureTracePhase::Flag | ProcedureTracePhase::Deliberation
    )
}

/// The receipts with a repeated receipt key dropped (the first is kept).
fn distinct_by_key<'a>(
    traces: impl Iterator<Item = &'a ProcedureTrace>,
) -> Vec<&'a ProcedureTrace> {
    let mut seen = HashSet::new();
    traces.filter(|t| seen.insert(t.receipt_key())).collect()
}

/// The use a task run attempt's receipts add up to, or none when it has not finished.
pub(super) fn use_of(receipts: &[&ProcedureTrace]) -> Option<Use> {
    let execution: Vec<&&ProcedureTrace> = receipts
        .iter()
        .filter(|t| t.phase != ProcedureTracePhase::Verification)
        .collect();
    let failed = execution.iter().any(|t| {
        matches!(
            t.outcome,
            ProcedureTraceOutcome::Failed | ProcedureTraceOutcome::Threw
        )
    });
    let completed = execution
        .iter()
        .any(|t| t.outcome == ProcedureTraceOutcome::Completed);
    if !failed && !completed {
        return None;
    }
    let verifications: Vec<ProcedureTraceVerification> = receipts
        .iter()
        .filter(|t| t.phase == ProcedureTracePhase::Verification)
        .map(|t| t.verification)
        .collect();
    // One rejection outweighs any approval, as in ProcedureVerifications.
    let verification = if verifications.contains(&ProcedureTraceVerification::Rejected) {
        ProcedureTraceVerification::Rejected
    } else if verifications.contains(&ProcedureTraceVerification::Verified) {
        ProcedureTraceVerification::Verified
    } else {
        ProcedureTraceVerification::Unknown
    };
    let named = receipts.first()?;
    Some(Use {
        workflow_id: named.workflow_id.clone(),
        operation: named.operation.clone().expect("a named receipt"),
        executor_kind: named.executor_kind.clone(),
        failed,
        verification,
        slots: receipts
            .iter()
            .find(|t| !t.slots.is_empty())
            .map(|t| t.slots.clone())
            .unwrap_or_default(),
        at: receipts.iter().map(|t| t.recorded_at_epoch_millis).max()?,
        environment: receipts.iter().find_map(|t| t.environment.clone()),
        count: 1,
    })
}

/// The uses a folded receipt stands for: its newest at the times it kept, and the rest at the first, so a decline or a
/// decision of another bank that falls between them never counts more uses after it than are known to be.
fn uses_of_fold(t: &ProcedureTrace, fold: &ProcedureTraceFold) -> Vec<Use> {
    let of = |at: i64, count: usize| Use {
        workflow_id: t.workflow_id.clone(),
        operation: t.operation.clone().expect("a named receipt"),
        executor_kind: t.executor_kind.clone(),
        failed: t.outcome == ProcedureTraceOutcome::Failed,
        verification: t.verification,
        slots: t.slots.clone(),
        at,
        environment: t.environment.clone(),
        count,
    };
    let newest = &fold.newest_at_epoch_millis;
    let rest = fold.uses as usize - newest.len();
    newest
        .iter()
        .map(|at| of(*at, 1))
        .chain((rest > 0).then(|| of(fold.first_at_epoch_millis, rest)))
        .collect()
}

/// How many executions `uses` are.
fn total<'a>(uses: impl IntoIterator<Item = &'a Use>) -> usize {
    uses.into_iter().map(|u| u.count).sum()
}

/// The uses of the receipts that are whole.
fn whole_uses_of(traces: &[ProcedureTrace]) -> Vec<Use> {
    let named = traces
        .iter()
        .filter(|t| t.operation.is_some() && t.folded.is_none() && is_execution(t));
    group_by(named, |t| {
        (t.workflow_id.clone(), t.task_run_id.clone(), t.attempt)
    })
    .into_iter()
    .filter_map(|(_, group)| use_of(&group))
    .collect()
}

/// The receipts that stand for folded runs, each once.
fn folded_of(
    traces: &[ProcedureTrace],
) -> impl Iterator<Item = (&ProcedureTrace, &ProcedureTraceFold)> {
    distinct_by_key(traces.iter().filter(|t| t.folded.is_some()))
        .into_iter()
        .filter_map(|t| t.folded.as_ref().map(|f| (t, f)))
}

fn uses_of(traces: &[ProcedureTrace]) -> Vec<Use> {
    let mut uses: Vec<Use> = folded_of(traces)
        .flat_map(|(t, f)| uses_of_fold(t, f))
        .collect();
    uses.extend(whole_uses_of(traces));
    uses
}

/// The habits `traces` add up to. A use is one execution (a task run attempt) that finished, however many
/// receipts it left. An execution that only reported Running is not a use yet. Receipts with no named
/// operation cannot form a habit. Flags and deliberations are about a habit and are never uses.
pub fn form(traces: &[ProcedureTrace], settings: HabitSettings) -> Vec<FormedHabit> {
    let uses = uses_of(traces);
    let named: Vec<&ProcedureTrace> = traces.iter().filter(|t| t.operation.is_some()).collect();
    let by_op = |wanted: ProcedureTracePhase, rejected_only: bool| {
        let picked = distinct_by_key(named.iter().copied().filter(|t| {
            t.phase == wanted
                && (!rejected_only || t.verification == ProcedureTraceVerification::Rejected)
        }));
        group_by(picked, |t| t.operation.clone().expect("named"))
    };
    let flags_by_op = by_op(ProcedureTracePhase::Flag, false);
    let deliberations_by_op = by_op(ProcedureTracePhase::Deliberation, false);
    // A decline is a Verification receipt that turned something back: a reviewer rejecting a use, or the
    // keeper declining the habit's approval task (which has no execution of its own, so it is no use).
    let declines_by_op = by_op(ProcedureTracePhase::Verification, true);
    let find = |groups: &[(String, Vec<&ProcedureTrace>)], op: &str| -> Vec<ProcedureTrace> {
        groups
            .iter()
            .find(|(k, _)| k == op)
            .map(|(_, v)| v.iter().map(|t| (*t).clone()).collect())
            .unwrap_or_default()
    };

    let by_operation = group_by(uses, |u| u.operation.clone());
    let mut habits: Vec<FormedHabit> = by_operation
        .iter()
        .map(|(operation, group)| {
            let kind = group
                .iter()
                .min_by_key(|u| u.at)
                .expect("a group is not empty")
                .executor_kind
                .clone();
            habit_of(
                &kind,
                operation,
                group,
                settings,
                flags_of(&find(&flags_by_op, operation)),
                &find(&deliberations_by_op, operation),
                &find(&declines_by_op, operation),
                &by_operation,
            )
        })
        .collect();
    habits.sort_by(habit_order);
    habits
}

/// One finished execution of a named operation, for readers that look across a run (sequences), or the folded ones that
/// were one action.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Execution {
    pub workflow_id: String,
    pub operation: String,
    pub failed: bool,
    pub at_epoch_millis: i64,
    /// What followed the folded ones; none when this is one execution, which the ones after it follow.
    pub followed_by: Option<Vec<ProcedureFoldSteps>>,
}

pub fn executions(traces: &[ProcedureTrace]) -> Vec<Execution> {
    let folded = folded_of(traces).map(|(t, f)| Execution {
        workflow_id: t.workflow_id.clone(),
        operation: t.operation.clone().expect("a named receipt"),
        failed: t.outcome == ProcedureTraceOutcome::Failed
            || t.verification == ProcedureTraceVerification::Rejected,
        at_epoch_millis: t.recorded_at_epoch_millis,
        followed_by: Some(f.followed_by.clone()),
    });
    let whole = whole_uses_of(traces).into_iter().map(|u| Execution {
        workflow_id: u.workflow_id.clone(),
        operation: u.operation.clone(),
        failed: u.turned_back(),
        at_epoch_millis: u.at,
        followed_by: None,
    });
    folded.chain(whole).collect()
}

fn flags_of(receipts: &[ProcedureTrace]) -> HabitFlags {
    let flags: Vec<(i64, &ProcedureTraceFlag)> = receipts
        .iter()
        .filter_map(|t| t.flag.as_ref().map(|f| (t.recorded_at_epoch_millis, f)))
        .collect();
    let mut newest = flags.clone();
    newest.sort_by_key(|f| std::cmp::Reverse(f.0));
    HabitFlags {
        used: flags
            .iter()
            .filter(|f| f.1.source == ProcedureFlagSource::Used)
            .count(),
        handled: flags
            .iter()
            .filter(|f| f.1.source == ProcedureFlagSource::Handled)
            .count(),
        keeper: flags
            .iter()
            .filter(|f| f.1.source == ProcedureFlagSource::Keeper)
            .count(),
        newest: newest.into_iter().map(|f| f.1.clone()).collect(),
    }
}

#[allow(clippy::too_many_arguments)]
fn habit_of(
    executor_kind: &str,
    operation: &str,
    uses: &[Use],
    settings: HabitSettings,
    flags: HabitFlags,
    deliberations: &[ProcedureTrace],
    declines: &[ProcedureTrace],
    all_ops: &[(String, Vec<Use>)],
) -> FormedHabit {
    let mut decided: Vec<(i64, &ProcedureTraceDeliberation)> = deliberations
        .iter()
        .filter_map(|t| {
            t.deliberation
                .as_ref()
                .map(|d| (t.recorded_at_epoch_millis, d))
        })
        .collect();
    decided.sort_by_key(|d| d.0);
    let last_stands = decided
        .iter()
        .filter(|d| d.1.outcome == ProcedureDeliberationOutcome::Stands)
        .map(|d| d.0)
        .max();

    // A decline restarts the count: only approved uses after the newest decline count toward the threshold.
    let last_decline = declines
        .iter()
        .map(|t| t.recorded_at_epoch_millis)
        .chain(
            uses.iter()
                .filter(|u| u.verification == ProcedureTraceVerification::Rejected)
                .map(|u| u.at),
        )
        .max();
    let after_decline = |at: i64| last_decline.is_none_or(|d| at > d);
    let verified: Vec<&Use> = uses
        .iter()
        .filter(|u| u.verification == ProcedureTraceVerification::Verified)
        .collect();
    let verified_since = total(verified.iter().copied().filter(|u| after_decline(u.at)));

    let all = total(uses);
    let failed_uses = total(uses.iter().filter(|u| u.failed));
    let mut recent: Vec<&Use> = uses.iter().collect();
    recent.sort_by_key(|u| std::cmp::Reverse(u.at));
    // A folded receipt keeps the times of its newest `RECENT`, so none of these stands for more than one.
    recent.truncate(RECENT);

    let open: Vec<&Use> = uses.iter().filter(|u| after_decline(u.at)).collect();
    let before: Vec<&Use> = uses
        .iter()
        .filter(|u| last_decline.is_some_and(|d| u.at <= d))
        .collect();

    let mut environments: Vec<HabitEnvironment> =
        group_by(uses.iter().filter(|u| u.environment.is_some()), |u| {
            u.environment.clone()
        })
        .into_iter()
        .filter_map(|(name, g)| {
            Some(HabitEnvironment {
                name: name?,
                uses: total(g),
            })
        })
        .collect();
    environments.sort_by(|a, b| {
        b.uses
            .cmp(&a.uses)
            .then_with(|| cmp_utf16(&a.name, &b.name))
    });

    FormedHabit {
        executor_kind: executor_kind.to_string(),
        operation: operation.to_string(),
        uses: all,
        completed_uses: all - failed_uses,
        failed_uses,
        verified_uses: verified_since,
        rejected_uses: total(
            uses.iter()
                .filter(|u| u.verification == ProcedureTraceVerification::Rejected),
        ),
        slots: slots_of(uses),
        first_used_at_epoch_millis: uses.iter().map(|u| u.at).min().expect("a habit has a use"),
        last_used_at_epoch_millis: uses.iter().map(|u| u.at).max().expect("a habit has a use"),
        strength: if all >= settings.offer_at_uses {
            HabitStrength::Low
        } else {
            HabitStrength::Forming
        },
        recent_uses: recent.len(),
        recent_failed_uses: recent.iter().filter(|u| u.failed).count(),
        flags,
        verified_uses_before_decline: total(verified) - verified_since,
        last_decline_at_epoch_millis: last_decline,
        keeper_declines: declines
            .iter()
            .filter(|t| t.executor_kind == KEEPER_DECLINE_KIND)
            .count(),
        uses_since_decline: total(uses.iter().filter(|u| !u.failed && after_decline(u.at))),
        open_contrasts: contrasts_of(&open, last_stands),
        contrasts_before_decline: if last_decline.is_none() {
            Vec::new()
        } else {
            contrasts_of(&before, last_stands)
        },
        last_deliberation: decided.last().map(|d| d.1.clone()),
        habit_override: override_of(&decided, uses, all_ops),
        environments,
    }
}

/// The first element with the greatest key (Rust's `max_by_key` takes the last).
fn first_max_by_key<T, K: Ord>(
    items: impl IntoIterator<Item = T>,
    key: impl Fn(&T) -> K,
) -> Option<T> {
    let mut best: Option<(K, T)> = None;
    for item in items {
        let k = key(&item);
        if best.as_ref().is_none_or(|(bk, _)| k > *bk) {
            best = Some((k, item));
        }
    }
    best.map(|(_, t)| t)
}

/// The newest override, with the uses since it was written of the habit and of the alternative it names.
fn override_of(
    decided: &[(i64, &ProcedureTraceDeliberation)],
    habit_uses: &[Use],
    all_ops: &[(String, Vec<Use>)],
) -> Option<HabitOverride> {
    let (at, decision) = first_max_by_key(
        decided
            .iter()
            .filter(|d| d.1.outcome == ProcedureDeliberationOutcome::Overrides),
        |d| d.0,
    )
    .map(|d| (d.0, d.1))?;
    let since: Option<Vec<&Use>> = decision.alternative_operation.as_deref().map(|op| {
        all_ops
            .iter()
            .filter(|(k, _)| k == op)
            .flat_map(|(_, v)| v.iter().filter(|u| u.at > at))
            .collect()
    });
    Some(HabitOverride {
        author: decision.author.clone(),
        text: decision.text.clone(),
        alternative: decision
            .alternative
            .clone()
            .expect("an override has an alternative"),
        alternative_operation: decision.alternative_operation.clone(),
        at_epoch_millis: at,
        uses_since: total(habit_uses.iter().filter(|u| u.at > at)),
        alternative_uses: since.as_ref().map(|v| total(v.iter().copied())),
        alternative_completed_uses: since.map(|v| total(v.into_iter().filter(|u| !u.failed))),
    })
}

/// Where the same configured values have both completed and been turned back. A deliberation that let
/// the habit stand answers the contrast: it reopens only when something is turned back after it.
fn contrasts_of(uses: &[&Use], last_stands: Option<i64>) -> Vec<HabitContrast> {
    let mut out: Vec<HabitContrast> = group_by(uses.iter().copied(), |u| u.signature())
        .into_iter()
        .filter_map(|(signature, group)| {
            let good = total(group.iter().copied().filter(|u| !u.turned_back()));
            let bad = total(group.iter().copied().filter(|u| u.turned_back()));
            let new_bad = group
                .iter()
                .any(|u| u.turned_back() && last_stands.is_none_or(|s| u.at > s));
            (good > 0 && new_bad).then_some(HabitContrast {
                signature,
                completed: good,
                turned_back: bad,
            })
        })
        .collect();
    out.sort_by(|a, b| {
        (b.completed + b.turned_back)
            .cmp(&(a.completed + a.turned_back))
            .then_with(|| cmp_utf16(&a.signature, &b.signature))
    });
    out
}

fn slots_of(uses: &[Use]) -> Vec<HabitSlot> {
    let seen = uses
        .iter()
        .flat_map(|u| u.slots.iter().map(move |s| (s, u)));
    let mut slots: Vec<HabitSlot> = group_by(seen, |(s, _)| (s.name.clone(), s.kind))
        .into_iter()
        .map(|((name, kind), seen)| {
            let mut values: Vec<HabitSlotValue> = group_by(seen, |(s, _)| s.value.clone())
                .into_iter()
                .map(|(value, hits)| HabitSlotValue {
                    value,
                    count: total(hits.iter().map(|h| h.1)),
                    first_seen_at_epoch_millis: hits.iter().map(|h| h.1.at).min().expect("a hit"),
                    last_seen_at_epoch_millis: hits.iter().map(|h| h.1.at).max().expect("a hit"),
                })
                .collect();
            values.sort_by(|a, b| {
                b.count.cmp(&a.count).then(
                    b.last_seen_at_epoch_millis
                        .cmp(&a.last_seen_at_epoch_millis),
                )
            });
            HabitSlot { name, kind, values }
        })
        .collect();
    slots.sort_by(|a, b| cmp_utf16(&a.name, &b.name));
    slots
}

#[cfg(test)]
mod tests;
