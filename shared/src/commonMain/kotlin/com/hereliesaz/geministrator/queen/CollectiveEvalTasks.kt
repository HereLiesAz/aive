package com.hereliesaz.geministrator.queen

import kotlinx.serialization.Serializable

/*
 * A task set for [CollectiveEvalHarness] (docs/Collective-Evaluation.md). Every task is made from a seed and its right answer is worked
 * out by trying every possibility, so no model and no person judges an answer. The same seed gives the same tasks on every device.
 * The tasks are made, and an answer read, in Rust (`aive-queen`, module `eval`).
 */

/** One task and the whole number that is its right answer. */
data class CheckedEvalTask(val task: EvalTask, val answer: Long)

@Serializable
private data class EvalTaskSet(val count: Int, val seed: Int)

@Serializable
private data class EvalMadeTask(val id: String, val prompt: String, val answer: Long)

@Serializable
private data class EvalVerifying(val expected: Long?, val answer: String)

object CollectiveEvalTasks {
    /** [count] tasks of [seed], the kinds in turn. */
    fun of(count: Int, seed: Int): List<CheckedEvalTask> {
        require(count > 0) { "At least one task is needed" }
        return askQueenRules<EvalTaskSet, List<EvalMadeTask>>("eval.tasks", EvalTaskSet(count, seed))
            .map { CheckedEvalTask(EvalTask(it.id, it.prompt), it.answer) }
    }

    /** Right only when the answer is the task's own number; anything else, no number included, is wrong. */
    fun verifier(tasks: List<CheckedEvalTask>): EvalVerifier {
        val right = tasks.associate { it.task.id to it.answer }
        return EvalVerifier { task, answer -> askQueenRules("eval.verify", EvalVerifying(right[task.id], answer)) }
    }

    /** What a reply is asked to end with. */
    const val ANSWER_LINE: String = "ANSWER:"

    /** The number on the last `ANSWER:` line of a model's [reply], as plain digits, or "" when there is none. */
    fun finalAnswer(reply: String): String = askQueenRules("eval.finalAnswer", reply)
}
