"""Tests for site/legal_pages.py. Run from the repository root: python3 -m unittest discover -s site -p "test_*.py" """
import os
import re
import tempfile
import unittest

import legal_pages as lp

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))


class InlineTest(unittest.TestCase):
    def test_code_strong_and_emphasis(self):
        self.assertEqual(
            lp.inline("a `x < y` **bold** *it* _also_"),
            "a <code>x &lt; y</code> <strong>bold</strong> <em>it</em> <em>also</em>",
        )

    def test_markup_inside_code_is_left_alone(self):
        self.assertEqual(lp.inline("`**not bold**`"), "<code>**not bold**</code>")

    def test_snake_case_is_not_emphasis(self):
        self.assertEqual(lp.inline("the snake_case_name stays"), "the snake_case_name stays")

    def test_html_is_escaped_never_passed_through(self):
        self.assertEqual(lp.inline("<script>alert(1)</script> & more"), "&lt;script&gt;alert(1)&lt;/script&gt; &amp; more")

    def test_external_link_and_fragment_link_are_kept(self):
        self.assertEqual(lp.inline("[x](https://example.com/a?b=1&c=2)"), '<a href="https://example.com/a?b=1&amp;c=2">x</a>')
        self.assertEqual(lp.inline("[x](#some-heading)"), '<a href="#some-heading">x</a>')

    def test_relative_link_points_into_the_repository(self):
        self.assertEqual(
            lp.inline("[A2A](A2A.md)", "docs/PRIVACY.md"),
            '<a href="https://github.com/HereLiesAz/aive/blob/main/docs/A2A.md">A2A</a>',
        )
        self.assertEqual(
            lp.inline("[x](architecture/OBSERVABILITY.md#a)", "docs/PRIVACY.md"),
            '<a href="https://github.com/HereLiesAz/aive/blob/main/docs/architecture/OBSERVABILITY.md#a">x</a>',
        )
        self.assertEqual(
            lp.inline("[x](../LICENSE)", "docs/PRIVACY.md"),
            '<a href="https://github.com/HereLiesAz/aive/blob/main/LICENSE">x</a>',
        )

    def test_code_span_inside_link_text(self):
        self.assertEqual(
            lp.inline("[`a.md`](b.md)", "docs/X.md"),
            '<a href="https://github.com/HereLiesAz/aive/blob/main/docs/b.md"><code>a.md</code></a>',
        )

    def test_only_web_and_mail_schemes_become_links(self):
        self.assertEqual(lp.inline("[x](javascript:alert(1))"), "x")
        self.assertEqual(lp.inline("[x](data:text/html,hi)"), "x")
        self.assertEqual(lp.inline("[x](mailto:a@b.c)"), '<a href="mailto:a@b.c">x</a>')


class BlockTest(unittest.TestCase):
    def body(self, md):
        return lp.convert(md, "docs/X.md")[1]

    def test_headings_get_github_style_ids_and_the_title_is_the_first_h1(self):
        title, body = lp.convert("# Privacy Policy for `X`\n\n## Crash and ANR reports (GitHub release flavor only)\n\n## Summary\n\n## Summary\n", "docs/X.md")
        self.assertEqual(title, "Privacy Policy for X")
        self.assertIn('<h2 id="crash-and-anr-reports-github-release-flavor-only">', body)
        self.assertIn('<h2 id="summary">Summary</h2>', body)
        self.assertIn('<h2 id="summary-1">Summary</h2>', body)

    def test_paragraph_lines_are_joined(self):
        self.assertEqual(self.body("one\ntwo\n\nthree"), "<p>one two</p>\n<p>three</p>")

    def test_bullet_list(self):
        self.assertEqual(self.body("- a\n- **b**\n"), "<ul>\n<li>a</li>\n<li><strong>b</strong></li>\n</ul>")

    def test_ordered_list(self):
        self.assertEqual(self.body("1. a\n2. b\n"), "<ol>\n<li>a</li>\n<li>b</li>\n</ol>")

    def test_nested_list(self):
        out = self.body("- crash\n  - package\n  - version\n- next\n")
        self.assertEqual(out.count("<ul>"), 2)
        self.assertIn("<li>crash\n<ul>\n<li>package</li>\n<li>version</li>\n</ul></li>", out)
        self.assertIn("<li>next</li>", out)

    def test_list_item_continuation_line(self):
        self.assertEqual(self.body("- one\n  more\n- two"), "<ul>\n<li>one more</li>\n<li>two</li>\n</ul>")

    def test_table(self):
        out = self.body("| A | B |\n|---|---|\n| `x` | y \\| z |\n")
        self.assertIn('<th scope="col">A</th>', out)
        self.assertIn("<td><code>x</code></td>", out)
        self.assertIn("<td>y | z</td>", out)

    def test_fenced_code_block_with_tildes_and_backticks(self):
        self.assertEqual(self.body("~~~\na < b\n# not a heading\n~~~\n"), "<pre><code>a &lt; b\n# not a heading</code></pre>")
        self.assertEqual(self.body("```kotlin\nx\n```"), "<pre><code>x</code></pre>")

    def test_block_quote_and_rule(self):
        self.assertEqual(self.body("> quoted *text*\n\n---\n"), "<blockquote><p>quoted <em>text</em></p></blockquote>\n<hr />")


class PageTest(unittest.TestCase):
    def test_page_uses_the_site_stylesheet_and_names_its_source(self):
        page = lp.render_page("# Terms <of> Service\n\nHello.\n", "docs/TERMS_OF_SERVICE.md")
        self.assertIn('<link rel="stylesheet" href="../site.css" />', page)
        self.assertIn("<title>Terms &lt;of&gt; Service</title>", page)
        self.assertIn('<h1 id="terms-of-service">', page)
        self.assertIn("https://github.com/HereLiesAz/aive/blob/main/docs/TERMS_OF_SERVICE.md", page)

    def test_the_real_documents_build_and_keep_their_in_page_links_working(self):
        with tempfile.TemporaryDirectory() as out:
            lp.build(out, ROOT)
            for directory, source in lp.PAGES:
                path = os.path.join(out, directory, "index.html")
                self.assertTrue(os.path.getsize(path) > 500, directory)
                with open(path, encoding="utf-8") as f:
                    page = f.read()
                ids = set(re.findall(r'id="([^"]+)"', page))
                for frag in re.findall(r'href="#([^"]+)"', page):
                    self.assertIn(frag, ids, "%s links to #%s, which is not a heading" % (directory, frag))
                self.assertNotIn("](", re.sub(r"<code>.*?</code>", "", page, flags=re.S), "unconverted link in " + directory)
                self.assertNotIn("**", re.sub(r"<code>.*?</code>|<pre>.*?</pre>", "", page, flags=re.S), "unconverted bold in " + directory)
                # Every document-relative link in the source is now an absolute link.
                self.assertNotRegex(page, r'href="(?!https?:|#|\.\./|mailto:)[^"]+"')

    def test_every_heading_of_the_privacy_policy_is_in_the_page(self):
        with open(os.path.join(ROOT, "docs/PRIVACY.md"), encoding="utf-8") as f:
            src = f.read()
        page = lp.render_page(src, "docs/PRIVACY.md")
        for heading in re.findall(r"^#{2,3} (.+)$", src, flags=re.M):
            self.assertIn(">%s</h" % lp.inline(heading, "docs/PRIVACY.md"), page)


if __name__ == "__main__":
    unittest.main()
