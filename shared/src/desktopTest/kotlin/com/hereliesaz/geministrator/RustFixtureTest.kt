package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.ModelTextEmbedder
import com.hereliesaz.geministrator.vector.BuiltInTextEmbedder
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.runBlocking

/**
 * The Rust parity fixtures whose Kotlin is still in the app. Each `jvm_<name>_fixture.txt` here (in `rust/crates/aive-core/tests/data` and, for
 * the embedders, `rust/crates/aive-memory/tests/data`) holds cases: inputs, and what the JVM answers them. The Rust tests
 * `jvm_<name>_parity.rs` read the file; this class reads the same inputs, asks Kotlin (and, for `trig`, `StrictMath`), and holds the file to
 * the answer. Floats may differ by the tolerance of docs/RUST-FLOAT-PARITY.md, everything else not at all.
 *
 * With `AIVE_WRITE_RUST_FIXTURES=1` in the environment it writes the answers into the files instead of checking them. A line that already
 * agrees is left as it is, so only what Kotlin answers differently changes. To add a case, add its input lines and run it that way. The answers
 * are never taken from Rust (docs/RUST-DE-JAVA.md). A fixture whose Kotlin is gone is not here: it is frozen.
 */
class RustFixtureTest {
    private val core = File("../rust/crates/aive-core/tests/data")
    private val memory = File("../rust/crates/aive-memory/tests/data")
    private val writing = System.getenv("AIVE_WRITE_RUST_FIXTURES") == "1"

    // A made line is its words. A Float is written as its raw bits and compared as a number; every other word is compared as text. A word that
    // is a list is its pieces, one after the other.

    private fun text(row: List<Any>): String = row.joinToString(" ", transform = ::word)

    private fun word(made: Any): String = when (made) {
        is Float -> made.toRawBits().toString()
        is List<*> -> made.joinToString("") { word(checkNotNull(it)) }
        else -> made.toString()
    }

    private fun near(kept: Float, made: Float): Boolean =
        (kept.isNaN() && made.isNaN()) || kept == made || abs(kept - made) <= 2e-5f * maxOf(abs(kept), 1f)

    private fun agrees(kept: String, row: List<Any>): Boolean {
        val words = kept.split(' ')
        return words.size == row.size && words.indices.all { i ->
            when (val made = row[i]) {
                is Float -> words[i].toIntOrNull()?.let { near(Float.fromBits(it), made) } == true
                is List<*> -> agreesInPieces(words[i], made)
                else -> words[i] == made.toString()
            }
        }
    }

    private fun agreesInPieces(kept: String, pieces: List<*>): Boolean {
        var at = 0
        for (piece in pieces) {
            val from = at
            if (piece is Float) {
                while (at < kept.length && (kept[at] == '-' || kept[at].isDigit())) at++
                if (kept.substring(from, at).toIntOrNull()?.let { near(Float.fromBits(it), piece) } != true) return false
            } else {
                at += piece.toString().length
                if (!kept.startsWith(piece.toString(), from)) return false
            }
        }
        return at == kept.length
    }

    private fun hold(name: String, directory: File = core, answer: (List<String>) -> List<List<Any>>) {
        val file = File(directory, "jvm_${name}_fixture.txt")
        assertTrue(file.isFile, "no fixture at ${file.absolutePath}")
        val kept = file.readLines()
        val made = answer(kept)
        assertTrue(made.isNotEmpty(), "$name has no cases")
        if (writing) {
            file.writeText(made.withIndex().joinToString("\n", postfix = "\n") { (i, row) -> kept.getOrNull(i)?.takeIf { agrees(it, row) } ?: text(row) })
            return
        }
        for (i in 0 until minOf(kept.size, made.size)) {
            if (!agrees(kept[i], made[i])) fail("$name line ${i + 1}: the file has \"${kept[i].take(600)}\", the JVM answers \"${text(made[i]).take(600)}\"")
        }
        assertEquals(kept.size, made.size, "$name: lines")
    }

    private fun echo(line: String): List<Any> = line.split(' ')
    private fun float(word: String) = Float.fromBits(word.toInt())
    private fun point(words: List<String>, at: Int) = SpatialPoint(float(words[at]), float(words[at + 1]), float(words[at + 2]))
    private fun SpatialPoint.floats(): List<Any> = listOf(x, y, z)
    private fun words(csv: String): List<String> = if (csv == "-") emptyList() else csv.split(',')
    /** Text as `h` and the hex of its UTF-8 bytes. */
    private fun unhex(word: String): String = word.removePrefix("h").chunked(2).map { it.toInt(16).toByte() }.toByteArray().decodeToString()

