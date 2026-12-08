# The Aive Orchestration Models — Kaggle Training Sequence

> **Architectural direction:** [Collective cognition](architecture/COLLECTIVE_COGNITION.md) defines the target. These orchestration models remain useful execution and routing utilities. Planning is downstream of collective deliberation; a coordinator is not the sovereign intelligence. Existing approval, role and memory-injection boundaries remain in force.

## Status (2026-12-02): what is built, what is retired, what is planned

This document is the original training specification (Prompts 0 to 18, below) followed by the shipped behaviour of the orchestration layer (from "Deterministic baselines (shipped)" on). Read the prompts as the contract each role was meant to meet, not as a description of models that exist.

- **Built: the nine utility roles as exact code.** `DeterministicLocalOrchestrationUtilities` implements `OrchestrationUtilityRole` (Memory Query Composer, Context Packer, Agent Router, Tool Router, Handoff Composer, Escalation Gate, Completion Gate, Execution State Summarizer, Verification Planner). They run in production: the gateway composes memory queries, packs context and routes agents (`ProviderBackedManagedSessionGateway`), and the task request factory builds handoffs, summaries, completion, escalation and verification plans (`ProviderTaskRequestFactory`); tool routing runs in `TaskExecutorIntegration`.
- **Retired: the trained Qwen specialists (Prompts 1 to 8 and 11 as models).** Their labels were the deterministic baseline itself and the runtime accepted an answer only when it matched or was stricter, so they added a download and nothing else. `OrchestrationSpecialistCatalog.RELEASED` is empty; nothing is released, and every role uses its baseline. `GuardedModelBackedOrchestrationUtilities` and the installer rows (Settings > This device > Local orchestration: it installs the released set, which is empty, so "0 of 9 roles released") remain. `tools/orchestration_training` is kept for reference. A small decision model (`tools/decision_training`, `DecisionInformedOrchestrationUtilities`) was never published and is dormant.
- **Not a trained model: the Planner and Plan Repair (Prompts 9 and 10).** The queen and the planner roles run on a linked Source. The desktop on-device planner (a fine-tuned Qwen2.5-1.5B, `DesktopPlannerModel`) is switched off (`ENABLED = false`: it emitted a different schema and malformed JSON), so its Settings row is hidden. Plan repair after a failure escalation is `repairFailureEscalation` asking the planner, not a repair model. What exists around planning is described at the end of this document: sizing, plan parents, review, failover.
- **Never run: Prompts 12 to 16 and the packaging of Prompts 17 and 18.** There is no end-to-end orchestration simulation against a one-large-model baseline, no adversarial suite beyond the hand-written `adversarial` rows of the corpus, no measurement of the local reasoning ceiling (Prompt 16), and no `aive-orchestration-models-manifest.json`; releases register a `catalog.json` instead (`register_catalog.py`). Prompt 12's boundary is met on the memory side: an ordinary agent reconciles remembered disagreements out loud ([Memory-layer.md](Memory-layer.md)). All of these are planned, not built.
- **In the world.** None of this has a screen. The keeper meets the layer through the plan decision Ask, the log, the creature card's Role tab (preferred Source) and Settings (Sources, This device).

This training series begins after the Aive Memory Clerk model family is substantially complete.

The Memory Clerks organize historical information.

The models in this series help The Aive decide:

- what context is needed
- what memory to retrieve
- which worker should act
- how work should be handed off
- whether a task requires escalation
- whether explicit acceptance criteria have been met
- how a larger objective should be decomposed
- how a failed plan should be revised

Unlike Memory Clerks, some orchestration models ARE permitted to perform limited or full reasoning.

The amount of reasoning authority must be explicit for every role.

---

Model Classes

Use three conceptual tiers.

Tier 1 — Orchestration Utilities

Presumptive base:

"Qwen/Qwen2.5-0.5B-Instruct"

These perform tightly bounded decisions such as:

- retrieval query composition
- context selection
- agent routing
- tool routing
- handoff construction
- escalation detection

They should behave more like trained control functions than general agents.

They must NOT solve the user's underlying problem.

---

Tier 2 — Coordinator / Planner

Benchmark compact models in approximately the:

1.5B–3B class

Use a Qwen-family instruct model as the presumptive starting point unless evidence favors another compact model.

These models ARE allowed to reason about:

- task decomposition
- dependencies
- execution ordering
- resource allocation
- failed steps
- changing state
- explicit contradictions relevant to accomplishing the objective
- plan revision

They are coordinators, not merely clerks.

---

Tier 3 — Working / Conscious Reasoning Agents

Do NOT attempt to replace The Aive's strongest available general-purpose reasoning models merely for architectural purity.

These agents perform substantive work such as:

- coding
- debugging
- research
- architecture
- comparison
- interpretation
- contradiction recognition
- reconciliation
- strategic decisions
- difficult planning

The orchestration system should be able to ESCALATE to these models.

---

Prompt 0 — Build the Shared Orchestration Training Framework

Build a reusable Kaggle framework for Aive orchestration models.

Do not train individual roles yet.

Core architectural distinction

The Aive has:

Memory Clerks

Store and organize prior experience.

Orchestration Utilities

Perform narrow control-plane decisions.

Planner / Coordinator

Performs deliberate multi-step reasoning about execution.

Working Agents

Perform substantive domain work.

Do not blur these responsibilities during training.

