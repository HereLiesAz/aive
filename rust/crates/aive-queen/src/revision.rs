//! The gate a proposed change to a swarm goes through, and where the negotiation for one stands after each round.
//!
//! Nothing here applies a revision. The app sends each step's policies with its executor already resolved through its
//! role, the graph validator's findings and the fingerprints of the two definitions. The line a finding is read as
//! stays with the app.

use std::collections::{HashMap, HashSet};

use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::{read, unknown, write};

/// Why a revision of another version is turned back.
const STALE: &str = "The revision was written against a different version of the workflow.";

/// Why a negotiation failed when the first answer was that there is none.
const NO_PROPOSAL: &str = "No proposal was made.";

/// Why a negotiation failed when asking for a proposal did.
const PROPOSER_FAILED: &str = "The proposer failed.";

pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "check" => write(&check(&read(json)?)),
        "negotiation" => write(&negotiation(&read(json)?)),
        _ => Err(unknown(op)),
    }
}

/// A proposed revision and the base it is checked against.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Proposed {
    /// The fingerprint of the base.
    base_hash: String,
    /// The fingerprint of the definition the revision says it was written against.
    written_against: String,
    /// What the graph validator found wrong with the proposed definition, as it is read.
    errors: Vec<String>,
    base: Vec<Step>,
    proposed: Vec<Step>,
}

/// One step of a definition, as far as the gate reads it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Step {
    id: String,
    #[serde(default)]
    depends_on: Vec<String>,
    /// When the step runs, compared as it is written; null is the default, after its dependencies.
    #[serde(default)]
    condition: Value,
    /// Its output is withheld from every consumer.
    #[serde(default)]
    hold_output: bool,
    /// Its work may be placed on another device.
    #[serde(default)]
    placed: bool,
    approval_policy: Approval,
    verification_policy: Verification,
    /// The executor that does the work, resolved through the step's role and out of any placement; none when it cannot
    /// be resolved.
    executor: Option<Value>,
    retry_policy: Retry,
    escalation_policy: Escalation,
    optional: bool,
    contract: Option<Contract>,
}

/// A step's approval.
#[derive(Deserialize, PartialEq)]
#[serde(tag = "type")]
enum Approval {
    #[serde(rename = "com.hereliesaz.geministrator.domain.ApprovalPolicy.None")]
    None,
    #[serde(rename = "com.hereliesaz.geministrator.domain.ApprovalPolicy.RoleApproval")]
    Role {
        #[serde(default)]
        authority: Value,
    },
    #[serde(rename = "com.hereliesaz.geministrator.domain.ApprovalPolicy.HumanApproval")]
    Human,
}

impl Approval {
    fn strength(&self) -> u8 {
        match self {
            Self::None => 0,
            Self::Role { .. } => 1,
            Self::Human => 2,
        }
    }

    /// True when `new` asks less than this, or asks it of another authority.
    fn lost_in(&self, new: &Self) -> bool {
        new.strength() < self.strength() || (new.strength() == self.strength() && new != self)
    }
}

/// A step's verification; anything but none is a gate.
#[derive(Deserialize, PartialEq)]
#[serde(tag = "type")]
enum Verification {
    #[serde(rename = "com.hereliesaz.geministrator.domain.VerificationPolicy.None")]
    None,
    #[serde(rename = "com.hereliesaz.geministrator.domain.VerificationPolicy.Required")]
    Required {
        #[serde(default, rename = "verifierRoleId")]
        verifier_role_id: Value,
        #[serde(default)]
        criteria: Vec<String>,
    },
    #[serde(rename = "com.hereliesaz.geministrator.domain.VerificationPolicy.Deterministic")]
    Deterministic {
        #[serde(default, rename = "validatorId")]
        validator_id: String,
    },
}

