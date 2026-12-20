package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UserFacingErrorTest {
    @Test
    fun authFailuresMapToKeyRejected() {
        listOf(
            "HTTP 401 Unauthorized",
            "Client request(POST https://api.example/v1) invalid: 403 Forbidden",
            "invalid_api_key: Incorrect API key provided",
            "Authentication failed",
        ).forEach { assertEquals(ErrorKind.KeyRejected, classifyError(it), it) }
    }

    @Test
    fun theNativeCoreFailureIsNamedAndNotReadAsAStatusCode() {
        // The reason carries a number a status-code rule would otherwise catch (a file name with 401, an ABI version).
        listOf(
            "Aive native core unavailable: the library 'aive_ffi' did not load (libaive_ffi.so: 401 bad ELF); build it for this platform",
            "Aive native core unavailable: the native core refused the call: role=429",
        ).forEach { assertEquals(ErrorKind.NativeCore, classifyError(it), it) }
    }

    @Test
    fun throttlingMapsToRateLimited() {
        listOf("429 Too Many Requests", "Rate limit reached for requests", "RESOURCE_EXHAUSTED: quota exceeded")
            .forEach { assertEquals(ErrorKind.RateLimited, classifyError(it), it) }
    }

    @Test
    fun aSpentBalanceIsOutOfCreditNotRateLimited() {
        listOf(
            // Seen on Android: a 402 whose body names its "quota" read as a rate limit.
            "Unable to generate compatible chat response: HTTP 402: {\"message\":\"Payment required to access this resource. " +
                "Visit your billing tab.\",\"type\":\"payment_required_error\",\"param\":\"quota\",\"code\":\"payment_required\"}",
            "insufficient_quota: You exceeded your current quota, please check your plan and billing details.",
            "Your credit balance is too low to access the API",
            // Ollama Cloud, from 2026-11-09: some cloud models need credits on the account.
            "this model requires credits; add credits to your account to use it",
        ).forEach { assertEquals(ErrorKind.OutOfCredit, classifyError(it), it) }
    }

    @Test
    fun networkFailuresMapToOfflineOrTimeout() {
        assertEquals(ErrorKind.Offline, classifyError("Unable to resolve host \"api.openai.com\""))
        assertEquals(ErrorKind.Offline, classifyError("java.net.ConnectException: Connection refused"))
        assertEquals(ErrorKind.TimedOut, classifyError("Request timeout has expired"))
        assertEquals(ErrorKind.TimedOut, classifyError("Read timed out"))
    }

    @Test
    fun numbersInsideOtherNumbersAreNotStatusCodes() {
        assertEquals(ErrorKind.Other, classifyError("Task 14290 failed at step 4010"))
    }

    @Test
    fun unknownOrBlankIsOther() {
        assertEquals(ErrorKind.Other, classifyError(null))
        assertEquals(ErrorKind.Other, classifyError("   "))
        assertEquals(ErrorKind.Other, classifyError("Project could not be loaded"))
    }

    @Test
    fun aMissingAgentIsNamedAsSuchNotAsARejectedKey() {
        assertEquals(
            ErrorKind.NoAgent,
            classifyError("No agent provider satisfies required capabilities [RepositoryRead, RepositoryWrite]"),
        )
        assertEquals(ErrorKind.NoAgent, classifyError("OpenCode runs against a linked GitHub repository"))
    }

    @Test
    fun aStatusOrCodeDecidesBeforeAWordInTheBody() {
        // A word in the body must not outrank the status the provider sent.
        assertEquals(ErrorKind.RateLimited, classifyError("Unable to generate: HTTP 429: slow down, your billing is fine"))
        assertEquals(ErrorKind.ServerError, classifyError("Unable to generate: HTTP 500: the quota service failed"))
        assertEquals(ErrorKind.BadRequest, classifyError("Unable to generate: HTTP 400: invalid_request, field billing_address is missing"))
        assertEquals(ErrorKind.KeyRejected, classifyError("Unable to generate: HTTP 401: see your billing page for a new key"))
        // A code that says the balance is spent still wins over the 429 it rides on.
        assertEquals(ErrorKind.OutOfCredit, classifyError("HTTP 429: {\"code\":\"insufficient_quota\"}"))
        // LLM7's free allowance returns by itself (seen live 2026-12-02): wait, not "add credits".
        assertEquals(
            ErrorKind.RateLimited,
            classifyError("HTTP 429: {\"error\":{\"message\":\"Your free token allowance has been reached. Please retry in 3600 seconds. To continue with pay-as-you-go, add funds to your account\",\"type\":\"insufficient_quota\",\"code\":\"quota_exceeded\",\"retry_after\":3600}}"),
        )
    }

    @Test
    fun wordsAloneStillClassifyWhenThereIsNoStatus() {
        assertEquals(ErrorKind.OutOfCredit, classifyError("Fix the billing page"))
        assertEquals(ErrorKind.RateLimited, classifyError("You exceeded your quota"))
        assertEquals(ErrorKind.ServerError, classifyError("The model is overloaded"))
    }

    @Test
    fun cliStoppedAfterMinutesReadsAsTimedOut() {
        assertEquals(ErrorKind.TimedOut, classifyError("Claude Code timed out and was stopped after 30 minutes."))
    }

    @Test
    fun a2aAndMoyaiDidNotFinishInTimeReadAsTimedOut() {
        assertEquals(ErrorKind.TimedOut, classifyError("Remote agent timed out: it did not finish in time"))
        assertEquals(ErrorKind.TimedOut, classifyError("Moyai session abc12345 timed out: it did not finish in time"))
    }

    @Test
    fun aSessionIdThatLooksLikeAStatusDoesNotHideTheTimeout() {
        // Hex ids can hold a bounded 400 or 502: the app's own deadline sentence still wins, so the step fails over.
        assertEquals(ErrorKind.TimedOut, classifyError("Moyai session ab400cd1 timed out: it did not finish in time"))
        assertEquals(ErrorKind.TimedOut, classifyError("Moyai session x502y timed out: it did not finish in time"))
        assertTrue(com.hereliesaz.geministrator.workflow.ProviderFailover.shouldFailOver("Moyai session ab400cd1 timed out: it did not finish in time"))
    }

    @Test
    fun aReplyWithNoAssistantTextIsAProviderThatIsUpButFailingSoAnotherSourceTakesOver() {
        assertEquals(ErrorKind.ServerError, classifyError("Compatible chat response did not contain assistant text"))
    }

    @Test
    fun exceptionTextIsNeverTakenForTheAppsOwnSentence() {
        listOf(
            "java.net.UnknownHostException: api.example.com",
            "kotlin.IllegalStateException: boom",
            "Unexpected JSON token at offset 12: {\"a\"}",
            "HTTP 500 Internal Server Error",
            "Connection reset\nat io.ktor.client.HttpClient",
            "",
        ).forEach { assertTrue(!isPlainReason(it), it) }
        assertTrue(!isPlainReason(null))
    }

    @Test
    fun theAppsOwnShortSentenceIsKeptAsItIs() {
        assertTrue(isPlainReason("That address is not one an agent can be let in from."))
        assertTrue(!isPlainReason("x".repeat(400)))
    }
}
