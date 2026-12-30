# Deterministic-first memory semantics

The Aive should spend model inference where interpretation or abstraction is genuinely required, not where structure can be derived cheaply and reproducibly.

The governing rule is:

> Models for abstraction; algorithms for structure.

**As built.** This is the reference for the layer's algorithms, and for where the vector model and a hosted model take part. The code is Rust
(`aive_memory::consolidate`), but for the summary tree and its summarizers, which are Kotlin.

## What says what

| Question | Answered by |
|---|---|
| Which tags are close in meaning | The vector model, once per tag ([The graph of tags](GRAPH_OF_TAGS.md)) |
| Which memories may be merged | Their vectors; or that they say one act of one thing |
| What is one thing | WordNet (a shared meaning) and the memory graph (names it holds as alternatives never are) |
| How a merge is worded | Built from the words of both; the vectors choose the wording closest to both |
| What contradicts what | A diff of the two texts (below) |

No link between memories is made for likeness, shared words, shared scope or closeness in time.

When the keeper hands a tag stage to a hosted model, a packet of nothing but code, paths and commands still goes to the built-in tagger
(`ProgrammaticSemanticTaggerMicroAgent`). `AgentMemoryLayer.createWithMicroAgents(..., programmaticSemanticFastPaths = false)` turns that off.

## Programmatic sectioning and salience

The Sectioner (`aive_memory::consolidate::section`) splits structure first: typed blocks for headings, fenced code, stack traces, diff hunks, log runs, lists, tables, quotes and paragraphs; a heading joins the block after it. A section holds at most 1,200 characters. A block that fits stays whole, and neighbours that fit one section together share it. A block over the limit is cut at the coarsest places that will do: logs, traces, lists, tables and quotes between lines, diffs between hunks and then lines, prose at topic boundaries (TextTiling, from 2,000 characters) and then paragraphs, sentences, lines, clauses and words. A fence is never cut. Sentences never split inside URLs, paths, versions, decimals, dotted identifiers or after common abbreviations.

The Salience clerk makes a memory of every section, in its own words, and leaves nothing out. Its score says how a section stands out, as a sum of parts (only the sum is stored): source kind, technical text, decision/error/action-item cues, IDF-weighted overlap with the user's prompt, specificity, repetition, and recency (position within the episode, up to 0.05). It measures; it never judges whether a section is true.

## Summaries, categories and phrases

- **Summaries** are made of the text they summarize: every sentence gets a share of the room and says as much of itself as its share holds (`blend`). A summary is at most 280 characters, and never more than half as long as what it stands for.
- **Categories** come from the summaries: each belongs to the category of the name it shares with the most others, called as the chat writes it. There is no list of categories to fit into.
- **Phrases** are a verb and what the chat says it of, in the chat's words. A pair said in several memories is one phrase of them all.

## Summary tree and the summarizer chain

`MemorySummaryTree.kt` and `MemorySummaryChain.kt`. Everything below is deterministic; the embedder's numbers are so per model. Calls, counts and time are kept for the run in `MemorySummaryMetrics`, not on the memories.

