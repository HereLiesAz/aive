package com.hereliesaz.geministrator.domain

import kotlinx.serialization.Serializable

/**
 * The kinds of thing a request can lose when it is cut to fit. Only the kind and how many are ever recorded, never the content, and
 * nothing about it is told to the agent. The names are stored in the run's journal.
 */
@Serializable
enum class LeftOutKind {
    /** What earlier steps produced. */
    UpstreamWork,

    /** Files of the repository chosen for the task. */
    Files,

    /** Any other block of context written for the task. */
    Notes,

    /** Memories recalled for the task. */
    Memory,

    /** Passages found by a search of the repository and of earlier work. */
    Passages,
}

/** The two counts added, kind by kind. */
fun Map<LeftOutKind, Int>.plusLeftOut(other: Map<LeftOutKind, Int>): Map<LeftOutKind, Int> =
    (keys + other.keys).associateWith { (this[it] ?: 0) + (other[it] ?: 0) }

/** [count] of [kind], or nothing at all when it is not above zero. */
fun leftOutOf(kind: LeftOutKind, count: Int): Map<LeftOutKind, Int> = if (count > 0) mapOf(kind to count) else emptyMap()

/** The items, laid end to end and [length] characters each, that lose something when [over] characters are cut off the end. */
fun <T> List<T>.cutFromEnd(over: Int, length: (T) -> Int): List<T> {
    var left = over
    return takeLastWhile { item -> (left > 0).also { left -= length(item) } }
}

/** What is lost of these artifacts' texts when they are written one after another, a blank line between, and cut at [limit] characters. */
fun List<ArtifactRef>.leftOutBeyond(limit: Int): Map<LeftOutKind, Int> {
    fun written(artifact: ArtifactRef) = artifact.label.length + 1 + artifact.textContent.orEmpty().length + 2
    val carried = filter { !it.textContent.isNullOrBlank() }
    return leftOutOf(LeftOutKind.UpstreamWork, carried.cutFromEnd(carried.sumOf(::written) - 2 - limit, ::written).size)
}
