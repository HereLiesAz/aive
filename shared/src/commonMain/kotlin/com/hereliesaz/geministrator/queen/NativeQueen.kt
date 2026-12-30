package com.hereliesaz.geministrator.queen

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** The queen's rules are in Rust (`rust/crates/aive-queen`): one operation, JSON in, JSON out. */
internal expect fun queenCallNatively(op: String, json: String): String

/** How the app's own types are written for her: every field, so a rule never has to guess a default. */
internal val queenWire = Json {
    encodeDefaults = true
    allowStructuredMapKeys = true
    ignoreUnknownKeys = true
}

/** Asks the queen's operation [op] about [input]. */
internal inline fun <reified I, reified O> askQueenRules(op: String, input: I): O =
    queenWire.decodeFromString(queenCallNatively(op, queenWire.encodeToString(input).wellFormed()))

/** This with each half of a split character replaced: Rust holds only whole ones, and the boundary refuses the rest. */
internal fun String.wellFormed(): String {
    var mended: StringBuilder? = null
    var i = 0
    while (i < length) {
        if (this[i].isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate()) {
            i += 2
            continue
        }
        if (this[i].isSurrogate()) (mended ?: StringBuilder(this).also { mended = it })[i] = '\uFFFD'
        i++
    }
    return mended?.toString() ?: this
}
