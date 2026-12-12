#!/usr/bin/env python3
"""Builds the privacy and terms pages for the Pages site from the Markdown in docs/.

site/stage.sh runs this at deploy time, so /privacy/ and /terms/ are always the text of
docs/PRIVACY.md and docs/TERMS_OF_SERVICE.md; there is no hand-kept HTML copy.

    python3 site/legal_pages.py OUT_DIR [REPO_ROOT]

writes OUT_DIR/privacy/index.html and OUT_DIR/terms/index.html in the style of site/site.css.

The converter handles the subset those documents use and nothing more, with no dependencies:
headings (with GitHub-style ids, so `#fragment` links keep working), paragraphs, bullet and
numbered lists (nested), block quotes, tables, fenced code blocks, horizontal rules, and the inline
forms code spans, **strong**, *emphasis*, _emphasis_ and [links](target). Text is HTML-escaped;
raw HTML in the Markdown is shown as text, never passed through. A relative link (to another
document in the repository) becomes an absolute link into the repository on GitHub, because the
published site holds only these pages.
"""
import html
import os
import posixpath
import re
import sys

REPO_URL = "https://github.com/HereLiesAz/aive"
BLOB_URL = REPO_URL + "/blob/main/"

# (URL directory, source Markdown relative to the repository root)
PAGES = [
    ("privacy", "docs/PRIVACY.md"),
    ("terms", "docs/TERMS_OF_SERVICE.md"),
]

_LIST = re.compile(r"^(\s*)([-*+]|\d+[.)])\s+(.*)$")
_HEADING = re.compile(r"^(#{1,6})\s+(.*?)\s*#*\s*$")
_FENCE = re.compile(r"^\s*(```+|~~~+)\s*([\w+-]*)\s*$")
_RULE = re.compile(r"^\s*([-*_])(\s*\1){2,}\s*$")
_TABLE_SEP = re.compile(r"^\s*\|?\s*:?-{1,}:?\s*(\|\s*:?-{1,}:?\s*)*\|?\s*$")
_SCHEME = re.compile(r"^[a-zA-Z][a-zA-Z0-9+.-]*:")


def slug(text):
    """The heading id GitHub gives `text`, so in-document links written for GitHub still land."""
    text = re.sub(r"`([^`]*)`", r"\1", text)
    text = re.sub(r"\[([^\]]*)\]\([^)]*\)", r"\1", text)
    text = re.sub(r"[*_]", "", text.strip().lower())
    text = re.sub(r"[^\w\- ]", "", text, flags=re.UNICODE)
    return text.replace(" ", "-")


def _resolve(target, source_rel):
    if not target or target.startswith("#") or _SCHEME.match(target):
        return target
    path, hash_, frag = target.partition("#")
    joined = posixpath.normpath(posixpath.join(posixpath.dirname(source_rel), path))
    return BLOB_URL + joined + (hash_ + frag if hash_ else "")


def inline(text, source_rel=""):
    """Renders the inline forms of one run of text to HTML."""
    held = []

    def hold(markup):
        held.append(markup)
        return "\x00%d\x00" % (len(held) - 1)

    text = re.sub(r"`([^`]+)`", lambda m: hold("<code>%s</code>" % html.escape(m.group(1), quote=False)), text)
    text = html.escape(text, quote=False)

    def emphasis(s):
        s = re.sub(r"\*\*(?=\S)(.+?)(?<=\S)\*\*", r"<strong>\1</strong>", s)
        s = re.sub(r"(?<![\w*])\*(?=[^\s*])(.+?)(?<=[^\s*])\*(?![\w*])", r"<em>\1</em>", s)
        s = re.sub(r"(?<![\w])_(?=[^\s_])(.+?)(?<=[^\s_])_(?![\w])", r"<em>\1</em>", s)
        return s

    def link(m):
        href = html.unescape(m.group(2))
        if _SCHEME.match(href) and href.split(":", 1)[0].lower() not in ("http", "https", "mailto"):
            return hold(emphasis(m.group(1)))  # no javascript:, data: and the like: the text, not a link
        href = _resolve(href, source_rel)
        return hold('<a href="%s">%s</a>' % (html.escape(href, quote=True), emphasis(m.group(1))))

    text = re.sub(r"\[((?:[^\]\\]|\\.)+)\]\(\s*((?:[^()\s]|\([^()\s]*\))+)\s*\)", link, text)
    text = re.sub(r"&lt;(https?://[^\s&]+)&gt;", lambda m: hold('<a href="%s">%s</a>' % (html.escape(m.group(1)), html.escape(m.group(1)))), text)
    text = emphasis(text)
    # Held markup may itself hold earlier markup (a code span inside a link's text).
    while "\x00" in text:
        text = re.sub(r"\x00(\d+)\x00", lambda m: held[int(m.group(1))], text)
    return text


