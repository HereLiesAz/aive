# Scheduling: small work does not wait behind long work

The owner's rule: small, easy operations must not wait behind one that takes a while. The memory layer works this way. The rest of the app does not yet: its work counts as `Quick`, with no budget per class.

## The drain (`MemoryLayerController.drain`)

Work is cut into units, and the next unit is chosen across every bank.

1. **Packets** (one queue packet) are the small, quick-to-matter units: by priority (`Next`, the keeper's own banked memories, before the backlog), then by age.
2. **Upkeep** (`AgentMemoryLayer.maintain`: the vectors new memories and tags lack, and linking those tags) is asked between batches whether to stop. When something was queued it stops and carries on from the same place next time.
3. **A failing clerk** (a rate limit, an outage) backs its bank off for its own time, honouring `Retry-After`. Other banks go on.
4. **The device** can stop the loop ([`ADAPTIVE_RESOURCES.md`](ADAPTIVE_RESOURCES.md)), and [`SLEEP.md`](SLEEP.md) says which units may run at all.

One unit cannot be interrupted from inside: a packet that waits on a model runs to its end. Packets of different banks run one at a time.

## The next unit (`MemoryWorkPlanner`)

One pure function, from what is waiting and the time:

1. The keeper's own packet.
2. Upkeep that has waited five minutes, so a stream of packets cannot starve it.
3. The heavier of all waiting packets together and the longest-waiting upkeep. A packet starts at weight 1 and upkeep at 0; each gains 1 a minute. A tie goes to the packet.

A live session will bank a packet when it closes. That expected work takes weight off the packets' side, a point for each minute until it is expected. When it is overdue it is recalculated, not dropped (`SessionExpectation`): the session is expected half as long again as it has run, and its probability falls as it runs over. So nothing is held for ever for work that did not arrive.

Requests for upkeep on one bank merge into one that keeps the earliest time.

## Holding a pass to merge it (`MemoryMergePlan`)

A due upkeep may be held so that the next one merges into it. That is a cost comparison:

- `cA` and `cB`: how long the first and second pass take;
- `tB`: how long until the second is ready (a session's typical length less how long it has run);
- `TI`: how long the small jobs between them take;
- `cM`: one pass over both, the first plus a fifth of the second, because most of a whole-bank pass is the same scan.

Running now costs `max(cA + TI, tB) + cB`. Holding costs `max(TI, tB) + cM`, and each small job finishes one `cA` sooner. The saving is weighted by the chance the second arrives (0.9 for an open session). It holds only if the expected saving is at least a second and a tenth of the run-now total, only while a session of the bank is open and not overdue, and only within the five-minute limit. The durations are this device's own running averages (`WorkCostModel`), with defaults until measured.

## Compute lanes (`ComputeScheduler`, `PriorityGate`, `BatchingTextEmbedder`)

Each processor has a lane: the CPU two slots by default, the GPU and NPU one each. When a slot frees, the heaviest waiting job goes next. Its weight is its class (interactive 2, quick 1, heavy 0) plus one for every 20 seconds it has waited; ties go to the longest waiting. A job that has waited a minute goes ahead of the rest. A job in hand is never interrupted.

`BatchingTextEmbedder` merges embedding requests that wait behind a run into one batch, the most urgent first, up to 256 texts.

On a lane or gate:

- the vector model, on the lane of the device its session landed on, behind a `BatchingTextEmbedder`;
- the orchestration decision classifiers and specialists, on desktop and Android. Their contract is synchronous, so they block the calling thread while they wait;
- the desktop planner's plan generation;
- the on-device language model (`LiteRtLmTextGenerator`), behind its own gate.

The memory drain runs as heavy work and a cue, which an agent is waiting on, as interactive. Callers outside the memory layer set no class.
