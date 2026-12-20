package com.hereliesaz.geministrator.workflow

// The browser cannot load a native library; the Rust crate has no wasm32 binding yet (docs/NATIVE-LIBRARIES.md).
internal actual fun retryBackoffMillis(attempt: Int, seed: String): Long = retryBackoffMillisInKotlin(attempt, seed)
