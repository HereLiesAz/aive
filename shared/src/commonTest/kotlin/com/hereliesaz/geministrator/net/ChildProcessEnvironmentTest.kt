package com.hereliesaz.geministrator.net

import kotlin.test.Test
import kotlin.test.assertEquals

class ChildProcessEnvironmentTest {
    @Test
    fun onlyTheBasicsPassAndNamesMatchWithoutRegardToCase() {
        val inherited = mapOf(
            "PATH" to "/usr/bin", "Path" to "C:\\x", "HOME" to "/home/k", "HTTPS_PROXY" to "http://p:1",
            "OPENAI_API_KEY" to "a", "GITHUB_TOKEN" to "b", "GIT_DIR" to "/c", "AWS_SECRET_ACCESS_KEY" to "d",
        )
        assertEquals(setOf("PATH", "Path", "HOME", "HTTPS_PROXY"), ChildProcessEnvironment.allowed(inherited).keys)
        assertEquals(setOf("PATH", "Path", "HOME", "HTTPS_PROXY", "GITHUB_TOKEN"), ChildProcessEnvironment.allowed(inherited, listOf("github_token")).keys)
    }

    @Test
    fun termuxKeepsWhatItsProgramsNeedToStartAndNothingElseDoes() {
        val termux = mapOf("PREFIX" to "/data/data/com.termux/files/usr", "LD_PRELOAD" to "libtermux-exec.so", "GITHUB_TOKEN" to "b")
        assertEquals(setOf("PREFIX", "LD_PRELOAD"), ChildProcessEnvironment.allowed(termux).keys)
        val elsewhere = mapOf("PREFIX" to "/usr/local", "LD_PRELOAD" to "x.so")
        assertEquals(emptySet(), ChildProcessEnvironment.allowed(elsewhere).keys)
    }

    @Test
    fun aRefusalOfUsageReportingReachesTheProgram() {
        val inherited = mapOf("DO_NOT_TRACK" to "1", "DISABLE_TELEMETRY" to "1", "OPENAI_API_KEY" to "secret")
        assertEquals(setOf("DO_NOT_TRACK", "DISABLE_TELEMETRY"), ChildProcessEnvironment.allowed(inherited).keys)
    }
}
