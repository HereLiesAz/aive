# Remembering is part of the memory

**Status: design.** This is the owner's model of recall, written down before it is built. It replaces the passages that say surfacing writes nothing to a stored memory (`Memory-layer.md`, "What an agent sees in its chat"; `GRIP.md`), which describe a retreat from this model, not the model. Where this document and those passages disagree, this one is the intent.

## The principle

When a memory is accessed, it is saved again along with the recollection.

- Remembering becomes part of the memory. That **strengthens recallability** (the memory is easier to reach the next time) and it can **dilute the original** (the memory becomes less specific).
- Losing specificity is **not a rule**. It is an effect that can, and usually does, happen. If a memory can be saved again losslessly, it is.
- Some memories are saved in great detail. They keep it longer, because the fade is measured against each memory's own original size, not a flat length.
- What is recalled is **not only the gist**. The gist line is the shallow end of the depth ladder (tags and categories, key phrases, summaries, the memories those were consolidated from, the original episode). A thought that lingers goes deeper, and what it recalled at that depth is what is saved again.

## What already exists, and what does not

| Piece | Where | State |
|---|---|---|
| Depth ladder and dwell | `MemoryDwell`, `MemoryDepth`, `recallSummaries` | built |
| Gist rendering for the chat (240 characters, 400 at the deepest level) | `MemoryGist.kt` | built; a display limit only, storage is unchanged |
| Repeats | `aive_memory::consolidate::consolidation` | built; a recollection that restates a memory is merged with it, and what they say in common gets heavier |
| Occurrence count and widening time range | `MemoryTimeRange.kt` | built; recollections raise the count |
| Links between memories recalled together | none | removed on 2026-12-29 with every other link between memories; memories that came up together share the tags they hold |
| Access event edge `Recalled` | `MemoryRelationKind.Recalled` | read in older banks only; the Memory Web counts recalls from the recollections banked with each session |
| The recollection saved again | `MemorySessionObserver.noteRecollection`, `onSessionStarted` | built: recalls delivered while a session runs (the cue cloud, followed tags and their summaries) and the prompt's own recall blocks (`Relevant memory`, `Memory timeline`), each naming the memories it recalled |
| How much of a recall is shown and saved | `recallChars` in `MemoryGist.kt` | built for the deepest level: the memory's text cut to size × importance (importance includes associative strength, read from the memory's links at delivery), between the detail gist line and a ceiling of 1,500 characters; the shallower levels keep the gist line |

## The rule that follows

1. **Recall is saved with the session.** What memory delivered (at whatever depth the thought reached) is banked as a part of the session, labelled as a recollection, together with the thought that prompted it (the agent's own thinking is already banked). It carries the addresses of the memories it delivered, so the engine can tell which memories were recalled.
2. **What was recalled gets heavier.** The recollection says what the memory says, so it holds the same tags, and consolidation merges the two and adds their weight.
3. **Consolidation treats it like anything else.** The merged memory says what both said, in their words, a little shorter than the two together. The memories it was made from stay.
4. **No fixed rate.** There is no per-recall amount of fading. How much is lost is whatever that merge costs.
5. **Raw episodes are separate.** They are kept for good: there is no retention setting, and nothing is purged or forgotten.

## Invariants kept

- Storage stays add-only. Recall adds an episode part, nodes and links; it changes and removes nothing.
- Clerks do not judge truth, correctness or contradiction. A recollection is source material like any other text; a contrast with the memory it recalls is marked `Diverges` by the same engine step as any other.
- Banked text is stored as supplied (no scrubbing on ingest), and recalled text is shown as it is, with no note on how to treat it.
- Provenance stays reachable: a recollection names the memories it recalled, and a consolidated memory keeps links to what it was made from.

## Where "surfacing writes nothing" came from

It is not in the owner's model. `archive/Memory-model-gap.md` (the 2026-12-02 audit) quotes the model verbatim, and nothing in that quote says recall leaves memory unchanged: it says memories "condense around commonalities", so "actual precision isn't possible, just like with human memories". The line "surfacing never changes a stored memory" appears in the audit's own "reduced to tests" step, where an assistant restated the model in its own words. The audit then marked `MemoryCoRecall` and `recordAccess` as contradicting it, and they were unwired and later removed.

## How much of a recall is shown and saved again

The owner's rule: it follows the **size and importance of the memory**. The docs do not give a formula, so this is the proposal, built from measures that already exist:

- **Size** is the length of the memory's text.
- **Importance** is the contributor weight `w = confidence × (1 − (1 − salience)(1 − strength))`.
- How much of a recalled memory is shown, and so saved again, is its current text cut to `size × importance` (never below the gist line, never above the text), at the deepest level reached. The flat gist length (240, 400 at the deepest level) and the 6,000-character block cap become a ceiling and a floor, not the rule.

## Open points

- The formula above was confirmed by the owner in principle ("that sounds right"), without a remembered original; replace it if the original turns up. With no stored links between memories, associative strength is that of a link the keeper made by hand (a bridge card), else zero.
- Guards against a recollection of a recollection growing without bound; exact repeats folding to nothing is the first guard, and the novelty window (a memory at the same depth is held back) is the second.
