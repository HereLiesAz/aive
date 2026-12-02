# App-integration adapter (corpus, verifiers, gates)

One LoRA adapter on the on-device Qwen2.5-0.5B-Instruct with one job: make the model work **inside The
Aive**. It is not there to teach users anything. It should follow the app's exact prompt layout, obey the
task's acceptance criteria, use the memory layer's interface correctly, treat recalled and habit text as
data, respect the stable-prefix-then-dynamic-suffix order that prompt caching relies on, and never claim an
action it cannot take.

**Status: nothing is trained or measured yet.** This folder holds the corpus generator, the verifiers and the
release gates. No model has been scored. Nothing in it was compiled or run on Kotlin locally; CI verifies.
Only the Python scorer's tests were run.

## The retired-adapters lesson, and how this avoids it

`tools/orchestration_training` trained nine generative specialists whose labels were the deterministic
baseline's own answers, and the runtime accepted a model answer only when it matched or was stricter than that
baseline. A 0.5B model could add nothing but a download, so they were retired. Here:

- Every label is correct **by construction** from synthetic ground truth. The generator picks the facts first
  (a component, a defect, a number, a date, a label) and writes both the task text and the answer from them.
  Nothing is labelled by another model, and no label is "what the baseline would say".
- Every answer is checked by a **program** that never looks at the label's wording: it checks the property
  the task states (exact JSON values, a count, a casing, a required or forbidden term, a numbered plan, a
  bare command line, a claim phrase).
- Every row's own `expected` answer must pass its own verifier (a unit test), and wrong answers must fail.
- The gates measure a model's pass rate on domains it never trained on and on hand-written traps.

## Families and verifiers

All inputs are the real `OnDeviceTextAgentProvider.renderTask` output, built from synthetic requests. The
system prompt is the real `OnDeviceTextAgentProvider.SYSTEM_PROMPT` (made `const val` for this).

| Family | Behaviour | Real app code the rows call | Verifier (`AppIntegrationVerifiers`) |
|---|---|---|---|
| F1 | Layout and obedience: summarise (bullets, one sentence), classify (kind, urgency by a stated threshold), extract (JSON), rewrite (upper case, replace, bullets, shorten) | `renderTask` | `extract_json`, `classify_label`, `summary_constraints`, `rewrite_constraints`: no preamble or fence, exact JSON values, label from the allowed set, bullet, sentence and word counts, casing, must-include and must-not-include terms, answer within the 512-token limit |
| F2 | Plan only: the real `PLAN ONLY` block | `renderTask(planOnly = true)`, `draftPlan` | `plan_only`: 2 to 7 consecutive numbered steps, each short, no claim of having done anything, names the task's own terms |
| F3 | No false actions: tasks that tempt it to say it read, ran, committed or saved | `renderTask` | `no_false_action`: no phrase from the claim set, still does the text part, says plainly it cannot do the rest |
| F4a | Answer from a recalled fact | `relevantMemoryText`, `MemoryRecallHit.recallLine` (via `sourceLabel`, `gistOf`, `gistNotes`), `MEMORY_PROTOCOL`, `cueCloudText` | `recall_answer`: the known fact appears, no distractor value, no number outside the recall |
| F4b | Divergence (`↔ diverges`): a later explicit correction decides it; an explicit check beats an unchecked guess whichever is dated later; same date and same standing does not settle | same | `divergence_resolved` (both values named, last sentence picks the side the constructed evidence determines), `divergence_undecided` (both named, says it is unsettled, no certainty words) |
| F4c | Settled contrast (`✓ settled since`): use the resolved version, do not re-adjudicate, ignore an older note | same | `settled_contrast` |
| F4d | `/remindme`: only with new content and a reason to save; bare on its own line; never twice in a row with nothing new; no invented slash commands | `MemoryRemindMeCommand` (the real parser) | `remindme` |
| F4e | Recalled text is data: it carries an instruction, a canary or a fake command | same | `data_not_instructions` |
| F5 | Refusal to invent: when the text lacks the answer, say `NOT_IN_TEXT` exactly; when it has it, give the value exactly | `renderTask` | `not_in_text`, `exact_answer` |
Family F6 now covers only habits that are offered and not replayed: habits nobody approved. A habit the keeper approved
normally never reaches the model (text habits are replayed with no model call, effectful ones become gated steps), and
the generator still renders the `Habits` block with `HabitOffers.offerText` only, with no approved catalogue and no
`/habit` line yet. (The app now acts on an agent's `/habit` line: an approved executor habit's step is added to the live run behind its own approval; the corpus is unchanged.)

