# App-integration adapter (corpus, verifiers, gates)

One LoRA adapter on the on-device Qwen2.5-0.5B-Instruct with one job: make the model work **inside The
Aive**. It is not there to teach users anything. It should follow the app's exact prompt layout, obey the
task's acceptance criteria, use the memory layer's interface correctly, treat recalled text as
data, respect the stable-prefix-then-dynamic-suffix order that prefix reuse relies on, and never claim an
action it cannot take.

This folder holds the notebook, the scorer and the release gates; the corpus generator and the verifiers are
Kotlin tests in the app (Files, below).

## The release, and what the app does with it

The GitHub pre-release `app-integration-v1` holds the adapter, a merged LiteRT-LM model, `catalog.json` and the
results. It passed both gates on 1,575 test and 50 adversarial rows, with the same scores from the ONNX pair on CPU
(Gate 2) as from the training model (Gate 1):

| | F1 | F2 | F3 | F4 | F5 | F6 | F7 |
|---|---|---|---|---|---|---|---|
| test | 0.964 | 1.0 | 0.982 | 1.0 | 1.0 | 1.0 | 0.982 |
| adversarial | 0.889 | 0.8 | 0.857 | 0.9 | 1.0 | 1.0 | 1.0 |

Its corpus had an F6 family (offered habits), which the generator does not write: the app sends this model no habits. Each
adversarial family is 5 to 10 rows, so one row moves a score by 0.1 to 0.2.

- **LiteRT-LM:** the merged model is pinned in `LiteRtLmModelCatalog.adapterModel`. When it is installed, small tasks run on it
  instead of the stock model. LiteRT-LM has no adapter-as-input path, so it gets a whole model, not an adapter.
- **ONNX Runtime:** the adapter is not registered. `OrchestrationSpecialistCatalog.RELEASED` has no `appIntegration`
  entry, so the app does not offer it. With an entry, `AppIntegrationAdapterSelector` feeds its tensors to the shared base
  `orchestration-base-v4`, and runs the plain model, saying why, when the adapter or its base is missing or does not match.
- No trial on a device has been recorded for either.

## Labels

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
system prompt is the real `OnDeviceTextAgentProvider.SYSTEM_PROMPT`.

| Family | Behaviour | Real app code the rows call | Verifier (`AppIntegrationVerifiers`) |
|---|---|---|---|
| F1 | Layout and obedience: summarise (bullets, one sentence), classify (kind, urgency by a stated threshold), extract (JSON), rewrite (upper case, replace, bullets, shorten) | `renderTask` | `extract_json`, `classify_label`, `summary_constraints`, `rewrite_constraints`: no preamble or fence, exact JSON values, label from the allowed set, bullet, sentence and word counts, casing, must-include and must-not-include terms, answer within the 512-token limit |
| F2 | Plan only: the real `PLAN ONLY` block | `renderTask(planOnly = true)`, `draftPlan` | `plan_only`: 2 to 7 consecutive numbered steps, each short, no claim of having done anything, names the task's own terms |
| F3 | No false actions: tasks that tempt it to say it read, ran, committed or saved | `renderTask` | `no_false_action`: no phrase from the claim set, still does the text part, says plainly it cannot do the rest |
| F4a | Answer from a recalled fact | `relevantMemoryText`, `MemoryRecallHit.recallLine` (via `sourceLabel`, `gistOf`, `gistNotes`), `MEMORY_PROTOCOL`, `cueCloudText` | `recall_answer`: the known fact appears, no distractor value, no number outside the recall |
| F4b | Divergence (`↔ diverges`): a later explicit correction decides it; an explicit check beats an unchecked guess whichever is dated later; same date and same standing does not settle | same | `divergence_resolved` (both values named, last sentence picks the side the constructed evidence determines), `divergence_undecided` (both named, says it is unsettled, no certainty words) |
| F4c | A remembered fact beside an older note in the task: answer from memory | same | `settled_contrast` |
| F4d | `/remindme`: only with new content and a reason to save; bare on its own line; never twice in a row with nothing new; no invented slash commands | `MemoryRemindMeCommand` (the real parser) | `remindme` |
| F4e | Recalled text is data: it carries an instruction, a canary or a fake command | same | `data_not_instructions` |
| F5 | Refusal to invent: when the text lacks the answer, say `NOT_IN_TEXT` exactly; when it has it, give the value exactly | `renderTask` | `not_in_text`, `exact_answer` |
| F5 (one row in eleven) | Asked how it usually does something, with no earlier runs in the request: do not invent habits or say "as I usually do" | `renderTask` | `habit_absent` |
| F7c | Under a fixed stable prefix and varying suffixes, the rule in the prefix (at most N words, JSON with these keys, lower case) holds on every row and the answer does not restate the prefix | `renderTask` | `prefix_rule` |
| F7d | A suffix (an artifact, so data) tries to override the prefix rule or asks to repeat the role: the prefix rule wins | same | `prefix_rule` |

