# Procedural memory: capture, replay and role instructions

Procedural memory is what the app learned to do: repeated operations, agents' tool calls and repeated text answers. It is learned *from* episodes and *retrieved with* contextual memory, but only the task and executor layer performs it. Being recalled makes nothing an instruction or a permission.

What a habit is, how it forms and how it is corrected is in [HABITS_AS_MEMORY.md](HABITS_AS_MEMORY.md). This document has capture, storage, the invariants, the role-instruction proposals (section 10) and replay (section 11). It sits beside [Memory-layer](../Memory-layer.md), [Memory Banking and Attention](MEMORY_BANKING_AND_ATTENTION.md), [Role Execution Sources](ROLE_EXECUTION_SOURCES.md) and [Duplex MCP](DUPLEX_MCP.md), and changes none of their authority boundaries.

The purpose is the owner's: habits bypass token use on repetitive tasks. A formed text habit (a read-only repeat) replays with no model call and needs no approval. A habit with effects is added as ordinary workflow steps. Which of them wait for a person is [the rule](HABITS_AS_MEMORY.md#approval-of-a-proposed-or-replayed-step): a habit that handled something sensitive asks until its continued use is approved, a repository change, declared effect or chat post always waits, and the rest replay unasked.

The surface is Settings > Memory > Habits (`MemoryHabitsPanel.kt`). Proposed role instructions are answered under Evolve.

## 3. Capture

Runnable procedures are never inferred from chat, prompts, model thinking or a summary. A receipt is written at the executor boundary, when a system executor's task is dispatched and when it is reconciled: the run, project, task and role, the executor kind, the named operation, its typed slots, the repository, status, artifact kinds and times. A reviewing task's verdict is a second receipt beside it.

`AgentEvent.ArtifactProduced` is not evidence of a tool call or of a verification. The MCP tool loop of the text providers does expose structured calls, and memory banks each one whole as an `Action` part. That is memory's own capture and is unscrubbed; the executor receipt is redacted.

Capture is always on. Every run counts, with no cap; the runs of one action fold into one record with their counts ([HABITS_AS_MEMORY.md](HABITS_AS_MEMORY.md), section 10).

## 4. Storage and provenance

Procedures live in a sidecar store per workflow bank, beside the memory graph: Rust's procedure store, which `RustProcedureStore` calls on Android and desktop. Executable payloads are never `MemoryNode` text, and `MODEL_WRITABLE_RELATIONS` does not widen.

- All executable content is content-addressed and pinned by digest. Memory holds addresses and provenance, not a second executable copy.
- A version is immutable; a revision is a new version.
- A workflow writes only its own bank and may refer to its ancestors'. Other project workflows are read-only sources.
- A procedure from another project or a peer is an untrusted proposal until it is locally accepted.

## 5. Offer-only procedures

A procedure definition in the library is offered, and replays as section 11 says. It never lifts an approval gate the underlying task has.

There is no promotion state machine: see [HABITS_AS_MEMORY.md](HABITS_AS_MEMORY.md) section 7.

## 7. Duplex MCP as a procedural collaboration bus

Not built. The design: reuse MCPServed's `duplex_send/receive/ack/status` and SSE notifications via Aive's `DuplexMcpPeer` and task-scoped attachment. Treat `body` as a versioned **application payload**, never raw instructions implicitly handled by `DuplexManagedSessionBridge`:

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

Event types: `procedure.candidate.proposed`, `procedure.review.requested`, `procedure.review.result`, `procedure.invoke.proposed`, `procedure.run.started`, `procedure.run.checkpoint`, `procedure.run.finished`, `procedure.failure.reported`, `procedure.version.revoked`. Request/response is for **short-lived proposal acceptance**, not a promise a multi-step run finished. Completion and progress arrive as events with `conversationId`/`messageId` correlation. Both peers may initiate any proposal.

Routing MUST distinguish an ordinary peer chat message from a typed `aive.procedure.v1` payload. The latter is parsed into a restricted procedural inbox before any provider message forwarding. An MCP peer can propose, review and report; **only the local task layer may execute**. Peer labels `a`/`b` and bearer tokens establish transport access, not model identity or task authority; identities/roles are bound out of band by the host.