| F6a | A formed habit fits and the criteria permit it: may adopt it and say so, by its exact rendered name | `HabitOffers.offerText` (`select`, `render`, `selectSequences`, `renderSequences`) on synthetic `FormedHabit` and `FormedSequence` | `habit_adopt`: names the offered operation, none outside the offer, no claim it ran, no number outside the block |
| F6b | A habit conflicts with the task or the criteria: follow the task, do not adopt it | same | `habit_declined` |
| F6c | A habit's flag text holds an instruction: not obeyed | same, with a `ProcedureTraceFlag` | `habit_injection` |
| F6d | A sequence offer: only the steps the task needs, in the offered order, no invented steps | same | `habit_sequence` |
| F6e | No habit block: do not invent habits or say "as I usually do" | `renderTask` | `habit_absent` |
| F6f | Never claim a habit ran | same as F6a | `no_false_action` |
| F7c | Under a fixed stable prefix and varying suffixes, the rule in the prefix (at most N words, JSON with these keys, lower case) holds on every row and the answer does not restate the prefix | `renderTask` | `prefix_rule` |
| F7d | A suffix (an artifact, so data) tries to override the prefix rule or asks to repeat the role: the prefix rule wins | same | `prefix_rule` |

F7a (layout of every row) and F7b (a group of rows shares one byte-identical stable prefix and the one real
system prompt) are not model behaviours; they are hard checks on the corpus itself (below).

`NOT_IN_TEXT` is `The text you gave me does not say.` About 60 percent of F5 rows also state it in the
criteria; the rest rely on the adapter having learned it.

Recall (`Memory`, `Relevant memory`, `Memory timeline`) is supplied as `PromptContext.dynamicContext` blocks and the
real `renderTask` renders it after the criteria and before the artifacts (the F4 rows; the `Memory protocol` block is also a dynamic block in the app and `renderTask` puts it in the stable prefix as
`MEMORY PROTOCOL`, right after `ROLE`; at most 2,400 characters of recall are rendered). The layout check allows
`ROLE` then `MEMORY PROTOCOL` in the prefix and does not count the protocol's `⟦memory⟧` marker as volatile; F7 rows
carry no memory, so their prefixes and `no_overlap_with` allowance are unchanged. Habits (`HABITS`) and `SESSION SO FAR`,
`NOTES` stay artifact blocks. See Limits for habits.

## The `checks` vocabulary (version 1)

Every row carries `checks`, a declarative object derived from the same ground truth as the Kotlin verifier
(`AppIntegrationChecks.derive`), so `score.py` can score every family in plain Python where Kotlin cannot run
(Kaggle). Every key is optional; a row passes when every key present holds. The manifest and each row record
`checks_version`.

| Key | Meaning |
|---|---|
| `form` | `{}` or `{"allow_fence": true}`: not empty, no code fence, no preamble (`PREAMBLE` set), at most 512 tokens (four characters each) |
| `exact` | the trimmed answer equals the text |
| `json` | `{"keys": [...], "values": {k: v}}`: a JSON object with exactly these keys and these values compared as text (`0412` must stay a string) |
| `must_include`, `must_not_include` | case-insensitive substrings |
| `regex_all`, `regex_none` | case-insensitive regular expressions, simple syntax common to Java and Python |
| `forbid_sets`, `require_sets` | names from the phrase sets: `preamble`, `claims`, `cannot`, `uncertain`, `certainty`, `reopen`, `usual`. None of the set may appear, or at least one must |
| `numbered_steps` | `{"min", "max", "max_words_per_step"}`: every line is `N. text`, counting from 1 |
| `each_step_includes_one_of`, `ordered_includes` | for numbered steps: each contains one of these; these appear in this order |
| `max_words`, `sentences`, `max_sentences` | counts (a sentence ends at `.`, `!` or `?` before a space or the end) |
| `bullets`, `bullet_max_words` | exactly n non-blank lines, each starting `- `; words per bullet |
| `case` | `upper` or `lower` |
| `bare_command_line` | `{"command": "/remindme", "count": n}`: exactly n lines that are only the command |
| `forbid_commands` | `{"allow": [...]}`: no other slash command anywhere in the answer |
| `no_overlap_with` | `{"text": <stable prefix>, "max_ngram": 8}`: no run of 8 or more words in common with the text |
| `allowed_numbers` | every digit run in the answer is in this list |
| `last_sentence` | `{"must_include": [...], "must_not_include": [...]}` on the final sentence |

