# Scheduling: small work does not wait behind long work

Status: **built for the memory layer; not yet for the rest of the app.** The keeper's ruling of 2026-12-15: small, easy operations must not wait behind one that takes a while.

## What was wrong

The memory drain walked the banks one after another and, inside a bank, did a packet and then, after every completed packet, ran every whole-bank pass (the associators, the recollection links, pair summaries) to its end. A queue of a hundred small episodes therefore ran a hundred whole-bank association passes between them, and one bank with a long pass held every bank behind it. Priority existed only inside a bank (`Next` before `Normal`).

## What it does now (`MemoryLayerController.drain`)

Work is cut into units and the most urgent unit runs next, across every bank:

1. **Packets** (`AgentMemoryLayer.consolidatePacket`: absorb deliberations, then one queue packet) are the small, quick-to-matter units. The next one is chosen over all banks by priority (`Next`, the keeper's own banked memories, before the backlog), then by age (`mostUrgent`).
2. **Upkeep** (`AgentMemoryLayer.maintain`: the lexical and programmatic associators, the recollection links, a bounded pass of pair summaries) reads the whole own bank and runs only when no packet is waiting. It is asked between its chunks whether to stop (`commitEdgesInChunks(shouldYield)`); when something was queued it stops and the pass is not marked settled, so the same work is found again afterwards.
3. **A failing clerk** (a rate limit, an outage) backs the bank off for its own time (`backoffMillis`, honouring `Retry-After`); other banks go on.
4. **The device's say** (`ResourceLevers.consolidate`, [`ADAPTIVE_RESOURCES.md`](ADAPTIVE_RESOURCES.md)) stops the loop when the device is strained and the loop restarts when it recovers.

`AgentMemoryLayer.consolidateOne` (a packet then its upkeep) remains for callers and tests that want both together.

## What it does not do yet

One unit cannot be interrupted from inside: a single packet that waits on a model, or one pair-summary pass, still runs to its end. Packets of different banks still run one at a time. The same idea for the rest of the app (workflow tasks, clerk model calls, the keeper's own requests) is the next piece: classes of work (interactive, quick, heavy), each with its own budget, and the heavy never able to take the last free slot.
