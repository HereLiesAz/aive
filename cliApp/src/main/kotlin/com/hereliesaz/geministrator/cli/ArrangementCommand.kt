package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.providers.llm.TextGenerationApi
import com.hereliesaz.geministrator.providers.spentTokens
import com.hereliesaz.geministrator.queen.Arrangement
import com.hereliesaz.geministrator.queen.ArrangementCultures
import com.hereliesaz.geministrator.queen.ArrangementExperiment
import com.hereliesaz.geministrator.queen.ArrangementModel
import com.hereliesaz.geministrator.queen.ArrangementTrial
import com.hereliesaz.geministrator.queen.DishClaim
import com.hereliesaz.geministrator.queen.Said
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * `aive eval --arrangements`: the same generated problems argued in ten arrangements, on the same tokens
 * (docs/Collective-Evaluation.md). It calls the models directly: no swarm, no memory.
 */
internal class ArrangementCommand(private val api: (String) -> TextGenerationApi?, private val linked: () -> List<String>) {
    fun run(args: List<String>, output: Appendable): Int {
        if (args == listOf("--help") || args == listOf("-h")) {
            output.append(HELP).append('\n')
            return 0
        }
        val values = HashMap<String, String>()
        val named = mutableListOf<String>()
        val flags = mutableSetOf<String>()
        var at = 0
        while (at < args.size) {
            when (val name = args[at++]) {
                "--list", "--go", "--claims" -> flags += name
                "--agent", "--problems", "--repeats", "--seed", "--budget", "--max-output", "--out" -> {
                    val value = requireNotNull(args.getOrNull(at++)) { "$name needs a value" }
                    if (name == "--agent") named += value else values[name] = value
                }
                else -> throw IllegalArgumentException("Unknown option $name (aive eval --arrangements --help)")
            }
        }
        fun whole(name: String, usual: Int, from: Int = 1): Int {
            val given = values[name] ?: return usual
            return requireNotNull(given.toIntOrNull()?.takeIf { it >= from }) { "$name must be a whole number, $from or more" }
        }
        val cultures = ArrangementCultures.of(whole("--problems", 5), whole("--seed", 1, from = 0))
        if ("--list" in flags) {
            cultures.forEach { output.append("## ${it.id}\n${it.issue}\n\n") }
            return 0
        }
        val repeats = whole("--repeats", 3)
        val budget = whole("--budget", 60_000)
        // Half the budget, so that one agent speaking twice can use as many tokens as many speaking once.
        val mostRoom = whole("--max-output", maxOf(budget / 2, 1))
        val names = named.ifEmpty { linked().take(MODELS).let { found -> if (found.size == 1) List(MODELS) { found.single() } else found } }
        require(names.isNotEmpty()) { "Name a model with --agent <source>[:<model>], or set the key of a Source" }
        val models = names.mapIndexed { index, name ->
            TextArrangementModel("${index + 1}:$name", requireNotNull(api(name)) { "No key here for $name" }.pinned())
        }
        output.append("Models: ${models.joinToString { it.id }}\n")
        if (names.distinct().size < MODELS) output.append("Fewer than $MODELS different models: the three-model arrangements do not test what they name.\n")
        val trials = cultures.size * Arrangement.ALL.size * repeats
        val calls = Arrangement.ALL.sumOf { it.calls } * cultures.size * repeats
        output.append("${cultures.size} problems, ${Arrangement.ALL.size} arrangements, $repeats times over: $calls requests, ")
        output.append("at most about ${budget.toLong() * trials} tokens")
        output.append(if ("--claims" in flags) ", and more for running results again without their wrong claims.\n" else ".\n")
        if ("--go" !in flags) {
            output.append("Nothing was asked of any model. Add --go to do it; the models' owners bill you for it.\n")
            return 0
        }
        val out = values["--out"]?.let { File(it) }?.also { it.writeText("") }
        val done = mutableListOf<ArrangementTrial>()
        runBlocking {
            for (repeat in 0 until repeats) cultures.forEachIndexed { index, culture ->
                for (arrangement in Arrangement.ALL) {
                    val trial = ArrangementExperiment.trial(
                        culture, arrangement, models, budget.toDouble(), turn = index + repeat, mostRoom = mostRoom,
                        testClaims = "--claims" in flags,
                    )
                    done += trial
                    // Written as it goes, so what was paid for is not lost with the run.
                    out?.appendText(line(trial, repeat) + "\n")
                }
            }
        }
        report(done, models, output)
        return 0
    }

