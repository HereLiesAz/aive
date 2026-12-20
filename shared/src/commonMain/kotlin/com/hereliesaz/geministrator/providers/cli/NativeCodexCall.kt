package com.hereliesaz.geministrator.providers.cli

import kotlinx.serialization.json.JsonObject

/*
 * Codex's own tool calls as actions (rust/crates/aive-ffi/src/habits_macros.rs `codex_call_of_line`, `aive_memory::habits::codex`): what one line of
 * `codex exec --json` says about a call it finished, read exactly as `CliOutputReader` reads a Claude Code call. It is new capability: no Kotlin
 * rule reads these lines (the Kotlin reader reported them as progress only), so there is no oracle, and the Rust tests and `NativeCoreParityTest`
 * pin the shape. The item shape is Codex's documented event stream and was never confirmed against a live Codex here: an overrulable default. On
 * Android and the desktop a library that is missing or from another API version throws [com.hereliesaz.geministrator.NativeCoreUnavailable].
 */

/** A finished call: its tool, its input exactly as sent, its answer (at most 20,000 characters) and whether it failed. */
internal data class NativeCodexCall(val tool: String, val input: JsonObject, val result: String, val isError: Boolean)

/** The call [line] reports, or null when it reports none (not a finished call, or not JSON). */
internal expect fun codexCallOfLineNatively(line: String): NativeCodexCall?
