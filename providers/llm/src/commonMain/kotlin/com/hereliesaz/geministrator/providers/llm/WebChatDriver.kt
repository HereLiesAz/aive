package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.WebVendor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The fallback for a signed-in chat site: drive its page, unseen, the way a person would. The page is opened with the kept session, a box is
 * found and the question typed and sent, then the page's last answer is read until the site says it has stopped writing. Slower than the private
 * route, but it is the site's own page, so it keeps working while the site changes how its service speaks, and it passes the checks a real browser passes.
 *
 * The selectors below read each page's own markup as it is known today and are NOT verified against the live pages (no account here). Where one
 * is not found the ask says what it saw, in words that let another Source take the work.
 */
internal object WebChatDriver {
    /** What the page shows right now: `box` (ready for a question), `login` (asks to sign in), `challenge` (a human check) or `` (not ready). */
    fun stateScript(vendor: WebVendor): String = """(function(){
        var text = (document.body ? document.body.innerText : '').toLowerCase();
        if (/just a moment|verify you are human|checking your browser|unusual traffic|not a robot/.test(text)) return 'challenge';
        if (document.querySelector(${literal(boxSelector(vendor))})) return 'box';
        if (/(^|\n)\s*(log in|sign in|sign up|continue with google|continue with email)\s*($|\n)/.test(text) || /\/(login|signin|auth)/.test(location.pathname)) return 'login';
        return '';
    })()"""

    /** The page's last answer and whether it is still being written, as JSON: `{"text":"…","busy":true}`. */
    fun answerScript(vendor: WebVendor): String = """(function(){
        var nodes = document.querySelectorAll(${literal(answerSelector(vendor))});
        var last = nodes.length ? nodes[nodes.length - 1] : null;
        var busy = !!document.querySelector(${literal(busySelector(vendor))});
        ${if (vendor == WebVendor.Claude) "if (last && last.getAttribute('data-is-streaming') === 'true') busy = true;" else ""}
        return JSON.stringify({ text: last ? (last.innerText || '') : '', busy: busy });
    })()"""

    fun boxSelector(vendor: WebVendor): String = when (vendor) {
        WebVendor.Claude -> "div[contenteditable=true], textarea"
        WebVendor.ChatGpt -> "#prompt-textarea, div[contenteditable=true], textarea"
        WebVendor.Gemini -> "rich-textarea .ql-editor, div[contenteditable=true], textarea"
    }

    fun answerSelector(vendor: WebVendor): String = when (vendor) {
        WebVendor.Claude -> "[data-is-streaming], .font-claude-response, .font-claude-message"
        WebVendor.ChatGpt -> "[data-message-author-role=assistant]"
        WebVendor.Gemini -> "model-response message-content, .model-response-text, message-content"
    }

    fun busySelector(vendor: WebVendor): String = when (vendor) {
        WebVendor.Claude -> "button[aria-label*='Stop'], button[aria-label*='stop']"
        WebVendor.ChatGpt -> "[data-testid=stop-button], button[aria-label*='Stop']"
        WebVendor.Gemini -> "button[aria-label*='Stop'], mat-icon[fonticon=stop], .stop-icon"
    }

    private fun literal(text: String): String = kotlinx.serialization.json.JsonPrimitive(text).toString()

    private class Seen(val text: String, val busy: Boolean)

    private fun read(raw: String): Seen? = runCatching {
        val obj: JsonObject = Json.parseToJsonElement(raw).jsonObject
        Seen(obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty().trim(), obj["busy"]?.jsonPrimitive?.booleanOrNull == true)
    }.getOrNull()

    /**
     * Asks [question] on [page] (already opened on the vendor's chat page with the session) and returns the finished answer. Throws
     * [WebSessionExpired] when the page asks to sign in, and [WebSessionUnavailable] for anything else that stops it.
     */
    suspend fun ask(
        vendor: WebVendor,
        page: AiModePage,
        question: String,
        timeoutMillis: Long,
        now: () -> Long,
        pause: suspend (Long) -> Unit,
        pollMillis: Long = 600L,
        settleMillis: Long = 1_500L,
        readyMillis: Long = 30_000L,
    ): String {
        // 1. Wait for the page to be ready for a question.
        val opened = now()
        var state = ""
        while (state != "box") {
            state = page.evaluate(stateScript(vendor))
            if (state == "box") break
            if (state == "challenge" && now() - opened >= readyMillis / 2) {
                throw WebSessionUnavailable("${vendor.displayName} asked for a human check (unusual traffic). Open ${vendor.displayName} in a browser on this connection, pass the check, then try again.")
            }
            if (now() - opened >= readyMillis) {
                if (state == "login") throw WebSessionExpired(vendor)
                throw WebSessionUnavailable("${vendor.displayName}'s page did not show its question box in time (it may have changed, or this session is not signed in: Google sign-in is not allowed inside apps, so sign in again with Continue with email on ${vendor.displayName}'s page).")
            }
            pause(pollMillis)
        }
        // 2. Send it.
        if (!page.typeAndSend(question)) throw WebSessionUnavailable("${vendor.displayName}'s page took no question here (its box could not be filled or sent).")
        // 3. Read the answer until the site says it is done and it has stopped changing.
        val started = now()
        var last = ""
        var stableSince = started
        var sawBusy = false
        while (true) {
            val seen = read(page.evaluate(answerScript(vendor)))
            if (seen != null) {
                if (seen.busy) sawBusy = true
                if (seen.text != last) {
                    last = seen.text
                    stableSince = now()
                }
                if (last.isNotEmpty() && !seen.busy && (sawBusy || now() - stableSince >= settleMillis * 2) && now() - stableSince >= settleMillis) return last
            }
            if (now() - started >= timeoutMillis) {
                throw WebSessionUnavailable("${vendor.displayName} did not finish in time" + if (last.isEmpty()) " and showed no answer." else ": its answer was still being written.")
            }
            pause(pollMillis)
        }
    }
}