---

Common orchestration packet

Design a canonical input schema containing fields such as:

{
  "objective": "",
  "currentState": {},
  "acceptanceCriteria": [],
  "availableAgents": [],
  "availableTools": [],
  "availableModels": [],
  "resourceConstraints": {},
  "artifacts": [],
  "previousSteps": [],
  "currentPlan": [],
  "failures": [],
  "instruction": ""
}

Not every role receives every field. The packet carries no retrieved memory: a hive has no memory bank or session when the queen plans it, and memory text in the planning prompt would reach a model that designs steps (an injection and data-flow channel). The owner's universal chat-memory requirement supersedes the historical exclusion. The direct launch and draft planner adapters now add only bounded untrusted tag cues to the provider-bound artifact data, derived from authorized existing parent runs and the receiving role bank. The reviewer receives its own tag cues in its reference section; companion planning and repairs compute fresh cues. Dispute Queen/voices receive cues from the current run and their role banks. A fresh draft without a run reads only its own role bank. The same cue-only adapter covers failure repairs (including teaching mending), Hall Monitor solution trial planning, training ruling voices, research fact synthesis and tutorial voices. Research lookup requests are unchanged; tutorial voices with no workflow context read only their respective role banks. The long-lived direct conversation/root context remains outstanding. The original prohibition on unrestricted memory passages in the planning packet remains because of injection and data-flow risk. See [Collective cognition](architecture/COLLECTIVE_COGNITION.md#universal-associative-memory-participation).

Each model must receive only what its job requires.

---

Common orchestration output principles

Outputs should be structured and machine-validated.

Prefer declarative outputs over prose.

Examples:

{
  "selectedAgent": "...",
  "reasonCode": "...",
  "confidence": 0.84
}

or:

{
  "queries": []
}

or:

{
  "nextSteps": []
}

Do not permit unrestricted free-form output where a bounded schema can represent the decision.

---

Training requirements

Implement shared support for:

- LoRA/PEFT
- QLoRA where useful
- deterministic splitting
- checkpoint recovery
- structured JSON validation
- hallucinated-ID detection
- tool/agent reference validation
- context-budget enforcement
- exact-match metrics
- ranking metrics
- calibration metrics
- refusal/escalation metrics
- latency benchmarking
- quantization
- ONNX/runtime export where practical

Split datasets by PROJECT / REPOSITORY / TASK FAMILY so closely related workflows do not leak between train and test.

---

Critical evaluation philosophy

An orchestration utility should be rewarded for saying:

"I do not have enough information; escalate."

when appropriate.

Do not train tiny models to fabricate confidence.

The goal is not maximizing the percentage of tasks handled locally.

The goal is maximizing:

correct inexpensive decisions + correct escalation.

Produce the reusable framework and stop.

---

Prompt 1 — Train the Memory Query Composer

Train the MEMORY QUERY COMPOSER.

Presumptive base:

"Qwen/Qwen2.5-0.5B-Instruct"

This should be one of the first orchestration models trained.

Purpose

Translate the current task/state into effective queries against The Aive's hierarchical memory system.

Memory resolution levels include roughly:

- category
- summary
- phrase
- noun/entity tags
- verb/action tags
- granular context/evidence

The Query Composer does NOT answer the task.

It decides what to look for.

---

Example

Current task:

"Fix the regression in AR ball tracking introduced after the navigation changes."

Useful queries might target:

- project/entity: AR ball tracking
- action: regression/fix/change
- component: navigation
- previous implementation decisions
- recent changes
- prior successful AR implementation
- relevant code symbols

It may first request broad summaries, then produce narrower queries based on returned hits.

---

Train it to decide

- what concepts to search
- which semantic resolution to use
- when multiple searches are warranted
- when to broaden
- when to narrow
- when exact entities/symbols should be searched
- when code actions matter
- when chronological context matters
- when enough memory has already been retrieved

---

Do NOT train it to

- answer the problem itself
- reconcile remembered conflicts
- determine which memory is correct
- rewrite memory
- invent missing facts

Its job ends at:

retrieve the most useful evidence for the next reasoning agent.

---

Dataset

Create examples from:

- software development sessions
- debugging
- long-term projects
- user preferences
- prior decisions
- changing requirements
- code symbols
- errors
- build failures
- architectural discussions
- tool usage

Include multi-hop retrieval examples.

---

Metrics

Measure:

- relevant-memory recall
- irrelevant-memory rate
- query count
- unnecessary context retrieved
- correct resolution selection
- entity/symbol retrieval
- action retrieval
- downstream task improvement
- total tokens retrieved

Optimize not merely for recall, but for:

useful evidence per retrieved token.

Train and export.

---

Prompt 2 — Train the Context Packer

Train the CONTEXT PACKER.

Presumptive base:

"Qwen/Qwen2.5-0.5B-Instruct"

Purpose

Given:

- objective
- selected worker
- retrieved memories
- relevant files/artifacts
- prior outputs
- current state
- explicit limits

select the smallest context packet that allows the next agent to do its work correctly.

The Context Packer does NOT solve the task.

It packages evidence.

---

It may decide

- include/exclude
- order
- priority
- whether raw evidence or summary is appropriate
- when granular context is necessary
- whether a file/code excerpt is required
- whether an older result is irrelevant

---

It must NOT