    // ---- the world's geometry ----

    /** `N <seed> <noise f32 bits>` and `T <arg f32 bits> <sin f64 bits> <cos f64 bits>`, from StrictMath, which is the same on every JVM. */
    @Test
    fun trig() = hold("trig") { lines ->
        lines.map { line ->
            val t = line.split(' ')
            if (t[0] == "N") {
                val x = StrictMath.sin(t[1].toInt() * 999.0) * 43758.5453
                listOf("N", t[1], (x - StrictMath.floor(x)).toFloat().toRawBits())
            } else {
                val at = float(t[1]).toDouble()
                listOf("T", t[1], StrictMath.sin(at).toRawBits(), StrictMath.cos(at).toRawBits())
            }
        }
    }

    /** `H <seed> <from x y z f32 bits> <to x y z bits> <count> <count * 3 point bits>` */
    @Test
    fun hypha() = hold("hypha") { lines ->
        lines.map { line ->
            val t = line.split(' ')
            val points = spatialHyphaPoints(t[1].toInt(), point(t, 2), point(t, 5))
            t.take(8) + listOf(points.size) + points.flatMap { it.floats() }
        }
    }

    /** The numbers of a vector, with commas between them, as the pieces of one word. */
    private fun pieces(vector: FloatArray): List<Any> = vector.flatMapIndexed { i, it -> if (i == 0) listOf<Any>(it) else listOf<Any>(",", it) }

    /** `I EMB <dimension> <concepts 0|1> <text>`, then `O <id> <version> <vector>`. */
    @Test
    fun embedder() = hold("memory_embedder", memory) { lines ->
        // Any concepts do, so long as the Rust test makes the same ones: these come from the word's hash.
        val concepts = { word: String -> word.hashCode().let { hash -> IntArray(hash and 3) { (hash ushr (3 + 5 * it)) % 50 } } }
        buildList {
            for (line in lines) {
                if (line.startsWith("O ")) continue
                add(echo(line))
                if (!line.startsWith("I EMB ")) continue
                val (dimension, withConcepts, text) = line.removePrefix("I EMB ").split(' ')
                val embedder = BuiltInTextEmbedder(dimension.toInt(), if (withConcepts == "1") concepts else null)
                add(listOf("O", embedder.id, embedder.version, pieces(embedder.embedOne(if (text == "-") "" else unhex(text)))))
            }
        }
    }

    /**
     * `S <R|N> <step>;<step>;...`, a step being what the model does and the texts it is asked for (`ok<width>`, `count`: one vector too few,
     * `width`: one number more at each call, `throw`); `R` tries a failed model again at the next call, `N` not for an hour. Then
     * `O <id>/<version>/<dimension>/<whether the model answers>/<times it was asked>/<vector>|<vector>...` for each step.
     */
    @Test
    fun modelEmbedder() = hold("memory_model_embedder", memory) { lines ->
        buildList {
            for (line in lines) {
                if (line.startsWith("O ")) continue
                add(echo(line))
                if (line.startsWith("S ")) add(listOf("O", modelEmbedderAnswers(line)))
            }
        }
    }

    private fun modelEmbedderAnswers(line: String): List<Any> = runBlocking {
        val (_, retry, steps) = line.split(' ')
        var mode = ""
        var calls = 0
        var widthUses = 0
        val embedder = ModelTextEmbedder(
            modelId = "m1",
            embedModel = { asked ->
                calls++
                check(mode != "throw") { "model down" }
                val width = if (mode == "width") 8 + widthUses++ else mode.removePrefix("ok").toIntOrNull() ?: 8
                asked.dropLast(if (mode == "count") 1 else 0).map { text -> List(width) { ((text.hashCode() * 31 + it) % 17 - 8) / 4f } }
            },
            fallback = BuiltInTextEmbedder(64),
            retryAfter = if (retry == "R") Duration.ZERO else 1.hours,
        )
        steps.split(';').flatMapIndexed { i, step ->
            mode = step.substringBefore(':')
            val before = calls
            val vectors = embedder.embed(words(step.substringAfter(':')).map(::unhex))
            val head = "${embedder.id}/${embedder.version}/${embedder.dimension}/${embedder.usingModel}/${calls - before}/"
            val answers = vectors.flatMapIndexed { k, it -> (if (k == 0) emptyList() else listOf<Any>("|")) + if (it.isEmpty()) listOf<Any>("e") else pieces(it) }
            listOf<Any>(if (i == 0) head else ";$head") + answers.ifEmpty { listOf<Any>("-") }
        }
    }
}
