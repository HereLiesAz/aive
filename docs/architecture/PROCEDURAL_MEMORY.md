> **Superseded where it conflicts with [Memory-for-agents.md](../Memory-for-agents.md) and the owner's model: memory is not a tool; the only command is a bare `/remindme`; keyword clouds arrive by themselves in the agent's thinking and chat and go deeper the longer it lingers; recall is gist, never exact; a contradiction is reasoned out loud and its resolution is condensed like everything else.** Contradicted here: the Candidate, Tested, Active, Quarantined, Revoked lifecycle and promotion (§5 and §6; retired by [HABITS_AS_MEMORY.md](HABITS_AS_MEMORY.md)), the status text that execution, promotion and automatic recall are not implemented (habits are offered as facts in the prompt, never executed), and any agent-called recall of procedures.

# Aive procedural memory: reflexes, habits, and contextual-memory integration

Status: **Architecture proposed; non-executable procedure definitions, contextual provenance filtering, opt-in redacted executor receipts, durable per-workflow SQL storage (`SqlProcedureStore`, wired on Android, desktop and web, with an in-memory fallback in the browser) and keeper-gated role-instruction proposals (§10), and provenance-checked provisional reflex/habit candidate extraction with typed symbolic operation binding implemented.** Execution, promotion, automatic recall and duplex procedure exchange are not implemented. This design extends the normative [Memory-layer](../Memory-layer.md), [Memory Banking and Attention](MEMORY_BANKING_AND_ATTENTION.md), [GRIP](GRIP.md), [Role Execution Sources](ROLE_EXECUTION_SOURCES.md), and [Duplex MCP](DUPLEX_MCP.md) contracts. It does not change their existing authority boundaries.

> **The world has no panel for this yet.** The Habits panel (Approve, Revoke, add to a hive) and the creature's Mind tab list of proposed role-instruction edits left with the old screens (consolidation C1, 0.91). The engine is wired: habits form, `HabitReplayHost.planner` is handed to the runtime, `/habit` lines are read, and `RoleInstructionProposalsHost.ledger` collects proposals from the live run (`App.kt`). But nothing in the world lets the keeper approve a habit or apply a proposal today, so no habit replays and no proposal is applied. Habits return in the Memory panel and proposals in the Evolve panel (both planned; `tasks/consolidation-plan.md`). Where the text below names those panels or tabs, read them as that planned form.

> **Amended by section 11 (habit replay).** The default is no longer offer-only. The owner's purpose: habits bypass token use on repetitive tasks. A formed text habit (a read-only repeat) replays with no model call and needs no approval. A habit with effects is added as ordinary workflow steps, each behind a human-approval task, until the keeper approves that habit's continued use; the keeper can turn that off again at any time. Every invariant in section 9 still holds.

> **Amended by [HABITS_AS_MEMORY.md](HABITS_AS_MEMORY.md).** Habits form by consolidation, are corrected through contrast and deliberation, and are overcome by anticipation, instead of being proposed, validated and promoted (§5 and §6 below describe the earlier shape).

## 1. The four pillars

| Pillar | Responsibility | Output |
| --- | --- | --- |
| Recollection | Find relevant episodic/contextual evidence and knowledge by cues, GRIP, and lineage. | Recalled experience and provenance. |
| Consolidation | Organize, associate, summarize, and condense evidence without independent judgment. | Durable contextual memories and evidence graph. |
| Reflexes | Reuse one small, deterministic, verified operation with bounded parameters. | A fast, auditable procedure invocation. |
| Habits | Reuse a versioned sequence/graph of reflexes and governed executor steps with checkpoints. | A resumable, monitored procedure run. |

Reflexes and habits are both **procedural memory**. They are learned *from* episodes and *retrieved with* contextual memory, but only the task/executor layer performs them. An agent can choose a procedure or intentionally fall back to ordinary reasoning. No remembered procedure becomes an instruction or permission by virtue of being recalled.

## 2. Target architecture