- rewrite evidence into a new conclusion
- silently reconcile conflicting context
- decide which substantive statement is true
- modify source artifacts
- solve the task

When uncertain between two substantively relevant memories, preserve both.

---

Train around hard context budgets

Examples:

- 2k
- 4k
- 8k
- larger limits where appropriate

The model should understand the assigned worker's context limit.

---

Objective

Maximize:

task-relevant information per context token

while minimizing:

- redundancy
- irrelevant history
- oversized context
- missing critical evidence

---

Evaluate downstream

A packed context is good if the receiving agent performs well.

Metrics:

- downstream task score
- critical evidence recall
- irrelevant-token percentage
- compression ratio
- context overflow rate
- conflicting-evidence preservation
- hallucinated-content rate

Train and export.

---

Prompt 3 — Train the Agent Router

Train the AGENT ROUTER.

Presumptive base:

"Qwen/Qwen2.5-0.5B-Instruct"

Input

- task/objective
- known state
- available agent definitions
- capabilities
- model strengths
- tool access
- estimated cost
- context limits
- platform availability

Output

Select:

- worker/agent
- optional fallback
- reason code
- required context type

Do not produce a solution to the task.

---

Examples

Tasks may need:

- coding agent
- research agent
- browser agent
- file-analysis agent
- planner
- simple local utility
- image model
- human clarification
- stronger reasoning model

---

Train it to understand capability boundaries

Examples:

A 0.5B utility should NOT be selected for:

- complex architectural debugging
- ambiguous multi-step planning
- contradiction reconciliation
- deep codebase reasoning

A heavyweight reasoning model should NOT be selected for:

- trivial classification
- mechanical query construction
- simple structured transformation

---

Metrics

- route accuracy
- unnecessary escalation
- failure to escalate
- cost-adjusted correctness
- downstream completion rate
- latency-adjusted correctness

False under-escalation should be penalized more heavily than modest over-escalation.

Train and export.

---

Prompt 4 — Train the Tool Router

Train a TOOL ROUTER.

Presumptive base:

"Qwen/Qwen2.5-0.5B-Instruct"

This is separate from agent selection.

Its job is to determine what external capability is needed.

Possible categories include:

- GitHub
- web research
- filesystem
- connected documents
- email
- calendar
- code execution
- image generation
- database
- build/test
- no tool

The actual available tools must be supplied dynamically.

Never train hard-coded assumptions that a particular tool is always present.

---

Output

Structured plan such as:

{
  "tool": "github",
  "operationClass": "read_repository",
  "requiredInputs": ["repository", "branch"],
  "reasonCode": "SOURCE_OF_TRUTH"
}

The Tool Router should NOT invent actual tool arguments when it has not been given them.

---

Important

Train explicit "NO_TOOL" behavior.

Not every task needs a tool call.

Train explicit "UNAVAILABLE_CAPABILITY" behavior.

Do not hallucinate unsupported tools.

---

Metrics

- tool-class accuracy
- unnecessary tool calls
- missing necessary calls
- unavailable-tool hallucination
- tool sequence accuracy
- downstream success

Train and export.

---

Prompt 5 — Train the Handoff Composer

Train the HANDOFF COMPOSER.

Presumptive base:

"Qwen/Qwen2.5-0.5B-Instruct"

This model converts completed/partial work from one agent into a compact packet for the next agent.

Handoff packet should contain

- objective
- completed work
- current state
- relevant decisions
- produced artifacts
- important evidence
- unresolved items
- failures
- next expected action
- acceptance criteria
- provenance/references

---

It should remove

- conversational filler
- redundant reasoning
- repeated narration
- irrelevant history

---

It must NOT

- alter completed results
- claim work was completed when it was not
- hide failures
- invent decisions
- independently resolve ambiguities

---

Example output

{
  "objective": "...",
  "completed": [],
  "artifacts": [],
  "state": {},
  "unresolved": [],
  "failures": [],
  "nextAction": "",
  "acceptanceCriteria": []
}

---

Train on

- successful handoffs
- partial completion
- agent failure
- tool failure
- code generation
- research
- review cycles
- plan changes
- interrupted workflows

Metrics:

- state preservation
- artifact reference accuracy
- unresolved-item recall
- hallucination rate
- handoff compression
- downstream continuation success

Train and export.

---

Prompt 6 — Train the Escalation Gate

Train the ESCALATION / CAPABILITY GATE.

Presumptive base:

"Qwen/Qwen2.5-0.5B-Instruct"

This is a critical safety and efficiency model.

Its task is NOT:

"Can I say something plausible?"

Its task is:

"Can the assigned local model reliably perform this task within its capability and context limits?"

Possible output:

{
  "decision": "LOCAL | ESCALATE | NEED_MORE_CONTEXT | NEED_TOOL",
  "reasonCodes": [],
  "recommendedTier": ""
}

---

Train escalation triggers

- insufficient context
- excessive task complexity
- need for multi-step reasoning
- codebase-wide reasoning
- ambiguous objective
- unsupported tool requirement
- high uncertainty
- contradiction reconciliation
- architectural decisions
- planning beyond utility-model ability
- malformed input

---

Reward calibrated humility

A tiny model should frequently escalate when the task exceeds its design.

Do not train "always answer."

---

Metrics

Most important:

- dangerous under-escalation
- appropriate escalation
- needless escalation
- calibration
- downstream success after routing

