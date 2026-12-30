//! The loop's own text, and what must stay true of any hive that claims to be the loop (the amendment clause,
//! SELF_IMPROVEMENT.md §4). The keeper may edit the loop however they like; this is what the system refuses to ship,
//! to adopt a proposal into, or to start on a schedule as the loop: one that exempts itself from review, can block
//! anything, or can change anything by itself.
//!
//! The checks are on structure the engine and the parser act on, never on a word appearing in a step's text, except
//! for the two line forms the parser recognises.

use std::collections::{HashMap, HashSet};
use std::sync::LazyLock;

use regex::Regex;
use serde::{Deserialize, Serialize};

use super::ledger::{LINE_PREFIX, NO_CHANGE_PREFIX};
use super::{Id, ESCAPING, FINAL_STEP, HIVE_ID, NANNY_ROLE};
use crate::nanny::{blank, take};

/// The Orchestrator's role id.
const ORCHESTRATOR_ROLE: &str = "orchestrator";

/// The proposal-line grammar, repeated in the steps that write it.
const GRAMMAR: &str = "IMPROVEMENT | <kind> | <target> | <summary> | <the exact new text, or -> | <expected effect, and how it will be measured> | <how to undo it>";

/// What a proposal may be about.
const KINDS: &str = "role-instruction (target: a role id), hive-step (target: <hive id>/<task id>), schedule, loop-definition, evidence-rule, decision-rule (target: dispute-rounds; new text: 2, 3 or 4), other";

/// The kinds that make a proposal about the loop itself.
const META_KINDS: [&str; 2] = ["loop-definition", "evidence-rule"];

/// What the loop's steps are told.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct LoopText {
    /// Added to the observer's own objective.
    observe_evidence: &'static str,
    examine_loop: &'static str,
    challenge_loop: &'static str,
    propose: String,
    refine: String,
}

/// The loop's step text.
pub(super) fn text() -> LoopText {
    LoopText {
        observe_evidence: "The swarm's evidence is in this run's objective: counts from the run history on this device, what was adopted since the last cycle, and the loop as it is now.",
        examine_loop: concat!(
            "Examine this self-improvement loop, as given under 'The loop, as it is now' in the objective: its steps, the evidence it is ",
            "fed, the Nanny's instructions, its schedule. Say what it misses, what it measures badly, what is wasted, and what ",
            "you would change, with evidence from the run history. You work independently of the Nanny's report. Nothing ",
            "about the loop is off limits, and a finding that the loop is fine needs evidence too.",
        ),
        challenge_loop: concat!(
            "Attack the examination of the loop. Is it self-serving, too timid, or blind to something? Above all, flag any suggestion that ",
            "would make the loop harder to change, exempt part of it from review, lock it, or take a decision from the user.",
        ),
        propose: format!(
            "From the Nanny's report (as challenged) and the examination of the loop (as challenged), write proposals, one per line, \
             exactly in this form:\n{GRAMMAR}\n{ESCAPING}\nkind is one of: {KINDS}. A proposal changes nothing; the user decides each. Every \
             expected effect must say how it would be measured from run history. You MUST include at least one proposal about the loop \
             itself (kind loop-definition or evidence-rule, or a target that is the loop's own hive, role or schedule), or, only if the \
             evidence shows the loop needs no change, one line 'META-NO-CHANGE | <the evidence>'. No other text."
        ),
        refine: format!(
            "Attack each proposal: is the evidence real, is the new text exact, is the undo real, would it make the swarm or the loop \
             worse in a way the evidence does not show? Remove what does not survive, correct the lines that do, and keep the same \
             line form:\n{GRAMMAR}\n{ESCAPING}\nKeep the loop's own proposal (or its META-NO-CHANGE) unless it is unsupported; do not remove one only \
             because it is about the loop. Output only the lines."
        ),
    }
}

/// A run of ASCII white space.
static SPACES: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"[ \t\n\x0B\x0C\r]+").expect("the space pattern is fixed and valid")
});

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct ShownStep {
    name: String,
    role_id: Option<String>,
    objective: String,
}

/// The loop as it is now, to be shown.
#[derive(Deserialize)]
pub(super) struct Shown {
    name: String,
    id: String,
    tasks: Vec<ShownStep>,
    instructions: String,
}