~~~text
             Provider agents / workflow tasks / executors
                     |                  ^
       execution receipts + outcomes     | compact procedure references
                     v                  |
             Procedural trace capture   |
                     |                  |
  existing episodes --+--> Contextual memory (GRIP, cues, provenance,
                     |     attention, workflow lineage, consolidation)
                     v                  |
          Candidate reflex / habit extraction
                     |
          Typed normalization and parameterization
                     |
          Independent validation / approval / version promotion
                     |
        Procedural library + immutable blobs + run journal
                     |                       ^
       matching + eligibility               | result / verification
                     v                       |
         Procedure offer --> Policy gate --> Existing task executor(s)
                     ^                       |
                     |                       |
             Aive duplex MCP adapter <------+
                     ^
           Agent-neutral MCPserved broker
                 /mcp/a     /mcp/b
~~~

The duplex server is a **two-party transport**, not a memory store, trainer, or delegated tool executor. Aive attaches one equal peer per explicitly configured pairing. Both peers may propose procedures, challenge assumptions, request independent verification, and share outcomes without making either peer a privileged controller.

## 3. Capture: structured, evidence-bearing traces

Do **not** infer runnable procedures from arbitrary chat, prompts, model thinking, or a summary alone. Capture structured receipts at the actual executor/tool boundary:

- invocation ID, workflow/project/task/role/session identities, executor type and version;
- tool/operation ID, structured arguments after secret redaction, source artifact digest;
- environment fingerprint: platform, tool version, repository/branch constraints, relevant feature capabilities;
- start, result, exit/terminal status, error classification, time, retry policy, side-effect class;
- assertions and postconditions actually checked, acceptance criteria, artifact hashes;
- provenance: episode IDs, source artifacts, task run, reviewer, and any human approval.

Use the existing `MemorySessionObserver` to retain the contextual narrative. Add a separate `ProceduralTraceObserver` around `TaskExecutorIntegration.dispatch/reconcile`, executor results, and explicit provider-tool receipts where supported. `AgentEvent.ArtifactProduced` is supplemental evidence; it is **not** a reliable stand-in for all tool calls or successful verification. Do not claim full provider-tool capture where the provider does not expose structured tool events. **Built (first slice):** the one provider path that does expose them, the MCP tool loop of the text providers, emits `AgentEvent.ActionPerformed` and memory banks it whole as an `Action` part (HABITS_AS_MEMORY.md section 2); this is memory's own capture and is not the opt-in redacted receipt, which stays what feeds `HabitFormation`.

Capture is always on (there is no switch for memory or for habit learning), subject to privacy and data limits. Receipts are kept forever (no cap, no deletion); only the habit read of them is bounded to the newest 1,000 per bank. Secrets, tokens, personal data, stdout with credentials, and unbounded artifacts must not enter macro definitions. Derive only allowed parameter schemas from redacted structured invocations.

## 4. Storage and provenance

Implement a **separate, versioned procedural sidecar store per workflow bank** alongside the existing `MemoryStore` graph. Do not append executable payloads as free-form `MemoryNode` text or widen `MODEL_WRITABLE_RELATIONS`. Sidecar entities:

- `ProcedureDefinition`: immutable `id`, `version`, `kind = Reflex | Habit`, name, short search summary, provenance, content digest, declarative parameter schema, applicability constraints, allowed executor kinds, required capabilities, side effects, steps, verification contract, rollback/compensation reference when applicable.
- `ProcedureStep`: stable step ID, typed existing-executor operation reference, parameter bindings, declared inputs/outputs, bounded branch/loop policy, pre/postconditions, retry/idempotency and checkpoint rules.
- `ProcedureEvidence`: source episode/artifact/run IDs, environment, observed status, verification receipts, independently asserted facts, reviewer/approval records.
- `ProcedureVersionEvent`: append-only `Candidate`, `Validated`, `Active`, `Deprecated`, `Quarantined`, `Revoked` transitions and reasons; no silent code mutation.
- `ProcedureInvocation`: chosen definition digest, bound inputs (redacted), runtime-scoped authorization, task/run context, journaled step status, outputs and measured token/cost/latency results.
- `ProcedureReference`: searchable lightweight catalog entry pointing to the immutable definition in local storage. The model sees its ID, summary, constraints, and estimated value; full scripts do not need to occupy its context.

All executable content is **content-addressed and pinned by digest**. The search index and contextual memory contain addresses and provenance, not a second executable copy. A version is immutable; revisions create new versions. Replay and imports validate schema, integrity, provenance, scopes, and policy *before* becoming selectable.