impl Verification {
    /// True when `new` still checks everything this does: the same checker, with no criterion missing.
    fn kept_by(&self, new: &Self) -> bool {
        match (self, new) {
            (Self::None, _) => true,
            (
                Self::Required {
                    verifier_role_id: had_role,
                    criteria: had,
                },
                Self::Required {
                    verifier_role_id,
                    criteria,
                },
            ) => had_role == verifier_role_id && had.iter().all(|c| criteria.contains(c)),
            _ => self == new,
        }
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Retry {
    max_attempts: i64,
    retry_on: Vec<String>,
}

/// What happens when a step's retries are spent.
#[derive(Deserialize, PartialEq)]
#[serde(tag = "type")]
enum Escalation {
    #[serde(rename = "com.hereliesaz.geministrator.domain.EscalationPolicy.FailWorkflow")]
    FailWorkflow,
    #[serde(rename = "com.hereliesaz.geministrator.domain.EscalationPolicy.Reassign")]
    Reassign {
        #[serde(rename = "roleId")]
        role_id: Value,
    },
    #[serde(rename = "com.hereliesaz.geministrator.domain.EscalationPolicy.RequireHumanDecision")]
    RequireHumanDecision,
}

impl Escalation {
    fn strength(&self) -> u8 {
        match self {
            Self::FailWorkflow => 0,
            Self::Reassign { .. } => 1,
            Self::RequireHumanDecision => 2,
        }
    }
}

/// What the gate reads of a step's contract.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Contract {
    allowed_tools: Vec<String>,
    effects: Vec<String>,
    token_allowance: Option<i64>,
    starting_point: bool,
}

/// What kind of reason a revision is not a plain accept.
#[derive(Serialize, Clone, Copy, PartialEq, Debug)]
#[serde(rename_all = "camelCase")]
enum Kind {
    /// A gate the base had is gone or weaker.
    GateRemoved,
    /// A retry or escalation policy is weaker than the base's.
    RecoveryWeakened,
    /// The revision can do something the base could not.
    CapabilityAdded,
}

/// One reason, of one step.
#[derive(Serialize, PartialEq, Debug)]
struct Finding {
    kind: Kind,
    task: String,
    what: String,
}

impl Finding {
    fn new(kind: Kind, task: &str, what: impl Into<String>) -> Self {
        Self {
            kind,
            task: task.to_owned(),
            what: what.into(),
        }
    }
}

#[derive(Serialize, Clone, Copy, PartialEq, Debug)]
#[serde(rename_all = "camelCase")]
enum Verdict {
    Accept,
    NeedsKeeper,
    Reject,
}

/// What the gate made of a proposal. A rejection says why in `reasons`, or in the gates its `findings` name.
#[derive(Serialize, Debug)]
struct Ruling {
    verdict: Verdict,
    reasons: Vec<String>,
    findings: Vec<Finding>,
}

fn refused(reasons: Vec<String>) -> Ruling {
    Ruling {
        verdict: Verdict::Reject,
        reasons,
        findings: Vec::new(),
    }
}

/// Reject when the base is stale, the graph validator finds errors, or an approval, verification or approval-step gate
/// was removed or weakened. The keeper's call when the revision adds a tool, an effect, a non-creature executor or more
/// token allowance than the base had, or weakens recovery. Otherwise accept.
fn check(ask: &Proposed) -> Ruling {
    if ask.written_against != ask.base_hash {
        return refused(vec![STALE.to_owned()]);
    }
    if !ask.errors.is_empty() {
        return refused(ask.errors.clone());
    }
    let after: HashMap<&str, &Step> = ask.proposed.iter().map(|s| (s.id.as_str(), s)).collect();
    let had_steps: HashMap<&str, &Step> = ask.base.iter().map(|s| (s.id.as_str(), s)).collect();
    let mut removed = Vec::new();
    let mut added = Vec::new();
    for old in &ask.base {
        let Some(&new) = after.get(old.id.as_str()) else {
            removed.extend(gates(old).map(|gate| {
                Finding::new(Kind::GateRemoved, &old.id, format!("{gate} (step removed)"))
            }));
            continue;
        };
        let mut lost = |gate: &str| removed.push(Finding::new(Kind::GateRemoved, &old.id, gate));
        if old.approval_policy.lost_in(&new.approval_policy) {
            lost("approval");
        }
        if !old.verification_policy.kept_by(&new.verification_policy) {
            lost("verification");
        }
        if is_human(old) && !is_human(new) {
            lost("approval step");
        }
        if old.hold_output && !new.hold_output {
            lost("output hold");
        }
        let still = approvals_waited_for(new, &after);
        let mut had: Vec<&str> = approvals_waited_for(old, &had_steps).into_iter().collect();
        had.sort_unstable();
        for approval in had.into_iter().filter(|a| !still.contains(a)) {
            lost(&format!("wait for the approval '{approval}'"));
        }
        capability_growth(Some(old), new, &mut added);
        let mut weaker =
            |what: &str| added.push(Finding::new(Kind::RecoveryWeakened, &old.id, what));
        if new.retry_policy.max_attempts < old.retry_policy.max_attempts
            || !old
                .retry_policy
                .retry_on
                .iter()
                .all(|reason| new.retry_policy.retry_on.contains(reason))
        {
            weaker("retry policy");
        }
        if old.escalation_policy != new.escalation_policy
            && (new.escalation_policy.strength() < old.escalation_policy.strength()
                || matches!(new.escalation_policy, Escalation::Reassign { .. }))
        {
            weaker("escalation policy");
        }
        if !old.optional && new.optional {
            weaker("failure handling (the step becomes optional)");
        }
    }
    let before: HashSet<&str> = ask.base.iter().map(|s| s.id.as_str()).collect();
    for step in &ask.proposed {
        if !before.contains(step.id.as_str()) {
            capability_growth(None, step, &mut added);
        }
    }
    let (verdict, findings) = if !removed.is_empty() {
        (Verdict::Reject, removed)
    } else if !added.is_empty() {
        (Verdict::NeedsKeeper, added)
    } else {
        (Verdict::Accept, added)
    };
    Ruling {
        verdict,
        reasons: Vec::new(),
        findings,
    }
}

/// The last part of the executor's type name.
fn executor_kind(executor: &Value) -> &str {
    executor
        .get("type")
        .and_then(Value::as_str)
        .and_then(|name| name.rsplit('.').next())
        .unwrap_or_default()
}

fn is_human(step: &Step) -> bool {
    step.executor
        .as_ref()
        .is_some_and(|e| executor_kind(e) == "HumanApproval")
}

/// True when the step always runs once what it depends on has.
fn unconditional(step: &Step) -> bool {
    step.condition.is_null()
        || step
            .condition
            .get("type")
            .and_then(Value::as_str)
            .is_some_and(|name| name.ends_with(".Always"))
}

/// True for a step no one can get past without a person: an approval step, or one a person approves, that is neither
/// optional nor conditional.
fn holds_for_a_person(step: &Step) -> bool {
    (is_human(step) || step.approval_policy == Approval::Human)
        && !step.optional
        && unconditional(step)
}

/// The approvals `step` cannot run without, through its dependencies. A conditional step waits for none: it runs when
/// its condition is met, whatever became of what it depends on.
fn approvals_waited_for<'a>(step: &'a Step, steps: &HashMap<&str, &'a Step>) -> HashSet<&'a str> {
    let mut approvals = HashSet::new();
    let mut seen = HashSet::new();
    let mut open = vec![step];
    while let Some(next) = open.pop() {
        if !unconditional(next) {
            continue;
        }
        for id in &next.depends_on {
            let Some(&dependency) = steps.get(id.as_str()) else {
                continue;
            };
            if holds_for_a_person(dependency) {
                approvals.insert(dependency.id.as_str());
            }
            if seen.insert(dependency.id.as_str()) {
                open.push(dependency);
            }
        }
    }
    approvals
}

/// The gates a step has, in the order they are named when it is removed.
fn gates(step: &Step) -> impl Iterator<Item = &'static str> {
    [
        (step.approval_policy != Approval::None, "approval"),
        (
            step.verification_policy != Verification::None,
            "verification",
        ),
        (is_human(step), "approval step"),
        (step.hold_output, "output hold"),
    ]
    .into_iter()
    .filter_map(|(has, gate)| has.then_some(gate))
}