    private fun report(trials: List<ArrangementTrial>, models: List<TextArrangementModel>, output: Appendable) {
        output.append("\narrangement                                    arrived  held  a line held  tokens a problem  tokens a held result")
        output.append("  carried by a wrong claim\n")
        for (arrangement in Arrangement.ALL) {
            val mine = trials.filter { it.arrangement == arrangement }
            if (mine.isEmpty()) continue
            val held = mine.count { it.held }
            val tested = mine.mapNotNull { it.carriedByWrongClaims }
            output.append(
                String.format(
                    Locale.ROOT, "%-45s %7s %5s %12s %17.0f %21s %25s\n", arrangement.name,
                    percent(mine.count { it.arrived }, mine.size), percent(held, mine.size), percent(mine.count { it.aLineHeld }, mine.size),
                    mine.sumOf { it.spent } / mine.size,
                    if (held == 0) "-" else String.format(Locale.ROOT, "%.0f", mine.sumOf { it.spent } / held),
                    if (tested.isEmpty()) "-" else "${tested.count { it > 0 }} of ${tested.size}",
                ),
            )
        }
        claimsReport(trials, output)
        models.filter { it.failures > 0 }.forEach { output.append("${it.id}: ${it.failures} requests failed; the last: ${it.lastFailure}\n") }
    }

    /** What became of the opening claims where they were argued: who was taken up, and whether the wrong ones are the ones that fall. */
    private fun claimsReport(trials: List<ArrangementTrial>, output: Appendable) {
        output.append("\narrangement                                    claims taken up  wrong claims fallen  right claims fallen\n")
        for (arrangement in Arrangement.ALL) {
            val claims = trials.filter { it.arrangement == arrangement }.flatMap { it.claims }
            if (claims.isEmpty()) continue
            fun share(of: List<DishClaim>, part: (DishClaim) -> Boolean): String = if (of.isEmpty()) "-" else percent(of.count(part), of.size)
            output.append(
                String.format(
                    Locale.ROOT, "%-45s %15s %20s %20s\n", arrangement.name,
                    share(claims) { it.takenUp > 0 },
                    share(claims.filter { !it.right }) { it.fallen },
                    share(claims.filter { it.right }) { it.fallen },
                ),
            )
        }
    }

    private fun percent(part: Int, of: Int): String = "${Math.round(part * 100.0 / of)}%"

    private fun line(trial: ArrangementTrial, repeat: Int): String = buildJsonObject {
        put("problem", trial.culture)
        put("repeat", repeat)
        put("arrangement", trial.arrangement.name)
        put("answer", trial.answer)
        put("arrived", trial.arrived)
        put("held", trial.held)
        put("aLineHeld", trial.aLineHeld)
        put("tokens", trial.spent)
        trial.carriedByWrongClaims?.let { put("carriedByWrongClaims", it) }
        putJsonArray("claims") {
            trial.claims.forEach { claim ->
                addJsonObject {
                    put("line", claim.line)
                    put("seat", claim.seat)
                    put("right", claim.right)
                    put("takenUp", claim.takenUp)
                    put("fallen", claim.fallen)
                }
            }
        }
    }.toString()

    companion object {
        private const val MODELS = 3
        const val HELP: String = "aive eval --arrangements: the same problems argued in ten arrangements, on the same tokens\n" +
            "  --list                    print the problems; no model is asked\n" +
            "  --go                      ask the models (this costs money); without it only what it would take is printed\n" +
            "  --agent <source>[:<model>]  a model that takes part; repeat it (default: the first three Sources with a key)\n" +
            "  --problems <n>            problems of each of the two families (5)    --seed <n>   which problems (1)\n" +
            "  --repeats <n>             times each is done (3)\n" +
            "  --budget <tokens>         the most one problem may use in one arrangement (60000)\n" +
            "  --max-output <tokens>     the most one reply may use (half the budget)\n" +
            "  --claims                  run each argued result that held again without each wrong claim\n" +
            "  --out <file>              one JSON line for each problem, arrangement and repeat"
    }
}

/** One model in the experiment. A request that fails is silence, with what it cost. */
internal class TextArrangementModel(override val id: String, private val api: TextGenerationApi) : ArrangementModel {
    var failures = 0
        private set
    var lastFailure: String? = null
        private set

    override suspend fun say(prompt: String, room: Int): Said = try {
        val result = api.generateWithBudget(prompt, room)
        Said(result.text, used(prompt, result.text, result.inputTokens, result.outputTokens))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        failures++
        lastFailure = failure.message?.lineSequence()?.firstOrNull()?.take(200) ?: failure.javaClass.simpleName
        val billed = failure.spentTokens()
        Said("", if (billed == null) 0.0 else used(prompt, "", billed.spentInputTokens, billed.spentOutputTokens))
    }

    private fun used(prompt: String, text: String, input: Long?, output: Long?): Double =
        (input ?: (prompt.length / 4L)).toDouble() + (output ?: (text.length / 4L)).toDouble()
}
