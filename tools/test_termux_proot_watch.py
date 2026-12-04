"""Tests for tools/termux_proot_watch.py: `python3 -m unittest tools/test_termux_proot_watch.py` (or discover from tools/)."""
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import termux_proot_watch as watch  # noqa: E402

BUILD = '''
            Pin(
                "$base/p/proot/proot_5.1.107.104_aarch64.deb", "deecd14c8f2e05f2235d9edddc211ba288033091e10dbc06c0619a5af6f064db",
                mapOf("$termux/bin/proot" to "libproot.so"),
            ),
            Pin(
                "$base/libt/libtalloc/libtalloc_2.5.0_aarch64.deb", "556591f43bb773ad8777e1a29522640866a55f95dab71914418b94a8c58ad5a7",
                mapOf("$termux/lib/libtalloc.so.2.5.0" to "libtalloc.so"),
            ),
            Pin(
                "$base/liba/libandroid-shmem/libandroid-shmem_0.7_aarch64.deb", "0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6",
                mapOf("$termux/lib/libandroid-shmem.so" to "libandroid-shmem.so"),
            ),
'''

SHA = {
    "proot": "deecd14c8f2e05f2235d9edddc211ba288033091e10dbc06c0619a5af6f064db",
    "libtalloc": "556591f43bb773ad8777e1a29522640866a55f95dab71914418b94a8c58ad5a7",
    "libandroid-shmem": "0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6",
}


def stanza(package, version, path, sha):
    return (
        f"Package: {package}\nVersion: {version}\nArchitecture: aarch64\nDescription: a package\n"
        f" with a long description line\nFilename: {path}\nSHA256: {sha}\n"
    )


def index(proot_version="5.1.107.104", proot_sha=SHA["proot"], include=("proot", "libtalloc", "libandroid-shmem")):
    parts = []
    if "proot" in include:
        parts.append(stanza("proot", proot_version, f"pool/main/p/proot/proot_{proot_version}_aarch64.deb", proot_sha))
    if "libtalloc" in include:
        parts.append(stanza("libtalloc", "2.5.0", "pool/main/libt/libtalloc/libtalloc_2.5.0_aarch64.deb", SHA["libtalloc"]))
    if "libandroid-shmem" in include:
        parts.append(stanza("libandroid-shmem", "0.7", "pool/main/liba/libandroid-shmem/libandroid-shmem_0.7_aarch64.deb", SHA["libandroid-shmem"]))
    parts.append(stanza("zsh", "5.9", "pool/main/z/zsh/zsh_5.9_aarch64.deb", "0" * 64))
    return "\n".join(parts)


class WatchTest(unittest.TestCase):
    def test_pins_are_read_from_the_build_file(self):
        pins = watch.read_pins(BUILD)
        self.assertEqual(["proot", "libtalloc", "libandroid-shmem"], [p.package for p in pins])
        self.assertEqual("proot_5.1.107.104_aarch64.deb", pins[0].filename)
        self.assertEqual([], watch.read_pins("nothing here"))

    def test_the_real_build_file_still_has_the_pins_this_reads(self):
        text = (Path(__file__).parent.parent / watch.BUILD_FILE).read_text(encoding="utf-8")
        self.assertEqual({"proot", "libtalloc", "libandroid-shmem"}, {p.package for p in watch.read_pins(text)})

    def test_an_index_is_read_by_package(self):
        entries = watch.parse_index(index())
        self.assertEqual("5.1.107.104", entries["proot"].version)
        self.assertEqual("proot_5.1.107.104_aarch64.deb", entries["proot"].filename)
        self.assertIn("zsh", entries)

    def test_unchanged_is_no_finding(self):
        pins = watch.read_pins(BUILD)
        self.assertEqual([], watch.compare(pins, watch.parse_index(index())))
        self.assertIn("unchanged", watch.report(pins, []))

    def test_a_newer_version_is_a_finding_that_says_what_to_update(self):
        pins = watch.read_pins(BUILD)
        findings = watch.compare(pins, watch.parse_index(index(proot_version="5.1.107.105", proot_sha="a" * 64)))
        self.assertEqual(["newer"], [f.kind for f in findings])
        text = watch.report(pins, findings)
        self.assertIn("proot_5.1.107.105_aarch64.deb", text)
        self.assertIn("THIRD_PARTY_NOTICES.md", text)

    def test_a_package_rebuilt_under_the_same_name_is_a_finding(self):
        pins = watch.read_pins(BUILD)
        findings = watch.compare(pins, watch.parse_index(index(proot_sha="b" * 64)))
        self.assertEqual(["rebuilt"], [f.kind for f in findings])

    def test_a_package_gone_from_the_index_is_a_finding(self):
        pins = watch.read_pins(BUILD)
        findings = watch.compare(pins, watch.parse_index(index(include=("proot", "libtalloc"))))
        self.assertEqual([("libandroid-shmem", "gone")], [(f.package, f.kind) for f in findings])

    def test_exit_status_follows_what_was_found(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "build.gradle.kts").write_text(BUILD, encoding="utf-8")
            (root / "same").write_text(index(), encoding="utf-8")
            (root / "moved").write_text(index(proot_version="5.1.107.105", proot_sha="a" * 64), encoding="utf-8")
            (root / "empty").write_text("", encoding="utf-8")
            (root / "no-pins.kts").write_text("val x = 1", encoding="utf-8")
            base = ["--build-file", str(root / "build.gradle.kts")]
            self.assertEqual(0, watch.main(base + ["--index-file", str(root / "same")]))
            self.assertEqual(1, watch.main(base + ["--index-file", str(root / "moved"), "--report", str(root / "report.md")]))
            self.assertIn("proot_5.1.107.105", (root / "report.md").read_text(encoding="utf-8"))
            self.assertEqual(2, watch.main(base + ["--index-file", str(root / "empty")]))
            self.assertEqual(2, watch.main(["--build-file", str(root / "no-pins.kts"), "--index-file", str(root / "same")]))
            self.assertEqual(2, watch.main(["--build-file", str(root / "missing.kts"), "--index-file", str(root / "same")]))


if __name__ == "__main__":
    unittest.main()
