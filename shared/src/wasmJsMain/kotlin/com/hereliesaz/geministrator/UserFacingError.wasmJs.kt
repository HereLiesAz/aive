package com.hereliesaz.geministrator

// The browser cannot load a native library; the Rust crate has no wasm32 binding yet (docs/NATIVE-LIBRARIES.md).
internal actual fun classifyRawError(raw: String?): ErrorKind = classifyErrorInKotlin(raw)
