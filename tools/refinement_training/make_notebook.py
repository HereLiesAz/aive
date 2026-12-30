#!/usr/bin/env python3
"""Writes aive_refinement_levels.ipynb, at the repository root, from the cell sources below.

    python3 tools/refinement_training/make_notebook.py

Edit this file, never the notebook: test_make_notebook.py fails when the two differ. The notebook holds no training code of its own; it
clones this repository and runs build_corpus.py, train_level.py, train_steps.py and package_model.py.
"""
from __future__ import annotations

import json
from pathlib import Path

TARGET = Path(__file__).resolve().parents[2] / "aive_refinement_levels.ipynb"

CELLS: list[dict] = []


def markdown(source: str) -> None:
    CELLS.append({"cell_type": "markdown", "metadata": {}, "source": source.strip("\n").splitlines(keepends=True)})


def code(source: str) -> None:
    CELLS.append({
        "cell_type": "code", "execution_count": None, "metadata": {}, "outputs": [],
        "source": source.strip("\n").splitlines(keepends=True),
    })


markdown("""
# Aive small models: join, check, train

Trains small LoRA adapters on **Qwen2.5-0.5B-Instruct** from the training examples the app keeps: one for each refinement level, and one
from the steps that were accepted and the steps that were turned back.

1. In the app, turn on **Settings › This device › Diagnostics and sharing › Keep training examples** (off by default). Steps that
   a test or a reviewer accepted or turned back are kept, and refinement levels whose answers are structured: the newest 200 of each.
2. Press **Save examples** now and then, before older ones go, and keep every file.
3. Give this notebook the files. **Kaggle**: add them as a *private* dataset. **Colab**: the upload box below. **Your own computer**: put them
   in a folder named `examples` beside this notebook. They hold the text of your work: do not make them public.
4. Run all cells. A GPU (T4 or better) is needed only for the training cells.

A level is trained only when it is **ready**: 200 usable examples, a held-out test split, and no shortcut (copying the level above, or one
fixed answer) that already scores well. It **passes** only when it beats those shortcuts on held-out work by more than noise.

The steps are **ready** with 200 examples, at least 40 of each kind, and when length alone does not tell accepted from turned back. The
model **passes** only when, on held-out steps, it ranks the accepted answers above the turned-back ones clearly better than it did untrained
and better than length does. Nothing is published: the result is an archive to look at. The rules are in `tools/refinement_training/README.md`.
""")

code("""
%pip install -q "transformers>=4.56.2,<4.58" "peft>=0.18" "trl==1.21.0" datasets accelerate
""")

code("""
import json, shutil, subprocess, sys
from pathlib import Path

REPOSITORY = "https://github.com/HereLiesAz/aive"
REVISION = "main"          # a branch or tag of the repository above
ALLOW_UNREADY = False      # True: train what is not ready; the results are marked so and never pass

KAGGLE, COLAB = Path("/kaggle/working"), Path("/content")
WORK = KAGGLE if KAGGLE.is_dir() else COLAB if COLAB.is_dir() else Path.cwd()
SOURCE, CORPUS, ADAPTERS = WORK / "aive", WORK / "refinement-corpus", WORK / "refinement-adapters"
if not SOURCE.is_dir():
    subprocess.run(["git", "clone", "--depth", "1", "--branch", REVISION, REPOSITORY, str(SOURCE)], check=True)
TOOLS = SOURCE / "tools" / "refinement_training"
sys.path.insert(0, str(TOOLS))
""")

markdown("## 1. Find the saved examples")

code("""
import build_corpus

EXAMPLES = WORK / "examples"
EXAMPLES.mkdir(exist_ok=True)
if not any(EXAMPLES.glob("*.jsonl")) and COLAB.is_dir() and not KAGGLE.is_dir():
    from google.colab import files
    for name, data in files.upload().items():
        (EXAMPLES / Path(name).name).write_bytes(data)

def holds_examples(path):
    with path.open(encoding="utf-8") as lines:
        return build_corpus.RECORD_SCHEMA in lines.readline()

found = sorted(EXAMPLES.glob("*.jsonl")) + (sorted(Path("/kaggle/input").rglob("*.jsonl")) if KAGGLE.is_dir() else [])
FILES = [path for path in found if holds_examples(path)]
if not FILES:
    raise RuntimeError(f"No saved examples found. Put the .jsonl files the app saved in {EXAMPLES} (or a Kaggle dataset) and run again.")
print(len(FILES), "files,", len(build_corpus.merge_records(FILES)), "different records")
""")

