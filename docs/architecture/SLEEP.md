# Sleep: short-term memory while awake, consolidation while asleep

Status: **design**, from the owner's proposal of 2026-12-15. Nothing here is built. It is the plan the owner asked to see before any code.

## The idea

The owner's model (see [`RECONSOLIDATION.md`](RECONSOLIDATION.md)): consolidation is what sleep is for, and it is slow, costly work. So the app should do the same.

- **Awake** (the app is open): it builds *short-term memory*. Experience is banked as it happens and can be recalled at once, but it is not yet rewritten, condensed or tied into the web.
- **Asleep** (the app is closed, or the device is idle and charging): a background service does the *heavy consolidation*, exactly as designed, with no keeper waiting on it.

## Why this fits what we found

On the phone, the memory layer's own consolidation (`MemoryLayerController.drainBank` looping `consolidateOne` while the app is open) is what filled the heap and froze the screen. Whole-bank passes (pair summaries, associators, rewrites) ran beside the keeper's work. Moving them out of the foreground removes the contention rather than tuning it.

## Short-term is the workflow's own bank; long-term is read, not loaded

The owner's refinement (2026-12-15): consolidation while the app runs concerns only what happened during that time, and may *read* the long-term bank without loading it. This is the structure the memory layer already has on paper ([`Memory-layer.md`](../Memory-layer.md#workflow-banks-and-lineage)): a workflow writes only its own bank (short-term), and reads its ancestors' banks through (long-term), never writing into them.

What does not match yet is the implementation. `LineageMemoryStore.read()` merges every ancestor's lists into one snapshot, and the awake consolidators are handed that merged snapshot, so the whole long-term history sits in RAM whenever a run is working. The change this asks for:

- Awake consolidators take the workflow's **own** bank as their snapshot (small, bounded by what this run did).
- Whatever they need from long-term they ask for by key: `MemoryStore.nodesByIds`, `edgesTouching`, the keyword-trigger table, and the vector index (`MemoryVectorStore.fetch`). The reads that exist for this are [`BOUNDED_MEMORY.md`](BOUNDED_MEMORY.md) steps 4 and 5.
- What they need from long-term is narrow: is this memory an exact repeat of an old one, which old memories does it associate with, does it diverge from one, which old memory does it supersede.
- Writes stay in the workflow's own bank, as now.

Sleep is then the pass that works across the lineage: it opens the long-term banks, consolidates the finished short-term records into them (condensation across old and new, pair summaries, associators over the whole), and is the only time the long-term bank is read whole.

**Built (step 1).** The memory layer's consolidators now work on the workflow's own bank (`ShortTermView`, `LineageMemoryStore.ownSnapshot`); recall still reads the whole lineage (`recallStore`). `LineageMemoryStore.commit` checks ids against the own bank and looks up what an edge cites in an ancestor by key (`nodesByIds`), instead of merging the lineage. Two consequences, both intended for now: awake consolidation no longer sees ancestors' memories, so it forms no new links to them until a sleep pass exists (the lineage merge's contrasts and the recollection linker's links to old memories wait for it); and a duplicate id against an ancestor is no longer caught at commit (ids embed the episode id, which is unique). Still whole-lineage reads: recall's index, `withProvenance`, the Memory Web, and the keyword-trigger table.

## What stays awake and what sleeps

Awake (cheap, bounded, per episode): deposit the episode and its sections; the quick clerks that give an episode its first tags and phrases; recall by recency, keyword triggers and the saved vectors; the recollection record (what was recalled is banked with the session).

Asleep (heavy, whole-bank or model-bound): condensation; pair summaries; consolidation rewrites and detail spill; the deliberation absorber; the lexical, programmatic, valid-time and category associators; the recollection linker; embedding new memories; vector compaction.

The split follows the queue: an episode's early stages are awake work, its later stages and every whole-bank pass are sleep work. The exact stage boundary is the first thing to settle against `MemoryQueueEntry.stage`.

## Where sleep runs

- **Android:** a periodic `WorkManager` job with constraints: charging, device idle, battery not low. It opens each bank (they are separate SQLite files) and runs the same `AgentMemoryLayer.consolidateOne` loop, then stops. A hosted clerk (a model reached over the network) additionally needs an unmetered connection, and the keeper's hosted-consent setting still governs it.
- **Desktop:** on a quit that the keeper allows, and on a schedule while idle, through the same loop; a small background process or the app's own idle timer.
- **Fallback while awake:** if the keeper leaves the app open and untouched for a long idle stretch, it may sleep in place. A manual "Sleep now" in Settings > Memory.
- **Web:** out of scope.

## What does not change

Memory is add-only; clerks add and never judge truth; a memory never grows; every superseded version stays in history; the queue is the single source of work and survives a kill. Sleep changes *when* the stages run, not what they do. An interrupted sleep resumes from the queue, as a failed drain does now.

## Open questions for the owner

