package com.hereliesaz.geministrator.memory

/** FNV-1a 64, hex: identical on every platform. */
internal fun stableHash(text: String): String {
    var hash = -0x340d631b7bdddcdbL
    text.forEach { char ->
        hash = hash xor char.code.toLong()
        hash *= 0x100000001b3L
    }
    return hash.toULong().toString(16)
}
