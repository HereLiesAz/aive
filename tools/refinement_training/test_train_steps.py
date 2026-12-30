import json
import tempfile
import unittest
from pathlib import Path

import build_corpus as bc
import train_steps as t


def step(run, objective, answer, verdict="approve", at=1, given=None, source="test"):
    return {
        "schema": bc.RECORD_SCHEMA, "id": f"{run}/s/step/a1", "kind": "step", "ladder": run, "taskId": "s", "attempt": 1,
        "objective": objective, "given": given, "artifact": answer, "gateVerdict": verdict, "labelSource": source,
        "role": "engineer", "capturedAtEpochMillis": at,
    }


def many(count):
    """Enough steps to be ready: each done well once and badly once, in answers of the same length."""
    return [
        step(f"run{i}-{verdict}", f"Do {i}", f"{word} {i:04d}", verdict)
        for i in range(count) for verdict, word in (("approve", "good"), ("reject", "poor"))
    ]


def corpus(records):
    directory = Path(tempfile.mkdtemp())
    source = directory / "examples.jsonl"
    source.write_text("\n".join(json.dumps(record) for record in records), encoding="utf-8")
    return bc.main(["--input", str(source), "--out", str(directory / "out")]), directory / "out"


class StepCorpusTest(unittest.TestCase):
    def test_a_row_is_what_was_asked_what_was_answered_and_whether_it_was_accepted(self):
        rows = bc.build_steps([step("r1", "Do it", "done", given="the notes"), step("r2", "Do it", "botched", "revise", source="review")])
        self.assertEqual([True, False], [row["label"] for row in rows])
        self.assertEqual("Do it\n\nWork this builds on:\nthe notes", rows[0]["prompt"][1]["content"])
        self.assertEqual([{"role": "assistant", "content": "done"}], rows[0]["completion"])
        self.assertEqual(rows[0]["split"], rows[1]["split"], "every answer to one step is on one side")
        self.assertIn("label:review", rows[1]["tags"])

    def test_the_latest_verdict_on_an_answer_wins_in_one_file_and_across_files(self):
        first, later = step("r1", "Do it", "done", at=1), step("r2", "Do it", "done", "reject", at=2)
        for records in ([first, later], [later, first]):
            rows = bc.build_steps(records)
            self.assertEqual([False], [row["label"] for row in rows])
        directory = Path(tempfile.mkdtemp())
        paths = []
        for number, record in enumerate((step("r", "Do it", "done", at=1), step("r", "Do it", "done", "reject", at=9))):
            paths.append(directory / f"{number}.jsonl")
            paths[-1].write_text(json.dumps(record), encoding="utf-8")
        for order in (paths, paths[::-1]):
            self.assertEqual(["reject"], [record["gateVerdict"] for record in bc.merge_records(order)])

    def test_cut_empty_and_unjudged_answers_and_levels_are_left_out(self):
        level = {**step("r", "Do it", "x"), "kind": "level"}
        records = [step("a", "Do it", "x" * bc.APP_TEXT_LIMIT), step("b", "Do it", ""), step("c", "Do it", "x", None), level]
        self.assertEqual([], bc.build_steps(records))

    def test_ranking_counts_pairs_and_length_is_a_shortcut_either_way_round(self):
        self.assertEqual(1.0, bc.ranking([(2.0, True), (1.0, False)]))
        self.assertEqual(0.5, bc.ranking([(1.0, True), (1.0, False)]))
        self.assertEqual(0.5, bc.ranking([(1.0, True)]))
        rows = bc.build_steps([step("a", "Do it", "ok"), step("b", "Do it", "a long wrong answer", "reject")])
        self.assertEqual(1.0, bc.length_shortcut(rows))

    def test_steps_alone_make_a_corpus_and_it_is_ready_only_with_enough_of_both_kinds(self):
        code, out = corpus(many(200))
        self.assertEqual(0, code)
        info = json.loads((out / "manifest.json").read_text())["steps"]
        self.assertEqual((200, 200), (info["accepted"], info["rejected"]))
        self.assertTrue(info["ready"], info)
        _, few = corpus([record for record in many(200) if record["gateVerdict"] == "approve"])
        self.assertFalse(json.loads((few / "manifest.json").read_text())["steps"]["ready"])


class TrainStepsTest(unittest.TestCase):
    def test_the_rarer_kind_is_weighted_up(self):
        rows = [{"label": True}] * 3 + [{"label": False}]
        self.assertEqual((1.0, 3.0), t.weights(rows))
        self.assertEqual((1.0, 1.0), t.weights(rows[:3]))

    def test_a_model_passes_only_by_beating_itself_untrained_and_length_by_more_than_the_noise(self):
        gates = {"min_test_score": 0.6}
        self.assertTrue(t.verdict(0.85, 0.55, 0.5, 60, 60, gates, ready=True)["passed"])
        self.assertFalse(t.verdict(0.85, 0.55, 0.84, 60, 60, gates, ready=True)["passed"], "length does as well")
        self.assertFalse(t.verdict(0.85, 0.55, 0.5, 2, 2, gates, ready=True)["passed"], "too few answers to tell")
        self.assertFalse(t.verdict(0.85, 0.55, 0.5, 60, 60, gates, ready=False)["passed"], "an unready corpus never passes")
        self.assertEqual(1.0, t.noise_margin(0.9, 0, 5))

    def test_a_dry_run_loads_no_model_and_refuses_what_is_not_ready(self):
        _, ready = corpus(many(200))
        self.assertEqual(0, t.main(["--corpus", str(ready), "--dry-run"]))
        _, small = corpus(many(3))
        self.assertEqual(2, t.main(["--corpus", str(small), "--dry-run"]))
        self.assertEqual(0, t.main(["--corpus", str(small), "--dry-run", "--allow-unready"]))


if __name__ == "__main__":
    unittest.main()
