import ast
import json
import unittest

import make_notebook


class MakeNotebookTest(unittest.TestCase):
    def test_the_committed_notebook_is_what_the_generator_writes(self):
        self.assertEqual(
            make_notebook.render(), make_notebook.TARGET.read_text(encoding="utf-8"),
            "aive_refinement_levels.ipynb is stale: run python3 tools/refinement_training/make_notebook.py",
        )

    def test_every_code_cell_parses_once_magics_are_removed(self):
        for cell in json.loads(make_notebook.render())["cells"]:
            if cell["cell_type"] == "code":
                ast.parse("".join("\n" if line.startswith("%") else line for line in cell["source"]))


if __name__ == "__main__":
    unittest.main()
