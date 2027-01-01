package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.persistence.desktopSqlWorkflowPersistence
import com.hereliesaz.geministrator.providers.llm.TextGenerationApi
import com.hereliesaz.geministrator.providers.llm.configuredPlanningApis
import com.hereliesaz.geministrator.providers.llm.memoryTextApi
import com.hereliesaz.geministrator.providers.spentTokens
import com.hereliesaz.geministrator.queen.CollectiveEvalHarness
import com.hereliesaz.geministrator.queen.CollectiveEvalTasks
import com.hereliesaz.geministrator.queen.EvalAgent
import com.hereliesaz.geministrator.queen.EvalMode
import com.hereliesaz.geministrator.queen.EvalReply
import com.hereliesaz.geministrator.queen.EvalTask
import com.hereliesaz.geministrator.queen.Fossil
import com.hereliesaz.geministrator.queen.Trial
import com.hereliesaz.geministrator.queen.TrialOverhead
import com.hereliesaz.geministrator.queen.errorCorrelation
import com.hereliesaz.geministrator.queen.matchedBudgetGroups
import com.hereliesaz.geministrator.queen.meanMessagesShown
import com.hereliesaz.geministrator.queen.meanRounds
import com.hereliesaz.geministrator.queen.reportByMode
import com.hereliesaz.geministrator.queen.wildFossils
import com.hereliesaz.geministrator.workflow.improvement.SettingsQueenScoreStore
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * `aive eval`: the same tasks done by separate models, by models one of which decides, and by models that read each other, at equal
 * budgets, each answer checked by exact code (docs/Collective-Evaluation.md). It calls the models directly: no swarm, no memory.
 */
