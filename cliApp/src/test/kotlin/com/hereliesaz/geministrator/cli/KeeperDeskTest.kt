package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.mcpbridge.ControlReply
import com.hereliesaz.geministrator.mcpbridge.ControlTransport
import com.hereliesaz.geministrator.mcpbridge.ControlUnreachable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `aive desk`: the view model, the keys and the drawing are pure, so they are tested without a terminal or an engine. */
class KeeperDeskTest {
    private val view = Json.parseToJsonElement(
        """{"attached":true,"declineAfterSeconds":600,
        "requests":[
          {"id":"r1","kind":"a session joining as a role","title":"Claude Code wants to work as Reviewer","origin":"Claude Code","lines":["A program calls itself Claude Code.","If you allow it, it is handed only the steps assigned to that role."]},
          {"id":"r2","kind":"a Store package","title":"Codex asked about a package","origin":"Codex","lines":["Codex asked about a package."]}
        ],
        "sessions":[{"id":"s1","label":"Gemini","role":"Researcher","state":"active","tasksTaken":2,"resultsSent":1,"kit":"Written: .gemini/x.md"},{"id":"s2","label":"Waiting one","role":"Reviewer","state":"waiting_for_you","tasksTaken":0,"resultsSent":0}],
        "approvals":{"gates":[{"gateId":"g","runId":"run-1","creatureId":"c-9","kind":"Approval","status":"Pending","reason":"Deploy to staging"}]},
        "recent":["session s1 took step 1"]}""",
    ) as JsonObject

    private val parsed = DeskParser.parse(view)

    @Test
    fun theEnginesAnswerBecomesPlainItemsInOrder() {
        assertTrue(parsed.attached)
        assertEquals(600L, parsed.declineAfterSeconds)
        assertEquals(listOf(DeskKind.Request, DeskKind.Request, DeskKind.Approval, DeskKind.Session), parsed.items.map { it.kind })
        assertEquals(listOf("r1", "r2", "run-1/c-9", "s1"), parsed.items.map { it.id }, "a session still waiting is already a request, not a second item")
        assertEquals("run-1", parsed.items[2].runId)
        assertEquals("c-9", parsed.items[2].creatureId)
        assertTrue(parsed.items[3].lines.first().contains("2 steps") && parsed.items[3].lines.last().contains("Role kit"))
    }

    @Test
    fun anEmptyOrOddAnswerIsAnEmptyDeskNotAnError() {
        val empty = DeskParser.parse(JsonObject(emptyMap()))
        assertFalse(empty.attached)
        assertTrue(empty.items.isEmpty())
        assertTrue(DeskParser.parse(Json.parseToJsonElement("""{"requests":[1,{"title":"no id"}],"sessions":"x","approvals":null}""") as JsonObject).items.isEmpty())
    }

    private fun press(state: DeskState, vararg keys: DeskKey): Pair<DeskState, List<DeskAction>> {
        var s = state
        val done = ArrayList<DeskAction>()
        for (k in keys) { val (next, action) = DeskKeys.handle(s, k); s = next; if (action != null) done += action }
        return s to done
    }

    private val start = DeskState(view = parsed)

    @Test
    fun movingStaysInsideTheList() {
        assertEquals(0, press(start, DeskKey.Up).first.selected)
        assertEquals(3, press(start, DeskKey.Down, DeskKey.Down, DeskKey.Down, DeskKey.Down, DeskKey.Down).first.selected)
        assertEquals(1, press(start, DeskKey.Down, DeskKey.Down, DeskKey.Up).first.selected)
    }

    @Test
    fun allowingAskedFirstAndOnlyAYesGoesThrough() {
        val (asked, none) = press(start, DeskKey.Allow)
        assertTrue(none.isEmpty(), "nothing is sent before it is confirmed")
        assertEquals(DeskAction.Answer("r1", true), asked.confirming)
        assertTrue(DeskKeys.question(asked.confirming!!, parsed).contains("Claude Code wants to work as Reviewer"))
        val (_, sent) = press(asked, DeskKey.Confirm)
        assertEquals(listOf<DeskAction>(DeskAction.Answer("r1", true)), sent)
        for (other in listOf(DeskKey.Decline, DeskKey.Allow, DeskKey.Other, DeskKey.Down, DeskKey.Quit)) {
            val (cancelled, nothing) = press(asked, other)
            assertTrue(nothing.isEmpty(), "$other cancels")
            assertNull(cancelled.confirming)
            assertTrue("Nothing was changed" in cancelled.message)
        }
    }

