package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatTreeTest {
    private fun step(id: String, name: String = id, parent: String? = null, status: ChatStatus = ChatStatus.Idle, millis: Long? = null, asking: Boolean = false, names: Set<String> = setOf(name)) =
        ChatStep(id, name, names, parent, status, millis, asking)

    private fun about(id: String, text: String, voice: LogVoice = LogVoice.Agent, speaker: String? = id) = LogLine(voice, speaker, text, target = LogTarget.Creature(id))

    private fun tree(lines: List<LogLine>, steps: List<ChatStep>) = buildChatTree(lines, steps, "Queen", ChatStatus.Working)

    private fun linesOf(node: ChatNode): List<LogLine> =
        node.entries.flatMap { e -> when (e) { is ChatEntry.One -> listOf(e.line); is ChatEntry.Group -> e.lines; is ChatEntry.Argument -> e.lines } } + node.children.flatMap(::linesOf)

    @Test fun linesGoUnderTheStepTheyAreAboutAndTheRestUnderTheQueen() {
        val lines = listOf(
            LogLine(LogVoice.Keeper, null, "Paint the wall"),
            about("a", "Measuring"),
            LogLine(LogVoice.Queen, "Queen", "Done so far: 0 of 2"),
            LogLine(LogVoice.App, null, "A source failed"),
            about("zzz", "From a run that is gone"),
        )
        val root = tree(lines, listOf(step("a"), step("b")))
        assertEquals(listOf("Paint the wall", "Done so far: 0 of 2", "A source failed", "From a run that is gone"), root.entries.map { (it as ChatEntry.One).line.text })
        assertEquals(listOf("Measuring"), root.find("a")!!.entries.map { (it as ChatEntry.One).line.text })
        assertTrue(root.find("b")!!.entries.isEmpty())
    }

    @Test fun nothingIsLostOrCountedTwice() {
        val lines = (1..9).map { about(if (it % 2 == 0) "a" else "b", "line $it") } + LogLine(LogVoice.Keeper, null, "hi")
        val root = tree(lines, listOf(step("a"), step("b", parent = "a")))
        assertEquals(lines.size, linesOf(root).size)
        assertEquals(lines.toSet(), linesOf(root).toSet())
    }

    @Test fun aSavedLineWithNoLinkFindsItsStepByTheSpeakersName() {
        val saved = LogLine(LogVoice.Agent, "painter", "Mixing greys")
        val root = tree(listOf(saved), listOf(step("t1", "Painter", names = setOf("Painter", "Mural step")), step("t2", "Scout")))
        assertEquals(listOf(saved), (root.find("t1")!!.entries.single() as ChatEntry.One).let { listOf(it.line) })
        // A name two steps share belongs to neither, so the line stays under the queen.
        val shared = tree(listOf(saved), listOf(step("t1", "Painter"), step("t2", "Painter")))
        assertEquals(1, shared.entries.size)
    }

    @Test fun stepsStandUnderTheStepTheyBuildOnAndALoopIsCut() {
        val root = tree(emptyList(), listOf(step("a"), step("b", parent = "a"), step("c", parent = "b"), step("x", parent = "y"), step("y", parent = "x"), step("z", parent = "missing")))
        assertEquals(listOf("a", "x", "y", "z"), root.children.map { it.id }.sorted().let { it })
        assertEquals("c", root.find("a")!!.children.single().children.single().id)
    }

    @Test fun threeOrMoreQuietLinesInARowFoldUnderOneCount() {
        val thoughts = (1..4).map { about("a", "hmm $it", LogVoice.Thought) }
        val lines = listOf(about("a", "Starting")) + thoughts + about("a", "Done") + listOf(about("a", "t1", LogVoice.Thought), about("a", "t2", LogVoice.Thought))
        val entries = tree(lines, listOf(step("a"))).find("a")!!.entries
        assertEquals(5, entries.size)
        assertEquals(4, (entries[1] as ChatEntry.Group).count)
        assertTrue(entries[3] is ChatEntry.One && entries[4] is ChatEntry.One)
    }

    private val dispute = LogArgument("r/dispute:1", "Dispute", listOf("A", "B"))

    private fun turn(speaker: String, text: String, under: String? = null, voice: LogVoice = LogVoice.Agent) =
        LogLine(voice, speaker, text, target = under?.let { LogTarget.Creature(it) }, argument = dispute)

    @Test fun anArgumentIsOneEntryWhereItBeganWithEveryTurnInOrder() {
        val first = turn("A", "It is red.\n\nLook again.")
        val queen = turn("Queen", "Both of you.", voice = LogVoice.Queen)
        val last = turn("B", "It is not.")
        val before = LogLine(LogVoice.Keeper, null, "Paint the wall")
        val after = LogLine(LogVoice.Queen, "Queen", "Settled")
        val root = tree(listOf(before, first, queen, after, last), listOf(step("a")))
        assertEquals(3, root.entries.size)
        assertEquals(listOf(first, queen, last), (root.entries[1] as ChatEntry.Argument).lines)
        assertEquals(listOf(after), listOf((root.entries[2] as ChatEntry.One).line))
        assertEquals(listOf(CHAT_QUEEN_ID), root.pathTo(last))
        assertEquals("Settled", root.summary, "a row says what was said outside its folds")
    }

    @Test fun anArgumentStandsUnderItsCreatureWhoeverSpeaks() {
        val lines = listOf(about("a", "Working"), turn("Antagonist", "Give it to me.", under = "a"), turn("Queen", "No.", under = "a", voice = LogVoice.Queen))
        val root = tree(lines, listOf(step("a")))
        assertTrue(root.entries.isEmpty())
        assertEquals(2, (root.find("a")!!.entries[1] as ChatEntry.Argument).count)
        assertEquals("Working", root.find("a")!!.summary)
    }

    @Test fun laterTurnsBreakNoFoldOfQuietLines() {
        val lines = listOf(about("a", "I disagree", voice = LogVoice.Agent).copy(argument = dispute)) +
            (1..2).map { about("a", "hmm $it", LogVoice.Thought) } + turn("B", "Why?", under = "a") + about("a", "hmm 3", LogVoice.Thought)
        val entries = tree(lines, listOf(step("a"))).find("a")!!.entries
        assertEquals(2, entries.size)
        assertEquals(3, (entries[1] as ChatEntry.Group).count)
    }

    @Test fun aFoldedParentStillShowsTheTimeOfEverythingUnderIt() {
        val root = tree(emptyList(), listOf(step("a", millis = 4_000), step("b", parent = "a", millis = 6_000), step("c")))
        assertEquals(10_000L, root.find("a")!!.millis)
        assertEquals(4_000L, root.find("a")!!.ownMillis)
        assertNull(root.find("c")!!.millis)
        assertEquals(10_000L, root.millis)
    }

    @Test fun theLatestWorkingStepIsActiveAndOpenTogetherWithWhatAsksAndTheWayToThem() {
        val lines = listOf(about("a", "first"), about("b", "second"), about("c", "third"))
        val steps = listOf(
            step("a", status = ChatStatus.Working), step("b", parent = "a", status = ChatStatus.Working), step("c", status = ChatStatus.Waiting, asking = true), step("d", parent = "c"),
        )
        val root = tree(lines, steps)
        assertEquals("b", chatActiveId(root))
        assertEquals(setOf(CHAT_QUEEN_ID, "a", "b", "c"), chatDefaultOpen(root))
    }

    @Test fun withNothingWorkingTheQueenIsActive() {
        val root = tree(emptyList(), listOf(step("a", status = ChatStatus.Done)))
        assertEquals(CHAT_QUEEN_ID, chatActiveId(root))
        assertEquals(setOf(CHAT_QUEEN_ID), chatDefaultOpen(root))
    }

    @Test fun rowsSummariseWhatWasLastSaidAndCutIt() {
        val long = "word ".repeat(40).trim()
        val root = tree(listOf(about("a", "short"), about("a", long)), listOf(step("a")))
        val summary = root.find("a")!!.summary!!
        assertTrue(summary.length <= 91 && summary.endsWith("…"))
    }

    @Test fun ancestorsAndPathsLeadFromTheQueenDown() {
        val line = about("c", "deep")
        val root = tree(listOf(line), listOf(step("a"), step("b", parent = "a"), step("c", parent = "b")))
        assertEquals(listOf(CHAT_QUEEN_ID, "a", "b"), chatAncestors(root, "c"))
        assertEquals(listOf(CHAT_QUEEN_ID, "a", "b", "c"), root.pathTo(line))
        assertTrue(chatAncestors(root, "nope").isEmpty())
        assertNotNull(root.find("c"))
    }

    @Test fun theNeedsYouFilterKeepsWhatAsksAndTheWayToItAndNothingElse() {
        val lines = listOf(about("a", "on a"), about("b", "on b"), about("c", "on c"), about("d", "on d"))
        val steps = listOf(step("a"), step("b", parent = "a"), step("c", parent = "b", asking = true), step("d", parent = "a"))
        val shown = chatFilter(tree(lines, steps)) { it.asking }
        assertEquals(listOf("a"), shown.children.map { it.id })
        assertEquals(listOf("b"), shown.find("a")!!.children.map { it.id })
        assertTrue(shown.find("a")!!.entries.isEmpty() && shown.find("b")!!.entries.isEmpty())
        assertEquals(listOf("on c"), shown.find("c")!!.entries.map { (it as ChatEntry.One).line.text })
        assertNull(shown.find("d"))
    }

    @Test fun theNodeCountEqualsWhatTheFilterKeeps() {
        val steps = listOf(step("a", asking = true), step("b", parent = "a"), step("c", parent = "b", asking = true), step("d"))
        val root = buildChatTree(emptyList(), steps, "Queen", ChatStatus.Working, queenAsking = true)
        val kept = chatNeedsYou(root)
        assertEquals(setOf(CHAT_QUEEN_ID, "a", "c"), kept.map { it.id }.toSet())
        fun count(n: ChatNode): Int = (if (n.asking) 1 else 0) + n.children.sumOf(::count)
        assertEquals(kept.size, count(chatFilter(root) { it.asking }))
    }

    @Test fun withNothingWaitingTheFilterLeavesOnlyTheRoot() {
        val shown = chatFilter(tree(listOf(about("a", "x")), listOf(step("a")))) { it.asking }
        assertTrue(shown.children.isEmpty() && shown.entries.isEmpty())
    }

    @Test fun blankLinesAreNotInTheTree() {
        assertTrue(tree(listOf(LogLine(LogVoice.App, null, " ")), emptyList()).entries.isEmpty())
    }

    @Test fun timesReadShort() {
        assertEquals("<1s", formatElapsed(400))
        assertEquals("42s", formatElapsed(42_900))
        assertEquals("3m 05s", formatElapsed(185_000))
        assertEquals("1h 02m", formatElapsed(3_720_000))
    }

    @Test fun aStepThatAsksReadsAsWaitingWhateverElseItIs() {
        assertEquals(ChatStatus.Waiting, chatStatusOf(com.hereliesaz.geministrator.domain.TaskRunStatus.Running, true))
        assertEquals(ChatStatus.Done, chatStatusOf(com.hereliesaz.geministrator.domain.TaskRunStatus.Completed, false))
        assertEquals(ChatStatus.Idle, chatStatusOf(null, false))
    }
}
