package com.hereliesaz.geministrator.domain

import kotlin.random.Random

/**
 * The random end of a newly minted id. An id built from the clock or from a name alone can be minted twice, on two devices or in
 * the same millisecond; with this on the end no two things share one, so the same id always means the same thing.
 */
internal fun idTail(): String = Random.nextLong().toULong().toString(36)

/** A stable mark of [content] (FNV-1a, 64 bits): the same content gives the same mark on every device. */
internal fun contentMark(content: String): String {
    var hash = -3750763034362895579L
    for (character in content) hash = (hash xor character.code.toLong()) * 1099511628211L
    return hash.toULong().toString(36)
}