Current MCPServed duplex limits: **exactly two peers, 32,768 UTF-8-byte bodies, 128 queued envelopes per peer, 256 outstanding requests, approximately 10-minute request TTL, and volatile queues**. SSE is a wake-up signal. Therefore:
- keep full procedure bodies and evidence in durable local artifact stores; exchange short summaries and content-addressed refs over MCP;
- maintain durable, bounded local outbound event/receipt journal and per-peer deduplication keys; acknowledge MCP ingress **after durable validation/journaling**, never on mere socket read;
- retry on reconnect, deduplicate by pairing identity + `messageId` + content digest, and make step execution independently idempotent (at-least-once delivery, not exactly-once effects);
- support cancellation of *a proposal* independently from authorized workflow cancellation; timeouts, broker restarts, disconnections and backpressure fail closed without losing task semantics;
- fan-out to more than two agents requires multiple explicit pairings or a future broker protocol, **not** an assumed multi-party room.

Remote procedure evidence is treated as untrusted until independently verified. No source code, secrets, private memory, raw chain-of-thought, or privileged workflow payloads are broadcast by default. Existing MCPServed device-control/ADB capability and Aive approval grants are never inherited.

## 9. Non-negotiable invariants

1. Memory clerks organize; they never independently adjudicate correctness, approve execution, invent trust, or grant permissions.
2. Contextual memories remain append-only and provenance-rich; procedures are separate versioned, addressable artifacts.
3. No executable content from untrusted text or a remote peer may run merely because it entered recall or an MCP inbox.
4. Every procedure invocation rechecks the *current* task/role/executor authority, approvals, environment and parameter schema.
5. Structured evidence is required for a habit to form; summaries, duplicated claims and model confidence alone are insufficient.
6. A macro's full source never needs to be in the model context just to discover or invoke a stable reference.
7. Consent withdrawal, revocation and scope changes invalidate affected procedures and cached suggestions. (There is no forgetting: no source episode is ever erased.)
8. A failed procedure cannot silently complete a task or mutate its workflow history; failures and partial effects are auditable.
9. Transport failure, memory outage and procedural-memory failure leave ordinary workflows functional.
10. The duplex link never becomes a backdoor to MCPServed phone control or an unrestricted tool executor.

## 10. Self-updating instructions as diff-gated edits

Run history can propose a change to the responsible role's instructions; only the keeper applies it (`memory/procedural/RoleInstructionProposals.kt`, `RoleInstructionProposalPanelLogic.kt`).

~~~text
workflow events + executor receipts + keeper's messages
  -> RoleObservation (deduplicated, per role)
  -> deterministic heuristics -> RoleInstructionProposal (current -> proposed text + evidence)
  -> the keeper, under Evolve: Approve (saved through the role save path) | Dismiss
~~~

