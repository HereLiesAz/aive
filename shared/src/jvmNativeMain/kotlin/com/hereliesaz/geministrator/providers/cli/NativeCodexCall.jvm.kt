package com.hereliesaz.geministrator.providers.cli

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.NativeCoreUnavailable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import uniffi.aive_ffi.codexCallOfLine

private val codexJson = Json { isLenient = true; ignoreUnknownKeys = true }

internal actual fun codexCallOfLineNatively(line: String): NativeCodexCall? {
    NativeCore.require()
    val call = codexCallOfLine(line) ?: return null
    val input = runCatching { codexJson.parseToJsonElement(call.args) as? JsonObject }.getOrNull()
        ?: throw NativeCoreUnavailable("the native core returned a Codex call whose input is not an object: ${call.args.take(120)}")
    return NativeCodexCall(call.tool, input, call.result, call.isError)
}
