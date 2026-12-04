#!/usr/bin/env python3
"""Checks Termux's package index against the proot pins in androidApp/build.gradle.kts.

The Linux runtime that runs the vendors' command-line agents on a phone (docs/Local-CLI-Agents.md, "On a phone") gets its proot packages from Termux's
repository, pinned by version and SHA-256 in `fetchAndroidProotRuntime`. Termux keeps only the newest version of each package, so a pin goes stale the
day Termux publishes a newer one, and a build then fails (or, before that was made loud, shipped without the runtime). This reads the pins and compares them
with Termux's own index, so a change is seen the day it happens instead of the day a build breaks.

Exit status: 0 the pins are still what Termux serves; 1 something moved, was rebuilt or is gone (the report says what to update); 2 the index or the
pins could not be read (a network or format problem, not a change).
"""
from __future__ import annotations

import argparse
import gzip
import re
import sys
import urllib.request
from dataclasses import dataclass
from pathlib import Path

INDEX_URL = "https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages.gz"
BUILD_FILE = "androidApp/build.gradle.kts"

# A pin in fetchAndroidProotRuntime: "$base/p/proot/proot_5.1.107.104_aarch64.deb", "<sha256>"
_PIN = re.compile(r'"(?:\$base/)?([a-z0-9]+/([a-z0-9+.\-]+)/([^"/]+_aarch64\.deb))",\s*"([0-9a-f]{64})"')


@dataclass(frozen=True)
class Pin:
    package: str
    path: str
    sha256: str

    @property
    def filename(self) -> str:
        return self.path.rsplit("/", 1)[-1]


@dataclass(frozen=True)
class Entry:
    package: str
    version: str
    filename: str
    sha256: str


@dataclass(frozen=True)
class Finding:
    package: str
    kind: str  # "gone", "newer" or "rebuilt"
    detail: str


def read_pins(build_file_text: str) -> list[Pin]:
    """The pins in the build file, in order. Empty when there are none (the caller treats that as unreadable)."""
    return [Pin(package=m.group(2), path=m.group(1), sha256=m.group(4)) for m in _PIN.finditer(build_file_text)]


def parse_index(index_text: str) -> dict[str, Entry]:
    """Termux's Packages index (Debian control stanzas) by package name; a stanza with no name or hash is skipped."""
    entries: dict[str, Entry] = {}
    for stanza in index_text.split("\n\n"):
        fields: dict[str, str] = {}
        for line in stanza.splitlines():
            if line.startswith((" ", "\t")) or ": " not in line:
                continue
            key, value = line.split(": ", 1)
            fields[key] = value.strip()
        name, version, filename, sha = fields.get("Package"), fields.get("Version"), fields.get("Filename"), fields.get("SHA256")
        if name and version and filename and sha:
            entries[name] = Entry(name, version, filename.rsplit("/", 1)[-1], sha)
    return entries


def compare(pins: list[Pin], index: dict[str, Entry]) -> list[Finding]:
    """What differs between what the build pins and what Termux serves now."""
    findings: list[Finding] = []
    for pin in pins:
        entry = index.get(pin.package)
        if entry is None:
            findings.append(Finding(pin.package, "gone", f"`{pin.package}` is no longer in Termux's index; `{pin.filename}` will 404."))
        elif entry.filename != pin.filename:
            findings.append(Finding(
                pin.package, "newer",
                f"Termux now serves `{entry.filename}` (version {entry.version}, SHA-256 `{entry.sha256}`); the build pins `{pin.filename}`, which Termux will drop.",
            ))
        elif entry.sha256 != pin.sha256:
            findings.append(Finding(
                pin.package, "rebuilt",
                f"`{pin.filename}` was rebuilt under the same name: Termux's SHA-256 is `{entry.sha256}`, the build pins `{pin.sha256}`, so the build will refuse it.",
            ))
    return findings


def report(pins: list[Pin], findings: list[Finding]) -> str:
    """A markdown report: what changed and exactly what to update, or that nothing did."""
    if not findings:
        return "Termux's proot packages are unchanged: " + ", ".join(f"`{p.filename}`" for p in pins) + ".\n"
    lines = ["Termux's proot packages changed under the pins in `androidApp/build.gradle.kts` (`fetchAndroidProotRuntime`).", ""]
    lines += [f"- **{f.package}** ({f.kind}): {f.detail}" for f in findings]
    lines += [
        "",
        "To update: change the pins (path and SHA-256) in `fetchAndroidProotRuntime`, the table in `THIRD_PARTY_NOTICES.md` and `AndroidCliRuntimePins` "
        "to the versions above, check that `libproot.so` still names `libtalloc.so.2` (the build rewrites it), and run the Android build.",
    ]
    return "\n".join(lines) + "\n"


def fetch_index(url: str = INDEX_URL) -> str:
    with urllib.request.urlopen(url, timeout=60) as response:  # noqa: S310 - a fixed https address
        return gzip.decompress(response.read()).decode("utf-8", "replace")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--build-file", default=BUILD_FILE)
    parser.add_argument("--index-file", help="a local Packages file (plain text), instead of fetching Termux's")
    parser.add_argument("--report", help="write the markdown report here as well as printing it")
    args = parser.parse_args(argv)
    try:
        pins = read_pins(Path(args.build_file).read_text(encoding="utf-8"))
        if not pins:
            print(f"No proot pins found in {args.build_file}: the build file's format changed, so this check must be updated.", file=sys.stderr)
            return 2
        index_text = Path(args.index_file).read_text(encoding="utf-8") if args.index_file else fetch_index()
        index = parse_index(index_text)
        if not index:
            print("Termux's index was empty or not in the expected format.", file=sys.stderr)
            return 2
    except OSError as failure:
        print(f"Could not read the pins or Termux's index: {failure}", file=sys.stderr)
        return 2
    findings = compare(pins, index)
    text = report(pins, findings)
    print(text)
    if args.report:
        Path(args.report).write_text(text, encoding="utf-8")
    return 1 if findings else 0


if __name__ == "__main__":
    raise SystemExit(main())
