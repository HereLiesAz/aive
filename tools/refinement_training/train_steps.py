"""Train a small local model on accepted and rejected steps, and judge it on held-out ones.

Reads the `steps.jsonl` that build_corpus.py writes. The training is KTO (Kahneman-Tversky Optimization), which needs only
"this answer was accepted" or "this answer was turned back", not two answers to the same question, and that is what real
runs give. It is TRL's KTOTrainer with a LoRA adapter on the same base model as the refinement levels; the settings follow
its documentation (https://huggingface.co/docs/trl/v1.21.0/en/kto_trainer, read 2026-12-30).

The judgement is a number, not an opinion: over every pair of one accepted and one rejected held-out answer, how often the
model finds the accepted one the likelier (0.5 is chance). It is compared with the same model before training and with the
shortcut of going by length. `passed` needs the corpus to be ready, the gates' minimum, and a win over the better of the two
by more than the noise. A corpus that is not `ready` is refused unless --allow-unready is given, and then never passes.

Nothing here publishes anything. Torch, transformers, peft and trl are imported only when training.

    python3 tools/refinement_training/train_steps.py --corpus build/refinement-corpus --dry-run
    python3 tools/refinement_training/train_steps.py --corpus build/refinement-corpus --out build/refinement-adapters
"""

from __future__ import annotations

import argparse
import json
import math
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_corpus import length_shortcut, ranking  # noqa: E402
from train_level import LORA_ALPHA, LORA_DROPOUT, LORA_R, SEED, NotReady  # noqa: E402

NAME = "steps"
# TRL: keep the rate between 5e-7 and 5e-6 even for small data, and use more epochs instead; at least 4 to a batch.
EPOCHS = 5
LEARNING_RATE = 5e-6
BATCH, ACCUMULATION = 4, 4
MAX_LENGTH = 2048


def load_steps(corpus: Path):
    entry = json.loads((corpus / "manifest.json").read_text(encoding="utf-8")).get("steps")
    if not entry:
        raise NotReady("the corpus holds no judged steps")
    config = json.loads((corpus / "steps.config.json").read_text(encoding="utf-8"))
    rows = [json.loads(line) for line in (corpus / "steps.jsonl").read_text(encoding="utf-8").split("\n") if line]
    return entry, config, {name: [r for r in rows if r["split"] == name] for name in ("train", "validation", "test")}


def weights(rows: list[dict]) -> tuple[float, float]:
    """The weights of accepted and rejected rows that make both kinds count the same: the rarer is weighted up."""
    accepted = sum(1 for row in rows if row["label"])
    rejected = len(rows) - accepted
    if not accepted or not rejected:
        return 1.0, 1.0
    return max(1.0, rejected / accepted), max(1.0, accepted / rejected)


def noise_margin(rate: float, accepted: int, rejected: int) -> float:
    """Two standard errors of a ranking rate (Hanley and McNeil, 1982), at least one answer's worth."""
    if not accepted or not rejected:
        return 1.0
    q1, q2 = rate / (2 - rate), 2 * rate * rate / (1 + rate)
    spread = rate * (1 - rate) + (accepted - 1) * (q1 - rate * rate) + (rejected - 1) * (q2 - rate * rate)
    return max(2 * math.sqrt(max(spread, 0.0) / (accepted * rejected)), 1.0 / min(accepted, rejected))


def verdict(trained: float, untrained: float, length: float, accepted: int, rejected: int, gates: dict, ready: bool) -> dict:
    best = max(untrained, length)
    margin = noise_margin(trained, accepted, rejected)
    beats = trained - best > margin
    meets = trained >= gates.get("min_test_score", 0.0)
    return {
        "model": trained,
        "untrained": untrained,
        "length": length,
        "best_baseline": best,
        "noise_margin": margin,
        "test_accepted": accepted,
        "test_rejected": rejected,
        "beats_baselines": beats,
        "meets_min_test_score": meets,
        "ready": ready,
        "passed": bool(ready and beats and meets),
    }


def plan(corpus: Path, allow_unready: bool) -> dict:
    """Everything decided before any model is loaded."""
    entry, config, splits = load_steps(corpus)
    if not entry.get("ready") and not allow_unready:
        raise NotReady(
            f"the steps are not ready: {entry.get('rows', 0)} rows, {entry.get('accepted', 0)} accepted, {entry.get('rejected', 0)} rejected, "
            f"in the test split {entry.get('test_accepted', 0)} and {entry.get('test_rejected', 0)}, length shortcut "
            f"{entry.get('shortcut_rates', {}).get('length')}. Pass --allow-unready to train anyway (the result is marked unready)."
        )
    return {
        "specialist_id": config["specialist_id"],
        "foundation_model_id": config["foundation_model_id"],
        "ready": bool(entry.get("ready")),
        "rows": {name: len(rows) for name, rows in splits.items()},
        "weights": weights(splits["train"]),
        "baselines": {"length": length_shortcut(splits["test"])},
        "gates": config["gates"],
        "corpus_sha256": entry.get("corpus_sha256"),
        "label_sources": entry.get("label_sources"),
    }