Scope must mirror `MemoryBanks`/`MemoryLineage`: a workflow writes only its own bank and may refer to ancestor banks. Other project workflows are read-only recollection sources and **cannot silently become executable trusted templates**. Cross-project or remote procedures are imported as untrusted proposals until locally validated and explicitly enabled. Forgetting a source episode invalidates or quarantines dependent procedures; export/import, clear, privacy retention, and merge must include compatible sidecar lifecycle semantics without leaving runnable orphan code.

## 5. Learning and generalization

State machine:

~~~text
Captured trace(s) -> Candidate -> Structurally valid -> Tested -> Active
                                          |                |
                                          v                v
                                       Rejected         Quarantined
                                          ^                |
                                          +-- failure / drift / revoked authority
Active --new evidence--> New version candidate (old version remains addressable)
Active --owner decision--> Deprecated/Revoked
~~~

A **reflex** is exactly one bounded typed operation, usually read-only or otherwise explicitly authorized. A **habit** is an acyclic or bounded-step directed plan composed of reflexes and other governed executor operations. It may branch on typed observable results, not on unconstrained natural-language commands. Unknown cases return control to an ordinary agent. No recursive/unbounded macros, undisclosed shell interpolation, unsandboxed eval, autonomous privilege expansion, or blind retries of mutating steps.

Generalization separates varying arguments from invariants. Multiple successful traces can suggest parameter slots, but similarity or repetition is *not proof* of safety, correctness, or general applicability. The memory clerks may organize and summarize evidence and suggest candidate patterns within their existing no-judgment contract. A normal agent may propose a procedure; deterministic validators, existing task verification, and human/agent approvals establish whether that particular candidate is promoted. A failed validation remains evidence, never silently rewritten as success.

Promotion policy: explicit evidence and version digest, bounded schema, platform compatibility, verified postconditions, current scope/grants, operation classification, reviewer decision (and human approval when the operation requires it). Low-risk reflexes may be eligible for *explicitly configured* auto-invocation; default is **offer-only until the keeper approves that habit at its current version** (section 11). Mutations, remote work, deployments, payments, approvals and permission changes always retain the same approval gate as the underlying task.

## 6. Contextual recall integration

The user objective, task cues, code symbols and contextual evidence continue through `MemoryLayerController`, `MemoryPromptContextProvider`, GRIP and the Context Packer. Add a separate `ProceduralRecallProvider`:

1. Compute lexical/semantic candidates from procedure summaries and source-tag associations, inside the workflow lineage.
2. Check deterministic eligibility: version active, environment/tool version, allowed scope, executor available, parameters bindable, approvals/grants accessible, freshness, side-effect class and revocation state.
3. Rank qualified suggestions by match, verified success in comparable environments, freshness, measured net token saving, and failure risk. Never promote a version solely because an untrusted peer claims success.
4. Offer at most a few compact references to the active agent, e.g. `proc:android.verify-build@3`, an input schema and a one-sentence verified-use summary. Expand the full definition **only at trusted invocation time**, not when composing the model prompt.
5. The agent chooses `invokeProcedure(ref, arguments, taskContext)` or conventional reasoning. The procedure service resolves the immutable digest, re-evaluates authorization and preconditions, then delegates each step to existing executor integrations.

This is a **parallel recall lane**, not a replacement for the Attention Deficit Dial or contextual memory: contextual recall can surface conflicts/provenance; procedural recall answers *how might I perform this class of task?*. No new permanent prompt preamble, no hidden programmatic reminder behavior, and no automatic macro dispatch from a GRIP result. A short catalog is budgeted against the same overall provider context budget.

## 7. Duplex MCP as a procedural collaboration bus

Reuse MCPServed's current `duplex_send/receive/ack/status` and SSE notifications via Aive's `DuplexMcpPeer` and task-scoped attachment. Treat `body` as a versioned **application payload**, never raw instructions implicitly handled by `DuplexManagedSessionBridge`:

