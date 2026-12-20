package com.hereliesaz.geministrator.events

// The browser cannot load a native library; the Rust crate has no wasm32 binding yet (docs/NATIVE-LIBRARIES.md).
internal actual fun foldEventChain(payloads: List<String>): ChainTip = EventChain.foldInKotlin(payloads)
