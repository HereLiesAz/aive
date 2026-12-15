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

## The plan (`MemoryWorkPlanner`)

One pure function decides the next unit, from what is waiting and the time: the keeper's own packet first; upkeep that has waited past five minutes next, so a steady stream of packets cannot starve it; any other packet; then upkeep, the longest-waiting first. Requests for upkeep on one bank are merged into one that keeps the earliest time, so many packets that finish before upkeep starts cost one upkeep. This is the merging the keeper asked about ("a second one will be queued before the first finishes: merge them and let what lies between go first") for the work that merges today. Work that could merge but does not yet: condensation of overlapping clusters, which needs a cost estimate per kind of work to plan ahead.

## Deciding whether to hold and merge (`MemoryMergePlan`)

Whether to hold a pass that is due so that a second can be merged into it is a cost comparison, not a rule. It estimates:

- `cA`, how long the first pass takes alone, and `cB`, the second;
- `tB`, how long until the second is ready: an open session of the bank is expected to bank when it closes, its typical length (learned from past sessions) less how long it has run;
- `TI`, how long the small jobs between them take, and how many there are;
- `cM`, one pass over both: the first pass plus a fifth of the second (most of a whole-bank pass is the same scan).

Plan one runs the first pass now: total `max(cA + TI, tB) + cB`. Plan two holds it, runs the small jobs, then one merged pass once the second is ready: total `max(TI, tB) + cM`, and each small job finishes one `cA` sooner. The saving is weighted by the chance `p` the second really arrives (0.9 for an open session): a hold that comes to nothing costs its wait. It merges only if the expected saving is at least a second and at least a tenth of the run-now total, and only within the longest a pass may be held (the five-minute limit less what it has already waited). The durations are this device's own, a running average of what each kind of work took (`WorkCostModel`: packets, upkeep per bank, sessions); until measured, defaults apply. `MemoryLayerController.holdDecision` asks for it whenever an upkeep is about to run and a session of the bank is open; the drain then waits a second and asks again.

Not yet: the forecast from the arrival rate alone (no open session), and merging condensation and rewrite work.

## Compute lanes and batching (`ComputeScheduler`, `PriorityGate`, `BatchingTextEmbedder`)

Processor work goes through a lane per processor (the CPU lane two slots by default, the GPU and NPU lanes one each). A lane is a priority gate: when a slot frees, the next job is the most urgent waiting (interactive, then quick, then heavy; the longest waiting within a class), and a job that has waited a minute goes ahead of the rest so heavy work cannot starve. A job in hand is never interrupted. `BatchingTextEmbedder` merges embedding requests that wait behind a run into one batch, the most urgent first, up to 256 texts: the model is entered once instead of once per caller. Wired in: the memory layer's embedder is wrapped in a `BatchingTextEmbedder` (its own gate orders the callers; the model it calls takes its processor lane); every trained clerk's and the MiniLM embedder's ONNX session, on desktop and Android, runs on the lane of the device the session landed on (`MemoryComputeDeviceType.lane()`: CPU, GPU or NPU); the memory drain runs as heavy work and a cue (what an agent is waiting on) as interactive. The on-device language model (`LiteRtLmTextGenerator`) takes its next generation from a priority gate, so a short cue is not made to wait behind a long background generation that queued first. The desktop planner's plan generation also runs on its device's lane. Not yet: the small orchestration classifiers and specialists, whose executor contract is synchronous (`OrchestrationDecisionModel.answer`, the specialist `run`), call their sessions directly; they need that contract made suspend first. Callers outside the memory layer do not set a work class (they count as quick).
Processor work goes through a lane per processor (the CPU lane two slots by default, the GPU and NPU lanes one each). A lane is a priority gate: when a slot frees, the next job is the most urgent waiting (interactive, then quick, then heavy; the longest waiting within a class), and a job that has waited a minute goes ahead of the rest so heavy work cannot starve. A job in hand is never interrupted. `BatchingTextEmbedder` merges embedding requests that wait behind a run into one batch, the most urgent first, up to 256 texts: the model is entered once instead of once per caller. Wired in: the memory layer's embedder is wrapped in a `BatchingTextEmbedder` (its own gate orders the callers; the model it calls takes its processor lane); every trained clerk's and the MiniLM embedder's ONNX session, on desktop and Android, runs on the lane of the device the session landed on (`MemoryComputeDeviceType.lane()`: CPU, GPU or NPU); the memory drain runs as heavy work and a cue (what an agent is waiting on) as interactive. Not yet: the on-device language model (`LiteRtLmTextGenerator`, which still uses its plain lock) and the trained clerks' sessions are not behind a lane.
Processor work goes through a lane per processor (the CPU lane two slots by default, the GPU and NPU lanes one each). A lane is a priority gate: when a slot frees, the next job is the most urgent waiting (interactive, then quick, then heavy; the longest waiting within a class), and a job that has waited a minute goes ahead of the rest so heavy work cannot starve. A job in hand is never interrupted. `BatchingTextEmbedder` merges embedding requests that wait behind a run into one batch, the most urgent first, up to 256 texts: the model is entered once instead of once per caller. Not yet wired in: the embedder and the on-device model are not behind a lane in the app, and nothing sets a work class yet.

## What it does not do yet

One unit cannot be interrupted from inside: a single packet that waits on a model, or one pair-summary pass, still runs to its end. Packets of different banks still run one at a time. The same idea for the rest of the app (workflow tasks, clerk model calls, the keeper's own requests) is the next piece: classes of work (interactive, quick, heavy), each with its own budget, and the heavy never able to take the last free slot.