~~~json
{
  "schema": "aive.procedure.v1",
  "type": "procedure.review.requested",
  "messageId": "local-durable-id",
  "conversationId": "review-123",
  "macroRef": "proc:android.verify-build@3",
  "digest": "sha256:...",
  "workflowRunId": "source-workflow",
  "taskRunId": "source-task",
  "payload": {
    "summary": "Review applicability and verified checks",
    "evidenceRefs": ["artifact:..."]
  }
}
~~~

Initial event types: `procedure.candidate.proposed`, `procedure.review.requested`, `procedure.review.result`, `procedure.invoke.proposed`, `procedure.run.started`, `procedure.run.checkpoint`, `procedure.run.finished`, `procedure.failure.reported`, `procedure.version.revoked`. Request/response is for **short-lived proposal acceptance**, not a promise a multi-step run finished. Completion and progress arrive as events with `conversationId`/`messageId` correlation. Both peers may initiate any proposal.

Routing MUST distinguish an ordinary peer chat message from a typed `aive.procedure.v1` payload. The latter is parsed into a restricted procedural inbox before any provider message forwarding. An MCP peer can propose, review and report; **only the locally authorized procedure service may execute or promote**. Peer labels `a`/`b` and bearer tokens establish transport access, not model identity or task authority; identities/roles are bound out of band by the host.

Current MCPServed duplex limits: **exactly two peers, 32,768 UTF-8-byte bodies, 128 queued envelopes per peer, 256 outstanding requests, approximately 10-minute request TTL, and volatile queues**. SSE is a wake-up signal. Therefore:
- keep full procedure bodies and evidence in durable local artifact stores; exchange short summaries and content-addressed refs over MCP;
- maintain durable, bounded local outbound event/receipt journal and per-peer deduplication keys; acknowledge MCP ingress **after durable validation/journaling**, never on mere socket read;
- retry on reconnect, deduplicate by pairing identity + `messageId` + content digest, and make step execution independently idempotent (at-least-once delivery, not exactly-once effects);
- support cancellation of *a proposal* independently from authorized workflow cancellation; timeouts, broker restarts, disconnections and backpressure fail closed without losing task semantics;
- fan-out to more than two agents requires multiple explicit pairings or a future broker protocol, **not** an assumed multi-party room.

Remote procedure evidence is treated as untrusted until independently verified. No source code, secrets, private memory, raw chain-of-thought, or privileged workflow payloads are broadcast by default. Existing MCPServed device-control/ADB capability and Aive approval grants are never inherited.

## 8. Invocation and feedback

~~~text
GRIP + procedure match -> lightweight offer -> agent selection
 -> schema binding -> scope/authority/precondition gate
 -> idempotency journal -> existing task executor(s)
 -> step receipt/checkpoint -> verifier
 -> contextual episode + procedural feedback + optional duplex event
~~~

The procedural scheduler owns step order, budget, bounded retry and resumption. The workflow engine remains the only owner of task status, approval, cancellation and artifacts. An invocation neither overwrites task state nor bypasses its executor adapter. On uncertainty, divergent environment, invalid verification or unavailable tool, pause/reject and return control to the agent.

Treat each invocation outcome as **new experience**: contextual memory banks the narrative and provenance; procedural memory records structured results and eligible performance evidence. Success strengthens ranking within comparable scopes; repeated failure or drift suspends auto-suggestion/automatic eligibility and triggers a new validation, not auto-editing the executable body.

Token accounting uses *actual* provider token usage and run traces when available. Report gross prompt saved, additional retrieval/verification/repair tokens, net tokens, latency, cost, successful reuse rate, and fallback rate, against matched same-model/context baseline tasks. Savings are a measured optimization, not a reason to weaken verification.

## 9. Non-negotiable invariants

1. Memory clerks organize; they never independently adjudicate correctness, approve execution, invent trust, or grant permissions.
2. Contextual memories remain append-only and provenance-rich; procedures are separate versioned, addressable artifacts with explicit lifecycle.
3. No executable content from untrusted text or a remote peer may run merely because it entered recall or an MCP inbox.
4. Every procedure invocation rechecks the *current* task/role/executor authority, approvals, environment and parameter schema.
5. Structured evidence is required for promotion; summaries, duplicated claims and model confidence alone are insufficient.
6. A macro's full source never needs to be in the model context just to discover or invoke a stable reference.
7. Consent withdrawal, revocation and scope changes invalidate affected procedures and cached suggestions. (There is no forgetting: the keeper removed it, so no source episode is ever erased.)
8. A failed procedure cannot silently complete a task or mutate its workflow history; failures and partial effects are auditable.
9. Transport failure, memory outage and procedural-memory failure leave ordinary workflows functional.
10. The duplex link never becomes a backdoor to MCPServed phone control or an unrestricted tool executor.

