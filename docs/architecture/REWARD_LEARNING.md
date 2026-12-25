# Reward learning

Design. Nothing here is built except where a section says so. Source: the owner's statements of 2026-12-21; lines marked *proposed* are suggestions not yet ruled on.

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

## What exists

- **The score ledger** (`workflow/improvement/`: `QueenScoreLedger.kt`, `SettingsQueenScoreStore.kt`, `QueenScoring.kt`). One append-only store on the device; a line has points, time, the choice it came from and a key, so nothing is scored twice. A line later proved wrong gets a correction line naming it. Written, not compiled: the tests wait for CI.
- **What is scored, from signals an agent cannot write itself:**

| When | Signal |
|---|---|
| Plan | The keeper's decision: started as written, started after asking for the other size, or declined |
| Each step | The engine's journal: a test or CI step passing (also confirming the finished work it ran after), a retry, a failure, a rerun by the keeper |
| Antagonist's plea | A takeover *she* allowed, once the run finishes or fails |
| Suggestions | Go ahead or No thanks |
| End of run | Finished, failed or stopped, with the cost in the line |

- **The point values and weighting are not ruled.** They are the values first merged (plan +3/+1/-2, step +2 less retries, failure -2, plea ±2, run ±5 less retries, verdict ±4, suggestion ±1), in one place, `QueenScorePoints`. Finishing unchecked, a provider's fault, a stopped run and cost are worth nothing.
- **The breakdown** goes into her planning packet (`scoreBreakdown`), one entry per run with its total and lines, the last 8 runs. The Evolve panel shows the overall total.
- **The app's side:** each success a test or CI confirmed, and each failure, is kept as a choice record (role, provider, model, retries, cost). Nothing picks by them yet.
- The memory layer does not read the ledger.
- Per-delivery memory records (origin, size, uptake, session outcome): `memory/MemoryDeliveryLedger.kt`, shown in Settings > Memory.
- Opt-in sharing of those counts, proposal counts and typed notes: Settings > This device, [`../PRIVACY.md`](../PRIVACY.md).
- The router's cost-per-success ranking.

## Gaps

- Nothing tunes itself from these records or from task outcomes (`ChoiceOutcomeLedger.selectCandidate` has no caller).
- There is no keeper's verdict on a run for the code to observe, so it is not scored.
- A refused plea, habit replays and revocations are not scored. A step that failed because its provider did still costs a point.
- A run replaced while not on screen gets its end scored when she next plans.
- `SwarmEvidence.of` is wired into `launchSavedWorkflow` (`ApplicationRuntimeWorkflowLibrary.kt`, `LoopEvidenceLaunchTest.kt`).
- The Queen's planning packet receives project and repository banks via `MemoryRuntimeBridge.heredityBanks` in `planAndDecide` (uncompiled until CI).

## Recall reach (open)

Recall searches run, project and repository banks, then every other bank; heredity only orders equal relevance. The owner leans to a first pass along the lineage and a broader search done later, not sent with the prompt, and suspects the broader one finds noise. To be decided from the delivery records' outside-heredity counts.

*Proposed:* search only heredity before a prompt; look across unrelated banks during sleep, making links only; follow such a link later only from a lineage memory.