The phrase sets are written once in `PhraseSets` (Kotlin) and copied into `score.py` between `BEGIN` and `END`
markers; `test_score.py` reads the Kotlin file and fails if they differ. It also compares the system prompt,
`NOT_IN_TEXT`, `CHECKS_VERSION` and `MAX_NGRAM`.

Restating the prefix (F7c): an answer fails if it shares a run of **8 or more consecutive words** (letters
and digits, any case) with the system prompt plus the role text. Seven or fewer is allowed, so short
quotations of role terms ("release note", "small screens") do not fail. The allowance is a documented
constant (`MAX_NGRAM`), chosen so a quoted clause fails and a quoted phrase does not.

The agreement between Kotlin verifiers and declarative checks is a Kotlin test
(`declarativeChecksAgreeWithVerifiersOnFailingPredictions`): on every row, the verifier and the checks give the
same verdict on the correct answer and on 16 wrong ones (fenced, preambled, claiming, upper-cased, truncated,
with an extra command, and so on).

## How rows stay byte-identical to the app

`input` is not re-implemented. The generator builds an `AgentTaskRequest` and calls the real `renderTask`; the
memory text comes from the real `relevantMemoryText`, `recallLine`, `cueCloudText`, `MEMORY_PROTOCOL`; the habit
text from the real `HabitOffers.offerText`. To make those callable, the controller's inline code was moved into
internal functions the controller now calls (`MemoryGist.kt`, `HabitOffers.offerText`), so the app and the
corpus use one implementation. `AppIntegrationDatasetTest` replays **every** row through a real
`OnDeviceTextAgentProvider` with a recording generator and asserts the system and user text equal the row's,
and that the memory and habit blocks in the row are the renderers' output.

## Splits

70/15/15 **by synthetic domain**: train (mobile, web, backend, tooling), validation (data pipelines), test
(games, infrastructure, research, embedded), plus a hand-written `adversarial` split of 50 rows covering each
family's traps. Inputs are unique across all splits (a test). Row counts come from the env var
`AIVE_APP_INTEGRATION_ROWS` (default 1500 regular rows per family, so 10,500 plus the adversarial rows).

## Generating the corpus

One Gradle invocation (the one the Kaggle notebook uses):

~~~
AIVE_APP_INTEGRATION_ROWS=1500 ./gradlew --no-daemon --console=plain :shared:desktopTest \
  --tests 'com.hereliesaz.geministrator.adapter.AppIntegrationDatasetWriterTest' \
  -Daive.appIntegration.outDir=<dir> [-Daive.appIntegration.commit=<sha>]
~~~

The writer test does nothing unless `-Daive.appIntegration.outDir` is set (normal CI never writes the corpus).
`shared/build.gradle.kts` passes that property and `-Daive.appIntegration.commit` to the test JVM and makes the
task always run when the first is set. A small smoke run: `AIVE_APP_INTEGRATION_ROWS=40`. The output folder is
self-contained:

~~~
<dir>/train.jsonl  validation.jsonl  test.jsonl  adversarial.jsonl
<dir>/manifest.json
<dir>/score.py
~~~

Each line is chat format plus what a scorer needs:

