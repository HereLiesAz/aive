package com.hereliesaz.geministrator.queen

import kotlinx.serialization.Serializable

/*
 * The runner that feeds CollectiveEvaluation.kt. It runs the same tasks in the
 * three modes under one stated budget, with whatever agents it is given (a fake provider in tests; real providers in a live run, which is
 * the part this file cannot do), asks a deterministic verifier for each outcome, and records [Trial]s. It makes no claim about what the
 * numbers mean: the metrics only count verified outcomes, and a mode that could not afford a step simply does not take it.
 * Who is asked next, and what they are shown, is decided in Rust (`aive-queen`, module `eval`).
 */

/** One agent's reply and what it cost, in the run's single budget unit. [shown] is what others are given of it: its working as well as its answer. */
data class EvalReply(val answer: String, val cost: Double, val shown: String = answer)

/** An agent under test. [estimate] is what one call is expected to cost, used to decide before calling whether the budget allows it. */
interface EvalAgent {
    val id: String
    val estimate: Double
    /** [others] is what the other agents said in the previous round (empty in a first, independent round). */
    suspend fun answer(task: EvalTask, others: List<String>): EvalReply
}

data class EvalTask(val id: String, val prompt: String)

/** Decides whether an answer is right: a test, a checksum, a Keeper ruling. Unverified means it could not say. */
fun interface EvalVerifier {
    fun verify(task: EvalTask, answer: String): Verified
    /** The agent's own correctness where it can be told (for error correlation); null when the verifier cannot say. */
    fun correct(task: EvalTask, answer: String): Boolean? = when (verify(task, answer)) { Verified.Pass -> true; Verified.Fail -> false; Verified.Unverified -> null }
}

/** What a trial cost besides budget: sequential rounds (a latency proxy) and answers shown to other agents (communication overhead). */
@Serializable
data class TrialOverhead(val taskId: String, val mode: EvalMode, val rounds: Int, val messagesShown: Int)

/** A call made for a task, with what every agent expected a call to cost when it was chosen. */
@Serializable
private data class EvalCall(val estimates: List<Double>, val cost: Double, val answer: String)

@Serializable
private data class EvalRun(val budget: Double, val same: List<Int>, val estimates: List<Double>, val made: List<EvalCall>)

/** Who to call next, and which earlier calls' replies they are shown. */
@Serializable
private data class EvalNextCall(val agent: Int, val hears: List<Int>)

@Serializable
private data class EvalTurn(val agent: Int, val reply: Int)

@Serializable
private data class EvalWay(
    val mode: EvalMode,
    val spent: Double,
    val rounds: Int,
    val shown: Int,
    val first: List<EvalTurn>,
    val chosen: Int?,
    val positions: List<String>,
)

@Serializable
private data class EvalRunStep(val ask: EvalNextCall?, val ways: List<EvalWay>)

object CollectiveEvalHarness {
    /**
     * Runs every task in every mode with at most [budget] each, and what the collective spent is what the other two may spend, so that
     * none does better or worse for having spent more. In every mode each agent first answers alone, once.
     * Collective: each agent then sees the others' answers and answers again (each only if the budget allows); the majority of the last
     * round stands and every distinct last-round position is kept as dissent.
     * Isolated: the agents go on answering alone, in turn, while the budget lasts; the majority of all answers stands.
     * Centralized: they go on in the same way until one more answer can be paid for; the first agent then decides after seeing them all.
     */
    suspend fun run(
        tasks: List<EvalTask>, agents: List<EvalAgent>, verifier: EvalVerifier, budget: Double,
    ): Pair<List<Trial>, List<TrialOverhead>> {
        require(agents.size >= 2) { "A comparison needs at least two agents" }
        val trials = ArrayList<Trial>()
        val overhead = ArrayList<TrialOverhead>()
        // Agents that are equal are one to her: none of them is shown what another of them said.
        val same = agents.map { agents.indexOf(it) }
        for (task in tasks) {
            val replies = ArrayList<EvalReply>()
            val made = ArrayList<EvalCall>()
            var step: EvalRunStep
            while (true) {
                val estimates = agents.map { it.estimate }
                step = askQueenRules("eval.harness", EvalRun(budget, same, estimates, made))
                val next = step.ask ?: break
                val agent = agents[next.agent]
                val reply = agent.answer(task, next.hears.map { replies[it].shown })
                replies += reply
                made += EvalCall(estimates, reply.cost, reply.answer)
            }
            for (way in step.ways) {
                val chosen = way.chosen?.let { replies[it].answer }
                val verdict = if (chosen == null) Verified.Unverified else verifier.verify(task, chosen)
                trials += Trial(
                    taskId = task.id, mode = way.mode, budgetSpent = way.spent, verified = verdict,
                    initialAnswers = way.first.map { turn ->
                        val answer = replies[turn.reply].answer
                        AgentAnswer(agents[turn.agent].id, answer, verifier.correct(task, answer))
                    },
                    finalPositions = way.positions.toSet(),
                )
                overhead += TrialOverhead(task.id, way.mode, way.rounds, way.shown)
            }
        }
        return trials to overhead
    }

    /** The most common answer (ties go to the earliest); null with no answers. */
    fun majority(answers: List<String>): String? = askQueenRules<List<String>, Int?>("eval.majority", answers)?.let { answers[it] }
}

@Serializable
private data class EvalAveraging(val overhead: List<TrialOverhead>, val mode: EvalMode)

/** Mean sequential rounds per trial in [mode] (a latency proxy, not a clock); null with no trials. */
fun meanRounds(overhead: List<TrialOverhead>, mode: EvalMode): Double? =
    askQueenRules("eval.meanRounds", EvalAveraging(overhead, mode))

/** Mean answers shown to other agents per trial in [mode]: how much talk the mode needed; null with no trials. */
fun meanMessagesShown(overhead: List<TrialOverhead>, mode: EvalMode): Double? =
    askQueenRules("eval.meanMessagesShown", EvalAveraging(overhead, mode))