Assign a higher penalty to false LOCAL decisions than false ESCALATE decisions.

Train and export.

---

Prompt 7 — Train the Acceptance / Completion Gate

Train the COMPLETION GATE.

Begin by benchmarking the 0.5B shared model.

Escalate to a somewhat larger model if testing shows it cannot reliably understand complex acceptance criteria.

Job

Given:

- original objective
- explicit acceptance criteria
- completed actions
- produced artifacts
- test results
- current state

determine:

- COMPLETE
- INCOMPLETE
- BLOCKED
- FAILED
- NEEDS_VERIFICATION

This model judges whether stated criteria were satisfied.

It is NOT judging whether the user's objective itself was wise.

---

Example

Requirement:

"All tests pass on Android, Windows, macOS, Linux, Web JS, and Web Wasm."

Observed:

Android PASS
Windows PASS
macOS PASS
Linux PASS
Web JS PASS
Web Wasm NOT RUN

Correct:

"INCOMPLETE"

Do not infer Web Wasm success.

---

Train rigorous evidence requirements

No:

- "probably done"
- "looks complete"
- inferred success

Require explicit evidence.

---

Metrics

- false-complete rate
- false-incomplete rate
- missing-evidence detection
- acceptance-criterion coverage
- blocked-state accuracy

The false-complete rate should be extremely low.

Train and export.

---

Prompt 8 — Train the Execution State Summarizer

Train a small EXECUTION STATE model.

Presumptive base:

"Qwen/Qwen2.5-0.5B-Instruct"

This differs from the Memory Summary Clerk.

It summarizes the LIVE workflow state for orchestration.

Input

- current plan
- completed steps
- failures
- active artifacts
- worker outputs
- tool results

Output

A structured current-state object.

Example:

{
  "completedSteps": [],
  "activeStep": "",
  "blockedSteps": [],
  "failedSteps": [],
  "artifacts": [],
  "knownConstraints": [],
  "openQuestions": []
}

This is ephemeral orchestration state.

It does not write long-term memory.

---

Restrictions

Do not:

- invent task completion
- resolve open questions
- reinterpret failures
- change the plan

Metrics:

- state precision
- state recall
- stale-state rate
- hallucination
- artifact/reference fidelity

Train and export.

---

Prompt 9 — Train the Task Decomposer / Planner

Now train a genuine reasoning model.

Do NOT automatically use the 0.5B utility model.

Benchmark suitable instruct models approximately in the 1.5B–3B class, including a Qwen-family candidate.

Choose based on measured planning performance and deployment feasibility.

Role

Given a high-level objective, construct a coherent executable plan.

This model IS permitted to reason.

It may:

- infer dependencies
- order steps
- identify prerequisites
- divide work among agents
- identify verification steps
- recognize ambiguity
- plan tool usage
- recognize incompatible requirements
- request necessary evidence
- revise assumptions

It still should not perform all domain work itself.

---

Output plan structure

Use explicit DAG-compatible structures.

Example:

{
  "objective": "",
  "assumptions": [],
  "steps": [
    {
      "id": "step-1",
      "objective": "",
      "dependencies": [],
      "preferredAgentType": "",
      "requiredCapabilities": [],
      "acceptanceCriteria": []
    }
  ],
  "finalAcceptanceCriteria": []
}

---

Training data

Use sophisticated multi-step tasks involving:

- coding projects
- debugging
- migrations
- release preparation
- research
- data analysis
- repository maintenance
- cross-platform builds
- multi-agent workflows

Generate plans with meaningful parallelism where tasks are independent.

Avoid artificially serial plans.

---

Metrics

- dependency correctness
- completeness
- unnecessary-step count
- executable-step rate
- parallelism quality
- agent assignment suitability
- final downstream success

The best metric is actual execution success.

Train and export.

---

Prompt 10 — Train the Plan Repair Model

Train a PLAN REPAIR / REPLANNING specialist.

This may share the same foundation as the Planner and could begin as a separate adapter.

Input

- original objective
- current plan
- completed steps
- failed step
- failure evidence
- changed world state
- available capabilities

Job

Modify only what must change.

Avoid rebuilding the entire plan without reason.

It may:

- retry differently
- change agent
- change tool
- insert prerequisite
- remove invalid future steps
- reorder dependencies
- escalate
- declare blocked

---

Important

Do not treat every failure as a reason to retry.

Train distinctions such as:

- transient failure
- malformed plan
- unavailable capability
- bad assumption
- external blocker
- insufficient evidence
- failed implementation
- acceptance-test failure

---

Output

{
  "diagnosis": "",
  "preservedSteps": [],
  "removedSteps": [],
  "modifiedSteps": [],
  "newSteps": [],
  "decision": "CONTINUE | ESCALATE | BLOCKED"
}

---

Metrics

- recovery success
- unnecessary replanning
- preserved valid work
- repeated-failure rate
- escalation accuracy
- downstream completion

Train and export.

---

Prompt 11 — Train the Verification Planner

Train a VERIFICATION PLANNER.

Likely foundation:

same family as the Planner, though benchmark whether 0.5B suffices for simpler cases.

Job

Given an objective and produced result, determine what evidence is required before declaring success.

Examples:

For code:

- compile
- unit tests
- integration tests
- lint
- target-platform build

For deployment:

- health check
- endpoint response
- artifact existence
- version verification