    @Test
    fun decliningIsOneKeyBecauseItOnlyEverSaysNo() {
        val (_, sent) = press(start, DeskKey.Decline)
        assertEquals(listOf<DeskAction>(DeskAction.Answer("r1", false)), sent)
    }

    @Test
    fun anApprovalAndARemovalAreConfirmedAndEachItsOwnKind() {
        val onApproval = start.copy(selected = 2)
        val (asked, none) = press(onApproval, DeskKey.Allow)
        assertTrue(none.isEmpty())
        assertEquals(DeskAction.Approve("run-1", "c-9"), asked.confirming)
        assertEquals(listOf<DeskAction>(DeskAction.Approve("run-1", "c-9")), press(asked, DeskKey.Confirm).second)
        // An approval cannot be declined from here, and a session cannot be allowed again.
        assertTrue(press(onApproval, DeskKey.Decline).second.isEmpty())
        val onSession = start.copy(selected = 3)
        assertTrue(press(onSession, DeskKey.Allow).first.confirming == null)
        val (removing, nothing) = press(onSession, DeskKey.Remove)
        assertTrue(nothing.isEmpty())
        assertEquals(listOf<DeskAction>(DeskAction.RemoveSession("s1")), press(removing, DeskKey.Confirm).second)
        assertTrue(press(start, DeskKey.Remove).first.message.contains("Only a session"))
    }

    @Test
    fun quitEndAndAnEmptyDesk() {
        assertEquals(listOf<DeskAction>(DeskAction.Quit), press(start, DeskKey.Quit).second)
        assertEquals(listOf<DeskAction>(DeskAction.Quit), press(start, DeskKey.End).second)
        val empty = DeskState()
        assertTrue(press(empty, DeskKey.Allow, DeskKey.Decline, DeskKey.Remove, DeskKey.Down, DeskKey.Up).second.isEmpty())
    }

    @Test
    fun theKeysAreTheLettersTheScreenSays() {
        assertEquals(DeskKey.Allow, DeskKeys.fromChar('a'))
        assertEquals(DeskKey.Allow, DeskKeys.fromChar('A'))
        assertEquals(DeskKey.Decline, DeskKeys.fromChar('d'))
        assertEquals(DeskKey.Remove, DeskKeys.fromChar('r'))
        assertEquals(DeskKey.Confirm, DeskKeys.fromChar('y'))
        assertEquals(DeskKey.Quit, DeskKeys.fromChar('q'))
        assertEquals(DeskKey.Other, DeskKeys.fromChar('z'))
        assertEquals(DeskKey.Other, DeskKeys.fromChar(' '))
    }

    @Test
    fun theScreenSaysWhatIsAskedInPlainWordsAndShowsHostTextAsText() {
        val text = DeskRender.render(start, 60)
        assertTrue("Asked of you" in text && "Waiting for your approval" in text && "Working with you now" in text)
        assertTrue("> Claude Code wants to work as Reviewer" in text)
        assertTrue("If you allow it, it is handed only the steps" in text, "the selected item shows its words")
        assertFalse("Codex asked about a package." in text, "only the selected item is opened")
        assertTrue("declined after 600 seconds" in text)
        assertTrue(text.lines().all { it.length <= 80 }, "wrapped to the width")
        assertTrue(DeskRender.render(DeskState(), 60).contains("Nothing is waiting for you."))
        assertTrue(DeskRender.render(DeskState(), 60).contains("not attached"))
        val asking = DeskRender.render(start.copy(confirming = DeskAction.Answer("r1", true)), 60)
        // The question wraps at the screen width, so the sentence may be broken across lines; the words and their order are what matter.
        assertTrue("Press y to allow" in asking.replace(Regex("\\s+"), " "), asking)
    }

    @Test
    fun wrappingNeverLosesWordsOrReturnsNothing() {
        assertEquals(listOf(""), DeskRender.wrap("", 20))
        assertEquals(listOf("one two", "three"), DeskRender.wrap("one two three", 10))
        val long = DeskRender.wrap("x".repeat(45), 20)
        assertEquals("x".repeat(45), long.joinToString(""))
        assertTrue(long.all { it.length <= 20 })
        assertEquals(listOf("a", "b"), DeskRender.wrap("a\nb", 20))
    }

