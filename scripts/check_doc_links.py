#!/usr/bin/env python3
"""Fail when a relative Markdown link in README.md, docs/README.md or docs/**/*.md does not resolve.

Checks the file part of every inline link and image (`[text](target)`), and when the target is a
Markdown file with a `#fragment`, that a heading with that anchor exists. Links with a scheme
(https:, mailto:) and bare `#fragment` links to the same file are checked only for the anchor.
Fenced code blocks (``` or ~~~) and inline code spans are skipped.

Usage: python3 scripts/check_doc_links.py [repo-root]
"""
import re
import sys
from pathlib import Path
from urllib.parse import unquote

LINK = re.compile(r"!?\[(?:[^\]\\]|\\.)*\]\(\s*(<[^>]*>|[^)\s]*)(?:\s+(?:\"[^\"]*\"|'[^']*'))?\s*\)")
FENCE = re.compile(r"^\s*(```|~~~)")
HEADING = re.compile(r"^#{1,6}\s+(.*?)\s*#*\s*$")


def slug(text: str) -> str:
    text = re.sub(r"`([^`]*)`", r"\1", text)
    text = re.sub(r"\[([^\]]*)\]\([^)]*\)", r"\1", text)
    text = text.strip().lower()
    text = re.sub(r"[^\w\- ]", "", text, flags=re.UNICODE)
    return text.replace(" ", "-")


def prose_lines(path: Path):
    fenced = None
    for n, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        m = FENCE.match(line)
        if m:
            fenced = None if fenced == m.group(1) else (fenced or m.group(1))
            continue
        if fenced:
            continue
        yield n, re.sub(r"`[^`]*`", "", line)


def anchors(path: Path):
    seen, out = {}, set()
    for _, line in prose_lines(path):
        m = HEADING.match(line)
        if m:
            s = slug(m.group(1))
            k = seen.get(s, 0)
            seen[s] = k + 1
            out.add(s if k == 0 else f"{s}-{k}")
    return out


def main() -> int:
    root = Path(sys.argv[1] if len(sys.argv) > 1 else ".").resolve()
    files = [root / "README.md", root / "docs" / "README.md"] + sorted((root / "docs").rglob("*.md"))
    files = [f for f in dict.fromkeys(files) if f.is_file()]
    cache, bad, count = {}, [], 0
    for f in files:
        for n, line in prose_lines(f):
            for m in LINK.finditer(line):
                target = m.group(1).strip("<>")
                if not target or re.match(r"^[a-zA-Z][a-zA-Z0-9+.-]*:", target):
                    continue
                count += 1
                path_part, _, frag = target.partition("#")
                dest = f if not path_part else (f.parent / unquote(path_part)).resolve()
                if not dest.exists():
                    bad.append(f"{f.relative_to(root)}:{n}: {target} (no such file)")
                    continue
                if frag and dest.suffix == ".md":
                    a = cache.setdefault(dest, anchors(dest))
                    if unquote(frag).lower() not in a:
                        bad.append(f"{f.relative_to(root)}:{n}: {target} (no such heading)")
    for b in bad:
        print(b)
    print(f"checked {count} relative links in {len(files)} files: {len(bad)} broken")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