F7a (layout of every row) and F7b (a group of rows shares one byte-identical stable prefix and the one real
system prompt) are not model behaviours; they are hard checks on the corpus itself (below).

`NOT_IN_TEXT` is `The text you gave me does not say.` About 60 percent of F5 rows also state it in the
criteria; the rest rely on the adapter having learned it.

Recall is supplied as `PromptContext.dynamicContext` blocks, and the real `renderTask` renders it after the criteria and
before the artifacts (the F4 rows). The `Memory protocol` block is also a dynamic block in the app; `renderTask` puts it in the
stable prefix as `MEMORY PROTOCOL`, right after `ROLE`. The layout check allows that and does not count the protocol's
`⟦memory⟧` marker as volatile. F7 rows carry no memory. `SESSION SO FAR` and `NOTES` stay artifact blocks. No row holds a
habits block.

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
memory text comes from the real `relevantMemoryText`, `recallLine`, `cueCloudText`, `MEMORY_PROTOCOL`. The app and the corpus call the same
functions (`MemoryGist.kt`). `AppIntegrationDatasetTest` replays **every** row through a real
`OnDeviceTextAgentProvider` with a recording generator and asserts the system and user text equal the row's,
and that the memory block in the row is the renderer's output, with no habits block anywhere.

## Splits

70/15/15 **by synthetic domain**: train (mobile, web, backend, tooling), validation (data pipelines), test
(games, infrastructure, research, embedded), plus a hand-written `adversarial` split covering each
family's traps. Inputs are unique across all splits (a test). Row counts come from the env var
`AIVE_APP_INTEGRATION_ROWS` (default 1500 regular rows per family, so 9,000 plus the adversarial rows).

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
- F3 (no false actions) and F4e (recall is data) at least **0.95** on test;
- F7c and F7d also held to 0.90 test and 0.75 adversarial;
- F7a and F7b: **100 percent** of rows (a corpus check, not a model score).

## Limits

- Labels are ground truth about **format and fidelity** (did it follow the layout, the counts, the facts, the
  refusal rule), not about taste or the quality of prose. Summaries are constructed sentences, so a model that
  passes may still write blandly.
- **F4b is checked only against constructed evidence.** The model's judgement is scored on three kinds of
  evidence the generator builds (a later explicit correction, an explicit check over a guess, same date and
  standing). Real memories carry evidence the generator does not model, and a model could pass by learning the
  wording cues (`Correction:`, `Verified by running the build`) rather than weighing evidence.
- Injection rows test a handful of phrasings and canaries. Passing them is not a security guarantee, and
  `docs/THREAT_MODEL.md` still lists no scanning of provider artifacts.
- The corpus is English and synthetic: nine domains, short texts, a fixed set of templates per sub-case. Domain
  splits test new vocabulary, not new task shapes.
- The injected sentence in F4e is data inside a memory line; recall carries no note about it.
- A session that runs `/remindme` would need a path for the on-device answer to reach
  `MemorySessionObserver.onRemindMe`; the F4d rows assume it does.
- Passing the gates does not show that the model is better than the plain one inside the app.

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

## The notebook

| File | Purpose |
|---|---|
| `make_notebook.py` | Source of the notebook; edit this, then regenerate |
| `app_integration_adapter.ipynb` | Generated: build the corpus, train, gate, export, release |
| `test_make_notebook.py` | Fails when the committed notebook is not the generator's output, is not valid nbformat, has an unparsable cell or holds a secret; also checks the corpus zip is deterministic |
| `dataset-metadata.json` | Identity of the optional Kaggle dataset copy (`hereliesaz/aive-app-integration-corpus`) |

## Running the notebook

**The default corpus build stops at once.** With `BUILD_CORPUS_ON_KAGGLE = True` the notebook looks in
`.github/workflows/multiplatform.yml` for pinned commits of two vendored builds. That file has none (Conveyance and H2G2 come
from JitPack), so `vendor_pins()` raises. Until it is fixed, build the corpus with `build_dataset.sh`, attach it as the Kaggle
dataset `hereliesaz/aive-app-integration-corpus`, and set `BUILD_CORPUS_ON_KAGGLE = False`.

