package com.hereliesaz.geministrator.queen

/*
 * A task set for [CollectiveEvalHarness] (docs/Collective-Evaluation.md). Every task is made from a seed and its right answer is worked
 * out here by trying every possibility, so no model and no person judges an answer. The same seed gives the same tasks on every device.
 */

/** One task and the whole number that is its right answer. */
data class CheckedEvalTask(val task: EvalTask, val answer: Long)

object CollectiveEvalTasks {
    /** The kinds of task, taken in turn. */
    private val kinds: List<Pair<String, (Draw) -> Pair<String, Long>>> = listOf(
        "assignment" to { draw: Draw -> assignment(draw) },
        "packing" to { draw: Draw -> packing(draw) },
        "orderings" to { draw: Draw -> orderings(draw) },
        "program" to { draw: Draw -> program(draw) },
        "route" to { draw: Draw -> route(draw) },
        "digits" to { draw: Draw -> digits(draw) },
    )

    /** [count] tasks of [seed], the kinds in turn. */
    fun of(count: Int, seed: Int): List<CheckedEvalTask> {
        require(count > 0) { "At least one task is needed" }
        return List(count) { index ->
            val (kind, make) = kinds[index % kinds.size]
            val (prompt, answer) = make(Draw(seed * 1_000L + index + 1))
            CheckedEvalTask(EvalTask("$kind-$seed-${index + 1}", prompt), answer)
        }
    }

    /** Right only when the answer is the task's own number; anything else, no number included, is wrong. */
    fun verifier(tasks: List<CheckedEvalTask>): EvalVerifier {
        val right = tasks.associate { it.task.id to it.answer }
        return EvalVerifier { task, answer ->
            val expected = right[task.id]
            when {
                expected == null -> Verified.Unverified
                numberIn(answer) == expected -> Verified.Pass
                else -> Verified.Fail
            }
        }
    }

    /** What a reply is asked to end with. */
    const val ANSWER_LINE: String = "ANSWER:"

    /** The number on the last `ANSWER:` line of a model's [reply], as plain digits, or "" when there is none. */
    fun finalAnswer(reply: String): String {
        val line = reply.lines().lastOrNull { it.contains(ANSWER_LINE, ignoreCase = true) } ?: return ""
        return numberIn(line.substring(line.indexOf(ANSWER_LINE, ignoreCase = true) + ANSWER_LINE.length))?.toString().orEmpty()
    }

    private val WHOLE_NUMBER = Regex("""^[\s*_`$]*(-?\d[\d,]*)(?:\.0+)?[\s*_`$.]*$""")

    private fun numberIn(text: String): Long? = WHOLE_NUMBER.matchEntire(text)?.groupValues?.get(1)?.replace(",", "")?.toLongOrNull()

    /** A small generator of its own, so the tasks of a seed never change with a library. */
    internal class Draw(seed: Long) {
        private var state = (seed * 2_654_435_761L + 12_345L) and MASK

        fun upTo(bound: Int): Int {
            state = (state * 1_103_515_245L + 12_345L) and MASK
            return ((state ushr 12) % bound).toInt()
        }

        fun from(low: Int, high: Int): Int = low + upTo(high - low + 1)

        private companion object {
            const val MASK = 0xFFFF_FFFFL
        }
    }

    private fun permutations(size: Int): List<List<Int>> =
        if (size == 0) listOf(emptyList()) else permutations(size - 1).flatMap { shorter -> (0 until size).map { at -> shorter.take(at) + (size - 1) + shorter.drop(at) } }

    private fun assignment(draw: Draw): Pair<String, Long> {
        val size = 6
        val costs = List(size) { List(size) { draw.from(11, 99) } }
        val least = permutations(size).minOf { jobs -> jobs.withIndex().sumOf { (worker, job) -> costs[worker][job] } }
        val rows = costs.withIndex().joinToString("\n") { (worker, row) -> "Worker ${worker + 1}: ${row.joinToString(", ")}" }
        return "Six workers each do exactly one of six jobs, and every job is done once. Each row lists what a worker charges for jobs 1 to 6 " +
            "in order.\n$rows\nWhat is the least total the six jobs can cost?" to least.toLong()
    }

