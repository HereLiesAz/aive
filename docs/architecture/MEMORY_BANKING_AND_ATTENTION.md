# Memory banking and attention

**As built.** What goes into memory, and how readily it comes back to an agent's attention. How recall finds and ranks is in [GRIP](GRIP.md); what the agent sees is in [Memory for agents](../Memory-for-agents.md).

## Associative before explicit

Memory surfaces the cheapest useful cue first. A few related tags are often enough for a model to remember what it was doing, what else it meant to do, or which tools it has. Only when the agent stays on a topic does recall go deeper:

~~~text
tags and categories, with a one-line gist
    -> key phrases
    -> summaries
    -> the detail they were made from
~~~

This keeps recall cheap in context, and lets the agent recollect from a cue rather than be told. Raising attention brings cues more often and more of them; it does not dump remembered passages.

## What is banked

A session banks into its workflow run's bank, and only there; a session outside any run is its own root ([Workflow banks and lineage](../Memory-layer.md#workflow-banks-and-lineage)). The whole session is banked when it ends: what the agent was asked, saw, thought, tried and produced, and what memory supplied to it. It is read in bounded packets, but nothing is left out.

- A bare `/remindme` sends the session so far early.
- A memory the keeper writes by hand, and a trained role's lessons, go to the front of the consolidation queue (`MemoryQueuePriority.Next`, first in first out among themselves), so they are usable soon. After that they are ordinary memories.

**There is no reminder engine**: no timers, no triggers, no marks for done. An unfinished follow-up comes back because later work touches the same tags. Finishing it does not remove it; the finish is one more event, banked beside it.

## The attention dial

The dial (0 to 1, 0.5 by default) sets how readily associated cues enter an agent's context. It belongs to attention, not to the clerks. It never changes, ranks down or removes a memory. The keeper sets the default level in the Memory place › Recall and consolidation.

The gate (`MemoryAttentionPolicy`, `MemoryAttention.kt`) varies with the dial:

| | Dial at 0 | Dial at 1 |
|---|---|---|
| Similarity a cue must reach | 0.92 | 0.45 |
| Tokens between cues | 2,048 | 128 |
| Tags at once | 1 | 8 |

And at every level:

- **Novelty:** a memory surfaced within 2 cue intervals is not surfaced again at the same depth.
- **Distinctness:** the gate reads the strongest hit plus half its lead over the mean of the rest, so one memory that stands out opens it more readily than many equally close ones.
- **Hysteresis:** once open, the gate closes only 0.05 below the threshold, so recall does not flicker.
- **Bursts:** up to 2 cues may come back to back, then one more per interval.

**Lowering one agent's level is temporary.** A lowered level climbs back toward the baseline as tokens are used, over 256 tokens for a shallow dip and up to 4,096 for the deepest, and comes to rest a quarter of the dip above the baseline until the baseline is set again. Tokens, not the clock, measure effort here. So a focused agent cannot silence its own memory for good. The keeper does this for one agent at work beside the default level: **Hold back for a while** lowers it to 0 (`MemoryLayerController.suppressAttention`), and another level sets its baseline for as long as it works (`setAttentionLevel`). An agent has no command to turn its own dial.

What an agent asks for by its own words (a `#tag`, "let me see what I remember about", an echo of a cue) bypasses the dial ([Recall triggers in thought](GRIP.md#recall-triggers-in-thought)).

## Delivery measurement

Every memory put in front of a model is recorded once per delivery (`MemoryDeliveryLedger`), to answer how often a memory from outside heredity is delivered, and at what size. It is measurement only: it holds no memory text, and nothing reads it back into recall, so no memory is ranked down, gated or hidden by it.

- **Origin:** the run's lineage (the runs it continues and those that continue it), its project's banks, its repository's banks, or outside heredity. A direct conversation attached to no run is `unscoped`, since it has no heredity to be inside.
- **Size:** tag, key phrase, gist, summary or detail. A memory pulled deeper after it was first supplied small gets its own record.
- **Delivered:** what the entry recall built is recorded when the session starts with those blocks (a block context packing dropped is not counted); mid-session messages when the provider accepts them, and otherwise when they arrive with a later prompt; plan drafts and direct-chat tags when supplied.
- **Uptake:** `confirmed` (the provider accepted the message, or reported that it rendered the whole prompt), `followed` (the agent's later words took up the delivered tag), or `unknown`. Nothing shows that a memory was not used.
- **Outcome:** how the session ended (completed or failed), else unknown. It is the session's status, not a score of the work.

A delivery keeps a record of its own for at least 35 days. Older records are added up, by month and by the four things above, so the counts stay whole and the device's settings do not grow by a record for every memory ever delivered.

**Memories delivered**, in the Memory place › Queue and work, shows the counts by size and origin; an opt-in shared report carries the aggregate rows ([Privacy](../PRIVACY.md#sharing-with-the-maintainer)). Limits: what a host tool reads for itself (`recallForHost`) and habit offers are not counted, and a message that waits through a restart is lost with its records.
