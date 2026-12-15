package ai.manina.agent

import ai.manina.agent.act.ActResult
import ai.manina.agent.act.Action
import ai.manina.agent.act.readAct
import ai.manina.agent.api.Ask
import ai.manina.agent.capture.Shot
import ai.manina.agent.preset.PresetRegistry
import ai.manina.agent.preset.PresetRenderer
import ai.manina.agent.run.Brain
import ai.manina.agent.run.ListVisitTracker
import ai.manina.agent.run.Phone
import ai.manina.agent.run.RunLoop
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListVisitTrackerTest {

    @Test fun parsesPresetGoalMetadataAccurately() {
        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "露营装备推荐",
                "comment_count" to "5",
                "comments" to "话术一\n话术二\n话术三",
                "pace" to "human_slow",
            ),
            zh = true,
        )
        val tracker = ListVisitTracker.forPresetGoal(rendered.goal)
        assertEquals("露营装备推荐", tracker.searchKeyword)
        assertEquals(5, tracker.targetCount)
        assertEquals(listOf("话术一", "话术二", "话术三"), tracker.commentPool)
        assertEquals(ListVisitTracker.Screen.SEARCHING, tracker.screen)
        assertEquals("话术一", tracker.nextComment())
    }

    @Test fun blocksReopeningLastCardFromRealDeviceTrajectoryAndUnlocksAfterSwipeUp() {
        val tracker = ListVisitTracker(
            targetCount = 5,
            commentPool = listOf("话术1", "话术2", "话术3"),
            searchKeyword = "露营装备推荐",
        )
        // Steps #1–#4: tap search icon, type keyword, tap search confirm button twice
        tracker.onAction(Action("tap", 928, 64), changed = true)
        tracker.onAction(Action("type", text = "露营装备推荐"), changed = true)
        tracker.onAction(Action("tap", 875, 64), changed = true)
        tracker.onAction(Action("tap", 875, 64), changed = true)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertEquals(0, tracker.completedCount)

        // Steps #5–#10: open left note (246, 737), browse, tap comment bar, type comment 1, send, tap '<' back
        tracker.onAction(Action("tap", 246, 737), changed = true)
        assertEquals(ListVisitTracker.Screen.DETAIL, tracker.screen)
        tracker.onAction(Action("swipe", direction = "up"), changed = true) // in-detail browse does NOT clear visitedSpots
        tracker.onAction(Action("tap", 246, 946), changed = true)
        tracker.onAction(Action("type", text = "话术1"), changed = true)
        tracker.onAction(Action("tap", 891, 661), changed = true)
        tracker.onAction(Action("tap", 56, 70), changed = true)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertEquals(1, tracker.completedCount)
        assertEquals("话术2", tracker.nextComment())

        // Step #13: trying to tap left card (246, 709) again is blocked!
        assertNotNull(tracker.guard(Action("tap", 246, 709)))
        // Right card (743, 698) is NOT blocked
        assertNull(tracker.guard(Action("tap", 743, 698)))

        // Steps #16–#23: open right note (743, 698), tap comment bar, focus, type, tap send twice, tap '<' back
        tracker.onAction(Action("tap", 743, 698), changed = true)
        tracker.onAction(Action("tap", 246, 948), changed = true)
        tracker.onAction(Action("tap", 502, 594), changed = true)
        tracker.onAction(Action("type", text = "话术2"), changed = true)
        tracker.onAction(Action("tap", 893, 659), changed = true)
        tracker.onAction(Action("tap", 893, 659), changed = true)
        tracker.onAction(Action("tap", 52, 70), changed = true)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertEquals(2, tracker.completedCount)
        assertEquals("话术3", tracker.nextComment())

        // Step #24 bug reproduction: trying to re-open the bottom-right card (742, 693) or (740, 698) is strictly blocked!
        val blockedReason = tracker.guard(Action("tap", 742, 693))
        assertNotNull(blockedReason)
        assertTrue(blockedReason!!.startsWith(ListVisitTracker.REVISIT_PREFIX))
        assertTrue(tracker.promptSection().contains("(246, 737), (743, 698)"))
        assertTrue(tracker.promptSection().contains("话术 #3：「话术3」"))

        // Gentle SWIPE_UP shifts visited cards up by 420: (246, 737)->(246, 317), (743, 698)->(743, 278).
        // Residual top half-cards stay locked, while new middle/lower cards at y>=480..720 are freely unlocked!
        tracker.onAction(Action("swipe", direction = "up"), changed = true)
        assertEquals(1, tracker.pageScrolls)
        assertEquals(
            listOf(ListVisitTracker.Spot(246, 317), ListVisitTracker.Spot(743, 278)),
            tracker.visitedOnPage,
        )
        assertNotNull(tracker.guard(Action("tap", 253, 192))) // residual top half-card is blocked!
        assertNull(tracker.guard(Action("tap", 253, 480)))
        assertNull(tracker.guard(Action("tap", 746, 480)))
        assertNull(tracker.guard(Action("tap", 246, 720)))
        assertNull(tracker.guard(Action("tap", 742, 695)))
    }

    @Test fun handlesSingleSendSheetDismissPromoCloseAndBlocksSecondCommentOnSameNote() {
        val tracker = ListVisitTracker(
            targetCount = 5,
            commentPool = listOf("话术1", "话术2", "话术3"),
            searchKeyword = "露营装备推荐",
        )
        tracker.onAction(Action("type", text = "露营装备推荐"), changed = true)
        tracker.onAction(Action("tap", 876, 69), changed = true)

        // Run a88f383e #05-#20 reproduction:
        // Open first note (246, 703) -> type draft -> only 1 send tap -> tap '<' (56, 70) only dismissed sheet ->
        // tap right-edge promo close 'x' (937, 726) -> reopen bottom comment bar (165, 946) on the SAME note!
        tracker.onAction(Action("tap", 246, 703), changed = true)
        tracker.onAction(Action("tap", 259, 946), changed = true)
        tracker.onAction(Action("type", text = "话术1"), changed = true)
        tracker.onAction(Action("tap", 893, 657), changed = true) // 1st tap only unfocused cursor
        tracker.onAction(Action("tap", 56, 70), changed = true) // dismissed sheet, still on note #1
        tracker.onAction(Action("tap", 937, 726), changed = true) // x=937 > 900: NOT treated as a new list card!
        assertEquals(1, tracker.visitedOnPage.size)

        tracker.onAction(Action("tap", 165, 946), changed = true) // self-heals back into note #1 detail & rolls back draft!
        assertEquals(ListVisitTracker.Screen.DETAIL, tracker.screen)
        assertEquals(0, tracker.completedCount)

        // Now actually type and double-tap Send (#17-#19)
        tracker.onAction(Action("type", text = "\b\b\b话术2"), changed = true)
        tracker.onAction(Action("tap", 893, 657), changed = true)
        tracker.onAction(Action("tap", 893, 657), changed = true)
        assertEquals(1, tracker.completedCount)
        assertEquals(listOf("话术2"), tracker.completedComments)

        // Step #20 bug reproduction: trying to tap bottom comment bar (260, 948) again on the SAME note is strictly blocked!
        val sameNoteBlock = tracker.guard(Action("tap", 260, 948))
        assertNotNull(sameNoteBlock)
        assertTrue(sameNoteBlock!!.startsWith(ListVisitTracker.SAME_NOTE_PREFIX))

        // Tapping '<' (50, 70) exits to list; SWIPE_UP shifts (246, 703)->(246, 283) and blocks top residual (253, 192)!
        tracker.onAction(Action("tap", 50, 70), changed = true)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        tracker.onAction(Action("swipe", direction = "up"), changed = true)
        assertNotNull(tracker.guard(Action("tap", 253, 192)))
        assertNull(tracker.guard(Action("tap", 746, 480)))
    }

    @Test fun dismissingHalfScreenCommentSheetDoesNotPrematurelyExitDetail() {
        val tracker = ListVisitTracker(targetCount = 3, commentPool = listOf("A", "B"))
        // Open card -> open comment sheet -> tap top-left backdrop (dismisses sheet only) -> type -> send -> tap '<'
        tracker.onAction(Action("tap", 742, 693), changed = true)
        tracker.onAction(Action("tap", 250, 943), changed = true)
        tracker.onAction(Action("tap", 52, 70), changed = true)
        assertEquals(ListVisitTracker.Screen.DETAIL, tracker.screen)

        tracker.onAction(Action("type", text = "A"), changed = false)
        tracker.onAction(Action("tap", 892, 660), changed = true)
        tracker.onAction(Action("tap", 52, 70), changed = true)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertEquals(1, tracker.completedCount)
    }

    private val thumbSize = Shot.THUMB_W * Shot.THUMB_H

    private inner class MovingPhone : Phone {
        val did = mutableListOf<String>()
        private var odd = false
        override suspend fun shot(): Shot {
            odd = !odd
            val level = if (odd) 50 else 190
            return Shot("img", 1000, 1000, 1000, 1000, 0, ByteArray(thumbSize) { level.toByte() }, ByteArray(0))
        }
        override suspend fun tap(s: Shot, x: Double, y: Double, what: String) { did += "tap ${x.toInt()},${y.toInt()}" }
        override suspend fun swipe(s: Shot, direction: String) { did += "swipe $direction" }
        override suspend fun back() { did += "back" }
        override suspend fun home() { did += "home" }
        override suspend fun type(text: String) { did += "type $text" }
        override suspend fun open(app: String) = true
        override fun isInstalled(app: String) = false
        override suspend fun reset() {}
    }

    private class ScriptedBrain(private val typed: List<String>, vararg acts: String) : Brain {
        private val typeQueue = typed.toMutableList()
        private val actQueue = acts.toMutableList()
        val goalsSeen = mutableListOf<String>()
        val historiesSeen = mutableListOf<String>()

        override suspend fun plan(goal: String, image: String, runId: String, ask: Ask): String =
            if (ask.kind == "type") typeQueue.removeAt(0) else "1. 依次评论并翻页"

        override suspend fun act(goal: String, image: String, plan: String, history: String, runId: String): ActResult {
            goalsSeen += goal
            historiesSeen += history
            return readAct(actQueue.removeAt(0))
        }
    }

    private fun tapJson(x: Int, y: Int) =
        """{"op":"TAP","op_prob":0.95,"step":"s","step_text":"tap","point":{"x":$x,"y":$y},"present_prob":0.95}"""
    private val typeJson = """{"op":"TYPE","op_prob":0.95,"step":"s","step_text":"type comment"}"""
    private val swipeUpJson = """{"op":"SWIPE_UP","op_prob":0.95,"step":"s","step_text":"scroll"}"""
    private val doneJson = """{"op":"DONE","op_prob":0.95,"step":"done","answer":"ok"}"""

    @Test fun runLoopAutoSwipesUpWhenModelStubbornlyRetapsVisitedLastCard() = runTest {
        val phone = MovingPhone()
        val tracker = ListVisitTracker(targetCount = 2, commentPool = listOf("好棒", "求链接"))
        val brain = ScriptedBrain(
            typed = listOf("好棒", "求链接"),
            // Visit card 1 at (743, 698), comment, return via '<' (52, 70)
            tapJson(743, 698),
            tapJson(246, 948),
            typeJson,
            tapJson(893, 659),
            tapJson(52, 70),
            // Back on list: model stubbornly tries to tap (742, 693) 3 times in a row -> RunLoop converts to SWIPE_UP!
            tapJson(742, 693),
            tapJson(742, 693),
            tapJson(740, 698),
            // After auto SWIPE_UP, tapping the new card at (742, 700) is allowed, comment #2, return, and stub tap -> auto DONE!
            tapJson(742, 700),
            tapJson(246, 948),
            typeJson,
            tapJson(893, 659),
            tapJson(52, 70),
            tapJson(250, 700),
            tapJson(250, 700),
            tapJson(250, 700),
        )
        val state = RunLoop(brain, phone, "xhs goal", startHome = false, listTracker = tracker).run()
        assertEquals("done", state.status)
        assertEquals(
            listOf(
                "tap 743,698",
                "tap 246,948",
                "type 好棒",
                "tap 893,659",
                "tap 52,70",
                "swipe up",
                "tap 742,700",
                "tap 246,948",
                "type 求链接",
                "tap 893,659",
                "tap 52,70",
            ),
            phone.did,
        )
        assertTrue(brain.goalsSeen.any { it.contains("当前列表屏禁点坐标（含已评及上滑残留旧卡片）：(743, 698)") })
    }
}
