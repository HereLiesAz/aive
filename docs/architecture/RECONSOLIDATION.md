# Remembering is part of the memory

**As built**, but for the open points at the end. This is the owner's model of recall.

## The principle

When a memory is accessed, it is saved again along with the recollection.

- Remembering becomes part of the memory. That **strengthens recallability** (the memory is easier to reach the next time) and it can **dilute the original** (the memory becomes less specific).
- Losing specificity is **not a rule**. It is an effect that can, and usually does, happen. If a memory can be saved again losslessly, it is.
- Some memories are saved in great detail. They keep it longer, because the fade is measured against each memory's own original size, not a flat length.
- What is recalled is **not only the gist**. The gist line is the shallow end of the depth ladder (tags and categories, key phrases, summaries, the memories those were consolidated from, the original episode). A thought that lingers goes deeper, and what it recalled at that depth is what is saved again.

## Where it is in the code

| Piece | Where |
|---|---|
| Depth ladder and dwell | `MemoryDwell`, `MemoryDepth`, `recallSummaries` |
| Gist rendering for the chat (a display limit; storage is unchanged) | `MemoryGist.kt` |
| A recollection that restates a memory is merged with it | `aive_memory::consolidate::consolidation` |
| Occurrence count and widening time range, which recollections raise | `MemoryTimeRange.kt` |
| The recollection saved: what was delivered while the session ran, and the prompt's own recall blocks, each naming the memories it recalled | `MemorySessionObserver.noteRecollection`, `onSessionStarted` |

Memories recalled together get no link to each other; they share the tags they hold. The Memory Web counts recalls from the recollections
banked with each session.

## The rule that follows

1. **Recall is saved with the session.** What memory delivered (at whatever depth the thought reached) is banked as a part of the session, labelled as a recollection, together with the thought that prompted it (the agent's own thinking is already banked). It carries the addresses of the memories it delivered, so the engine can tell which memories were recalled.
2. **What was recalled gets heavier.** The recollection says what the memory says, so it holds the same tags, and consolidation merges the two and adds their weight.
3. **Consolidation treats it like anything else.** The merged memory says what both said, in their words, a little shorter than the two together. The memories it was made from stay.
4. **No fixed rate.** There is no per-recall amount of fading. How much is lost is whatever that merge costs.
5. **Raw episodes are separate.** There is no retention setting, and nothing is purged or forgotten.

## Invariants kept

- Storage stays add-only. Recall adds an episode part, nodes and links; it changes and removes nothing.
- Clerks do not judge truth, correctness or contradiction. A recollection is source material like any other text; a contrast with the memory it recalls is marked `Diverges` by the same engine step as any other.
- Banked text is stored as supplied (no scrubbing on ingest), and recalled text is shown as it is, with no note on how to treat it.
- Provenance stays reachable: a recollection names the memories it recalled, and a consolidated memory keeps links to what it was made from.

## How much of a recall is shown and saved again

The owner's rule: it follows the **size and importance of the memory**. The formula is `recallChars`:

- **Size** is the length of the memory's text.
- **Importance** is the contributor weight `w = confidence × (1 − (1 − salience)(1 − strength))`.
- How much of a recalled memory is shown, and so saved again, is its current text cut to `size × importance` (never below the gist line, never above the text), at the deepest level reached. The gist line (240 characters, 400 at the deepest level) is the floor; 1,500 characters a memory and 6,000 a block are the ceilings.

## Open points

- The owner confirmed the formula in principle ("that sounds right"). It is not the owner's own formula. Associative strength is that of a link the keeper made by hand (a bridge card), else zero.
- Nothing is built specifically to stop a recollection of a recollection from growing. Two things limit it: an exact repeat adds no text when merged, and the novelty window holds back a memory already shown at the same depth.