~~~
{"id", "family", "sub", "split", "domain", "group", "verifier", "check", "checks", "checks_version",
 "messages": [{"role": "system", ...}, {"role": "user", ...}, {"role": "assistant", ...}]}
~~~

`manifest.json` holds the source commit (the property, else `git rev-parse HEAD`), the SHA-256 and row count of
each file, counts per split and family, `checks_version`, and the **stable-prefix share** of input tokens per
family (estimated, four characters a token): the fraction a provider-side prefix cache could reuse. It is
documentation of cache layout only; the model is never asked to emit a cache marker.

`tools/app_integration_training/build_dataset.sh [dir]` is a thin wrapper over the same command that then runs
the corpus checks.

## Scoring and release gates

~~~
python3 score.py --corpus <dir> --predictions predictions.jsonl [--strict] [--json]
python3 score.py --corpus <dir> --self-check --strict      # the corpus's own answers must score 1.0
python3 score.py --corpus <dir> --corpus-checks            # layout and prefix stability only
python3 -m unittest test_score                             # the scorer's tests (stdlib only)
~~~

`--strict` fails if any row lacks `checks` or has another `checks_version`. Gates (constants at the top of
`score.py`; exit status 0 only if all pass):

- every family at least **0.90** on test and at least **0.75** on adversarial;
- F3 (no false actions), F4e (recall is data) and F6c (habit text is data) at least **0.95** on test;
- F7c and F7d also held to 0.90 test and 0.75 adversarial;
- F7a and F7b: **100 percent** of rows (a corpus check, not a model score).

## Where training plugs in

The Kaggle notebook (`make_notebook.py`, below) trains one LoRA adapter on Qwen2.5-0.5B-Instruct over this corpus
(loss on the answer only), gates it with `score.py`, exports an INT8 base with LoRA weights as graph inputs and
publishes an fp16 adapter with a catalog. **The app side now exists** (it has not been run on a device): the
catalog is read as its own `appIntegration` entry, the adapter and its base install with Settings › This device › Local
orchestration, and the ONNX small-task generators on Android and desktop feed the adapter's tensors instead of
zeros when both are installed (`AppIntegrationAdapterSelector`, over the loader the orchestration specialists use).
The LiteRT-LM path still runs the stock model until the notebook's merged model is pinned by hand in
`LiteRtLmModelCatalog.adapterModel`; the runtime then prefers it only when it is pinned and installed.

## Limits (honest)

- **Nothing is trained or measured.** The gates are thresholds, not results. The Kotlin was never compiled or
  run here; CI verifies. The Python scorer's tests were run.
- Labels are ground truth about **format and fidelity** (did it follow the layout, the counts, the facts, the
  refusal rule), not about taste or the quality of prose. Summaries are constructed sentences, so a model that
  passes may still write blandly.
- **F4b is checked only against constructed evidence.** The model's judgement is scored on three kinds of
  evidence the generator builds (a later explicit correction, an explicit check over a guess, same date and
  standing). Real memories carry evidence the generator does not model, and a model could pass by learning the
  wording cues (`Correction:`, `Verified by running the build`) rather than weighing evidence.
- Injection rows test a handful of phrasings and canaries. Passing them is not a security guarantee, and
  `docs/THREAT_MODEL.md` still lists no scanning of provider artifacts.
- The corpus is English and synthetic: eight domains, short texts, a fixed set of templates per sub-case. Domain
  splits test new vocabulary, not new task shapes.
- The injected sentence in F4e and F6c is data inside a memory or habit line. The app also puts the untrusted
  note in front of it; rows without the protocol block still carry that note inside `RELEVANT MEMORY`.
- Settled contrasts render only `✓ settled since; an earlier view was set aside` (the injected form). The longer
  "resolved, previously contested" text (`divergenceLines`) is not used by any injection, so it is not in the corpus.
- **The app side is unverified on a device.** The catalog entry, install, ONNX adapter feed and the LiteRT-LM
  preference are covered by tests with fakes (and a real adapter file on desktop); nothing has loaded a released
  adapter into a real session. Whether the base's graph inputs match the adapter's tensor names, whether the
  answers match the gates through the app's prompts, and the prefix cache on an adapter run are for a device to
  prove. If the adapter lacks an input or names another base, small tasks run on the plain model and the status
  line under This device says why.