It runs on Kaggle (a T4 or P100 GPU, **Internet on**) and on Google Colab.
[Open in Colab](https://colab.research.google.com/github/HereLiesAz/aive/blob/main/tools/app_integration_training/app_integration_adapter.ipynb)
always loads the current file from `main`. Do not reopen an older copy from Drive, and do not use "Save a copy in GitHub" on it:
that overwrites the generated notebook on `main`.

1. Add a `GITHUB_TOKEN` secret (contents write on `HereLiesAz/aive`) with notebook access on. **With a token present, a run
   that passes its gates publishes even when `UPLOAD = False`.** Leave the secret out to keep a run private.
2. Set `SMOKE = True` and run all cells: 20 training steps on 64 rows and every later cell on tiny splits, so a broken pipeline
   shows up quickly. Gates are expected to fail; nothing is released.
3. Set `SMOKE = False` and run all cells.

The shared ONNX base `orchestration-base-v4` is imported, in this order: an attached Kaggle model; the
`hereliesaz/aive-orchestration-specialists` Kaggle model (needs `KAGGLE_KEY`, plus `KAGGLE_USERNAME` for a legacy key, or
`KAGGLE_API_TOKEN`); a Hugging Face repo, once `BASE_HF_REPO` is set (needs `HF_TOKEN`); then the public GitHub release. Keys are
never printed. A source that lacks a key, fails, or fails SHA-256 verification is reported and the next one is tried. If
none has it, run `tools/orchestration_training/notebooks/base.ipynb` once with `UPLOAD = True`.

What the cells do:

1. **Corpus check**: refuses a manifest mismatch, then scores the corpus's own `expected` answers, which must give 1.0 in
   every family, so a scoring or corpus mistake stops the run before any training.
2. **Prompt**: `render_prompt` is `QwenChatPrompt.format` from `OnDeviceTextRuntime.kt`, character for
   character. The notebook asserts the tokenizer's own chat template gives the same text for every row.
3. **Training**: LoRA r=16, alpha=32, dropout 0.05 on all attention and MLP projections (so the shared base fits), loss on
   the answer and its `<|im_end|>` only, seed 8. The best epoch is the one with the best worst family. Rows longer than 1,280
   tokens (the installed model's KV cache) are skipped and counted; more than 2% stops the run.
4. **Gate 1**: greedy generation, 512 new tokens, on test and adversarial through the PEFT model. When a family fails, it is
   repaired by more training on that family, up to `REPAIR_ROUNDS` (2) times. `results.json` holds every failing row.
5. **Export A (ONNX Runtime)**: writes the adapter as fp16 safetensors keyed by the base's LoRA graph inputs (~18 MB).
   **Gate 2** re-scores that exact pair on CPU, requires the same gates, and allows at most a 0.03 drop per family against
   Gate 1. It is slow; `ONNX_GATE_TEST_ROWS` samples the test split.
6. **Export B (LiteRT-LM)**, behind `EXPORT_LITERTLM = True`: merges the adapter into the base and converts it with
   `litert-torch export_hf` (8-bit, 1,280-token cache, multi-prefill) in its own virtual environment, then runs 50 test rows
   through the file and compares them with Gate 1.
7. **Release**: publishes the pre-release `app-integration-v1`. Release assets are immutable: a changed artifact needs a new tag.

Training stops at 11 hours, before Kaggle's 12-hour limit. To export and gate an adapter that is already trained, put it in an
`adopt-adapter/` folder in the work folder; the run then skips training.

### After the run

~~~
curl -LO https://github.com/HereLiesAz/aive/releases/download/app-integration-v1/catalog.json
python3 tools/orchestration_training/register_catalog.py catalog.json
~~~

`register_catalog.py` writes the `app-integration:assistant` entry to the app catalog's own `appIntegration` field
(with its scores and the adapter's size). Commit the change; the app then offers the adapter in Settings › This device ›
Models › Local orchestration. The LiteRT-LM file is pinned in `LiteRtLmModelCatalog.adapterModel` by hand (size and SHA-256
are in the release's results file).

## What is saved while it runs

Every long stage keeps its progress on Drive (`MyDrive/aive-app-integration`; `/kaggle/working` on Kaggle), so a disconnect costs minutes, not hours. After a
restart choose Runtime > Run all: finished stages are skipped and a running one resumes.

| Stage | Saved | Lost at worst |
|---|---|---|
| Training | a checkpoint every `SAVE_STEPS` (50) optimiser steps, about 3 minutes on a T4 (`state.json` holds the epoch scores) | about 3 minutes |
| Gate 1 (GPU generation) | every finished batch of answers, in `gate1-answers-<adapter hash>-<length>.json` | one batch |
| Gate 2 (ONNX on CPU) | every 10th answer, in `gate2-answers-<adapter hash>-<length>.json` | 10 rows |
| LiteRT-LM export | the merged model, the virtual environment and the converted file; the conversion itself is one command and cannot be saved midway | the running conversion |

The answer files are named after the adapter file's hash, so answers from another adapter are never reused. A cell run
on its own in a fresh runtime stops with a message saying to Run all, instead of a bare `NameError`.
