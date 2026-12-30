package com.hereliesaz.geministrator.queen

/*
 * Stage 1 of the procedural ecosystem (docs/Procedural-Ecosystem.md, section 7): the same problems and the same tokens for every
 * arrangement, and every agent given the same kind of prompt. Only who speaks, who hears whom and what is put to whom differ.
 * No agent is told a character, an aim, or that it is tested. Nothing here runs a swarm.
 */

/** A reply and what it cost, asking and answering together, in tokens. */
data class Said(val text: String, val cost: Double)

/** A model that takes part. [room] is the most its reply may use. */
interface ArrangementModel {
    val id: String
    suspend fun say(prompt: String, room: Int): Said
}

/** Which claim, if any, an agent answers once it has spoken. */
enum class Answering(val label: String) { Nobody("apart"), Chosen("chosen"), Drawn("by lot") }

/** [lines] groups of [seats] agents each; no line hears another. */
data class Arrangement(val name: String, val lines: Int, val seats: Int, val differentModels: Boolean, val answering: Answering) {
    /** The requests one problem takes: each agent twice, and whoever asked once more when there is more than one line to compile. */
    val calls: Int get() = lines * seats * 2 + if (lines > 1) 1 else 0

    companion object {
        private const val SEATS = 3

        /** One agent working alone, which the rest have to beat, then every number of lines against every way of answering. */
        val ALL: List<Arrangement> = listOf(Arrangement("alone", 1, 1, false, Answering.Nobody)) +
            listOf(Triple("one line", 1, false), Triple("three lines, one model", 3, false), Triple("three lines, three models", 3, true))
                .flatMap { (name, lines, different) ->
                    Answering.entries.map { Arrangement("$name, ${it.label}", lines, SEATS, different, it) }
                }
    }
}

/**
 * One opening claim that could be read, and what became of it (stage 4: claims that can fall, and feeding by being taken up).
 * [takenUp] is how many others quoted it, which is what its author is fed by. It has [fallen] when nobody who held its answer to
 * begin with holds it at the end: everyone relying on it has said so.
 */
data class DishClaim(val line: Int, val seat: Int, val right: Boolean, val takenUp: Int, val fallen: Boolean)

data class ArrangementTrial(
    val culture: String,
    val arrangement: Arrangement,
    /** What was handed on, as read; "" when nothing readable was. */
    val answer: String,
    val arrived: Boolean,
    val held: Boolean,
    /** Some line reached an answer that holds, whether or not it was the one handed on. */
    val aLineHeld: Boolean,
    val spent: Double,
    /** For a result that held: wrong claims whose removal made it fail. Null when that was not tried. */
    val carriedByWrongClaims: Int? = null,
    val claims: List<DishClaim> = emptyList(),
)

object ArrangementExperiment {
    /** Room below which an agent is not asked: it could not finish a sentence. */
    const val LEAST_ROOM: Int = 200

    private class Seat(val line: Int, val seat: Int, val model: ArrangementModel)

    private class Claim(val by: Seat, val text: String, val answer: String)

    private class Purse(private val budget: Double, private var left: Int, private val most: Int) {
        var spent = 0.0
            private set

        /** An even share of what is left among the requests still to come, less what the asking takes; null when too little. */
        suspend fun ask(model: ArrangementModel, prompt: String): String? {
            val share = (budget - spent) / left.coerceAtLeast(1) - prompt.length / 4
            left--
            val room = minOf(share.toInt(), most)
            if (room < LEAST_ROOM) return null
            val said = model.say(prompt, room)
            spent += said.cost
            return said.text
        }
    }

    private fun prompt(culture: Culture, said: List<Pair<String, String>>, answer: String): String = buildString {
        append("At issue:\n").append(culture.issue).append("\n\nSaid so far:\n")
        if (said.isEmpty()) append("Nothing yet.\n")
        said.forEach { (who, text) -> append('[').append(who).append("]\n").append(text.trim()).append("\n") }
        append("\nYou answer: ").append(answer)
        append("\n\nSay what you think, briefly. If you take up a claim, quote it. If one changed your mind, say which.")
    }

