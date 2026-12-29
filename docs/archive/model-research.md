# On-device models for the memory layer: research and recommendation

> Archived 2026-12-29. The trained memory clerks this studies, their corpus and their notebooks were deleted; the memory layer keeps one on-device model, its vector model.

**Status: research and recommendation, written 2026-12-21. Nothing here changed code or switched a model.** Every external fact carries a source and the date it was read (all 2026-12-21). Where a number could not be confirmed, it says so. The defaults below are the author's and the owner can overrule any of them. The decision the owner already made stands: weights are chosen by the owner; this document only says what is worth testing and in what order.

## What the memory layer asks of its models today

From [`Memory-layer.md`](../Memory-layer.md), [`RUST-MEMORY-SWITCHOVER.md`](../RUST-MEMORY-SWITCHOVER.md) ("Model engines in Rust"), [`architecture/VECTOR_STORES.md`](../architecture/VECTOR_STORES.md), [`roadmap.md`](../roadmap.md) and `tools/memory_training/README.md`:

- Eight generative clerks (Sectioner, Salience Filter, Noun Tagger, Verb Tagger, Phrase Synthesizer, Summary Synthesizer, Category Classifier, Condensation Rewriter), one base (Qwen2.5-0.5B-Instruct, INT8 shared base `memory-base-v1`) plus one LoRA per clerk fed as 336 graph inputs, greedy decoding, answers one JSON object (`sections` / `nodes` / `links`), strictly decoded and then checked by the engine. Inputs are short (a bounded packet), outputs short.
- One embedder, the Association Linker (MiniLM, int8 ONNX, 384 dimensions, mean-pooled, L2-normalised); association neighbourhood threshold cosine 0.45; the binary vector index (48 bytes per 384-dim vector) shortlists by Hamming distance and re-scores exactly.
- Runtimes: ONNX Runtime 1.32 on Android and desktop (Kotlin today), Rust `ort` 2.0.0-rc.15 load-dynamic behind features `specialists` / `minilm`; LiteRT-LM 0.20 already runs stock Qwen2.5-0.5B q8 for "small tasks" (no adapter-as-input path there).
- Known problems: the merged int8 export does not load (`DequantizeLinear` with a float16 scale); the epoch-8 Summary Synthesizer answers in its own training schema; no trained clerk is released, so every stage is programmatic.
- One fact that shapes everything below: the training labels (`MemoryDatasetGenerator`) are **the programmatic clerks' own answers**. A trained model clerk is therefore an approximation of the rules engine, not a source of better judgement. A model earns its place by being robust where the rules are brittle, or (for the two abstractive stages) by writing text the rules cannot. For the other stages the question is "approximate the engine cheaply and reliably", which favours the smallest model that can.

## 1. Candidate small instruct models (as of 2026-12-21)

Searches for "current" small models returned mostly third-party roundups of mixed quality; the figures below are from the model cards (read 2026-12-21) unless marked. The families that exist now go beyond the ones in the brief: Qwen3.5 (Feb 2026), Gemma 4, LFM2.5, Granite 4.0 Nano. I did not find a successor to SmolLM2-360M (SmolLM3 is 3B, July 2025).

