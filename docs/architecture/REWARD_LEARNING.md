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

- Per-delivery memory records (origin, size, uptake, session outcome): `memory/MemoryDeliveryLedger.kt`, shown in Settings > Memory.
- Opt-in sharing of those counts, proposal counts and typed notes: Settings > This device, [`../PRIVACY.md`](../PRIVACY.md).
- The router's cost-per-success ranking.

## Gaps

- Nothing tunes itself from these records or from task outcomes yet (`QueenScoreLedger` and `ChoiceOutcomeLedger` foundations added in `workflow/improvement/QueenScoreLedger.kt`, uncompiled until CI).
- `SwarmEvidence.of` is now wired into `launchSavedWorkflow` (`ApplicationRuntimeWorkflowLibrary.kt`, `LoopEvidenceLaunchTest.kt`).
- No persistent score store, runtime call sites, or breakdown UI view yet.
- The Queen's planning packet carries no memory ([`../Memory-for-agents.md`](../Memory-for-agents.md)). *Proposed:* give her the project's and repository's banks when she plans.

## Recall reach (open)

Recall searches run, project and repository banks, then every other bank; heredity only orders equal relevance. The owner leans to a first pass along the lineage and a broader search done later, not sent with the prompt, and suspects the broader one finds noise. To be decided from the delivery records' outside-heredity counts.

*Proposed:* search only heredity before a prompt; look across unrelated banks during sleep, making links only; follow such a link later only from a lineage memory.
