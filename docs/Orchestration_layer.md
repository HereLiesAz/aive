# The orchestration layer

How The Aive decides what context a step gets, which worker does it, whether it is finished, how a goal is planned, and how a running plan changes. [Collective cognition](architecture/COLLECTIVE_COGNITION.md) sets the direction: planning is downstream of deliberation, and a coordinator is not the sovereign intelligence.

The layer has no screen of its own. The keeper meets it in the plan decision Ask, the log, the creature card's Role tab (preferred Source), Evolve › Sources and Settings › This device.

## Who decides what

| Part | What it is | What it may not do |
| --- | --- | --- |
| Memory clerks | Organize and link past experience | Judge which memory is true |
| Orchestration utilities | Nine narrow control decisions, run as exact code | Solve the user's problem, or invent a tool, an agent or an argument |
| Planner and queen | Reason about steps, order, failures and revision, on a linked Source | Grant authority or skip a gate |
| Working agents | The substantive work, including reconciling remembered disagreements out loud ([Memory-layer.md](Memory-layer.md)) | Exceed their role's authority |

A planning packet carries no memory passages, because a memory's text would reach a model that designs steps (an injection and data-flow channel). It carries only bounded, untrusted tags ([Collective cognition](architecture/COLLECTIVE_COGNITION.md#universal-associative-memory-participation)).

## The nine utilities

`DeterministicLocalOrchestrationUtilities` implements every `OrchestrationUtilityRole`. It never judges truth or whether evidence conflicts; it routes, counts, orders and checks structure. The session gateway composes memory queries, packs context and routes agents (`ProviderBackedManagedSessionGateway`); the task request factory builds handoffs, summaries, completion, escalation and verification plans (`ProviderTaskRequestFactory`); tool routing runs in `TaskExecutorIntegration`.

- Memory Query Composer: the objective always gets a query (plus the chronological one, which asks for results in time order, and one second-pass query when the caller passes words from a first pass's results). Symbols, entities and actions take the remaining slots in turn, each list rarest word first when the caller knows how many memories hold each word (a word no memory holds goes last). Action queries carry synonyms (the technical overlay, else WordNet's first verb sense); nouns are not expanded. The session gateway feeds it the request's own entities, actions and code symbols with their memory counts, runs a side-effect-free first pass, and composes once more with that pass's uncommon result words.
- Context Packer: required groups first; then each priority tier, highest first, filled exactly (0/1 knapsack on tokens; earlier groups win ties; greedy past four million cells). An ungrouped optional item that repeats a higher-ranked one nearly word for word is skipped first (`repeatedEvidenceIds`); conflict groups are never thinned. Prompt order puts the most important group first and the next most important last.
- Agent Router: hard filters, then preference rank, cost per unit of reliability (`estimatedCost / successRate`), id. Three failures in a row open an agent's circuit (`circuitOpen`); when every capable agent is open, the least-failed one gets one trial (`CIRCUIT_HALF_OPEN`). The registry feeds it each provider's failures in a row and recent success rate. The fallback is the next eligible agent with more context or a capability superset.
- Tool Router: when the caller lists `providedInputs`, a tool whose `requiredInputs` are not all provided is skipped; if no supporting tool can run, the answer is `MissingInputs` with what is missing.
- Handoff Composer: fixed sections, most important first (objective, next action, failures, unresolved, acceptance criteria, completed, artifacts, state, provenance), each item with its source when known. Over `maxChars`, items are dropped from the end of the least important sections (never the objective or next action) and each cut is recorded in `cuts`. `warnings` flags NEXT_ACTION_MISSING, OBJECTIVE_MISSING and OVER_SIZE_LIMIT.
- Escalation Gate: malformed or ambiguous input, missing tools and missing context keep their hard rules. Points: multi-step 1, codebase-wide 2, architectural 3, contradiction 3, 20+ files touched 1 (50+ 2), two or more retries 1, a local failure rate of half or more 1; 3 or more escalates.
- Completion Gate: no required criteria means NeedsVerification, never Complete. Evidence marked `stale` by the caller (it predates the change it should cover) needs verification. Optional criteria are reported, not blocking. `reasonCodes` explain the decision.
- Execution State Summarizer: every defined task in dependency order, including ones not yet run (`pendingSteps`); escalated and cancelled listed apart (and still in `failedSteps` for existing readers); `blockedBy` names the nearest stopped task each waiting task depends on; `criticalPath` is the longest chain of unfinished tasks; `failureGroups` groups stopped tasks by code and message pattern (numbers, paths, quotes masked).
- Verification Planner: criteria are matched on whole words and base forms, each part of a compound criterion ("lint and test") separately; Given/When/Then and "shall" criteria are tests. A code change builds and tests once per target platform. When `changedFiles` is given, one test step names the tests to run by each ecosystem's convention (`FooTest`, `test_foo`, `foo_test`, `foo.test`; a changed test runs itself).