/// True when the step keeps only the tools its contract names; no contract, or a starting-point contract, keeps the
/// whole toolbox.
fn tools_restricted(step: &Step) -> bool {
    step.contract.as_ref().is_some_and(|c| !c.starting_point)
}

/// What `new` can do that `old` could not; `old` is none for a step the revision adds.
fn capability_growth(old: Option<&Step>, new: &Step, found: &mut Vec<Finding>) {
    let mut gains = |what: String| found.push(Finding::new(Kind::CapabilityAdded, &new.id, what));
    if old.is_some_and(tools_restricted) && !tools_restricted(new) {
        gains("the run's whole toolbox (its tool restriction is gone)".to_owned());
    }
    let old_contract = old.and_then(|s| s.contract.as_ref());
    let new_contract = new.contract.as_ref();

    let mut tools: HashSet<&str> = old_contract
        .iter()
        .flat_map(|c| &c.allowed_tools)
        .map(String::as_str)
        .collect();
    for tool in new_contract.iter().flat_map(|c| &c.allowed_tools) {
        if tools.insert(tool) {
            gains(format!("the tool '{tool}'"));
        }
    }
    let mut effects: HashSet<&str> = old_contract
        .iter()
        .flat_map(|c| &c.effects)
        .map(String::as_str)
        .chain(["None"])
        .collect();
    for effect in new_contract.iter().flat_map(|c| &c.effects) {
        if effects.insert(effect) {
            gains(format!("the effect {effect}"));
        }
    }

    match &new.executor {
        None => gains("an executor that cannot be resolved (its role is unknown)".to_owned()),
        Some(executor) => {
            let kind = executor_kind(executor);
            if kind != "RoleAgent"
                && kind != "HumanApproval"
                && old.and_then(|s| s.executor.as_ref()) != Some(executor)
            {
                gains(format!("a new executor ({kind})"));
            }
        }
    }

    if new.placed && !old.is_some_and(|s| s.placed) {
        gains("a placement on another device".to_owned());
    }
    if old
        .is_some_and(|s| s.condition != new.condition && !(unconditional(s) && unconditional(new)))
    {
        gains("a different run condition".to_owned());
    }

    let old_allowance = old_contract.and_then(|c| c.token_allowance);
    let grew = match new_contract.and_then(|c| c.token_allowance) {
        None => old_allowance.is_some(),
        Some(allowance) => old.is_none() || old_allowance.is_some_and(|had| allowance > had),
    };
    if grew {
        gains("a larger token allowance".to_owned());
    }
}