def _indent(line):
    return len(line) - len(line.lstrip(" "))


def _starts_block(line):
    return bool(
        _HEADING.match(line) or _FENCE.match(line) or _RULE.match(line)
        or line.lstrip().startswith(">") or _LIST.match(line)
    )


class _Renderer:
    def __init__(self, source_rel):
        self.source_rel = source_rel
        self.ids = {}
        self.title = None

    def heading_id(self, text):
        base = slug(text)
        seen = self.ids.get(base, 0)
        self.ids[base] = seen + 1
        return base if seen == 0 else "%s-%d" % (base, seen)

    def blocks(self, lines):
        out, i, n = [], 0, len(lines)
        while i < n:
            line = lines[i]
            if not line.strip():
                i += 1
                continue
            m = _FENCE.match(line)
            if m:
                marker, i = m.group(1), i + 1
                body = []
                while i < n and not self.closes(lines[i], marker):
                    body.append(lines[i])
                    i += 1
                i += 1
                out.append("<pre><code>%s</code></pre>" % html.escape("\n".join(body), quote=False))
                continue
            m = _HEADING.match(line)
            if m:
                level, text = len(m.group(1)), m.group(2)
                if level == 1 and self.title is None:
                    self.title = re.sub(r"[`*_]", "", text)
                out.append('<h%d id="%s">%s</h%d>' % (level, self.heading_id(text), inline(text, self.source_rel), level))
                i += 1
                continue
            if _RULE.match(line):
                out.append("<hr />")
                i += 1
                continue
            if line.lstrip().startswith(">"):
                quote = []
                while i < n and lines[i].lstrip().startswith(">"):
                    quote.append(re.sub(r"^\s*>\s?", "", lines[i]))
                    i += 1
                out.append("<blockquote>%s</blockquote>" % "\n".join(self.blocks(quote)))
                continue
            if "|" in line and i + 1 < n and _TABLE_SEP.match(lines[i + 1]) and "-" in lines[i + 1]:
                header = self.cells(line)
                i += 2
                rows = []
                while i < n and lines[i].strip() and "|" in lines[i]:
                    rows.append(self.cells(lines[i]))
                    i += 1
                head = "".join('<th scope="col">%s</th>' % inline(c, self.source_rel) for c in header)
                body = "".join(
                    "<tr>%s</tr>" % "".join("<td>%s</td>" % inline(c, self.source_rel) for c in row) for row in rows
                )
                out.append('<div class="table-scroll"><table><thead><tr>%s</tr></thead><tbody>%s</tbody></table></div>' % (head, body))
                continue
            if _LIST.match(line):
                markup, i = self.list(lines, i)
                out.append(markup)
                continue
            para = [line.strip()]
            i += 1
            while i < n and lines[i].strip() and not _starts_block(lines[i]):
                para.append(lines[i].strip())
                i += 1
            out.append("<p>%s</p>" % inline(" ".join(para), self.source_rel))
        return out

    @staticmethod
    def closes(line, marker):
        line = line.strip()
        return len(line) >= len(marker) and line == marker[0] * len(line)

    @staticmethod
    def cells(row):
        row = row.strip()
        if row.startswith("|"):
            row = row[1:]
        if row.endswith("|") and not row.endswith("\\|"):
            row = row[:-1]
        return [c.strip().replace("\\|", "|") for c in re.split(r"(?<!\\)\|", row)]

    def list(self, lines, i):
        n = len(lines)
        first = _LIST.match(lines[i])
        base = len(first.group(1))
        ordered = first.group(2)[0].isdigit()
        items = []
        while i < n:
            m = _LIST.match(lines[i])
            if not m or len(m.group(1)) != base or m.group(2)[0].isdigit() != ordered:
                break
            content_col = m.start(3)
            body = [m.group(3)]
            i += 1
            while i < n:
                line = lines[i]
                if not line.strip():
                    j = i + 1
                    while j < n and not lines[j].strip():
                        j += 1
                    if j < n and _indent(lines[j]) > base:
                        body.append("")
                        i += 1
                        continue
                    break
                if _indent(line) > base:
                    body.append(line[min(content_col, _indent(line)):])
                    i += 1
                    continue
                if _LIST.match(line) or _starts_block(line):
                    break
                body.append(line.strip())  # a lazy continuation of the item's text
                i += 1
            items.append(body)
        rendered = []
        for body in items:
            parts = self.blocks(body)
            if parts and parts[0].startswith("<p>") and parts[0].endswith("</p>"):
                parts[0] = parts[0][3:-4]
            rendered.append("<li>%s</li>" % "\n".join(parts))
        tag = "ol" if ordered else "ul"
        return "<%s>\n%s\n</%s>" % (tag, "\n".join(rendered), tag), i