## 11. Habit replay: text habits replay freely, effect habits after the keeper approves continued use

Status: **implemented** (`memory/procedural/ReplayTemplate.kt`, `HabitReplay.kt`, `providers/HabitReplayAgentProvider.kt`, `workflow/HabitReplayObserver.kt`); the habit execution gates were changed on 2026-12-20 (see CHANGELOG).

What a habit stored before: a `FormedHabit` is a count of repeated executor operations (a GitHub Action, a deployment) with the values its slots took. It stored no output text, and agent text tasks formed no habit. What was added: a **text habit** is a `ReplayTemplate` generalised from agent runs, with no model.

**Formation of a text habit.** A source run is an agent task that finished, whose output is one text artifact, that a different reviewing task approved (`ProcedureVerifications`, an explicit `VERDICT: approve`), whose step declares no effect, and that read nothing untrusted. **The role's capabilities do not matter** (owner ruling): any agent role's reviewer-approved text output can teach a habit. Runs of one class (same role, same objective shape, same set of criteria shapes) are all kept, with no cap on the ledger. From at least **3** runs (a keeper setting, `HabitFormationSettings.minRuns`) `ReplayGeneralizer` builds the template from the newest **8** runs of the class (a keeper setting, `runsPerClass`; it only chooses which runs the template is built from, every run stays): the longest common ordered skeleton of the outputs, with each varying span a typed slot (Number, Date, Identifier, or Phrase of at most 12 words), and for each slot a binder that must reproduce its value in every source run: a span of the objective, a word of a criterion, a `key: value` field of an upstream text, or last a literal that more than half the runs (and at least two) share. It is refused when fewer than the minimum runs agree, a span is missing from some runs, a span has a line break or is free-form, the skeleton is under **40%** of an average output (a keeper setting, `minSkeletonShare`), a slot cannot be bound, or the fixed text has a code fence, command-like text, a URL, a key-like string, or a slash command other than a bare `/remindme`. The three settings are in `MemoryLayerSettings.habitFormation` and the Habits panel; the defaults are 3, 40% and 8, and settings stored before they existed load with the defaults. A word every run shares splits a span, which then fails to bind: that errs toward refusing.