/// What a round of the negotiation brought.
#[derive(Deserialize, Clone, Copy)]
#[serde(rename_all = "camelCase")]
enum Heard {
    /// A proposal the gate accepted.
    Accept,
    /// A proposal the gate holds for the keeper.
    NeedsKeeper,
    /// A proposal the gate rejected.
    Reject,
    /// The proposer had none.
    GaveUp,
    /// Asking the proposer failed.
    Failed,
}

/// A round, counted from 1, and the most there may be.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Turn {
    round: i64,
    max_rounds: i64,
    heard: Heard,
}

#[derive(Serialize, Clone, Copy, PartialEq, Debug)]
#[serde(rename_all = "camelCase")]
enum End {
    Accepted,
    NeedsKeeper,
    Failed,
    /// Not over: the gate's reasons go back to the proposer.
    Again,
}

/// Where the negotiation stands after a round.
#[derive(Serialize, PartialEq, Debug)]
struct Standing {
    end: End,
    /// The rounds that brought a proposal or a failure.
    rounds: i64,
    /// Why it failed, when it is not the gate's last reasons.
    reason: Option<&'static str>,
}

/// A rejection is answered up to the bound, which is at least one round; widening authority ends the negotiation at
/// once, since it is not something negotiation may settle.
fn negotiation(turn: &Turn) -> Standing {
    let bound = turn.max_rounds.max(1);
    let (end, rounds, reason) = match turn.heard {
        Heard::Accept => (End::Accepted, turn.round, None),
        Heard::NeedsKeeper => (End::NeedsKeeper, turn.round, None),
        Heard::Reject if turn.round < bound => (End::Again, turn.round, None),
        Heard::Reject => (End::Failed, bound, None),
        Heard::GaveUp => (
            End::Failed,
            turn.round - 1,
            (turn.round == 1).then_some(NO_PROPOSAL),
        ),
        Heard::Failed => (End::Failed, turn.round, Some(PROPOSER_FAILED)),
    };
    Standing {
        end,
        rounds,
        reason,
    }
}

