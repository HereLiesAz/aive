package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RoleDefinitionId
import kotlin.random.Random

/**
 * Rust (through aive-ffi, marshalling included) against the Kotlin rule, desktop JVM. Not a test: run it with
 * `./gradlew :shared:benchAiveFfi`. Prints the median of 25 timed batches after a JIT warm-up. A phone is not measured here.
 */
fun main() {
    benchJson()
    benchDrawnMemory()
    benchMycelium()
    val roles = (0 until 12).map { RoleDefinitionId("role-$it") }
    val kinds = EchoStepKind.entries
    println("EchoHistory step application, median microseconds per call (JVM ${System.getProperty("java.vm.name")} ${System.getProperty("java.version")}, ${System.getProperty("os.name")} ${System.getProperty("os.arch")})")
    println("steps | kotlin us | rust us (incl. marshalling) | rust/kotlin")
    for (size in listOf(10, 100, 1_000, 10_000)) {
        val rng = Random(size)
        val balances = roles.associateWith { rng.nextInt(0, 10_001) }
        val steps = List(size) {
            EchoStep(
                time = rng.nextLong(0, 1_000_000), a = "task-${rng.nextInt(500)}", b = "src-${rng.nextInt(500)}",
                role = roles.random(rng), delta = listOf(60, 40, -360, -750, -2_500).random(rng),
                kind = kinds.random(rng), source = roles.random(rng),
            )
        }
        check(applyEchoStepsInKotlin(balances, steps) == applyEchoSteps(balances, steps)) { "parity broken at size $size" }
        fun median(block: () -> Unit): Double {
            val inner = (200_000 / size).coerceIn(5, 2_000)
            repeat(inner) { block() }
            val samples = DoubleArray(25) {
                val t0 = System.nanoTime()
                repeat(inner) { block() }
                (System.nanoTime() - t0) / 1_000.0 / inner
            }
            samples.sort()
            return samples[samples.size / 2]
        }
        val kotlin = median { applyEchoStepsInKotlin(balances, steps) }
        val rust = median { applyEchoSteps(balances, steps) }
        println("%5d | %9.1f | %9.1f | %.2fx".format(size, kotlin, rust, rust / kotlin))
    }
}

/** The world's memory selection at the sizes a long-lived memory reaches, Rust against Kotlin (the budget is 1,200 spores and 3,000 links). */
private fun benchDrawnMemory() {
    println("drawnMemory (focus set), median microseconds per call, JVM ${System.getProperty("java.vm.name")}")
    println("spores/links | kotlin us | rust us (incl. marshalling) | rust/kotlin")
    for ((sporeCount, linkCount) in listOf(1_000 to 2_000, 10_000 to 30_000, 50_000 to 150_000)) {
        val rng = Random(sporeCount)
        val spores = List(sporeCount) {
            SpatialSpore("spore-$it", com.hereliesaz.geministrator.memory.WebGroup.Phrase, "note", rng.nextFloat() * 1.5f,
                SpatialPoint(rng.nextFloat() * 40f - 20f, rng.nextFloat() * 10f, rng.nextFloat() * 40f - 20f))
        }
        val links = List(linkCount) {
            SpatialAssociation("link-$it", spores[rng.nextInt(sporeCount)].id, spores[rng.nextInt(sporeCount)].id, "near", rng.nextFloat(), emptyList())
        }
        val focus = SpatialPoint(1f, 1f, 1f)
        check(drawnMemoryInKotlin(spores, links, focus) == drawnMemory(spores, links, focus)) { "parity broken at $sporeCount spores" }
        fun median(block: () -> Unit): Double {
            val inner = (2_000_000 / (sporeCount + linkCount)).coerceIn(2, 200)
            repeat(inner) { block() }
            val samples = DoubleArray(15) {
                val t0 = System.nanoTime()
                repeat(inner) { block() }
                (System.nanoTime() - t0) / 1_000.0 / inner
            }
            samples.sort()
            return samples[samples.size / 2]
        }
        val kotlin = median { drawnMemoryInKotlin(spores, links, focus) }
        val rust = median { drawnMemory(spores, links, focus) }
        println("%6d/%6d | %9.1f | %9.1f | %.2fx".format(sporeCount, linkCount, kotlin, rust, rust / kotlin))
    }
}

/** The memory network's mycelium at the world's budget (3,000 strands of 13 points), Rust against the Kotlin builder, one world build each. */
private fun benchMycelium() {
    println("mycelium (3,000 strands x 13 points), median milliseconds per world build, JVM ${System.getProperty("java.vm.name")}")
    println("world | kotlin ms | rust ms (incl. making the points, marshalling and the copy into the builder) | rust/kotlin")
    // Strands as the world makes them each time it builds: lazy points (Kotlin works them out when the builder reads them) and the ends and seed
    // (the native core makes them itself). Made fresh for each build, so neither side is given points already worked out.
    fun cords(): List<SpatialRenderCord> {
        val rng = Random(3)
        fun at() = SpatialPoint(rng.nextFloat() * 40f - 20f, rng.nextFloat() * 4f - 2f, rng.nextFloat() * 40f - 20f)
        return List(3_000) { val points = LazyHyphaPoints("bench$it", at(), at()); SpatialRenderCord(points, .015f + .032f * rng.nextFloat(), "Memory", hypha = points.hypha()) }
    }
    for ((quality, crowded, name) in listOf(Triple(SpatialQuality.Lean, true, "Lean crowd"), Triple(SpatialQuality.Lean, false, "Lean"), Triple(SpatialQuality.Balanced, false, "Balanced"))) {
        fun median(block: () -> Unit): Double {
            repeat(2) { block() }
            val samples = DoubleArray(5) { val t0 = System.nanoTime(); block(); (System.nanoTime() - t0) / 1_000_000.0 }
            samples.sort()
            return samples[samples.size / 2]
        }
        val kotlin = median { val strands = cords(); SpatialMeshBuilder(quality, crowded).apply { strands.forEach { cord(it) } }.finish() }
        val rust = median { val strands = cords(); SpatialMeshBuilder(quality, crowded).apply { memoryCords(strands) }.finish() }
        println("%-10s | %9.0f | %9.0f | %.2fx".format(name, kotlin, rust, rust / kotlin))
    }
}
