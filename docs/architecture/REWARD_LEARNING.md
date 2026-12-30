# Reward learning

What is built is under "What exists"; the rest is design. Source: the owner's statements of 2026-12-21 and rulings of 2026-12-25; lines marked *proposed* are suggestions not yet ruled on.

The aim: the app and the Queen correct and improve themselves from what happens. It does not add abilities the models lack.

## Owner's rules

- Both the Queen and the app learn.
- The Queen is responsible for the plan **and** for the workers she chose. Both are areas where she scores.
- One end point scores a whole run.
- Along the way she is scored on everything she does; any score that can be given before the end is given then.
- Every score, early or final, is broken down for her: how and where it was earned.
- The Antagonist's pleas are her existing way to redeem herself.
- What is measured should feed self-correction, in particular memories delivered larger than tags. Users may opt in to share it.

## What scores

| When | What |
|---|---|
| Plan | Started as written, edited or declined |
| Each step | Her choice of worker: passed, retried or failed |
| Antagonist's plea | Her ruling, once its outcome shows |
| Suggestions | Go ahead or No thanks |
| End of run | Finished or not, total cost, the keeper's verdict |

A score line records points, time, and the choice of hers it came from. A line later proved wrong gets a correction line; it is not rewritten.

*Proposed:*
- Weighting: the keeper's verdict first, then finishing, then cost.
- A rescued run never outscores a clean one: retries and extra spend still count.
- Not scored: what no plan could avoid (provider outage, the keeper stopping for their own reasons); rulings that were the keeper's, not hers.
- A step's worker is also scored on its own, so she learns whether the plan or the pick failed. This does not reduce her score.

## Rules that bound it

- Only signals the agent cannot write itself: tests, CI, keeper actions, habit replays and revocations, spend.
- Reward steers choices (role, model, procedure, habit). The memory layer still does not judge: nothing is ranked down, gated or hidden.

## The app's side (*proposed*)

1. One ledger joining every task's choices to its outcome.
2. Pick by results: mostly what has worked, sometimes an alternative.
3. Train the small local models on accepted work against rejected work; replace a model only when it wins on held-out tasks.

One person's runs give few outcomes, so learning is slow; shared reports help only if they carry outcomes.

## Ruled 2026-12-25

