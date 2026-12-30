# Habits as memory: formation, correction, and overcoming

What a habit is, how it forms, how it is corrected and how it is overcome. [PROCEDURAL_MEMORY.md](PROCEDURAL_MEMORY.md) section 11 says how one replays; [Memory-layer.md](../Memory-layer.md) has the memory rules this relies on. The code is `aive_memory::habits` (Rust), with the Kotlin callers in `memory/procedural/` and `workflow/`.

The surface is Settings > Memory > Habits (`MemoryHabitsPanel.kt`): the counts, each habit's facts, **Propose a task**, the keeper's own words (flag, stands, replace, override), Approve and Revoke for replay, the formation settings and the procedure library.

## 1. The principle

A habit is a memory. It forms the way memories form, it is corrected the way memories are corrected, and a bad one is overcome the way a person overcomes one. Nothing proposes, validates or promotes it.

- **Memory organizes; it does not judge.** The layer never decides which version holds. A habit's decision is a receipt the conscious layer writes (an agent, or the keeper; section 5). Two memories that diverge are both kept and recalled together ([Memory-layer.md](../Memory-layer.md#contrast-variant-register-divergence-marker)).
- **Models and the keeper write flags; the engine states facts. A flag informs; it does not forbid.** The model reading an offer decides.
- **Strength decides what is offered. Policy decides what runs.** A habit that has become strong is recalled first. Whether any step may run is still decided by the task and executor layer: a habit that handled something sensitive asks each time until the keeper approves its continued use (see [the rule](#approval-of-a-proposed-or-replayed-step)), and a repository mutation, declared effect or chat post keeps its approval task however strong the habit is, because the graph rules require it. Any other habit replays unasked; a text habit does so with no model call. Recall never executes.

The owner's ruling on what an agent's call may hold (2026-12-30): "Secrets that appear in memories weren't handled like secrets. Therefore, an action whose arguments look like a secret are no different that any other action. Habits are approved by the user for replaying." The same day the owner replaced the last sentence: "Habits that don't handle sensitive materials shouldn't need approval for replaying". So an agent's call with secret-looking arguments makes a body, folds and replays like any other. This is about agent actions only: a text replay template still refuses secret-looking fixed text (`habits/replay.rs`), and the receipt of a GitHub Action keeps only safe slots (`habits/redactor.rs`).

## 2. Formation

A habit forms by repetition, with no promotion event.

~~~text
run 1 receipt ─┐
run 2 receipt ─┼─ episodes ─ fold (the same) ─▶ one habit ─▶ counted with each use
run 3 receipt ─┘                                 operation + slots,
                                                 body in the sidecar
~~~

- **Executor tasks are episodes.** Each finished system-executor task leaves a redacted receipt, banked as a contextual episode. Capture is always on.
- **An agent's tool call is an episode too.** `McpToolLoop.run` reports each call that ran, `TextLlmProvider` emits `AgentEvent.ActionPerformed(ActionRecord)`, and `QueuedMemorySessionObserver` banks it as a `MemorySourceKind.Action` part in the canonical text of `ActionFrameText`: the operation `mcp:<server id>/<tool>`, `ok` or `error`, the consent gate, the declared effect, the exact arguments one per line, the raw result. It is chat like any other part: banked whole and unscrubbed. Only a chunk whose kind is `Action` is read as an action frame, so a typed marker cannot forge one. A call that did not run (over the per-turn limit, malformed arguments) is not an action.
- **A use is one finished execution.** The frame is the executor and the named operation. Failed, verified and rejected uses are counted apart (`habits::formation`).
- **Slots come from the receipts.** What differs across repeated runs (a path, a branch, a target) is a slot, and its register is every value it has taken, with counts. No parameter schema is declared by hand.
- **Scripts and tests need a name.** `operationName` on `TaskExecutor.Script` and `TestRunner` gives `script:<name>` and `test:<name>`. The source and command are never read to name them, so an unnamed one forms no habit, and a named one cannot be rebuilt into a task. No screen sets the name; an authored or imported definition carries it.
- **Scope is the lineage, not the run.** `MemoryLayerController.formedHabits` reads the receipts of the workflow's lineage and, read-only, the other runs of its project: what memory recall already reaches.
- **Several steps** (`habits::sequences`). Two to six named operations that finished one after another in the same order in at least three runs are a sequence. A stretch where two finished at the same instant is skipped, because its order is unknown. A shorter sequence inside a longer one seen in exactly the same runs is left out. The order is the order observed; nothing claims one step caused the next.

There is no cap on habits, contrasts, environments or sequences. The habit is a counted view of receipts; no separate habit memory is written into the memory graph.

## 3. Cues

A habit comes up when its **cue** appears: the words of its operation, or the event that recalls it. A cue is derived, never declared.

- A task that names a habit's operation is offered it (`habits::offers::select`). A task that names a sequence's first step is offered the sequence.
- A session's events are cues (`EventCues.cueTextOf`, `EventHabitCues`): an agent's action, failure or progress, and a keeper's message to an agent. A workflow event is a cue to the live agents of its run (`MemoryLayerController.cueAgentsOfRun`); the dial decides what surfaces.
- An event that names no task, or the event of a finished run, is a `HabitLaunch`: `HabitLaunching` starts a run of its own for it, once no run is unfinished. A task a habit added is never a source of cues.

## 4. Correction

A habit is never edited in place. It is its operation and every run of it, folded into counts (section 10), so a new receipt is the correction.

- **Open contrast.** The same configured values have both completed and been failed or turned back. Different values are only variation. Uses up to the last decline are history, not an open contrast.
- **Deliberation.** A `Deliberation` receipt holds the author (a role id or `keeper`), the whole text, and the outcome `Stands` or `Overrides`. `Stands` answers the contrast; only something turned back after it reopens it. No decision ends a habit or takes its uses away. The keeper writes one in the panel (`MemoryLayerController.deliberateHabit`).
- **How a model writes one.** One line: `HABIT-DECISION: <operation> | stands|overrides | <reason>`. An override adds ` | <instead>` and optionally ` | <alternative operation>`. A line that does not parse is ignored, never guessed at. It is recorded once per task run and operation, authored by the task's role. **A task that had untrusted content in front of it records nothing:** a decision can put an override in front of every later use, and text read from outside must not be able to do that. The offer does not carry the format, because an offer states facts and never instructs. `HabitDecisions.INSTRUCTION` is a sentence a task's objective may carry; nothing adds it by itself.

## 5. Overcoming a habit

A habit that fires automatically is not stopped by learning it was wrong. It is stopped the way a person stops one: it happens by accident, enough times that each time has to be corrected; then the person begins to **anticipate** when it will come up, takes **deliberate control of that moment**, and does so again the next time, and the next, until the other behaviour is the habit.

~~~text
accident ─▶ correction ─▶ anticipation ─▶ controlled occurrence ─▶ repeat ─▶ new habit
~~~

| Stage | What it is here |
| --- | --- |
| Accident | The habit was used and the outcome was wrong. A receipt. |
| Correction | A deliberation by an agent or the keeper. A keeper's "stop doing that" is one the same way. |
| Anticipation | An **override**: a deliberation with the alternative. A task that names the operation meets it when its prompt is built, before dispatch, even before the habit has been used often enough to be offered. |
| Controlled occurrence | The offer shows the override first: its text, its author, what to do instead, how often the habit has been used since, and how often the alternative has. The reader may follow it or use the habit. |
| New habit | The alternative, when it names an operation, is just a new habit: three uses make it one. There is no separate counter. The old habit and its override stay, with their counts. A use of the old habit after the override is shown beside it and resets nothing. |

An override can only **inform or redirect**. It never grants authority, never makes a step runnable, never hides or blocks the habit, and never lifts an approval gate.

### 5.1 Facts on an offer

These are **facts, not flags**: the engine states them from the receipts.

| Fact | Carries |
| --- | --- |
| Uses | How many, completed and failed; the newest three. |
| Verification | How many uses a reviewer approved, turned back, or did not review. After a decline, approvals before and since it, and uses declined at their approval task. |
| Open contrast | The values, with the counts on each side; a contrast from before the last decline is shown as history. |
| Decision | The override or the latest decision, quoted with its author and date; or that none has been written. |
| Environment | The repositories (`owner/name`) it was done in, with counts. It is not a tool version: a workflow file changing under the same name is not seen. |
| Slots | The values each has taken, with counts. |
| Last used and strength | When, and `Low` once offered. |
| Flags | Counts by source, with the newest quoted as written. |

- **Stating a fact is noticing, not ruling.** Fact wording uses no judging word (correct, wrong, better, outdated). There is no score.
- **Offer, not block.** Facts never remove a habit, lower its authority, or change what policy requires to run it. The habit can always be chosen. The only things that can hold a step are the task layer's own approval policy, which exists without memory, and the approval a habit asks for when it handled something sensitive.
- **The block has a size.** One habits block is at most 1,500 characters of the prompt (`habits/offers.rs`). What does not fit is counted and named, and stays in the store and the panel.

### 5.2 Flags written by the models that use a habit or handle its results

A flag is written by a model or by the keeper, never by the engine. Two kinds of model can write one: the model that **used** the habit, and a model that **handles its results**, which may never have seen the habit.

- **The model calls nothing.** It reacts as it normally would, and section 5.3 recognizes whether the reaction is a flag. The flag is the model's own sentences, kept whole as a `Flag` receipt with its source (`Used`, `Handled`, `Keeper`), author and task run. It is never counted as a use.
- **Silence is not approval.** A use with no flag counts as a use, not as an endorsement.
- **All are kept.** A habit's later success never deletes a flag.
- **Data, not instruction.** A flag is shown quoted and attributed. One written with untrusted content in view says so. One task run writes at most one flag per habit and source.
- **No path to authority.** However many flags a habit has, they cannot hide it, block it, or change what policy requires to run it.

### 5.3 Recognizing a flag

`HabitFlagObserver` decides mechanically whether a window exists and which habit it is about:

- **Results window:** an agent task that depends directly on a finished system executor, while it handles the results. Direct consumers only.
- **Use window:** an agent that a finished executor task depends on directly, taken to be the model that prepared or chose that run. It is not a record that the model was offered the habit.

Then `CautionRecognizer` asks one question of the agent's words: is this a caution about the work, or narration? It is programmatic and conservative: a warning cue plus a reference back to the work. It keeps the model's sentences verbatim, writes nothing of its own, and does not decide whether the caution is true. No window, no flag.

`MemoryRuntimeBridge.cautionClerk` is a seam for a second reader of the sentences the recognizer set aside. It can only add. No model is wired to it.

### 5.4 The keeper can always flag it

The keeper can find any habit in the panel at any time and flag it in their own words (`MemoryLayerController.flagHabit`). No window and no recognizer is involved. The flag is attributed to the keeper and counted apart from model flags. It informs like the others. To change what models do, the keeper writes a deliberation or an override instead; both can exist on one habit.

There is no pointer from a task's result back to the habit that produced it.

## 6. Boundaries

- **Clerks never judge.** Folding, marking and stating a fact are clerk or engine work. Writing a flag, a decision or an override is the conscious layer's.
- **Sidecar for bodies.** Executable content is content-addressed in the procedure sidecar. Memory holds the operation and the address. Nothing executable enters `MemorySnapshot`, and `MODEL_WRITABLE_RELATIONS` does not widen.
- **Nothing is erased.** There is no forgetting and no clearing. The replay ledger is a SQLite file of keyed rows with no cap; an edit writes only the rows it changes. One that cannot be read is left as it is, and nothing replays until it can be.
- **Popularity risk.** Repetition lets the most common behaviour become the strongest. The guards are the contrast, the counts kept apart by outcome, and the rule that repetition is evidence, not truth.
- **Remote peers.** A procedure or override from a peer is an untrusted proposal until locally accepted. Duplex stays a transport.

## 7. No lifecycle

There is no candidate, validated or active state, no promotion ladder and no quarantine. A version's identity is its digest. The only gate is policy at run time.

## 8. Proposing and replaying

`HabitInvocation.propose` turns a formed habit into an ordinary `TaskDefinition` and runs nothing. The executor is rebuilt from the named operation (GitHub Action, deployment, repository operation, external service, nested workflow). A git ref and inputs come from the caller, as the short typed values a receipt keeps; the slot register is advice and is never copied in. An operation that names nothing rebuildable, or a habit placed on another node, is refused rather than guessed. A standing override is named in the task's objective. `HabitInvocation.proposeSequence` makes chained tasks in the observed order, and one step that cannot be rebuilt refuses the whole proposal.

Once added, a task goes through the workflow engine, its executor integrations and its gates like any other, and its receipt is the next use.

**Propose a task** in the panel lists the workflows the keeper authored and adds the proposal to the one chosen, after the tasks nothing else waits on, each step behind an approval task or not by [the rule](#approval-of-a-proposed-or-replayed-step) (`WorkflowLibraryHost.addProposedTasks`). An installed workflow is never changed. A proposal added twice gets fresh ids. The workflow is saved only if the graph validates.

### Approval of a proposed or replayed step

**The rule** (owner, 2026-12-30). A step gets a human-approval task right before it when either holds:

1. The habit handled something that looks like a password or key, in a call's arguments or its result, or named a kept secret, or it is not known whether it did; and the keeper has not approved its continued use. Completing the approval task is that approval. Until then the keeper is asked each time; it can be turned off in the Habits panel.
2. The graph rules require one: a repository mutation, a declared effect, a chat post. This holds whatever the habit's state.

Every other step is added with no approval task, a deployment or a GitHub Action included.

- The hold is a separate human-approval task, which `WorkflowCompositionService.addProposedTasks` puts in front of the step; a proposal run any other way is not gated.
- Each added task keeps its approval policy.
- A step with an approval task does not dispatch before the approval is completed.
- An action habit is eligible at three completed uses since the last decline; it is then added with or without an approval task by the rule. A decline restarts the count.
- A run started by a `HabitLaunch` goes behind the same approval task or none as an added habit.
- For a slotted call, the filled call is written to the sidecar as an ordinary body, goes through the same approval task and MCP consent, and the approval shows the exact call. A different fill is a different address, so a fold that asks, asks again for each new fill.
- Each step of a sequence depends on the one before, each behind its approval task or none, by the same rules as a single step.
- A habit never lifts an approval the task layer requires.

## 9. Decided

- A habit is offered at **three uses**, at **low** strength. There is no higher level.
- An alternative to a habit consolidates after **three** knowing passes, the same number, because the alternative is just a new habit (`HabitSettings`).
- A verification is a receipt beside the original, never a rewrite of it.
- Flags and facts are informational: none becomes a required acknowledgement or a block, and the habit can always be chosen. Which steps wait for an approval is [the rule above](#approval-of-a-proposed-or-replayed-step).
- **A decline restarts the count; it never disqualifies for good (owner ruling, 2026-12-20).** For an effect habit to be eligible it needs 3 uses a reviewing task approved *since the last decline*, no recent failure and no open contrast. An override informs: it is shown with the habit and does not make it ineligible. The open contrast is read the same way (owner ruling, 2026-12-20: "contrasts count since the last decline"): only uses after the newest decline can form one, so a contrast that exists only between uses up to the decline is history (`contrastsBeforeDecline`), shown in the offer as "Contrast before the last decline" and no longer blocking; a new contrast formed from uses after the decline blocks as before. A `Stands` or `Overrides` decision keeps its meaning. Any rejection of a use, whether a reviewing task turned the result back or the keeper declined the habit's approval task, restarts the count from zero; a rejected use is itself not a verified use; after a restart the same threshold is met again from scratch. There is no permanent rejected flag and no quarantine (the owner extended the ruling to quarantine): a text habit a replayed result was turned back for replays again after the minimum of new accepted runs, with no keeper act. Nothing is deleted, and the offer states the counts before and since the last decline without judging words. The only standing stops are the keeper's own explicit acts: **Revoke** on a text habit and turning off continued use on an effect habit.
- **The promotion ladder is retired (owner ruling).** No rungs, no `approve`/`promote`/`demote`.
- **Text habit formation is not limited by role capability (owner ruling).** Any reviewer-approved, effect-free, untrusted-free single text output can be a source; the minimum of runs (3), the skeleton share (40%) and the runs a template is built from (8) are the keeper's settings, with those defaults.

## 10. Actions in memory

Actions are consolidated like every other memory, with one rule of their own (`aive_memory::consolidate::action::contrast`): two actions contrast only when the same call with the same values once ran and once failed.

### The replayable body

`ActionBody` is the exact call: operation, arguments, gate and effect. It is written when the call happens, to the procedure sidecar, content-addressed, and the habit's operation is `service:mcp-action:<address>`. The memory text holds the arguments too, but a part longer than a chunk is stored as several, so the text is never the body. `McpActionExecutorIntegration` replays it with no model call, through the MCP host's consent.

What makes no body, and so never replays:

- an operation that is not `mcp:`;
- a call to the script sandbox (`run_script`);
- a call over 64 KiB.

**Vendor CLI calls** are banked as actions and never replayed: the executor can only carry out an MCP call. The operation is `cli:<agent>/<tool>`, the gate is `None`, no effect is declared, and the answer is cut at 20,000 characters. A Claude Code call counts once its `tool_result` has named it. Codex's JSONL is read by `aive_memory::habits::codex`, whose header has the table of item shapes; it follows the documented `codex exec --json` form and has not been checked against a live Codex.

### Slotted calls

Calls of one frame (the same tool and argument names) that differ in an argument become a `SlottedActionBody`, derived from the exact bodies and never stored. Arguments that never differ are constants; the others are slots, filled at replay from the event that recalled it.

- A slot is filled only when every value it took is a whole number (Number) or one identifier-like token (Identifier), from the one such token the event states.
- There is at most one slot of each kind, and the event must say every word of the constant text arguments.
- Ambiguity, free text, a flag or a list make the fold unreplayable, so the agent does the work as before.
- The folded calls count as one habit (`ActionHabits.aggregate`): uses added, failures, contrasts and overrides standing.

### Runs fold into the habit (Rust: `habits::fold`)

Owner ruling: "Fold habits." One record a run grows with use for ever, so a habit never plateaus. Folding is done by the procedure store in the write that adds a receipt.

- **Same action only.** Two runs are added together when operation, slot values, environment, executor kind, outcome and review verdict are all equal. Values that differ are separate records, each with its count, so the slot registers and the open contrast stay exact. Meaning is never compared. An agent's call with other arguments is another operation, because the exact call is what replays.
- **What the record is.** The newest run's own receipt with `folded`: how many runs, the first time, the newest three times (what recent outcomes read) and the operations that followed, each order once, up to the longest sequence (six steps).
- **What stays whole.** The workflow's newest six finished runs (five can still follow another in a sequence, and the last one's review is still to come), unfinished runs, flags, decisions, declined approvals, and receipts that name no operation.
- **Counts since a decline or a decision.** Runs on either side of the habit's newest decline, `Stands` or override are not added together until a newer one takes its place.
- **Nothing counts twice.** A workflow's tasks are reported again when it resumes after a restart, so each folded receipt of a task leaves a 64-bit mark. Agent calls are reported once and leave none. A review that arrives after its run was folded moves one use to the reviewed count.
- **No longer kept** of an older run: its task run id, its exact time and its artifact counts. The run's episode in the memory bank is untouched. Procedure proposals, which need a run's own episode, read the newest run of each record.
- **Limits.** Runs fold inside their own workflow's bank; the same habit used in many workflows has a record in each. A sequence's step reviewed after five more were done keeps the verdict it had when folded. Between banks, runs older than the newest three count at the first time, so a decline in another workflow can leave uses out of "since the decline", never add them.
- **Measured** (one workflow, made-up runs): 5,000 runs took 6.4 MB as receipts; folded, 0.6 MB for eight steps repeated in order and 2.0 MB for twenty done in random order. Habits and sequences formed from both were equal.

### Slotted multi-step macros (Rust: `habits::sequences::form_slotted`, `habits::macros`)

- **Formation.** A *slotted sequence* is the same frames in the same order, consecutive and finished at distinct instants, in at least three runs, where at least one step took more than one exact call across those runs. A chain of exactly repeated calls stays a `FormedSequence`; a window with a call whose body is not in the sidecar is not formed; a shorter chain inside a longer one seen in exactly the same runs is left out.
- **Recall.** The event must say every constant word of the first step; every step is then filled from the same event by the single-call rules above. The chain has at most one slot of each kind across all its steps (the event cannot say which value goes where otherwise), else it is not recalled and the agent does the work as before.
- **Bodies.** Each filled call is an ordinary body. The recalled reference is the exact `seq:<op>><op>` of those calls, so launching and live firing are the exact chain's; the steps of a recalled chain are not also added one by one. A chain whose filled calls were already made exactly is left to the exact chain.
- **Reach.** `habit_refs_recall` runs over what Kotlin hands in: the receipts, the sidecar bodies in reach and what the replay ledger holds. `MemoryLayerController.habitRefsFor` holds the filled calls in memory and writes one to the sidecar only when it is proposed; `habitSequenceTasks` resolves the chain.
- **Gates.** Each step is eligible as any habit is: its frame's calls added up (`ActionHabits.aggregate`), three completed uses since the last decline, a decline restarting the count. Each step is added with or without an approval task by [the rule](#approval-of-a-proposed-or-replayed-step). A different fill is a different address, so a step that asks, asks again for each new fill.

### Open decisions

Each is the owner's; the present behaviour is in brackets.

- Whether the operation name should be the keeper's server name, which is readable but can change and collide. [The server's id; a server removed and added again is a different operation. Characters outside `[A-Za-z0-9._:/-]` become `_`.]
- Whether a body is written when the call happens or when a fold first makes a habit. [When the call happens.]
- Strength levels above low, and what moves a habit between them. [None.]
- Whether habits form across all of a project's runs or only along a run's own lineage. [The project's, read-only.]
- Whether a keeper's override weighs more than an agent's, and how long one lives with no cue match. [The same; for ever.]
- Whether an unused habit fades. [It does not.]
- How far down the consumers a results window reaches. [Direct consumers.]
- Whether a model's decision should require that it was offered the habit, and whether `HabitDecisions.INSTRUCTION` is added when an offer has an open contrast. [No; no.]
