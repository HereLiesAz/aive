package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.ModelChoice
import com.hereliesaz.geministrator.ModelChoiceProblem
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

    fun boxSelector(vendor: WebVendor): String = vendor.boxSelector

    fun answerSelector(vendor: WebVendor): String = vendor.answerSelector

    fun busySelector(vendor: WebVendor): String = vendor.busySelector

    /** Shared by the scripts below: how a name is compared, what counts as seen, and a press the menus of these pages answer to. */
    private const val MENU_HELPERS = """
        function plain(t) { return (t || '').toLowerCase().replace(/[^\p{L}\p{N}]/gu, ''); }
        function seen(e) { return !!(e && e.getClientRects().length); }
        function name(e) { return plain((e.innerText || e.getAttribute('aria-label') || '').trim().split('\n')[0]); }
        function on(e) { return e.getAttribute('aria-checked') === 'true' || e.getAttribute('aria-pressed') === 'true' || /^(checked|on)$/.test(e.getAttribute('data-state') || ''); }
        function press(e) {
            ['pointerdown', 'mousedown', 'pointerup', 'mouseup'].forEach(function(kind) {
                var type = kind.indexOf('pointer') === 0 && window.PointerEvent ? PointerEvent : MouseEvent;
                e.dispatchEvent(new type(kind, { bubbles: true, cancelable: true, button: 0, view: window }));
            });
            e.click();
        }
        function same(a, b) { return a === b || (a.length > 2 && b.length > 2 && (a.slice(-b.length) === b || b.slice(-a.length) === a)); }
        function find(list, wanted) {
            if (!wanted) return null;
            var named = list.filter(function(e) { return name(e) === wanted; });
            if (!named.length) named = list.filter(function(e) { return same(name(e), wanted); });
            if (!named.length) {
                named = list.filter(function(e) { return name(e).indexOf(wanted) === 0; });
                if (named.length > 1) named = [];
            }
            return named[0] || null;
        }
        function all(selector) { return Array.prototype.slice.call(document.querySelectorAll(selector)).filter(seen); }"""

    /** What the entries of an open menu are, on any of these pages. */
    private const val MENU_ITEMS =
        "[role=menuitem], [role=menuitemradio], [role=menuitemcheckbox], [role=option], [role=menu] button, [role=listbox] li, .mat-mdc-menu-item"

    /** Where a page keeps the amount of thinking when that is not in its model menu. */
    private const val THINKING_MENU =
        "button[aria-label*='thinking' i], button[aria-label*='effort' i], button[aria-label*='reasoning' i], [data-testid*='thinking' i], [data-testid*='effort' i]"

    /** Opens the menu [selector] finds: `set` when it already shows [wanted], `open` when it was pressed, `` when it is not there. */
    fun openMenuScript(selector: String, wanted: String): String = """(function(){$MENU_HELPERS
        var menu = all(${literal(selector)})[0];
        if (!menu) return '';
        var wanted = plain(${literal(wanted)});
        if (wanted && name(menu) === wanted) return 'set';
        press(menu);
        return 'open';
    })()"""

    /** Picks [wanted] in the open menu: `picked`, `more` when it opened a further menu to look in, or `` when it is not (yet) there. */
    fun pickScript(wanted: String): String = """(function(){$MENU_HELPERS
        var items = all(${literal(MENU_ITEMS)});
        var item = find(items, plain(${literal(wanted)}));
        if (item) { if (!on(item)) press(item); return 'picked'; }
        var more = items.filter(function(e) { return e.getAttribute('aria-haspopup') && !e.dataset.aiveOpened && /^(more|other|all)?(models|thinking|effort|reasoning)/.test(name(e)); })[0];
        if (!more) return '';
        more.dataset.aiveOpened = '1';
        press(more);
        return 'more';
    })()"""

    /** Turns on the button or switch that stands on the page under exactly the name [wanted]: `picked`, or `` when there is none. */
    fun switchScript(wanted: String): String = """(function(){$MENU_HELPERS
        var found = all('button, [role=switch], [role=radio], [role=checkbox]').filter(function(e) { return name(e) && name(e) === plain(${literal(wanted)}); })[0];
        if (!found) return '';
        if (!on(found)) press(found);
        return 'picked';
    })()"""

    private const val CLOSE_MENU = """(function(){
        (document.activeElement || document.body).dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true }));
        return '';
    })()"""

    private suspend fun pickInMenu(page: AiModePage, selector: String, wanted: String, pause: suspend (Long) -> Unit): Boolean {
        when (page.evaluate(openMenuScript(selector, wanted))) {
            "set" -> return true
            "open" -> Unit
            else -> return false
        }
        var picked = false
        for (look in 1..MENU_LOOKS) {
            pause(MENU_PAUSE_MILLIS)
            picked = page.evaluate(pickScript(wanted)) == "picked"
            if (picked) break
        }
        pause(MENU_PAUSE_MILLIS)
        page.evaluate(CLOSE_MENU)
        return picked
    }

    /**
     * Picks what the keeper chose, by the names the page shows, before the question is sent. A name that is not there is no reason to lose
     * the answer: the site's own choice stands, and what was missing is returned so that it can be said.
     */
    internal suspend fun choose(vendor: WebVendor, page: AiModePage, choice: ModelChoice, pause: suspend (Long) -> Unit): ModelChoiceProblem? {
        val model = choice.model
        val modelSet = model == null || pickInMenu(page, vendor.modelSelector, model, pause)
        val thinking = choice.thinking
        val thinkingSet = thinking == null ||
            pickInMenu(page, vendor.modelSelector, thinking, pause) ||
            page.evaluate(switchScript(thinking)) == "picked" ||
            pickInMenu(page, THINKING_MENU, thinking, pause)
        return if (!modelSet) ModelChoiceProblem.ModelNotOnPage else if (!thinkingSet) ModelChoiceProblem.ThinkingNotOnPage else null
    }

    private const val MENU_LOOKS = 6
    private const val MENU_PAUSE_MILLIS = 300L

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
        choice: ModelChoice = ModelChoice.AsItComes,
        onChoice: (ModelChoiceProblem?) -> Unit = {},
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
        // 2. Pick the model and the thinking, where they were chosen, and send it.
        if (!choice.isDefault) onChoice(choose(vendor, page, choice, pause))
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