- The user can give a verdict on a finished run; it feeds the keeper-verdict score.
- The point values are self-improvable: they start from the values first merged, and the app then sets the values that best motivate self-improvement.
- Against gaming: a change of values is judged by run outcomes (finished, retries, the user's verdict), never by score totals; values are bounded and their signs fixed; every ledger line keeps the points it was given; the scored party (the Queen and her agents) can neither set values nor give verdicts.

## Ruled 2026-12-30: scoring is retroactive

The owner: "even when a hive is scored well for the result it created, if that result is later discovered to fall short of what was needed from it, the app doesn't continue down the road behaving as if it scored well. The difference between real life results and the results of a game is that the game ends."

- The end of a run gives its first score, not its last.
- A correction has to reach what was built on the score, not only the total.
- Partly built. A step you run again has its earlier pass taken back, and the choice of Source follows both that and your verdict. The rest of the design, and what stands in the way, is in [`../Procedural-Ecosystem.md`](../Procedural-Ecosystem.md), "Retroactive scoring".

## The values and how they are tuned (`ScoreValues.kt`)

| Value | Sign | Starts at |
|---|---|---|
| Plan started as written / edited / declined | + / + / − | 3 / 1 / 2 |
| Step passed its test or CI | + | 2 |
| Each retry (off the step and off the run) | − | 1 |
| Step failed | − | 2 |
| Plea held / failed | + / − | 2 / 2 |
| Suggestion taken / declined | + / − | 1 / 1 |
| Run finished / failed | + / − | 5 / 5 |
| The keeper's verdict | ± | 4 |

Only the size of a value moves, between 1 and 10. An unchecked finish, a provider's fault, a stopped run, an unreviewed plan and cost stay worth nothing.

*The tuning rule (the assistant's choice of mechanism; the owner may change it):*
- A run's quality, from outcomes only: verdict (good 4, none 2, poor 0), plus 2 if it finished, plus 2 if it finished without retries (1 after one retry). A stopped run and a declined plan are not judged.
- Over 8 ended runs planned under one set of values, the qualities are summed. First the accepted values are measured; then one value is moved by one (in a fixed rotation: each value up, then down) and the next 8 are measured.
- Strictly better: the move is kept and tried once more. Otherwise the accepted values return, are measured again, and the next move follows.
- A change takes hold when a plan is recorded. Every change is appended to the score store (`ScoreValueEpoch`), and each line records its points and the version of values; a run is scored with one version throughout.
- Limits: a window of 8 runs is noisy, and runs differ in difficulty, so a move can be kept or dropped by chance. Outcomes are what the swarm produces, so a Queen who planned only easy steps would raise them; the verdict is the one signal she cannot influence by shaping the work.

## What exists

- **The score ledger** (`workflow/improvement/`: `QueenScoreLedger.kt`, `SettingsQueenScoreStore.kt`, `QueenScoring.kt`). One append-only store on the device; a line has points, the version of values they were given under, time, the choice it came from and a key, so nothing is scored twice. A line later proved wrong gets a correction line naming it.
- **What is scored, from signals an agent cannot write itself:**

| When | Signal |
|---|---|
| Plan | The keeper's decision: started as written, started after asking for the other size, or declined |
| Each step | The engine's journal: a test or CI step passing (also confirming the finished work it ran after), a retry or a reassignment to another role (counted alike), a failure, a rerun by the keeper. A failure the provider caused is recorded at 0, and a run it ended is not judged (no run-end points, no plea) |
| Antagonist's plea | A takeover *she* allowed, once the run finishes or fails |
| Suggestions | Go ahead or No thanks |
| End of run | Finished, failed or stopped, with the cost in the line |

- **The point values** are in `ScoreValues` and tuned by the app (above).
- **The keeper's verdict:** once a run the Queen planned has finished or failed, the chat shows **Good result** / **Poor result** over the feed until one is tapped, and Swarm › **Past hives** asks the same of any earlier one that has none. One verdict a run, a line of its own (`ApplicationRuntime.giveRunVerdict`, reached only from those two controls; no tool or protocol calls it). It asks for nothing: no badge.
- **The breakdown** goes into her planning packet (`scoreBreakdown`), one entry per run with its total and lines, the last 8 runs. The Evolve panel shows the overall total.
- **The app's side:** each success a test or CI confirmed, and each failure, is kept as a choice record (role, provider, model, retries, cost). A step the keeper left to the app goes mostly to the Source that has done best in that role, and about one time in seven to another, one not tried yet if there is one (`ChoiceOutcomeLedger.selectCandidate`, called by `AgentProviderRegistry.select`). A retry counts as a failed attempt. What a Source is expected to do is worked out from the whole record at every choice (`standingOutcomes`): a success taken back by a retry or by the keeper running the step again, or whose run the keeper's latest verdict calls poor, stops counting at once. A pin and the keeper's own order of Sources come first. The command-line engine keeps no record, so it takes Sources by turn.
- **The same record picks more than the Source.** One rule (`ChoiceOutcomeLedger.choose`) and one record, read by the part being chosen (`ChoicePart`); no model is called for it, and with nothing recorded the usual one stands:

| Chosen | Between | Where |
|---|---|---|
| Role | The active roles with the authority a step needs, for steps the app itself adds: writing tests, picking an environment, checking | `AgentProviderRegistry.chosenRoles` |
| Model | Where you left a Source's model as it comes: its usual model, and those of the same Source whose listed prices are no higher | `AgentProviderRegistry.chooseModel`, `AgentProvider.choosableModels` |
| Procedure | The formed sequences that match the objective and whose steps may all be repeated | `HabitStepReplay.plan` |
| Habit | The formed habits that share the most words with the objective | `HabitStepReplay.plan` |

  A habit's step is done by the engine, so its own end is its result; a procedure succeeds when its last step does and fails when any does. Either is taken back when a step of it is run again. A text habit that can answer a step outright still always does: the other choice there is a model call.
- The memory layer does not judge by the ledger: it is read only to pick which procedure or habit is proposed; none is hidden or ranked down.
- Per-delivery memory records (origin, size, uptake, session outcome): `memory/MemoryDeliveryLedger.kt`, shown in the Memory place.
- Opt-in sharing of those counts, proposal counts and typed notes: Settings > This device, [`../PRIVACY.md`](../PRIVACY.md).
- The router's cost-per-success ranking.
- **Training on accepted and rejected work, up to the training itself.** With **Keep training examples** on (off by default), each agent's step that a test, a CI step or a reviewer accepted or turned back is kept with that verdict, and a later verdict replaces an earlier one (`workflow/refinement/LadderDataset.kt`, [`../PRIVACY.md`](../PRIVACY.md#training-examples-off-by-default)). `tools/refinement_training` builds the corpus, trains a small model on it, judges it on held-out steps and writes a Store package for one that passed. Nothing has been trained.

## Gaps

- No model has been trained on accepted and rejected work: that needs some hundreds of kept examples, at least 40 of them turned back.
- A step you run again, and your verdict on a run, do not mark a kept training example as turned back; only tests and reviewers do.
- The role that reviews a plan is not picked by the record: a review comes before any step, so nothing recorded is about it. A role the Queen or you named for a step is never swapped.
- A step the app restarts half way (the app was closed) goes on with the Source's usual model; the record names the model that finished it.
- A verdict can be given only on the run on screen, and only until the next one starts.
- A process that can drive the app's own screen or edit its stored settings could give a verdict or change values; nothing defends against that.
- A refused plea, habit replays and revocations are not scored.
- A step escalated to the keeper (not reassigned) and then retried on their say is not counted as a failed attempt.
- A run replaced while not on screen gets its end scored when she next plans.

## Recall reach (decided, 2026-12-25)

Recall before a prompt stops at heredity: the run's lineage, its project's banks and its repository's banks. It does not search the other retained banks; explicit searches still do ([`Memory-layer.md`](../Memory-layer.md), "Workflow banks and lineage"). There is no setting for it.

*Proposed, not built:* look across unrelated banks during sleep, making links only; follow such a link later only from a lineage memory.