def train_and_test(corpus: Path, out: Path, allow_unready: bool) -> dict:
    """Train the adapter and rank the held-out answers with and without it. Imports the ML stack here only."""
    decided = plan(corpus, allow_unready)
    _, _, splits = load_steps(corpus)

    import torch
    from datasets import Dataset
    from peft import LoraConfig, TaskType
    from transformers import AutoModelForCausalLM, AutoTokenizer
    from trl import KTOConfig, KTOTrainer

    base_model = decided["foundation_model_id"]
    cuda = torch.cuda.is_available()
    tokenizer = AutoTokenizer.from_pretrained(base_model)

    def encoded(row):
        prompt = tokenizer.apply_chat_template(row["prompt"], tokenize=False, add_generation_prompt=True)
        whole = tokenizer.apply_chat_template(row["prompt"] + row["completion"], tokenize=False)
        start = len(tokenizer(prompt, add_special_tokens=False)["input_ids"])
        return start, tokenizer(whole, add_special_tokens=False)["input_ids"]

    # Left out rather than cut short: a cut answer is not the one that was judged.
    fits = {name: [row for row in splits[name] if len(encoded(row)[1]) <= MAX_LENGTH] for name in ("train", "test")}
    if len({row["label"] for row in fits["train"]}) < 2 or len({row["label"] for row in fits["test"]}) < 2:
        raise NotReady("accepted and rejected answers that fit within the length limit are needed for both training and testing")

    model = AutoModelForCausalLM.from_pretrained(base_model, torch_dtype=torch.float16 if cuda else torch.float32)
    accepted_weight, rejected_weight = weights(fits["train"])
    trainer = KTOTrainer(
        model=model,
        args=KTOConfig(
            output_dir=str(out / "checkpoints"), per_device_train_batch_size=BATCH, gradient_accumulation_steps=ACCUMULATION,
            num_train_epochs=EPOCHS, learning_rate=LEARNING_RATE, max_length=MAX_LENGTH,
            desirable_weight=accepted_weight, undesirable_weight=rejected_weight,
            fp16=cuda, bf16=False, logging_steps=10, save_strategy="no", report_to="none", seed=SEED,
        ),
        train_dataset=Dataset.from_list([{k: row[k] for k in ("prompt", "completion", "label")} for row in fits["train"]]),
        processing_class=tokenizer,
        peft_config=LoraConfig(
            task_type=TaskType.CAUSAL_LM, r=LORA_R, lora_alpha=LORA_ALPHA, lora_dropout=LORA_DROPOUT,
            target_modules=["q_proj", "k_proj", "v_proj", "o_proj", "gate_proj", "up_proj", "down_proj"],
        ),
    )
    trainer.train()
    adapter = out / NAME
    trainer.save_model(str(adapter))
    tokenizer.save_pretrained(adapter)

    trained = trainer.model
    trained.eval()

    def likelihood(row) -> float:
        """The mean log-probability of the answer's tokens after its prompt."""
        start, ids = encoded(row)
        tokens = torch.tensor([ids], device=trained.device)
        with torch.no_grad(), torch.autocast("cuda", dtype=torch.float16, enabled=cuda):
            logits = trained(input_ids=tokens).logits[0, start - 1:-1]
        chances = torch.log_softmax(logits.float(), dim=-1)
        return chances.gather(1, tokens[0, start:, None]).mean().item()

    test = fits["test"]
    after = ranking([(likelihood(row), row["label"]) for row in test])
    with trained.disable_adapter():
        before = ranking([(likelihood(row), row["label"]) for row in test])
    accepted = sum(1 for row in test if row["label"])
    result = {
        **decided,
        "adapter": str(adapter),
        "fitting_rows": {name: len(rows) for name, rows in fits.items()},
        "verdict": verdict(after, before, length_shortcut(test), accepted, len(test) - accepted, decided["gates"], decided["ready"]),
    }
    (out / f"{NAME}.result.json").write_text(json.dumps(result, ensure_ascii=False, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    return result


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--corpus", required=True, type=Path, help="directory written by build_corpus.py")
    parser.add_argument("--out", type=Path, default=Path("build/refinement-adapters"))
    parser.add_argument("--allow-unready", action="store_true", help="train though the manifest does not call the steps ready")
    parser.add_argument("--dry-run", action="store_true", help="check readiness and print the plan; load no model")
    args = parser.parse_args(argv)
    try:
        if args.dry_run:
            print(json.dumps(plan(args.corpus, args.allow_unready), indent=2, sort_keys=True))
            return 0
        result = train_and_test(args.corpus, args.out, args.allow_unready)
    except NotReady as error:
        print(f"refused: {error}", file=sys.stderr)
        return 2
    print(json.dumps(result["verdict"], indent=2, sort_keys=True))
    return 0 if result["verdict"]["passed"] else 1


if __name__ == "__main__":
    sys.exit(main())
