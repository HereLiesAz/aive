package com.hereliesaz.geministrator.memory

// The browser cannot load a native library and keeps no bank file; its stores read through their own drivers (docs/NATIVE-LIBRARIES.md).
internal actual val nativeBankReadSupported: Boolean = false

internal actual fun readBankNatively(bankPath: String): NativeBankRows? = null

internal actual fun readBankSinceNatively(bankPath: String, previous: MemorySnapshot): NativeBankRows? = null