#[cfg(test)]
mod tests {
    use serde_json::json;

    use super::*;

    const DOMAIN: &str = "com.hereliesaz.geministrator.domain";

    fn tagged(kind: &str) -> Value {
        json!({ "type": format!("{DOMAIN}.{kind}") })
    }

    fn agent() -> Value {
        json!({ "type": format!("{DOMAIN}.TaskExecutor.RoleAgent"), "roleId": { "value": "engineer" } })
    }

    fn step(id: &str) -> Value {
        json!({
            "id": id,
            "approvalPolicy": tagged("ApprovalPolicy.None"),
            "verificationPolicy": tagged("VerificationPolicy.None"),
            "executor": agent(),
            "retryPolicy": { "maxAttempts": 2, "retryOn": ["ProviderFailure", "PlanRejected"] },
            "escalationPolicy": tagged("EscalationPolicy.FailWorkflow"),
            "optional": false,
            "contract": null,
        })
    }

    fn with(mut step: Value, field: &str, value: Value) -> Value {
        step[field] = value;
        step
    }

    fn contract(tools: &[&str], allowance: Option<i64>) -> Value {
        json!({ "allowedTools": tools, "effects": [], "tokenAllowance": allowance, "startingPoint": false })
    }

    fn gated() -> Value {
        with(
            with(
                step("a"),
                "approvalPolicy",
                tagged("ApprovalPolicy.HumanApproval"),
            ),
            "verificationPolicy",
            tagged("VerificationPolicy.Required"),
        )
    }

    fn ruled(base: &[Value], proposed: &[Value], written_against: &str, errors: &[&str]) -> Ruling {
        let ask = json!({
            "baseHash": "h",
            "writtenAgainst": written_against,
            "errors": errors,
            "base": base,
            "proposed": proposed,
        });
        check(&serde_json::from_value(ask).expect("the test's call is well formed"))
    }

    fn ruling(base: &[Value], proposed: &[Value]) -> Ruling {
        ruled(base, proposed, "h", &[])
    }

    fn verdict(base: &[Value], proposed: &[Value]) -> Verdict {
        ruling(base, proposed).verdict
    }

    fn waiting(id: &str, on: &[&str]) -> Value {
        with(step(id), "dependsOn", json!(on))
    }

    fn approval(id: &str) -> Value {
        with(step(id), "executor", tagged("TaskExecutor.HumanApproval"))
    }

    fn lost(base: &[Value], proposed: &[Value]) -> Vec<String> {
        let found = ruling(base, proposed);
        assert_eq!(found.verdict, Verdict::Reject);
        found.findings.into_iter().map(|f| f.what).collect()
    }

