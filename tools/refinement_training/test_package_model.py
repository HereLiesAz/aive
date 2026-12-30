import hashlib
import json
import tempfile
import unittest
from pathlib import Path

import package_model as p

URL = "https://huggingface.co/someone/steps/resolve/" + "a" * 40 + "/steps-q8_0.gguf"


class PackageModelTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        (self.root / "model.gguf").write_bytes(b"GGUF" + bytes(3_000_000))
        (self.root / "LICENSE").write_text("terms", encoding="utf-8")
        self.result(True)

    def result(self, passed):
        (self.root / "steps.result.json").write_text(json.dumps({
            "foundation_model_id": "Qwen/Qwen2.5-0.5B-Instruct", "verdict": {"passed": passed},
        }), encoding="utf-8")

    def run_write(self, url=URL, slug="aive-steps", *more):
        return p.main([
            "write", "--result", str(self.root / "steps.result.json"), "--gguf", str(self.root / "model.gguf"), "--url", url,
            "--slug", slug, "--name", "Steps", "--license-file", str(self.root / "LICENSE"), "--license-url", "https://example.org/LICENSE",
            "--packages", str(self.root / "packages"), *more,
        ])

    def test_the_package_has_the_shape_of_the_models_already_in_the_store(self):
        self.assertEqual(0, self.run_write())
        written = json.loads((self.root / "packages/aive-steps/manifest.json").read_text())
        shipped = json.loads((p.PACKAGES / "qwen3-0-6b-gguf-q8/manifest.json").read_text())
        self.assertEqual(shipped.keys(), written.keys())
        ours, theirs = written["assets"][0], shipped["assets"][0]
        self.assertEqual(theirs.keys(), ours.keys())
        for part in ("params", "requirements", "modelLicense"):
            self.assertEqual(theirs[part].keys(), ours[part].keys())
        data = (self.root / "model.gguf").read_bytes()
        self.assertEqual(len(data), ours["byteSize"])
        self.assertEqual("sha256-" + hashlib.sha256(data).hexdigest(), ours["checksum"])
        self.assertEqual("sha256-" + hashlib.sha256(b"terms").hexdigest(), written["files"]["LICENSE"])
        self.assertEqual("terms", (self.root / "packages/aive-steps/LICENSE").read_text())
        self.assertEqual(theirs["requirements"]["minRamMB"], p.memory_megabytes(theirs["byteSize"]), "the memory the app itself works out")

    def test_what_did_not_pass_or_is_not_pinned_or_is_not_a_model_is_refused(self):
        self.assertEqual(2, self.run_write(url=URL.replace("a" * 40, "main")))
        self.assertEqual(2, self.run_write(slug="Aive Steps"))
        self.result(False)
        self.assertEqual(2, self.run_write())
        self.result(True)
        (self.root / "model.gguf").write_bytes(b"nope")
        self.assertEqual(2, self.run_write())
        self.assertFalse((self.root / "packages").exists())

    def test_a_package_already_there_is_replaced_only_when_told(self):
        self.assertEqual(0, self.run_write())
        self.assertEqual(2, self.run_write())
        self.assertEqual(0, self.run_write(URL, "aive-steps", "--replace", "--version", "1.1.0"))


if __name__ == "__main__":
    unittest.main()
