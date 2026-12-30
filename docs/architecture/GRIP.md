# GRIP memory recall

**As built.** GRIP (Global Regular IMpression Print) is the memory layer's recall engine: `aive_memory::recall`, in Rust, reached from Kotlin
through `NativeBackedMemoryTool`. No agent calls it. Memory watches what an agent thinks and writes, and calls it for the agent
([Memory for agents](../Memory-for-agents.md)). How readily what it finds is shown is the
[attention dial](MEMORY_BANKING_AND_ATTENTION.md).

## The backend's verbs

`MemoryTool` is internal to the layer and its callers:

- `bank(...)` deposits experience;
- `grip(...)` recalls, by free text or by tags;
- `expand(...)` goes from a memory already returned to another resolution.

The API verb is not `grep`, which already means a different search.

## Resolutions

A recall asks for one resolution (`MemoryResolution`): tag, phrase, summary, category or context. `Tag` covers noun tags, verb tags and
categories, and is what an ambient pass asks for: a small set of related cues, not remembered prose. Asked by tags, GRIP starts from the
matching tag and category nodes and walks the same graph; it is not a second retrieval system.

## Lexical seeding

Free-text GRIP seeds from BM25F over active nodes (k1 1.2). Fields: node text (weight 1, b 0.75) and content metadata (0.3, b 0.5); ids, provenance and scores are not indexed. Rare terms outweigh common ones, query stopwords are dropped, and only nodes sharing a query term (or containing the whole query) are scored. Expansion terms from `LexicalMemoryTool` arrive as `MemoryQuery.expansionTerms` at weight 0.4, so they never dilute the caller's own words. The seed score is relevance alone: 0.8 × normalized BM25F + 0.2 for an exact phrase, so it stays in 0..1 without clamping. Which memories hold a term is read from the bank's word table on disk; nothing per word is kept in RAM.

## Tags

The caller's own words (each also in its WordNet base forms, plus adjacent pairs and triples) are looked up among the tags: a tag is found by its own text and by each word of it. A tag found, and every memory that holds it, is seeded at relevance 0.9, a little under an exact match. A memory also found by its text keeps the larger score. `termFrequency` reports the larger of a word's count in texts and by tag.

## Meaning

The query's vector is compared with the memories' saved vectors. A memory found only by meaning, with no word or tag in common, is seeded at
its similarity × 0.5, so a match in words of the same strength ranks first. When a second, better vector model is installed, it adds
0.25 × its similarity to its relevance. Recall as of a past time skips the vectors.

## What is added at the end

After the ranked results come up to three memories whose surroundings are like the best one's (`with_context`), then up to three reached through the [graph of tags](GRAPH_OF_TAGS.md) (`with_tags`). They displace nothing.

## Ranking

Hits are ordered by weighted reciprocal rank fusion (k = 10) over relevance (weight 2), scope affinity (0.4, scoped queries only), salience (0.15), confidence (0.1), recency (0.15), the tag's score (0.5) when the query hit a tag, and nearness in meaning (1.0) when there are vectors. Every memory the question's words, tags or meaning reach is ranked; none is cut before that. Of memories equally relevant, the ones nearer the question in words rank first. Each signal ranks the candidates and contributes w / (k + rank). Nothing is added to a score and clamped; a memory's returned score is its relevance (lexical match carried along the graph), so the attention gate's threshold means how strongly it matched. Scope, salience and recency can reorder near-equal matches but cannot outrank a clearly stronger one, and cannot create a match.

## Divergent partners travel together

Every hit with an unresolved divergence carries its divergent partners (`MemoryRecallHit.conflicts`: memories linked to it by a `Diverges` marker) and, in banks from older releases, the deliberations citing either side (`MemoryRecallHit.deliberations`). Partners come from the bank the hit was read from; they are returned even when they did not match the query. A hit and its partners are one unit: ranking, `maxResults`, the attention dial and prompt rendering keep or drop the whole unit, and rendering adds only whole units to a budget. The markers are not traversal edges, so they neither raise nor lower any score. This is on by default (`MemoryQuery.includeConflicts`, `MemoryTagQuery.includeConflicts` and `expand(includeConflicts)` default to `true`). Prompts show a partner's own words under the hit, never as right or wrong.

## Summary-tree levels

Each hit carries its place in its episode's summary tree (`MemoryRecallHit.outline`): the summaries above the paragraph it came from, root first (from the leaf of its first source section up to the root, the leaf excluded), or the episode's root when no section maps to a leaf. No prompt shows them; the inspection page does (`MemoryInspection`). Tree nodes are views: they are never seeds or ranked results, and traversal walks no edge into them, so they change no score.

## Weighted graph traversal

A tag is one step from every memory that holds it, at the weight it is held with. A memory is one step from its tags, its summaries and the summaries' categories. Path scoring combines strength along the way with hop-distance attenuation.

When several independent traversable edges connect the same pair of nodes, GRIP first accumulates their strength with the canonical complementary-exponential curve:

~~~text
combined = 1 - Π(1 - wi)
~~~

Then path traversal multiplies the accumulated pair strengths across hops and applies the hop-distance penalty. This means repeated evidence can make a relationship easier to recall, while weak or indirect paths naturally fade.

For example, two independent `0.50` links between the same nodes produce effective pair strength `0.75`, not `1.0`. Four give `0.9375`: support
adds with diminishing returns and never reaches certainty.