**When a text habit replays.** All of: learning is on; the task names no provider by constraint; the keeper has not switched the habit off (`Revoked`: the keeper's own act, reversed only by the keeper), it has not been declined since its last three accepted runs (below), and its digest still matches; the output kind matches; every slot binds from the new task and fits its type; the rendered text passes the guards again (a URL must be one the task itself names; no code fence, command text or key-like string); and the acceptance criteria a machine can read (a word limit, a quoted phrase to include, one to leave out) pass. Otherwise the task runs as before. **No keeper approval, promotion rung (the ladder is retired), untrusted-content refusal or capability allowlist is consulted** (owner rulings: a read-only text replay makes no model call and has no effect outside the app, so those gates do not apply to it). What can be learned from is set by the formation rules above.

**How it runs.** `AgentProviderRegistry` puts `HabitReplayAgentProvider` first only for a task the planner just cleared (`ProviderSelectionRequest.habitReplay`); the provider is never chosen on its own. It makes no model call, reports zero tokens and cost plus `tokensAvoided` (an average source run's prompt plus output, estimated), and labels its artifact "Replayed from N earlier runs (habit id@version)". The result is an ordinary artifact that meets every check and reviewer after it. A task held for plan approval is shown the replayed text as its plan and runs only after the approval. If a replay cannot run (memory off, a digest or slot problem, a race), its session fails with a failover-worthy reason and the normal provider chain runs; it never completes the task by itself.

**Failure (a decline restarts the count; owner ruling).** A replayed result a reviewer turned back, or whose task failed or was sent back, is a **decline**. It never quarantines and never disqualifies for good. For a text habit it restarts the count: the habit replays again once the minimum number of accepted source runs (3 by default) has been read after the decline, with no keeper act. For an effect habit a rejection restarts the count of verified uses (below). The habit stays in the offer as facts. Nothing here erases anything: every source run, version, use, approval, rejection and decline stays in the ledger and the receipts; the ledger has no cap (`MAX_SOURCES`, `MAX_PER_CLASS`, `MAX_HISTORY` and `MAX_SEEN` were removed), and a ledger that cannot be read is copied aside under `<key>.unreadable` and never silently replaced by an empty one. Switching memory or learning off stops replay and capture but keeps everything, and switching it on again resumes from it (there is no `invalidateAll`; forgetting and clearing no longer exist). The only permanent stop is the keeper's own: **Revoke** on a text habit, or turning off continued use on an effect habit; both are reversed only by the keeper.

**Habits with effects.** Habits with effects (GitHub Actions, deployments, repository operations, services, nested workflows) are never provider output. An executor habit or sequence with at least 3 uses a reviewing task approved **since the last decline**, no recent failure, no open contrast and no standing override becomes the same proposal the Habits panel made by hand (`HabitInvocation`). Launching a hive adds it after the hive's last task through `WorkflowCompositionService.addProposedTasks`, which puts a **human-approval task in front of the step**. **Continued use (owner ruling).** The first time a habit would rerun a procedure that itself needed approval, the keeper approves the habit's continued use: completing that approval task is the approval (`HabitReplayObserver` records it as `continuedUseOperations`, keyed by operation). Until then the keeper is asked again each time the habit would fire. After it, later reruns of that habit are added **without a fresh approval task**. The keeper can turn it off in the Habits panel (**Turn continued use off**), which returns it to asking each time; nothing is deleted, and the approval survives switching habits off and on. Limits: a step the graph rules say must sit behind an approval (a repository mutation, a declared effect, a chat post; invariants 4 and 15) keeps its approval task whatever the habit's state, because the validator refuses the graph without it; and a revocation does not reach a step already saved into a workflow without its task. Delegation (`DelegationPolicy`) never approves a `HumanApproval` task. **A decline restarts the count (owner ruling).** Any rejection of a use, whether a reviewing task turned the result back or the keeper declined the habit's approval task (written as a Verification receipt that turned something back, with no execution of its own), restarts the verified-use count from zero: only uses after the most recent rejection count toward the 3, and a rejected use is itself not a verified use. After a restart the same three-use threshold must be met again from scratch; there is no permanent rejected flag and no quarantine. The open contrast restarts too: a contrast among uses up to the decline is history shown in the offer and does not block; a contrast formed from uses after it does, until a `Stands` decision answers it. Earlier uses, approvals and rejections stay in the receipts, and the offer states them as facts (approved before the last decline, since it, turned back, declined at its approval task). The keeper's continued-use approval is not touched by a decline: it only matters once the habit is eligible again, and only the keeper revokes it.

**The agent may choose an approved habit.** The `Habits` block also lists the formed habits as references (`proc:<id>@<version>`, a one-line summary). A model with no tool channel (the on-device one has none) writes `/habit <ref>` on a line of its own, parsed strictly (`HabitInvokeCommand`, modelled on `/remindme`). `HabitReplayObserver` accepts only a reference to an active text habit or to an executor habit that can be proposed now (formed, verified, unturned, not quarantined), from a task that read nothing untrusted (an agent's own `/habit` choice keeps that rule); anything else is ignored and the run's story says so. An accepted choice that replay had not made is counted as a matcher miss on that habit.

**What an accepted choice does.** `HabitReplayObserver` reads the line from a task that has finished, so a choice is always made after the task's own answer exists. That answer is never replaced, restarted or cancelled.

- *Executor habit.* The observer queues the choice and `ApplicationRuntime` hands it, after the cycle and outside its lock, to `HabitLiveFiring`. That asks for the same proposal a programmatic firing makes (`HabitStepReplay.planFor`: approved at that version, not quarantined, verified and unturned, the same rules as `plan`), adds it through `WorkflowCompositionService.addProposedTasks` with a **human-approval task in front of it**, and gives the run the new tasks the way `ApplicationRuntime.extendRun` does (a fresh task run for each added task, every task already in the run keeping its own state, the run's `definitionSnapshot` updated and saved). **When the work starts:** the approval task depends on the task that chose the habit, so it is released when that task is complete (it is, by construction), and the habit's step starts only after a person approves it. Nothing starts before the choosing task has finished, and nothing waits on the new step except what the step itself is ordered before.
- *Text habit.* Never applied. A replay answers a task before it starts, and the line is read from a finished answer, so the task is not eligible; the story says the answer stands. The choice is still counted as a matcher miss.
- *Once.* The added tasks have ids made from the choosing task and the habit, so the same ref from the same task is added once; a repeat (also after a restart, because the run keeps its definition) is ignored with a story line.
- *Story.* Each outcome is one `PolicyDecisionRecorded` line in plain language: `habit-invoked` (accepted), `habit-fired` (step added, waiting for approval), `habit-ignored` (with the reason: not approved or unknown, not approved enough times since its last decline, repeat, not offered now, another run), `habit-not-eligible` (a text habit, or a run that had already finished).
- *Gates.* The step needs its own approval click until the keeper approves the habit's continued use; delegation never approves it; plan gates and the untrusted-input rule for an agent's choice are as before. An agent never approves anything.
- *Limits.* A choice made by the last task of a run that finishes in the same cycle finds a finished run and is not added (the story says so). Choices from a nested hive's own run are not acted on.

Invariants 3, 4, 5 and 8 hold: recalled text is never an instruction (a reference is checked against what has formed, never obeyed on its words), every replay rechecks current digest, scope and authority, and a failed replay is a decline that falls back instead of completing a task.

## 10. Self-updating instructions as diff-gated edits

Run history can propose a change to the responsible role's instructions; only the keeper applies it (`memory/procedural/RoleInstructionProposals.kt`, `RoleInstructionProposalPanel.kt`).

~~~text
workflow events + executor receipts + keeper's messages
  -> RoleObservation (bounded, deduplicated, per role)
  -> deterministic heuristics -> RoleInstructionProposal (current -> proposed text + evidence)
  -> the keeper: Approve (saved through the role save path) | Dismiss   [no panel yet]
~~~

- **Sources.** `RoleInstructionObservations.fromRun` reads `VerificationFailed`/`TaskFailed` reasons, `TaskStarted` attempts and `TaskCompleted` from the run's event log, plus failure/completion receipts from the workflow's procedure bank (`MemoryRuntimeBridge.procedureTraceReader`, empty unless trace capture is on). A message the keeper sends to an agent is recorded when the provider accepts it. The role is the task's assigned or responsible role; only agent roles get proposals.
- **Heuristics.** The same failure (case, spacing and numbers ignored) at least twice for a role; a task that failed at least twice and then completed; at least two corrective keeper messages (don't, never, always, instead, should, must, ...). Each yields one line appended under `Learned from past work:`; failure text and keeper text are quoted and bounded to 200 characters. No model drafts the wording.
- **Gate.** The ledger never writes a role. Approve applies a pending proposal only if the role's instructions still equal the text it was drafted against (otherwise it is superseded and redrafted), then saves the collection through the role save path (what `ImprovementAdoption`, itself dead in production, calls). Dismiss changes nothing, and dismissed or approved lines are not proposed again. The panel was to show the pending count and a diff selectable for copying.
- **Storage.** One bounded JSON state (observations, proposals, decisions) in the durable UI settings store, key `procedural.role-instruction-proposals.v1`.
- **Limits and follow-ups.** Roles are one catalog shared by every hive; the Fishbowl fork rule (copy a role used elsewhere into a hive-local one) is not implemented by the role save path, so an approved edit would change the role everywhere and the panel must say so. `AGENTS.md` in a linked repository is not proposed yet; when it is, it must be a copyable diff or a mutating repository operation behind a `HumanApproval` ancestor (THREAT_MODEL invariant 4). Evidence text can originate from an agent or external output, so it stays quoted data until the keeper approves it.

See [Procedural Memory Implementation Plan](PROCEDURAL_MEMORY_IMPLEMENTATION_PLAN.md) for tasks, exact code integration points, tests, rollout gates, and dependencies.