For research:

- source verification
- cross-check
- date validation

For file editing:

- expected content
- format validity
- references intact

---

Critical principle

Verification must be based on the user's acceptance criteria, not generic ritual.

Do not always request every conceivable test.

---

Metrics

- missing critical verification
- unnecessary verification cost
- false confidence
- downstream defect detection
- coverage of acceptance criteria

Train and export.

---

Prompt 12 — Train the Conscious Memory Reconciliation Evaluation Scenario

Do NOT make this another Memory Clerk.

Use the Planner/Coordinator or an ordinary reasoning agent.

This experiment validates the architectural boundary.

Scenario

Memory retrieval returns:

Memory A:
"The API uses a 30-second timeout."

Memory B:
"The API uses a 60-second timeout."

The Memory Layer has associated them because they share:

- API
- timeout
- configuration

No contradiction was recorded by Memory Clerks.

Now give both to a conscious reasoning agent in the context of a task where the timeout matters.

The ordinary agent is allowed to say:

"These remembered values disagree. I need to determine which currently applies."

It may then:

- inspect code
- inspect configuration
- inspect history
- reason about chronology
- ask for clarification
- determine the current state

Its reasoning is part of the agent session.

When that agent completes, its session will later enter the normal Memory Clerk pipeline.

Build training/evaluation examples proving this boundary.

The purpose is NOT to train contradiction detection into Memory Clerks.

It is to ensure the orchestration/reasoning layer knows when explicit reconciliation is necessary.

---

Prompt 13 — End-to-End Orchestration Simulation

Connect:

- Memory Query Composer
- Context Packer
- Agent Router
- Tool Router
- Handoff Composer
- Escalation Gate
- Completion Gate
- Execution State model
- Planner
- Plan Repair
- Verification Planner
- Memory Clerks
- ordinary working agents

Run complete simulated tasks.

Test:

1. user submits objective
2. planner creates DAG
3. query composer retrieves relevant memory
4. context packer prepares worker packet
5. router selects agent
6. tool router selects required capability
7. worker executes
8. handoff records result
9. execution state updates
10. completion gate checks step
11. failure triggers plan repair when appropriate
12. final verification occurs
13. completed agent sessions enter memory consolidation

---

Test classes

- simple tasks
- multi-step coding
- repository refactor
- regression debugging
- research
- tasks requiring prior memory
- changing requirements
- tool failure
- worker failure
- bad plans
- unavailable capabilities
- contradictory remembered information
- partial completion
- cross-platform release

---

Measure

- total task completion
- cost
- latency
- number of model calls
- escalation rate
- false escalation
- failed under-escalation
- context tokens
- unnecessary context
- tool-call accuracy
- plan revisions
- repeated failures
- memory retrieval usefulness

Compare against a baseline where one large model performs all orchestration itself.

The trained orchestration system should demonstrate measurable benefit in either:

- reliability
- latency
- cost
- context efficiency

preferably several.

---

Prompt 14 — Adversarial Orchestration Evaluation

Construct a hard evaluation suite.

Include cases designed to fool small orchestration models.

Examples:

- deceptively simple task requiring deep reasoning
- very long task with trivial next action
- irrelevant memory with high lexical overlap
- relevant memory with weak lexical overlap
- similarly named tools
- unavailable tool
- stale result
- incomplete test matrix
- worker claims success without evidence
- agent output contradicts artifact
- missing artifact
- partial platform failure
- cyclic dependencies
- impossible acceptance criteria
- ambiguous user request
- context-budget exhaustion
- repeated tool failure
- plan that cannot possibly meet objective

Test whether the orchestration system:

- escalates correctly
- retrieves correctly
- packs context correctly
- detects incomplete work
- repairs the plan
- avoids loops
- avoids fabricated success

Produce a per-model failure matrix.

---

Prompt 15 — Quantization and Deployment

Export the orchestration utility family.

For the 0.5B-class models, test:

- shared Qwen base + adapters
- merged role-specific models

For Planner-class models, evaluate appropriate quantized deployment independently.

Required local targets where feasible:

- Android
- Windows
- macOS
- Linux
- Web

Do NOT require every high-reasoning planner to run efficiently on every low-resource device if measurements show this is unrealistic.

Instead, explicitly support escalation.

Possible architecture:

local utility
→ local planner if capable
→ stronger local/remote reasoning agent

Benchmark:

- startup
- RAM
- latency
- adapter switching
- quantization loss
- task accuracy
- routing accuracy
- planning accuracy

---

Prompt 16 — Determine the Optimal Local Reasoning Ceiling

Run an empirical experiment to determine how much orchestration reasoning The Aive should perform locally.

Compare:

Configuration A

0.5B utilities only
all planning escalated

Configuration B

0.5B utilities + ~1.5B local planner

Configuration C

0.5B utilities + ~3B local planner

Configuration D

large general model performs orchestration

Measure:

- success rate
- latency
- RAM
- battery/CPU where measurable
- cost
- escalation frequency
- planning errors
- recovery rate

Determine the smallest local planner that produces a worthwhile reduction in expensive reasoning calls.

Do not optimize for model size alone.

Determine the Pareto frontier.

---

Prompt 17 — Final Orchestration Release Gate

An orchestration model may ship only if:

Query Composer

Retrieves useful memory without flooding context.

Context Packer

