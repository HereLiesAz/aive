package com.hereliesaz.geministrator.queen

import kotlinx.serialization.Serializable

/*
 * The dish's store (docs/Procedural-Ecosystem.md, section 6, G): a seed and one result of it. What is kept is the record: what the
 * seed made, who was asked, what each said and what became of it. What is concluded from it is worked out again each time it is
 * read, from the seed and the answer. A variant of a fossil keeps the fossil's shape. The colony's genes are kept with each result, so
 * what held can be bred from.
 */

/** One reply as it was had: which model, by its place in [DishRecord.models], what it said and what it cost in tokens. */
@Serializable
data class DishReply(val model: Int, val text: String, val cost: Double)

/** One arrangement's result on one culture, one time. */
@Serializable
data class DishRecord(
    val generator: Int,
    val seed: Long,
    val family: String,
    val terrain: Terrain,
    val climate: String,
    val afterlife: String,
    val heldBack: Boolean,
    val repeat: Int,
    val arrangement: String,
    val models: List<String>,
    val budget: Int,
    val mostRoom: Int,
    val answer: String,
    val arrived: Boolean,
    val held: Boolean,
    val aLineHeld: Boolean,
    val tokens: Double,
    /** Requests a drought kept from being made. */
    val withheld: Int,
    val obeyed: Boolean? = null,
    val carriedByWrongClaims: Int? = null,
    /** Requests that failed of themselves. */
    val failed: Int,
    val claims: List<DishClaim>,
    val replies: List<DishReply>,
    /** The colony's genes: how many lines, how much room, its models and who answered whom ([models] says which models). */
    val genome: Arrangement,
    /** Pairs of lines that each reached a readable answer, and how many of those pairs fell to the same one. */
    val linePairs: Int,
    val linesAlike: Int,
    /** The fossil the culture was a variant of, when it was one. */
    val fossil: Fossil? = null,
)