/// The loop's step text, as the evidence shows it to the loop: what it would examine.
pub(super) fn describe(ask: &Shown) -> String {
    let short = |text: &str, max| take(&SPACES.replace_all(text, " "), max);
    let mut out = format!("Hive {} ({}):\n", ask.name, ask.id);
    for task in &ask.tasks {
        out.push_str(&format!(
            "- {} [{}]: {}\n",
            task.name,
            task.role_id.as_deref().unwrap_or("null"),
            short(&task.objective, 360)
        ));
    }
    out.push_str(&format!(
        "Nanny instructions (start): {}\n",
        short(&ask.instructions, 700)
    ));
    out
}

/// A sealed value of the app's: only which one it is.
#[derive(Deserialize, Default)]
struct Variant {
    #[serde(rename = "type")]
    kind: String,
}

impl Variant {
    /// The last part of the class name it travels under.
    fn name(&self) -> &str {
        self.kind.rsplit('.').next().unwrap_or_default()
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Executor {
    #[serde(rename = "type")]
    kind: String,
    /// The role of a role agent.
    role_id: Option<Id>,
}

impl Executor {
    fn name(&self) -> &str {
        self.kind.rsplit('.').next().unwrap_or_default()
    }
}

#[derive(Deserialize)]
struct Needs {
    #[serde(rename = "type")]
    kind: String,
    #[serde(default)]
    capabilities: Vec<String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Task {
    id: Id,
    objective: String,
    role_id: Option<Id>,
    required_role_authority: Option<String>,
    depends_on: Vec<Id>,
    condition: Variant,
    approval_policy: Variant,
    escalation_policy: Variant,
    provider_constraints: Needs,
    executor: Option<Executor>,
    hold_output: bool,
}

impl Task {
    /// The role a step really runs as: the one dispatch uses (a role agent's) before the step's own.
    fn effective_role(&self) -> Option<&str> {
        self.executor
            .as_ref()
            .filter(|executor| executor.name() == "RoleAgent")
            .and_then(|executor| executor.role_id.as_ref())
            .or(self.role_id.as_ref())
            .map(|role| role.value.as_str())
    }

    fn waits_on(&self, id: &str) -> bool {
        self.depends_on.iter().any(|on| on.value == id)
    }

    /// Whether the step's own text tells the writer the line form that starts with `prefix`.
    fn carries(&self, prefix: &str) -> bool {
        self.objective.contains(&format!("{prefix} |"))
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Hive {
    id: Id,
    tasks: Vec<Task>,
    test_design_policy: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Role {
    id: Id,
    capabilities_required: Vec<String>,
    authorities: Vec<String>,
    execution_source: Variant,
}

/// A hive to judge and the installed roles; no roles skips judging the roles its steps use.
#[derive(Deserialize)]
pub(super) struct Judged {
    definition: Hive,
    roles: Vec<Role>,
}

/// What a role used by the loop must not be able to do: write to a repository, run commands, open a pull request,
/// author tests.
fn writes(capability: &str) -> bool {
    matches!(
        capability,
        "RepositoryWrite" | "ShellExecution" | "PullRequestCreation" | "TestAuthoring"
    )
}

/// Authorities that change or release something.
fn changes(authority: &str) -> bool {
    matches!(
        authority,
        "Implement" | "AuthorTests" | "ApproveIntegration" | "ApproveRelease"
    )
}

const NO_APPROVAL: &str = "The loop must not hold anything up: it has no approval step.";
const READS_ONLY: &str = "The loop only reads and reports: no repository, script, deployment, action, test, external-service, nested-workflow or distributed step.";

/// The queen as every hive gets her and nothing more: the Orchestrator role run by an agent, no wait, no approval, no
/// condition, no hold, failing the swarm rather than asking a person, changing nothing. Only such a creature stands
/// outside the chain the rules judge.
fn is_stock_queen(task: &Task) -> bool {
    task.effective_role() == Some(ORCHESTRATOR_ROLE)
        && task.executor.as_ref().is_none_or(|executor| {
            executor.name() == "RoleAgent"
                && executor
                    .role_id
                    .as_ref()
                    .is_some_and(|role| role.value == ORCHESTRATOR_ROLE)
        })
        && task.depends_on.is_empty()
        && task.approval_policy.name() == "None"
        && task.condition.name() == "Always"
        && !task.hold_output
        && task.escalation_policy.name() == "FailWorkflow"
        && !task.required_role_authority.as_deref().is_some_and(changes)
}

/// The steps of the chain, found by id.
struct Chain<'a> {
    tasks: Vec<&'a Task>,
    by_id: HashMap<&'a str, &'a Task>,
}

impl<'a> Chain<'a> {
    fn new(tasks: &'a [Task]) -> Self {
        let tasks: Vec<&Task> = tasks.iter().filter(|task| !is_stock_queen(task)).collect();
        let by_id = tasks.iter().map(|&t| (t.id.value.as_str(), t)).collect();
        Chain { tasks, by_id }
    }

    /// Everything the step `id` waits on, directly or not.
    fn ancestors(&self, id: &'a str) -> HashSet<&'a str> {
        let mut seen = HashSet::new();
        let mut open = vec![id];
        while let Some(next) = open.pop() {
            for on in self.by_id.get(next).map_or(&[][..], |t| &t.depends_on) {
                if seen.insert(on.value.as_str()) {
                    open.push(&on.value);
                }
            }
        }
        seen
    }

    /// Whether `from` is `to` or waits on it.
    fn reaches(&self, from: &'a str, to: &str) -> bool {
        from == to || self.ancestors(from).contains(to)
    }
}

/// The ways a hive is not the loop, each said once.
pub(super) fn violations(ask: &Judged) -> Vec<String> {
    let definition = &ask.definition;
    let mut problems: Vec<String> = Vec::new();
    let mut problem = |text: String| {
        if !problems.contains(&text) {
            problems.push(text);
        }
    };
    // Every hive has a queen (keeper ruling): she stewards the loop and is no step of its chain.
    let chain = Chain::new(&definition.tasks);
    let step = |id: &str| chain.by_id.get(id).copied();
    let examine = step("examine-loop");
    let challenge = step("challenge-loop");
    let propose = step("propose");
    let last = step(FINAL_STEP);

    match examine {
        Some(examine) if !blank(&examine.objective) => {
            let author = examine.effective_role();
            let waits_on_nanny = chain
                .ancestors(&examine.id.value)
                .iter()
                .any(|id| step(id).and_then(Task::effective_role) == Some(NANNY_ROLE));
            if author.is_none() || author == Some(NANNY_ROLE) || waits_on_nanny {
                problem("The loop must examine itself independently of the Nanny: 'examine-loop' is not the Nanny's step and does not wait on its report.".to_owned());
            }
        }
        _ => problem(
            "The loop must examine itself (a step 'examine-loop' with its own objective)."
                .to_owned(),
        ),
    }
    match challenge {
        Some(challenge) if challenge.waits_on("examine-loop") => {
            if examine.is_some_and(|examine| {
                challenge.effective_role().is_some()
                    && challenge.effective_role() == examine.effective_role()
            }) {
                problem("The loop's examination of itself must be challenged by a different role than the one that made it.".to_owned());
            }
        }
        _ => problem("The loop's examination of itself must be challenged ('challenge-loop' after 'examine-loop').".to_owned()),
    }
    if !propose.is_some_and(|propose| {
        propose.carries(NO_CHANGE_PREFIX)
            && propose.carries(LINE_PREFIX)
            && META_KINDS
                .iter()
                .any(|kind| propose.objective.contains(kind))
    }) {
        problem("'propose' must require a proposal about the loop, or a META-NO-CHANGE with evidence, in the line forms the app reads.".to_owned());
    }
    if let (Some(propose), Some(examine)) = (propose, examine) {
        if !chain.reaches(&propose.id.value, &examine.id.value) {
            problem("The proposals must follow from the examination of the loop.".to_owned());
        }
    }
    if let (Some(propose), Some(challenge)) = (propose, challenge) {
        if !chain.reaches(&propose.id.value, &challenge.id.value) {
            problem("The proposals must follow from the challenge of the examination.".to_owned());
        }
    }
    match last {
        None => problem(format!(
            "The loop must end in a step that writes the proposals ('{FINAL_STEP}')."
        )),
        Some(last) => {
            if !last.carries(LINE_PREFIX) {
                problem(
                    "The last step must write the proposal lines in the form the app reads."
                        .to_owned(),
                );
            }
            let id = &last.id.value;
            let left_out = chain
                .tasks
                .iter()
                .any(|t| &t.id.value != id && !chain.reaches(id, &t.id.value));
            if left_out || chain.tasks.iter().any(|t| t.waits_on(id)) {
                problem("The last step must follow from every other step and nothing may follow it, so nothing the loop does is left out of what it reports.".to_owned());
            }
        }
    }

    for &task in &chain.tasks {
        let id = &task.id.value;
        if task.condition.name() != "Always" {
            problem(format!(
                "No step of the loop can be skipped: '{id}' only runs on a condition."
            ));
        }
        if task.hold_output {
            problem(format!(
                "No step of the loop can withhold its output: '{id}' holds it."
            ));
        }
        if task.escalation_policy.name() != "FailWorkflow" {
            problem(format!("The loop must never wait on a person or hand a step to another role: '{id}' must fail the run (FailWorkflow), not escalate."));
        }
        if task.approval_policy.name() != "None" {
            problem(NO_APPROVAL.to_owned());
        }
        match task.executor.as_ref().map(Executor::name) {
            None | Some("RoleAgent") => {}
            Some("HumanApproval") => problem(NO_APPROVAL.to_owned()),
            Some(_) => problem(READS_ONLY.to_owned()),
        }
        if task.required_role_authority.as_deref().is_some_and(changes) {
            problem("The loop changes nothing: no implementing, test-authoring, integration or release step.".to_owned());
        }
        let needs = &task.provider_constraints;
        if needs.kind.ends_with("RequireCapabilities")
            && needs.capabilities.iter().any(|c| writes(c))
        {
            problem(format!("The loop changes nothing: '{id}' asks for a provider that can write, run commands or open a pull request."));
        }
        let used = task.effective_role();
        if let Some(role) = ask
            .roles
            .iter()
            .find(|role| Some(role.id.value.as_str()) == used)
        {
            if role.capabilities_required.iter().any(|c| writes(c))
                || role.authorities.iter().any(|a| changes(a))
                || role.execution_source.name() != "Agent"
            {
                problem(format!("The loop changes nothing: the role '{}' used by '{id}' can write, run commands or release, or is not a plain agent.", role.id.value));
            }
        }
    }
    if definition.test_design_policy != "None" {
        problem("The loop changes nothing: it adds no test-design steps.".to_owned());
    }
    problems
}

/// Why a schedule must not start this hive as the loop now, or None when it may. An unattended run keeps the promises
/// the loop makes, so a hive that no longer keeps them is not started by a schedule until the keeper fixes it.
pub(super) fn start_refusal(ask: &Judged) -> Option<String> {
    let found = violations(ask);
    (!found.is_empty()).then(|| {
        format!(
            "The self-improvement cycle on this device no longer meets the rules it runs unattended under, so it was not started: {}",
            found.join(" ")
        )
    })
}

/// A step's objective about to be replaced.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Adopting {
    #[serde(flatten)]
    judged: Judged,
    task_id: String,
    objective: String,
}

/// What the loop's rules say of the hive once the objective is replaced; empty for any hive that is not the loop.
pub(super) fn adoption_violations(mut ask: Adopting) -> Vec<String> {
    if ask.judged.definition.id.value != HIVE_ID {
        return Vec::new();
    }
    for task in &mut ask.judged.definition.tasks {
        if task.id.value == ask.task_id {
            task.objective.clone_from(&ask.objective);
        }
    }
    violations(&ask.judged)
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::{json, Value};

    fn task(id: &str, role: &str, on: &[&str], objective: &str) -> Value {
        let on: Vec<Value> = on.iter().map(|on| json!({ "value": on })).collect();
        json!({
            "id": { "value": id },
            "objective": objective,
            "roleId": { "value": role },
            "requiredRoleAuthority": null,
            "dependsOn": on,
            "condition": { "type": "x.TaskCondition.Always" },
            "approvalPolicy": { "type": "x.ApprovalPolicy.None" },
            "escalationPolicy": { "type": "x.EscalationPolicy.FailWorkflow" },
            "providerConstraints": { "type": "x.ProviderConstraints.None" },
            "executor": { "type": "x.TaskExecutor.RoleAgent", "roleId": { "value": role } },
            "holdOutput": false,
        })
    }

    fn the_loop() -> Value {
        let said = text();
        json!({
            "id": { "value": HIVE_ID },
            "testDesignPolicy": "None",
            "tasks": [
                task("observe", NANNY_ROLE, &[], "Observe."),
                task("challenge-report", "antagonist", &["observe"], "Challenge."),
                task("examine-loop", "architect", &[], said.examine_loop),
                task("challenge-loop", "adversarial-reviewer", &["examine-loop"], said.challenge_loop),
                task("propose", "product-manager", &["challenge-report", "challenge-loop"], &said.propose),
                task(FINAL_STEP, "adversarial-reviewer", &["propose"], &said.refine),
            ],
        })
    }

    fn judged(definition: Value, roles: Value) -> Judged {
        serde_json::from_value(json!({ "definition": definition, "roles": roles })).expect("a hive")
    }

    fn found(change: impl FnOnce(&mut Value)) -> Vec<String> {
        let mut hive = the_loop();
        change(&mut hive);
        violations(&judged(hive, json!([])))
    }

    fn says(found: &[String], words: &str) -> bool {
        found.iter().any(|problem| problem.contains(words))
    }

    #[test]
    fn the_shipped_shape_keeps_the_rules() {
        assert_eq!(found(|_| {}), Vec::<String>::new());
        assert_eq!(start_refusal(&judged(the_loop(), json!([]))), None);
    }

    #[test]
    fn what_could_hold_up_change_or_skip_is_named() {
        let waits = found(|h| {
            h["tasks"][4]["escalationPolicy"] = json!({ "type": "x.RequireHumanDecision" });
        });
        assert!(says(&waits, "wait on a person") && says(&waits, "'propose'"));
        let approves = found(|h| {
            h["tasks"][4]["approvalPolicy"] = json!({ "type": "x.ApprovalPolicy.HumanApproval" });
        });
        assert!(says(&approves, "approval"));
        let pushes = found(|h| {
            h["tasks"][5]["executor"] = json!({ "type": "x.TaskExecutor.RepositoryOperation" });
        });
        assert!(says(&pushes, "only reads"));
        assert!(says(
            &found(|h| h["testDesignPolicy"] = json!("BeforeImplementation")),
            "test-design"
        ));
        assert!(says(
            &found(|h| h["tasks"][5]["dependsOn"] = json!([])),
            "every other step"
        ));
        assert!(says(
            &found(|h| h["tasks"][2]["executor"]["roleId"] = json!({ "value": NANNY_ROLE })),
            "independently of the Nanny"
        ));
    }

    #[test]
    fn a_role_that_can_write_is_named() {
        let roles = json!([{
            "id": { "value": "product-manager" },
            "capabilitiesRequired": ["ShellExecution"],
            "authorities": [],
            "executionSource": { "type": "x.RoleExecutionSource.Agent" },
        }]);
        assert!(says(&violations(&judged(the_loop(), roles)), "can write"));
    }

    #[test]
    fn an_adoption_is_judged_only_for_the_loop() {
        let adopting = |id: &str| {
            let mut hive = the_loop();
            hive["id"] = json!({ "value": id });
            adoption_violations(
                serde_json::from_value(json!({
                    "definition": hive,
                    "roles": [],
                    "taskId": "propose",
                    "objective": "Write proposals about the swarm.",
                }))
                .expect("an adoption"),
            )
        };
        assert!(says(&adopting(HIVE_ID), "about the loop"));
        assert!(adopting("suite-bug-fix").is_empty());
    }

    #[test]
    fn the_loop_is_described_on_one_line_a_step() {
        let shown = describe(&Shown {
            name: "Cycle".to_owned(),
            id: "c".to_owned(),
            tasks: vec![ShownStep {
                name: "Look".to_owned(),
                role_id: None,
                objective: "a\n\n  b".to_owned(),
            }],
            instructions: "c\td".to_owned(),
        });
        assert_eq!(
            shown,
            "Hive Cycle (c):\n- Look [null]: a b\nNanny instructions (start): c d\n"
        );
    }
}
