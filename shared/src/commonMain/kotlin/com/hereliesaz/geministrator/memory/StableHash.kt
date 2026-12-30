package com.hereliesaz.geministrator.memory

/** FNV-1a 64 over the UTF-8 of [text], in hex: identical on every platform and in Rust (`bank/codec.rs`, `stable_hash`). */
internal fun stableHash(text: String): String = fnv(text).toString(16)

/** The hash a saved vector keeps of the text it was made from: [stableHash]'s 64 bits folded into 32, as Rust works it out (`text_hash`). */
internal fun memoryTextHash(text: String): Int {
    val hash = fnv(text)
    return (hash xor (hash shr 32)).toInt()
}

/** What [stableHash] was: over UTF-16 units. Only the name of a bank's file from then is worked out with it; the two agree on ASCII. */
internal fun formerStableHash(text: String): String =
    text.fold(FNV_START) { hash, char -> (hash xor char.code.toULong()) * FNV_PRIME }.toString(16)

private const val FNV_START = 0xcbf29ce484222325uL
private const val FNV_PRIME = 0x100000001b3uL

private fun fnv(text: String): ULong =
    text.encodeToByteArray().fold(FNV_START) { hash, byte -> (hash xor byte.toUByte().toULong()) * FNV_PRIME }
