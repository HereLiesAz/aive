# The Aive's memory layer

**As built.** This document is normative for the memory layer and its clerks. [The owner's design](Memory-Layer-Owner-Design.md) governs it.

Memory clerks organize what was thought, said, done, requested, observed, or produced. They do not decide what should be thought. Deliberation belongs to reasoning specialists ([Collective cognition](architecture/COLLECTIVE_COGNITION.md)), not to memory clerks.

| For | Read |
|---|---|
| What an agent sees | [Memory for agents](Memory-for-agents.md) |
| How recall finds and ranks | [GRIP](architecture/GRIP.md) |
| When recall surfaces: the attention dial | [Memory banking and attention](architecture/MEMORY_BANKING_AND_ATTENTION.md) |
| What links memories | [The graph of tags](architecture/GRAPH_OF_TAGS.md) |
| The algorithms of the clerks, summaries and contrast | [Deterministic memory semantics](architecture/MEMORY_DETERMINISTIC_SEMANTICS.md) |
| What recalling does to a memory | [Remembering is part of the memory](architecture/RECONSOLIDATION.md) |
| What is held in RAM | [Bounded memory](architecture/BOUNDED_MEMORY.md) |
| The network in the world | [The Memory Web](Memory-Web.md) |

## Architecture

Seven clerks read each banked chat, and all are algorithms: `Sectioner`, `SalienceFilter`, `NounTagger`, `VerbTagger`,
`PhraseSynthesizer`, `SummarySynthesizer` and `CategoryClassifier`. The keeper may hand any of them to a hosted model
([Engines](#engines)). Consolidation and the contrast step are the engine's own.

all-MiniLM-L6-v2 (`MemoryEmbeddingModel`) turns texts into vectors. It is the only model of the memory layer that runs on the device.
There is no trained clerk.

Memories are not linked to each other for being alike. Each lists its tags, and the tags are linked by meaning.

## Governing boundary

Memory clerks may:

- segment
- score how much a section stands out (nothing is left out)
- normalize
- extract semantic entity indexes
- extract semantic action indexes
- synthesize short retrieval phrases
- summarize bounded source material
- categorize

They must not independently decide:

- truth or falsity
- correctness
- contradiction
- which conflicting statement wins
- morality
- blame
- strategy
- which implementation is better
- which belief should prevail
- whether one substantive memory invalidates another

If source material explicitly contains such a judgment, a clerk may preserve that judgment as source material. It may not originate the judgment.

There is no `ConflictResolver` role.

Judgment, in this layer, means discouraging or withholding a memory on its merit: ranking it down,
hiding it, or dropping it because it seems less likely to hold. Nothing here does that. The contrast
step (the `Diverges` marker, the variant register, recall returning both partners together) is part of
consolidation and stays: it only notices and brings both to the agent. The layer never decides which
memory holds; the agent's own words, banked as chat, do.

A model-backed clerk may write only `Indexes`, `Summarizes` and `Categorizes` (`MODEL_WRITABLE_RELATIONS`). The model
decoder (`StructuredMemoryMicroAgent`) rejects an answer with any other relation or an engine-owned kind. What it writes is
checked to be the chat's own words: a tag or category that is not is left out, and for a phrase or summary that is not, or a summary that leaves a
memory out, the built-in clerk does that packet instead.

The engine enforces the boundary; it does not trust a clerk to keep it. Whatever runs a stage
(programmatic, local model, hosted provider), `MemoryConsolidator` validates the answer in code:

- Clerks only add. No answer edits or deletes a stored record.
- Every derived node and section must point at sources inside its packet, and keep its source episode.
- **Consolidation makes one memory of two that overlap; storage stays add-only.** Two sentences become one that says what both
  said, in their words only, and is shorter than the two. The graphs and the vectors say which memories belong together. The graphs
  say what is one thing: two words that share a meaning in WordNet; names the memory graph holds as alternatives never are. From the ways that leaves of saying
  both, the vectors choose the closest to both. The new memory is linked to its members (`ConsolidatedFrom`); they are not hidden,
  marked or removed. Code: `aive_memory::consolidate::{consolidation, names, writer}`.
- **The graph of vectors finds what nothing connects.** Each name, act, phrase and category is where the memories that speak of it
  are, in the vector model's space; a memory's context is where its things are as every other memory speaks of them. Two memories that
  share no word are near when their surroundings are alike. Made from the saved vectors, read one at a time; one bit a number, 48 bytes
  each. Measured on 1,400 memories from these docs, each half of a paragraph with no word in common: the other half is in the nearest
  ten for 29% by context and 26% by the memories' own vectors, 46% by either (chance 0.7%).
  Code: `aive_memory::consolidate::context`.
- **It generalizes as the text does.** A consolidated memory speaks for its members in the graph of vectors once it has a vector: what they
  said counts once, and the graph has one entry where it had several. Its members lead to what it leads to, and are recalled like any other.
- **Recall adds what the graph of vectors finds.** After the ranked results come up to three memories nearest in context to the best one;
  they displace none. On the same 1,400 memories, asked with
  one half, the other half is recalled 59 times in 200 with them and 43 without. Made on the first recall (about 0.1 s for 1,400), kept in a
  file beside the bank for later runs, and made again once a tenth more vectors are saved or one is replaced; needs a vector model. Code: `GraphRecall::with_context`.
- **Tied memories are kept by how much of the question they share.** One keyword in common scores as much as all of them, and recall ranks
  only the first 24 or more; ties go by words and meaning. Asked in a memory's own words, it comes first 195 times in 200.
- There is no forgetting. No episode, memory, link or register entry is ever removed; what changes is how
  memories are weighted and blended with new context, never whether they exist.

### Contrast, variant register, divergence marker

All of this is deterministic code in the engine (`aive_memory::consolidate::{contrast, variant}`),
the same for every clerk engine, and none of it judges which memory is right.

- **Contrast** (`contrast::between`): "I chose Postgres for the database" and "I chose MySQL for the database" share a frame (what the
  statement is about) and differ in filler (what it says in that slot). They are not similar, they are a contrast, and memory keeps both.
  The rules are in [Deterministic memory semantics](architecture/MEMORY_DETERMINISTIC_SEMANTICS.md#contrast-frame-and-filler).
- **Divergence marker** (`Diverges`): when an episode reaches the consolidation stage, before any
  consolidation, the engine compares each of its memories that state something with every memory of the
  same kind in the workflow's own bank that shares enough content words with it to share a frame, and
  links every contrasting pair. When a merge marries lineages, the engine compares the
  memories of the married sides and marks their contrasts in the merging workflow's bank
  (`variant::merge_mutation_for`). The marker is structural and advisory: it says the two
  differ, nothing more. A consolidated memory takes over its members' markers and attestations.
- **Variant register**: for each frame, a `Frame` node and one `Variant` node per filler
  (`VariantOf`), and an `Attests` edge from every memory that states that filler. Each attestation
  records age (the memory's record time, its episode times and, when the text states an ISO date, that
  event date), context (sessions, project, workflow run, task run, role), subject (the frame's words
  before the first slot) and source episodes; a variant's occurrence count is its distinct source
  episodes. It is add-only and keyed by content, so writing it twice is a no-op. Its edges are `VariantOf` and `Attests`. Nothing in it is ranked as correct.
- **Recall unit**: a recalled memory with a divergence brings its divergent partners with it
  ([GRIP](architecture/GRIP.md#divergent-partners-travel-together)).
- **What the agent makes of it** is chat like any other, banked and consolidated like the rest. No deliberation record is written.
  `Deliberation` nodes and `Deliberates` edges in banks from older releases are still read.

### What an agent sees in its chat (passive recall)

[Memory for agents](Memory-for-agents.md) describes it for the reader. In the code:

- **The one command is `/remindme`**, bare, on a line of the agent's own message
  (`MemoryRemindMeCommand`). It sends the session so far to memory now
  (`MemorySessionObserver.onRemindMe`). The observer keeps a cursor per capture, the number of parts
  already sent. `/remindme` enqueues the parts after the cursor, as supplied, and advances the cursor without
  dropping the capture; the end of the session sends only what came after, plus the terminal status. Each part
  reaches memory once; a `/remindme` with nothing new does nothing; nothing is sent back. Episode ids
  stay unique per envelope (`MemorySessionEnvelope.sequence`, appended to the id after the first).
- **The first-prompt protocol** (`MEMORY_PROTOCOL`) says that lines starting with the marker are the agent's
  memory, that it arrives by itself and goes deeper the longer the agent stays on a topic, and what `/remindme` does. Nothing else.
- **The prompt's cue cloud is not gated by the query plan.** Only the query recall (`Relevant
  memory`, `Memory timeline`) waits on the plan's "memory is needed"; the cloud, the protocol
  and habits come regardless. How habits run is in [PROCEDURAL_MEMORY.md](architecture/PROCEDURAL_MEMORY.md).
- **Lingering goes deeper.** `MemoryDwell` (held in the session, never stored) counts hits per topic: a
  cue surfaced for it, or the agent following it. Each hit raises the depth one level, and the dwell
  falls by one for every 300 tokens that pass. Levels: the keyword cloud and a gist; key phrases; more
  summaries; and the detail (what the memory was `ConsolidatedFrom`, or for a summary that was not
  consolidated, what it `Summarizes`; one step down, in the banks the memory was recalled through). The novelty window is keyed by
  memory and depth: a repeat at the same depth is held back, going deeper is not.
- **Gist rendering** (`MemoryGist.kt`). Injected recall shows the time range and lineage, a one-line summary (240 characters; at the
  detail level the text cut to its [size × weight](architecture/RECONSOLIDATION.md#how-much-of-a-recall-is-shown-and-saved-again)), and
  what diverges from it; no scores, no node ids, no full stored text. Storage is unchanged.
- **What was delivered is saved with the session** as a recollection that names the memories it recalled
  ([Remembering is part of the memory](architecture/RECONSOLIDATION.md)).

### Why not a self-edited knowledge wiki

Google Research's WikiSkill (arXiv:2608.27454) keeps agent experience as wiki pages that a maintainer
LLM edits in place, and walls the acting agent off from them. This layer is the inverse, for these reasons:

- **The curator does the thinking there.** A disagreement is settled by whoever edits the page, and the losing evidence is
  gone. Here clerks only file; reasoning about a conflict belongs to an ordinary agent, and clashing memories both reach it.
- **Conclusions replace experience there.** Here an agent's conclusion is one more episode, stored beside the evidence it reasoned about.
- **Knowledge outlives its evidence there.** Here every derived memory carries provenance, and nothing is
  destroyed because a curator judged it obsolete, wrong or contradictory.
- **Free-form pages cannot be validated.** Here every clerk answer is a typed, add-only mutation checked before it is stored.

Run history can change how an agent is instructed in one place, outside this layer: heuristics over failures, fixes and the
keeper's corrections propose an edit of a role's instructions, applied only when the keeper approves it
([Procedural memory](architecture/PROCEDURAL_MEMORY.md)).

## Workflow banks and lineage

Memory is organised like version-control history.

- **Workflow bank.** Every workflow run has its own memory bank: the records it appended, in its own
  store (`MemoryBanks`, `WorkflowBankStore`). A session outside any workflow run is its own root
  workflow (`session:<task run id>`, `memoryWorkflowOf`).
- **Continuation.** A run that continues another names it as its parent
  (`WorkflowRun.parentWorkflowRunIds`, carried to sessions as
  `AgentOrchestrationContext.parentWorkflowRunIds`). It inherits the parent's bank by reference and
  contributes to its own. A workflow's **lineage bank** (`LineageMemoryStore`) is its own records plus,
  read through, every ancestor's: nothing is copied, and nothing is ever written into an ancestor's
  bank. Workflows in one direct line therefore write to one ongoing history.
- **Merge.** A run that combines the work of two or more lineages has several parents; it marries
  their banks. Its lineage bank reads through every ancestry, and its writes continue the married
  lineage. On the merge the engine compares the married sides and marks their contrasts in the
  merging workflow's bank (noticing, not judging).
- **Project.** A project is the set of workflow runs regarding it. A project can expand at any time to
  incorporate another project and all its workflows (`MemoryLineage.expandProject`: an append-only
  record of who, why and when; never removed).
- **Repository.** Projects linked to the same repository share its collective memory
  (`memoryRepositoryKey`: the forge and `owner/name`, or a local folder). Like a project, it is a set
  of runs read through, not a copy. The link is recorded when a session of the project starts
  (`MemoryLineage.linkRepository`) and is never removed: a project whose repository is changed
  belongs to both.
- **The walk.** Recall reads the run (its lineage bank), then the banks of the runs that continue it, then those of its project and of
  its repository (`MemoryLineage.heredityOf`). Relevance still ranks; the walk
  orders equal hits. Nothing is deduplicated between banks. Habits read, read-only, the newest 12
  banks of its continuations, of the project and of the repository (`readOnlyNeighboursOf`).
- **Delivery is measured** ([Delivery measurement](architecture/MEMORY_BANKING_AND_ATTENTION.md#delivery-measurement)).
- **Access.** Recall before a prompt stops at heredity (the owner's ruling, 2026-12-25): the run's
  lineage in both directions, then its project's and repository's banks. That covers the entry recall, cue clouds, the
  triggers in an agent's own text, direct-chat tags, the word counts the memory query is planned from
  and the planner's bisociation candidates. A run records its project, parents and repository at its
  first prompt. A conversation or inference with no run inherits no bank. The planning chat of a plan that was started joins the project of its run
  (`placeDirectChat`); a declined plan's joins none. A bank outside every
  project (an imported chat archive, a role's lesson bank) is reached only from its own lineage.
  Every bank is still retained, nothing is deleted or deduplicated, and explicit searches
  (`MemoryLayerController.recallFor`, the Bisociate action, the memory screens) are not limited.
  Physical source banks stay read-only to other writers, and explicit messaging and execution
  permissions remain independent.
- **Add-only.** Workflows, parent links, project expansions and repository links are appended (`MemoryLineage`) and
  never removed and never cut to a limit: heredity is not truncated, however many records there are.
  A parent link that would make the graph cyclic is refused.

**Which actions set parents.** `WorkflowRun.parentWorkflowRunIds` is set when the run is created
(`WorkflowRunFactory.create`, `WorkflowLaunchService.launch`) and never changed afterwards:

| Action | Parents | Kind |
|---|---|---|
| A plain launch (starter, orchestrated, saved workflow) | none | new root |
| A launch given `continuesWorkflowRunIds = [r]` (`launchStarterWorkflow`, `launchOrchestratedWorkflow`, `launchSavedWorkflow`) | `[r]` | continuation |
| A launch given two or more runs in `continuesWorkflowRunIds` | those runs, first = primary, duplicates collapsed | merge |
| A nested workflow node starting its child run (`WorkflowRunNestedWorkflowClient`) | the dispatching run | continuation |
| A Nanny solution trial (counterfactual of a paused run) | the paused source run | continuation |
| Running a finished run again from a task (`ApplicationRuntime.rerunFromTask`, `TaskRerunPlanner`) | the finished run | continuation |
| A plan repair after a failure escalation | the run's own parents, unchanged (the same run, rebuilt) | — |
| Resume after restart, task retry, approve/reject, pause/resume | unchanged (the same run) | — |
| An inlined sub-workflow (`WorkflowComposer.inline`) | none: it becomes part of the parent's definition and runs in the parent run | — |

A launch naming a run that is not stored is refused. `ProviderTaskRequestFactory` and
`HallMonitorGovernanceService` copy the run's parents into
`AgentOrchestrationContext.parentWorkflowRunIds`, and memory registers them in `MemoryLineage` when the
run's first session starts; a second parent makes the run a merge and its contrasts are marked then.
In the world, lineage is set from the Work place and the prompt line: a finished swarm's next feed
continues it (the feed passes that run as `continuesWorkflowRunIds` and stays in its project), the
Work panel's **Merge** picks two or more kept runs and asks what the merged hive should do (the runs
are passed in the order picked; the first is primary), and a finished run's creature card offers
**Run again from here** (`rerunFromTask`). A plain feed
with no finished swarm on screen starts a new root.

~~~mermaid
flowchart LR
  subgraph P["Project P (expanded to incorporate Q)"]
    A["run A (root)"] --> B["run B (continues A)"]
    A --> C["run C (continues A)"]
    B --> M["run M (merge of B and C)"]
    C --> M
    S["run S (root)"]
    subgraph Q["Project Q"]
      X["run X"]
    end
  end
  M -. "lineage bank: M + B + C + A" .-> M
  S -. "read-only, labelled" .-> M
  X -. "read-only, labelled" .-> M
~~~

### Provenance

Every memory is tagged with the workflow that produced it (`producedByWorkflow`; for a consolidated
memory, the workflow that did the consolidation) and, when it came from one episode, the session
(`producedBySession`). `LineageMemoryStore` stamps the tag on every memory it writes and refuses a
memory tagged with another workflow. The lineage is not stored on memories: it is derived at read time
from the DAG. Recall shows each hit's producing workflow, session, project and the lineage path from
the producing workflow to the reading one, merge points included (`MemoryRecallHit.provenance`,
`MemoryLineage.lineagePath`). A derived memory links to all its sources (`ConsolidatedFrom`), and the
sources keep their own tags, so the full provenance stays reachable. A merge workflow is part of both
lineages, so a consolidation it writes reaches both parent lineages through the DAG.

### Size

- **A consolidated memory** is shorter than the texts it was made of put together. It has no other limit, and what it does not say is
  still in its members.
- **A summary of the outline tree** has a limit (`MemoryRewrite.kt`). A text records its original size and its life position n, how many
  summaries deep it is. With σ the logistic function, m = 6, s = 1 and φ = 0.2:

      f(n)      = (σ((n − m)/s) − σ(−m/s)) / (1 − σ(−m/s))        f(0) = 0
      floor     = φ × original
      budget(n) = floor + (original − floor) × (1 − f(n))

  Several texts summarized together are folded pairwise in order of arrival, each by its weight w:

      original' = (w_a × size_a + w_b × size_b) / (w_a + w_b)
      n'        = (w_a × n_a + w_b × n_b) / (w_a + w_b)
      limit     = max(floor', min(budget'(n' + 1), size_largest − 1))

  A text's weight sets how large its share is, never whether it has one (`MemoryBlend`).

### Time ranges and occurrences

A raw memory keeps its exact time: its earliest source episode's. A date in the text is what the text is
about, not when it was said. A consolidated current version carries a time range instead (`timeFrom`,
`timeTo`: the earliest and latest over all contributors), and every further consolidation takes the
union, so ranges only widen. It also carries how many times it happened in that range
(`occurrences`: the distinct source episodes it was made from). Recall shows
both ("~40 times, 2026-03-02 – 2026-09-28"); exact times come only from the history.

### Valid time

Memory is bitemporal. `createdAtEpochMillis` stays the ingest time (when the layer recorded the
node); `validFromEpochMillis` is when the fact became true. An episode whose source carries its own
time (an artifact's or event's time, a commit time) records it as `occurredAtEpochMillis`
(`MemorySessionEnvelope` and `MemoryBankRequest` take it too), and extraction stamps every node made
from it with that time; otherwise valid-from is the ingest time.
A consolidated memory holds once all its members do: its valid-from is the latest of theirs.

A memory has no end of validity. A later memory does not end an earlier one.

Recall can be asked as of a time: `MemoryQuery.validAtEpochMillis` (and `MemoryTagQuery`) recalls only memories whose valid-from is at
or before it. As-of recall is by words, tags and links; it skips the vectors.

### Episodes grouped by time

`MemoryTemporalIndex` groups a bank's episodes into time buckets that get coarser with age. It is derived from the episodes' times when it is
asked for, stores nothing and removes nothing.

| Level | Most buckets | Oldest folds into |
| --- | ---: | --- |
| 15 minutes | 8 | 1 hour |
| 1 hour | 6 | 6 hours |
| 6 hours | 3 | 12 hours |
| 12 hours | 2 | 1 day |
| 1 day | 7 | 1 week |
| 1 week | unlimited | |

It buckets by ingest time, or by valid time when asked (`MemoryTimeAxis.Valid`). `MemoryLayerController.episodesAround` returns the other
episodes in an episode's finest bucket. The page that shows one memory (Memory › Look at one memory) lists them as the sessions around the same
time (`sessionsAround`). Recall does not use them.

### Raw history is never removed

Raw history (the full context and chat of every agent session: episode chunks and prompts) is kept.
There is no retention setting, no cap by size or age, no purge and no tombstone. The controller reports how much raw
history is held (`rawUsage`: characters and episodes), nothing more.

### Only additions

- **The store has no replace, clear or delete.** `MemoryStore` offers reads and `commit` (a compare-and-set
  append of a `MemoryStoreMutation`). `MemoryNeverDeletesTest` keeps the public API of the controller, the stores and the lineage free
  of any method that removes or replaces.
- **Import and restore only add.** `importJson` (one swarm's export), `restoreEverythingJson` (a backup),
  `importChatArchives` and `importProceduresJson` deposit what they bring as new records beside what is held
  (`MemoryAdditiveImport.kt`: every id the document defines gets a per-import prefix, and every reference
  between those records follows; references to an ancestor's records are left alone) and commit it by
  compare-and-set, so a session banked meanwhile is never lost. They never replace, overwrite, clear or delete a
  bank or any of its records. The same document brought in twice is held twice and weighs twice: no repeat is
  detected or policed. This holds for procedures too: `importProceduresJson` deposits every version, evidence record and
  receipt of the file under its own per-import prefix. The one exception is a source (`ProcedureArtifact`), which is addressed by the
  SHA-256 of its own bytes: identical bytes are one source, not stored again.
- **Runs fold into their habit.** The runs of one action (the same operation with the same values, in the same place, ended the same
  way) become one record as they are written, with how often it ran and what followed it; the newest six runs of a workflow stay whole.
  Runs are the same action only when they match exactly, never by likeness of meaning. Every run counts, folded or whole, and habits are formed
  one operation at a time through an indexed column (`traceOperations`, `tracesFor`). What was said about a habit (flags, decisions, declined
  approvals) stays whole. See [HABITS_AS_MEMORY.md](architecture/HABITS_AS_MEMORY.md).
- **Banked text is banked as supplied; recalled text is supplied without a note.** Session envelopes, direct replies and collective
  deposits are not scrubbed or cut (`ControlRedaction` scrubs the failure reasons and keeper messages that role-instruction proposals
  quote, and procedure traces). Recall blocks carry no note on how to treat the text. What the layer supplies is part of the session's
  chat and is banked with it, once; what happens inside the layer is not banked.
- **The memory marker is not an opt-out.** Only the exact text memory sent into a session (`noteIssued`) is
  skipped when echoed, because it is already banked once as the recollection (`noteRecollection`); an
  agent message that merely starts with the marker is banked.
- **Unreadable memory settings are not overwritten.** The layer is always on, so stored settings that cannot be decoded run as the defaults meanwhile; they are not
  overwritten, and are copied to `aive.memory.layer-settings.v1.unreadable` before the keeper's first change.

## Memory flow

The pipeline parses a banked episode in this order:

session context
→ sections (Sectioner)
→ retained context (SalienceFilter)
→ noun/entity indexes
→ verb/action indexes
→ phrases
→ summaries
→ categories
→ contrast step (divergence markers, variant register)
→ **summary tree** of the episode
→ consolidation

When the queue is quiet, `AgentMemoryLayer.maintain` makes the vectors that memories and tags lack and puts those tags in the
[graph of tags](architecture/GRAPH_OF_TAGS.md).

Every abstraction must preserve provenance so a later agent can descend back to its source episode.

No clerk should require the whole memory graph. Use deliberately bounded packets.

**Packet budgeting.** A packet is sized to what its stage's clerks accept, measured the way the
router enforces it (`MemoryManagerAgent.fitsInput`): item ids, kinds and metadata and the routed role
instruction count, not only item text. The consolidator takes the longest prefix of the stage's
remaining items (within `maxPacketItems` / `maxPacketChars`) that fits; the rest start the next
packet, in order, and the cursor advances by what was sent. An item too large to fit on its own is
sent in parts, one per packet: its text split at paragraph breaks (an overlong paragraph is cut at
whitespace), each part keeping the item's id and kind and carrying `memory.part = "i/n"`. The queue
entry's `part` field records the next part and advances atomically with that part's mutations, so a
crash mid-split resumes at the same part with the same packet key. Nothing is dropped; an item is
parked only when its id, kind and metadata alone exceed the budget.

### Summary tree (top-down, per banked episode)

Once per episode, after the contrast step and before its memories are consolidated, the engine builds a summary tree
(`MemorySummaryTree`): the root summarizes the whole episode, each range is cut at its largest natural boundary (task phase, section group,
paragraph), and the leaves are single paragraphs kept verbatim. Every node is a memory node (`MemoryNodeKind.Outline`) with `Outlines` edges
from parent to child. An interior node's length follows [Size](#size). Tree nodes are views of an episode, never ranked results; a hit shows
its levels ([GRIP](architecture/GRIP.md#summary-tree-levels)).

The tree's algorithm, and the chain of on-device summarizers that writes it, are in
[Deterministic memory semantics](architecture/MEMORY_DETERMINISTIC_SEMANTICS.md#summary-tree-and-the-summarizer-chain).

### Where the keeper meets it

- **The Memory place** in the world shows the shown run's memory as a network, and a tapped note opens in a panel
  ([The Memory Web](Memory-Web.md)).
- **Settings › Memory** has no on/off switch: the layer and habit learning are always on. It holds:
  - export (**Export as notes**, **Export as one file**), a passphrase-sealed backup and **Restore from a file** (`MemoryBackup`; a restore
    adds the file's memory to what is held). There is no forget and no wipe, by the owner's decision;
  - the queue: retry, retry all and the activity line. A chat that failed too often stays parked until it is retried
    (`SettingsMemoryQueue.kt`); the summarizer's cost; **Memories delivered**;
  - banks: choosing a bank, the banks that cannot be read, the lineage log and widening a project (`SettingsMemoryBanks.kt`);
  - a memory's history, links and summary levels (`SettingsMemoryInspect.kt`);
  - importing one bank (`SettingsMemoryImport.kt`), importing chat history and writing a memory by hand (`SettingsMemoryWrite.kt`);
  - habits and procedures (`MemoryHabitsPanel.kt`);
  - each stage's engine with the reason it fell back, the consolidation fields as bounded steps, the vector model, and the default attention
    level (`MemoryModelsPanel.kt`).

`MemoryLayerSettings` is kept on the device and travels in the setup file (`SetupFileTransfer`), which can replace it. The world chat log
banks what is committed to it through `bankKeeperMemory`. The Memory place's note panel shows a memory's earlier wordings.

### Engines

Every stage runs on one of three engines, chosen per stage in `MemoryLayerSettings`
(persisted by `MemoryLayerSettingsStore`):

| Engine | What runs | Notes |
|---|---|---|
| Programmatic (default) | `ProgrammaticMemoryClerks` | Deterministic, nothing downloaded |
| Local model | The vector model (`MemoryEmbeddingModel`) | The `AssociationLinker` role only, which makes the vectors, on Android and desktop; used as soon as it is installed from Settings > Memory |
| Hosted model | A configured provider's text API, through `StructuredMemoryMicroAgent` | Any clerk |

`assembleAgents` builds the clerks; a stage whose engine is unavailable on the platform runs
programmatically and the reason is reported. Settings carry the consolidation `policy`. There is no pause and no "consolidate now": the layer consolidates by itself. Changes apply between packets.

### Storage

Each workflow's bank is its own SQLite database, owned by Rust (`aive_memory::bank::store::SqlMemoryStore`,
behind Kotlin's `RustMemoryBank`; [`NATIVE-LIBRARIES.md`](NATIVE-LIBRARIES.md)): `~/.aive/memory/banks/w-<hash>-<id>.db`
on desktop, `aive-memory-w-<hash>-<id>.db` on Android. A bank's records may
cite its ancestors' records (it is opened with external references allowed); the lineage view
validates every reference. The lineage DAG, project membership and the bank list live in Settings
(`MemoryLineage`, `SettingsMemoryBankRegistry`). One row per episode, section, node, edge and queue
entry; each row holds the record as a binary `postcard` body plus typed columns for
querying (schema 6, WAL; every text and every vector is stored once; a bank of an older schema is set aside under another name and an empty bank started; JSON is the
export format only, see [`aive-memory`](../rust/crates/aive-memory/README.md)). A commit is one transaction
containing only its own rows. Recall, the memory network, the graph of tags, consolidation and the contrast step run in Rust on these files; `MemoryConsolidator` and the queue are
Kotlin.

### Failure and output contract

- Every generative clerk answers one JSON object with `sections`, `nodes` and/or `links`. Any other
  shape is rejected as a failure, never read as "nothing to add". A hosted engine gets
  the rendered packet alone.
- A queue entry that fails `MemoryConsolidationPolicy.maxAttempts` times (default 3) is parked: it
  stays `Failed` with its `lastError`, and consolidation moves on to the next entry.

## Confidence semantics

If a schema contains `confidence`, it means **derivation fidelity**:

> How faithfully and directly does this abstraction represent its supplied source?

It does not mean probability that the underlying claim is true.

## Semantic nouns and verbs

Nouns and verbs are semantic indexes, not grammatical parts of speech.

Useful entity references include people, projects, classes, interfaces, functions as callable identities, methods, variables, files, directories, modules, packages, namespaces, APIs, endpoints, database tables, schemas, configuration keys, environment variables, repositories, branches, commits, workflows, CI jobs, Gradle tasks, data structures, model names, libraries, and artifacts.

Useful actions include call, invoke, fetch, parse, validate, serialize, deserialize, read, write, save, persist, create, delete, update, merge, commit, checkout, build, compile, test, lint, deploy, upload, download, map, filter, transform, POST, GET, PATCH, enqueue, and run.

The same identifier may appear in both indexes. `saveUser()` can be an entity named `saveUser` and an action meaning save/persist user.

### Words that name a tag

A tag is found by its own text and by each word of it, and by nothing else (`MemoryTagWords`). The bank looks the words up in its word index on
disk (`MemoryStore.tagsByWords`), so a tag is found as soon as it is written and no table of tags is held in RAM. Cue clouds ask it alongside the tag search (GRIP.md, Recall triggers in thought); what is delivered is always the tag.

## The vector model

Text → vector → cosine similarity. The vectors say which tags are linked, which memories may be merged, which wording of a merge is closest to
both, and which memories answer a question that shares no word with them. They never say that two memories contradict, which is right, or which
replaces the other; the contrast step marks a divergence from the text.

The model is a portable ONNX file, the same on Android, Windows, macOS and Linux.

Which processor runs it is in [Local memory inference](architecture/MEMORY_LOCAL_INFERENCE.md).

### On-device runtimes for small text tasks

Small tasks on this device (`OnDeviceTextAgentProvider`) are not part of the memory layer, but share its installer and receive its recall.
No trial on a device has been recorded for any of it.

- **Two runtimes.** `SelectingOnDeviceTextGenerator` prefers LiteRT-LM over the ONNX Runtime generator when both are installed, and falls
  back to ONNX when LiteRT-LM cannot load. The switch **Small tasks on this device** names the one in use. LiteRT-LM runs
  Qwen2.5-0.5B-Instruct (8-bit, 547 MB), pinned by revision, size and SHA-256 (`LiteRtLmModelCatalog`).
- **Limits.** LiteRT-LM has a 1,280-token context. A generation stops after 120 s, the model is released after two idle minutes, it is not
  loaded below 2 GiB of free memory, and a hot device declines new work.
- **Recall.** `renderTask` renders the `Memory`, `Recalled on request`, `Relevant memory` and `Memory timeline` blocks after the acceptance criteria
  and before the artifacts. The model's input limit is the only cap: when the prompt is too long for it, each memory is shortened to its share of the
  room the task leaves, and the run says so. The `Memory protocol` text goes right after the role, in the part that
  does not change between tasks. `Habits` and other blocks are not passed. The protocol is dropped last.
- **Prompt-prefix reuse.** A role's instructions repeat for every task, so the runtime keeps one primed copy of the leading part and reads
  only the rest (`LiteRtLmPrefixReuse`, `OrtPrefixReuse`). The copy is keyed by adapter and text. Any failure runs that call whole and turns
  reuse off for the process; a call never fails because of it. Counts are in `OnDeviceSmallTaskSetting.promptReuse`; no screen shows them.
- **The app-integration adapter** (`tools/app_integration_training`) is a catalog entry of its own
  (`OrchestrationSpecialistCatalog.appIntegration`), installed under Settings › This device › Local orchestration and used once
  installed. `AppIntegrationAdapterSelector` runs the plain model, and says why, when the adapter or its base is missing, unreadable or does
  not match. LiteRT-LM cannot take an adapter, so it runs a merged model instead (`LiteRtLmModelCatalog.adapterModel`) when that is installed.

## End-to-end validation

Run realistic completed-agent sessions through:

session
→ `Sectioner`
→ `SalienceFilter`
→ `NounTagger`
→ `VerbTagger`
→ `PhraseSynthesizer`
→ `SummarySynthesizer`
→ `CategoryClassifier`
→ contrast step
→ consolidation
→ vectors and the graph of tags

Verify that every section becomes a memory, code is indexed correctly, provenance remains navigable, related memories are retrievable together, differing memories remain independently represented, and the bank grows by its text and its new tags only.

To validate conscious conflict reasoning:

1. Store two semantically related memories containing differing information.
2. When they share a frame and differ in filler, the engine's contrast step marks them `Diverges` and records both fillers in the variant register.
3. A normal orchestrated Aive agent recalls both, as one unit.
4. That agent may consciously notice and reason about the discrepancy.
5. Its reasoning becomes ordinary session context.
6. The resulting episode later passes through the same clerical pipeline, and its stated resolution is consolidated like everything else.

Contradiction awareness belongs to the ordinary agent, not to the memory clerks.

### Import external chat history

The chat-history import (`MemoryLayerController.importChatArchives`) is reached from Settings > Memory (**Import chat history**, `SettingsMemoryWrite.kt`), which reports messages imported and the failure cases. It appends messages from extracted ChatGPT conversation JSON, Claude chat JSON, generic message JSON, JSON Lines, Markdown or plain text. All imported text is stored as it is in the file in a bank of its own, and is processed by the normal clerks. Sender labels and available original timestamps are preserved; non-text attachments and unsupported JSON structures are not decoded. Every import adds all of its messages, each under its own import run, so the same document imported again is held again and weighs again. The import is bounded to 32 MiB of decoded text and 20,000 messages per operation; large exports may be split. A failed or interrupted import may have queued some utterances; importing again adds the document again.
