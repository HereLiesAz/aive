# Remembering is part of the memory

**Status: design.** This is the owner's model of recall, written down before it is built. It replaces the passages that say surfacing writes nothing to a stored memory (`Memory-layer.md`, "What an agent sees in its chat"; `GRIP.md`), which describe a retreat from this model, not the model. Where this document and those passages disagree, this one is the intent.

## The principle

When a memory is accessed, it is saved again along with the recollection.

- Remembering becomes part of the memory. That **strengthens recallability** (the memory is easier to reach the next time) and it can **dilute the original** (the memory becomes less specific).
- Losing specificity is **not a rule**. It is an effect that can, and usually does, happen. If a memory can be saved again losslessly, it is.
- Some memories are saved in great detail. They keep it longer, because the fade is measured against each memory's own original size, not a flat length.
- What is recalled is **not only the gist**. The gist line is the shallow end of the depth ladder (tags and categories, key phrases, summaries, the finer memories those were condensed from, the original episode). A thought that lingers goes deeper, and what it recalled at that depth is what is saved again.

## What already exists, and what does not

| Piece | Where | State |
|---|---|---|
| Depth ladder and dwell | `MemoryDwell`, `MemoryDepth`, `recallSummaries` | built |
| Gist rendering for the chat (240 characters, 400 at the deepest level) | `MemoryGist.kt` | built; a display limit only, storage is unchanged |
| Fade as a limit: a memory's size budget follows an S-curve over its rewrite passes, relative to its own original size, with a floor | `MemoryRewrite.kt`, `Memory-layer.md` "Size: a memory never grows" | built; applies only when a rewrite happens |
| Exact repeats rewrite nothing (every contributor states the version's text) | `MemoryRewrite.isExactRepeat` | built; this is the lossless case |
| Occurrence count and widening time range | `MemoryTimeRange.kt` | built; recollections raise the count |
| Hebbian links for memories recalled together | `MemoryCoRecall.kt` (kept), `MemoryRecollectionLinker.kt` | the linker is built and wired into consolidation; `MemoryCoRecall` itself stays unwired |
| Access event edge `Recalled` | `MemoryRelationKind.Recalled`; read in `MemoryTool` and `MemoryWeb` | written by `MemoryRecollectionLinker` |
| The recollection saved again | `MemorySessionObserver.noteRecollection`, `onSessionStarted` | built: recalls delivered while a session runs (the cue cloud, followed tags and their summaries) and the prompt's own recall blocks (`Relevant memory`, `Memory timeline`), each naming the memories it recalled |
| How much of a recall is shown and saved | `recallChars` in `MemoryGist.kt` | built for the deepest level: the memory's text cut to size × importance (importance includes associative strength, read from the memory's links at delivery), between the detail gist line and a ceiling of 1,500 characters; the shallower levels keep the gist line |

## The rule that follows

1. **Recall is saved with the session.** What memory delivered (at whatever depth the thought reached) is banked as a part of the session, labelled as a recollection, together with the thought that prompted it (the agent's own thinking is already banked). It carries the addresses of the memories it delivered, so the engine can tell which memories were recalled.
2. **The engine links, it does not judge.** In the association stage, the memories the session produced are linked to the memories that were recalled, and memories recalled together are linked to each other (the Hebbian links: `MemoryCoRecall`'s cadence and weight, with the counts read from stored edges so they survive a restart). Weights add as independent evidence, as every association does.
3. **Consolidation folds it like anything else.** A recollection that restates a memory exactly folds without rewriting it (only the occurrence count and time range change). A recollection that is shorter, looser or reworded is folded under the memory's size budget, and the specificity it lacks is what the fold loses. Detail that does not fit becomes a separate linked memory (`detail:<id>`), so nothing is destroyed; the earlier version stays as history.
4. **No fixed rate.** There is no per-recall amount of fading. How much is lost is whatever the fold of that particular recollection costs.
5. **Raw episodes are separate.** They are kept for good: there is no retention setting, and nothing is purged or forgotten.

## Invariants kept

- Storage stays add-only. Recall adds an episode part, nodes and links; it changes and removes nothing.
- Clerks do not judge truth, correctness or contradiction. A recollection is source material like any other text; a contrast with the memory it recalls is marked `Diverges` by the same engine step as any other.
- Banked text is stored as supplied (no scrubbing on ingest), and recalled text is shown as it is, with no note on how to treat it.
- Provenance stays reachable: a recollection names the memories it recalled, and the memories it folds into keep their sources.

## Where "surfacing writes nothing" came from

It is not in the owner's model. `archive/Memory-model-gap.md` (the 2026-12-02 audit) quotes the model verbatim, and nothing in that quote says recall leaves memory unchanged: it says memories "condense around commonalities", so "actual precision isn't possible, just like with human memories". The line "surfacing never changes a stored memory" appears in the audit's own "reduced to tests" step, where an assistant restated the model in its own words. The audit then marked `MemoryCoRecall` and `recordAccess` as contradicting it, and they were unwired (`recordCoRecall` and `recordAccess` removed; `MemoryCoRecall` kept only for its test). That is why the Hebbian linker has no caller and `Recalled` has readers and no writer.

## How much of a recall is shown and saved again

The owner's rule: it follows the **size and importance of the memory**. The docs do not give a formula, so this is the proposal, built from measures that already exist:

- **Size** is the memory's current size budget (`memoryRewriteLimit`), which is relative to its own original size, so a memory saved in great detail has a large budget.
- **Importance** is the contributor weight `w = confidence × (1 − (1 − salience)(1 − strength))`, the same measure a fold uses to decide what to keep.
- How much of a recalled memory is shown, and so saved again, is its current text cut to `size × importance` (never below the gist line, never above the text), at the deepest level reached. The flat gist length (240, 400 at the deepest level) and the 6,000-character block cap become a ceiling and a floor, not the rule.

## Open points

- The formula above was confirmed by the owner in principle ("that sounds right"), without a remembered original; replace it if the original turns up. Associative strength at delivery is the accumulated weight of the memory's `SimilarTo` and `AssociatedWith` links in the bank view it was recalled through (`associativeStrength`).
- Guards against a recollection of a recollection growing without bound; exact repeats folding to nothing is the first guard, and the novelty window (a memory at the same depth is held back) is the second.