Spreading out of a node with more than eight links is damped by ln(e + 8) / ln(e + links) (ACT-R's fan effect, softened), so a hub linked to everything does not flood recall. From a member of a group (a session, a time bucket) one step reaches the 32 members made either side of it. That bounds how far a match spreads, not what is ranked: every memory that matches by word, tag or meaning is a seed.

## Recall triggers in thought

Memory watches an agent's own output and plans (and its reasoning, from providers that emit `AgentEvent.Thinking`) and answers inside the session. Every message memory sends starts with `⟦memory⟧`; those are never banked or re-read as the agent's own. An agent's first prompt says what those lines are; cue clouds and recalls after that are bare (`⟦memory⟧ #a #b`).

- **Cue clouds.** Each uncommon word of a thought seeds its own Tag-resolution GRIP. A text makes at most 12 of them; with more words than that, neighbouring words share one, so every word is searched. Alongside it, the thought's words (same stopword and common-word filter, but any length from three letters) and adjacent 2–3 word phrases (as-is) are looked up among the tags in the bank's word index on disk; each tag found scores 0.9. A tag reached both ways keeps its best score, and what is delivered is always the tag, never the keyword. Cues that pass the dial (threshold, interval, novelty) are sent as a line of `#tags`. Up to three key phrases (100 characters each) for the top three tags follow it. User prompts draw clouds too: the task prompt's cloud joins its starting context (sharing that moment's interval with the prompt's recall), and a message typed into a running session carries its cloud appended.
- **Following a cue.** Summary-resolution recall, scoped to the session, fires on:
  - an explicit `#tag` (`#gradle-cache`),
  - "Let me see what I remember about …" (for agents whose thinking is not visible),
  - an echo: a just-offered cue's word used within `echoWindowTokens` (40),
  - doubling: a word used twice within `doublingWindowTokens` (60).

  They are read in any script. A language written without spaces has no words to compare, so there a run of characters that repeats counts
  as the word (`MemoryWords`), and a tag matches a memory whose text holds it anywhere.

  Explicit tags, the phrase and echoes are deliberate and bypass the dial; doubling is gated by it. At most 3 triggers are answered per
  thought, with 3 summaries each (5 once the agent has lingered). What was already shown at the same depth is held back either way.
- **Frequency filter.** A word found in more than `commonWordShare` (5%) of memories, and more than `commonWordMinimumMemories` (20) of them, cannot seed a cue cloud ("build", "test" in a codebase that says them everywhere). Doubling, an echo, explicit tags and the phrase are never filtered.
- **Delivery.** Through the session gateway's message channel, mid-thought where the provider accepts messages; otherwise the recall waits (at most 8 do) and arrives with the agent's next turn as "Recalled on request".

### Which providers think out loud

The hosted text providers (OpenAI, xAI, Claude, Gemini, OpenAI-compatible services) and the GitLab and desktop local workspace providers stream their generations and emit the model's visible reasoning as `AgentEvent.Thinking`, in readable pieces (a paragraph or sentence end, or about 400 characters):

- **Reasoning is requested** everywhere it can be: Claude adaptive thinking with summarized display (a fixed 8,000-token budget for models that predate adaptive thinking), an OpenAI or xAI reasoning summary, Gemini `includeThoughts`. A model or account that refuses the option (an older model, an OpenAI organization that is not verified) is retried once without it, and not asked again. OpenAI-compatible services have no common switch, so their reasoning is read when it arrives (`reasoning_content`, `reasoning`, or inline `<think>` spans). Requested reasoning is billed as output tokens. How much a model thinks is the keeper's choice per Source (Model and thinking); with none made, no amount is sent.
- **Memory interrupts.** A `⟦memory⟧` reply sent while a generation streams is taken by the provider (any other message is still declined). At the next streamed piece the generation stops and starts again with the original prompt, the reasoning and answer so far, and what memory brought back, and the model continues with the memory in view. At most three times per run; only the last attempt's answer is kept, and usage covers that attempt only.
- **Kept live and banked.** The same pieces go to a bounded in-memory feed (`SessionActivityFeeds`) and are banked with the session, labelled as the agent's thinking (`MemorySessionObserver`). They are not stored in workflow state and not sent to a duplex peer.
- **Not streamed:** plan drafts, on-device models (their reasoning, if any, arrives with the answer), and OpenCode on GitHub Actions, which reports only its run summary.

## Where GRIP reads: lineage first, then the project, read-only

GRIP reads a workflow's memory, never one global store. Every workflow run has its own bank; a session recalls from its workflow's **lineage bank** first (its own records plus every ancestor's, read through; a merge reads through both ancestries), then, read-only, from the banks of the other workflows of its project (including projects it has incorporated) and of its repository. Relevance ranks; the order of banks settles ties. Recall before a prompt stops there; an explicit search reaches every retained bank.

- Read-only hits are labelled with the workflow they came from (`MemoryRecallHit.provenance.readOnlyFromWorkflow`) and are never written to: nothing touches another workflow's bank.
- Every hit carries its provenance: the producing workflow and session, the project, and the lineage path from the producing workflow to the reader, derived from the lineage DAG at read time (`MemoryRecallHit.provenance`).
- A consolidated memory is rendered with its time range and occurrence count.

See [Workflow banks and lineage](../Memory-layer.md#workflow-banks-and-lineage).