markdown("## 2. Build the corpus and see what is ready")

code("""
shutil.rmtree(CORPUS, ignore_errors=True)
subprocess.run([sys.executable, str(TOOLS / "build_corpus.py"), "--input", *map(str, FILES), "--out", str(CORPUS)], check=True)
MANIFEST = json.loads((CORPUS / "manifest.json").read_text(encoding="utf-8"))
LEVELS = [int(level) for level, info in MANIFEST["levels"].items() if info["ready"] or ALLOW_UNREADY]
for level, info in MANIFEST["levels"].items():
    print(f"level {level}: {info['rows']} rows, {info['splits']}, shortcuts {info['shortcut_rates']}, ready: {info['ready']}")
STEPS = MANIFEST["steps"]
if STEPS:
    print(f"steps: {STEPS['accepted']} accepted, {STEPS['rejected']} turned back, {STEPS['splits']}, "
          f"shortcuts {STEPS['shortcut_rates']}, ready: {STEPS['ready']}")
TRAIN_STEPS = bool(STEPS) and (STEPS["ready"] or ALLOW_UNREADY)
if not LEVELS and not TRAIN_STEPS:
    print("Nothing is ready. Keep examples for longer, add the new files here, and run again.")
""")

markdown("## 3. Train each level and judge it against the shortcuts")

code("""
RESULTS = {}
for level in LEVELS:
    command = [sys.executable, str(TOOLS / "train_level.py"), "--corpus", str(CORPUS), "--level", str(level), "--out", str(ADAPTERS)]
    # Exit 0: passed. Exit 1: trained, did not pass. Anything else is a failure to train.
    finished = subprocess.run(command + (["--allow-unready"] if ALLOW_UNREADY else []))
    result = ADAPTERS / f"refinement-level-{level}.result.json"
    if finished.returncode not in (0, 1) or not result.is_file():
        raise RuntimeError(f"Level {level} did not train (exit {finished.returncode}); see the output above")
    RESULTS[level] = json.loads(result.read_text(encoding="utf-8"))["verdict"]
for level, verdict in RESULTS.items():
    print(f"level {level}: model {verdict['model']:.3f}, best shortcut {verdict['best_baseline']:.3f}, "
          f"margin {verdict['noise_margin']:.3f}, passed: {verdict['passed']}")
""")

markdown("## 4. Train on the accepted and the turned-back steps")

code("""
if TRAIN_STEPS:
    command = [sys.executable, str(TOOLS / "train_steps.py"), "--corpus", str(CORPUS), "--out", str(ADAPTERS)]
    finished = subprocess.run(command + (["--allow-unready"] if ALLOW_UNREADY else []))
    result = ADAPTERS / "steps.result.json"
    if finished.returncode not in (0, 1) or not result.is_file():
        raise RuntimeError(f"The steps did not train (exit {finished.returncode}); see the output above")
    verdict = RESULTS["steps"] = json.loads(result.read_text(encoding="utf-8"))["verdict"]
    print(f"steps: model {verdict['model']:.3f}, untrained {verdict['untrained']:.3f}, length {verdict['length']:.3f}, "
          f"margin {verdict['noise_margin']:.3f}, passed: {verdict['passed']}")
    if verdict["passed"]:
        # The whole model, for llama.cpp's converter: see "Release" in the README.
        subprocess.run([sys.executable, str(TOOLS / "package_model.py"), "merge", "--adapter", str(ADAPTERS / "steps"),
                        "--out", str(ADAPTERS / "steps-merged")], check=True)
""")

markdown("## 5. Keep the result")

code("""
if RESULTS:
    shutil.rmtree(ADAPTERS / "checkpoints", ignore_errors=True)
    shutil.copy2(CORPUS / "manifest.json", ADAPTERS / "corpus-manifest.json")
    print("wrote", shutil.make_archive(str(WORK / "aive-refinement-adapters"), "zip", ADAPTERS))
else:
    print("Nothing was trained, so there is nothing to keep.")
""")


def render() -> str:
    notebook = {
        "cells": CELLS,
        "metadata": {
            "kernelspec": {"display_name": "Python 3", "language": "python", "name": "python3"},
            "language_info": {"name": "python"},
            "kaggle": {"accelerator": "gpu", "isInternetEnabled": True, "isGpuEnabled": True},
        },
        "nbformat": 4,
        "nbformat_minor": 4,
    }
    return json.dumps(notebook, indent=1, ensure_ascii=False) + "\n"


if __name__ == "__main__":
    TARGET.write_text(render(), encoding="utf-8")
    print("wrote", TARGET)