### Models for these roles

None is released. `OrchestrationSpecialistCatalog.RELEASED` lists no specialist, so every role runs the code above, and Settings › This device › Models › Local orchestration has nothing to install.

- **Specialists.** The runtime can install and use one per role: `GuardedModelBackedOrchestrationUtilities` accepts a model's answer only when it matches the code's answer or is stricter. The models trained so far learned their labels from that same code, so they could add nothing but a download. The pipeline is in `tools/orchestration_training`.
- **Decision model.** `DecisionInformedOrchestrationUtilities` can take a small classifier's answers to five typed questions about an objective or a criterion (`tools/decision_training`). No such model has been published, so it does nothing today.
- **Desktop planner.** `DesktopPlannerModel` is a fine-tuned Qwen2.5-1.5B. It is off (`ENABLED = false`) because it wrote a different schema and malformed JSON, and its Settings row is hidden. The planner and plan repair run on a linked Source.

Every value a specialist would otherwise compute (rarity order, the second-pass text, synonyms, repeats, the knapsack selection and prompt order, circuit state, the fitted handoff, the critical path, failure groups, test targets) is precomputed in its model input, and the guard copies the lookups (synonyms, cuts, sources, circuit state, critical path, failure groups) from the baseline.

Changing a utility changes the training labels: rebuild the corpus (`tools/orchestration_training/build_kaggle_dataset.sh`) and retrain any adapter in use.

## Choosing a provider

`AgentProviderRegistry.select` puts the providers that can do a task in this order:

1. The provider the task requires or its role is pinned to.
2. A replay of an approved text habit that fits.
3. The role's preferred provider. Its signed-in web account goes ahead of its key.
4. The on-device provider, where the task fits it.
5. The rest: providers with a key before keyless ones, benched ones last, turn by turn (Provider spread, below), or in the keeper's own order.

"Use my subscriptions first" then sorts by how each is billed, and a web account always sits just ahead of the key it stands in for. A checker avoids the provider that made what it checks when another can do it. A provider marked explicit-only runs only when chosen.

### Small tasks on the device

Small tasks on the device: with **Small tasks on this device** on and a local model installed, the registry also holds `OnDeviceTextAgentProvider` (id `on-device`, cost 0, usage reported like any provider). The engine passes each task's estimated input size (`estimateTaskInputTokens`: role instructions, objective, acceptance criteria and upstream artifact text, four characters a token). The device is a candidate only when that size is known and within its limit (1,500 tokens), the task needs no `AgentCapability` it lacks (it has none, so never `RepositoryRead`/`RepositoryWrite`) and the model is still installed; it then ranks after the role's preferred provider and before every other. Otherwise it is left out, even as the preferred provider, and providers are chosen as before. It never counts towards staffing a role (`canStaff`) or feeding a hive.

## Provider failover

`workflow/ProviderFailover.kt`. When a task pins no provider and more than one is connected, one provider failing does not stop the work: the same unit of work is retried on the next healthy provider that can do it, each provider once.

| Failure | Next provider asked | The failed one waits |
| --- | --- | --- |
| Out of credit, rejected key | yes | 30 minutes, and its Source is switched off until the keeper acts |
| Blocked (including a keyless 401 or 403) | yes | 5 minutes |
| Server error | yes | 2 minutes |
| Rate limit, timeout, offline | yes | 1 minute |
| Answer or input too long for the model | yes | none: the provider is healthy |
| Malformed request, or anything else | no: it would fail everywhere | none |

A `Retry-After` can stretch a wait to 60 minutes, with up to a quarter added at random. Waiting providers are a last resort, not excluded, so a keeper who has just added credit is not locked out.

- **Covered:** the planner and swarm draft (`FailoverOrchestrationAgentRuntime`), a creature's session start (`ProviderBackedManagedSessionGateway.createSession`), the engine's plan drafting, and a creature whose provider dies mid-task (`WorkflowEngine.failOver`: the task restarts on another provider without using a retry, and `TaskRun.failedProviders` remembers who was tried).
- **A pinned creature never switches silently.** Pinned means a preferred Source on the creature card's Role tab, a task that requires a provider, or an A2A drifter. It reports the failure and says how to switch.
- **The keeper is told.** A switch is a plain note ("OpenAI is out of credit; continued with Claude.") that comes back with the plan draft (`FailoverNotes`) and in the control host's `failoverNotes`. When every provider failed, the message names each one and what to do.
- **Nothing else changes.** Approval gates are untouched and only connected providers are candidates. The router's `fallbackAgent` is informational: the next provider is found by routing again without the failed ones.

### A plan cut off by its output limit

