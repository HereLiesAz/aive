"""Turn a trained model into a Store package that runs on the person's own device.

Two steps, with llama.cpp's own converter and an upload by hand between them (README, "Release"):

    python3 tools/refinement_training/package_model.py merge --adapter build/refinement-adapters/steps --out build/steps-merged
    python3 tools/refinement_training/package_model.py write --result build/refinement-adapters/steps.result.json \\
        --gguf build/aive-steps-0-5b-q8_0.gguf --url https://huggingface.co/<owner>/<repository>/resolve/<commit>/aive-steps-0-5b-q8_0.gguf \\
        --slug aive-steps-0-5b-gguf-q8 --name "Aive steps 0.5B (GGUF, Q8_0)" --license-file LICENSE --license-url <where it is published>

`write` makes `docs/azphalt-packages/<slug>/` in the shape of the models already there: the file by commit-pinned https URL,
SHA-256 and exact size, the memory the app starts it with, and the licence. A model whose result does not say `passed` is
refused. Nothing is uploaded, signed or published here: `npm run build` at the root packs the directory, and signing is done
at release.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from pathlib import Path

PACKAGES = Path(__file__).resolve().parents[2] / "docs" / "azphalt-packages"
PINNED_URL = re.compile(r"https://huggingface\.co/[^/\s]+/[^/\s]+/resolve/[0-9a-f]{40}/[^/\s]+\.gguf")
SLUG = re.compile(r"[a-z0-9]+(-[a-z0-9]+)*")
MEBIBYTE = 1024 * 1024


class Refused(Exception):
    """The model or what was said of it is not fit to become a package."""


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as source:
        for piece in iter(lambda: source.read(MEBIBYTE), b""):
            value.update(piece)
    return f"sha256-{value.hexdigest()}"


def memory_megabytes(size: int) -> int:
    """What the app wants free before it starts a file of this size: LocalGguf.neededBytes, in whole megabytes."""
    needed = size + size // 3 + 256 * MEBIBYTE
    return (needed + MEBIBYTE - 1) // MEBIBYTE


def manifest(result: dict, gguf: Path, license_file: Path, args: argparse.Namespace) -> dict:
    checked = result.get("verdict", {})
    if checked.get("passed") is not True:
        raise Refused("the result does not say the model passed on held-out work, so there is nothing to release")
    if not SLUG.fullmatch(args.slug):
        raise Refused(f"{args.slug!r} is not a package name: lower-case letters, digits and single hyphens")
    if not PINNED_URL.fullmatch(args.url):
        raise Refused("the address must be a .gguf file on huggingface.co at a full commit id, not at a branch")
    with gguf.open("rb") as source:
        if source.read(4) != b"GGUF":
            raise Refused(f"{gguf} is not a GGUF file")
    size = gguf.stat().st_size
    base = result["foundation_model_id"]
    return {
        "azphalt": "0.1",
        "id": f"com.hereliesaz.aive.model.{args.slug}",
        "name": args.name,
        "version": args.version,
        "kind": "asset",
        "license": args.spdx,
        "compat": ">=0.1",
        "description": args.description or (
            f"{base}, trained further on steps that were accepted and steps that were turned back, as a GGUF file "
            f"({args.quantization}, {size / 1e9:.2f} GB) that llama.cpp runs on your own device."
        ),
        "author": "hereliesaz",
        "homepage": args.url.split("/resolve/")[0],
        "assets": [
            {
                "type": "gguf",
                "role": "on-device-llm",
                "remoteUrl": args.url,
                "checksum": digest(gguf),
                "byteSize": size,
                "tags": ["llm", "on-device", "gguf", args.family, "text"],
                "params": {"family": args.family, "thinking": False, "modalities": ["text"], "baseModel": base},
                "requirements": {"runtime": "llama.cpp", "quantization": args.quantization, "minRamMB": memory_megabytes(size)},
                "modelLicense": {
                    "name": args.license_name, "spdx": args.spdx, "url": args.license_url, "commercialUse": not args.no_commercial_use,
                },
            }
        ],
        "targetApps": ["com.hereliesaz.aive"],
        "files": {"LICENSE": digest(license_file)},
    }


def write(args: argparse.Namespace) -> Path:
    result = json.loads(args.result.read_text(encoding="utf-8"))
    package = manifest(result, args.gguf, args.license_file, args)
    directory = args.packages / args.slug
    if directory.exists() and not args.replace:
        raise Refused(f"{directory} is there already; give --replace and a higher --version for a new release of it")
    directory.mkdir(parents=True, exist_ok=True)
    (directory / "LICENSE").write_bytes(args.license_file.read_bytes())
    (directory / "manifest.json").write_text(json.dumps(package, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return directory


def merge(adapter: Path, out: Path) -> None:
    """Fold a LoRA adapter into its base, as the whole model llama.cpp's converter reads. Imports the ML stack here only."""
    import torch
    from peft import AutoPeftModelForCausalLM
    from transformers import AutoTokenizer

    model = AutoPeftModelForCausalLM.from_pretrained(str(adapter), torch_dtype=torch.float16)
    model.merge_and_unload().save_pretrained(out, safe_serialization=True)
    AutoTokenizer.from_pretrained(str(adapter)).save_pretrained(out)


def parser() -> argparse.ArgumentParser:
    parsed = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    commands = parsed.add_subparsers(dest="command", required=True)
    merging = commands.add_parser("merge", help="fold a trained adapter into its base model")
    merging.add_argument("--adapter", required=True, type=Path)
    merging.add_argument("--out", required=True, type=Path)
    writing = commands.add_parser("write", help="write the Store package's directory")
    writing.add_argument("--result", required=True, type=Path, help="the .result.json written by the training")
    writing.add_argument("--gguf", required=True, type=Path, help="the converted model, the same file as the one uploaded")
    writing.add_argument("--url", required=True, help="where that file is, at a commit")
    writing.add_argument("--slug", required=True)
    writing.add_argument("--name", required=True)
    writing.add_argument("--version", default="1.0.0")
    writing.add_argument("--description")
    writing.add_argument("--quantization", default="Q8_0")
    writing.add_argument("--family", default="qwen2.5")
    writing.add_argument("--license-file", required=True, type=Path, help="the base model's licence, as published")
    writing.add_argument("--license-url", required=True)
    writing.add_argument("--license-name", default="Apache License 2.0")
    writing.add_argument("--spdx", default="Apache-2.0")
    writing.add_argument("--no-commercial-use", action="store_true", help="the licence does not allow commercial use")
    writing.add_argument("--packages", type=Path, default=PACKAGES)
    writing.add_argument("--replace", action="store_true")
    return parsed


def main(argv=None) -> int:
    args = parser().parse_args(argv)
    if args.command == "merge":
        merge(args.adapter, args.out)
        print("wrote", args.out)
        return 0
    try:
        print("wrote", write(args))
    except Refused as error:
        print(f"refused: {error}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