    /**
     * One problem in one arrangement, with at most [budget] tokens. [turn] picks which model starts, so that no arrangement is tied
     * to one. With [testClaims], a result that held and was argued is run again without each wrong opening claim.
     */
    suspend fun trial(
        culture: Culture, arrangement: Arrangement, models: List<ArrangementModel>, budget: Double, turn: Int,
        mostRoom: Int, testClaims: Boolean = false,
    ): ArrangementTrial {
        require(models.isNotEmpty()) { "At least one model is needed" }
        val seats = (0 until arrangement.lines).flatMap { line ->
            val model = models[(turn + if (arrangement.differentModels) line else 0) % models.size]
            (0 until arrangement.seats).map { Seat(line, it, model) }
        }
        val purse = Purse(budget, arrangement.calls, mostRoom)
        val opening = seats.map { seat ->
            val text = purse.ask(seat.model, prompt(culture, emptyList(), "nothing yet")).orEmpty()
            Claim(seat, text, culture.read(text))
        }
        val openingSpent = purse.spent
        val result = meet(culture, arrangement, seats, opening, models, turn, purse)
        val held = culture.holds(result.answer)
        val carried: Int? = if (!testClaims || !held || arrangement.answering == Answering.Nobody) null else {
            opening.filter { it.answer.isNotEmpty() && !culture.holds(it.answer) }.count { wrong ->
                // The claim is gone and so is what its author would have gone on to say; the rest run again on the same allowance.
                val again = meet(
                    culture, arrangement, seats.filter { it !== wrong.by }, opening.filter { it !== wrong }, models, turn,
                    Purse(budget - openingSpent, arrangement.calls - seats.size - 1, mostRoom),
                )
                !culture.holds(again.answer)
            }
        }
        return ArrangementTrial(
            culture.id, arrangement, result.answer, culture.arrives(result.answer), held,
            aLineHeld = result.lines.any { culture.holds(it) }, spent = purse.spent, carriedByWrongClaims = carried,
            claims = result.claims,
        )
    }

    private class Met(val answer: String, val lines: List<String>, val claims: List<DishClaim>)

    /** Text between quotation marks, and lines set as quotations. */
    private val quoted = Regex("\"([^\"\n]+)\"|\u201C([^\u201D\n]+)\u201D|(?m)^\\s*>\\s*(.+)$")

    /** Shorter than this, a quotation could be anyone's words. */
    private const val LEAST_QUOTE = 12

    private fun flat(text: String): String = text.lowercase().replace(Regex("\\s+"), " ").trim()

    /** Whether [reply] quotes something [claim] said. */
    fun takesUp(reply: String, claim: String): Boolean {
        val said = flat(claim)
        return quoted.findAll(reply).any { match ->
            val words = flat(match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty()).trim('.', ',', ' ')
            words.length >= LEAST_QUOTE && words in said
        }
    }

    /** The second turn, then what each line reached, then, with more than one line, what whoever asked hands on. */
    private suspend fun meet(
        culture: Culture, arrangement: Arrangement, seats: List<Seat>, opening: List<Claim>, models: List<ArrangementModel>,
        turn: Int, purse: Purse,
    ): Met {
        val lot = CollectiveEvalTasks.Draw(culture.id.fold(turn.toLong()) { sum, c -> sum * 31 + c.code })
        val last = seats.map { seat ->
            val own = opening.firstOrNull { it.by === seat }
            val heard = if (arrangement.answering == Answering.Nobody) emptyList() else {
                opening.filter { it.by.line == seat.line && it.by !== seat && it.text.isNotEmpty() }
            }
            val said = listOfNotNull(own?.takeIf { it.text.isNotEmpty() }?.let { "you" to it.text }) +
                heard.map { "another ${it.by.seat + 1}" to it.text }
            val answer = when {
                heard.isEmpty() -> "nothing yet"
                arrangement.answering == Answering.Chosen -> "whichever one of the others you choose"
                else -> "another ${heard[lot.upTo(heard.size)].by.seat + 1}"
            }
            val text = purse.ask(seat.model, prompt(culture, said, answer))
            // Silent for want of room, or a request that failed: what it said before still stands.
            if (text.isNullOrBlank()) own ?: Claim(seat, "", "") else Claim(seat, text, culture.read(text))
        }
        val claims = opening.filter { it.answer.isNotEmpty() }.map { claim ->
            // Only those who were shown it can take it up.
            val heard = if (arrangement.answering == Answering.Nobody) emptyList() else {
                last.filter { it.by.line == claim.by.line && it.by !== claim.by }
            }
            val held = opening.filter { it.by.line == claim.by.line && it.answer == claim.answer }.map { it.by }
            DishClaim(
                line = claim.by.line, seat = claim.by.seat, right = culture.holds(claim.answer),
                takenUp = heard.count { takesUp(it.text, claim.text) },
                fallen = last.none { end -> end.by in held && end.answer == claim.answer },
            )
        }
        val byLine = last.groupBy { it.by.line }.toList().sortedBy { it.first }.map { (_, claims) ->
            val reached = CollectiveEvalHarness.majority(claims.map { it.answer }.filter { it.isNotEmpty() }).orEmpty()
            reached to (claims.firstOrNull { it.answer == reached }?.text.orEmpty())
        }
        if (arrangement.lines == 1) return Met(byLine.firstOrNull()?.first.orEmpty(), byLine.map { it.first }, claims)
        // Whoever asked compiles the lines, not knowing whose line each was.
        val shown = byLine.mapIndexedNotNull { at, (_, text) -> text.takeIf { it.isNotEmpty() }?.let { "answer ${at + 1}" to it } }
        val compiled = purse.ask(models[turn % models.size], prompt(culture, shown, "the question, using what you will of what was said"))
        val answer = compiled?.let(culture.read)?.takeIf { it.isNotEmpty() }
            ?: CollectiveEvalHarness.majority(byLine.map { it.first }.filter { it.isNotEmpty() }).orEmpty()
        return Met(answer, byLine.map { it.first }, claims)
    }
}