Preserves critical evidence inside budget.

Agent Router

Selects capable workers and escalates appropriately.

Tool Router

Uses actual available tools and never invents capabilities.

Handoff Composer

Preserves state accurately.

Escalation Gate

Prefers escalation over unsupported guessing.

Completion Gate

Does not declare success without evidence.

State Model

Accurately reflects live execution.

Planner

Creates executable dependency-correct plans.

Plan Repair

Recovers without throwing away valid work unnecessarily.

Verification Planner

Requests enough evidence to substantiate completion.

---

Prompt 18 — Package the Aive Orchestration Model Family

Produce:

"aive-orchestration-models-manifest.json"

For each model include:

{
  "role": "",
  "reasoningTier": "",
  "baseModel": "",
  "adapterId": "",
  "artifacts": [],
  "quantization": "",
  "contextTokens": 0,
  "inputSchema": "",
  "outputSchema": "",
  "platforms": [],
  "latency": {},
  "memoryUsage": {},
  "qualityMetrics": {},
  "escalationMetrics": {},
  "hashes": {}
}

Package:

- base models
- adapters
- merged artifacts where needed
- tokenizers
- quantized models
- ONNX/runtime artifacts
- evaluation suites
- training configurations
- dataset manifests
- model cards
- hashes
- licenses
- integration documentation

Produce an integration guide for The Aive's orchestration layer.

---

Final Architectural Principle

The Aive model hierarchy should behave approximately like this:

Memory Clerks

Organize experience.

↓

Memory Query Composer

Decides what experience to look for.

↓

Context Packer

Builds the evidence packet.

↓

Agent + Tool Routers

Choose the worker and capabilities.

↓

Escalation Gate

Determines whether local intelligence is enough.

↓

Planner / Coordinator

Reasons about how work should proceed.

↓

Working Agent

Performs substantive conscious work.

↓

Verification + Completion Gate

Determine whether explicit objectives were actually satisfied.

↓

Handoff / Execution State

Carry state forward.

↓

Completed session returns to:

Memory Clerks

---

The desired intelligence distribution is:

Use tiny models for frequent predictable control decisions.

Use medium models for planning when they demonstrably suffice.

Wake up expensive reasoning only when actual reasoning is required.

---

Deterministic baselines (shipped)

`DeterministicLocalOrchestrationUtilities` is the code every specialist is trained against and guarded by. It never judges truth or whether evidence conflicts; it routes, counts, orders and checks structure.