    #[test]
    fn dropping_the_wait_for_an_approval_is_rejected() {
        let base = [
            approval("ok"),
            waiting("work", &["ok"]),
            waiting("send", &["work"]),
        ];
        let cut = [
            approval("ok"),
            waiting("work", &["ok"]),
            waiting("send", &[]),
        ];
        assert_eq!(lost(&base, &cut), ["wait for the approval 'ok'"]);
        let around = [
            approval("ok"),
            waiting("work", &["ok"]),
            waiting("send", &["ok"]),
        ];
        assert_eq!(verdict(&base, &around), Verdict::Accept);
        let any_outcome = with(
            waiting("work", &["ok"]),
            "condition",
            json!({ "type": format!("{DOMAIN}.TaskCondition.OnAnyOutcome"), "ofTask": { "value": "ok" } }),
        );
        let ran_anyway = [approval("ok"), any_outcome, waiting("send", &["work"])];
        assert_eq!(
            lost(&base, &ran_anyway),
            ["wait for the approval 'ok'", "wait for the approval 'ok'"]
        );
        let skippable = with(approval("ok"), "optional", json!(true));
        let skipped = [
            skippable,
            waiting("work", &["ok"]),
            waiting("send", &["work"]),
        ];
        assert_eq!(lost(&base, &skipped).len(), 2);
    }

    #[test]
    fn releasing_a_hold_or_changing_who_checks_is_rejected() {
        let held = [with(step("a"), "holdOutput", json!(true))];
        assert_eq!(lost(&held, &[step("a")]), ["output hold"]);
        let checked = |role: &str, criteria: &[&str]| {
            let policy = json!({
                "type": format!("{DOMAIN}.VerificationPolicy.Required"),
                "verifierRoleId": { "value": role },
                "criteria": criteria,
            });
            [with(step("a"), "verificationPolicy", policy)]
        };
        let base = checked("auditor", &["builds"]);
        assert_eq!(
            lost(&base, &checked("intern", &["builds"])),
            ["verification"]
        );
        assert_eq!(lost(&base, &checked("auditor", &[])), ["verification"]);
        assert_eq!(
            verdict(&base, &checked("auditor", &["builds", "passes"])),
            Verdict::Accept
        );
        let validator = |id: &str| {
            let policy = json!({ "type": format!("{DOMAIN}.VerificationPolicy.Deterministic"), "validatorId": id });
            [with(step("a"), "verificationPolicy", policy)]
        };
        assert_eq!(
            lost(&validator("strict"), &validator("lax")),
            ["verification"]
        );
        let by = |authority: &str| {
            let policy = json!({ "type": format!("{DOMAIN}.ApprovalPolicy.RoleApproval"), "authority": authority });
            [with(step("a"), "approvalPolicy", policy)]
        };
        assert_eq!(lost(&by("Verify"), &by("Plan")), ["approval"]);
    }

    #[test]
    fn a_new_condition_or_placement_goes_to_the_keeper() {
        let base = [step("a"), step("b")];
        let on_failure = json!({ "type": format!("{DOMAIN}.TaskCondition.OnFailure"), "ofTask": { "value": "a" } });
        let conditional = with(step("b"), "condition", on_failure);
        assert_eq!(
            verdict(&base, &[step("a"), conditional]),
            Verdict::NeedsKeeper
        );
        let placed = with(step("b"), "placed", json!(true));
        assert_eq!(
            verdict(&base, &[step("a"), placed.clone()]),
            Verdict::NeedsKeeper
        );
        assert_eq!(
            verdict(std::slice::from_ref(&placed), std::slice::from_ref(&placed)),
            Verdict::Accept
        );
        let always = with(step("b"), "condition", tagged("TaskCondition.Always"));
        assert_eq!(verdict(&base, &[step("a"), always]), Verdict::Accept);
    }

    #[test]
    fn an_unchanged_revision_is_accepted() {
        let base = [gated(), step("b")];
        assert_eq!(verdict(&base, &base), Verdict::Accept);
    }

    #[test]
    fn a_stale_base_or_a_refused_graph_is_rejected() {
        let base = [step("a")];
        let stale = ruled(&base, &base, "nope", &["broken"]);
        assert_eq!(stale.reasons, [STALE]);
        let broken = ruled(&base, &base, "h", &["broken"]);
        assert_eq!(
            (broken.verdict, broken.reasons),
            (Verdict::Reject, vec!["broken".to_owned()])
        );
    }

