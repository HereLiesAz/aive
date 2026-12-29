> **Superseded where it conflicts with [Memory-for-agents.md](../Memory-for-agents.md) and the owner's model: memory is not a tool; the only command is a bare `/remindme`; keyword clouds arrive by themselves in the agent's thinking and chat and go deeper the longer it lingers; recall is gist, never exact; a contradiction is reasoned out loud and its resolution is consolidated like everything else.**

# Temporal memory and weight

How memory is organized by time, and how weight adds up. Until 2026-12-29 this document also defined links made between memories for shared scope, time, identifiers or wording. They are gone: they were most of the memory's size, and recall answered better without them. What memories have in common is now the tags they hold ([The graph of tags](GRAPH_OF_TAGS.md)).

## Principle

Do not train a model to perform bookkeeping that deterministic code can perform exactly.

Time organization, provenance and orchestration scope are facts already stored with each episode; code reads them there.

These deterministic mechanisms do not decide what a memory means, whether it is true, whether two memories conflict, or which memory should win.

## Temporal retention ladder

Recent memory remains temporally granular. Older time windows roll upward into coarser derived buckets.

The active temporal index permits:

| Level | Maximum active buckets | Rolls upward to |
| --- | ---: | --- |
| 15 minutes | 8 | 1 hour |
| 1 hour | 6 | 6 hours |
| 6 hours | 3 | 12 hours |
| 12 hours | 2 | 1 day |
| 1 day | 7 | 1 week |
| 1 week | unlimited | — |

When a level exceeds its cap, the oldest active time window is folded into its parent time window. The newest memories therefore retain the finest temporal resolution while progressively older memories become coarser.

Examples:

- the first eight active quarter-hour windows remain quarter-hour windows;
- when a ninth quarter-hour window appears, the oldest quarter-hour window(s) belonging to the oldest one-hour period roll into that one-hour bucket;
- when more than six one-hour buckets remain active, the oldest one-hour period(s) roll into a six-hour bucket;
- the same process continues through 6-hour, 12-hour, day, and week levels;
- week buckets are never rolled up further.

The temporal index is **derived from immutable episode timestamps**. It does not require model inference or destructive persistence mutation.

A coarse bucket preserves the episode IDs represented by its finer source buckets. The underlying episodes, semantic nodes, tags, phrases, summaries, categories, and provenance remain untouched.

Temporal compaction is therefore retrieval/index compaction, not memory deletion.

The index buckets episodes by ingest time by default. Asked for valid time (`MemoryTemporalIndex.build(episodes, MemoryTimeAxis.Valid)`, `AgentMemoryLayer.temporalIndex(MemoryTimeAxis.Valid)`), it buckets each episode by when what it records happened (`occurredAtEpochMillis`), falling back to its ingest time. See [`docs/Memory-layer.md`](../Memory-layer.md#valid-time).

Consolidated memories follow the same idea for time. A raw memory keeps its exact time (the date its text states, else its episode's time). A consolidated memory carries a time range, `[earliest, latest]` over all its contributors, and an occurrence count (distinct source episodes); further consolidation takes the union, so ranges only widen. Recall shows the range and count; exact times stay with the memories it was made from. See [`docs/Memory-layer.md`](../Memory-layer.md#time-ranges-and-occurrences).

## A workflow writes only its own bank

Every workflow run has its own memory bank, and a workflow reads its ancestors' banks through its lineage bank (`LineageMemoryStore`; [`docs/Memory-layer.md`](../Memory-layer.md#workflow-banks-and-lineage)). Consolidation writes only the workflow's own records. Other workflows of the same project are readable at recall only.

## Weight adds up on a saturating curve

Independent support for the same thing adds with diminishing returns and never reaches certainty:

~~~text
combined = 1 - Π(1 - wi)
~~~

Repeated `0.50` support gives 0.500, 0.750, 0.875, 0.9375. This is deliberately not a sum and not a sum with a clamp.

It applies to a tag that several of the merged memories hold: the consolidated memory holds it once, at the combined weight. What the memories have in common therefore gets heavier as they are merged, and what only one of them said is kept at the weight it had.

~~~text
memory A holds "gradle" at 0.50
memory B holds "gradle" at 0.50

A + B -> consolidated memory C, which holds "gradle" at 0.75
~~~

Strength along a path of recall multiplies, and each further step costs a distance penalty, so an indirect reach is always weaker than a direct one.

Clerks and code never emit truth, correction, preference or reconciliation.
