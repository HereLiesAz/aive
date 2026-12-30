# Training the small models

**There is a corpus builder, a trainer for refinement levels, a trainer for accepted and rejected steps and a release step, and
no trained or released model.** The trainers' torch paths and the notebook have never been run; the readiness checks, scoring,
baselines, dry runs and the package writer have tests. Sections 1 to 5 are the refinement levels, 6 the steps, 7 the release.

A refinement ladder ([COMPOUND_INFERENCE.md](../../docs/architecture/COMPOUND_INFERENCE.md#refinement-ladder))
works a task coarse to fine, one gated level at a time. The idea here is one small specialist per level
on a shared base (a LoRA adapter each, as the memory clerks and orchestration utilities are), each
trained to produce the structure of its level and to build on the structure the level above gave it.

| File | Purpose |
|---|---|
| `build_corpus.py` | Turns an exported ladder dataset into per-level corpora, configs and an immutable manifest |
| `test_build_corpus.py` | Its tests (`python3 -m unittest discover -s tools/refinement_training -p 'test_*.py'`) |
| `make_notebook.py` | Writes [`aive_refinement_levels.ipynb`](../../aive_refinement_levels.ipynb) at the repository root, which joins the saved files, builds the corpus and trains what is ready on Kaggle or Colab; edit it, never the notebook |
| `test_make_notebook.py` | Its tests |
| `train_level.py` | Trains one level's LoRA adapter and judges it against the shortcut baselines; `--dry-run` checks readiness and prints the baselines to beat without loading a model |
| `test_train_level.py` | Its tests (readiness, scoring, baselines, the noise margin) |
| `train_steps.py` | Trains one model on accepted and rejected steps and judges it on held-out ones; `--dry-run` as above |
| `test_train_steps.py` | Its tests, and those of the step corpus |
| `package_model.py` | Merges a trained adapter into its base, and writes a passed model's Store package |
| `test_package_model.py` | Its tests |

## 1. Where the data comes from

Real ladder runs, not a generator. With **Settings › This device › Diagnostics and sharing › Keep training examples** on (off by default; see
[privacy](../../docs/PRIVACY.md#training-examples-off-by-default)), the app records each finished
level (`LadderDatasetRecord`: the objective as the agent was given it, its answer, whether the answer
fits `aive.ladder.level.v1` and refines the level above, and its gate's verdict) and how each ladder ended.
**Save examples** beside the switch writes this builder's input. The app keeps only its newest 200 step and 200 level records, so save often; the
builder joins several files and counts an overlap once. Levels must be set `structured` for their
answers to count.

Because the data are real runs, a level's input is the **approved answer of the level above as that run
produced it**, not a gold one. A level model therefore trains on the same kind of input it will see at
inference, which is the exposure-bias problem of training a finer model on gold coarse structure.

## 2. Build

~~~
python3 tools/refinement_training/build_corpus.py --input saves/*.jsonl --out build/refinement-corpus
~~~

Per level N: `refinement-level-N.jsonl` (rows `id`, `input`, `expected`, `split`, `tags`, the shape of
`tools/orchestration_training`), `refinement-level-N.config.json` (`specialist_id`
`refinement:level-N`, base `Qwen/Qwen2.5-0.5B-Instruct`, gates), and `rejected.jsonl` (levels a gate
turned back; never trained on, kept to evaluate a gate model later). `manifest.json` records the source
hashes, per-file hashes, split counts and the shortcut rates, and says where the labels came from.

- `input` is JSON: `level`, `of`, `objective`, `coarser` (the approved answer above, or null at level 1).
- `expected` is the level's `aive.ladder.level.v1` document, canonical JSON.
- A row needs a parsed document that agrees with its record, `valid` (it refines the level above), an
  `approve` verdict, and an approved, valid level above it. A level whose gate said `reject` or `revise` is
  not a row.
- `split` is by ladder (70/15/15), so the levels of one ladder never straddle splits. Duplicate inputs
  are kept once.

## 3. Gates

`ready` in the manifest is true for a level only when it has at least `min_rows` (200) rows, a test
split, and `max(copy, constant)` shortcut rate at most `max_shortcut_rate` (0.2):

- **copy**: the rate at which repeating the level above verbatim is exactly right on test;
- **constant**: the rate at which the most common training answer is right;
- **empty**: not applicable (a level always writes something).

These exist because the nine orchestration specialists were retired: their labels equalled a
deterministic rule, so the model could only match it
([README](../orchestration_training/README.md)). A level specialist is worth training only if it beats
these baselines on held-out ladders by more than noise.

## 4. What is not done, and what the data cannot show

- **Labels are a reviewing agent's verdicts**, not an exact checker. A specialist trained on them learns
  what one reviewer approves. `outcome:` tags (the final verifier's verdict) help but are the same kind
  of label. Where the finest level yields `ProcedureStep`-shaped operations, `ProcedureStep` and
  `WorkflowGraphValidator` give an exact check; use them as the held-out gate before trusting a model.
- **No adversarial split.** Adversarial rows cannot be derived from runs; they must be written by hand.
- **No volume yet.** Hundreds of structured ladder runs are needed before any level is `ready`.
- **Not yet built:** a Kotlin catalog and
  installers (`OrchestrationSpecialistCatalog` allows only its own ids), and a comparison against the
  single-model ladder at equal cost, which decides whether one model per level helps at all.

## 5. Training one level

~~~
python3 tools/refinement_training/train_level.py --corpus build/refinement-corpus --level 2 --dry-run
python3 tools/refinement_training/train_level.py --corpus build/refinement-corpus --level 2 --out build/refinement-adapters
~~~

- A level the manifest does not call `ready` is refused (exit 2). `--allow-unready` trains it anyway and the
  result carries `ready: false`, so it can never read as a pass.
- It writes `refinement-level-N.result.json` beside the adapter: the model's exact-match rate on the
  held-out ladders, the **copy** and **constant** baselines on the same rows, the noise margin (two
  standard errors, at least one row), `beats_baselines`, `meets_min_test_score` and `passed`. Exit 0 only
  when passed, 1 when trained but not passed.
- **What would show it is wrong:** a level that trains to a high score but does not beat the best baseline by
  more than the margin (the labels are a rule it learned); a `passed` level whose answers fail
  `ProcedureStep` or `WorkflowGraphValidator` when the finest level is checked exactly (the reviewer's
  verdicts are not the truth); or a result that moves a lot between runs with the same corpus (too few rows).
- Not done, and not needed to find out: ONNX export, a Kotlin catalog and
  installers. They come after a level passes.

## 6. Accepted and rejected steps

The same switch keeps every finished agent's step, in any hive, that something other than the agent judged (`kind` `step` in
`LadderDatasetRecord`): its objective, what the steps it waits for handed it, its answer, and the verdict.

| Verdict | From |
|---|---|
| accepted | a test or CI step after it, directly or through other steps, that passed; else a reviewer that read it and approved |
| turned back | a test or CI step that reads it directly and failed with a result to show; else a reviewer that read it and did not approve |

A test overrules a review. A later verdict replaces an earlier one, in the app and when saves are joined: the last word wins.

`build_corpus.py` writes `steps.jsonl` (`prompt`, `completion`, `label`, the unpaired preference shape) beside the levels. An answer
as long as the app's cut (6,000 characters) is left out, since it was probably cut. The split is by objective, so every answer to one step
is on one side. The steps are `ready` with 200 rows, 40 of each kind, 10 of each in the test split, and when going by **length** ranks
accepted above rejected at most 0.7 of the time.

~~~
python3 tools/refinement_training/train_steps.py --corpus build/refinement-corpus --dry-run
python3 tools/refinement_training/train_steps.py --corpus build/refinement-corpus --out build/refinement-adapters
~~~

The training is KTO, through [TRL](https://huggingface.co/docs/trl/v1.21.0/en/kto_trainer) 1.21.0, because it learns from single answers marked
good or bad; real runs seldom give two answers to the same question. The measure is how often the model finds an accepted held-out
answer likelier than a rejected one. It passes at 0.6 or more, and only if it beats both itself before training and the length
shortcut by two standard errors.

What this does not show:

- **Telling good from bad is not doing the work.** A model that ranks answers well may still write poor ones. In the app it is one more Source
  in the pool, and its own record there, in real work, decides how often it is picked.
- **A verdict can fall on the wrong step.** A test or reviewer that reads two steps judges both.
- **The app words a step at greater length** (role, criteria, memory) than `prompt` here, so the model meets longer messages in use.
- A step you ran again is not marked as turned back; only tests and reviewers are read.

## 7. Release

Only a model whose result says `passed`. Nothing here uploads, signs or publishes.

1. Merge the adapter into its base (the notebook does this for a steps model that passed):
   `python3 tools/refinement_training/package_model.py merge --adapter build/refinement-adapters/steps --out build/steps-merged`
2. Convert it with a checkout of [llama.cpp](https://github.com/ggml-org/llama.cpp):
   `python3 convert_hf_to_gguf.py build/steps-merged --outtype q8_0 --outfile build/aive-steps-0-5b-q8_0.gguf`
3. **Owner.** Read what it was trained on, then decide whether to publish. The examples are the text of real work, and a model can repeat
   its training text. Upload the file to a Hugging Face repository and note the full commit id.
4. Write the package. `--license-file` is the base model's `LICENSE` as its repository ships it:

   ~~~
   python3 tools/refinement_training/package_model.py write --result build/refinement-adapters/steps.result.json \
     --gguf build/aive-steps-0-5b-q8_0.gguf \
     --url https://huggingface.co/<owner>/<repository>/resolve/<commit>/aive-steps-0-5b-q8_0.gguf \
     --slug aive-steps-0-5b-gguf-q8 --name "Aive steps 0.5B (GGUF, Q8_0)" \
     --license-file build/LICENSE --license-url https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct/blob/<commit>/LICENSE
   ~~~

   It refuses a model that did not pass, an address that is not pinned to a commit, and a file that is not GGUF.
5. Add the package to the `gguf` pins of `DeviceModelPackagesTest.kt` and to the table in [Local-GGUF.md](../../docs/Local-GGUF.md), then
   `npm install && npm run build` at the root. `azp-sign-release` in the workflows repository signs it at release.

A refinement level's adapter goes the same way, with `refinement-level-N` for `steps`. The Store then offers the model like any other that
runs on the person's own device.