internal class EvalCommand(
    private val credentials: Map<String, String>,
    /** The API of `source` or `source:model`, or null when that Source has no key here. */
    private val api: (String) -> TextGenerationApi? = { named -> memoryTextApi(credentials, named.substringBefore(':'), named.substringAfter(':', "").ifBlank { null }) },
    private val linked: () -> List<String> = { configuredPlanningApis(credentials).map { it.id } },
    private val wild: () -> List<Fossil> = ::fossilsHere,
) {
    fun run(args: List<String>, output: Appendable): Int {
        if (args == listOf("--help") || args == listOf("-h")) {
            output.append(HELP).append('\n')
            return 0
        }
        if ("--arrangements" in args) return ArrangementCommand(api, linked, wild).run(args - "--arrangements", output)
        val options = Options.parse(args)
        val checked = CollectiveEvalTasks.of(options.tasks, options.seed)
        if (options.list) {
            checked.forEach { output.append("## ${it.task.id}\n${it.task.prompt}\nRight answer: ${it.answer}\n\n") }
            return 0
        }
        val names = options.agents.ifEmpty { linked().take(DEFAULT_AGENTS).let { found -> if (found.size == 1) List(DEFAULT_AGENTS) { found.single() } else found } }
        require(names.size >= 2) { "Name at least two models with --agent <source>[:<model>], or set the keys of two Sources" }
        val agents = names.mapIndexed { index, name ->
            TextEvalAgent("${index + 1}:$name", requireNotNull(api(name)) { "No key here for $name" }.pinned(), options.maxOutput)
        }
        output.append("Models: ${agents.joinToString { "${it.id} (${it.model ?: "model unknown"})" }}\n")
        output.append("At most ${options.budget} tokens for each of ${checked.size} tasks in each of ${EvalMode.entries.size} ways: ")
        output.append("${options.budget.toLong() * checked.size * EvalMode.entries.size} tokens in all.\n")
        if (!options.go) {
            output.append("Nothing was asked of any model. Add --go to do it; the models' owners bill you for it.\n")
            return 0
        }
        val (trials, overhead) = runBlocking {
            CollectiveEvalHarness.run(checked.map { it.task }, agents, CollectiveEvalTasks.verifier(checked), options.budget.toDouble())
        }
        options.out?.let { path -> File(path).writeText(trials.zip(overhead).joinToString("") { (trial, extra) -> line(trial, extra) + "\n" }) }
        report(trials, overhead, agents, options.tolerance, output)
        return 0
    }

    private fun report(trials: List<Trial>, overhead: List<TrialOverhead>, agents: List<TextEvalAgent>, tolerance: Double, output: Appendable) {
        val groups = matchedBudgetGroups(trials, tolerance).filter { it.trials.size == EvalMode.entries.size }
        output.append("\n${groups.size} of ${trials.map { it.taskId }.distinct().size} tasks cost the three ways within ${percent(tolerance)} of each other; only those are compared.\n")
        val compared = groups.map { it.taskId }.toSet()
        val talk = overhead.filter { it.taskId in compared }
        output.append("way          right  tokens a task  tokens a right answer  rounds  answers passed on\n")
        reportByMode(groups).forEach { row ->
            val spent = groups.mapNotNull { it.trials[row.mode] }.map { it.budgetSpent }.average()
            output.append(
                String.format(
                    Locale.ROOT, "%-12s %5s  %13.0f  %21s  %6.1f  %17.1f\n", row.mode.name.lowercase(), row.quality?.let(::percent) ?: "-", spent,
                    row.costPerSuccess?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "-",
                    meanRounds(talk, row.mode) ?: 0.0, meanMessagesShown(talk, row.mode) ?: 0.0,
                ),
            )
        }
        // One first answer a task: every way asks for its own, and the same model answering twice is not two tasks.
        val alone = trials.filter { it.mode == EvalMode.Isolated }
        output.append("\nHow alike the models' mistakes are when each answers alone (1 the same, 0 unrelated):\n")
        for (a in agents.indices) for (b in a + 1 until agents.size) {
            val alike = errorCorrelation(alone, agents[a].id, agents[b].id)
            output.append("${agents[a].id} and ${agents[b].id}: ${alike?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "cannot be told"}\n")
        }
        agents.filter { it.failures > 0 }.forEach { output.append("${it.id}: ${it.failures} of ${it.calls} requests failed; the last: ${it.lastFailure}\n") }
        val estimated = agents.filter { it.estimatedUse }
        if (estimated.isNotEmpty()) output.append("Tokens were estimated from the text's length for ${estimated.joinToString { it.id }}: their use was not reported.\n")
    }

    private fun line(trial: Trial, extra: TrialOverhead): String = buildJsonObject {
        put("task", trial.taskId)
        put("way", trial.mode.name.lowercase())
        put("result", trial.verified.name.lowercase())
        put("tokens", trial.budgetSpent)
        put("rounds", extra.rounds)
        put("answersPassedOn", extra.messagesShown)
        putJsonArray("firstAnswers") {
            trial.initialAnswers.forEach { first ->
                add(buildJsonObject { put("model", first.agentId); put("answer", first.answer); put("right", first.correct) })
            }
        }
        putJsonArray("lastAnswers") { trial.finalPositions.forEach { add(it) } }
    }.toString()

    private fun percent(share: Double): String = "${Math.round(share * 100)}%"

    private class Options(
        val tasks: Int, val seed: Int, val budget: Int, val maxOutput: Int, val tolerance: Double, val agents: List<String>,
        val out: String?, val list: Boolean, val go: Boolean,
    ) {
        companion object {
            fun parse(args: List<String>): Options {
                val values = HashMap<String, String>()
                val agents = mutableListOf<String>()
                var list = false
                var go = false
                var at = 0
                while (at < args.size) {
                    when (val name = args[at++]) {
                        "--list" -> list = true
                        "--go" -> go = true
                        "--agent", "--tasks", "--seed", "--budget", "--max-output", "--tolerance", "--out" -> {
                            val value = requireNotNull(args.getOrNull(at++)) { "$name needs a value" }
                            if (name == "--agent") agents += value else values[name] = value
                        }
                        else -> throw IllegalArgumentException("Unknown option $name (aive eval --help)")
                    }
                }
                fun whole(name: String, usual: Int, from: Int = 1): Int {
                    val given = values[name] ?: return usual
                    return requireNotNull(given.toIntOrNull()?.takeIf { it >= from }) { "$name must be a whole number, $from or more" }
                }
                return Options(
                    tasks = whole("--tasks", 24), seed = whole("--seed", 1, from = 0), budget = whole("--budget", 60_000),
                    maxOutput = whole("--max-output", 8_000),
                    tolerance = values["--tolerance"]?.let { requireNotNull(it.toDoubleOrNull()?.takeIf { t -> t in 0.0..1.0 }) { "--tolerance must be from 0 to 1" } } ?: 0.25,
                    agents = agents, out = values["--out"], list = list, go = go,
                )
            }
        }
    }

    companion object {
        private const val DEFAULT_AGENTS = 3
        const val HELP: String = "aive eval: the same tasks done separately, with one model deciding, and together, at equal budgets\n" +
            "  --list                    print the tasks and their right answers; no model is asked\n" +
            "  --go                      ask the models (this costs money); without it only the plan and its limit are printed\n" +
            "  --agent <source>[:<model>]  a model that takes part; repeat it (default: the first three Sources with a key)\n" +
            "  --tasks <n>               how many tasks (24)          --seed <n>       which tasks (1)\n" +
            "  --budget <tokens>         the most one task may use in one way, asked and answered (60000)\n" +
            "  --max-output <tokens>     the most one answer may use (8000)\n" +
            "  --tolerance <0 to 1>      how far apart the three ways' spending may be for a task to count (0.25)\n" +
            "  --out <file>              one JSON line for each task and way\n" +
            "  --arrangements            the arrangement experiment instead (aive eval --arrangements --help)"
    }
}