1. Is recall while awake allowed to see short-term memories that have not been consolidated? (Proposed: yes; they are real memories, just unrewritten.)
2. Should a keeper be able to say "sleep now", and see what the last sleep did (a short journal line)?
3. For hosted clerks: do they run only while asleep (cheaper, delayed) or may awake work use them for the first tags?
4. How long may short-term memory wait before the app insists on a sleep (a cap on the awake backlog)?


## The second embedding stage

`MemoryReembedder` gives memories a second vector from a better embedder (MiniLM) in that embedder's own space. The drain runs it when idle, one batch of 32 per step on the first bank with memories left, and `MemoryLayerController`'s `secondEmbedder` supplies the embedder (by default the installed MiniLM, taken from the platform's AssociationLinker agent through `SecondModelEmbedder`, which returns nothing until the model can answer, so nothing runs without it). A waiting packet stops it between batches. Recall re-ranks its top seeds with the second vectors where they exist (`GraphMemoryTool.secondEmbedder`: a seed with a second vector gains a quarter of its similarity to the query; one without keeps its score). Each batch's memories are also linked (`MemorySemanticAssociator`): the nearest few saved vectors above 0.75 similarity become `AssociatedWith` edges marked `semantic-model` evidence, one edge per pair.
`MemoryReembedder` gives memories a second vector from a better embedder (MiniLM) in that embedder's own space. The drain runs it when idle, one batch of 32 per step on the first bank with memories left, and `MemoryLayerController`'s `secondEmbedder` supplies the embedder (none on any platform yet, so nothing runs). A waiting packet stops it between batches. Recall re-ranks its top seeds with the second vectors where they exist (`GraphMemoryTool.secondEmbedder`: a seed with a second vector gains a quarter of its similarity to the query; one without keeps its score). Each batch's memories are also linked (`MemorySemanticAssociator`): the nearest few saved vectors above 0.75 similarity become `AssociatedWith` edges marked `semantic-model` evidence, one edge per pair.
`MemoryReembedder` gives memories a second vector from a better embedder (MiniLM) in that embedder's own space. The drain runs it when idle, one batch of 32 per step on the first bank with memories left, and `MemoryLayerController`'s `secondEmbedder` supplies the embedder (by default the installed MiniLM, taken from the platform's AssociationLinker agent through `SecondModelEmbedder`, which returns nothing until the model can answer, so nothing runs without it). A waiting packet stops it between batches. Recall re-ranks its top seeds with the second vectors where they exist (`GraphMemoryTool.secondEmbedder`: a seed with a second vector gains a quarter of its similarity to the query; one without keeps its score). Not yet: association links from the second vectors.
`MemoryReembedder` gives memories a second vector from a better embedder (MiniLM) in that embedder's own space. The drain runs it when idle, one batch of 32 per step on the first bank with memories left, and `MemoryLayerController`'s `secondEmbedder` supplies the embedder (none on any platform yet, so nothing runs). A waiting packet stops it between batches. Recall re-ranks its top seeds with the second vectors where they exist (`GraphMemoryTool.secondEmbedder`: a seed with a second vector gains a quarter of its similarity to the query; one without keeps its score). Not yet: association links from the second vectors.
`MemoryReembedder` gives memories a second vector from a better embedder (MiniLM) in that embedder's own space. The drain runs it when idle, one batch of 32 per step on the first bank with memories left, and `MemoryLayerController`'s `secondEmbedder` supplies the embedder (by default the installed MiniLM, taken from the platform's AssociationLinker agent through `SecondModelEmbedder`, which returns nothing until the model can answer, so nothing runs without it). A waiting packet stops it between batches. Not yet: re-ranking recall with the second vectors, and association links from them.
`MemoryReembedder` gives memories a second vector from a better embedder (MiniLM) in that embedder's own space. The drain runs it when idle, one batch of 32 per step on the first bank with memories left, and `MemoryLayerController`'s `secondEmbedder` supplies the embedder (none on any platform yet, so nothing runs). A waiting packet stops it between batches. Not yet: re-ranking recall with the second vectors, and association links from them.

## Three kinds of sleep (the owner, 2026-12-15)

While the swarm performs a run the layer is **awake**: only the keeper's own banked memories (`Next` packets) are worked. When it stops working (no run, or a run paused for the keeper), sleep begins and runs through three states (`SleepState`):

- **Napping**: the app is open and a backlog of queued processes is left. The backlog catches up.
- **Sleeping**: the app is open and the backlog is done. Heavy but short work runs (upkeep passes expected to take under 30 s, by the learned cost); heavy and long work (long upkeep, the second embedding stage) runs only once no short heavy work is left.
- **Deep REM**: the app is closed with processing left; a scheduled background notification process completes it, and may open the long-term banks across the lineage.

Built: the state, the app's feed of it (`MemoryLayerController.setSwarm`, polled every 5 s from `App.kt`; a swarm that stops working starts the drain), and the gates in the drain (backlog beyond `Next` packets waits for the swarm to stop; heavy upkeep needs sleeping, short before long; the second stage needs sleeping and an otherwise empty drain). Not built: deep REM's scheduled background process (WorkManager on Android, an OS scheduler or tray process on desktop) and the long-term passes it would run.
Sleep is what the app and the swarm are doing (`SleepState`):

- **Sleeping**: the app is running and the swarm is not performing a run.
- **Napping**: the app is running and the swarm is paused (a run waits on the keeper: `AwaitingHuman`).
- **Deep REM**: the app is not running and a notification service is.

While the swarm performs a run the layer is **awake**: short-term work only. My assignment of work to state, for the owner to correct: whole-bank consolidation from sleeping on; the second embedding stage (MiniLM) from napping on; passes that open the long-term banks across the lineage only in deep REM. Built: the state, the app's feed of it (`MemoryLayerController.setSwarm`, polled every 5 s from `App.kt`), and the second stage's gate. Not built: deep REM itself (the background service) and the long-term passes it would run; the drain still runs heavy work whenever it is not paused, awake included.

The metaphor, as the owner put it: chat and context are processed into short-term memories while awake, and short-term memories into long-term memories in sleep, as in people. `MemoryLayerController.pendingSleepWork()` reports what is left (queued packets, banks waiting for short or long upkeep) and `PendingSleepWork.schedule()` says whether deep REM's background process must be scheduled when the app closes, and that long heavy work waits for charging and idle. The platform processes that act on it are not built.

**Deep REM on Android (built, 2026-12-15).** `MainActivity.onStop` asks `AndroidMemoryLayerRuntime.scheduleDeepRemIfNeeded()`; if `pendingSleepWork().schedule()` says work is left it enqueues one WorkManager job (`DeepRemScheduler`, unique, battery-not-low; long heavy work also needs charging and idle), otherwise it cancels any. `DeepRemWorker` builds the memory layer with no screen, calls `setAppRunning(false)` (state: deep REM) and drains. The job is not scheduled if the process is killed before `onStop` runs, and the second stage's pending count is not yet in `PendingSleepWork`. Desktop: not built.

## The 3D mycelial network is made in sleep (the owner, 2026-12-15)

Part of the long, heavy work is generating the 3D mycelial network, so that the finished model is there for the next hive. Its expensive part is the force layout of the memory web (`MemoryWebLayout.layout`, up to 6,000 memories, 90 to 240 iterations); the rest of the projection (spore positions on the plane, hypha curves) is cheap and is rebuilt on display. The model need not be precise (the owner): `MycelialLayoutCache` keeps the layout in the bank's vector store (space `mycelium-layout-v1`, one row per memory) and an older layout is used as it is: memories it knows keep their places, ones added since are set beside a neighbour they are linked to (or on a ring), so the web grows without moving. Only when more than a fifth of the memories are new is a fresh layout needed. `MemoryLayerController.buildMycelium()` makes one bank's fresh layout per idle step when the sleep state allows heavy and long work; `SpatialHiveField` asks `cachedMycelialLayout` first and computes only when there is none close enough. The hive keeps a layout it had to compute (`saveMycelialLayout`), and `PendingSleepWork` counts banks with no layout and the memories the second stage has not vectored (to 1,000 a bank), both as long heavy work for deep REM. The finished model is the layout only: hypha curves and meshes are still rebuilt.
Part of the long, heavy work is generating the 3D mycelial network, so that the finished model is there for the next hive. Its expensive part is the force layout of the memory web (`MemoryWebLayout.layout`, up to 6,000 memories, 90 to 240 iterations); the rest of the projection (spore positions on the plane, hypha curves) is cheap and is rebuilt on display. `MycelialLayoutCache` keeps the layout in the bank's vector store (space `mycelium-layout-v1`, one row per memory, the graph's stamp in the row's hash). `MemoryLayerController.buildMycelium()` makes one bank's layout per idle step when the sleep state allows heavy and long work, and only for a bank whose layout is missing or stale; `SpatialHiveField` asks `cachedMycelialLayout` first and computes only on a miss. A bank is stale when its revision or its graph's size changed. The hive keeps a layout it had to compute (`saveMycelialLayout`), and `PendingSleepWork` counts banks with no layout and the memories the second stage has not vectored (to 1,000 a bank), both as long heavy work for deep REM. The finished model is the layout only: hypha curves and meshes are still rebuilt.

**Deep REM on desktop (built, 2026-12-15).** The owner allowed a tray process unless an OS scheduler were better. A tray process wins: one implementation instead of cron, launchd and Task Scheduler (each untestable here, the Windows one least of all), and the memory layer is already loaded, so nothing relaunches models. Closing the window with processing left (`pendingSleepWork().any`) hides it, shows a tray icon ("Quit now" ends the process at once), puts the layer in deep REM (`setAppRunning(false)`), drains, and exits. With nothing left it exits as before. Not covered: the process being killed (logout, shutdown) mid-drain, so work resumes at the next launch; no wake from the tray after an idle exit, since the process ends when it is done.
