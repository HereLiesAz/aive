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
| Hebbian links for memories recalled together | `MemoryCoRecall.kt` | built, **unwired** |
| Access event edge `Recalled` | `MemoryRelationKind.Recalled`; read in `MemoryTool` and `MemoryWeb` | read, **no writer** |
| The recollection saved again | the session observer | **not built**: memory's own injected text is dropped by design (`MemorySessionObserver`, "not experience to bank again"), and the prompt's recall block is filtered out of the capture |

## The rule that follows

1. **Recall is saved with the session.** What memory delivered (at whatever depth the thought reached) is banked as a part of the session, labelled as a recollection, together with the thought that prompted it (the agent's own thinking is already banked). It carries the addresses of the memories it delivered, so the engine can tell which memories were recalled.
2. **The engine links, it does not judge.** In the association stage, the memories the session produced are linked to the memories that were recalled, and memories recalled together are linked to each other (the Hebbian links: `MemoryCoRecall`'s cadence and weight, with the counts read from stored edges so they survive a restart). Weights add as independent evidence, as every association does.
3. **Consolidation folds it like anything else.** A recollection that restates a memory exactly folds without rewriting it (only the occurrence count and time range change). A recollection that is shorter, looser or reworded is folded under the memory's size budget, and the specificity it lacks is what the fold loses. Detail that does not fit becomes a separate linked memory (`detail:<id>`), so nothing is destroyed; the earlier version stays as history.
4. **No fixed rate.** There is no per-recall amount of fading. How much is lost is whatever the fold of that particular recollection costs.
5. **Raw episodes are separate.** Their retention is the keeper's setting (`rawRetention`), not the size curve.

## Invariants kept

- Storage stays add-only. Recall adds an episode part, nodes and links; it changes and removes nothing.
- Clerks do not judge truth, correctness or contradiction. A recollection is source material like any other text; a contrast with the memory it recalls is marked `Diverges` by the same engine step as any other.
- Banked text is scrubbed (`ControlRedaction`), and recalled text is still framed as untrusted when it is shown.
- Provenance stays reachable: a recollection names the memories it recalled, and the memories it folds into keep their sources.

## Open points

- How much of a deep recall to save again when it is long (the prompt block is cut at 6,000 characters today).
- Whether the gist length shown in the chat should follow how detailed a memory is, instead of a flat 240. It affects only what the agent sees.
- Guards against a recollection of a recollection growing without bound; exact repeats folding to nothing is the first guard, and the novelty window (a memory at the same depth is held back) is the second.