    /** A pretend engine that records the calls the desk makes and answers like the real routes do. */
    private class FakeEngine(private val first: String) : ControlTransport {
        val calls = mutableListOf<String>()
        var unreachable = false
        override fun send(method: String, path: String, body: String?): ControlReply {
            if (unreachable) throw ControlUnreachable("The Aive headless engine is not running. Start 'aive serve'.")
            calls += "$method $path ${body.orEmpty()}".trim()
            return when {
                path == "/desk/attach" -> ControlReply(200, """{"ok":true,"result":$first}""")
                path == "/desk/detach" -> ControlReply(200, """{"ok":true,"result":{"attached":false}}""")
                path.endsWith("/answer") -> ControlReply(200, """{"ok":true,"result":{"said":"Done. The note was queued."}}""")
                path.contains("/approvals/") -> ControlReply(409, """{"ok":false,"error":{"code":"conflict","message":"Attach the desk first"}}""")
                else -> ControlReply(404, """{"ok":false,"error":{"code":"not_found","message":"no"}}""")
            }
        }
    }

    private val one = """{"attached":true,"requests":[{"id":"r 1","kind":"k","title":"Codex wants to add a note","lines":["a note"]}],"sessions":[],"approvals":null,"recent":[]}"""

    @Test
    fun theLoopAttachesAnswersAfterAConfirmAndDetachesOnQuit() {
        val engine = FakeEngine(one)
        val keys = DeskLoop.queue()
        keys.addAll(listOf(DeskKey.Allow, DeskKey.Confirm, DeskKey.Quit))
        val out = StringBuilder()
        val code = DeskLoop(DeskClient(engine), keys, out, clear = "", pollMillis = 20).run()
        assertEquals(0, code)
        assertTrue(engine.calls.first().startsWith("POST /desk/attach"))
        val answer = engine.calls.single { it.contains("/answer") }
        assertEquals("""POST /desk/requests/r%201/answer {"yes":true}""", answer, "the id is encoded and the answer is the confirmed yes")
        assertEquals("POST /desk/detach", engine.calls.last())
        assertTrue("Done. The note was queued." in out.toString())
    }

    @Test
    fun nothingIsSentWithoutAConfirmingKey() {
        val engine = FakeEngine(one)
        val keys = DeskLoop.queue()
        keys.addAll(listOf(DeskKey.Allow, DeskKey.Other, DeskKey.Quit))
        DeskLoop(DeskClient(engine), keys, StringBuilder(), clear = "", pollMillis = 20).run()
        assertTrue(engine.calls.none { it.contains("/answer") })
    }

    @Test
    fun aRefusedAnswerIsShownNotThrownAndAMissingEngineEndsTheDesk() {
        val engine = FakeEngine("""{"attached":true,"requests":[],"sessions":[],"approvals":{"gates":[{"runId":"run-1","creatureId":"c1","reason":"x"}]},"recent":[]}""")
        val keys = DeskLoop.queue()
        keys.addAll(listOf(DeskKey.Allow, DeskKey.Confirm, DeskKey.Quit))
        val out = StringBuilder()
        assertEquals(0, DeskLoop(DeskClient(engine), keys, out, clear = "", pollMillis = 20).run())
        assertTrue("Attach the desk first" in out.toString())
        val gone = FakeEngine(one).also { it.unreachable = true }
        val out2 = StringBuilder()
        assertEquals(3, DeskLoop(DeskClient(gone), DeskLoop.queue(), out2, clear = "", pollMillis = 20).run())
        assertTrue("not running" in out2.toString())
    }

    @Test
    fun aKeyThatNeverComesJustLooksAtTheDeskAgain() {
        val engine = FakeEngine(one)
        val keys = DeskLoop.queue()
        val t = Thread { Thread.sleep(150); keys.add(DeskKey.Quit) }.also { it.start() }
        DeskLoop(DeskClient(engine), keys, StringBuilder(), clear = "", pollMillis = 20).run()
        t.join()
        assertTrue(engine.calls.count { it.startsWith("POST /desk/attach") } >= 3, "it kept looking: ${engine.calls}")
    }
}
