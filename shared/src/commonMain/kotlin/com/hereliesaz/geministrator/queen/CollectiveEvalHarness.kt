package com.hereliesaz.geministrator.queen

/*
 * The runner that feeds CollectiveEvaluation.kt (docs/roadmap.md, "Research-informed collective evaluation"). It runs the same tasks in the
 * three modes under one stated budget, with whatever agents it is given (a fake provider in tests; real providers in a live run, which is
 * the part this file cannot do), asks a deterministic verifier for each outcome, and records [Trial]s. It makes no claim about what the
 * numbers mean: the metrics only count verified outcomes, and a mode that could not afford a step simply does not take it.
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
data class TrialOverhead(val taskId: String, val mode: EvalMode, val rounds: Int, val messagesShown: Int)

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
        for (task in tasks) {
            var allowed = budget
            // The collective first: its spending is the others' budget.
            for (mode in listOf(EvalMode.Collective, EvalMode.Isolated, EvalMode.Centralized)) {
                var spent = 0.0
                var rounds = 0
                var shown = 0
                suspend fun ask(agent: EvalAgent, others: List<String>): EvalReply? {
                    if (spent + agent.estimate > allowed) return null
                    return agent.answer(task, others).also { spent += it.cost }
                }
                // Round one is the same in every mode: separate, independent answers.
                val first = agents.mapNotNull { agent -> ask(agent, emptyList())?.let { agent to it } }
                if (first.isNotEmpty()) rounds = 1
                var last = first
                /** More separate answers, agent by agent, while one more and [kept] can be paid for. A free answer ends it: it would never run out. */
                suspend fun more(kept: Double) {
                    if (first.size < agents.size) return
                    var turn = 0
                    while (spent + agents[turn % agents.size].estimate + kept <= allowed) {
                        val agent = agents[turn++ % agents.size]
                        val before = spent
                        val reply = ask(agent, emptyList()) ?: return
                        last = last + (agent to reply)
                        if (spent <= before) return
                    }
                }
                when (mode) {
                    EvalMode.Isolated -> more(kept = 0.0)
                    EvalMode.Centralized -> {
                        val decider = agents.first()
                        more(kept = decider.estimate)
                        val said = last.map { it.second.shown }
                        val decided = ask(decider, said)
                        if (decided != null) { rounds = 2; shown += said.size; last = listOf(decider to decided) }
                    }
                    EvalMode.Collective -> {
                        val round = agents.mapNotNull { agent ->
                            val said = first.filter { it.first != agent }.map { it.second.shown }
                            ask(agent, said)?.also { shown += said.size }?.let { agent to it }
                        }
                        if (round.isNotEmpty()) { rounds = 2; last = round }
                    }
                }
                val chosen = majority(last.map { it.second.answer })
                val verdict = if (chosen == null) Verified.Unverified else verifier.verify(task, chosen)
                trials += Trial(
                    taskId = task.id, mode = mode, budgetSpent = spent, verified = verdict,
                    initialAnswers = first.map { (agent, reply) -> AgentAnswer(agent.id, reply.answer, verifier.correct(task, reply.answer)) },
                    finalPositions = if (mode == EvalMode.Collective) last.map { it.second.answer.trim().lowercase() }.toSet() else setOfNotNull(chosen?.trim()?.lowercase()),
                )
                overhead += TrialOverhead(task.id, mode, rounds, shown)
                if (mode == EvalMode.Collective) allowed = spent
            }
        }
        return trials to overhead
    }

    /** The most common answer (ties go to the earliest); null with no answers. */
    fun majority(answers: List<String>): String? {
        if (answers.isEmpty()) return null
        val counts = LinkedHashMap<String, Int>()
        answers.forEach { counts[it.trim().lowercase()] = (counts[it.trim().lowercase()] ?: 0) + 1 }
        val best = counts.maxByOrNull { it.value }!!.key
        return answers.first { it.trim().lowercase() == best }
    }
}

/** Mean sequential rounds per trial in [mode] (a latency proxy, not a clock); null with no trials. */
fun meanRounds(overhead: List<TrialOverhead>, mode: EvalMode): Double? =
    overhead.filter { it.mode == mode }.takeIf { it.isNotEmpty() }?.map { it.rounds }?.average()

/** Mean answers shown to other agents per trial in [mode]: how much talk the mode needed; null with no trials. */
fun meanMessagesShown(overhead: List<TrialOverhead>, mode: EvalMode): Double? =
    overhead.filter { it.mode == mode }.takeIf { it.isNotEmpty() }?.map { it.messagesShown }?.average()
