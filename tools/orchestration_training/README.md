# Orchestration specialist training

No role model is released or installed: the nine orchestration roles run on `DeterministicLocalOrchestrationUtilities`.
Two things in this folder are in use, by the app-integration adapter
([`tools/app_integration_training`](../app_integration_training/README.md)):

- **`notebooks/base.ipynb`** and the base it published, the pre-release `orchestration-base-v4`.
- **`register_catalog.py`**, which registers a released `catalog.json` in the app.

The rest (the all-roles notebook, `notebooks/<role>.ipynb`, the corpus and its builder) trains role models. Do not run it for a
release as it stands: its labels are the deterministic baseline's own answers, and the runtime accepts a model answer only when it
matches or is stricter than that baseline, so such a model adds nothing but a download. A retrain needs labels that do not
come from the baseline.

## The shared base

`notebooks/base.ipynb` needs no GPU and no training. It exports Qwen2.5-0.5B-Instruct to ONNX once, with the LoRA branches left in and
every LoRA weight turned into a graph input: feeding an adapter's weights reproduces that adapter's merged model, feeding zeros
reproduces the base. It quantizes weights only, to INT8 with MatMulNBits; activations and logits stay float32, which the app's
ONNX Runtime loop expects. (Dynamic INT8, which also quantizes activations, broke these models in testing.) With `UPLOAD = True` and a
`GITHUB_TOKEN` secret it publishes `aive-orchestration-base-int8.tar.gz` and `base.json`. A rerun mirrors the published base rather
than exporting a new one.

Release assets are immutable. A changed base needs a new version, and every adapter must be retrained against it.

## Registering a release

~~~
python3 tools/orchestration_training/register_catalog.py catalog.json
~~~

This writes `OrchestrationSpecialistCatalog.RELEASED`; commit that change. It accepts `orchestration:*` ids and one other,
`app-integration:assistant`, which goes to the constant's own `appIntegration` field (with its scores and the adapter's size); a newer
release replaces it whole. Any other id is refused and nothing is written.

The app installs what the catalog lists from **Settings › This device › Models › Local orchestration** (SHA-256 verified; nothing
downloads during inference). The catalog is empty, so there is nothing to install.

## The notebooks

`make_notebook.py` is the source of every notebook here and of the root copy of `aive_orchestration_specialists.ipynb`: edit it, then
regenerate. `multiplatform.yml` fails when a committed notebook differs from its output.
