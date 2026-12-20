package com.hereliesaz.geministrator.memory

// The browser cannot load a native library and keeps no bank file; its banks are the Kotlin store (docs/NATIVE-LIBRARIES.md).
internal actual fun openNativeMemoryBank(path: String, allowExternalReferences: Boolean): ClosableMemoryStore? = null