    #[test]
    fn dropping_approval_or_verification_or_the_step_is_rejected() {
        let base = [gated(), step("b")];
        let no_approval = with(gated(), "approvalPolicy", tagged("ApprovalPolicy.None"));
        assert_eq!(verdict(&base, &[no_approval, step("b")]), Verdict::Reject);
        let by_role = with(
            gated(),
            "approvalPolicy",
            tagged("ApprovalPolicy.RoleApproval"),
        );
        assert_eq!(verdict(&base, &[by_role, step("b")]), Verdict::Reject);
        let no_check = with(
            gated(),
            "verificationPolicy",
            tagged("VerificationPolicy.None"),
        );
        assert_eq!(verdict(&base, &[no_check, step("b")]), Verdict::Reject);
        let removed = ruling(&base, &[step("b")]);
        let what: Vec<&str> = removed.findings.iter().map(|f| f.what.as_str()).collect();
        assert_eq!(removed.verdict, Verdict::Reject);
        assert_eq!(
            what,
            ["approval (step removed)", "verification (step removed)"]
        );
    }

    #[test]
    fn deterministic_verification_is_a_gate() {
        let base = [with(
            step("a"),
            "verificationPolicy",
            tagged("VerificationPolicy.Deterministic"),
        )];
        assert_eq!(verdict(&base, &[step("a")]), Verdict::Reject);
        assert_eq!(verdict(&base, &[step("b")]), Verdict::Reject);
    }

    #[test]
    fn an_approval_step_stays_one() {
        let human = tagged("TaskExecutor.HumanApproval");
        let base = [with(step("a"), "executor", human)];
        assert_eq!(verdict(&base, &[step("a")]), Verdict::Reject);
        assert_eq!(
            verdict(&base, &[with(step("a"), "executor", Value::Null)]),
            Verdict::Reject
        );
    }

    #[test]
    fn an_added_tool_effect_or_executor_goes_to_the_keeper() {
        let base = [step("a")];
        let mut tools = contract(&["web", "web"], None);
        tools["effects"] = json!(["None", "LeavesDevice"]);
        tools["startingPoint"] = json!(true);
        let script = json!({ "type": format!("{DOMAIN}.TaskExecutor.Script"), "source": "1" });
        let new = with(with(step("a"), "contract", tools), "executor", script);
        let found = ruling(&base, std::slice::from_ref(&new));
        let what: Vec<&str> = found.findings.iter().map(|f| f.what.as_str()).collect();
        assert_eq!(found.verdict, Verdict::NeedsKeeper);
        assert_eq!(
            what,
            [
                "the tool 'web'",
                "the effect LeavesDevice",
                "a new executor (Script)"
            ]
        );
        assert_eq!(
            verdict(std::slice::from_ref(&new), std::slice::from_ref(&new)),
            Verdict::Accept
        );
    }

    #[test]
    fn more_spend_goes_to_the_keeper_and_less_does_not() {
        let spend = |allowance| with(step("a"), "contract", contract(&[], allowance));
        let base = [spend(Some(100))];
        assert_eq!(verdict(&base, &[spend(Some(500))]), Verdict::NeedsKeeper);
        assert_eq!(verdict(&base, &[spend(None)]), Verdict::NeedsKeeper);
        assert_eq!(verdict(&base, &[spend(Some(50))]), Verdict::Accept);
        assert_eq!(verdict(&[spend(None)], &[spend(Some(5))]), Verdict::Accept);
        let added = with(step("b"), "contract", contract(&[], Some(5)));
        assert_eq!(
            verdict(&base, &[spend(Some(100)), added]),
            Verdict::NeedsKeeper
        );
    }

