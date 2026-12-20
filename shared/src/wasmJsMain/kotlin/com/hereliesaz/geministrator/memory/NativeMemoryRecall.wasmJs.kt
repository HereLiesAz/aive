package com.hereliesaz.geministrator.memory

// The browser cannot load a native library and keeps no bank file; its recall is GraphMemoryTool (docs/NATIVE-LIBRARIES.md).
internal actual fun recallBankNatively(bankPath: String, query: MemoryQuery): List<NativeRecallHit>? = null
