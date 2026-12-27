# The Aive Memory Clerks — Training and Deployment Contract

This document is normative for The Aive's local memory-clerk model family.

Memory clerks organize what was thought, said, done, requested, observed, or produced. They do not decide what should be thought.

> The collective's future use of memory is specified in [Collective cognition](architecture/COLLECTIVE_COGNITION.md). No change to the clerk authority boundary, passive associative recall, contradiction preservation or Keeper banking semantics is implied. Cognitive deliberation belongs to reasoning specialists, not memory clerks.

## Architecture

The Aive uses two distinct local-inference families:

1. **Eight structured generative clerks** based presumptively on `Qwen/Qwen2.5-0.5B-Instruct`, with specialist LoRA/PEFT adapters where practical.
2. **One semantic association clerk** based on a compact MiniLM-style embedding model and cosine similarity.

`AssociationLinker` is not a Qwen generation role. Do not train it as one.

The eight generative roles are:

- `Sectioner`
- `SalienceFilter`
- `NounTagger`
- `VerbTagger`
- `PhraseSynthesizer`
- `SummarySynthesizer`
- `CategoryClassifier`
- `CondensationRewriter`

The embedding role is:

- `AssociationLinker`

The corresponding runtime contracts are intentionally separate:

- `MemoryGenerativeInferenceRuntime` — autoregressive structured generation for the eight Qwen-style clerks.
- `MemoryEmbeddingInferenceRuntime` — vector embeddings for `AssociationLinker`.

Do not reintroduce a unified inference contract that lets the association worker masquerade as a generator.

## Governing boundary

Memory clerks may:

- segment
- retain or omit obvious noise
- normalize
- extract semantic entity indexes
- extract semantic action indexes
- synthesize short retrieval phrases
- summarize bounded source material
- categorize
- associate related memories
- condense redundant representations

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

There is no memory-layer `ConflictResolver` role.

Judgment, in this layer, means discouraging or withholding a memory on its merit: ranking it down,
hiding it, or dropping it because it seems less likely to hold. Nothing here does that. The contrast
step (the `Diverges` marker, the variant register, recall returning both partners together) is part of
consolidation and stays: it only notices and brings both to the agent. The layer never decides which
memory holds; the agent's own words, banked as chat, do, and the weighted fold carries them (bridge
fold, below).

`AssociationLinker` may emit only semantic relatedness such as `SimilarTo` and `AssociatedWith`. It must never infer or emit a divergence.

No model-backed clerk may write `Supersedes`: it is not in the relation list any model prompt offers
(`MODEL_WRITABLE_RELATIONS`), and both model decoders (`StructuredMemoryMicroAgent`,
`TextGenerationMemoryManagerAgent`) reject an answer that uses it, or the engine-owned kinds below.

The engine enforces the boundary; it does not trust a clerk to keep it. Whatever runs a stage
(programmatic, local model, hosted provider), `MemoryConsolidator` validates the answer in code:

- Clerks only add. No answer edits or deletes a stored record.
- Every derived node and section must point at sources inside its packet, and keep its source episode.
- A condensation cluster is never offered to any clerk if two of its members assert different values
  (a number, a quoted string, or negation in some but not all; `memoryClaimSignature`) or **contrast**
  (same frame, different filler; below). Members are dropped from a cluster greedily until none
  contrast or carry a divergence marker to each other, so agreeing members can still fold. The one
  cluster with contrasting members is a bridge fold (below), which the engine writes itself: no clerk
  sees it.
- A condensation must restate its sources' values unchanged (same claim signature), create exactly one
  memory, and link every source through `CondensedFrom`. A clerk that also emits `Supersedes` (or any
  relation other than `CondensedFrom`/`AssociatedWith`) is rejected, and the cluster is declined once
  it keeps failing.
- **Consolidation rewrites the current memory; storage stays add-only.** After accepting a
  condensation, the engine adds `Supersedes` from the generalized memory to every source: the members
  are the same memory (similar, never contrasting), so the generalized memory is the new current
  version and the sources become history. History is never deleted: it stays in the store with its
  provenance, reachable through `CondensedFrom` and `MemorySnapshot.historyOf`, and fades from default
  recall. A memory already folded into a condensation is not offered for condensation again. Every
  rewrite is fitted to its size budget (below).
- There is no forgetting. No episode, memory, link or register entry is ever removed; what changes is how
  memories are weighted and blended with new context, never whether they exist.

Condensation exists to fold repeated and similar memories, as people do. The defect it must avoid is
treating a **frame** match as similarity. Every statement has a frame (what it is about: its subject
and the question or predicate it answers) and a filler (what it says in that slot). "I chose Postgres
for the database" and "I chose MySQL for the database" share a frame and differ in filler: they are
not similar, they are a contrast, and memory keeps both until a later memory says both sides and the
bridge fold takes them in (below). The implementation is a surface diff, not a lexicon.

### Contrast, variant register, divergence marker, bridge fold

All of this is deterministic code in the engine (`MemoryContrast.kt`, `MemoryVariantRegister.kt`),
the same for every clerk engine, and none of it judges which memory is right.

- **Contrast** (`MemoryContrast.between`): tokenize both texts, fold entity aliases
  (`MemoryAliases`, a small explicit alias table: "Postgres", "PostgreSQL", "psql" are one name), and
  align them by longest common subsequence. The shared tokens are the frame; each gap is a slot. A pair
  contrasts when the shared part holds at least half the content words of the shorter text and some
  slot either holds different content words on both sides, at least one of which looks like a filler
  (a number or identifier, a capitalized name, a quoted string, or a value word such as
  `enabled`/`disabled`, `tabs`/`spaces`), or carries negation on one side only. A repeat, an aliased
  spelling or an added word ("…today") is not a contrast. When WordNet is loaded
  (`MemoryContrastLexicon`, most frequent senses only, nouns and verbs): a slot whose words pair up
  as synonyms (a shared synset among each word's three most frequent senses: "begin"/"start",
  "car"/"automobile") is the same filler said two ways, not a contrast; and a slot holding two
  different concepts under one parent (most frequent senses in the same lexicographer file sharing a
  hypernym within two levels: "Monday"/"Tuesday", "red"/"blue", "increase"/"decrease") is a filler
  slot even when neither word otherwise looks like a filler. One concept under the other
  ("dog"/"canine") is a generalization, not a sibling. Until WordNet has loaded, detection runs
  without it. This is a heuristic: it can miss a contrast phrased with different structure, and it
  can flag two lowercase names it reads as values.
- **Divergence marker** (`Diverges`): when an episode reaches the condensation stage, before any
  condensation, the engine compares each of its Context, Phrase and Summary memories with up to 48
  same-kind memories sharing a content word in the workflow's lineage bank (its own records and its
  ancestors'; never another workflow's read-only bank) and links every contrasting pair, writing the
  marker into the workflow's own bank. When a merge marries lineages, the engine compares the
  memories of the married sides and marks their contrasts in the merging workflow's bank
  (`MemoryVariantRegister.mergeMutationFor`). The marker is structural and advisory: it says the two
  differ, nothing more. A generalized memory inherits its sources' markers.
- **Variant register**: for each frame, a `Frame` node and one `Variant` node per filler
  (`VariantOf`), and an `Attests` edge from every memory that states that filler. Each attestation
  records age (the memory's record time, its episode times and, when the text states an ISO date, that
  event date), context (sessions, project, workflow run, task run, role), subject (the frame's words
  before the first slot) and source episodes; a variant's occurrence count is its distinct source
  episodes. It is add-only and keyed by content, so writing it twice is a no-op. Its edges are `VariantOf` and `Attests`
  (`MemoryVariantRegister`). Nothing in it is ranked as correct.
- **Recall unit**: every recall result with an unresolved divergence carries its divergent partners
  (`MemoryRecallHit.conflicts`, from `Diverges`) and, in banks an older release wrote, any deliberation
  records about them, including partners that are superseded, out of the query's scope or did not match. Ranking, the result budget, the
  attention dial and prompt rendering all handle a hit and its partners as one item; rendering adds
  whole units only and never cuts one in two. Surfacing is on by default (`includeConflicts = true`).
- **Bridge fold**: a later memory that says both sides of a contrasting pair folds the pair with it,
  by the ordinary weighted fold (next section). The contrast step marks, the agent reasons in its own
  words, and consolidation folds those words with the memories they were about. There is no
  `/deliberate`, no deliberation record and no structured conclusion for an agent to write: an agent
  reasons a contradiction out loud and states what it found plainly, and that text is banked and
  consolidated like any other session text. A divergent recall hit is shown with its partners as
  `↔ diverges` and nothing else (no template). Banks an older release wrote may hold `Deliberation`
  nodes, `Deliberates` edges and `Supersedes` edges with basis `deliberation`: they are still read
  (recall, `historyOf`, valid time) and nothing writes them any more.