    #[test]
    fn weaker_retry_escalation_or_an_optional_step_goes_to_the_keeper() {
        let base = [step("a")];
        let fewer = with(
            step("a"),
            "retryPolicy",
            json!({ "maxAttempts": 1, "retryOn": ["ProviderFailure", "PlanRejected"] }),
        );
        assert_eq!(verdict(&base, &[fewer]), Verdict::NeedsKeeper);
        let narrower = with(
            step("a"),
            "retryPolicy",
            json!({ "maxAttempts": 2, "retryOn": ["ProviderFailure"] }),
        );
        assert_eq!(verdict(&base, &[narrower]), Verdict::NeedsKeeper);
        let human = with(
            step("a"),
            "escalationPolicy",
            tagged("EscalationPolicy.RequireHumanDecision"),
        );
        assert_eq!(
            verdict(&base, std::slice::from_ref(&human)),
            Verdict::Accept
        );
        assert_eq!(verdict(&[human], &base), Verdict::NeedsKeeper);
        let reassign = |role: &str| {
            let policy = json!({ "type": format!("{DOMAIN}.EscalationPolicy.Reassign"), "roleId": { "value": role } });
            with(step("a"), "escalationPolicy", policy)
        };
        assert_eq!(verdict(&base, &[reassign("x")]), Verdict::NeedsKeeper);
        assert_eq!(
            verdict(&[reassign("x")], &[reassign("y")]),
            Verdict::NeedsKeeper
        );
        assert_eq!(verdict(&[reassign("x")], &[reassign("x")]), Verdict::Accept);
        let optional = with(step("a"), "optional", json!(true));
        assert_eq!(verdict(&base, &[optional]), Verdict::NeedsKeeper);
    }

    #[test]
    fn an_unresolved_executor_goes_to_the_keeper() {
        let unknown_role = with(step("b"), "executor", Value::Null);
        assert_eq!(verdict(&[step("b")], &[unknown_role]), Verdict::NeedsKeeper);
    }

    #[test]
    fn losing_a_tool_restriction_goes_to_the_keeper() {
        let base = [with(step("a"), "contract", contract(&["web"], None))];
        assert_eq!(verdict(&base, &[step("a")]), Verdict::NeedsKeeper);
        let mut open = contract(&["web"], None);
        open["startingPoint"] = json!(true);
        assert_eq!(
            verdict(&base, &[with(step("a"), "contract", open)]),
            Verdict::NeedsKeeper
        );
    }

    fn after(round: i64, max_rounds: i64, heard: Heard) -> (End, i64, Option<&'static str>) {
        let standing = negotiation(&Turn {
            round,
            max_rounds,
            heard,
        });
        (standing.end, standing.rounds, standing.reason)
    }

    #[test]
    fn a_rejection_is_answered_up_to_the_bound() {
        assert_eq!(after(1, 2, Heard::Reject), (End::Again, 1, None));
        assert_eq!(after(2, 2, Heard::Reject), (End::Failed, 2, None));
        assert_eq!(after(1, 0, Heard::Reject), (End::Failed, 1, None));
    }

    #[test]
    fn an_accepted_or_widening_proposal_ends_it() {
        assert_eq!(after(2, 3, Heard::Accept), (End::Accepted, 2, None));
        assert_eq!(after(1, 3, Heard::NeedsKeeper), (End::NeedsKeeper, 1, None));
    }

    #[test]
    fn giving_up_or_failing_ends_it() {
        assert_eq!(
            after(1, 3, Heard::GaveUp),
            (End::Failed, 0, Some(NO_PROPOSAL))
        );
        assert_eq!(after(3, 3, Heard::GaveUp), (End::Failed, 2, None));
        assert_eq!(
            after(1, 3, Heard::Failed),
            (End::Failed, 1, Some(PROPOSER_FAILED))
        );
    }

    #[test]
    fn a_call_crosses_as_json() {
        assert_eq!(
            call(
                "negotiation",
                r#"{"round":1,"maxRounds":3,"heard":"gaveUp"}"#
            ),
            Ok(r#"{"end":"failed","rounds":0,"reason":"No proposal was made."}"#.to_owned())
        );
        assert!(call("nothing", "null").is_err());
    }
}