/** One model under test. It is told the task and, when they are passed on, what others answered; nothing about being tested or by whom it is read. */
internal class TextEvalAgent(override val id: String, private val api: TextGenerationApi, private val maxOutput: Int) : EvalAgent {
    var calls = 0
        private set
    var failures = 0
        private set
    var lastFailure: String? = null
        private set
    var estimatedUse = false
        private set
    private var spent = 0.0

    val model: String? get() = api.modelId

    /** What its requests have cost on average; before the first, a guess at an answer of half the limit. */
    override val estimate: Double get() = if (calls == 0) maxOutput / 2.0 else spent / calls

    override suspend fun answer(task: EvalTask, others: List<String>): EvalReply {
        val prompt = buildString {
            append(task.prompt)
            if (others.isNotEmpty()) {
                append("\n\nOther answers to the same question, which may be right or wrong:\n")
                others.forEachIndexed { index, other -> append("\n[").append(index + 1).append("]\n").append(other.trim()).append('\n') }
            }
            append("\n\nWork it out, briefly. End with one line that has only ").append(CollectiveEvalTasks.ANSWER_LINE).append(" and the whole number.")
        }
        val reply = try {
            val result = api.generateWithBudget(prompt, maxOutput)
            EvalReply(CollectiveEvalTasks.finalAnswer(result.text), used(prompt, result.text, result.inputTokens, result.outputTokens), result.text)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // A failed request is an answer that was not given: it is counted as wrong, with what it cost, and said in the report.
            failures++
            lastFailure = failure.message?.lineSequence()?.firstOrNull()?.take(200) ?: failure.javaClass.simpleName
            val billed = failure.spentTokens()
            EvalReply("", if (billed == null) 0.0 else used(prompt, "", billed.spentInputTokens, billed.spentOutputTokens), "")
        }
        calls++
        spent += reply.cost
        return reply
    }

    private fun used(prompt: String, text: String, input: Long?, output: Long?): Double {
        if (input == null || output == null) estimatedUse = true
        return (input ?: (prompt.length / 4L)).toDouble() + (output ?: (text.length / 4L)).toDouble()
    }
}

/** The fossils in this computer's records: the desktop app's swarms and the headless engine's, and your verdicts on them. */
private fun fossilsHere(): List<Fossil> {
    val records = listOf(
        File(System.getProperty("user.home"), ".aive/workflows.db"),
        File(HeadlessEngine.defaultDirectory(), "workflows.db"),
    )
    val here = records.filter { it.isFile }
    require(here.isNotEmpty()) { "There is no record of swarms here: ${records.joinToString { it.path }}" }
    return runBlocking { wildFossils(here.map { desktopSqlWorkflowPersistence(it) }, SettingsQueenScoreStore().state()) }
}
