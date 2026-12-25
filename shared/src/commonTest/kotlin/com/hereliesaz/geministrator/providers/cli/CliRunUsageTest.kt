package com.hereliesaz.geministrator.providers.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CliRunUsageTest {
    private val nonce = "0123456789abcdef0123456789abcdef"

    private fun block(answer: String, truncated: Boolean = false, patch: String = "") = buildString {
        appendLine("AIVE-RESULT-BEGIN $nonce")
        appendLine("status=ok")
        appendLine("exit=0")
        appendLine("answer-truncated=${if (truncated) 1 else 0}")
        appendLine("AIVE-ANSWER-BEGIN $nonce")
        appendLine(answer)
        appendLine("AIVE-ANSWER-END $nonce")
        appendLine("AIVE-PATCH-BEGIN $nonce")
        appendLine(patch)
        appendLine("AIVE-PATCH-END $nonce")
        appendLine("AIVE-RESULT-END $nonce")
    }

    @Test
    fun claudesInputTokensIncludeWhatWasCached() {
        val line = """{"type":"result","result":"ok","total_cost_usd":0.5,"usage":{"input_tokens":3,"cache_creation_input_tokens":100,"cache_read_input_tokens":1000,"output_tokens":7}}"""
        val usage = CliRunResultParser.parse(block(line), nonce, CliOutputFormat.ClaudeStreamJson).usage
        assertEquals(CliEvent.Usage(1103L, 7L, 0.5), usage)
    }

    @Test
    fun codexTurnsAreAddedUpAndNoReportIsNoUsage() {
        val turns = """{"type":"turn.completed","usage":{"input_tokens":10,"output_tokens":1}}""" + "\n" +
            """{"type":"turn.completed","usage":{"input_tokens":20,"output_tokens":2}}"""
        assertEquals(CliEvent.Usage(30L, 3L, null), CliRunResultParser.parse(block(turns), nonce, CliOutputFormat.CodexJsonl).usage)
        assertNull(CliRunResultParser.parse(block("plain"), nonce, CliOutputFormat.PlainText).usage)
    }

    @Test
    fun aCutAnswerWithNothingLeftToReadIsNotAnEmptySuccess() {
        val cut = "aaaa\"}"
        val lost = CliRunResultParser.parse(block(cut, truncated = true), nonce, CliOutputFormat.ClaudeStreamJson)
        assertTrue(lost.answerTruncated)
        assertTrue(lost.answerIsError)
        assertTrue("too long" in lost.answer)
        val changed = CliRunResultParser.parse(block(cut, truncated = true, patch = "diff --git a b"), nonce, CliOutputFormat.ClaudeStreamJson)
        assertEquals(false, changed.answerIsError)
        val plain = CliRunResultParser.parse(block("the end", truncated = true), nonce, CliOutputFormat.PlainText)
        assertTrue(plain.answer.startsWith("[Only the end"))
        assertTrue(plain.answer.endsWith("the end"))
    }
}
