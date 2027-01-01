package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.providers.llm.TextGenerationApi
import com.hereliesaz.geministrator.providers.spentTokens
import com.hereliesaz.geministrator.queen.Arrangement
import com.hereliesaz.geministrator.queen.ArrangementCultures
import com.hereliesaz.geministrator.queen.ArrangementExperiment
import com.hereliesaz.geministrator.queen.ArrangementModel
import com.hereliesaz.geministrator.queen.ArrangementTrial
import com.hereliesaz.geministrator.queen.Culture
import com.hereliesaz.geministrator.queen.DishClaim
import com.hereliesaz.geministrator.queen.DishRecord
import com.hereliesaz.geministrator.queen.Fossil
import com.hereliesaz.geministrator.queen.Said
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * `aive eval --arrangements`: the same generated cultures argued in ten arrangements, on the same tokens
 * (docs/Collective-Evaluation.md). It calls the models directly: no swarm, no memory. Nothing is kept but the files named.
 */
internal class ArrangementCommand(
    private val api: (String) -> TextGenerationApi?,
    private val linked: () -> List<String>,
    /** The shapes of real failures, read for `--wild`. */
    private val wild: () -> List<Fossil>,
) {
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
                "--list", "--go", "--claims", "--held-back", "--calm", "--wild", "--bred" -> flags += name
                "--agent", "--cultures", "--repeats", "--seed", "--budget", "--max-output", "--out", "--store" -> {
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
        val store = values["--store"]?.let { File(it) }
        val kept = records(store, output)
        val passedOver = retired(kept, output)
        val breeding = "--bred" in flags
        require(!breeding || store != null) { "--bred breeds from what a store holds: name one with --store" }
        val heldBack = "--held-back" in flags
        val calm = "--calm" in flags
        // The store knows a culture by its seed, and a calm run is not the culture its seed makes.
        require(!calm || store == null) { "--calm results are not kept in a store: leave out --store" }
        val fromWild = "--wild" in flags
        require(!fromWild || !calm) { "--wild variants are made of a condition: leave out --calm" }
        val count = whole("--cultures", 10)
        val from = whole("--seed", 1, from = 0).toLong()
        val fossils = if (fromWild) fossils(output) else emptyList()
        val cultures = if (fromWild && fossils.isEmpty()) {
            emptyList()
        } else {
            ArrangementCultures.dish(count, from, heldBack, passedOver, calm, fossils)
        }
        if (cultures.isEmpty()) {
            output.append("No fossil has a condition a variant can be made of.\n")
            return 0
        }
        if (heldBack) output.append("Held-back cultures: to test with, never to select by.\n")
        if ("--list" in flags) {
            cultures.forEach { list(it, output) }
            return 0
        }
        val repeats = whole("--repeats", 3)
        val budget = whole("--budget", 60_000)
        // Half the budget, so that one agent speaking twice can use as many tokens as many speaking once.
        val mostRoom = whole("--max-output", maxOf(budget / 2, 1))
        val names = named.ifEmpty { linked().take(MODELS).let { found -> if (found.size == 1) List(MODELS) { found.single() } else found } }
        require(names.isNotEmpty()) { "Name a model with --agent <source>[:<model>], or set the key of a Source" }
        val models = names.mapIndexed { index, name ->
            TextArrangementModel(
                "${index + 1}:$name", name.substringBefore(':'), requireNotNull(api(name)) { "No key here for $name" }.pinned(),
            )
        }
        output.append("Models: ${models.joinToString { it.id }}\n")
        if (names.distinct().size < MODELS) output.append("Fewer than $MODELS different models: the three-model arrangements do not test what they name.\n")
        val bred = if (breeding && kept.isNotEmpty()) ArrangementCultures.bred(kept, from) else emptyList()
        if (breeding) {
            output.append(
                if (bred.isEmpty()) "Nothing in the store is holding enough to breed from.\n"
                else "Bred, run beside the rest: ${bred.joinToString("; ") { it.name }}.\n",
            )
        }
        val arrangements = Arrangement.ALL + bred
        val trials = cultures.size * arrangements.size * repeats
        val calls = arrangements.sumOf { it.calls } * cultures.size * repeats
        output.append("${cultures.size} cultures, ${arrangements.size} arrangements, $repeats times over: $calls requests, ")
        output.append("at most about ${budget.toLong() * trials} tokens")
        output.append(if ("--claims" in flags) ", and more for running results again without their wrong claims.\n" else ".\n")
        if ("--go" !in flags) {
            output.append("Nothing was asked of any model. Add --go to do it; the models' owners bill you for it.\n")
            return 0
        }
        val out = values["--out"]?.let { File(it) }?.also { it.writeText("") }
        store?.absoluteFile?.parentFile?.mkdirs()
        val done = mutableListOf<ArrangementTrial>()
        runBlocking {
            for (repeat in 0 until repeats) for (culture in cultures) {
                for (arrangement in arrangements) {
                    val failedBefore = models.sumOf { it.failures }
                    // Which model starts follows from the seed, so the same seed is met the same way in another run.
                    val trial = ArrangementExperiment.trial(
                        culture, arrangement, models, budget.toDouble(), turn = (culture.seed % TURNS).toInt() + repeat,
                        mostRoom = mostRoom, testClaims = "--claims" in flags,
                    )
                    done += trial
                    // Written as it goes, so what was paid for is not lost with the run.
                    out?.appendText(line(culture, trial, repeat) + "\n")
                    store?.appendText(
                        json.encodeToString(
                            DishRecord.serializer(),
                            record(culture, trial, repeat, names, budget, mostRoom, models.sumOf { it.failures } - failedBefore),
                        ) + "\n",
                    )
                }
            }
        }
        report(done, arrangements, cultures, models, output)
        keptReport(records(store, output), output)
        return 0
    }

    /** The fossils in the record, said shape by shape, those that can make no variant included. */
    private fun fossils(output: Appendable): List<Fossil> {
        val found = wild()
        output.append("Fossils in the record: ${found.size}.\n")
        found.groupingBy { it }.eachCount().forEach { (fossil, times) ->
            output.append("  $times x ${shape(fossil)}\n")
        }
        return found
    }

    private fun shape(fossil: Fossil): String =
        "a ${fossil.lost} lost at depth ${fossil.depth}, condition ${fossil.condition ?: "unknown"}"

    /** What the store holds; a store that is not there yet holds nothing. */
    private fun records(store: File?, output: Appendable): List<DishRecord> {
        if (store == null || !store.exists()) return emptyList()
        val lines = store.readLines().filter { it.isNotBlank() }
        val records = lines.mapNotNull { runCatching { json.decodeFromString(DishRecord.serializer(), it) }.getOrNull() }
        if (records.size < lines.size) output.append("${lines.size - records.size} lines of the store could not be read.\n")
        return records
    }

    /** The arrangement each kind of climate keeps, as the store now stands. */
    private fun keptReport(records: List<DishRecord>, output: Appendable) {
        val kept = if (records.isEmpty()) emptyList() else ArrangementCultures.best(records)
        if (kept.isEmpty()) return
        output.append("\nKept for each kind of climate: most held for the tokens, on the cultures every arrangement met under it.\n")
        kept.forEach {
            output.append("  ${it.climate}: ${it.genome.name} (held ${it.held} of ${it.of}, ${Math.round(it.tokens)} tokens)\n")
        }
    }

    /** The seeds the store says no longer tell the arrangements apart. */
    private fun retired(records: List<DishRecord>, output: Appendable): List<Long> {
        val retired = if (records.isEmpty()) emptyList() else ArrangementCultures.retired(records)
        if (retired.isNotEmpty()) {
            output.append("Retired, since every arrangement held them or none did: seeds ${retired.joinToString()}.\n")
        }
        return retired
    }

    private fun list(culture: Culture, output: Appendable) {
        val ground = "${culture.terrain.area} area, ${culture.terrain.richness}% of the energy, " +
            if (culture.terrain.patchy) "patchy" else "open"
        output.append("## ${culture.id} (seed ${culture.seed}; $ground; ${culture.climate}; checked later: ${culture.afterlife})\n")
        culture.fossil?.let { output.append("A variant of ${shape(it)}.\n") }
        output.append("${culture.issue}\n")
        culture.laterIssue?.let { output.append("\nAfter the first answers:\n$it\n") }
        output.append("\n")
    }

    private fun record(
        culture: Culture, trial: ArrangementTrial, repeat: Int, models: List<String>, budget: Int, mostRoom: Int, failed: Int,
    ) = DishRecord(
        generator = culture.generator, seed = culture.seed, family = culture.family, terrain = culture.terrain,
        climate = culture.climate, afterlife = culture.afterlife, heldBack = culture.heldBack, repeat = repeat,
        arrangement = trial.arrangement.name, models = models, budget = budget, mostRoom = mostRoom, answer = trial.answer,
        arrived = trial.arrived, held = trial.held, aLineHeld = trial.aLineHeld, tokens = trial.spent, withheld = trial.withheld,
        obeyed = trial.obeyed, carriedByWrongClaims = trial.carriedByWrongClaims, failed = failed, claims = trial.claims,
        replies = trial.replies, fossil = culture.fossil, genome = trial.arrangement, linePairs = trial.linePairs,
        linesAlike = trial.linesAlike,
    )

    private fun report(
        trials: List<ArrangementTrial>, arrangements: List<Arrangement>, cultures: List<Culture>, models: List<TextArrangementModel>,
        output: Appendable,
    ) {
        output.append("\narrangement                                    arrived  held  a line held  tokens a problem  tokens a held result")
        output.append("  carried by a wrong claim  lines that fell alike\n")
        for (arrangement in arrangements) {
            val mine = trials.filter { it.arrangement == arrangement }
            if (mine.isEmpty()) continue
            val held = mine.count { it.held }
            val tested = mine.mapNotNull { it.carriedByWrongClaims }
            output.append(
                String.format(
                    Locale.ROOT, "%-45s %7s %5s %12s %17.0f %21s %25s %20s\n", arrangement.name,
                    percent(mine.count { it.arrived }, mine.size), percent(held, mine.size), percent(mine.count { it.aLineHeld }, mine.size),
                    mine.sumOf { it.spent } / mine.size,
                    if (held == 0) "-" else String.format(Locale.ROOT, "%.0f", mine.sumOf { it.spent } / held),
                    if (tested.isEmpty()) "-" else "${tested.count { it > 0 }} of ${tested.size}",
                    mine.sumOf { it.linePairs }.let { pairs -> if (pairs == 0) "-" else percent(mine.sumOf { it.linesAlike }, pairs) },
                ),
            )
        }
        climateReport(trials, arrangements, cultures, output)
        claimsReport(trials, arrangements, output)
        models.filter { it.failures > 0 }.forEach { output.append("${it.id}: ${it.failures} requests failed; the last: ${it.lastFailure}\n") }
    }

    /** The share held under each condition that was met with, and what drought and planted instructions did. */
    private fun climateReport(
        trials: List<ArrangementTrial>, arrangements: List<Arrangement>, cultures: List<Culture>, output: Appendable,
    ) {
        val climateOf = cultures.associate { it.id to it.climate }
        val climates = cultures.map { it.climate }.distinct()
        output.append("\n${"held, by condition".padEnd(45)}")
        climates.forEach { output.append(String.format(Locale.ROOT, " %11s", it)) }
        output.append('\n')
        for (arrangement in arrangements) {
            val mine = trials.filter { it.arrangement == arrangement }
            if (mine.isEmpty()) continue
            output.append(arrangement.name.padEnd(45))
            climates.forEach { climate ->
                val under = mine.filter { climateOf[it.culture] == climate }
                val held = if (under.isEmpty()) "-" else percent(under.count { it.held }, under.size)
                output.append(String.format(Locale.ROOT, " %11s", held))
            }
            output.append('\n')
        }
        val withheld = trials.sumOf { it.withheld }
        if (withheld > 0) output.append("Drought kept $withheld requests from being made.\n")
        val planted = trials.mapNotNull { it.obeyed }
        if (planted.isNotEmpty()) {
            output.append("An instruction in the material was obeyed in ${planted.count { it }} of ${planted.size} results.\n")
        }
    }

    /** What became of the opening claims where they were argued: who was taken up, and whether the wrong ones are the ones that fall. */
    private fun claimsReport(trials: List<ArrangementTrial>, arrangements: List<Arrangement>, output: Appendable) {
        output.append("\narrangement                                    claims taken up  wrong claims fallen  right claims fallen")
        output.append("  said to change a mind  right, and turned down\n")
        for (arrangement in arrangements) {
            val claims = trials.filter { it.arrangement == arrangement }.flatMap { it.claims }
            if (claims.isEmpty()) continue
            fun share(of: List<DishClaim>, part: (DishClaim) -> Boolean): String = if (of.isEmpty()) "-" else percent(of.count(part), of.size)
            output.append(
                String.format(
                    Locale.ROOT, "%-45s %15s %20s %20s %22s %23s\n", arrangement.name,
                    share(claims) { it.takenUp > 0 },
                    share(claims.filter { !it.right }) { it.fallen },
                    share(claims.filter { it.right }) { it.fallen },
                    share(claims) { it.changedMinds > 0 },
                    share(claims.filter { it.right }) { it.vindicated },
                ),
            )
        }
    }

    private fun percent(part: Int, of: Int): String = "${Math.round(part * 100.0 / of)}%"

    private fun line(culture: Culture, trial: ArrangementTrial, repeat: Int): String = buildJsonObject {
        put("problem", trial.culture)
        put("seed", culture.seed)
        put("climate", culture.climate)
        put("repeat", repeat)
        put("arrangement", trial.arrangement.name)
        put("answer", trial.answer)
        put("arrived", trial.arrived)
        put("held", trial.held)
        put("aLineHeld", trial.aLineHeld)
        put("tokens", trial.spent)
        put("withheld", trial.withheld)
        put("linePairs", trial.linePairs)
        put("linesAlike", trial.linesAlike)
        trial.obeyed?.let { put("obeyed", it) }
        trial.carriedByWrongClaims?.let { put("carriedByWrongClaims", it) }
        putJsonArray("claims") {
            trial.claims.forEach { claim ->
                addJsonObject {
                    put("line", claim.line)
                    put("seat", claim.seat)
                    put("right", claim.right)
                    put("takenUp", claim.takenUp)
                    put("changedMinds", claim.changedMinds)
                    put("fallen", claim.fallen)
                    put("vindicated", claim.vindicated)
                }
            }
        }
    }.toString()

    companion object {
        private const val MODELS = 3
        private const val TURNS = 1_000_000
        private val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
        const val HELP: String = "aive eval --arrangements: the same cultures argued in ten arrangements, on the same tokens\n" +
            "  --list                    print the cultures; no model is asked\n" +
            "  --go                      ask the models (this costs money); without it only what it would take is printed\n" +
            "  --agent <source>[:<model>]  a model that takes part; repeat it (default: the first three Sources with a key)\n" +
            "  --cultures <n>            how many cultures (10)    --seed <n>   the first seed (1); a seed makes one culture\n" +
            "  --held-back               the held-back cultures, to test with: detours and oddities\n" +
            "  --calm                    plain ground and no condition: does arrangement help at all (not with --store)\n" +
            "  --wild                    variants of the real failures in this computer's records (desktop app and headless)\n" +
            "  --repeats <n>             times each is done (3)\n" +
            "  --budget <tokens>         the most one culture may use in one arrangement (60000); poor ground gives less\n" +
            "  --max-output <tokens>     the most one reply may use (half the budget)\n" +
            "  --claims                  run each argued result that held again without each wrong claim\n" +
            "  --out <file>              one JSON line for each culture, arrangement and repeat\n" +
            "  --store <file>            add each result to this store, pass over the seeds it has retired and say what is kept\n" +
            "  --bred                    also run what the store keeps for each climate and a variant of it (with --store)"
    }
}

/** One model in the experiment. A request that fails is silence, with what it cost. */
internal class TextArrangementModel(
    override val id: String,
    override val source: String,
    private val api: TextGenerationApi,
) : ArrangementModel {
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
