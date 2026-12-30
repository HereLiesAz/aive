# The memory layer: the owner's design

This page records, in the owner's own words, what the memory layer is. Where any other document, plan or
code disagrees with it, this page is the authority and the other thing is wrong. It is written down so that
nothing built for the memory layer is built from a guess.

Source: the owner (Az), in conversation, 2026-12-19. Quotations are verbatim. Nothing here is the author's
interpretation unless marked **Reading (confirmed)**, which the owner confirmed as correct.

## What it is

> The memory layer is a separate process from any agents or sessions. When a session ends and the chat is
> processed by the memory layer, that bank of memories is now included, by heredity, in the banks that are
> searched to supply the memory tags, phrases, gists, summaries, and details as any of that agent's
> children's and ancestors' sessions continue.

**Reading (confirmed).** The memory layer is its own process. An agent or a session does not contain it. A
plugin or host that connects to it is only a conduit: it sends a finished chat in, and it carries the supplied
tags, phrases, gists, summaries and details back out. Heredity decides which banks are searched for a
continuing session. Nothing is ever written into another bank: "included by heredity" means searched, not
copied or integrated by writing.

## Banks

> The memory bank is created per run. If the run is part of a project, it is integrated into the collective
> memory bank for that project. If the project is part of a repository, it is integrated into that
> repository's collective memory bank. There is no singular, massive memory bank, but only collections of
> memory banks that are available by heredity. When their session is over, it's parsed into memories that then
> become available to all of its ancestors and children.

> Every retained bank DOES participate in recall. You simply haven't specified who is doing the recalling.

So a recall is always made by someone (a session, in its place in the heredity), and who is recalling decides
which banks are searched.

## What is banked

> The tags, phrases, gists, summaries, and details that are supplied to the agent very much ARE part of the
> session's chat, and must be banked with everything else, indiscriminately. This is how associations are
> strengthened and broadened naturally, as the memory bank does its thing.

> Anything that happens inside the memory layer isn't something that should be banked. Its output absolutely
> must be banked.

> The memory layer isn't one single function. When the memory clerks search the chat's ongoing text, that is
> NOT what's collected into the memory layer. The memory layer's processes are NOT to be banked as memories.

The complete chat of a session, thoughts and all, is processed by the memory layer once, when the session ends.
What the layer supplied into the session is part of that chat and is banked with it. What happens inside the
layer (the clerks' searching of the chat's ongoing text) is not banked.

## What the layer does not do

> There's a function to add or load context. It's treated like every other memory bank. If someone finds a way
> to load the same memory archive over and over and over, they're going to be weighted that way. The natural
> way those memories are processed by agents WILL slowly fix them.

- It does not police repetition: no deduplication, no repeat detection, no anti-abuse weighting.
- It does not judge: no trusted or untrusted verdict on a memory. Weighing by importance, and the attention gate, are not judgments
  (the owner, 2026-12-20): they are mechanical results of consolidation and the graph, and they stay. Recalled
  text is supplied without a note on how to treat it, as `Memory-layer.md` says.
- There is no memory wipe, and there should be none: "There is no memory wipe. There SHOULD BE NO MEMORY WIPE."

## Where the code stands

- Restoring a backup and importing one swarm's memory from a file replace nothing: both only add beside what is held
  (`MemoryAdditiveImport.kt`), so neither is a wipe.
- The project and repository collectives are built, and recall before a prompt stops at heredity
  ([Workflow banks and lineage](Memory-layer.md#workflow-banks-and-lineage)).
