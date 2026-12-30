# Sleep: short-term memory while awake, consolidation while asleep

Consolidation is slow, costly work, so it runs when it is in nobody's way. The owner's metaphor: chat and context are processed into short-term memories while awake, and short-term memories into long-term memories in sleep, as in people (see [`RECONSOLIDATION.md`](RECONSOLIDATION.md)).

Sleep is the app's and the swarm's state, not the memory layer's. The owner: "Sleep is not a state for the memory layer." The layer only consults it to decide when heavy work may run. There is no command to sleep, pause or consolidate. The owner: "The memory layer is not a tool."

Sleep changes *when* the stages run, not what they do. Memory stays add-only, the queue is the single source of work, and interrupted sleep resumes from the queue.

## The states

The owner's definitions, verbatim:

> Napping is where the app allows the backlog of processes to catch up. ... if the backlog completes, napping turns into sleeping. Sleep allows for heavy but short work to be done. Heavy and long processes are allowed, too, but only after all the heavy but shorter processes have completed first. And if the app is closed with any processing still not completed, then we use a (schedulable) background notification process

`SleepState.of(appRunning, swarmWorking, backlogPending)` picks one:

| State | When | What the drain works |
| --- | --- | --- |
| **Awake** | The swarm performs a run. | Only the keeper's own banked memories (`Next` packets). |
| **Napping** | The app is open, no run is being performed, and queued work is left. | The backlog. |
| **Sleeping** | As napping, with the backlog done. | Upkeep expected to take under 30 s, by the learned cost; then, once none is left, long upkeep, the second embedding stage and the mycelial layout. |
| **Deep REM** | The app is not running; a background process is. | All of that, then for each bank once, ancestors first: consolidation across its lineage (below), and its upkeep (`runLongTermWhileDeepRem`). |

- A run paused for the keeper is not being performed, so the layer naps, then sleeps.
- `App.kt` feeds the state through `MemoryLayerController.setSwarm`; background processes call `setAppRunning(false)`. A swarm that stops working starts the drain.
- Experience banked while awake can be recalled at once, before it is consolidated. The backlog has no deadline.
- The idle responsibilities (habit review, procedure review, memory sort) run in the same idle time.
- The device's strain can also stop the drain ([`ADAPTIVE_RESOURCES.md`](ADAPTIVE_RESOURCES.md)); the order inside it is in [`SCHEDULING.md`](SCHEDULING.md).
- Which stages use a hosted clerk is the keeper's per-stage and hosted-consent setting, not a sleep matter.

## Short-term is the workflow's own bank

A workflow writes only its own bank and reads its ancestors' ([`Memory-layer.md`](../Memory-layer.md#workflow-banks-and-lineage)). Consolidation works on the workflow's own bank and asks for anything else by key ([`BOUNDED_MEMORY.md`](BOUNDED_MEMORY.md)). Recall reaches the whole lineage.

## Consolidation across a lineage

This is deep REM's work, as in the owner's model. A run's bank and its ancestors' are read together, and memories of different banks that overlap become one in the words of both, exactly as two in one bank do (`consolidate_lineage`, `MemoryConsolidator.consolidateLineage`).

- The new memory is written to the run's own bank only, linked to its members (`ConsolidatedFrom`). The members stay in their own banks, unchanged. Nothing is copied into an ancestor's bank or removed.
- What an ancestor sees both of is merged in that ancestor's own pass. A run with two parents merges what only it sees both of.
- Heredity decides which banks are read. The project does not matter here.
- A memory of a chat that is still being worked on waits.
- The revisions of the lineage's banks are kept when a pass ends (`LineageSleepLedger`), so an unchanged lineage is not read again. A changed one is work left for deep REM's process.

## Deep REM's process

`MemoryLayerController.pendingSleepWork()` reports what is left: queued packets, banks waiting for upkeep, memories the second stage has not vectored (counted to 1,000 a bank) banks with no mycelial layout, and lineages that changed since they were last consolidated. `PendingSleepWork.schedule()` says whether a process is needed, and that long heavy work waits for charging and idle.

- **Android.** `MainActivity.onStop` calls `AndroidMemoryLayerRuntime.scheduleDeepRemIfNeeded()`, which enqueues one unique WorkManager job (`DeepRemScheduler`: battery not low; charging and device idle for long heavy work) or cancels any. `DeepRemWorker` builds the memory layer with no screen and drains. While a screen of the app is open, or a swarm started with the app closed is working (`ClosedAppSwarms`, which schedules the same work when it ends), it does nothing and asks to be retried, so two layers never consolidate the same banks. A process killed before `onStop` schedules nothing.
- **Desktop.** The owner: "A tray process is fine, unless an OS scheduler is better." A tray process is one implementation instead of cron, launchd and Task Scheduler, and the layer is already loaded. Quitting (closing the window, or **Quit The Aive** in the tray when the app [stayed there](../Remote-API.md#with-the-window-closed)) with work left hides the window, shows a tray icon ("Quit now" ends the process at once), drains and exits. Opening the app again in that time shows the window and calls the quit off. With nothing left it exits. A process killed mid-drain resumes at the next launch.

## The second embedding stage

`MemoryReembedder` gives memories and tags a second vector from a better embedder (MiniLM), in that embedder's own space, 32 a batch, one batch per idle step on the first bank with some left. A waiting packet stops it between batches. The embedder is `MemoryLayerController`'s `secondEmbedder`, or the installed model through `SecondModelEmbedder`; without one, nothing runs.

Recall re-orders its top seeds with the second vectors where they exist: a seed gains a quarter of its similarity to the query, and one without keeps its score. Tags are linked by theirs ([The graph of tags](GRAPH_OF_TAGS.md)); memories are not linked.

## The 3D mycelial network

The owner: "Part of the long, heavy work needs to be the generation of the 3d mycelial network", so that it is there for the next hive. The expensive part is the force layout of the memory web, and that is what is kept. Hypha curves and meshes are rebuilt on display.

`MycelialLayoutCache` keeps the layout in the bank's vector store, one row per memory. It need not be precise: memories it knows keep their places, and ones added since are set beside a neighbour they are linked to, or on a ring, so the web grows without moving. A fresh layout is made only when more than a fifth of the memories are new (`MAX_NEW_FRACTION`). `buildMycelium()` makes one bank's per idle step. `SpatialHiveField` asks `cachedMycelialLayout` first, computes only when none is close enough, and keeps what it computed (`saveMycelialLayout`).
