package com.hereliesaz.geministrator.memory.procedural

// The browser cannot load a native library; its procedure store is SqlProcedureStore's and its observers are the Kotlin ones (docs/NATIVE-LIBRARIES.md).
internal actual fun openNativeProcedureStore(workflowId: String, path: String): ProcedureStore? = null

internal actual fun nativeHabitObserver(): NativeHabitObserver? = null