| Model | Params | License | Context | Notes relevant to Aive | Source |
|---|---|---|---|---|---|
| **Qwen2.5-0.5B-Instruct** (today) | 0.49B (0.36B non-embedding) | Apache-2.0 | 32K | Vocab about 151K; the whole pipeline (tokenizer, ChatML template, KV-cache loop, LoRA inputs, parity tests) is built for it. Not re-fetched; figures from memory, treat as approximate. | repo docs |
| **Qwen3-0.6B** | 0.6B (0.44B non-embedding), 28 layers | Apache-2.0 | 32,768 | Same family and ChatML style as the current base, so the Rust loop, tokenizer.json handling and template change least. **Thinking is on by default**; needs `enable_thinking=False` (the template then inserts an empty think block) or the contract breaks. Mature int4 Android build exists: `litert-community/Qwen3-0.6B-int4` (dynamic int4, block size 32, fp32 activations; the card warns of some quality loss); ONNX Runtime GenAI conversions exist (community uploads, quantisation details not stated). Technical report May 2025. | [HF card](https://huggingface.co/Qwen/Qwen3-0.6B), [LiteRT int4](https://huggingface.co/litert-community/Qwen3-0.6B-int4), [ORT GenAI conversion](https://huggingface.co/xiaoyao9184/Qwen3-0.6B-onnx-genai) |
| **Qwen3.5-0.8B** | 0.9B total (the card calls it a causal LM with a vision encoder) | Apache-2.0 | 262,144 | February 2026. **Hybrid layout: 18 Gated DeltaNet + 6 gated-attention layers**, so the decoder state is not a plain KV cache; padded vocab 248,320 (about 250M embedding parameters, tied). Non-thinking by default but "more prone to entering thinking loops". IFEval 52.1, MMLU-Pro 29.7 (non-thinking, vendor). An ONNX export exists (`onnx-community/Qwen3.5-0.8B-ONNX`, transformers.js example uses q4); the card does not say how the DeltaNet state is exposed, which sizes exist, or what ORT version it needs. The repo's `QwenGenerator` loop assumes `past_key_values.N.key|value`; this would need a new loop. | [HF card](https://huggingface.co/Qwen/Qwen3.5-0.8B), [ONNX](https://huggingface.co/onnx-community/Qwen3.5-0.8B-ONNX) |
| **LFM2.5-350M** (Liquid AI) | 350M | `lfm1.0` (**terms not stated on the card; read the license file before any shipping or fine-tuning decision**) | 32,768 | Vocab 65,536; 10 double-gated convolution blocks + 6 GQA blocks (conv state plus a small KV cache: another new loop). The card recommends it for "data extraction, structured outputs, and tool use", not for knowledge or code; IFEval 76.96 (vendor); knowledge cutoff mid-2024. ONNX build exists (`onnx-community/LFM2.5-350M-ONNX`; variants and sizes not stated on the card). The 1.2B sibling is also `lfm1.0` with ONNX. | [card](https://huggingface.co/LiquidAI/LFM2.5-350M), [ONNX](https://huggingface.co/onnx-community/LFM2.5-350M-ONNX), [1.2B](https://huggingface.co/LiquidAI/LFM2.5-1.2B-Instruct) |
| **Gemma 3 270M-it** | 0.3B | Gemma terms (not Apache; access gated behind accepting Google's terms) | 32K | IFEval 51.2. Built to be fine-tuned small. The Gemma terms need a legal read for redistribution of fine-tuned weights through a GitHub release. | [card](https://huggingface.co/google/gemma-3-270m-it) |
| **Gemma 4 E2B / E4B** | about 2B effective (E2B file 2.58 GB, 1.12 GB of it embeddings that can be memory-mapped) | Apache-2.0 (per the LiteRT-LM page) | up to 32K on LiteRT | The LiteRT-LM and Android AICore path is first-class. Too large for nine always-on clerks on a phone; relevant only as a heavier tier for the abstractive stages. Published Android throughput figures disagree between page versions, so I give none. | [LiteRT-LM Gemma 4](https://developers.google.com/edge/litert-lm/models/gemma-4) |
| **Granite 4.0 Nano** (IBM) | H-350M, 350M, H-1B, 1B (about 0.4B to 1.6B depending on source) | Apache-2.0 | not checked | October 2025. Plain-transformer 350M/1B variants exist because hybrid SSM support in runtimes lags. No ONNX build found in the results. | [IBM blog](https://huggingface.co/blog/ibm-granite/granite-4-nano) |
| **SmolLM3-3B** | 3B | not re-checked | 128K | Too large; listed only to close the question. | [HF](https://huggingface.co/HuggingFaceTB/SmolLM3-3B) |
| Llama 3.2 1B, Phi-4-mini (3.8B), Ministral | not researched | not checked | not checked | Not fetched: Llama's license and Phi/Ministral sizes do not beat the rows above for this job on what I could confirm. Unverified, not rejected. | n/a |

Reading of the table:

- **Quality on summarising / JSON / classification.** I found no independent head-to-head of these models on short structured extraction; roundups were vendor-reported or content-marketing. Vendor IFEval figures (LFM2.5-350M 76.96, Qwen3.5-0.8B 52.1, Gemma 3 270M 51.2) are instruction-following, not this task. Because the clerks are fine-tuned with LoRA on the repo's own corpus, base-model ranking matters less than fine-tuning headroom and runtime fit. Only the benchmark in section 4 settles it.
- **Runtime fit is the real discriminator.** Qwen3-0.6B is a drop-in for the existing Qwen KV-cache loop and has a LiteRT int4 build. Qwen3.5 and LFM2.5 are cheaper to run per token on paper but change the state layout (DeltaNet / convolution state), so both `QwenGenerator` and the Kotlin loop need a second implementation, and LoRA-as-graph-inputs would have to be re-derived per architecture.
- **License gate.** Apache-2.0 (Qwen3, Qwen3.5, Granite, Gemma 4) is clean for shipping fine-tuned adapters in a GitHub release. `lfm1.0` and the Gemma terms need reading first; I could not confirm their terms from the pages fetched.

## 2. Better methods for the specialists

### 2.1 Generative base plus LoRA versus small encoders per task

Seven of the eight clerk jobs are not open-ended generation:

| Clerk | Real task shape | Fit for a 20 to 60M encoder |
|---|---|---|
| Sectioner | where to cut a text (boundary per sentence or token) | token or sentence classification: strong fit |
| Salience Filter | keep or drop an item, or a score | sequence classification: strong fit |
| Noun Tagger, Verb Tagger | spans in the text (BIO tags), plus a normalised phrase | token classification: strong fit for span selection. The tag text can be the span itself or a rule-normalised form |
| Category Classifier | one label from a closed set | sequence classification: strong fit |
| Phrase Synthesizer | short phrase written from a node | borderline: extractive spans first, generation only for the remainder |
| Summary Synthesizer | abstractive summary | needs a generator |
| Condensation Rewriter | rewrite a cluster as one representation, or decline | needs a generator; the "decline" decision is a classifier |

An encoder with linear heads is faster by one to two orders of magnitude (one forward pass, no autoregressive loop, no KV cache), cannot emit malformed JSON (the engine builds the JSON from labels), and can share one encoder across heads (25 to 60 MB total versus a 300+ MB base plus eight adapters on a phone). The repo already tried this shape for orchestration decisions (`tools/decision_training`: one tiny encoder with a linear head per question; dormant, never published), so the training and gating scaffolding has a precedent. Candidate encoders: MiniLM-L6 (22.7M, Apache-2.0, already in the app, [card](https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2)), bge-small-en-v1.5 (33.4M, MIT), ModernBERT/Ettin-class models (`tools/decision_training` already lists Ettin 17M and 32M; I did not re-verify them). For zero-shot span extraction as a baseline and a teacher, GLiNER2 is Apache-2.0, with a 205M base and a 74M `gliner2.5-small-v1` (DeBERTa-v3-xsmall, aimed at CPU and edge); I found no ONNX export for it, so treat it as a teacher or baseline, not a ship candidate ([paper](https://arxiv.org/abs/2507.18546), [repo](https://github.com/fastino-ai/GLiNER2)).

Caveat: because labels come from the programmatic engine, an encoder here is a distilled copy of the rules. That is the right outcome if the goal is a stage that runs fast and never crashes on odd input; it is not a quality upgrade. A real quality gain needs labels from a stronger teacher (2.6).

### 2.2 Quantisation that actually loads

The failing int8 export's cause is documented in the repo (a `DequantizeLinear` whose scale is float16). The ONNX spec allows a float16 scale, but ONNX Runtime's type checks reject it in some builds; I found related ORT fixes but no issue matching this exact error, so the cause is the repo's own diagnosis, not a confirmed ORT bug ([ONNX spec](https://onnx.ai/onnx/operators/onnx__DequantizeLinear.html), [ORT PR 23771](https://github.com/microsoft/onnxruntime/pull/23771), [HF thread with the same error class](https://discuss.huggingface.co/t/optimum-library-optimization-and-quantization-fails/72629)). Options, safest first:

1. **Quantise from an fp32 graph so every scale is fp32**, then (if needed) convert only activations or the remaining float ops to fp16 afterwards. The failure is a conversion order problem, not a limit of int8.
2. **Dynamic QOperator int8** (`quantize_dynamic`: `MatMulInteger` / `DynamicQuantizeLinear`) avoids Q/DQ scale-type negotiation entirely and is what the app's MiniLM int8 evidently uses. Weights shrink 4x; activations are quantised on the fly.
3. **Weight-only int4 `MatMulNBits`** (block size 32 or 64, symmetric). It is weight-only: the converter replaces MatMul/Gemm with packed `com.microsoft::MatMulNBits`, the rest stays float ([Arm learning path](https://learn.arm.com/learning-paths/cross-platform/smolvla-onnx-conversion/quantize-and-run-int4-onnx/)). ONNX Runtime has been adding Arm64 KleidiAI kernels for it (asymmetric Q4 and SME2 kernels, fp16 GEMM in 1.29, int4 prepacking in 1.30; the KleidiAI docs page lists 1.30.0 and was updated 2026-09-24) ([KleidiAI in ORT](https://onnxruntime.ai/docs/performance/kleidiai/), [1.29](https://newreleases.io/project/github/microsoft/onnxruntime/release/v1.29.0), [1.30](https://newreleases.io/project/github/microsoft/onnxruntime/release/v1.30.0)). Arm's "up to 2.6x" is a vendor claim I did not verify. Whether int4 hurts these clerks' JSON exactness is exactly what the benchmark measures; the Qwen3-0.6B LiteRT card itself warns of some quality loss.
4. **LoRA with int4 base**: the repo feeds LoRA weights as graph inputs to an INT8 base. That composes with `MatMulNBits` as long as the adapter path stays float, but it has not been tried; an int4 base also means the adapter was trained against a slightly different base than it runs on, so the gate must run on the shipped base (the notebooks already do that).
5. **fp16 pitfalls to avoid**: EmbeddingGemma's card says its activations do not support `float16` (use float32 or bfloat16); fp16 on x86 CPUs without native half-precision is slower, not faster; keep the output logits and any embedding in fp32.

ONNX Runtime GenAI (the model builder and runtime) already produces int4 `MatMulNBits` decoder graphs with its own KV-cache handling, which would replace the repo's hand-written loop; I did not assess its Android AAR or Rust story, and the repo's loop is proven byte-for-byte against Python, so this is a "worth one afternoon" check, not a plan.

### 2.3 Constrained, grammar-guided JSON decoding

A 0.5B model's most expensive failure is invalid or off-contract JSON (the strict decoder throws, the chain falls to LexRank). Grammar-guided decoding removes the invalid-JSON class and the "own schema" class entirely by masking tokens that cannot continue a valid answer; it also lets the loop copy forced tokens (keys, braces) without a forward pass. **llguidance** is a Rust library that enforces context-free grammars and JSON Schema over a tokenizer and is usable from Rust, C and Python; it needs Rust 1.87 or newer ([repo](https://github.com/guidance-ai/llguidance), [docs.rs](https://docs.rs/crate/llguidance/1.7.5/source/src/lib.rs)). The JSONSchemaBench study found large differences between frameworks in how many real schemas they support ([paper](https://arxiv.org/abs/2501.10868)). XGrammar is C++/Python and Outlines is Python; neither has a first-party Rust crate in what I found. Things I did not verify: llguidance's license and binary size on Android, and its mask cost per token on a phone CPU. One search result headline claimed a supply-chain compromise involving llguidance's PyPI package; I did not verify it, and a Rust build would take the crate from crates.io, but pin the version and the checksum regardless. The contract (`sections`, `nodes`, `links` with kind and relation enums, visible source ids only) is a good grammar: enums and ids are finite.

### 2.4 Speculative decoding

For these clerks the output largely copies the input (extractive-heavy), so **prompt-lookup / n-gram speculation** (draft tokens taken from the prompt, verified by the one model in a batched pass; greedy output is identical to non-speculative greedy) needs no draft model and no extra weights, and is simple in a Rust loop that already prefills in 32-token chunks. A separate draft model is unattractive: there is no model much smaller than a 0.5B that stays accurate, and the second model costs memory. Gain depends on copy rate and is unmeasured; the benchmark records it. I did not find a ready ONNX Runtime feature for this, so it would live in the Rust loop.

### 2.5 KV cache

Prompts are short and outputs are short, so the cache is small; the larger wins are (a) the shared system prompt as a held prefix (the repo's "held head" already does this for small tasks, not yet for clerks), (b) fp16 cache only where the CPU has native half-precision, (c) hybrid models (Qwen3.5, LFM2.5) have a fixed-size recurrent or convolution state for most layers, which is smaller than a KV cache at long context but is irrelevant at these lengths. Do not choose a model for its 262K context.

### 2.6 Distillation and extractive-first

- **Teacher labels.** Today the labels are the rules. For the Summary Synthesizer, Phrase Synthesizer and Condensation Rewriter, relabel the same packets with a larger model (any provider the keeper already configures, or a local 4B to 8B), keep the engine's checks as a filter (visible ids, allowed relations, character limit, no invented values), and train the LoRA on rows that pass. This is the only change in this document that can raise abstractive quality above the rules; cost is one offline generation run and review of a sample.
- **Extractive-first.** Make the generative step rare: run the programmatic clerk and the encoder heads first; call the generator only when a cheap classifier says the extractive answer is not enough (a long cluster, an abstract summary request, or an engine confidence below a threshold). This keeps the typical memory pass model-free, and a bad generator then costs little.

## 3. Embeddings

The linker's MiniLM is all-MiniLM-L6-v2-class (22.7M, 384-d, Apache-2.0, trained at sequence length 128, truncates at 256 word pieces) as far as the repo's docs show; **the exact checkpoint of the epoch-8 export was not checked**. I did not find its current MTEB retrieval figure from a source I could verify, so no number is given for it here.

| Model | Params | Dim | License | Context | Quality (as reported) | Notes | Source |
|---|---|---|---|---|---|---|---|
| all-MiniLM-L6-v2 (today, probably) | 22.7M | 384 | Apache-2.0 | 256 word pieces | not verified here | ONNX and int8 exist | [card](https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2) |
| bge-small-en-v1.5 | 33.4M | 384 | MIT | 512 | MTEB retrieval avg 51.68 (15 datasets) | Same 384 dimensions: index layout and the 48-byte binary vectors unchanged. Query prefix "Represent this sentence for searching relevant passages:". English. `onnx/model.onnx` provided | [card](https://huggingface.co/BAAI/bge-small-en-v1.5) |
| snowflake-arctic-embed-s | 33M | 384 | Apache-2.0 | 512 | MTEB retrieval NDCG@10 51.98 | Same dimension. Query prefix. MRL is described only for arctic-embed-m-v1.5 on the card; ONNX tag present, int8 not confirmed | [card](https://huggingface.co/Snowflake/snowflake-arctic-embed-s) |
| arctic-embed-m-v2.0 | not confirmed | not confirmed | Apache-2.0 | not confirmed | not confirmed | 74 languages; the page fetched was truncated, so size, dimension and MRL behaviour are unverified | [card](https://huggingface.co/Snowflake/snowflake-arctic-embed-m-v2.0) |
| Granite Embedding Small English R2 | 47M | 384 | Apache-2.0 | 8,192 | MTEB-v2 retrieval 53.9 (10 tasks; a different suite from the two rows above, so not comparable) | Released 2025-08-15; ONNX and MRL not mentioned. A 97M multilingual R2 reports 60.3 on its own suite (self-reported) | [card](https://huggingface.co/ibm-granite/granite-embedding-small-english-r2), [paper](https://arxiv.org/html/2605.13521v1) |
| **EmbeddingGemma-300M** | 308M (about 100M model + 200M embedding table) | 768, **Matryoshka 512 / 256 / 128** | Gemma terms (accept Google's license) | 2,048 | MTEB (v2, task mean): English 69.67, multilingual 61.15, code 68.76 at 768-d; 66.66 / 58.23 / 62.96 at 128-d; QAT Q8_0 69.49 / 60.93 / 68.70; Q4_0 69.31 / 60.62 / 67.99. Google reports first place under 500M parameters on all three suites (vendor) | Prompts required: `task: search result \| query: ...`, `title: none \| text: ...`. **Activations do not support float16.** Under 200 MB RAM quoted by Google and Hugging Face for ONNX; ONNX is not mentioned on the card itself | [card](https://huggingface.co/google/embeddinggemma-300m), [Google](https://developers.googleblog.com/en/introducing-embeddinggemma/), [HF blog](https://huggingface.co/blog/embeddinggemma), [paper](https://arxiv.org/pdf/2509.20354) |
| nomic-embed-text-v1.5 | 137M | 768 (MRL to 64) | Apache-2.0 per my recollection, unverified | 8,192 | not verified (secondary sources conflicted) | Not fetched | n/a |

What it means for Aive:

- **Binary index with exact re-score.** The index keeps floats on disk, so any model works, but a model trained with Matryoshka learning loses least when truncated and when sign-quantised. EmbeddingGemma's table shows truncation costs 1 to 3 points at 512 to 256 dimensions (English 69.18 / 68.37 versus 69.67) and 3 points at 128; a 256-d binary vector is 32 bytes, smaller than today's 48. Whether sign-quantisation of each candidate's vectors holds recall@10 at the repo's bar (binary ≥ 0.80 with re-rank in `VectorIndexTest`) is unmeasured and is the second benchmark in section 4.
- **A new space means a full re-embed**, which the code already handles (`TextEmbedder.space` compares id, version, dimension). The cosine thresholds are model-specific: 0.45 for the association neighbourhood and 0.2 for retrieval were tuned on MiniLM; every candidate needs its own threshold from the benchmark, not a copy of 0.45.
- **Multilingual.** The repo has a localisation document; if non-English memories matter, EmbeddingGemma (multilingual) and arctic-embed-m-v2.0 are the candidates, and the 384-d English models are not. That is a product decision for the owner.
- **Runtime.** All of these are encoder ONNX graphs: the existing `recall::minilm_ort` path (tokenizer.json, mean pooling, L2 norm) fits bge-small and arctic-embed-s with only a prefix change; EmbeddingGemma needs a different pooling and prompt format (I did not confirm which from the pages read) and fp32 or bf16 activations, so the int8 build must be a weight-only or QAT one.
- **Cost.** 308M versus 23M parameters is about a 13x memory and compute increase for the embedder; on a phone that is the price of MRL and multilingual, not a free upgrade.

## 4. Recommendation per stage, and a benchmark plan

Expected gain, effort and risk are the author's estimates, not measured. "Gain" is relative to the current plan (Qwen2.5-0.5B + LoRA per clerk, or the programmatic engine while none is released).

| Stage | Recommendation | Expected gain | Effort | Risk |
|---|---|---|---|---|
| All generative stages (blocker) | Fix the quantised base first: re-export int8 from fp32 scales, or dynamic QOperator int8, or int4 `MatMulNBits`; gate on the shipped file | Unblocks every model clerk; 2 to 4x smaller than fp16 | S to M | Low |
| Summary Synthesizer, Phrase Synthesizer, Condensation Rewriter (abstractive) | Keep a generative base. A/B Qwen2.5-0.5B (control) against Qwen3-0.6B (non-thinking template), same LoRA recipe, same rows, plus llguidance grammar and teacher-relabelled targets. Qwen3.5-0.8B and LFM2.5-350M only as a later stretch (new state layout, loop and adapter plumbing; LFM licence unread) | Grammar: removes invalid-JSON and own-schema failures; teacher labels: the only route to above-rules quality; Qwen3 base: unknown, likely small | M | Low (Qwen3), High (Qwen3.5, LFM2.5) |
| Salience Filter, Category Classifier | One shared 22 to 33M encoder (MiniLM-L6 or bge-small) with a head per task; programmatic labels now, teacher labels later | 10 to 100x faster, never malformed, about 25 to 60 MB for all heads together | M | Low to medium: can only match the engine's labels |
| Sectioner, Noun Tagger, Verb Tagger | Token classification heads on the same encoder; keep the engine's normalisation of tag text. GLiNER2.5-small as a zero-shot baseline for the tagger | Same as above; plus a baseline that needs no training | M | Medium: span-to-tag mapping must reproduce the engine's tag forms |
| Association Linker (embedder) | Keep MiniLM as default. First candidate: **bge-small-en-v1.5** (384-d, MIT, drop-in). If multilingual or MRL matters and 300 MB is acceptable: EmbeddingGemma at 256-d with fp32 activations | bge-small: higher retrieval average on the card's numbers (51.68) but my MiniLM baseline is unverified, so the gain is a hypothesis; EmbeddingGemma: strongest reported quality and MRL, large cost | S (bge) / M (Gemma) | Low / Medium (license read, fp16 limit, prompts) |
| Decoding (all generative stages) | Prompt-lookup speculative decoding in the Rust loop, after grammar decoding | Fewer forward passes on extractive-heavy outputs; unmeasured | M | Low (greedy-equivalent by construction) |

### Benchmark plan (offline, no Gradle, no network, no device needed except the last row)

Data: the committed `tools/memory_training/aive-memory-corpus.zip` (from `MemoryDatasetGenerator`: rows with `input`, `expected`, `split`, `tags` such as `stage`, `regular|adversarial`, `class:*`, and `copy`). Use the `test` split plus every `adversarial` row; never the training rows.

1. **Fixed harness, one script, outside the app.** A Python or Rust runner using ONNX Runtime on CPU with fixed thread count, greedy decoding, and the same strict decoder rules as `StructuredMemoryMicroAgent` (re-implemented once; compare to the Rust `decode`). It reuses the notebooks' scoring: `json_exact`, per-`class:` scores, the shortcut gates (copy, empty, constant). Output: one CSV row per (model, quantisation, decoding mode, stage, class).
2. **Generative candidates**: Qwen2.5-0.5B (control), Qwen3-0.6B, optionally Qwen3.5-0.8B and LFM2.5-350M (only after the loop supports their state). Each trained with the same LoRA recipe, rows and step budget, per clerk, and gated on the shipped quantisation. Axes: fp16 vs fp32-scale int8 vs int4 `MatMulNBits`; free decoding vs grammar-constrained; with and without prompt-lookup speculation. Metrics: `json_exact`, JSON validity rate, per-class score, shortcut-gate pass, tokens per second, forwards per answer, peak RSS, bytes on disk.
3. **Encoder candidates** (Salience, Category, Sectioner, taggers): MiniLM-L6, bge-small, and one 17 to 32M model (for example the Ettin sizes listed in `tools/decision_training`), one head per task, same splits; metric is agreement with the engine's label per class, versus the generative clerk on the same rows, plus latency and size. Gate with the same shortcut gates.
4. **Embedding candidates** (MiniLM control, bge-small, arctic-embed-s, EmbeddingGemma at 768/256/128): (a) pair relatedness from the corpus's condense versus keep-apart clusters: ROC-AUC and the best cosine threshold per model; (b) recall@10 of the repo's `BinaryVectorIndex` shortlist plus exact re-score against the exact index, per model and truncation, at 5,000 and 50,000 vectors (the `VectorIndexTest` setup); (c) throughput and RSS; (d) a small multilingual set only if the owner wants multilingual.
5. **Teacher check** (summary stages): relabel 200 test packets with a larger model, have the engine's validators accept or reject, and compare to the rules' labels by a blind human read of 50 pairs. This decides whether teacher distillation is worth the run.
6. **Phone run** (the only non-offline step): the winning two configurations on one mid-range Android phone, 100 rows each, cold and warm, recording latency, RSS and thermal status. Not done; no device was used for this document.

Decision rule suggested (overrulable): adopt a candidate only if it matches the control on `json_exact` and every class gate, is not worse on the shortcut gates, and wins on one of size, latency or validity rate by a margin the owner names.

### What to try first

1. The quantisation fix on the existing base (no new model, unblocks the whole line).
2. Grammar-constrained decoding with llguidance on the Summary Synthesizer, same weights: the cheapest way to cure the "own schema" failure and to measure how much of the problem is decoding rather than the model.
3. Qwen3-0.6B against Qwen2.5-0.5B on the Summary Synthesizer with the same recipe.
4. Encoder heads for Salience and Category (smallest, most certain win), then bge-small as the embedding A/B.

## 5. Defaults chosen here (overrulable)

- Apache-2.0 or MIT only for anything shipped without a legal read; `lfm1.0` and the Gemma terms are "read first".
- A model is adopted on the repo's own corpus and gates, not on public benchmark tables.
- Qwen-family bases first, because the loop, tokenizer and template are built for them.
- 384-d embedders before 768-d ones, because the index layout and binary vector size stay unchanged.
- No code or catalog change follows from this document until the owner picks.

## 6. What I could not confirm

- A verified MTEB figure for the app's current MiniLM, and its exact checkpoint.
- The `lfm1.0` and Gemma license terms, and nomic-embed-text-v1.5's figures.
- Which quantised variants and sizes the Qwen3.5 and LFM2.5 ONNX repos hold, and how the Qwen3.5 DeltaNet state appears in the ONNX graph.
- Whether ONNX Runtime has a built-in speculative decoding path, llguidance's binary size and licence on Android, GLiNER2 ONNX export, Granite Nano ONNX builds.
- Independent (non-vendor) quality numbers for these small models on short structured tasks; the roundup articles found were mixed in quality and I did not rely on them for any number above.
- Llama 3.2 1B, Phi and Ministral were not researched.
