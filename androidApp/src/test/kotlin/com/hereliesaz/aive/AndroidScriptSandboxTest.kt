package com.hereliesaz.aive

import com.hereliesaz.geministrator.mcp.SCRIPT_SANDBOX_MIN_SDK
import com.hereliesaz.geministrator.mcp.ScriptBridge
import com.hereliesaz.geministrator.mcp.ScriptBridgeReply
import com.hereliesaz.geministrator.mcp.ScriptLimits
import com.hereliesaz.geministrator.mcp.ScriptRunResult
import com.hereliesaz.geministrator.mcp.androidScriptSandbox
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The sandbox as Android builds it (its memory and dependencies), run on the host JVM. It does not run
 * on ART: dexing is checked by the APK build, and behaviour on a phone only by using it there.
 */
class AndroidScriptSandboxTest {
    private val echo = object : ScriptBridge {
        override val toolNames = listOf("m1_echo")

        override suspend fun call(toolName: String, argumentsJson: String) = ScriptBridgeReply(argumentsJson, isError = false)
    }

    private fun sandbox() = assertNotNull(androidScriptSandbox(SCRIPT_SANDBOX_MIN_SDK))

    @Test
    fun offeredOnlyFromTheMinimumAndroid() {
        assertNull(androidScriptSandbox(SCRIPT_SANDBOX_MIN_SDK - 1))
        assertNotNull(androidScriptSandbox(SCRIPT_SANDBOX_MIN_SDK))
    }

    @Test
    fun runsAScriptThatCallsATool() = runBlocking<Unit> {
        val result = sandbox().run(
            "const a = JSON.parse(tools.m1_echo({ n: 41 })); const b = await tools.m1_echo.async({ n: 1 }); " +
                "return a.n + JSON.parse(b).n + ' é';",
            ScriptLimits(),
            echo,
        )
        assertEquals(ScriptRunResult.Completed("\"42 é\""), result)
    }

    @Test
    fun theTimeAndMemoryLimitsStopIt() = runBlocking<Unit> {
        val spun = sandbox().run("while (true) {}", ScriptLimits(guestTimeMillis = 2_000), echo)
        assertTrue(assertIs<ScriptRunResult.Failed>(spun).limitExceeded)
        val grew = sandbox().run(
            "const keep = []; while (true) keep.push('x'.repeat(1 << 20) + keep.length);",
            ScriptLimits(memoryBytes = 16L * 1024 * 1024, guestTimeMillis = 20_000),
            echo,
        )
        assertIs<ScriptRunResult.Failed>(grew)
    }

    @Test
    fun aScriptThatDoesNotCompileIsAFailure() = runBlocking<Unit> {
        assertIs<ScriptRunResult.Failed>(sandbox().run("return (;", ScriptLimits(), echo))
    }
}