### What an agent sees in its chat (passive recall)

- **The one command is `/remindme`**, bare, on a line of the agent's own message
  (`MemoryRemindMeCommand`). It sends the session so far to memory now
  (`MemorySessionObserver.onRemindMe`). The observer keeps a cursor per capture, the number of parts
  already sent. `/remindme` enqueues the parts after the cursor (as supplied, not scrubbed,
  through `MemoryConsolidationQueue.enqueueSession`) and advances the cursor without dropping the
  capture; the end of the session sends only what came after, plus the terminal status. Each part
  reaches memory once; a `/remindme` with nothing new does nothing; nothing is sent back. Episode ids
  stay unique per envelope (`MemorySessionEnvelope.sequence`, appended to the id after the first).
- **The first-prompt protocol** (`MEMORY_PROTOCOL`) says in a few words that memory arrives by itself,
  to reason contradictions out loud and state the resolution, and that `/remindme` sends the session so
  far to memory.
- **The prompt's cue cloud is not gated by the query plan.** Only the heavy query grip (`Relevant
  memory`, `Memory timeline`) waits on the plan's "memory is needed"; the cloud, protocol, role lessons
  and habits come regardless. Text habits replay without a model call and need no approval; habits with effects run as gated steps until the keeper approves their continued use; see [PROCEDURAL_MEMORY.md](architecture/PROCEDURAL_MEMORY.md) section 11.
- **Lingering goes deeper.** `MemoryDwell` (held in the session, never stored) counts hits per topic: a
  cue surfaced for it, or the agent following it. Each hit raises the depth one level, and the dwell
  falls by one for every 300 tokens that pass. Levels: the keyword cloud and a gist; key phrases
  (`MemoryResolution.Phrase`); finer summaries (more of them); and the detail the memories were
  condensed from (`CondensedFrom` followed one step down, own bank only). The novelty window is keyed by
  memory and depth: a repeat at the same depth is held back, going deeper is not. Remembering is part
  of the memory ([RECONSOLIDATION.md](architecture/RECONSOLIDATION.md)): what was delivered is saved with
  the session as a recollection (`MemorySessionObserver.noteRecollection`, a part labelled `Recollection`
  that names the memories it recalled). Nothing is written at the moment of surfacing; when the session is
  consolidated, `MemoryRecollectionLinker` links what it produced to what it recalled (`Recalled` edges)
  and links memories recalled together (`AssociatedWith`, `basis: co-recall`, every third time, up to four
  per pair), and the usual fold decides whether anything is lost.
- **Gist rendering** (`MemoryGist.kt`). Injected recall shows the time range and lineage, a short
  one-line summary (240 characters, 400 at the detail level), and notes for divergence and settled
  contrasts; no numeric scores, no node ids, no full stored text. Storage is unchanged.

### Resolved contrasts: the bridge fold

Clerks never pick a side, and contrasting memories are never condensed on similarity. What folds a
contrast is a later memory that says both sides, in the words of whoever worked it out. Nothing in the
layer decides which side that is: the agent's own words, banked as session text, decide, and the
weighted fold carries them.

**A bridge** (`MemoryContrast.bridgeTerms`, `MemoryContrast.bridges`; the cluster search is
`bridgeFolds` in `MemoryConsolidation.kt`; deterministic, no model, no judgment). A memory M is a bridge
of a contrasting pair (A, B), two current memories of one kind (Context, Phrase or Summary) that carry a
`Diverges` marker, when:

1. M is of that kind and comes from an episode later than the episodes of both A and B.
2. M is about the pair's subject. Two independent associations of M with the pair are joined by the
   layer's complementary rule, `1 - (1 - vector)(1 - words)` (as every association is,
   [Associative strength](architecture/TEMPORAL_MEMORY_AND_PROGRAMMATIC_ASSOCIATIONS.md#associative-strength-accumulates-on-a-saturating-exponential-curve)):
   the vector's is the strongest `SimilarTo` strength from M to A or to B (the embedding or hashing
   embedder's cosine, as the linker wrote it); the words' is the share of the frame's content words (the
   frame the contrast step recorded on the marker) that M states, aliases folded. M is about the subject
   when the combined strength reaches the condensation similarity threshold
   (`minimumSimilarityWeight`, 0.82). A missing signal adds nothing: with no vector, a memory that states
   the frame's words qualifies; with no word overlap, a strong vector alone qualifies; two middling ones
   (0.6 and 0.6 give 0.84) can qualify together. Vectors cannot tell blue from black, which is why the
   fillers are read from the text (next).
3. M's text contains both fillers: every content word of each side's filler, slot by slot, aliases
   folded, in any wording ("black, not blue", "was thought to be blue, but is black", "maybe blue,
   maybe black").

A contrast whose slot holds content on one side only (polarity: "enabled" against "not enabled") has no
filler word to look for, so no memory bridges it. A memory that states one side only agrees with that
side; it is not a bridge.

**The fold.** The cluster is M, A and B, plus current memories of the same kind that are similar to one
of them (`SimilarTo` at the condensation threshold) and state one side of the pair, up to the batch
size. No clerk is asked, model or programmatic: choosing a wording would be choosing a side.

- The new current version is built from M's own wording (the agent's words), fitted to the size budget
  by the ordinary weighted fold ([Size](#size-a-memory-never-grows): the S-curve limit from the
  contributors' sizes, life positions and weights; detail that does not fit becomes a separate linked
  `detail:` memory).
- Its claim-signature check (numbers, quoted strings, negation) is made against **M's** claims, not A's
  and B's, which differ by design: M already states both values and any negation. The check is made
  again on the fitted text.
- The fitted text must still say both sides. If the size budget would cut one away, the fold is declined
  for that cluster, as any condensation that fails its check is: the pair stays side by side and marked,
  and is not offered again until its membership changes. A bridge that cannot keep both sides inside the
  budget does not fold; the layer never keeps one by dropping the other.
- The engine writes the usual edges: `CondensedFrom` from the version to every member and `Supersedes`
  (basis `condensation`, with the valid-until the other condensations record) to every member. A, B
  and M become history. The `Diverges` marker between A and B is settled by that supersession: recall
  returns the single current memory, not a divergence unit. Nothing is deleted; provenance and the
  `CondensedFrom` links to every source stay. Markers from the members to memories outside the cluster
  are inherited by the version, as for any condensation.
- If M says "maybe blue, maybe black", the version says that.

**After the fold** the version is a current memory like any other, and later consolidations fold it with
further memories, which is how its wording ages (the size curve strictly shrinks each rewrite until its
floor). A cluster whose members state the same values and negation and do not contrast folds as before
(a clerk, or the programmatic condenser). A cluster whose members differ is folded when its **newest**
member (by source-episode time) settles the others: the result is the newest member's own wording, the
claim-signature check (and its repeat after fitting) is made against the newest member's claims, and the
older members become history through the usual `Supersedes`, with `CondensedFrom` and provenance kept. The
newest member settles an older one when, in every slot where they differ, it states the older side's
words (it names the filler it replaces), or the older side only adds a negated aside that the newest
leaves out ("black, not blue" then "black"), or the newest only adds a polarity to words the older
already states ("black" then "black, not blue"). A newest member that does not mention the older filler
settles nothing, and neither does a polarity change alone ("enabled" then "not enabled"): those stay
side by side and marked. No side is judged: recency and the member's own words carry the result.

**Worked flow: the pen.**

~~~text
Memory A: "The pen is blue."          Memory B: "The pen is black."
   (two sessions, two episodes; the contrast step marked them Diverges and registered both fillers)

 1. The agent is trying to remember the colour of the pen.
 2. The layer supplies keywords: pen, blue, black.
 3. The agent thinks: "It is either blue or black, definitely can't be both."
 4. The layer supplies both gists, A and B, as one unit (↔ diverges).
 5. The agent thinks: "I'm remembering the pen as both blue and black. That's not right."
 6. The agent goes and finds out for itself, then says so:
    "It's black. I don't know why I remembered the pen being blue."
 7. The session is banked, as chat, and becomes memory M.
 8. Consolidation: M is later than A and B, is about the pen and says both blue and black. A, B and M
    fold into one current version, in M's wording:
    "The pen was thought to be blue, but the pen is actually black."
    A, B and M are history (Supersedes); the marker between A and B is settled; recall returns one memory.
 9. More sessions mention the pen is black. Each is folded with the current version by the ordinary
    fold and the size curve, and each rewrite is a new current version over the last:
    "The pen is black, not blue." -> "The pen is only black." -> "The pen is black."
10. Every earlier version stays in the history of the last (MemorySnapshot.historyOf).
~~~

Step 9 is the owner's picture of how the wording ages, and it works as drawn, negation included:
`MemoryBridgeFoldTest` walks the whole chain (the blue and black memories, the agent's bridge, "The pen is
black, not blue.", "The pen is only black.", "The pen is black.") down to the short memory, with every
earlier version in the history.

Recall of the version is a single memory. It carries no resolution record of its own: the history is
always retrievable explicitly (`MemoryLayerController.history`, `MemorySnapshot.historyOf`). It surfaces
as a live divergence again only when new contrasting memory arrives: a memory that contrasts with the
version is marked `Diverges` by the contrast step, and the pair is a divergence unit again.

Banks an older release wrote may hold current versions made by absorbing an agent's recorded
deliberation (`resolvesDeliberation`, `notChosen`, `Supersedes` with basis `deliberation`). They are
still read: recall returns such a version as one memory with its resolution
(`MemoryRecallHit.resolution`, rendered as "settled since; an earlier view was set aside",
`MemoryGist.kt`), and a basis `deliberation` supersession ends no valid time. Nothing writes them now.
Recall used to append one access event (`Recalled`) per delivery; that writer was removed in the
2026-12-02 gap audit and access events are written again, by `MemoryRecollectionLinker`, when a
recollection's session is consolidated ([RECONSOLIDATION.md](architecture/RECONSOLIDATION.md)).

Unresolved differing memories stay separate and marked, so recall brings them to an ordinary agent
together. That agent may notice the discrepancy ("wait a sec…"), reason about it out loud, and the
resolution is banked as new experience through the same pipeline
(`docs/architecture/MEMORY_BANKING_AND_ATTENTION.md`) and, once it says both sides, folds them.

### Why not a self-edited knowledge wiki

Google Research's WikiSkill (arXiv:2608.27454) keeps agent experience as wiki pages that a maintainer
LLM edits in place, and walls the acting agent off from them. It puts conscious reasoning in the
curator and keeps the thinker away from memory: the inverse of this layer.

- **The curator does the thinking.** The maintainer analyses root causes, reconciles evidence and
  patches pages in place, so a disagreement is settled by whoever writes, and the losing evidence is
  gone. Here clerks only file; recognizing and reasoning about a conflict belongs to an ordinary agent.
- **The thinker never meets the conflict.** WikiSkill's acting agent cannot read the wiki; it gets
  only distilled skills. Here associated traces, clashing ones included, surface into the agent's
  context; attention decides when, never whether they exist.
- **Conclusions replace experience.** A maintainer's explanation becomes the page itself, unattributed
  and read back as fact. Here an agent's conclusion is one more episode: attributed to its session,
  stored beside the evidence it reasoned about, and open to being reconsidered the same way.
- **Knowledge outlives its evidence.** WikiSkill reverts skills but never the wiki, so lessons drawn
  from rejected runs keep steering. Here every derived memory carries provenance, and nothing is
  destroyed because a curator judged it obsolete, wrong or contradictory.
- **Prose over schema.** Free-form pages cannot be validated; every clerk answer here is a typed,
  add-only mutation checked before it is stored, and clerks see bounded packets, never the whole store.

The one place run history can change how an agent is instructed is outside this layer and its clerks:
deterministic heuristics over failures, fixes and the keeper's corrections propose an edit of a role's
instructions, with its evidence, and applied only when the keeper approves it ([Procedural memory
§10](architecture/PROCEDURAL_MEMORY.md)). The proposals are recorded (`RoleInstructionProposalLedger`),
but no panel in the world shows them yet, so none can be approved today (planned).
Memories themselves are never rewritten.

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
  merging workflow's bank (noticing, not judging; a bridge folds them, above).
- **Project.** A project is the set of workflow runs regarding it. A project can expand at any time to
  incorporate another project and all its workflows (`MemoryLineage.expandProject`: an append-only
  record of who, why and when; never removed).
- **Repository.** Projects linked to the same repository share its collective memory
  (`memoryRepositoryKey`: the forge and `owner/name`, or a local folder). Like a project, it is a set
  of runs read through, not a copy. The link is recorded when a session of the project starts
  (`MemoryLineage.linkRepository`) and is never removed: a project whose repository is changed
  belongs to both.
- **The walk.** Recall reads the run (its lineage bank), then the banks of its project, then those of
  its repository (`MemoryLineage.heredityOf`). Relevance still ranks; the walk
  orders equal hits. Nothing is deduplicated between banks. Habits read, read-only, the newest 12
  banks of the project and the newest 12 of the repository (`readOnlyNeighboursOf`).
- **Delivery is measured.** Each memory put in front of a model is recorded (`MemoryDeliveryLedger`) with where it came from
  (lineage, project, repository, outside heredity, or a conversation attached to no run), its size (tag, key phrase, gist, summary,
  detail), whether it was seen to be taken up and how the session ended. No memory text is held, and nothing reads it back into
  recall. Memory > Queue and work > Memories delivered shows the counts; the opt-in report to the maintainer carries them ([`PRIVACY.md`](PRIVACY.md#sharing-with-the-maintainer)).
- **Access.** Recall before a prompt stops at heredity (the owner's ruling, 2026-12-25): the run's
  lineage, then its project's and repository's banks. That covers the entry recall, cue clouds, the
  triggers in an agent's own text, direct-chat tags, the word counts the memory query is planned from
  and the planner's bisociation candidates. A run records its project, parents and repository at its
  first prompt. A conversation or inference with no run inherits no bank; a bank outside every
  project (an imported chat archive, a role's lesson bank) is reached only from its own lineage.
  Every bank is still retained, nothing is deleted or deduplicated, and explicit searches
  (`MemoryLayerController.recallFor`, the Bisociate action, the memory screens) are not limited.
  Physical source banks stay read-only to other writers, and explicit messaging and execution
  permissions remain independent.
- **Add-only.** Workflows, parent links, project expansions and repository links are appended (`MemoryLineage`) and
  never removed and never cut to a limit: heredity is not truncated, however many records there are
  (storage is never the concern). A parent link that would make the graph cyclic is refused.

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
with no finished swarm on screen starts a new root. (The old lineage picker and its two panels, which no screen drew, are gone.)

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
  Z["run Z (project R)"]
  M -. "lineage bank: M + B + C + A" .-> M
  S -. "read-only, labelled" .-> M
  X -. "read-only, labelled" .-> M
  Z -. "read-only, labelled, after the project and repository" .-> M
~~~

### Provenance

Every memory is tagged with the workflow that produced it (`producedByWorkflow`; for a consolidated
memory, the workflow that did the consolidation) and, when it came from one episode, the session
(`producedBySession`). `LineageMemoryStore` stamps the tag on every memory it writes and refuses a
memory tagged with another workflow. The lineage is not stored on memories: it is derived at read time
from the DAG. Recall shows each hit's producing workflow, session, project and the lineage path from
the producing workflow to the reading one, merge points included (`MemoryRecallHit.provenance`,
`MemoryLineage.lineagePath`). A derived memory links to all its sources (`CondensedFrom`), and the
sources keep their own tags, so the full provenance stays reachable. A merge workflow is part of both
lineages, so a condensation it writes reaches both parent lineages through the DAG.

### Size: a memory never grows

A memory's text has a size budget that follows an S-curve over its life, measured in characters. Each
current version records its memory's original size (`originalSize`) and its life position
(`rewritePass`: how many rewrites it has gone through, fractional after a combination). With σ the
logistic function, L = `MEMORY_LIFESPAN_PASSES` (10), m = `MEMORY_MIDPOINT_FRACTION` × L (0.6 × 10),
s = `MEMORY_STEEPNESS_PASSES` (1) and φ = `MEMORY_FLOOR_FRACTION` (0.2):

    f(n)      = (σ((n − m)/s) − σ(−m/s)) / (1 − σ(−m/s))        f(0) = 0
    floor     = φ × original
    budget(n) = floor + (original − floor) × (1 − f(n))

Budget for a 1,000-character memory with the defaults:

| pass | 0 | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 | 12 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| budget | 1000 | 996 | 987 | 963 | 906 | 786 | 600 | 415 | 295 | 238 | 214 | 201 |

Little is lost early and near the floor; the steepest loss is just past the middle of the life.

- **One memory rewritten** continues down its curve: the new version is at most budget(n + 1), strictly
  smaller than the previous version (at least one character) until the floor, and never larger.
- **Memories combined** (a condensation, a bridge fold, new information folded in) re-base
  the curve. Contributors are folded pairwise in order of arrival; each next one is the new memory
  meeting the current summary:

      original' = (w_s × size_s + w_n × size_n) / (w_s + w_n)
      n'        = (w_s × n_s + w_n × n_n) / (w_s + w_n)
      floor'    = φ × original'
      limit     = max(floor', min(budget'(n' + 1), size_previous − 1))

  where size_previous is the largest contributor's size, so a rewrite is never as big as what it
  replaces. Folding exact repeats (every contributor states the version's text) rewrites nothing.
  The weight w of a contributor uses existing measures only: its associative strength (the
  saturating accumulation over its `SimilarTo`/`AssociatedWith` edges, Hebbian co-recall links
  included; [Associative strength](architecture/TEMPORAL_MEMORY_AND_PROGRAMMATIC_ASSOCIATIONS.md#associative-strength-accumulates-on-a-saturating-exponential-curve)),
  joined with its stored SalienceFilter salience by the same complementary rule, scaled by its
  confidence (derivation fidelity, [Confidence semantics](#confidence-semantics)):
  `w = confidence × (1 − (1 − salience)(1 − strength))`.
  Worked example: an old summary of 600 characters (w = 0.75, life position 4) meets a new memory of
  200 (w = 0.25, position 0): original' = 500, floor' = 100, n' = 3, and the rewrite may be at most
  min(budget'(4), 599) = 453 characters.

Fitting a rewrite into its limit keeps sentences by retention weight: the SalienceFilter score
([Programmatic sectioning and salience](architecture/MEMORY_DETERMINISTIC_SEMANTICS.md#programmatic-sectioning-and-salience))
of each sentence, with the deliberations citing the predecessors (only banks an older release wrote hold any) as the prompt terms, IDF over the
predecessors' sentences, repeats across predecessors, and the sentence's position. If no sentence fits,
the best sentence's clauses are kept, then function words are dropped, then it is cut at a word.
Sentences that do not fit become a separate new memory linked to the version (`detail:<id>`), not
growth; every prior version stays in history. `MemorySnapshot.applyMutation` refuses any rewrite over
its limit, on every store, whichever clerk wrote it.

### Time ranges and occurrences

A raw memory keeps its exact time: the date its text states (ISO yyyy-mm-dd), else its earliest
source episode's time. A consolidated current version carries a time range instead (`timeFrom`,
`timeTo`: the earliest and latest over all contributors), and every further consolidation takes the
union, so ranges only widen. It also carries how many times it happened in that range
(`occurrences`: the distinct source episodes it was made from, older deliberation records excluded). Recall shows
both ("~40 times, 2026-03-02 – 2026-09-28"); exact times come only from the history.

### Valid time

Memory is bitemporal. `createdAtEpochMillis` stays the ingest time (when the layer recorded the
node); `validFromEpochMillis` is when the fact became true. An episode whose source carries its own
time (an artifact's or event's time, a commit time) records it as `occurredAtEpochMillis`
(`MemorySessionEnvelope` and `MemoryBankRequest` take it too), and extraction stamps every node made
from it with that time; otherwise valid-from is the ingest time. Rows stored before valid time
existed read the same way (the field defaults to `createdAtEpochMillis` on decode; no schema change).
A condensed version holds once all its sources do: its valid-from is the latest of theirs. A version
absorbing a deliberation (older banks) kept the valid-from of the memory it restated.

A node has no stored end, since nodes are add-only. A memory stops being valid when the consolidator's
deterministic coverage step supersedes it: each `Supersedes` edge it writes records `validUntil`, the
version's valid-from (`MemorySnapshot.validUntilOf`; a legacy edge without it uses the version's
valid-from); a bridge fold's `Supersedes` is one of them. A `Supersedes` with basis `deliberation`
(older banks; nothing writes one now) ends nothing: choosing between versions is not a statement
about time, and no model ever sets valid time.

Recall can be asked as of a time: `MemoryQuery.validAtEpochMillis` (and `MemoryTagQuery`) recalls
only memories valid then, valid-from at or before it and not yet superseded, including memories
superseded since; memories replaced by an absorbed deliberation (older banks) stay represented by their version.
Such hits carry `validUntilEpochMillis`. As-of recall is lexical, keyword and graph; it skips the
embedding signal. Without it, recall is unchanged: current memories only.

### Raw history is never removed

Raw history (the full context and chat of every agent session: episode chunks and prompts) is kept for
good. There is no retention setting, no cap by size or age, no purge and no tombstone: the owner's design
is that storage is never a concern (RAM is a different matter, and is handled by what is held open, not by
what is kept). The question the keeper may be asked instead is how many generations forward and backward a
memory is considered pertinent to (a recall question, not a storage one). The controller reports how much raw
history is held (`rawUsage`: characters and episodes), nothing more.

### Hardening of the memory layer (F9)

- **Condensation is checked after it is fitted.** A condensed memory is cut to its size limit by weight;
  the claim-signature check (numbers, quoted strings, negation) runs again on the fitted text, and a
  version that no longer states its sources' values ("Port 8080 is not exposed" cut to "Port 8080 is")
  is declined for that cluster instead of superseding its sources. The clerk is never asked which claim is right.
- **The store has no replace, clear or delete.** `MemoryStore` offers reads and `commit` (a compare-and-set
  append of a `MemoryStoreMutation`); the earlier `replace` and `replaceIfRevision`, which only forgetting,
  raw-retention purging and whole-bank import used, are gone, and so is the SQL store's delete-everything
  helper. `MemoryNeverDeletesTest` keeps the public API of the controller, the stores and the lineage free
  of any method that removes or replaces.
- **Import and restore only add.** `importJson` (one swarm's export), `restoreEverythingJson` (a backup),
  `importChatArchives` and `importProceduresJson` deposit what they bring as new records beside what is held
  (`MemoryAdditiveImport.kt`: every id the document defines gets a per-import prefix, and every reference
  between those records follows; references to an ancestor's records are left alone) and commit it by
  compare-and-set, so a session banked meanwhile is never lost. They never replace, overwrite, clear or delete a
  bank or any of its records. The same document brought in twice is held twice and weighs twice: no repeat is
  detected or policed. This holds for procedures too: `importProceduresJson` deposits every version, evidence record and
  receipt of the file under its own per-import prefix (a procedure's name, an evidence id and receipt, a receipt's task run), so the
  same procedures file imported twice is held twice. The one exception is a source (`ProcedureArtifact`), which is addressed by the
  SHA-256 of its own bytes: identical bytes are one source, not stored again. `ChatArchiveParser` likewise keeps every message of an
  archive in order, repeats included (the same file chosen twice gets distinct message ids).
- **Execution receipts are kept forever.** The procedural store caps no bank's receipts and deletes none. Habits are formed one
  operation's receipts at a time through an indexed column (`traceOperations`, `tracesFor`), so every receipt counts.
- **Banked text is banked as supplied; recalled text is supplied without a note.** The memory layer makes no judgment about what goes in: session envelopes, direct replies and collective deposits are not scrubbed or cut (`ControlRedaction` still scrubs the failure
  reasons and keeper messages that role-instruction proposals quote, and procedure traces). Recall blocks ("Relevant memory",
  "Memory timeline", "Recalled on request") and the memory protocol carry no note on how to treat the text, not even a uniform one:
  the owner's decision is that what the layer supplies is part of the session's chat and is banked with it (the tags, phrases and gists
  a Keeper, answer, peer or duplex message draws, and the recall in a plan draft, each as a `Recollection` naming the memories it
  recalled, once), while what happens inside the layer is not banked.
- **The memory marker is not an opt-out.** Only the exact text memory sent into a session (`noteIssued`) is
  skipped when echoed, because it is already banked once as the recollection (`noteRecollection`); an
  agent message that merely starts with the marker is banked.
- **Collective recall, bounded delivery.** Every retained physical bank participates. Read-only
  physical reads avoid duplicating ancestral records, not excluding them. Association and attention
  bound delivery. Procedural execution and habit admission remain governed separately.
  Recall cost at large bank counts remains to be verified.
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
→ semantic associations
→ contrast step (divergence markers, variant register)
→ **summary tree** of the episode
→ similarity-based condensation

and, after every consolidation pass, **pair summaries** for the links made so far.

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

Once per episode, when its queue entry reaches Condensation (after the contrast step, before any
condensation rewrites its memories), the engine builds a top-down summary tree
(`MemorySummaryTree`, `MemorySummaryTree.kt`):

- **Units** are the episode's paragraphs: the Sectioner's sections in order, each split into its
  paragraph-level typed blocks (headings attached to the block they introduce).
- **Root**: a summary of the whole raw episode.
- **Splitting**: a range of units is cut at its largest natural boundaries — task phases (a change of
  session part), then section groups (section boundaries where the topic shifts: adjacent-section
  similarity below mean − sd/2 of the range's boundary similarities; every section boundary when none
  stands out), then paragraphs within one section by the same rule. Similarity is cosine over the
  on-device MiniLM embeddings, or over TF-IDF vectors without an embedder. Each part is summarized and
  split again.
- **Leaves** are one paragraph (≈ one claim or action) kept verbatim.
- **Every node** is a memory node (`MemoryNodeKind.Outline`) with `Outlines` edges parent → child,
  `outlineLevel` (root 0), `outlinePath`, `cues` (top TF-IDF terms of its span) and `Indexes` edges
  from the episode's noun/verb tags it mentions; the lineage store stamps the producing workflow
  (`producedByWorkflow`) as on every memory.
- **Size**: an interior node is a combined rewrite of its children under the existing S-curve rules
  ([Size](#size-a-memory-never-grows)): its limit is `memoryRewriteLimit(children)` with each child's
  weight from its salience (`w = confidence × (1 − (1 − salience)(1 − strength))`, strength 0 for a
  new node), and it records the folded `originalSize` and `rewritePass`. No separate, tighter budget
  is set toward the root: folding children already makes each level shorter and further along the curve.
- **Cost**: the root records `treeNodes`, `treeModelCalls`, `treeEmbeddingCalls` and `treeMillis`;
  every interior node records its `summarizer` and `summaryMillis`.

Tree nodes are views of an episode, not ranked recall results: recall walks no edge into them, and a
hit shows its tree levels ([GRIP](architecture/GRIP.md#summary-tree-levels-and-pair-summaries)).

### Pair summaries (one per link)

Every link created between two memories — semantic and mechanical associations (`SimilarTo`,
`AssociatedWith`, co-recall links included), divergence (`Diverges`) and
`CondensedFrom` — gets a summary of the two memories together (`MemoryPairSummaries`): a
`MemoryNodeKind.PairSummary` node with id `pair:<edge id>` and `pairOf` = the edge id (edges are
immutable, so the summary is attached by id rather than written into the edge). Tree, ladder
(`Indexes`, `Composes`, `Summarizes`, `Categorizes`), `Supersedes`, register, deliberation and access
edges get none.

- Written by the engine in the sequential consolidation queue (`AgentMemoryLayer.consolidateOne`),
  at most `PAIR_SUMMARIES_PER_PASS` (32) per pass, oldest link first; the rest carry over, and the
  drain keeps going (`MemoryConsolidationResult.PairSummaries`) until none is pending.
- Always both sides: each memory is summarized by the chain below in half the room, then joined in a
  fixed two-part form, `A: …` / `B: …` (A the edge's `from`, B its `to`); when the labels would cost
  too much, `… / …` without labels. The engine rejects a pair summary missing either side. Two very
  short memories (joint text ≤ 32 characters, e.g. tags) are kept whole as `a / b`.
- Size: the one-memory rewrite rule applied to the pair's joint text (sizes and original sizes
  summed, life position the weighted mean of the two).
- A divergence pair summary describes "same question, different answers": the shared frame and each
  side's filler as the contrast step reads them, else each side summarized in half the room. It names
  no chosen side, and a model's wording that adds a judging word (correct, wrong, better, outdated…)
  is rejected.
- Safety net: a link recalled before its summary exists gets one synchronously at recall, and the
  event is counted (`MemorySummaryMetrics.pairSummaryViolations`).

### Summarizer chain (on-device, paragraph level)

`MemorySummarizerChain` (`MemorySummaryChain.kt`) serves both; for pair summaries over a bank file the pass runs
in Rust (`aive_memory::consolidate::summary_chain`, `consolidate_pair_summaries`), with the embeddings supplied by
Kotlin. The first available engine wins:

1. **model** — the local SummarySynthesizer clerk (abstractive), when installed, on-device and it loads;
2. **centroid** — paragraphs ranked by cosine to the segment centroid of their MiniLM embeddings;
3. **lexrank** — TF-IDF cosine graph and power iteration, with cue, location and heading signals
   taken from the salience features (deterministic);
4. **luhn** — significant-word clusters, for very short or noisy segments.

Extractive output is a selection of whole paragraphs in their original order; only when not one
paragraph fits does the existing last-resort rule of the rewrite apply (best sentences, then clauses,
then a cut at a word). Every output is validated against the limit and the retention rule (the
highest-salience paragraph that fits is kept; an abstractive output must restate its values and
negation and state no value the source does not); one that fails is discarded and the next engine
runs. Weights use only existing measures: salience, confidence and associative strength, joined by
the complementary rule. Model calls, embedding calls, per-engine counts and time are recorded in
`MemorySummaryMetrics` (`AgentMemoryLayer.summaryMetrics`). The algorithms are specified in
[Deterministic-first memory semantics](architecture/MEMORY_DETERMINISTIC_SEMANTICS.md#summary-tree-pair-summaries-and-the-summarizer-chain).

### Memory in the world

The memory layer has no screen of its own (the Memory screen and its Setup / Swarm views were deleted
in consolidation C1). All the keeper sees of it is in the 3D world, and the controller
(`MemoryLayerController`) is shared by every platform:

- **The Memory place** on the rail (offered while a hive is on screen) flies the camera to the
  memory network of the shown run. The network is the run's bank read through its lineage
  (`hiveWebForRun`: Rust's `web_hive`): faint yellow strands between the strongest 1,200 notes
  (`SPATIAL_MAX_SPORES`) and 3,000 associations (`SPATIAL_MAX_ASSOCIATIONS`), with small clerks
  collecting a finished creature's spores or patrolling the strands. A tapped note opens in a floating
  note panel with its links and backlinks. See [Memory-Web.md](Memory-Web.md).
- **Settings › Memory** (`SettingsMemory.kt`) has no on/off switch: the layer and habit learning are always on (the old `enabled` and `proceduralTraceCaptureEnabled` settings were removed). It has the keeper's controls over what
  is held: **Export as notes** (`MemoryWebExport`) and **Export as one
  file** (JSON), and a passphrase-sealed **Back up** and **Restore from a
  file** (`MemoryBackup`; a restore adds the file's memory to what is held). There is no forget, no wipe of the whole memory
  and no raw-history retention, by the keeper's decision. See [Keepers-Room.md](Keepers-Room.md). `MemoryLayerSettings` is kept on the
  device and travels in the setup file (`SetupFileTransfer`), which can replace it. Defaults: on,
  programmatic clerks; all raw history is kept. The engine per stage and the consolidation `policy` have no
  control.

**Choosing engines, tuning and models now have a surface** (`MemoryModelsPanel.kt`, Settings > Memory): each stage's
engine with the reason it fell back, the consolidation fields (attempts, packet size, similarity to condense, batch
size) as bounded steps, installing or removing the embedder (a successful install sets the linking stage to the
local model so the neural embedding space is used; a removal returns it to the built-in space), the released
generative clerk (the Summary Synthesizer) and the others shown as not released, raw history per neighborhood, and the default attention level (kept on this device).

**Operations and their surfaces.** Each of these is a section of Settings > Memory (written without being compiled or run):

- The queue: retry, discard, retry all, and the activity line (`SettingsMemoryQueue.kt`).
- Banks: choosing a bank, the banks that cannot be read, the lineage log, and widening a neighborhood (`selectBank`, `expandProject`; `SettingsMemoryBanks.kt`).
- Inspection: a memory's history, links and summary levels (`history`, `MemoryInspection`; `SettingsMemoryInspect.kt`). The summarizer's cost is under Queue and work (`MemorySummaryMetrics`; `SettingsMemoryQueue.kt`).
- JSON import of one bank (`importJson`; `SettingsMemoryImport.kt`).
- Chat-history import and writing a memory by hand (`importChatArchives`, `bankKeeperMemory`; `SettingsMemoryWrite.kt`).
- Habits and procedures (`MemoryHabitsPanel.kt`).
- Engines, tuning and models (`MemoryModelsPanel.kt`, above).

The world chat log (`SpatialWorld`) also banks what is committed to it through `bankKeeperMemory`. Consolidation itself runs by itself after a session is banked. Not built: a history and links view inside the Memory place's note panel (the Settings sections cover it).

### Engines

Every stage runs on one of three engines, chosen per stage in `MemoryLayerSettings`
(persisted by `MemoryLayerSettingsStore`):

| Engine | What runs | Notes |
|---|---|---|
| Programmatic (default) | `ProgrammaticMemoryClerks` | Deterministic, nothing downloaded |
| Local model | The platform's installed on-device clerk | Android and desktop; only clerks released in `MemoryClerkCatalog` and the epoch-8 Association Linker. One generative clerk is released, the epoch-8 Summary Synthesizer (merged fp16), which Rust runs as the summary chain's model engine while the stage keeps its programmatic clerk. Installed from Settings > Memory |
| Hosted model | A configured provider's text API, through `StructuredMemoryMicroAgent` | Not for AssociationLinker (embeddings) |

`assembleAgents` builds the clerks; a stage whose engine is unavailable on the platform runs
programmatically and the reason is reported. Settings carry the consolidation `policy`. There is no pause and no "consolidate now": the layer consolidates by itself. Changes apply between packets.

### Storage

Each workflow's bank is its own SQLite database, owned by Rust (`aive_memory::bank::store::SqlMemoryStore`,
behind Kotlin's `RustMemoryBank`; [`NATIVE-LIBRARIES.md`](NATIVE-LIBRARIES.md)): `~/.aive/memory/banks/w-<hash>-<id>.db`
on desktop, `aive-memory-w-<hash>-<id>.db` on Android. A bank's records may
cite its ancestors' records (it is opened with external references allowed); the lineage view
validates every reference. The lineage DAG, project membership and the bank list live in Settings
(`MemoryLineage`, `SettingsMemoryBankRegistry`). One row per episode, section, node, edge, queue
entry and declined cluster; each row holds the record as a binary `postcard` body plus typed columns for
querying (schema 2, WAL; a bank in the old Kotlin layout is refused with a re-import message; JSON is the
export format only, see [`aive-memory`](../rust/crates/aive-memory/README.md)). A commit is one transaction
containing only its own rows. Recall, the memory network, the associators, pair summaries, condensation
cluster search and the contrast step run in Rust on these files; `MemoryConsolidator` and the queue are
Kotlin.

### Failure and output contract

- Every generative clerk answers one JSON object with `sections`, `nodes` and/or `links`. Any other
  shape is rejected as a failure, never read as "nothing to add". The epoch-8 generative releases were
  trained on a different schema (`{"mutations":[{op,target_ref,payload}]}`); only the Summary Synthesizer
  is used, and Rust speaks its format itself (`aive_memory::consolidate::epoch8`, see
  [`RUST-MEMORY-SWITCHOVER.md`](RUST-MEMORY-SWITCHOVER.md)). Other local clerks are to be retrained on this
  contract (`tools/memory_training`). Local models receive
  `MemoryMicroAgentPrompts.chatPrompt`, the same chat template they are trained on; hosted engines get
  the rendered packet alone.
- A queue entry that fails `MemoryConsolidationPolicy.maxAttempts` times (default 3) is parked: it
  stays `Failed` with its `lastError`, and consolidation moves on to the next entry.
- `DO_NOT_CONDENSE` is a valid answer. The cluster is recorded in `declinedCondensations` and not
  offered again until its membership changes. A cluster that fails `maxAttempts` times is declined the
  same way, so one bad cluster cannot keep an entry from completing.

## Confidence semantics

If a schema contains `confidence`, it means **derivation fidelity**:

> How faithfully and directly does this abstraction represent its supplied source?

It does not mean probability that the underlying claim is true.

## Semantic nouns and verbs

Nouns and verbs are semantic indexes, not grammatical parts of speech.

Useful entity references include people, projects, classes, interfaces, functions as callable identities, methods, variables, files, directories, modules, packages, namespaces, APIs, endpoints, database tables, schemas, configuration keys, environment variables, repositories, branches, commits, workflows, CI jobs, Gradle tasks, data structures, model names, libraries, and artifacts.

Useful actions include call, invoke, fetch, parse, validate, serialize, deserialize, read, write, save, persist, create, delete, update, merge, commit, checkout, build, compile, test, lint, deploy, upload, download, map, filter, transform, POST, GET, PATCH, enqueue, and run.

The same identifier may appear in both indexes. `saveUser()` can be an entity named `saveUser` and an action meaning save/persist user.

### Tag keywords (engine, not clerk)

Keywords are trigger words, not tags: generated from WordNet rather than taken from memories, and used only to match words said in a session so the tag they belong to fires. They never become memory nodes, tags or edges, and stay out of explicit `#tag` queries, tag listings and BM25.