A plan or swarm draft asks for `PlanOutputBudget.FIRST` (12,000) output tokens, held to the service's own cap (`providers/llm/OutputBudget.kt`: Claude 16,000; Gemini, OpenAI and xAI 32,000; a compatible chat service 8,192 unless its `maxOutputTokens` says more). The planner is asked for a compact plan, and a swarm draft for at most 12 creatures.

A reply that stops at the limit raises `OutputTruncatedException`, never partial text. The planner retries once on the same provider with `PlanOutputBudget.RETRY` (24,000, same cap) and an instruction to be much more compact, then the next provider is asked. When all of them cut off, it stops and says the plan was too long, which providers were tried, and to use a shorter description or a provider with a larger limit. Ordinary chat and creature sessions keep their own limits.

## Provider spread

An Auto task goes to the next healthy provider that can do it, turn by turn (`spreadAuto`), so a swarm uses every provider its keeper connected instead of only the first. The turn is a counter of this launch, not stored, so it starts over at a restart.

Once some Source has a record in the step's role, the best of them goes first instead of the next in turn, and about one time in seven another is tried ([reward learning](architecture/REWARD_LEARNING.md#what-exists)). Neither rule looks at cost. A keeper who wants one provider used first pins the role to it or sets an order.

### Keeper's order

Under Evolve › Sources › Enabled the keeper can long-press a Source and drag it to a new place (`SourceOrder`, kept in the durable UI state as `sources.order`). Once any order is stored, it is the order of attempt: `AgentProviderRegistry.select` uses `keeperOrdered` in place of the keyed-before-keyless rule and skips the spread, so the first Source answers and the next is tried only when it fails; a benched Source, or a keyless one over its limit, still drops to the back. The planner's failover list (`configuredPlanningApis`) follows the same order. Sources never placed come after the placed ones. A role pinned to a Source is unchanged. With no order stored, everything above this heading applies.

## Sizing the plan: one creature or a swarm

The queen decides how many creatures a goal needs, and the keeper approves or overrides it on the plan decision card, the Ask that shows a reviewed plan (`PlanDecisionContent`, `PlanDecisionOverlay.kt`). It has no screen of its own.

- **The planner's rule** (`SMALLEST_PLAN_INSTRUCTION`, `orchestration/PlanSizing.kt`, added once to the instruction for a new plan by `newWorkflowInstruction`): prefer the smallest sufficient plan. One creature (a single step) when the goal is one kind of work with no need for separate permissions, models, checks or parallelism; more only when the steps differ in kind, need different permissions or checks between them, or can run in parallel.
- **The card** says "One creature will do this" or "N creatures: <one line reason>". The reason is chosen by code, not a model (`PlanSizing.reasonFor`, in this order): a step waits for the keeper's approval, the steps are different kinds of work, some steps can run at the same time, else each part is its own piece of work.
- **The opposite choice** is a button on the same card: **Use one creature instead** or **Use a swarm instead**. It plans once more with a constraint added to the packet (`overrideInstruction`), reviews the new plan as any plan, and shows the card again without the button (the keeper may switch once). The button is not offered on a plan resumed after a restart (the planner is not in hand then).
- **The sizing guard**: a goal under 12 words with a plan of more than 3 creatures is flagged on the card, "This is a big plan for a small goal" (`PlanSizing.bigForSmallGoal`). A goal that asks to be taught ("Teach me...") is never flagged. It flags; it never blocks or shrinks the plan: the keeper decides.
- **The planning record** keeps the queen's choice and any override as one plain line (`PlanningRecord.sizeLine`, `PlanSizing.storyLine`) in the run's journal.
- **A one-creature hive is not a lighter hive.** It is built by the same factory as any plan: its step gets the same contract, Nanny watching and check for its effect class, and a step that sends, changes a connected source or pushes a diff still asks the keeper with the concrete effect, however small the plan.

## Plan parents

A reviewed plan has three parents (`orchestration/PlanParents.kt`). Arguments from "The Alien Space of Science" (arXiv:2603.01092): a model asked for a plan samples the dense middle of the plans it has seen, and the fix is to ask for combinations nobody would usually make, while keeping them coherent.

