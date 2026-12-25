package com.hereliesaz.geministrator.mcp

import android.os.Build

/**
 * The oldest Android the script sandbox is offered on (13). quickjs4j and Endive are Java 11+
 * libraries, and Android has some of what they call only from API 33: quickjs4j reads a failed
 * compile or a trap with `ByteArrayOutputStream.toString(Charset)`. Below it the error of a failing
 * script would be lost to a `NoSuchMethodError`, so there the tool is not offered at all.
 */
const val SCRIPT_SANDBOX_MIN_SDK: Int = 33

/**
 * The script sandbox on this Android device, or null below [SCRIPT_SANDBOX_MIN_SDK]. It is the
 * desktop's sandbox with the same bridge, consent and [ScriptLimits]; only the guest's memory is
 * held differently ([QuickJsScriptSandbox]).
 */
fun androidScriptSandbox(sdkInt: Int = Build.VERSION.SDK_INT): ScriptSandboxRuntime? =
    if (sdkInt >= SCRIPT_SANDBOX_MIN_SDK) QuickJsScriptSandbox(byteBufferMemory = true) else null