    private fun packing(draw: Draw): Pair<String, Long> {
        val items = List(11) { draw.from(7, 38) to draw.from(12, 95) }
        val limit = items.sumOf { it.first } * 45 / 100
        val best = (0 until (1 shl items.size)).maxOf { chosen ->
            val taken = items.filterIndexed { at, _ -> chosen and (1 shl at) != 0 }
            if (taken.sumOf { it.first } <= limit) taken.sumOf { it.second } else 0
        }
        val rows = items.withIndex().joinToString("\n") { (at, item) -> "Item ${at + 1}: weight ${item.first}, value ${item.second}" }
        return "Choose any of these items, each at most once, with a total weight of at most $limit.\n$rows\n" +
            "What is the greatest total value possible?" to best.toLong()
    }

    private fun orderings(draw: Draw): Pair<String, Long> {
        val names = listOf("Ana", "Ben", "Cho", "Dev", "Eli", "Fay", "Gus")
        val pairs = permutations(names.size)[draw.upTo(5_040)]
        val (a, b, c, d) = pairs
        val e = pairs[4]
        val end = pairs[5]
        val gap = draw.from(2, 3)
        val apart = draw.from(2, 3)
        val first = draw.from(2, 6)
        val count = permutations(names.size).count { places ->
            places[a] < places[b] && kotlin.math.abs(places[c] - places[d]) >= apart &&
                kotlin.math.abs(places[a] - places[e]) >= gap && places[end] < first
        }
        return "Seven people, ${names.joinToString(", ")}, stand in one line. ${names[a]} is somewhere ahead of ${names[b]}. " +
            "The positions of ${names[c]} and ${names[d]} differ by at least $apart. The positions of ${names[a]} and ${names[e]} differ by at least $gap. " +
            "${names[end]} is in one of the first $first positions.\nIn how many different orders can they stand?" to count.toLong()
    }

    private fun program(draw: Draw): Pair<String, Long> {
        val startX = draw.from(3, 40)
        val startY = draw.from(3, 40)
        val turns = draw.from(14, 19)
        val factor = draw.from(3, 7)
        val add = draw.from(5, 29)
        val modulus = draw.from(83, 199)
        val divisor = draw.from(3, 5)
        var x = startX
        var y = startY
        for (i in 1..turns) {
            if ((x + i) % divisor == 0) y += x else x = (x * factor + add) % modulus
            if (y > x) y -= i
        }
        return "What does this program print? All values are whole numbers and % is the remainder.\n" +
            "x = $startX\ny = $startY\nfor i from 1 to $turns, inclusive:\n    if (x + i) % $divisor == 0:\n        y = y + x\n    else:\n" +
            "        x = (x * $factor + $add) % $modulus\n    if y > x:\n        y = y - i\nprint(x * 1000 + y)" to x * 1000L + y
    }

    private fun route(draw: Draw): Pair<String, Long> {
        val size = 8
        val roads = LinkedHashMap<Pair<Int, Int>, Int>()
        // A way through always exists; the other roads make it worth looking for a shorter one.
        for (at in 0 until size - 1) roads[at to at + 1] = draw.from(9, 30)
        while (roads.size < 18) {
            val from = draw.upTo(size)
            val to = draw.upTo(size)
            if (from != to && (from to to) !in roads) roads[from to to] = draw.from(4, 60)
        }
        val far = Int.MAX_VALUE / 4
        val best = IntArray(size) { if (it == 0) 0 else far }
        repeat(size) { roads.forEach { (road, length) -> best[road.second] = minOf(best[road.second], best[road.first] + length) } }
        val rows = roads.entries.joinToString("\n") { (road, length) -> "${'A' + road.first} to ${'A' + road.second}: $length" }
        return "These roads each run one way only, with their lengths.\n$rows\nWhat is the length of the shortest route from A to ${'A' + size - 1}?" to
            best[size - 1].toLong()
    }

    private fun digits(draw: Draw): Pair<String, Long> {
        val low = draw.from(1_000, 4_000)
        val high = low + draw.from(2_500, 5_000)
        val sum = draw.from(7, 11)
        val divisor = draw.from(3, 7)
        val count = (low..high).count { number -> number % divisor == 0 && number.toString().sumOf { it.digitToInt() } % sum == 0 }
        return "How many whole numbers from $low to $high, both included, are divisible by $divisor and have digits that add up to a multiple of $sum?" to
            count.toLong()
    }
}