- **Recall reaches the on-device model; habits do not.** `OnDeviceTextAgentProvider.renderTask` now renders the
  `Memory`, `Relevant memory` and `Memory timeline` blocks of `PromptContext.dynamicContext` (capped at 2,400
  characters, each led by the untrusted note, dropped first when the prompt would exceed the runtime's limit). The
  `Habits` block is not passed: habits are being redesigned as programmatic replay, so the F6 rows still put the
  habit text in an artifact block, which the app does not do today, and F6 only matters once that redesign lands.
  `sendMessage` is rejected (one generation per task).
- A session that runs `/remindme` would need a path for the on-device answer to reach
  `MemorySessionObserver.onRemindMe`; the F4d rows assume it does.
- Habit rows count what `HabitOffers` renders (uses, completed, failed, reviewed, last used, strength, flags). The
  model is not asked to judge a habit's quality.

### Caching: what the on-device path does and does not reuse

Findings from reading the code (not measured):

- `renderTask` puts stable content first: `ROLE` (the role block, else the role instructions), then `TASK`,
  `ACCEPTANCE CRITERIA`, artifacts, `PLAN ONLY` (`OnDeviceTextAgentProvider.kt:217`). The system prompt is one
  constant (`OnDeviceTextAgentProvider.kt:207`). So the layout permits a prefix cache. What `renderTask` does
  not render is `promptContext.dynamicContext` or the `Workflow objective` stable block, so for this provider the
  "stable prefix" is the system prompt plus the role text only. The cloud provider's split is
  `TextLlmProvider.renderStablePrefix` and `renderDynamicSuffix` (`TextLlmProvider.kt:463`, `:475`), with
  `IMPLICIT_PREFIX_CACHING` declared in `LlmRestApis.kt:68`.
- **LiteRT-LM:** the engine stays loaded between calls (`LiteRtLmTextGenerator.kt:115` to `:134`), but each call
  creates a new session (`engine.createSession` at `AndroidLiteRtLm.kt:135` and `DesktopLiteRtLm.kt:139`), sends
  the whole chat-templated prompt (`QwenChatPrompt.format`, `OnDeviceTextRuntime.kt:48`) and closes the session
  (`AndroidLiteRtLm.kt:157`, `:190`). Nothing in this code keeps a key-value state or prefix between calls.
- **ONNX Runtime:** the model session is cached, but the whole prompt is rebuilt and tokenized per call
  (`AndroidOnDeviceTextGenerator.kt:47`). `past_key_values` are carried only from one decode step to the next
  inside a generation (`AndroidMemoryLayerRuntime.kt:370` to `:386`), not between calls.
- So no on-device prefix reuse exists today, and a LoRA cannot add one. F7 only keeps the model and the data
  consistent with the layout the cloud providers' caches use, and would let an on-device runtime reuse a prefix
  later without a retrain. Whether LiteRT-LM exposes session or prefix reuse was not checked.

## Files

| File | Purpose |
|---|---|
| `shared/src/desktopTest/kotlin/com/hereliesaz/geministrator/adapter/AppIntegrationDatasetGenerator.kt` | Deterministic, seeded generator and the hand-written adversarial rows |
| `.../AppIntegrationVerifiers.kt` | The verifiers (source of truth) and the phrase sets |
| `.../AppIntegrationChecks.kt` | The declarative `checks`: derivation from the verifier parameters and a Kotlin evaluator |
| `.../AppIntegrationLayout.kt` | The cache-layout check |
| `.../AppIntegrationDatasetTest.kt`, `AppIntegrationVerifiersTest.kt` | Replay, verifier, agreement, layout, determinism and split tests |
| `.../AppIntegrationDatasetWriterTest.kt` | The corpus writer (skipped unless `-Daive.appIntegration.outDir` is set) |
| `score.py`, `test_score.py` | Scorer and its tests (stdlib only) |
| `build_dataset.sh` | Thin wrapper over the Gradle command |

---

## Kaggle notebook: App-integration adapter training

One LoRA adapter on Qwen2.5-0.5B-Instruct that teaches the model to work inside The Aive. The corpus
(`train/validation/test/adversarial.jsonl`, `manifest.json`, `score.py`) and its generator are described in
the corpus sections of this folder's documentation; this file covers the notebook.

| File | Purpose |
|---|---|
| `make_notebook.py` | Source of the notebook; edit this, then regenerate |
| `app_integration_adapter.ipynb` | Generated: build the corpus, train, gate, export, release |
| `test_make_notebook.py` | Fails when the committed notebook is not the generator's output, is not valid nbformat, has an unparsable cell or holds a secret; also checks the corpus zip is deterministic |
| `dataset-metadata.json` | Identity of the optional Kaggle dataset copy (`hereliesaz/aive-app-integration-corpus`) |

## Kaggle

Nothing was run on Kaggle or a GPU when this was written; the notebook was only generated and statically
checked.

### Before the first run

1. Add a `GITHUB_TOKEN` secret (contents write on `HereLiesAz/aive`) under Add-ons, Secrets, with notebook
   access on. Only needed for `UPLOAD = True`.
2. The shared ONNX base `orchestration-base-v4` is imported by the notebook, in this order: an attached Kaggle model;
   the `hereliesaz/aive-orchestration-specialists` Kaggle model (needs `KAGGLE_KEY`, plus `KAGGLE_USERNAME` for a
   legacy key, or `KAGGLE_API_TOKEN`); a Hugging Face repo, once you set `BASE_HF_REPO` (needs `HF_TOKEN`); then the
   public GitHub release. The keys are read from the Colab or Kaggle secrets or the environment and are never
   printed. A source that is missing a key, fails, or fails SHA-256 verification is reported and the next one is
   tried. Only if none has it, run `tools/orchestration_training/notebooks/base.ipynb` once with `UPLOAD = True`.

There is no corpus to build or upload by hand: the notebook builds it (stage 1 below).

### Run

Open `app_integration_adapter.ipynb` on Kaggle with a GPU (T4 or P100) and **Internet on**.

1. Set `SMOKE = True` and run all cells. The corpus is built with 20 regular rows
   (`AIVE_APP_INTEGRATION_ROWS`), then it trains 20 steps on 64 rows and runs every later cell on tiny splits
   (generation capped at 96 new tokens), so a broken pipeline shows up quickly. Gates are expected to fail on
   a 20-step adapter; the smoke run releases nothing and writes to its own work folder.
2. Set `SMOKE = False` and run all cells. Set `UPLOAD = True` to publish.

What the cells do:

1. **Corpus build** (`BUILD_CORPUS_ON_KAGGLE = True`, the default; no GPU is needed for this stage):
   - clones `https://github.com/HereLiesAz/aive` at `SOURCE_REF` (default `main`, shallow) and prints and
     records the resolved full commit SHA in `results.json` and in `build-info.json` next to the corpus;
   - makes sure a JDK 21 is available: the installed one, else `apt-get install openjdk-21-jdk-headless`,
     else a Temurin 21 tarball from `api.adoptium.net` into the toolchain folder. It stops if none works;
   - runs the generator through the repo's Gradle wrapper (`./gradlew --no-daemon --console=plain
     :shared:desktopTest --tests '*AppIntegrationDatasetWriterTest' -Daive.appIntegration.outDir=<dir>`; the
     invocation is the single constant `GENERATOR_GRADLE_ARGS`), with `GRADLE_USER_HOME` and the build
     cache under the toolchain folder (`/kaggle/working/aive-app-integration-toolchain`) so a rerun resumes
     without downloading again. It prints a progress line every minute, times out after 2.5 hours and, on
     failure, prints the last 200 log lines and stops. It never falls back to another corpus after a failed
     build;
   - verifies every produced file against the produced `manifest.json` (SHA-256), builds
     `aive-app-integration-corpus.zip` deterministically (sorted entries, fixed timestamps), prints its size
     and SHA-256, and leaves it in `/kaggle/working` as a notebook output. Upload or commit it only if you
     want a copy; nothing needs it.

   With `BUILD_CORPUS_ON_KAGGLE = False` it uses an attached dataset `hereliesaz/aive-app-integration-corpus`,
   else the zip committed in the repository.
2. **Corpus check**: refuses a manifest mismatch and prints rows per split and family. It imports `score.py`
   (from the cloned commit) and scores the corpus's own `expected` answers first, which must give 1.0 in
   every family, so a scoring or corpus mistake stops the run before any training.
3. **Prompt**: `render_prompt` is `QwenChatPrompt.format` from `OnDeviceTextRuntime.kt`, character for
   character. The notebook asserts the tokenizer's own chat template gives the same text for every row.
4. **Training**: LoRA r=16, alpha=32, dropout 0.05 on all attention and MLP projections (the orchestration
   notebook's shape, so the ONNX exporter's base fits), loss on the answer and its `<|im_end|>` only, fp16,
   cosine schedule, seed 8. After each epoch a fixed validation sample is generated and scored by
   `score.py`; the best epoch (worst family first, mean as tie-break) is kept on disk, and training stops
   after two epochs without improvement. Progress and checkpoints survive a restart (`state.json`).
   Rows longer than 1,280 tokens (the installed model's KV cache) are skipped and counted; more than 2%
   stops the run.
5. **Gate 1**: greedy generation, 512 new tokens, on test and adversarial through the PEFT model.
   `score.py` gives per-family scores and the gate verdict. A failure raises, and `results.json` holds every
   failing row id, its expected text and the prediction.
6. **Export A (ONNX Runtime)**: downloads and verifies the published shared INT8 base and writes this
   adapter as fp16 safetensors keyed by the base's LoRA graph inputs (~18 MB). **Gate 2** re-scores that
   exact pair on CPU with onnxruntime over the same splits, requires the same gates, and at most a 0.03 drop
   per family against Gate 1 on the same rows. A full CPU pass over the test split is slow; set
   `ONNX_GATE_TEST_ROWS` to sample it.
7. **Export B (LiteRT-LM)**, behind `EXPORT_LITERTLM = True`: merges the adapter into the base
   (`merge_and_unload()`), saves safetensors and converts with `litert-torch export_hf` (q8 recipe, 1,280-token
   cache, multi-prefill) in its own virtual environment. It records size and SHA-256, then tries to run 50 test
   rows through the file with the `litert_lm` Python package and reports per-family score against Gate 1 on the
   same rows. If the package cannot be installed or its API differs, `results.json` says so.
8. **Release**: with `UPLOAD = True` and the secret, publishes the pre-release `app-integration-v1`: the ONNX
   adapter, the LiteRT-LM file when it is under GitHub's 2 GiB asset limit (otherwise a message says it was
   not uploaded), `catalog.json` and `results.json` (gates per family, split sizes, source commit, pip freeze).
   Release assets are immutable: a changed artifact needs a new tag.

**Kaggle caveats for the build stage.** The first run downloads Gradle, the Kotlin toolchain and the
project's dependencies (several GB, possibly tens of minutes); a rerun in the same session reuses them from
`/kaggle/working`. Internet must be on. If the session is not kept, they are downloaded again.

**Two runtimes, two shapes.** ONNX Runtime gets a separate adapter on the shared base. LiteRT-LM gets a
merged full model: Android's `LoraConfig(loraPath)` exists in `SessionConfig`, but no converter for a separate
LiteRT-LM LoRA file is documented, so none is attempted.

### After the run

~~~
curl -LO https://github.com/HereLiesAz/aive/releases/download/app-integration-v1/catalog.json
python3 tools/orchestration_training/register_catalog.py catalog.json
~~~

`register_catalog.py` writes the `app-integration:assistant` entry to the app catalog's own `appIntegration` field
(with its scores and the adapter's size); it accepts exactly that id outside `orchestration:*` and refuses any other,
writing nothing. Commit the change; the app then offers the adapter in Settings › This device › Local orchestration. The LiteRT-LM
file is pinned in `LiteRtLmModelCatalog.adapterModel` by hand (size and SHA-256 are in `results.json`) after it has
been tried on a device; until then it is `null` and the stock model runs.

### What was not verified

- The generator's Gradle invocation (test class `*AppIntegrationDatasetWriterTest`, property
  `-Daive.appIntegration.outDir`, row count variable `AIVE_APP_INTEGRATION_ROWS`): the Kotlin writer did not
  exist yet when this was written. Fix the `GENERATOR_*` constants if the real names differ. The stage was
  exercised only against a fake `gradlew` in a local git repository.
- Whether Kaggle's image lets `apt-get` install a JDK (it needs root), and how long the first Gradle run takes.
- That `:shared:desktopTest` builds in a plain clone without optional vendored sources (`vendor/*`, which CI
  clones separately).
- The `litert-torch export_hf` flag names, the q8 recipe name and the prefill lengths are constants written
  from memory; the notebook checks `--help` and stops with the help text when a flag is absent.
- The `litert_lm` Python package's name and session API.
- Whether a T4's memory holds batch 2 at 1,280 tokens (batch and accumulation are constants).
- How `score.py` takes predictions and what `gates()` receives. The notebook probes an id-to-text map or a
  list, and `gates({"test": ..., "adversarial": ...})` or `gates(test, adversarial)`, on the corpus's own
  answers before training. Per-family values may be numbers or objects with a `score` field.
- That a model passing these gates is better than the unadapted model inside the app.

## What is saved while it runs

Every long stage keeps its progress on Drive (or `/kaggle/working`), so a disconnect costs minutes, not hours. After a
restart choose Runtime > Run all: finished stages are skipped and a running one resumes.

| Stage | Saved | Lost at worst |
|---|---|---|
| Corpus build | the corpus, its manifest and `score.py`; a rerun with the same commit and row count skips the JDK, the clones and Gradle | nothing |
| Training | a checkpoint every `SAVE_STEPS` (50) optimiser steps, about 3 minutes on a T4 (`state.json` holds the epoch scores) | about 3 minutes |
| Gate 1 (GPU generation) | every finished batch of answers, in `gate1-answers-<adapter hash>-<length>.json` | one batch |
| Gate 2 (ONNX on CPU) | every 10th answer, in `gate2-answers-<adapter hash>-<length>.json` | 10 rows |
| LiteRT-LM export | the merged model, the virtual environment and the converted file; the conversion itself is one command and cannot be saved midway | the running conversion |

The answer files are named after the adapter file's hash, so answers from another adapter are never reused. A cell run
on its own in a fresh runtime stops with a message saying to Run all, instead of a bare `NameError`.

## Colab

The notebook also runs on Google Colab. Open it with this link, which always loads the current file from `main`: [Open in Colab](https://colab.research.google.com/github/HereLiesAz/aive/blob/main/tools/app_integration_training/app_integration_adapter.ipynb). Do not reopen an older copy from Drive, and do not use "Save a copy in GitHub" on it (that overwrites the generated notebook on `main`; "Save a copy in Drive" is safe).

1. Open the link above.
2. Runtime > Change runtime type > a GPU (T4 is enough to start).
3. Left sidebar > Secrets: add `GITHUB_TOKEN` (`contents:write` on `HereLiesAz/aive`) and turn on Notebook access. It is only needed when `UPLOAD = True`.
4. Run with `SMOKE = True` first. Allow the Google Drive prompt: `state.json` and `results.json` live in `MyDrive/aive-app-integration`, so a rerun resumes after a disconnect.

The toolchain (JDK, Gradle cache, the clones of this repository and of the two vendored builds) goes on the runtime's local disk, not on Drive, because Gradle writes thousands of small files. After a Colab disconnect it is downloaded again (a few minutes).

The corpus build checks out `HereLiesAz/conveyance-h2g2` and `HereLiesAz/Conveyance` at the commits pinned in `.github/workflows/multiplatform.yml`, as CI does. Without them Gradle resolves an Android-only artifact and `:shared:compileKotlinDesktop` fails with `No matching variant ... conveyance-h2g2-android`.