**Tree.** Units are the episode's paragraphs (each section's typed blocks, in section order; chunks when unsectioned). `build(range)`: a single unit is a leaf (verbatim, `rewritePass` 0); otherwise `segment(range)` and recurse into each part, then summarize the range's paragraphs with limit `memoryRewriteLimit(children's states)` (children in order; weight `memoryContributorWeight(salience, 1, 0)`). `segment` uses the first level that has a boundary inside the range: (1) every change of source part (the `<part>` of `…:chunk:<part>:<piece>`); (2) section boundaries: with the sections as groups and s_k the cosine between the mean vectors of groups k−1 and k, cut where s_k < mean(s) − sd(s)/2 (needs ≥ 3 groups and sd > 0), else at every section boundary; (3) within one section, the same rule over single paragraphs, else every paragraph boundary. Vectors are MiniLM embeddings when the embedder answers, else TF-IDF (term count × the salience features' smoothed BM25 IDF over the episode's paragraphs). Every split has at least two parts, so depth is bounded by the paragraph count. Ids are path-based (`outline:<episode>:0.1.2`), so a rebuild is idempotent.

**Salience** of a unit is the SalienceFilter score (`MemorySalienceFeatures.score`) with the episode's prompt terms, IDF over its paragraphs and its position; an interior node's is the same score of its summary.

**Chain.** If all paragraphs joined fit, they are returned (`verbatim`). Otherwise, in order:

1. *centroid*: c = mean of the paragraph embeddings; eᵢ = max(0, cos(vᵢ, c)).
2. *lexrank* (skipped when short or noisy: < 3 paragraphs, < 6 content terms per paragraph on average, or half or more tool noise): TF-IDF vectors as above; W_ij = cos(i, j) if ≥ 0.1 else 0; p ← d/N + (1 − d) Σᵢ pᵢ W_ij / Σ_k W_ik with d = 0.15 (a row with no edge spreads uniformly), from uniform, until Σ|Δp| < 1e-9 or 200 iterations; normalized by its max. Edmundson-style signals from the salience features: cue = share of the score's `decision`, `error`, `actionItem` parts present; location = 1 for the first and last paragraph; title = share of the segment's heading terms present. eᵢ = 0.55·lexrank + 0.15·(cue + location + title).
3. *luhn*: significant words = content terms occurring ≥ 2 times in the segment (all terms if none); a cluster runs between significant words with ≤ 4 others between consecutive ones; eᵢ = max over clusters of (significant count)² / span, normalized by the max.

A paragraph's weight is wᵢ = 1 − (1 − eᵢ)(1 − salienceᵢ). The summary draws on every paragraph, each in a share set by its weight (`MemoryBlend`). An output that is blank or over the limit passes to the next engine; luhn always answers.

## Contrast: frame and filler

`aive_memory::consolidate::contrast` is the deterministic test that notices a difference between two alike memories. A statement's **frame** is what it is about (its subject and the question or predicate it answers); its **filler** is what it says in that slot. Two statements with one frame and different fillers are a **contrast** ("I chose Postgres for the database" / "I chose MySQL for the database"), not a near-duplicate.

- Tokens: words, identifiers (`config_a.yaml`, `node.js`), numbers, quoted strings. Spellings of one name fold through a small explicit alias table (`postgres`/`postgresql`/`psql`, `js`/`javascript`, `k8s`/`kubernetes`, …); folding is exact, so it never merges two different names.
- Alignment: longest common subsequence over the folded tokens. Shared tokens form the frame (`frameKey`, with `_` per slot); each gap is a slot.
- Contrast: the shared part holds at least half the content words of the shorter text, and some slot has different content words on both sides with at least one filler-like word (number or identifier, a capitalized name that is not an ordinary sentence opener, a quoted string, an alias-folded name, or a value word such as `enabled`, `tabs`, a weekday), or has negation on one side only.
- Not a contrast: a repeat, an aliased spelling, a slot filled on one side only ("…today"), or two texts sharing too little.
- With WordNet loaded (`ContrastLexicon`; most frequent senses, nouns and verbs): a slot whose words pair up as synonyms ("begin"/"start") is
  one filler said two ways, not a contrast. A slot holding two concepts under one parent within two levels ("Monday"/"Tuesday",
  "red"/"blue") is a filler slot even when neither word looks like a filler. One concept under the other ("dog"/"canine") is a
  generalization, not a contrast. Until WordNet has loaded, detection runs without it.

It is a heuristic over surface text, not a parser: it can miss a contrast phrased with different structure, and it can read two lowercase words it takes for values as a contrast. A wrong contrast costs a mark and nothing else: it hides and ranks nothing, and marked memories are consolidated like any others. What the engine does with a contrast (divergence markers, the variant register) is in [The memory layer](../Memory-layer.md#contrast-variant-register-divergence-marker).

## Programmatic noun and verb clerks

The default (programmatic) Noun and Verb clerks read text with `aive_memory::consolidate::analyzer`, which runs on two shipped static resources and no model:

- **WordNet 3.1** (`composeResources/files/aive-wordnet-v1.txt.gz`, ~2.3 MB): noun and verb synsets with hypernyms, cross-part-of-speech derivations and topic domains, in WordNet's sense order; adjective/adverb membership; irregular forms. Built by `tools/memory_lexicon/build_wordnet_lexicon.py`.
- **A part-of-speech tagger** (`aive-pos-tagger-v1.txt.gz`, ~1.1 MB): a greedy averaged perceptron (Penn Treebank tags) trained by `tools/memory_lexicon/train_pos_tagger.py` on Universal Dependencies English-EWT, with WordNet's allowed parts of speech for each word as features. 94.4% on the EWT test set. `pos_tagger_golden.tsv` pins the Rust tagger to the training script.

Both load once, on first use, into compact hashed tables (about 19 MB of JVM heap together).

Per text, the analyzer:

1. takes code first: fenced blocks and stack-trace lines are read for the names in them; in prose, backtick spans, identifiers, paths, URLs, `#123` references, commit hashes, versions, flags and Gradle task paths are single tokens, masked from the tagger;
2. splits sentences without breaking `v1.2`, `foo.bar()`, paths or common abbreviations;
3. tags parts of speech, then reads noun phrases as entities and verbs as actions;
4. pairs each verb with what it is said of; `it`/`they`/`them` resolve to a phrase before them. A verb the sentence negates keeps the negating words in what its pair says ("don't delete the cache").

Tags are the text's own words as it writes them: no base forms, no synonyms, no broader terms and nothing implied. WordNet answers two questions only: whether an adjective belongs to the noun after it ("public key"), and whether a verb and a particle are one verb ("roll back").

None of this judges truth or compares memories: it records what the text says, negations included.

## Query words

`LexicalMemoryTool` adds the plain forms of a query's words before recall: a query containing `writes` also addresses a stored `write`. The
returned bundle keeps the caller's own query. How recall ranks is in [GRIP](GRIP.md).