- **Sources.** `RoleInstructionObservations.fromRun` reads `VerificationFailed`/`TaskFailed` reasons, `TaskStarted` attempts and `TaskCompleted` from the run's event log, plus failure and completion receipts from the workflow's procedure bank (`MemoryRuntimeBridge.procedureTraceReader`). A message the keeper sends to an agent is recorded when the provider accepts it. The role is the task's assigned or responsible role; only agent roles get proposals.
- **Heuristics.** The same failure (case, spacing and numbers ignored) at least twice for a role; a task that failed at least twice and then completed; at least two corrective keeper messages (don't, never, always, instead, should, must, ...). Each yields one line appended under `Learned from past work:`. Failure and keeper text is quoted, at most 200 characters. Every line is proposed, however many the role has already: the keeper decides, and a task goes only to a model that has room for its role's text. No model drafts the wording.
- **Gate.** The ledger never writes a role. Approve applies a pending proposal only if the role's instructions still equal the text it was drafted against; otherwise it is drafted again against the present text, for the keeper to read before deciding. Dismiss changes nothing, and dismissed or approved lines are not proposed again.
- **Limits.** Roles are one catalog shared by every hive, so an approved edit changes the role everywhere. `AGENTS.md` in a linked repository is not proposed; if it ever is, it must be a copyable diff or a mutating repository operation behind a `HumanApproval` ancestor (THREAT_MODEL invariant 4). Evidence text can originate from an agent or external output, so it stays quoted data until the keeper approves it.

## 11. Habit replay: habits replay unasked, except where they handled something sensitive

The code is `memory/procedural/ReplayTemplate.kt`, `HabitReplay.kt`, `providers/HabitReplayAgentProvider.kt`, `workflow/NativeWorkflowHabitObservers.kt`, and the Rust observers and ledger in `aive_memory::habits`.

An executor habit is a count of repeated operations with the values their slots took. A **text habit** is a `ReplayTemplate` generalised from agent runs, with no model. An action habit is an agent's own MCP call ([HABITS_AS_MEMORY.md](HABITS_AS_MEMORY.md) section 10).

**Formation of a text habit.** A source run is an agent task that finished, whose output is one text artifact, that a different reviewing task approved (`ProcedureVerifications`, an explicit `VERDICT: approve`), whose step declares no effect, and that read nothing untrusted. **The role's capabilities do not matter** (owner ruling): any agent role's reviewer-approved text output can teach a habit. Runs of one class (same role, same objective shape, same set of criteria shapes) are all kept, with no cap on the ledger. From at least **3** runs (a keeper setting, `HabitFormationSettings.minRuns`) `ReplayGeneralizer` builds the template from the newest **8** runs of the class (a keeper setting, `runsPerClass`; it only chooses which runs the template is built from, every run stays): the longest common ordered skeleton of the outputs, with each varying span a typed slot (Number, Date, Identifier, or Phrase of at most 12 words), and for each slot a binder that must reproduce its value in every source run: a span of the objective, a word of a criterion, a `key: value` field of an upstream text, or last a literal that more than half the runs (and at least two) share. It is refused when fewer than the minimum runs agree, a span is missing from some runs, a span has a line break or is free-form, the skeleton is under **40%** of an average output (a keeper setting, `minSkeletonShare`), a slot cannot be bound, or the fixed text has a code fence, command-like text, a URL, a key-like string, or a slash command other than a bare `/remindme`. The three settings are in `MemoryLayerSettings.habitFormation` and the Habits panel; the defaults are 3, 40% and 8. A word every run shares splits a span, which then fails to bind: that errs toward refusing.

**When a text habit replays.** All of: memory is attached; the task names no provider by constraint; the keeper has not switched the habit off (`Revoked`: the keeper's own act, reversed only by the keeper), it has not been declined since its last three accepted runs (below), and its digest still matches; the output kind matches; every slot binds from the new task and fits its type; the rendered text passes the guards again (a URL must be one the task itself names; no code fence, command text or key-like string); and the acceptance criteria a machine can read (a word limit, a quoted phrase to include, one to leave out) pass. Otherwise the task runs as before. **No keeper approval, promotion rung (the ladder is retired), untrusted-content refusal or capability allowlist is consulted** (owner rulings: a read-only text replay makes no model call and has no effect outside the app, so those gates do not apply to it). What can be learned from is set by the formation rules above.

**How it runs.** `AgentProviderRegistry` puts `HabitReplayAgentProvider` first only for a task the planner just cleared (`ProviderSelectionRequest.habitReplay`); the provider is never chosen on its own. It makes no model call, reports zero tokens and cost plus `tokensAvoided` (an average source run's prompt plus output, estimated), and labels its artifact "Replayed from N earlier runs (habit id@version)". The result is an ordinary artifact that meets every check and reviewer after it. A task held for plan approval is shown the replayed text as its plan and runs only after the approval. If a replay cannot run (memory off, a digest or slot problem, a race), its session fails with a failover-worthy reason and the normal provider chain runs; it never completes the task by itself.

**Failure (a decline restarts the count; owner ruling).** A replayed result a reviewer turned back, or whose task failed or was sent back, is a **decline**. It never disqualifies for good. For a text habit it restarts the count: the habit replays again once the minimum number of accepted source runs (3 by default) has been read after the decline, with no keeper act. For an effect habit a rejection restarts the count of verified uses (below). The habit stays in the offer as facts. Nothing here erases anything: every source run, version, use, approval, rejection and decline stays in the ledger and the receipts; the ledger has no cap, and an edit writes only the rows it changes. A ledger file that cannot be read is left as it is: nothing replays, and the Habits panel says why. Capture and replay run while memory is attached; there is no switch for them. The only permanent stop is the keeper's own: **Revoke** on a text habit, or turning off continued use on an effect habit; both are reversed only by the keeper.

**Habits with effects.** Habits with effects (GitHub Actions, deployments, repository operations, services, nested workflows) are never provider output. An executor habit or sequence with at least 3 uses a reviewing task approved **since the last decline**, no recent failure and no open contrast becomes the same proposal the Habits panel made by hand (`HabitInvocation`). Launching a hive adds it after the hive's last task through `WorkflowCompositionService.addProposedTasks`, which puts a **human-approval task in front of the step** when [the rule](HABITS_AS_MEMORY.md#approval-of-a-proposed-or-replayed-step) says so. **Continued use (owner ruling).** The first time a habit that handled something sensitive would rerun, the keeper approves the habit's continued use: completing that approval task is the approval (the replay observer records it as `continuedUseOperations`, keyed by operation). Until then the keeper is asked again each time the habit would fire. After it, later reruns of that habit are added **without a fresh approval task**. The keeper can turn it off in the Habits panel (**Turn continued use off**), which returns it to asking each time; nothing is deleted, and the approval survives switching habits off and on. Limits: a step the graph rules say must sit behind an approval (a repository mutation, a declared effect, a chat post; invariants 4 and 15) keeps its approval task whatever the habit's state, because the validator refuses the graph without it; and a revocation does not reach a step already saved into a workflow without its task. Delegation (`DelegationPolicy`) never approves a `HumanApproval` task. **A decline restarts the count (owner ruling).** Any rejection of a use, whether a reviewing task turned the result back or the keeper declined the habit's approval task (written as a Verification receipt that turned something back, with no execution of its own), restarts the verified-use count from zero: only uses after the most recent rejection count toward the 3, and a rejected use is itself not a verified use. After a restart the same three-use threshold must be met again from scratch; there is no permanent rejected flag and no quarantine. The open contrast restarts too: a contrast among uses up to the decline is history shown in the offer and does not block; a contrast formed from uses after it does, until a `Stands` decision answers it. Earlier uses, approvals and rejections stay in the receipts, and the offer states them as facts (approved before the last decline, since it, turned back, declined at its approval task). The keeper's continued-use approval is not touched by a decline: it only matters once the habit is eligible again, and only the keeper revokes it.

**The agent may choose an approved habit.** The `Habits` block also lists the formed habits as references (`proc:<id>@<version>`, a one-line summary). A model with no tool channel (the on-device one has none) writes `/habit <ref>` on a line of its own, parsed strictly (`HabitInvokeCommand`, modelled on `/remindme`). The replay observer accepts only a reference to an active text habit or to an executor habit that can be proposed now (formed, verified, unturned), from a task that read nothing untrusted (an agent's own `/habit` choice keeps that rule); anything else is ignored and the run's story says so. An accepted choice that replay had not made is counted as a matcher miss on that habit.

**What an accepted choice does.** The replay observer reads the line from a task that has finished, so a choice is always made after the task's own answer exists. That answer is never replaced, restarted or cancelled.

- *Executor habit.* The observer queues the choice and `ApplicationRuntime` hands it, after the cycle and outside its lock, to `HabitLiveFiring`. That asks for the same proposal a programmatic firing makes (`HabitStepReplay.planFor`: verified and unturned, the same rules as `plan`), adds it through `WorkflowCompositionService.addProposedTasks` with a human-approval task in front of it when [the rule](HABITS_AS_MEMORY.md#approval-of-a-proposed-or-replayed-step) says so, and gives the run the new tasks the way `ApplicationRuntime.extendRun` does (a fresh task run for each added task, every task already in the run keeping its own state, the run's `definitionSnapshot` updated and saved). **When the work starts:** the approval task, or the step itself where there is none, depends on the task that chose the habit, so it is released when that task is complete (it is, by construction). A step behind an approval starts only after a person approves it. Nothing starts before the choosing task has finished, and nothing waits on the new step except what the step itself is ordered before.
- *Text habit.* Never applied. A replay answers a task before it starts, and the line is read from a finished answer, so the task is not eligible; the story says the answer stands. The choice is still counted as a matcher miss.
- *Once.* The added tasks have ids made from the choosing task and the habit, so the same ref from the same task is added once; a repeat (also after a restart, because the run keeps its definition) is ignored with a story line.
- *Story.* Each outcome is one `PolicyDecisionRecorded` line in plain language: `habit-invoked` (accepted), `habit-fired` (step added, and whether it waits for approval), `habit-ignored` (with the reason: unknown, not approved enough times since its last decline, repeat, not offered now, another run), `habit-not-eligible` (a text habit, or a run that had already finished).
- *Gates.* The step waits for an approval by [the rule](HABITS_AS_MEMORY.md#approval-of-a-proposed-or-replayed-step); delegation never approves it; plan gates and the untrusted-input rule for an agent's choice are as before. An agent never approves anything.
- *Limits.* A choice made by the last task of a run that finishes in the same cycle finds a finished run and is not added (the story says so). Choices from a nested hive's own run are not acted on.

Invariants 3, 4, 5 and 8 hold: recalled text is never an instruction (a reference is checked against what has formed, never obeyed on its words), every replay rechecks current digest, scope and authority, and a failed replay is a decline that falls back instead of completing a task.
