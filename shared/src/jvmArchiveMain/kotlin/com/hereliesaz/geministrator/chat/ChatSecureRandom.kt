package com.hereliesaz.geministrator.chat

import java.security.SecureRandom

internal actual fun platformSecureRandomBytesOrNull(size: Int): ByteArray? =
    runCatching {
        require(size > 0)
        ByteArray(size).also(SecureRandom()::nextBytes)
    }.getOrNull()