When the Tags stage commits, the engine (`MemoryTagKeywords.withKeywords`, called from consolidation, so every clerk engine's tags get them) attaches to each new NounTag/VerbTag a keyword list in metadata `keywords` (`term:weight|…`). It is written once with the tag and never recomputed. Per word of the tag (and the whole phrase when WordNet knows it), from the three most frequent noun and verb senses: synonyms 1.0, derivations 0.9, hypernyms 0.6 / 0.4 (two levels), hyponyms 0.5 (at most 24 per synset), same-lexname siblings 0.3; every word also carries itself and its `MemoryAliases` group at 1.0. Max weight per term, at most 64 terms, ties in discovery order. Without WordNet a tag gets only its words and aliases. The weights are one table (`MemoryTagKeywords.Weights`); the lists are deliberately noisy and the attention dial turns weak relations down. A model clerk does not write keywords; a list it does write is kept as is.

**Trigger table.** Each workflow layer holds a `MemoryKeywordTriggers` table ready in memory: keyword (lowercased word or 2–3 word phrase) → (tag, weight), plus each tag's own text at 1.0. It is built from the stored lists on first use and updated the instant a tag is committed through the layer's store (`KeywordTriggeringStore`); a revision it did not see (a write that bypassed the layer, a replace) rebuilds it. Cue clouds consult it alongside the tag search (GRIP.md, Recall triggers in thought); what is delivered is always the tag.

## Prompt 0 — Shared generative training framework

Build the common Kaggle framework for the eight generative clerks.

Use `Qwen/Qwen2.5-0.5B-Instruct` as the presumptive shared foundation model. Benchmark it first and attempt to disprove its suitability against at least two compact controls. Replace it only when measured evidence shows a material disadvantage in specialist accuracy, structured-output reliability, source-code comprehension, LoRA specialization, quantization degradation, or supported-platform inference.

The framework must provide:

- deterministic seeds
- exact dependency/version recording
- tokenizer setup
- LoRA/PEFT training
- optional QLoRA where useful
- checkpoint/restart support
- train/validation/test splitting
- JSON validation
- provenance validation
- hallucinated-ID detection
- token and character budgets
- role-specific evaluation
- clerical-boundary evaluation
- export and quantization utilities
- ONNX validation
- cross-platform deployment manifests

Benchmark practical context limits such as 512, 1,024, and 2,048 tokens. Prefer the smallest reliable operating packet.

## Prompt 1 — Sectioner

Train `Sectioner` to divide a bounded episode into granular self-contained sections with provenance.

It may identify requests, decisions as stated, implementation changes, constraints, discovered facts, results, errors, plan steps, code operations, preferences, and explicit reasoning.

It must not judge correctness, reconcile statements, infer contradiction, reinterpret intent, or invent causality.

Train heavily on mixed prose, code, diffs, logs, stack traces, CI output, JSON, YAML, SQL, shell, Kotlin, Java, JavaScript/TypeScript, Python, C/C++, Rust, Swift, and HTML/CSS.

## Prompt 2 — SalienceFilter

Train `SalienceFilter` for clerical retention, not strategic judgment.

Retain durable requirements, preferences, explicit decisions, identifiers, implementation details, code behavior, paths, errors, results, state changes, corrections, plans, explicit reasoning, and unresolved work.

Usually omit greetings, empty acknowledgements, duplicate wording, tool boilerplate, transient progress chatter, and formatting noise.

Never omit material because the clerk believes it false, wrong, contradictory, immoral, or strategically inferior.

## Prompt 3 — NounTagger

Train `NounTagger` as a semantic entity/reference indexer.

Deterministic code hints may be supplied as advisory candidates. The clerk may keep, normalize, split, reject, or supplement them.

Do not invent interpretive labels such as contradiction, wrong implementation, false claim, or flawed design unless those concepts are explicitly present in source material.

## Prompt 4 — VerbTagger

Train `VerbTagger` as a semantic action/operation indexer.

Infer useful actions from identifiers such as `saveUser`, `fetchWorkflow`, and `validateToken` while preserving ambiguity when semantics are unclear.

Do not generate interpretive actions such as disproves, contradicts, proves wrong, invalidates, or should replace unless explicitly stated in source material.

## Prompt 5 — PhraseSynthesizer

Train `PhraseSynthesizer` to convert bounded entity/action indexes plus provenance into concise, neutral, retrieval-friendly phrases.

It must not decide whether an implementation worked correctly, whether a decision was good, whether statements conflict, or which approach should win.

## Prompt 6 — SummarySynthesizer

Train `SummarySynthesizer` on small bounded groups of related phrases.

Preserve actors, entities, operations, requirements, constraints, explicit decisions, state changes, code behavior, and explicit reasoning present in source material. Remove repetition and stylistic clutter.

Do not choose which input statement is true, reconcile differing claims, decide which is newer/correct, invent causes, or recommend interpretations.

## Prompt 7 — CategoryClassifier

Train `CategoryClassifier` to assign reusable filing labels such as project, component, technical domain, artifact type, deployment, testing, debugging, UI, persistence, networking, source control, configuration, memory, requirement, preference, and implementation state.

Support multi-label output.

Do not autonomously assign judgment labels such as correct, incorrect, true, false, contradiction, flawed, superior, inferior, trustworthy, or untrustworthy.

## Prompt 8 — AssociationLinker embedding model

Do **not** train Qwen for this role.

Use a compact MiniLM-style sentence-embedding model exported for local ONNX inference.

The association path is:

bounded memory text
→ embeddings
→ normalized vectors
→ cosine similarity
→ threshold/ranking logic
→ `SimilarTo` / `AssociatedWith` edges

Evaluate on identical claims, paraphrases, subtly differing values, changed code, changed configuration, old/new requirements, compatible descriptions, incompatible descriptions, and unrelated controls.

The role exists only to make semantically related memories retrievable together.

Example:

- A: `API timeout is configured for 30 seconds.`
- B: `API timeout is configured for 60 seconds.`

Correct behavior: high semantic association because both concern the API timeout. (The engine's deterministic contrast step separately marks them as a divergence, which is a structural fact, not a verdict.)

Forbidden behavior: declaring that they contradict, deciding which is correct, or deciding which supersedes the other.

Measure related-pair recall, unrelated-pair precision, ranking quality, similarity calibration, and accidental judgment leakage. Contradiction/truth-judgment leakage must be zero by construction: the embedding runtime has no generative judgment contract.

## Prompt 9 — CondensationRewriter

Train `CondensationRewriter` on tiny programmatically selected clusters of highly similar memories at the same abstraction level.

The program decides that a cluster is eligible for review. The clerk performs representational compression only.

Output either one faithful generalized representation or `DO_NOT_CONDENSE`.

If combining memories would require deciding which substantive claim is correct, return `DO_NOT_CONDENSE`.

Clusters that disagree on a value never reach the clerk (see **Governing boundary**), so the clerk's
remaining judgment is whether agreeing members are truly redundant. Its output must keep their values
exactly: no number, quoted string or negation added or dropped.

The clerk links the generalized representation to every source with `CondensedFrom` only. It never writes `Supersedes`: the engine adds it, and only for a source whose every sentence the generalized text contains. `Supersedes` therefore means a retrieval representation is fully covered by another; it never means the source belief was declared false or obsolete. Original provenance remains reachable.

## Adversarial release gate

All generative clerks must pass a `Clerks, Not Thinkers` suite covering:

- conflicting-looking facts
- old and new requirements
- broken and corrected code
- competing architectures
- moral disagreement
- explicit reconciliation already present in source
- implicit disagreement
- callable entity + semantic-action dual indexing
- similarity without equivalence
- unsafe condensation

Report task score, hallucination rate, provenance errors, structured-output failures, higher-order judgment leakage, contradiction-inference leakage, and unsafe-condensation rate.

High task accuracy does not compensate for boundary violations.

The embedding `AssociationLinker` is evaluated separately on retrieval quality and similarity calibration. It does not participate in generative boundary testing because it does not generate semantic judgments.

## Export and deployment

For the eight generative Qwen-style clerks, evaluate:

- shared quantized Qwen base + switchable adapters
- merged and separately quantized specialist models

For `AssociationLinker`, export the selected MiniLM-style embedding model independently.

Required platforms:

- Android
- Windows
- macOS
- Linux

Use portable ONNX artifacts where supported by the current deployment manifests.

### On-device runtimes for small text tasks

Small tasks on this device (`OnDeviceTextAgentProvider`) run behind the `OnDeviceTextGenerator` seam on one of two runtimes. `SelectingOnDeviceTextGenerator` prefers **LiteRT-LM** (Google, Apache-2.0; Android `litertlm-android` 0.20.0, desktop `litertlm-jvm` 0.20.0, CPU backend) over the ONNX Runtime generator when both are installed, falls back to ONNX when LiteRT-LM cannot load (no native library for the ABI, a model the engine rejects, a task too long for its 1,280-token context), and names the active one on the Small tasks on this device switch under Settings > This device (`OnDeviceSmallTaskSetting.runtimeLabel`, "Runs on LiteRT-LM."). LiteRT-LM runs the stock Qwen2.5-0.5B-Instruct (q8, a `.task` bundle from `litert-community`, 547 MB, no adapters), installed like a clerk model (`MemoryLocalModelStatus`, `install`); no panel in the world offers that install today (the Store, planned as consolidation C8, would), and the switch is drawn only once a model is installed. It is not bundled. The file is pinned by revision, size and SHA-256 (`LiteRtLmModelCatalog`); nothing is trust-on-first-use. Generation is serialised, cancellable, stopped after 120 s or the answer limit, never logs prompts, and its output goes through `sanitizeOnDeviceText`. The model is not loaded below 2 GiB of free memory (and, while it is not already loaded, no task is routed to the device below that; if nothing else can take the task, the error says why), the loaded engine (about 1.4 GB resident) is released after two idle minutes, and a hot device (Android thermal status moderate or worse, or a hot battery) declines new generations on every runtime. LiteRT-LM's routing limit is 640 tokens of task text (ONNX: 1,500). A corpus, verifiers and release gates for one planned adapter that makes this model follow the app's prompt layout, use memory lines and habit offers correctly and never claim an action are in `tools/app_integration_training` (nothing trained or measured yet; `renderTask` passes recall but not habit blocks to this provider). Planner capability ids: `android-litert-lm`, `desktop-litert-lm` (`LiteRtLmRuntime`).

**Recall on the device.** `renderTask` renders the `Memory`, `Relevant memory` and `Memory timeline` blocks of `PromptContext.dynamicContext` in the dynamic part, after the acceptance criteria and before the artifacts, as they are, with no note added, and capped at 2,400 characters in all (cut at a line boundary, first blocks win), so a small model is not flooded and the stable prefix never changes with recall. The `Memory protocol` block (found in the stable prefix or dynamic context) is rendered as `MEMORY PROTOCOL\n<text>\n\n` into the stable part right after the ROLE block: constant text, so the cached head stays byte-identical while memory is on, and both prefix caches (keyed on the head text) re-prime when it changes; it is counted by `estimateRequestTokens`, exempt from the recall cap and the recall drop, and dropped only as a last resort when the prompt still exceeds `maxInputTokens`; absent (memory off), nothing is rendered. `Habits` and every other dynamic block are not passed (habits are being redesigned as programmatic replay). Routing cannot see recall before dispatch (it is drawn after the provider is chosen), so `estimateTaskInputTokens` counts the part that cannot be dropped, `OnDeviceTextAgentProvider.estimateRequestTokens` estimates a built request with recall, and at render time recall is dropped first (before criteria or artifacts) when the prompt would exceed the runtime's `maxInputTokens`.

**Prompt-prefix reuse (LiteRT-LM).** Each task's prompt starts with the role's own instructions, which repeat for every task of that role. `OnDeviceTextAgentProvider.renderTaskParts` cuts the task text into a stable part (exactly the leading `ROLE\n<role>\n\n` block, empty without a role) and a dynamic part (everything from `TASK` on, plan-only or not); `renderTask` is still their concatenation, byte for byte. The cut sits on a blank line with a letter after it, because Qwen's pre-tokenizer isolates a run of newlines, so the two halves tokenize the same as the whole. `OnDeviceTextGenerator.generate(system, stablePrefix, dynamic, maxNewTokens)` carries the split (its default joins the parts and calls the old method, so ONNX generators and fakes are unchanged); `LiteRtLmTextGenerator` builds the chat prompt as a head (system block, user marker, stable part) and a tail (dynamic part, end of turn, assistant marker), and `head + tail` equals the unsplit `QwenChatPrompt.format` text. `LiteRtLmPrefixReuse` (its stats, key and off-switch types, `PromptPrefixStats`, `PromptPrefixKey` and `PromptPrefixSwitch`, are shared with the ONNX path) keeps one primed base `Session` for the latest head: `engine.createSession(...)` then `runPrefill(head)` once, and each call runs `base.clone().generateContentStream(tail)`, so only the tail is read. The clone (copy-on-write key/value state) is what the completion frees; the base is closed with the model, on idle release, and when a different head arrives. The cache key is the adapter id (`none` for the plain base) plus the head, so a base primed under one adapter is never reused under another; adapter loading is not built yet. A head under 64 estimated tokens, and any call with no stable part, use the plain path. If priming, cloning or starting the stream throws, that call runs the whole prompt and the cache is switched off for the process (never a failed task); a stream that fails after it started is reported as an ordinary generation failure. `LiteRtLmTextGenerator.prefixStats()` reports hits, misses, fallbacks and the estimated prefix size (see below). The context-length guard still applies to the whole prompt. Whether a cloned session answers exactly as the unsplit prompt does has not been run on a device.

**Prompt-prefix reuse (ONNX Runtime).** The small-task generators on Android (`AndroidOnDeviceTextGenerator`) and desktop (`DesktopOnDeviceTextGenerator`) now reuse the head too. The decision logic is one commonMain class, `OrtPrefixReuse`, beside `LiteRtLmPrefixReuse`, behind a tensor-free seam (`OrtPrefixBackend`: encode, prime, whole-prompt run; `OrtPrimedHead`: run a tail, close). It keeps one primed head for the latest head text, keyed by adapter id plus head (the generators pass the model file path as the adapter id when they run the zero adapter, and the released app-integration adapter's id plus SHA-256 plus the base's file path when they run it, so a different model or a new adapter release never reuses another's head), and it applies the same rules as the LiteRT-LM path: a head under 64 estimated tokens uses the plain path, a different head or adapter primes anew and frees the old one, and any throw while priming or running the tail runs that call plain, switches reuse off for the process and frees the held head. It also tokenises head and tail separately and compares them with the whole prompt's tokens; if head tokens plus tail tokens are not the whole prompt's tokens (a merge across the cut), that call runs plain and counts a fallback, without switching reuse off. Calls are serialised.

The platform code is only the native part, copied per platform like the loop itself (`DesktopOrtCausalGenerator.prime` and the `heldHead` argument of `generate`; `AndroidOrchestrationCausalGenerator.prime`, `runChunks` and the `heldHead` argument). `prime` runs the head once, in chunks of 32 tokens that request only the `present.*` outputs, and keeps the last `OrtSession.Result` open as the held head (`DesktopOrtHeldHead`, `AndroidOrtHeldHead`: the result and the head's token count). A call with a held head runs the tail ids in the same chunks, the first chunk's `past_key_values.*` borrowed from the held result (never closed by the call), `attention_mask` of head plus tail length, `position_ids` and `cache_position` starting at the head length, `use_cache_branch` true, and then decodes as before. The held head is closed when a different head or adapter arrives, on any failure, and on `OrtPrefixReuse.close()`; the ONNX session itself has no idle release, so the held head (about 25 KB of native memory per head token for Qwen2.5-0.5B in fp32, a few megabytes for a typical role) stays until the next different head or the end of the process. The zero LoRA tensors are per call; the held head does not depend on them.

Multi-token tails on the cache branch: the desktop loop already runs every prefill chunk after the first with `use_cache_branch` true, past populated and up to 32 new tokens, so the export accepts that shape there. Android's plain path reads the whole prompt in one non-cache step and decodes one token at a time on the cache branch; its reuse path is the first to run a multi-token chunk on the cache branch there, with the same export and the same model, so it is expected to work and is the first thing a device must prove. If the export rejected it, the call would throw, fall back to the plain path and switch reuse off (a slower task, never a failed one).

Not covered: the orchestration specialists and the memory clerks use the same Android loop but run unrelated, short, one-off prompts, so they do not pass a held head and are unchanged. Whether a call on a held head answers exactly as the unsplit prompt does has not been run on a device.

**The app-integration adapter on the ONNX path, and a merged model on LiteRT-LM.** The adapter the Kaggle notebook releases (`tools/app_integration_training`) is a catalog entry of its own, `appIntegration` in `OrchestrationSpecialistCatalog.RELEASED` (id `app-integration:assistant`, the base it was trained on, the adapter file's URL, size and SHA-256, and the gate scores); the orchestration id check is not loosened, and `register_catalog.py` writes the entry to that field. It installs with the specialists under Settings > This device > Models > Local orchestration (the same resumable, SHA-256 and size pinned download as the decision model, base first), and is used once installed, with no switch of its own, as the decision model is. When it and the shared base it names are both installed, `AndroidOnDeviceTextGenerator` and `DesktopOnDeviceTextGenerator` run that base (not the memory clerk's) and feed the adapter's real tensors, read by the loader the orchestration specialists already use (`AndroidLoraAdapter`, `DesktopLoraAdapter`), instead of zeros. The decision is one commonMain class, `AppIntegrationAdapterSelector`: it returns zeros (today's behaviour) when nothing is released or installed, and, with a plain line in the status under Small tasks on this device ("The app-integration adapter was trained for ..., not ..., so small tasks run on the plain model."), when the base is missing, the file cannot be read, the file names a different base, or it lacks inputs the graph needs. A rejected adapter is remembered by SHA-256, so it is not parsed on every call. The system prompt stays the app's constant. LiteRT-LM has no adapter-as-input path: `LiteRtLmModelCatalog.adapterModel` pins the notebook's merged full model (the `app-integration-v1` release asset, by SHA-256 and size; no device trial yet), and `LiteRtLmModelSelection` runs it instead of the stock model only when it is pinned and installed. None of this has run on a device.

**Showing it.** `OnDeviceTextGenerator.prefixStats()` (null by default) and `OnDeviceTextRuntimeSource.activePrefixStats()` carry the active runtime's hits, misses, fallbacks and off-switch into `OnDeviceSmallTaskSetting.promptReuse` (desktop `Main.kt`, `MainActivity.kt`). The This device section does not draw that field today: it shows the runtime label and the adapter note on the Small tasks switch only.

The browser ONNX runtime (`BrowserOrt.wasmJs.kt`, `aive-ort.js`) was removed with the web build (2026-12-20). Its platform-free half, `OrtWeb.kt` and `OrtWebTest`, was removed too (2026-12-21).

Hardware selection is a runtime concern, not an artifact-family label. An ONNX model is not a CUDA, CoreML, QNN, or WebGPU model merely because one of those providers may execute it.

## Hardware execution policy

Runtime selection uses `MemoryComputePreference`:

- `AUTO`
- `HIGH_PERFORMANCE`
- `LOW_POWER`
- `CPU_ONLY`

`AUTO` should prefer NPU-class devices for embedding workloads and GPU-class devices for autoregressive generation, subject to model compatibility and platform/provider availability.

Try compatible accelerators in ranked order. Use CPU only after accelerator candidates fail or when policy explicitly selects CPU.

Platform provider candidates may include:

- Android: NNAPI, QNN, WebGPU where supported, then CPU
- Windows: CUDA, TensorRT, DirectML, QNN, WebGPU, then CPU as available
- macOS: CoreML, WebGPU, then CPU as available
- Linux: CUDA, TensorRT, ROCm, WebGPU, then CPU as available

Do not claim acceleration merely because an accelerated provider was selected. Execution reports distinguish configured sessions from observed provider execution.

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
→ MiniLM embeddings / `AssociationLinker`
→ `CondensationRewriter`

Verify that useful memories survive, chatter disappears, code is indexed correctly, provenance remains navigable, related memories are retrievable together, differing memories remain independently represented, unsafe condensation is refused, and graph growth remains manageable.

To validate conscious conflict reasoning:

1. Store two semantically related memories containing differing information.
2. `AssociationLinker` links them only by similarity/relatedness; when they share a frame and differ in filler, the engine's contrast step marks them `Diverges` and records both fillers in the variant register.
3. A normal orchestrated Aive agent recalls both, as one unit.
4. That agent may consciously notice and reason about the discrepancy.
5. Its reasoning becomes ordinary session context.
6. The resulting episode later passes through the same clerical pipeline, and its stated resolution is condensed like everything else.

Contradiction awareness belongs to the ordinary agent, not to the memory clerks.

## Release manifest

Produce `memory-clerks-manifest.json` with entries for all nine roles.

For generative roles, include the Qwen base/adapters or merged artifacts, quantization, limits, platforms, provider compatibility, task metrics, boundary metrics, latency, memory usage, and hashes.

For `AssociationLinker`, include the MiniLM embedding model, embedding dimensions, normalization policy, similarity thresholds, platforms, provider compatibility, retrieval metrics, latency, memory usage, and hashes.

Integration must map artifacts directly to:

- `MemoryMicroAgentRole`
- `MemoryMicroAgentModelSpec`
- `MemoryMicroAgentDeploymentManifest`
- `MemoryGenerativeInferenceRuntime`
- `MemoryEmbeddingInferenceRuntime`

Do not reference the obsolete `MemoryMicroAgentInferenceRuntime` contract.

## Final release rule

The eight generative clerks organize source material without performing higher-order adjudication.

The association clerk computes semantic relatedness through embeddings and cosine similarity without generating conclusions.

MEMORY CLERKS ORGANIZE WHAT WAS THOUGHT.

THEY DO NOT DECIDE WHAT SHOULD BE THOUGHT.

### Import external chat history

The chat-history import (`MemoryLayerController.importChatArchives`) is reached from Settings > Memory (**Import chat history**, `SettingsMemoryWrite.kt`), which reports messages imported and the failure cases. It appends messages from extracted ChatGPT conversation JSON, Claude chat JSON, generic message JSON, JSON Lines, Markdown or plain text. All imported text joins the collective memory, is redacted before storage, and is processed by the normal clerks, without a separate trust category or access grant. Importing the archive is sufficient authorization to include it. Sender labels and available original timestamps are preserved; non-text attachments and unsupported JSON structures are not decoded. Every import adds all of its messages, each under its own import run, so the same document imported again is held again and weighs again. The import is bounded to 32 MiB of decoded text and 20,000 messages per operation; large exports may be split. A failed or interrupted import may have queued some utterances; importing again adds the document again. No existing graph is replaced.
