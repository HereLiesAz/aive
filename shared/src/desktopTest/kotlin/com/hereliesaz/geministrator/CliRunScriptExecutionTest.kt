package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import com.hereliesaz.geministrator.providers.cli.CliRunBuild
import com.hereliesaz.geministrator.providers.cli.CliRunMode
import com.hereliesaz.geministrator.providers.cli.CliRunRequest
import com.hereliesaz.geministrator.providers.cli.CliRunResult
import com.hereliesaz.geministrator.providers.cli.CliRunResultParser
import com.hereliesaz.geministrator.providers.cli.CliRunScript
import com.hereliesaz.geministrator.providers.cli.CliRunStatus
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The phone's run script, actually run: with `bash`, against a local repository standing in for the remote and a script standing in
 * for the CLI. Only the runtime's fixed paths are swapped for temporary ones, and `file:` transport is let through for the stand-in.
 */
class CliRunScriptExecutionTest {
    private val nonce = "0123456789abcdef0123456789abcdef"
    private val answer = """{"type":"result","subtype":"success","is_error":false,"result":"Done.","usage":{"input_tokens":5,"output_tokens":2}}"""
    private val answers = "echo '$answer'"

    private fun command(directory: File, vararg args: String) {
        val process = ProcessBuilder(*args).directory(directory).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), output)
    }

    /** Runs one task whose "CLI" is [cli], on a repository that [setup] added to before its first commit. */
    private fun run(cli: String, setup: String = "true", allowProjectConfig: Boolean = false): Pair<CliRunResult, String>? {
        if (System.getProperty("os.name") != "Linux") return null
        val base = createTempDirectory("aive-run-script-").toFile()
        try {
            val home = File(base, "home").apply { mkdirs() }
            val bin = File(base, "bin").apply { mkdirs() }
            val origin = File(base, "origin").apply { mkdirs() }
            command(origin, "bash", "-c", "set -e; git init -q -b main .; echo hi > README; $setup; git add -A; git -c user.name=t -c user.email=t@t commit -qm i")
            val config = File(base, "gitconfig")
            config.writeText("[url \"file://${origin.absolutePath}\"]\n\tinsteadOf = https://github.com/acme/app.git\n")
            File(bin, "claude").apply {
                writeText("#!/bin/bash\ncat >/dev/null\n$cli\n")
                assertTrue(setExecutable(true))
            }
            val built = CliRunScript.build(
                CliRunRequest(
                    CliAgentSpecs.Claude, CliRunMode.EditFiles, "https://github.com/acme/app.git", null, "aive/cli-t", "t", "Do it.", nonce,
                    allowProjectConfig = allowProjectConfig, useRepositoryToken = true, secretNames = setOf("MODE", "DEPLOY_KEY"),
                ),
            )
            val script = assertIs<CliRunBuild.Ready>(built).script
                .replace(CliRunScript.RUNTIME_HOME, home.absolutePath)
                .replace(CliRunScript.RUNTIME_PATH, "${bin.absolutePath}:/usr/bin:/bin")
                .replace("protocol.file.allow=never", "protocol.file.allow=always")
            val log = File(base, "log")
            val process = ProcessBuilder("bash", "-s").redirectErrorStream(true).redirectOutput(log).apply {
                environment()["HOME"] = home.absolutePath
                environment()["PATH"] = bin.absolutePath + ":" + System.getenv("PATH")
                environment()["GIT_CONFIG_GLOBAL"] = config.absolutePath
                environment()["GIT_CONFIG_NOSYSTEM"] = "1"
                environment()[CliRunScript.TOKEN_VARIABLE] = "sekrit-token"
                environment()[CliRunScript.SECRET_VARIABLE_PREFIX + "MODE"] = "mode-secret"
                environment()[CliRunScript.SECRET_VARIABLE_PREFIX + "DEPLOY_KEY"] = "deploy-secret"
            }.start()
            try {
                process.outputStream.bufferedWriter().use { it.write(script) }
                assertTrue(process.waitFor(60, TimeUnit.SECONDS), "The script hung")
            } finally {
                process.destroyForcibly()
            }
            val output = log.readText()
            assertTrue(File(home, ".aive-cli").listFiles().orEmpty().isEmpty(), "the run folder is removed")
            return CliRunResultParser.parse(output, nonce, CliAgentSpecs.Claude.outputFormat) to output
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun anEditComesBackAsACommitAndPatchAndTheTokenNeverReachesTheCli() {
        val (result, output) = run("env; echo new > new.txt\n$answers") ?: return
        assertEquals(CliRunStatus.Ok, result.status, output)
        assertEquals("Done.", result.answer)
        assertTrue("+new" in result.patch)
        assertTrue(result.commit.isNotBlank())
        assertEquals(5L, assertNotNull(result.usage).inputTokens)
        assertFalse("sekrit-token" in output)
    }

    @Test
    fun aSecretReachesTheCliUnderItsNameEvenWhenTheScriptUsesThatNameItself() {
        val (result, output) = run("[ \"\$DEPLOY_KEY \$MODE\" = 'deploy-secret mode-secret' ] || exit 3\n$answers") ?: return
        assertEquals(CliRunStatus.Ok, result.status, output)
    }

    @Test
    fun trackedProjectSettingsRefuseTheRunUnlessAllowed() {
        val setup = "mkdir .claude; echo '{}' > .claude/settings.json"
        val (refused, output) = run(answers, setup) ?: return
        assertEquals(CliRunStatus.Refused, refused.status, output)
        assertEquals(CliRunStatus.Ok, run(answers, setup, allowProjectConfig = true)!!.first.status)
    }

    @Test
    fun aChangeToAutomationOrGitControlFilesIsDiscarded() {
        listOf("mkdir -p .github/workflows; echo x > .github/workflows/a.yml", "echo '* filter=x' > .gitattributes").forEach { change ->
            val (result, output) = run("$change\n$answers") ?: return
            assertEquals(CliRunStatus.Failed, result.status, output)
            assertTrue("discarded" in result.reason, result.reason)
            assertEquals("", result.patch)
            assertEquals("", result.commit)
        }
    }

    @Test
    fun linksOutOfTheCheckoutAreRefusedWhetherTrackedOrMade() {
        val (made, output) = run("ln -s /etc/passwd p\n$answers") ?: return
        assertEquals(CliRunStatus.Failed, made.status, output)
        assertEquals("", made.commit)
        assertEquals(CliRunStatus.Refused, run(answers, "ln -s ../../outside o")!!.first.status)
        assertEquals(CliRunStatus.Refused, run(answers, "ln -s . d; ln -s d/../outside x")!!.first.status)
    }

    @Test
    fun anAnswerTooLongToBringBackWholeIsStillReadAndSaysItWasCut() {
        // The compaction runs on the runtime's node, which a desktop without it cannot stand in for.
        if (System.getProperty("os.name") != "Linux" || System.getenv("PATH").orEmpty().split(':').none { File(it, "node").canExecute() }) return
        val long = "printf '{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"usage\":{\"input_tokens\":7,\"output_tokens\":3},\"result\":\"BEGIN'; " +
            "head -c 200000 /dev/zero | tr '\\0' a; printf '\"}\\n'"
        // node may live outside /usr/bin, where the script's own shell still finds it through the outer PATH.
        val (result, output) = run(long) ?: return
        assertEquals(CliRunStatus.Ok, result.status, output.take(500))
        assertTrue(result.answerTruncated)
        assertFalse(result.answerIsError)
        assertTrue(result.answer.startsWith("BEGINaaa"))
        assertTrue("[Cut:" in result.answer)
        assertEquals(7L, result.usage?.inputTokens)
    }
}