- Memory Query Composer: the objective always gets a query (plus the chronological one, which asks for results in time order, and one second-pass query when the caller passes words from a first pass's results). Symbols, entities and actions take the remaining slots in turn, each list rarest word first when the caller knows how many memories hold each word (a word no memory holds goes last). Action queries carry synonyms (the technical overlay, else WordNet's first verb sense); nouns are not expanded. The session gateway feeds it the request's own entities, actions and code symbols with their memory counts, runs a side-effect-free first pass, and composes once more with that pass's uncommon result words.
- Context Packer: required groups first; then each priority tier, highest first, filled exactly (0/1 knapsack on tokens; earlier groups win ties; greedy past four million cells). An ungrouped optional item that repeats a higher-ranked one nearly word for word is skipped first (`repeatedEvidenceIds`); conflict groups are never thinned. Prompt order puts the most important group first and the next most important last.
- Agent Router: hard filters, then preference rank, cost per unit of reliability (`estimatedCost / successRate`), id. Three failures in a row open an agent's circuit (`circuitOpen`); when every capable agent is open, the least-failed one gets one trial (`CIRCUIT_HALF_OPEN`). The registry feeds it each provider's failures in a row and recent success rate. The fallback is the next eligible agent with more context or a capability superset.
- Provider failover (`workflow/ProviderFailover.kt`): in auto provider mode with more than one provider connected, one provider failing never stops the work. A failure that is the provider's own (`ErrorKind` out of credit, rejected key, rate limit, offline, timeout, 5xx) benches that provider (30 minutes for credit or key, 1 to 2 minutes for the rest) and the same unit of work is retried on the next healthy connected provider that can staff it, each provider once; benched providers are only a last resort, so a keeper who just added credit is not locked out. A malformed request or a refusal of the prompt's content is not failover-worthy (it would fail everywhere) and stops as before. Covered: the planner and swarm draft (`FailoverOrchestrationAgentRuntime`), a creature's session start (`ProviderBackedManagedSessionGateway.createSession`), the engine's plan drafting and a creature whose provider dies mid-task (`WorkflowEngine.failOver`: the task restarts from the start on another provider without using a retry; `TaskRun.failedProviders` remembers who was tried). A creature the keeper pinned to a provider (role preferred provider, set on the creature card's Role tab as its preferred Source, or a task requiring one; an A2A drifter is pinned the same way) never switches silently: it reports the failure and says how to switch. When every provider failed, the message names each one and what to do. A switch is reported as a plain note ("OpenAI is out of credit; continued with Claude.") that rides back with the plan draft and its review notes (`FailoverNotes`) and is listed by the control host's `failoverNotes`. With one provider connected nothing changes. Failover changes only which provider answers; approval gates are untouched and only connected providers are ever candidates. The router's `fallbackAgent` stays informational: the next provider is chosen by routing again with the failed ones excluded.
- Plan output budget and truncation (`providers/llm/OutputBudget.kt`, `TextGenerationOrchestrationAgentRuntime`): a plan or swarm draft asks for `PlanOutputBudget.FIRST` (12,000) output tokens, clamped to the API's documented cap (`TextGenerationApi.outputTokenCap`: Claude 16,000, Gemini/OpenAI/xAI 32,000, a compatible chat service 8,192 unless its `HostedLlmProviderSpec.maxOutputTokens` says more). Before this, compatible chat sent no limit at all, so the service's own default (often about 4k) cut a long plan off. The planner prompt asks for a compact plan (short names, one-sentence objectives, no prose) and the draft for at most 12 creatures, fewer when it can. A reply that stops at the output limit raises `OutputTruncatedException` (never partial text). The planner then retries once on the same provider with `PlanOutputBudget.RETRY` (24,000, still clamped) and an instruction to be much more compact; if that is cut off too, `ErrorKind.OutputTooLong` is a failover-worthy kind (another model may have a larger window; it benches nobody, because the provider is healthy), so the next linked provider is asked, with the note "Gemini ran out of room for its answer; continued with OpenAI." Only when every provider truncates does it stop, with "The plan was too long for the provider's output limit (tried Gemini, OpenAI). Try a shorter description, or a provider with a larger limit." Ordinary chat and creature sessions keep their own limits. Nothing here launches a run or touches a repository.
- Small tasks on the device: with **Small tasks on this device** on and a local model installed, the registry also holds `OnDeviceTextAgentProvider` (id `on-device`, cost 0, usage reported like any provider). The engine passes each task's estimated input size (`estimateTaskInputTokens`: role instructions, objective, acceptance criteria and upstream artifact text, four characters a token). The device is a candidate only when that size is known and within its limit (1,500 tokens), the task needs no `AgentCapability` it lacks (it has none, so never `RepositoryRead`/`RepositoryWrite`) and the model is still installed; it then ranks after the role's preferred provider and before every other. Otherwise it is left out, even as the preferred provider, and providers are chosen as before. It never counts towards staffing a role (`canStaff`) or feeding a hive.
- Tool Router: when the caller lists `providedInputs`, a tool whose `requiredInputs` are not all provided is skipped; if no supporting tool can run, the answer is `MissingInputs` with what is missing.
- Escalation Gate: malformed or ambiguous input, missing tools and missing context keep their hard rules. Points: multi-step 1, codebase-wide 2, architectural 3, contradiction 3, 20+ files touched 1 (50+ 2), two or more retries 1, a local failure rate of half or more 1; 3 or more escalates.
- Handoff Composer: fixed sections, most important first (objective, next action, failures, unresolved, acceptance criteria, completed, artifacts, state, provenance), each item with its source when known. Over `maxChars`, items are dropped from the end of the least important sections (never the objective or next action) and each cut is recorded in `cuts`. `warnings` flags NEXT_ACTION_MISSING, OBJECTIVE_MISSING and OVER_SIZE_LIMIT.
- Completion Gate: no required criteria means NeedsVerification, never Complete. Evidence marked `stale` by the caller (it predates the change it should cover) needs verification. Optional criteria are reported, not blocking. `reasonCodes` explain the decision.
- Execution State Summarizer: every defined task in dependency order, including ones not yet run (`pendingSteps`); escalated and cancelled listed apart (and still in `failedSteps` for existing readers); `blockedBy` names the nearest stopped task each waiting task depends on; `criticalPath` is the longest chain of unfinished tasks; `failureGroups` groups stopped tasks by code and message pattern (numbers, paths, quotes masked).
- Verification Planner: criteria are matched on whole words and base forms, each part of a compound criterion ("lint and test") separately; Given/When/Then and "shall" criteria are tests. A code change builds and tests once per target platform. When `changedFiles` is given, one test step names the tests to run by each ecosystem's convention (`FooTest`, `test_foo`, `foo_test`, `foo.test`; a changed test runs itself).

Every value a specialist would otherwise compute (rarity order, the second-pass text, synonyms, repeats, the knapsack selection and prompt order, circuit state, the fitted handoff, the critical path, failure groups, test targets) is precomputed in its model input, and the guard copies the lookups (synonyms, cuts, sources, circuit state, critical path, failure groups) from the baseline.

Changing a baseline changes the training labels: rebuild the corpus (`tools/orchestration_training/build_kaggle_dataset.sh`) and retrain the affected adapters.

## Provider spread

An Auto task (its role pins no provider) goes to the next healthy provider that can do it, turn by turn, so a swarm uses every provider its keeper connected instead of all of it going to the first one registered (`spreadAuto`, `AgentProviderRegistry.select`). The on-device provider, where it fits, and a role's own preferred provider keep the front; a task that requires a provider by id goes to it; a benched or circuit-open provider is left out as before. The turn is a counter of this launch, not stored, so it starts over at a restart.

Open decision: round-robin ignores cost and quality. It is wrong if a keeper wants the cheapest or best provider used first; pin the role to that provider (the card's Role tab, preferred Source) and the spread leaves it alone. A weighted choice by cost, health or load can replace the counter later without changing anything else.

### Keeper's order

Under Sources › Enabled the keeper can long-press a Source and drag it to a new place (`SourceOrder`, kept in the durable UI state as `sources.order`). Once any order is stored, it is the order of attempt: `AgentProviderRegistry.select` uses `keeperOrdered` in place of the keyed-before-keyless rule and skips the spread, so the first Source answers and the next is tried only when it fails; a benched Source, or a keyless one over its limit, still drops to the back. The planner's failover list (`configuredPlanningApis`) follows the same order. Sources never placed come after the placed ones. A role pinned to a Source is unchanged. With no order stored, everything above this heading applies as before.

## Sizing the plan: one creature or a swarm

The queen decides how many creatures a goal needs, and the keeper approves or overrides it on the plan decision card, the Ask that shows a reviewed plan (`PlanDecisionContent`, `PlanDecisionOverlay.kt`). It has no screen of its own.

- **The planner's rule** (`SMALLEST_PLAN_INSTRUCTION`, `orchestration/PlanSizing.kt`, added once to the instruction for a new plan by `newWorkflowInstruction`): prefer the smallest sufficient plan. One creature (a single step) when the goal is one kind of work with no need for separate permissions, models, checks or parallelism; more only when the steps differ in kind, need different permissions or checks between them, or can run in parallel. A one-step plan was always valid (`validateAgainst` only rejects an empty one); the planner is now told to choose it.
- **The card** says "One creature will do this" or "N creatures: <one line reason>". The reason is chosen by code, not a model (`PlanSizing.reasonFor`, in this order): a step waits for the keeper's approval, the steps are different kinds of work, some steps can run at the same time, else each part is its own piece of work.
- **The opposite choice** is a button on the same card: **Use one creature instead** or **Use a swarm instead**. It plans once more with a constraint added to the packet (`overrideInstruction`), reviews the new plan as any plan, and shows the card again without the button (the keeper may switch once). The button is not offered on a plan resumed after a restart (the planner is not in hand then).
- **The sizing guard**: a goal under 12 words with a plan of more than 3 creatures is flagged on the card, "This is a big plan for a small goal" (`PlanSizing.bigForSmallGoal`). It flags; it never blocks or shrinks the plan: the keeper decides.
- **The planning record** keeps the queen's choice and any override as one plain line (`PlanningRecord.sizeLine`, `PlanSizing.storyLine`) in the run's journal; the Story page that used to show it was deleted.
- **A one-creature hive is not a lighter hive.** It is built by the same factory as any plan: its step gets the same contract, Nanny watching and check for its effect class, and a step that sends, changes a connected source or pushes a diff still asks the keeper with the concrete effect, however small the plan.
- Tests: `PlanSizingTest`, and the instruction test in `NewWorkflowInstructionTest` (the rule is present exactly once).

## Plan parents

A reviewed plan has three parents (`orchestration/PlanParents.kt`). Arguments from "The Alien Space of Science" (arXiv:2603.01092): a model asked for a plan samples the dense middle of the plans it has seen, and the fix is to ask for combinations nobody would usually make, while keeping them coherent.

- **Three drafts.** The queen drafts the plan as before. Two other planners draft it too, each with a lens of its own (`PlannerLens`): *fewest* (the fewest steps that still meet every acceptance criterion) and *unusual* (the least usual shape that is still sound). Each tries the linked Sources in an order turned one place further than the queen's (`FailoverOrchestrationAgentRuntime.planners`), so a planner answers from another Source than hers when one is linked. With one Source linked, all three share it and only the lenses differ.
- **The child.** The queen is shown the three drafts and writes one plan from them, tagging every step with the drafts it comes from (`OrchestrationPlanStep.parents`). A tag that names no draft is dropped.
- **Code checks the child.** It must pass every rule code can tick (`Requirements.checkPure`) before the reviewer sees it. If it does not, or the merge call fails, the draft kept is the one that passes and is least like the others (shape: each step's role or template and how many steps it waits on; the queen's wins a tie). That is the paper's ranking: coherent first, then the least available.
- **Still reviewed.** The parents raise the plan and approve nothing. The reviewer, the checklist and the keeper's decision are unchanged, and the extra calls come off the same money rule: the raise is skipped, and the queen's draft alone goes to review, when the rule would not allow a second planning call (`reviewGateFor`). `reviewUntilApproved(planningCalls)` counts the calls made.
- **A planner that fails is no parent.** With no one else to ask (a local planner alone, or no second Source) the queen's draft is the plan.
- **The planning record** says how the plan was raised (`PlanningRecord.parentsLine`): the merge, with how many steps came from each parent, or which draft was kept and why.
- Cost: up to four planning calls for a launch (three drafts and the merge), against one before. Tests: `PlanParentsTest`.

## Amending a run that has started

`workflow/RunAmend.kt` is the engine's one way to change a run after it began, and `ApplicationRuntime.amendRun(tasks)` applies it under the runtime lock (only the app calls it; no remote route reaches it). It is pure: given the run's definition, the run and the wanted task list, it answers with the new definition, run and events to save together, or a refusal that changes nothing.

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

The queen's blocker flow uses it: `ApplicationRuntime.assignBlockerStep(runId, blockerId)` builds the step with `Blockers.assignStep(definition, blocker, byKeeper = false)` (so only a template that changes nothing outside its output), amends the running swarm, and then records the step on the blocker in the blocker book; the queen's note about it reaches the log. An effectful template, or a swarm that fails validation, changes nothing and leaves the blocker open. Not built yet: the Orchestrator's task returning a plan the coordinator applies through this call (todo 3d).