- **Three drafts.** The queen drafts the plan as before. Two other planners draft it too, each with a lens of its own (`PlannerLens`): *fewest* (the fewest steps that still meet every acceptance criterion) and *unusual* (the least usual shape that is still sound). Each tries the linked Sources in an order turned one place further than the queen's (`FailoverOrchestrationAgentRuntime.planners`), so a planner answers from another Source than hers when one is linked. With one Source linked, all three share it and only the lenses differ.
- **The child.** The queen is shown the three drafts and writes one plan from them, tagging every step with the drafts it comes from (`OrchestrationPlanStep.parents`). A tag that names no draft is dropped.
- **Code checks the child.** It must pass every rule code can tick (`Requirements.checkPure`) before the reviewer sees it. If it does not, or the merge call fails, the draft kept is the one that passes and is least like the others (shape: each step's role or template and how many steps it waits on; the queen's wins a tie). That is the paper's ranking: coherent first, then the least available.
- **Still reviewed.** The parents raise the plan and approve nothing. The reviewer, the checklist and the keeper's decision are unchanged, and the extra calls come off the same money rule: the raise is skipped, and the queen's draft alone goes to review, when the rule would not allow a second planning call (`reviewGateFor`). `reviewUntilApproved(planningCalls)` counts the calls made.
- **A planner that fails is no parent.** With no one else to ask (a local planner alone, or no second Source) the queen's draft is the plan.
- **The planning record** says how the plan was raised (`PlanningRecord.parentsLine`): the merge, with how many steps came from each parent, or which draft was kept and why.
- Cost: up to four planning calls for a launch (three drafts and the merge).

## Plan review

Before a run exists, a reviewer reads the plan (`orchestration/PlanReview.kt`).

- **Who.** The Reviewer role when it is enabled, else the Adversarial Reviewer, else the first enabled role that may both approve and reject plans and is neither the orchestrator nor the planner. A reviewer pinned to no Source asks one other than the planner's first.
- **Code first.** A plan that fails a rule code can tick is sent back without a review call, and no model's yes overrules it.
- **Rounds.** At most three (`MAX_PLAN_REVIEW_ROUNDS`). Each rejection goes back to the planner, which returns a revised plan that is read again.
- **Money.** When the spending rule allows no review call, the checklist is the whole review and the notes say so.
- **Ideas.** A reviewer may add up to three ideas beyond the goal. They are kept for the next swarm and never change this plan.
- **Authority.** The reviewer is advisory: it decides no approval gate. The keeper sees the plan and the reasons and has the final say, also when the reviewer did not approve or could not be reached.

## Amending a run that has started

`workflow/RunAmend.kt` is the engine's one way to change a run after it began, and `ApplicationRuntime.amendRun(tasks)` applies it under the runtime lock, after `WorkflowRevisionGate.checkAmendment` has passed it (only the app calls it; no remote route reaches it). What the gate only advises on is kept in `revisionAdvisories` for the keeper. It is pure: given the run's definition, the run and the wanted task list, it answers with the new definition, run and events to save together, or a refusal that changes nothing.

~~~text
amend(definition, run, tasks):
  refuse when the run is finished, a step id repeats, or any step is taken away
  refuse a change to a step that is running or settled
  a step that has not started may only wait for more, never lose a wait, approval, condition,
    role, executor or declared effect
  an added step may not change a repository, and one that changes something outside its own
    output must carry the plan gate (an injected step never bypasses an approval)
  WorkflowGraphValidator.validate the whole; refuse with its words on any error
  create the TaskRuns of added steps, keep every other TaskRun as it is,
    WorkflowRunFactory.refreshReadiness, emit TaskBecameReady for added steps that are ready
    and the policy decisions made on the way; save run and events together
~~~

The queen's blocker flow uses it: `ApplicationRuntime.assignBlockerStep(runId, blockerId)` builds the step with `Blockers.assignStep(definition, blocker, byKeeper = false)` (so only a template that changes nothing outside its output), amends the running swarm, and then records the step on the blocker in the blocker book; the queen's note about it reaches the log. An effectful template, or a swarm that fails validation, changes nothing and leaves the blocker open.

Everything else that changes a running swarm goes through the same call, so the gate and these rules hold for all of it:

- **Re-plan** (`replanRun`): the queen drafts more steps, the reviewer reads them, and an approved plan is applied by `amendRunFromPlan`. A plan the review did not approve is refused.
- **An objection** (`reviseRunWithQueen`, `negotiateRunRevision`): the queen proposes steps in answer to it, each reply passes the revision gate, and a rejection goes back to her with the gate's reasons. A proposal that widens a tool, effect, executor or allowance is not applied; its findings go to the keeper.
- **A specialist's proposed step** (`approveDelegation`): it stays text until the keeper approves it, and still waits at its own approval gate before it runs. It waits for its proposer's step, and so is given that step's output, when it uses that step's work (`ProposalGround`, exact code): its title or objective names the proposer's step, or names a path, an identifier or a figure that was nowhere in what the proposer was given. Otherwise it waits for nothing.

A step that failed is repaired by `repairFailureEscalation`, which asks the planner to mend the plan (`OrchestrationAgentRuntime.repair`) and keeps the steps already completed.

## Not built

- An end-to-end comparison of the layer against one large model doing the whole job, with an adversarial suite (malformed packets, missing tools, false completion claims).
- A measurement of the largest job a local model can plan well, which would decide whether an on-device planner is worth having.