def convert(markdown, source_rel=""):
    """Returns (title, html_body) for a Markdown document. `source_rel` is its path in the repository."""
    renderer = _Renderer(source_rel)
    body = renderer.blocks(markdown.replace("\r\n", "\n").replace("\t", "    ").split("\n"))
    return renderer.title or "", "\n".join(body)


PAGE = """<!doctype html>
<html lang="en">
<head>
    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <meta name="theme-color" content="#000000" />
    <title>{title}</title>
    <meta name="description" content="{title}, as published in the repository." />
    <link rel="icon" href="../apps/aive.png" />
    <link rel="preload" href="../assets/azrienoch-latin.woff2" as="font" type="font/woff2" crossorigin />
    <link rel="stylesheet" href="../site.css" />
</head>
<body>
<a class="skip" href="#main">Skip to content</a>

<header class="wrap legal-head">
    <a href="../">The Aive</a>
</header>

<main id="main" class="wrap legal">
{body}
<p class="fine">This page is generated from <a href="{source_url}">{source_rel}</a> when the site is deployed.</p>
</main>

<footer class="wrap footer">
    <a href="../app/">Web app</a>
    <a href="../apps/">Downloads</a>
    <a href="https://github.com/HereLiesAz/aive/releases">Releases</a>
    <a href="../privacy/">Privacy</a>
    <a href="../terms/">Terms</a>
    <a href="https://github.com/HereLiesAz/aive">Source</a>
</footer>
</body>
</html>
"""


def render_page(markdown, source_rel):
    title, body = convert(markdown, source_rel)
    return PAGE.format(
        title=html.escape(title or source_rel, quote=True),
        body=body,
        source_url=html.escape(BLOB_URL + source_rel, quote=True),
        source_rel=html.escape(source_rel),
    )


def build(out_dir, repo_root):
    for directory, source_rel in PAGES:
        with open(os.path.join(repo_root, source_rel), encoding="utf-8") as f:
            page = render_page(f.read(), source_rel)
        target = os.path.join(out_dir, directory)
        os.makedirs(target, exist_ok=True)
        with open(os.path.join(target, "index.html"), "w", encoding="utf-8") as f:
            f.write(page)


def main(argv):
    if len(argv) < 2:
        print(__doc__, file=sys.stderr)
        return 2
    root = argv[2] if len(argv) > 2 else os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
    build(argv[1], os.path.abspath(root))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
