package ai.manina.agent

import ai.manina.agent.act.ActResult
import ai.manina.agent.act.Action
import ai.manina.agent.act.readAct
import ai.manina.agent.api.Ask
import ai.manina.agent.capture.Shot
import ai.manina.agent.data.KeyValues
import ai.manina.agent.ocr.Ocr
import ai.manina.agent.ocr.TextLine
import ai.manina.agent.preset.PresetRegistry
import ai.manina.agent.preset.PresetRenderer
import ai.manina.agent.run.Brain
import ai.manina.agent.run.LearnedCoordStore
import ai.manina.agent.run.ListVisitTracker
import ai.manina.agent.run.Phone
import ai.manina.agent.run.RunControl
import ai.manina.agent.run.RunLoop
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListVisitTrackerTest {

    private class MemoryKV : KeyValues {
        private val booleans = mutableMapOf<String, Boolean>()
        private val strings = mutableMapOf<String, String?>()

        override fun bool(key: String, default: Boolean): Boolean = booleans[key] ?: default
        override fun putBool(key: String, value: Boolean) { booleans[key] = value }
        override fun string(key: String): String? = strings[key]
        override fun putString(key: String, value: String?) {
            if (value == null) strings.remove(key) else strings[key] = value
        }
    }

    private fun line(text: String, x: Int, y: Int, w: Int = 200, h: Int = 30) =
        TextLine(text, x, y, x + w, y + h)

    /** Drives a tracker through LIST -> DETAIL -> open comment box -> TYPE main comment -> Send (reply flow starts). */
    private fun markMainCommentSent(tracker: ListVisitTracker, comment: String = "主评论") {
        tracker.onAction(Action("tap", 500, 700), changed = true)
        tracker.onAction(Action("tap", 200, 946), changed = true)
        tracker.onAction(Action("type", text = comment), changed = true)
        tracker.onAction(Action("tap", 889, 520), changed = true, majorChange = true, stepText = "点击红色发送按钮")
    }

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
        assertFalse(tracker.hasFilterTask)
        assertFalse(tracker.requiresAlbumEmoji)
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
        tracker.onAction(Action("swipe", direction = "up"), changed = true)
        tracker.onAction(Action("tap", 246, 946), changed = true)
        tracker.onAction(Action("type", text = "话术1"), changed = true)
        tracker.onAction(Action("tap", 891, 661), changed = true)
        tracker.onAction(Action("tap", 56, 70), changed = true)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertEquals(1, tracker.completedCount)
        assertEquals("话术2", tracker.nextComment())

        // Step #13: trying to tap left card (246, 709) again is blocked!
        assertNotNull(tracker.guard(Action("tap", 246, 709)))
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

        val blockedReason = tracker.guard(Action("tap", 742, 693))
        assertNotNull(blockedReason)
        assertTrue(blockedReason!!.startsWith(ListVisitTracker.REVISIT_PREFIX))
        assertTrue(tracker.promptSection().contains("(246, 737), (743, 698)"))
        assertTrue(tracker.promptSection().contains("话术 #3：「话术3」"))

        tracker.onAction(Action("swipe", direction = "up"), changed = true)
        assertEquals(1, tracker.pageScrolls)
        assertEquals(
            listOf(ListVisitTracker.Spot(246, 317), ListVisitTracker.Spot(743, 278)),
            tracker.visitedOnPage,
        )
        assertNotNull(tracker.guard(Action("tap", 253, 192)))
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

        tracker.onAction(Action("tap", 246, 703), changed = true)
        tracker.onAction(Action("tap", 259, 946), changed = true)
        tracker.onAction(Action("type", text = "话术1"), changed = true)
        tracker.onAction(Action("tap", 893, 657), changed = true)
        tracker.onAction(Action("tap", 56, 70), changed = true)
        tracker.onAction(Action("tap", 937, 726), changed = true)
        assertEquals(1, tracker.visitedOnPage.size)

        tracker.onAction(Action("tap", 165, 946), changed = true)
        assertEquals(ListVisitTracker.Screen.DETAIL, tracker.screen)
        assertEquals(0, tracker.completedCount)

        tracker.onAction(Action("type", text = "\b\b\b话术2"), changed = true)
        tracker.onAction(Action("tap", 893, 657), changed = true)
        tracker.onAction(Action("tap", 893, 657), changed = true)
        assertEquals(1, tracker.completedCount)
        assertEquals(listOf("话术2"), tracker.completedComments)

        val sameNoteBlock = tracker.guard(Action("tap", 260, 948))
        assertNotNull(sameNoteBlock)
        assertTrue(sameNoteBlock!!.startsWith(ListVisitTracker.SAME_NOTE_PREFIX))

        tracker.onAction(Action("tap", 50, 70), changed = true)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        tracker.onAction(Action("swipe", direction = "up"), changed = true)
        assertNotNull(tracker.guard(Action("tap", 253, 192)))
        assertNull(tracker.guard(Action("tap", 746, 480)))
    }

    @Test fun dismissingHalfScreenCommentSheetDoesNotPrematurelyExitDetail() {
        val tracker = ListVisitTracker(targetCount = 3, commentPool = listOf("A", "B"))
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

    private inner class MovingPhone(
        private val frameW: Int = 1000,
        private val frameH: Int = 1000,
        private val unchangedTapPredicate: (Int, Int) -> Boolean = { _, _ -> false },
    ) : Phone {
        val did = mutableListOf<String>()
        private var odd = false
        private var freezeNextShot = false

        override suspend fun shot(): Shot {
            if (!freezeNextShot) odd = !odd else freezeNextShot = false
            val level = if (odd) 50 else 190
            return Shot("img", 1000, 1000, frameW, frameH, 0, ByteArray(thumbSize) { level.toByte() }, ByteArray(0))
        }

        override suspend fun tap(s: Shot, x: Double, y: Double, what: String) {
            did += "tap ${x.toInt()},${y.toInt()}"
            if (unchangedTapPredicate(x.toInt(), y.toInt())) freezeNextShot = true
        }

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
        var actCalls = 0
        val goalsSeen = mutableListOf<String>()
        val historiesSeen = mutableListOf<String>()
        val plansSeen = mutableListOf<String>()

        override suspend fun plan(goal: String, image: String, runId: String, ask: Ask): String =
            if (ask.kind == "type") typeQueue.removeAt(0) else "1. 依次评论并翻页"

        override suspend fun act(goal: String, image: String, plan: String, history: String, runId: String): ActResult {
            actCalls++
            goalsSeen += goal
            historiesSeen += history
            plansSeen += plan
            return readAct(actQueue.removeAt(0))
        }
    }

    private fun tapJson(x: Int, y: Int, stepText: String = "tap") =
        """{"op":"TAP","op_prob":0.95,"step":"s","step_text":"$stepText","point":{"x":$x,"y":$y},"present_prob":0.95}"""

    private val typeJson = """{"op":"TYPE","op_prob":0.95,"step":"s","step_text":"type comment"}"""
    private val lowConfidenceJson =
        """{"op":"TAP","op_prob":0.47,"step":"s","step_text":"未在当前屏幕找到目标“相册右下角的完成按钮”（op_prob=0.47 < 0.75）","point":{"x":948,"y":788},"present_prob":0.9}"""
    private val doneJson = """{"op":"DONE","op_prob":0.95,"step":"done","answer":"ok"}"""

    @Test fun runLoopAutoSwipesUpWhenModelStubbornlyRetapsVisitedLastCard() = runTest {
        val phone = MovingPhone()
        val tracker = ListVisitTracker(targetCount = 2, commentPool = listOf("好棒", "求链接"))
        val brain = ScriptedBrain(
            typed = listOf("好棒", "求链接"),
            tapJson(743, 698),
            tapJson(246, 948),
            typeJson,
            tapJson(893, 659),
            tapJson(52, 70),
            tapJson(742, 693),
            tapJson(742, 693),
            tapJson(740, 698),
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

    @Test fun supportsAiCommentPromptFilterSkipAndAlbumSelectionCrossDevice() {
        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "母婴好物",
                "comment_count" to "3",
                "comment_mode" to "ai",
                "ai_prompt" to "结合正文夸赞细节，20字内",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
                "pace" to "human_slow",
            ),
            zh = true,
        )
        val tracker = ListVisitTracker.forPresetGoal(rendered.goal)
        assertEquals("结合正文夸赞细节，20字内", tracker.aiCommentPrompt)
        assertEquals(0, tracker.commentPool.size)

        tracker.onAction(Action("type", text = "母婴好物"), changed = true)
        tracker.onAction(Action("tap", 875, 65), changed = true)
        assertTrue(tracker.promptSection().contains("AI实时生成"))
        assertTrue(tracker.promptSection().contains("结合正文夸赞细节，20字内"))

        // Filter mismatch skip: open card (246, 703), exit via '<' without typing -> completedCount stays 0, spot stays locked
        tracker.onAction(Action("tap", 246, 703), changed = true)
        tracker.onAction(Action("tap", 75, 95), changed = true, stepText = "左上角 < 返回")
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertEquals(0, tracker.completedCount)
        assertNotNull(tracker.guard(Action("tap", 246, 703)))

        // Next card on a different device layout (album icon 240,790; send 850,720; done 840,915)
        tracker.onAction(Action("tap", 745, 700), changed = true)
        tracker.onAction(Action("tap", 260, 930), changed = true, stepText = "点底部 说点什么")
        tracker.onAction(Action("type", text = "真实用呀，请问材质安全吗？"), changed = true)
        tracker.onAction(Action("tap", 850, 720), changed = true, stepText = "点击红色 发送")
        assertNull(tracker.guard(Action("tap", 840, 915), stepText = "点击 完成(1)"))
        assertNotNull(tracker.guard(Action("tap", 260, 930), stepText = "点击底部 说点什么"))
    }

    @Test fun coldStartCrossDeviceEmitsZeroHardcodedTapsAndTracksFilterSemantically() {
        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "成都露营",
                "comment_count" to "5",
                "xhs_sort" to "最多点赞",
                "xhs_note_type" to "图文",
                "xhs_publish_time" to "一周内",
                "xhs_scope" to "未看过",
                "xhs_distance" to "同城",
                "comments" to "话术1;话术2",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )
        val tracker = ListVisitTracker.forPresetGoal(rendered.goal)
        tracker.bindScreen(1200, 2600)

        // Search -> LIST with different device coordinates (130, 148) for "全部 ≡"
        tracker.onAction(Action("type", text = "成都露营"), changed = true)
        tracker.onAction(Action("tap", 890, 90), changed = true, majorChange = true)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)

        // Cold start: never emits any hardcoded Tap for filter toggle!
        assertNull(tracker.takeScripted())

        // Swiping or opening a card before filters are applied is still blocked
        assertTrue(tracker.guard(Action("swipe", direction = "up"))!!.startsWith(ListVisitTracker.FILTER_OPEN_PREFIX))
        assertTrue(tracker.guard(Action("tap", 246, 703))!!.startsWith(ListVisitTracker.FILTER_OPEN_PREFIX))

        // First tap on "全部 ≡" dismisses focus (!majorChange) -> in-run retry uses SAME model coordinate (130, 148)
        tracker.onAction(Action("tap", 130, 148), changed = true, majorChange = false, stepText = "点 全部 ≡")
        assertEquals(ListVisitTracker.Scripted.Tap(130, 148, "全部 ≡ 展开筛选面板", slot = null), tracker.takeScripted())
        tracker.onAction(Action("tap", 130, 148), changed = true, majorChange = true, stepText = "点 全部 ≡")
        assertEquals(ListVisitTracker.Screen.FILTERING, tracker.screen)

        // Cold start: filter chips also wait for vision model (no hardcoded coords)
        assertNull(tracker.takeScripted())

        // Model selects custom-resolution filter chips semantically
        tracker.onAction(Action("tap", 600, 260), changed = true, stepText = "点 最多点赞")
        tracker.onAction(Action("tap", 600, 410), changed = true, stepText = "点 图文")
        tracker.onAction(Action("tap", 600, 500), changed = true, stepText = "点 一周内")
        // Early collapse blocked before remaining chips are selected
        assertTrue(tracker.guard(Action("tap", 790, 620), stepText = "点 ^ 收起")!!.startsWith(ListVisitTracker.FILTER_CHIPS_PREFIX))
        tracker.onAction(Action("tap", 600, 580), changed = true, stepText = "点 未看过")
        tracker.onAction(Action("tap", 400, 660), changed = true, stepText = "点 同城")
        assertTrue(tracker.pendingFilterChips.isEmpty())
        assertNull(tracker.guard(Action("tap", 790, 620), stepText = "点 ^ 收起"))
        tracker.onAction(Action("tap", 790, 620), changed = true, majorChange = true, stepText = "点 ^ 收起")
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertTrue(tracker.promptSection().contains("筛选条件已全部设置并收起完成"))

        // Inside detail: fixed comment text still scripts TYPE without coordinates, while album/send/back wait for vision model
        tracker.onAction(Action("tap", 280, 710), changed = true, majorChange = true)
        assertNull(tracker.takeScripted())
        tracker.onAction(Action("tap", 260, 930), changed = true, majorChange = true, stepText = "点 说点什么")
        assertEquals(ListVisitTracker.Scripted.Type("话术1"), tracker.takeScripted())
        tracker.onAction(Action("type", text = "话术1"), changed = true)
        assertNull(tracker.takeScripted()) // album icon has no learned coordinate yet!
    }

    @Test fun promptGuardAndInsistContainZeroHardcodedDeviceCoordinates() {
        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "母婴品牌",
                "comment_count" to "3",
                "xhs_sort" to "最新",
                "comments" to "话术1;话术2",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )
        val tracker = ListVisitTracker.forPresetGoal(rendered.goal)
        val forbidden = listOf("194, 660", "875, 946", "890, 588", "892, 660", "891, 661", "746, 704", "750, 702", "103, 128", "52, 70")

        tracker.onAction(Action("type", text = "母婴品牌"), changed = true)
        tracker.onAction(Action("tap", 880, 70), changed = true, majorChange = true)
        val texts = mutableListOf(tracker.promptSection())
        val openBlock = tracker.guard(Action("swipe", direction = "up"))!!
        texts += openBlock
        texts += tracker.insist(openBlock)

        tracker.onAction(Action("tap", 130, 148), changed = true, majorChange = true, stepText = "点 全部 ≡")
        texts += tracker.promptSection()
        val earlyClose = tracker.guard(Action("tap", 790, 620), stepText = "点 ^ 收起")!!
        texts += earlyClose
        texts += tracker.insist(earlyClose)

        tracker.onAction(Action("tap", 400, 260), changed = true, stepText = "点 最新")
        texts += tracker.promptSection()
        val swipeFilter = tracker.guard(Action("swipe", direction = "up"))!!
        texts += swipeFilter
        texts += tracker.insist(swipeFilter)

        tracker.onAction(Action("tap", 790, 620), changed = true, majorChange = true, stepText = "点 ^ 收起")
        tracker.onAction(Action("tap", 280, 710), changed = true, majorChange = true)
        tracker.onAction(Action("tap", 260, 930), changed = true, majorChange = true, stepText = "点 说点什么")
        tracker.onAction(Action("type", text = "话术1"), changed = true)
        texts += tracker.promptSection()
        val dupType = tracker.guard(Action("type", text = "重复"))!!
        texts += dupType
        texts += tracker.insist(dupType)
        val sendBeforeAlbum = tracker.guard(Action("tap", 850, 720), stepText = "点 发送")!!
        texts += sendBeforeAlbum
        texts += tracker.insist(sendBeforeAlbum)

        val joined = texts.joinToString("\n")
        for (coord in forbidden) {
            assertFalse("Unexpected hardcoded coordinate '$coord' in prompt/guard/insist", joined.contains(coord))
        }
    }

    @Test fun learnsCrossDeviceCoordinatesAfterThreeCompletedRunsThenAcceleratesFourthRun() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_A")
        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "露营",
                "comment_count" to "1",
                "xhs_sort" to "最新",
                "comments" to "好棒",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )

        // Custom coordinates completely different from Redmi defaults on a 1200x2600 phone:
        // filter toggle (130, 148), chip 最新 (410, 275), collapse (790, 620),
        // album icon (240, 790), image #2 (520, 310), done (840, 915), send (850, 720), back (75, 95)
        repeat(3) { runIdx ->
            val phone = MovingPhone(frameW = 1200, frameH = 2600)
            val brain = ScriptedBrain(
                typed = listOf("露营"),
                typeJson,                                               // search keyword via model
                tapJson(890, 90, "点击 搜索"),                          // confirm search
                tapJson(130, 148, "点击 全部 ≡"),                       // open filter panel
                tapJson(410, 275, "选择 最新"),                         // select chip
                tapJson(790, 620, "点击 ^ 收起"),                       // collapse panel
                tapJson(280, 710, "打开笔记"),                          // open note card
                tapJson(260, 930, "点击底部 说点什么"),                 // open comment sheet -> TYPE 好棒 is scripted!
                tapJson(240, 790, "点击 相册图标"),                     // album icon
                tapJson(520, 310, "勾选第2张图片"),                     // album checkbox
                tapJson(840, 915, "点击 完成(1)"),                      // album done
                tapJson(850, 720, "点击红色 发送"),                     // send attached
                tapJson(75, 95, "点击左上角 < 返回"),                   // back -> DONE is scripted!
            )
            // Start from search directly via tracker seeded for full loop
            val state = RunLoop(
                brain,
                phone,
                rendered.goal,
                startHome = false,
                coordStore = coordStore,
                coordIntentKey = "xhs_search_comment",
                listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
            ).run()
            assertEquals("Run #$runIdx should finish", "done", state.status)
            assertEquals("Run #$runIdx still asks model for all 12 visual steps", 12, brain.actCalls)
            if (runIdx < 2) {
                assertNull(coordStore.trusted(coordStore.scopeKey("xhs_search_comment", 1200, 2600), LearnedCoordStore.Slots.SEND_ATTACHED))
            }
        }

        // Run #4: model is ONLY asked for search, opening the note, and opening the comment bar (4 model calls)!
        // Filters, collapse, TYPE, album icon, checkbox #2, 完成, 发送, < back and DONE are ALL scripted!
        val phone4 = MovingPhone(frameW = 1200, frameH = 2600)
        val brain4 = ScriptedBrain(
            typed = listOf("露营"),
            typeJson,                               // search keyword
            tapJson(890, 90, "点击 搜索"),          // confirm search
            tapJson(280, 710, "打开笔记"),          // open note card after scripted filters
            tapJson(260, 930, "点击底部 说点什么"), // open comment sheet -> entire comment flow + back + DONE scripted!
        )
        val state4 = RunLoop(
            brain4,
            phone4,
            rendered.goal,
            startHome = false,
            coordStore = coordStore,
            coordIntentKey = "xhs_search_comment",
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
        ).run()
        assertEquals("done", state4.status)
        assertEquals(4, brain4.actCalls)
        assertEquals(
            listOf(
                "type 露营",
                "tap 890,90",
                "tap 130,148",
                "tap 410,275",
                "tap 790,620",
                "tap 280,710",
                "tap 260,930",
                "type 好棒",
                "tap 240,790",
                "tap 520,310",
                "tap 840,915",
                "tap 850,720",
                "tap 75,95",
            ),
            phone4.did,
        )
    }

    @Test fun runLoopRecoversFromStaleListTypeWithMinimalPlanAfterScriptedNote() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_D")
        val scope = coordStore.scopeKey("xhs_search_comment", 1200, 2600)
        val learned = mapOf(
            LearnedCoordStore.Slots.ALBUM_ICON to ListVisitTracker.Spot(240, 790),
            LearnedCoordStore.Slots.albumCheckbox(2) to ListVisitTracker.Spot(520, 310),
            LearnedCoordStore.Slots.ALBUM_DONE to ListVisitTracker.Spot(840, 915),
            LearnedCoordStore.Slots.SEND_ATTACHED to ListVisitTracker.Spot(850, 720),
            LearnedCoordStore.Slots.DETAIL_BACK to ListVisitTracker.Spot(75, 95),
        )
        repeat(3) { learned.forEach { (slot, spot) -> coordStore.commitRun(scope, mapOf(slot to listOf(spot))) } }

        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "露营",
                "comment_count" to "2",
                "comments" to "好棒",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )
        val phone = MovingPhone(frameW = 1200, frameH = 2600)
        val brain = ScriptedBrain(
            typed = listOf("露营"),
            typeJson,                               // search keyword via the model
            tapJson(890, 90, "点击 搜索"),           // confirm search
            tapJson(280, 710, "打开第 1 篇笔记"),    // open card 1
            tapJson(260, 930, "点击底部 说点什么"),  // open comment sheet -> note 1 runs scripted
            typeJson,                               // stale plan line echoed on the list
            typeJson,                               // re-ask 1
            typeJson,                               // re-ask 2
            tapJson(700, 500, "打开下一篇笔记"),     // recovery one-line plan -> next card
            tapJson(246, 948, "点击 说点什么"),      // note 2 comment sheet -> scripted, target reached
        )
        val state = RunLoop(
            brain,
            phone,
            rendered.goal,
            startHome = false,
            coordStore = coordStore,
            coordIntentKey = "xhs_search_comment",
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
        ).run()
        assertEquals("done", state.status)
        assertTrue(brain.historiesSeen.contains(""))
        assertTrue(phone.did.contains("tap 700,500"))
        assertTrue(phone.did.contains("tap 246,948"))
        assertEquals(2, state.steps.count { it.action == "type" && it.value == "好棒" })
    }

    @Test fun runLoopFallsBackToOtherColumnWhenModelKeepsPickingVisitedCard() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_E")
        val scope = coordStore.scopeKey("xhs_search_comment", 1200, 2600)
        val learned = mapOf(
            LearnedCoordStore.Slots.ALBUM_ICON to ListVisitTracker.Spot(240, 790),
            LearnedCoordStore.Slots.albumCheckbox(2) to ListVisitTracker.Spot(520, 310),
            LearnedCoordStore.Slots.ALBUM_DONE to ListVisitTracker.Spot(840, 915),
            LearnedCoordStore.Slots.SEND_ATTACHED to ListVisitTracker.Spot(850, 720),
            LearnedCoordStore.Slots.DETAIL_BACK to ListVisitTracker.Spot(75, 95),
        )
        repeat(3) { learned.forEach { (slot, spot) -> coordStore.commitRun(scope, mapOf(slot to listOf(spot))) } }

        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "露营",
                "comment_count" to "2",
                "comments" to "好棒",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )
        val phone = MovingPhone(frameW = 1200, frameH = 2600)
        val visitedCard = tapJson(250, 762, "打开第 1 篇笔记")
        val brain = ScriptedBrain(
            typed = listOf("露营"),
            typeJson,                               // search keyword
            tapJson(890, 90, "点击 搜索"),
            visitedCard,                            // open card 1
            tapJson(260, 930, "点击底部 说点什么"),  // comment sheet -> note 1 runs scripted
            typeJson,                               // stale comment line on the list
            typeJson,                               // re-ask 1
            typeJson,                               // re-ask 2
            visitedCard,                            // recovery attempt 1: visited card
            visitedCard,                            // recovery attempt 2: visited card
            visitedCard,                            // recovery attempt 3: visited card
            tapJson(260, 930, "点击底部 说点什么"),  // mirror tap opened card 2 -> comment sheet -> scripted, done
        )
        val state = RunLoop(
            brain,
            phone,
            rendered.goal,
            startHome = false,
            coordStore = coordStore,
            coordIntentKey = "xhs_search_comment",
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
        ).run()
        assertEquals("done", state.status)
        // mirrored column of (250, 762) on the same row
        assertTrue(phone.did.contains("tap 750,762"))
        assertEquals(2, state.steps.count { it.action == "type" && it.value == "好棒" })
    }

    @Test fun blocksTypeOnNoteDetailUntilCommentSheetIsOpen() {
        val tracker = ListVisitTracker(targetCount = 2, commentPool = listOf("好棒", "求链接"))
        tracker.onAction(Action("tap", 500, 700), changed = true)
        assertEquals(ListVisitTracker.Screen.DETAIL, tracker.screen)
        val blocked = tracker.guard(Action("type", text = "好棒"))
        assertNotNull(blocked)
        assertTrue(blocked!!.startsWith(ListVisitTracker.NEED_OPEN_COMMENT_PREFIX))
        assertTrue(tracker.insist(blocked).startsWith(ListVisitTracker.NEED_OPEN_COMMENT_PREFIX))
        assertFalse(tracker.isCommentSheetOpen)
        // Tapping the bottom comment bar opens the sheet; only then does TYPE pass the guard.
        tracker.onAction(Action("tap", 250, 946), changed = true, majorChange = true, stepText = "点 说点什么")
        assertTrue(tracker.isCommentSheetOpen)
        assertNull(tracker.guard(Action("type", text = "好棒")))
        tracker.onAction(Action("type", text = "好棒"), changed = true)
        assertEquals(1, tracker.completedCount)
    }

    @Test fun runLoopOpensCommentBarViaOcrWhenModelEchoesTypeOnFreshDetail() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_F")
        val scope = coordStore.scopeKey("xhs_search_comment", 1200, 2600)
        val learned = mapOf(
            LearnedCoordStore.Slots.ALBUM_ICON to ListVisitTracker.Spot(240, 790),
            LearnedCoordStore.Slots.albumCheckbox(2) to ListVisitTracker.Spot(520, 310),
            LearnedCoordStore.Slots.ALBUM_DONE to ListVisitTracker.Spot(840, 915),
            LearnedCoordStore.Slots.SEND_ATTACHED to ListVisitTracker.Spot(850, 720),
            LearnedCoordStore.Slots.DETAIL_BACK to ListVisitTracker.Spot(75, 95),
        )
        repeat(3) { learned.forEach { (slot, spot) -> coordStore.commitRun(scope, mapOf(slot to listOf(spot))) } }

        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "露营",
                "comment_count" to "2",
                "comments" to "好棒",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )
        val phone = MovingPhone(frameW = 1200, frameH = 2600)
        val ocr = object : Ocr {
            override suspend fun read(s: Shot): List<TextLine> =
                // Only the fresh detail page after the recovery tap shows the bottom comment bar.
                if (phone.did.lastOrNull() == "tap 700,500") {
                    listOf(TextLine("说点什么...", 180, 2380, 620, 2440))
                } else {
                    emptyList()
                }
        }
        val brain = ScriptedBrain(
            typed = listOf("露营"),
            typeJson,                               // search keyword via the model
            tapJson(890, 90, "点击 搜索"),           // confirm search
            tapJson(280, 710, "打开第 1 篇笔记"),    // open card 1
            tapJson(260, 930, "点击底部 说点什么"),  // comment sheet -> note 1 runs scripted
            typeJson,                               // stale plan line echoed on the list
            typeJson,                               // re-ask 1
            typeJson,                               // re-ask 2
            tapJson(700, 500, "打开下一篇笔记"),     // recovery one-line plan -> next card
            typeJson,                               // fresh detail: model echoes TYPE before opening the sheet
            typeJson,                               // guard re-ask 1
            typeJson,                               // guard re-ask 2
        )
        val state = RunLoop(
            brain,
            phone,
            rendered.goal,
            startHome = false,
            ocr = ocr,
            coordStore = coordStore,
            coordIntentKey = "xhs_search_comment",
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
        ).run()
        assertEquals("done", state.status)
        assertEquals(2, state.steps.count { it.action == "type" && it.value == "好棒" })
        // OCR-located bottom comment bar: label spot raised to the tab-bar line (400, 2320) in the 1200x2600 frame.
        assertTrue(phone.did.contains("tap 400,2320"))
        // Album flow only ran once per note (no blind album taps while the comment sheet was still closed).
        assertEquals(2, phone.did.count { it == "tap 240,790" })
    }

    @Test fun runLoopOpensCommentBarViaOcrWhenModelEchoesStaleAlbumTapOnFreshDetail() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_J")
        val scope = coordStore.scopeKey("xhs_search_comment", 1200, 2600)
        val learned = mapOf(
            LearnedCoordStore.Slots.ALBUM_ICON to ListVisitTracker.Spot(240, 790),
            LearnedCoordStore.Slots.albumCheckbox(2) to ListVisitTracker.Spot(520, 310),
            LearnedCoordStore.Slots.ALBUM_DONE to ListVisitTracker.Spot(840, 915),
            LearnedCoordStore.Slots.SEND_ATTACHED to ListVisitTracker.Spot(850, 720),
            LearnedCoordStore.Slots.DETAIL_BACK to ListVisitTracker.Spot(75, 95),
        )
        repeat(3) { learned.forEach { (slot, spot) -> coordStore.commitRun(scope, mapOf(slot to listOf(spot))) } }

        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "露营",
                "comment_count" to "2",
                "comments" to "好棒",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )
        val phone = MovingPhone(frameW = 1200, frameH = 2600)
        val ocr = object : Ocr {
            override suspend fun read(s: Shot): List<TextLine> =
                if (phone.did.lastOrNull() == "tap 700,500") {
                    listOf(TextLine("说点什么...", 180, 2380, 620, 2440))
                } else {
                    emptyList()
                }
        }
        val staleAlbumDone = tapJson(948, 788, "点击相册右下角的完成按钮")
        val brain = ScriptedBrain(
            typed = listOf("露营"),
            typeJson,                               // search keyword via the model
            tapJson(890, 90, "点击 搜索"),           // confirm search
            tapJson(280, 710, "打开第 1 篇笔记"),    // open card 1
            tapJson(260, 930, "点击底部 说点什么"),  // comment sheet -> note 1 runs scripted
            typeJson,                               // stale plan line echoed on the list
            typeJson,                               // re-ask 1
            typeJson,                               // re-ask 2
            tapJson(700, 500, "打开下一篇笔记"),     // recovery one-line plan -> next card
            staleAlbumDone,                         // fresh detail: model echoes old album-done tap
            staleAlbumDone,                         // guard re-ask 1
            staleAlbumDone,                         // guard re-ask 2
        )
        val state = RunLoop(
            brain,
            phone,
            rendered.goal,
            startHome = false,
            ocr = ocr,
            coordStore = coordStore,
            coordIntentKey = "xhs_search_comment",
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
        ).run()
        assertEquals("done", state.status)
        assertEquals(2, state.steps.count { it.action == "type" && it.value == "好棒" })
        assertFalse("stale album tap must not reach the phone", phone.did.contains("tap 948,788"))
        assertTrue(phone.did.contains("tap 400,2320"))
    }

    @Test fun runLoopRecoversFromLowConfidenceStaleCommentWaitOnListAndFreshDetail() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_K")
        val scope = coordStore.scopeKey("xhs_search_comment", 1200, 2600)
        val learned = mapOf(
            LearnedCoordStore.Slots.ALBUM_ICON to ListVisitTracker.Spot(240, 790),
            LearnedCoordStore.Slots.albumCheckbox(2) to ListVisitTracker.Spot(520, 310),
            LearnedCoordStore.Slots.ALBUM_DONE to ListVisitTracker.Spot(840, 915),
            LearnedCoordStore.Slots.SEND_ATTACHED to ListVisitTracker.Spot(850, 720),
            LearnedCoordStore.Slots.DETAIL_BACK to ListVisitTracker.Spot(75, 95),
        )
        repeat(3) { learned.forEach { (slot, spot) -> coordStore.commitRun(scope, mapOf(slot to listOf(spot))) } }

        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "露营",
                "comment_count" to "2",
                "comments" to "好棒",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )
        val phone = MovingPhone(frameW = 1200, frameH = 2600)
        val ocr = object : Ocr {
            override suspend fun read(s: Shot): List<TextLine> =
                if (phone.did.lastOrNull() == "tap 700,500") {
                    listOf(TextLine("说点什么...", 180, 2380, 620, 2440))
                } else {
                    emptyList()
                }
        }
        val brain = ScriptedBrain(
            typed = listOf("露营"),
            typeJson,                               // search keyword via the model
            tapJson(890, 90, "点击 搜索"),           // confirm search
            tapJson(280, 710, "打开第 1 篇笔记"),    // open card 1
            tapJson(260, 930, "点击底部 说点什么"),  // comment sheet -> note 1 runs scripted
            lowConfidenceJson,                      // stale comment step, low confidence wait on the list
            tapJson(700, 500, "打开下一篇笔记"),     // recovery one-line plan -> next card
            lowConfidenceJson,                      // stale comment step, low confidence wait on fresh detail
        )
        val state = RunLoop(
            brain,
            phone,
            rendered.goal,
            startHome = false,
            ocr = ocr,
            coordStore = coordStore,
            coordIntentKey = "xhs_search_comment",
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
        ).run()
        assertEquals("done", state.status)
        assertEquals(2, state.steps.count { it.action == "type" && it.value == "好棒" })
        assertTrue(phone.did.contains("tap 700,500"))
        assertTrue(phone.did.contains("tap 400,2320"))
        assertFalse("stale low-confidence tap must not reach the phone", phone.did.contains("tap 948,788"))
    }

    @Test fun aiSummaryPageDetectionIgnoresSearchListWithInlineAiCard() {
        assertTrue(
            RunLoop.looksLikeAiSummaryPage(
                listOf("问一问", "露营装备推荐", "ai总结7130人真实经验生成", "接着问点什么…"),
            ),
        )
        // The search results list also shows a 「问一问」 tab and an inline AI 总结 card; it is NOT the AI page.
        assertFalse(
            RunLoop.looksLikeAiSummaryPage(
                listOf("露营装备推荐", "搜索", "全部", "用户", "商品", "图片", "问一问", "ai总结7130人真实经验生成"),
            ),
        )
    }

    @Test fun locksUnresponsiveListSpotAsVisited() {
        val tracker = ListVisitTracker(targetCount = 2, commentPool = listOf("好棒"), searchKeyword = "露营")
        tracker.onAction(Action("type", text = "露营"), changed = true)
        tracker.onAction(Action("tap", 875, 65), changed = true)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertNull(tracker.guard(Action("tap", 164, 272)))
        tracker.noteUnresponsiveSpot(164, 272)
        val blocked = tracker.guard(Action("tap", 164, 272))
        assertNotNull(blocked)
        assertTrue(blocked!!.startsWith(ListVisitTracker.REVISIT_PREFIX))
    }

    @Test fun runLoopSkipsSearchSuggestionBlockWhenRecoveringListChoice() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_N")
        val scope = coordStore.scopeKey("xhs_search_comment", 1200, 2600)
        val learned = mapOf(
            LearnedCoordStore.Slots.ALBUM_ICON to ListVisitTracker.Spot(240, 790),
            LearnedCoordStore.Slots.albumCheckbox(2) to ListVisitTracker.Spot(520, 310),
            LearnedCoordStore.Slots.ALBUM_DONE to ListVisitTracker.Spot(840, 915),
            LearnedCoordStore.Slots.SEND_ATTACHED to ListVisitTracker.Spot(850, 720),
            LearnedCoordStore.Slots.DETAIL_BACK to ListVisitTracker.Spot(75, 95),
        )
        repeat(3) { learned.forEach { (slot, spot) -> coordStore.commitRun(scope, mapOf(slot to listOf(spot))) } }

        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "露营",
                "comment_count" to "2",
                "comments" to "好棒",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )
        val phone = MovingPhone(frameW = 1200, frameH = 2600)
        val ocr = object : Ocr {
            override suspend fun read(s: Shot): List<TextLine> =
                // After the scripted note 1 back, the list shows a 大家都在搜 suggestion block in the left column.
                if (phone.did.lastOrNull() == "tap 75,95") {
                    listOf(
                        TextLine("大家都在搜", 40, 270, 220, 310),
                        TextLine("200元搞定露营装备清单", 40, 420, 300, 450),
                        TextLine("川西包车怎么选认准这套配置清单", 560, 800, 940, 840),
                    )
                } else {
                    emptyList()
                }
        }
        val suggestionTap = tapJson(170, 435, "点击搜索结果中的第一篇笔记封面")
        val brain = ScriptedBrain(
            typed = listOf("露营"),
            typeJson,                               // search keyword via the model
            tapJson(890, 90, "点击 搜索"),           // confirm search
            tapJson(280, 710, "打开第 1 篇笔记"),    // open card 1
            tapJson(260, 930, "点击底部 说点什么"),  // comment sheet -> note 1 runs scripted
            typeJson,                               // stale plan line echoed on the list
            typeJson,                               // re-ask 1
            typeJson,                               // re-ask 2
            suggestionTap,                          // recovery prompt 1 -> 大家都在搜 block, rejected
            suggestionTap,                          // recovery prompt 2 -> rejected
            suggestionTap,                          // recovery prompt 3 -> rejected
            tapJson(246, 948, "点击底部 说点什么"),  // OCR picks the right-column note below -> sheet -> scripted done
        )
        val state = RunLoop(
            brain,
            phone,
            rendered.goal,
            startHome = false,
            ocr = ocr,
            coordStore = coordStore,
            coordIntentKey = "xhs_search_comment",
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
        ).run()
        assertEquals("done", state.status)
        assertEquals(2, state.steps.count { it.action == "type" && it.value == "好棒" })
        assertFalse("suggestion block candidate must not reach the phone", phone.did.contains("tap 170,435"))
        assertTrue(phone.did.contains("tap 750,820"))
    }

    @Test fun detectsMergedFilterChipRowAsListChrome() {
        assertTrue(RunLoop.isListChipRow("综合 最新 二手闲置 穷人版 一整套"))
        assertTrue(RunLoop.isListChipRow("综合 最新 可购买 二手闲置"))
        // Xiaohongshu appends query-specific chips outside the fixed label list (Redmi M2102J2SC: 北京攀岩).
        assertTrue(RunLoop.isListChipRow("综合 最新 搭子组队 体验课 公开课 人少"))
        assertFalse(RunLoop.isListChipRow("收一些桌椅 #二手闲置 #户外桌椅"))
        assertFalse(RunLoop.isListChipRow("露营装备推荐"))
        assertFalse(RunLoop.isListChipRow("综合 最新 攀岩搭子攻略分享"))
    }

    @Test fun runLoopSkipsAiSummaryCardCandidatesWhenRecoveringListChoice() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_L")
        val scope = coordStore.scopeKey("xhs_search_comment", 1200, 2600)
        val learned = mapOf(
            LearnedCoordStore.Slots.ALBUM_ICON to ListVisitTracker.Spot(240, 790),
            LearnedCoordStore.Slots.albumCheckbox(2) to ListVisitTracker.Spot(520, 310),
            LearnedCoordStore.Slots.ALBUM_DONE to ListVisitTracker.Spot(840, 915),
            LearnedCoordStore.Slots.SEND_ATTACHED to ListVisitTracker.Spot(850, 720),
            LearnedCoordStore.Slots.DETAIL_BACK to ListVisitTracker.Spot(75, 95),
        )
        repeat(3) { learned.forEach { (slot, spot) -> coordStore.commitRun(scope, mapOf(slot to listOf(spot))) } }

        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "露营",
                "comment_count" to "2",
                "comments" to "好棒",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )
        val phone = MovingPhone(frameW = 1200, frameH = 2600)
        val ocr = object : Ocr {
            override suspend fun read(s: Shot): List<TextLine> =
                // After the scripted note 1 back, the list screen shows the inline AI 总结 card above the note cards.
                if (phone.did.lastOrNull() == "tap 75,95") {
                    listOf(
                        TextLine("ai总结7130人真实经验生成", 60, 520, 460, 560),
                        TextLine("露营装备从扎营到做饭都覆盖了新手和过夜党", 40, 200, 500, 260),
                        TextLine("综合 最新 搭子组队 体验课 公开课 人少", 20, 600, 520, 640),
                        TextLine("12.20实况｜雪超厚｜琉璃坝速去下山都", 40, 910, 500, 950),
                    )
                } else {
                    emptyList()
                }
        }
        val aiCardTap = tapJson(250, 300, "点击搜索结果中的第一篇笔记封面")
        val chipRowTap = tapJson(443, 574, "点击搜索结果中的第一篇笔记封面")
        val brain = ScriptedBrain(
            typed = listOf("露营"),
            typeJson,                               // search keyword via the model
            tapJson(890, 90, "点击 搜索"),           // confirm search
            tapJson(280, 710, "打开第 1 篇笔记"),    // open card 1
            tapJson(260, 930, "点击底部 说点什么"),  // comment sheet -> note 1 runs scripted
            typeJson,                               // stale plan line echoed on the list
            typeJson,                               // re-ask 1
            typeJson,                               // re-ask 2
            aiCardTap,                              // recovery prompt 1 -> inside AI 总结 card, rejected
            chipRowTap,                             // recovery prompt 2 -> merged filter chip row, rejected
            aiCardTap,                              // recovery prompt 3 -> rejected
            tapJson(246, 948, "点击底部 说点什么"),  // OCR picks the real card title below the AI card -> sheet -> scripted done
        )
        val state = RunLoop(
            brain,
            phone,
            rendered.goal,
            startHome = false,
            ocr = ocr,
            coordStore = coordStore,
            coordIntentKey = "xhs_search_comment",
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
        ).run()
        assertEquals("done", state.status)
        assertEquals(2, state.steps.count { it.action == "type" && it.value == "好棒" })
        assertFalse("AI summary card candidate must not reach the phone", phone.did.contains("tap 250,300"))
        assertFalse("merged filter chip row must not reach the phone", phone.did.contains("tap 443,574"))
        // OCR title at cy=930 (just below CARD_MAX_Y) is tapped at the clamped y=890 in that card column.
        assertTrue(phone.did.contains("tap 270,890"))
    }

    @Test fun runLoopRejectsTapOnIndividualDynamicChipRowWhenRecoveringListChoice() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_L2")
        val scope = coordStore.scopeKey("xhs_search_comment", 1080, 2340)
        val learned = mapOf(
            LearnedCoordStore.Slots.ALBUM_ICON to ListVisitTracker.Spot(240, 790),
            LearnedCoordStore.Slots.albumCheckbox(2) to ListVisitTracker.Spot(520, 310),
            LearnedCoordStore.Slots.ALBUM_DONE to ListVisitTracker.Spot(840, 915),
            LearnedCoordStore.Slots.SEND_ATTACHED to ListVisitTracker.Spot(850, 720),
            LearnedCoordStore.Slots.DETAIL_BACK to ListVisitTracker.Spot(75, 95),
        )
        repeat(3) { learned.forEach { (slot, spot) -> coordStore.commitRun(scope, mapOf(slot to listOf(spot))) } }

        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "攀岩",
                "comment_count" to "2",
                "comments" to "好棒",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )
        val phone = MovingPhone(frameW = 1080, frameH = 2340)
        val ocr = object : Ocr {
            override suspend fun read(s: Shot): List<TextLine> =
                // Redmi M2102J2SC (2026-12-23): XHS shows the tabs and the query-specific chip row one chip per
                // OCR line rather than merging the row. The chips sit at y≈205‰ — inside CARD_MIN_Y..CARD_MAX_Y —
                // so a model tap on 「搭子组队」 must be rejected as header chrome and fall back to a card title.
                if (phone.did.lastOrNull() == "tap 75,95") {
                    listOf(
                        TextLine("全部", 20, 120, 70, 150),
                        TextLine("用户", 120, 120, 170, 150),
                        TextLine("商品", 220, 120, 270, 150),
                        TextLine("图片", 320, 120, 370, 150),
                        TextLine("综合", 20, 190, 70, 220),
                        TextLine("最新", 100, 190, 150, 220),
                        TextLine("搭子组队", 180, 190, 280, 220),
                        TextLine("体验课", 300, 190, 370, 220),
                        TextLine("公开课", 390, 190, 460, 220),
                        TextLine("人少", 480, 190, 520, 220),
                        TextLine("12.20实况｜雪超厚｜琉璃坝速去下山都", 40, 910, 500, 950),
                    )
                } else {
                    emptyList()
                }
        }
        val chipTap = tapJson(354, 204, "点击搜索结果中的第一篇笔记封面")
        val brain = ScriptedBrain(
            typed = listOf("攀岩"),
            typeJson,                               // search keyword via the model
            tapJson(890, 90, "点击 搜索"),           // confirm search
            tapJson(280, 710, "打开第 1 篇笔记"),    // open card 1
            tapJson(260, 930, "点击底部 说点什么"),  // comment sheet -> note 1 runs scripted
            typeJson,                               // stale plan line echoed on the list
            typeJson,                               // re-ask 1
            typeJson,                               // re-ask 2
            chipTap,                                // recovery prompt 1 -> 「搭子组队」 chip, rejected
            chipTap,                                // recovery prompt 2 -> rejected
            chipTap,                                // recovery prompt 3 -> rejected
            tapJson(246, 948, "点击底部 说点什么"),  // OCR picks the card title below the chips -> sheet -> scripted done
        )
        val state = RunLoop(
            brain,
            phone,
            rendered.goal,
            startHome = false,
            ocr = ocr,
            coordStore = coordStore,
            coordIntentKey = "xhs_search_comment",
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
        ).run()
        assertEquals("done", state.status)
        assertEquals(2, state.steps.count { it.action == "type" && it.value == "好棒" })
        assertFalse("dynamic filter chip candidate must not reach the phone", phone.did.contains("tap 354,204"))
        // OCR title at cy=930 (just below CARD_MAX_Y) is tapped at the clamped y=890 in that card column.
        assertTrue(phone.did.contains("tap 270,890"))
    }

    @Test fun runLoopRejectsTapOnDynamicChipRowFromListTypeRetry() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_L3")
        val scope = coordStore.scopeKey("xhs_search_comment", 1080, 2340)
        val learned = mapOf(
            LearnedCoordStore.Slots.ALBUM_ICON to ListVisitTracker.Spot(240, 790),
            LearnedCoordStore.Slots.albumCheckbox(2) to ListVisitTracker.Spot(520, 310),
            LearnedCoordStore.Slots.ALBUM_DONE to ListVisitTracker.Spot(840, 915),
            LearnedCoordStore.Slots.SEND_ATTACHED to ListVisitTracker.Spot(850, 720),
            LearnedCoordStore.Slots.DETAIL_BACK to ListVisitTracker.Spot(75, 95),
        )
        repeat(3) { learned.forEach { (slot, spot) -> coordStore.commitRun(scope, mapOf(slot to listOf(spot))) } }

        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "攀岩",
                "comment_count" to "2",
                "comments" to "好棒",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )
        val phone = MovingPhone(frameW = 1080, frameH = 2340)
        val ocr = object : Ocr {
            override suspend fun read(s: Shot): List<TextLine> =
                // Redmi M2102J2SC run 178aa65b: the list TYPE retry itself answered TAP on 「搭子组队」 (y≈204‰)
                // instead of waiting for recoverListChoice, so the chrome gate must run on retry taps too.
                if (phone.did.lastOrNull() == "tap 75,95") {
                    listOf(
                        TextLine("全部", 20, 120, 70, 150),
                        TextLine("用户", 120, 120, 170, 150),
                        TextLine("商品", 220, 120, 270, 150),
                        TextLine("图片", 320, 120, 370, 150),
                        TextLine("综合", 20, 190, 70, 220),
                        TextLine("最新", 100, 190, 150, 220),
                        TextLine("搭子组队", 180, 190, 280, 220),
                        TextLine("体验课", 300, 190, 370, 220),
                        TextLine("公开课", 390, 190, 460, 220),
                        TextLine("人少", 480, 190, 520, 220),
                        TextLine("12.20实况｜雪超厚｜琉璃坝速去下山都", 40, 910, 500, 950),
                    )
                } else {
                    emptyList()
                }
        }
        val chipTap = tapJson(352, 204, "点击搜索结果中的第一篇笔记封面")
        val brain = ScriptedBrain(
            typed = listOf("攀岩"),
            typeJson,                               // search keyword via the model
            tapJson(890, 90, "点击 搜索"),           // confirm search
            tapJson(280, 710, "打开第 1 篇笔记"),    // open card 1
            tapJson(260, 930, "点击底部 说点什么"),  // comment sheet -> note 1 runs scripted
            typeJson,                               // stale plan line echoed on the list
            chipTap,                                // list TYPE retry 1 -> 「搭子组队」 chip, rejected by chrome gate
            chipTap,                                // recovery prompt 1 -> chip, rejected
            chipTap,                                // recovery prompt 2 -> rejected
            chipTap,                                // recovery prompt 3 -> rejected
            tapJson(246, 948, "点击底部 说点什么"),  // OCR picks the card title below the chips -> sheet -> scripted done
        )
        val state = RunLoop(
            brain,
            phone,
            rendered.goal,
            startHome = false,
            ocr = ocr,
            coordStore = coordStore,
            coordIntentKey = "xhs_search_comment",
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
        ).run()
        assertEquals("done", state.status)
        assertEquals(2, state.steps.count { it.action == "type" && it.value == "好棒" })
        assertFalse("chip tap from list TYPE retry must not reach the phone", phone.did.contains("tap 352,204"))
        assertTrue(phone.did.contains("tap 270,890"))
    }

    @Test fun runLoopSwipesGentlyWhenRecoveryCandidatesAreAllVisited() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_M")
        val scope = coordStore.scopeKey("xhs_search_comment", 1200, 2600)
        val learned = mapOf(
            LearnedCoordStore.Slots.ALBUM_ICON to ListVisitTracker.Spot(240, 790),
            LearnedCoordStore.Slots.albumCheckbox(2) to ListVisitTracker.Spot(520, 310),
            LearnedCoordStore.Slots.ALBUM_DONE to ListVisitTracker.Spot(840, 915),
            LearnedCoordStore.Slots.SEND_ATTACHED to ListVisitTracker.Spot(850, 720),
            LearnedCoordStore.Slots.DETAIL_BACK to ListVisitTracker.Spot(75, 95),
        )
        repeat(3) { learned.forEach { (slot, spot) -> coordStore.commitRun(scope, mapOf(slot to listOf(spot))) } }

        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "露营",
                "comment_count" to "3",
                "comments" to "好棒",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )
        val phone = MovingPhone(frameW = 1200, frameH = 2600)
        val visitLeft = tapJson(280, 710, "打开第 1 篇笔记")
        val visitRight = tapJson(720, 710, "打开第 2 篇笔记")
        val brain = ScriptedBrain(
            typed = listOf("露营"),
            typeJson,                               // search keyword via the model
            tapJson(890, 90, "点击 搜索"),           // confirm search
            visitLeft,                              // open card 1
            tapJson(260, 930, "点击底部 说点什么"),  // comment sheet -> note 1 runs scripted
            visitRight,                             // open card 2
            tapJson(260, 930, "点击底部 说点什么"),  // comment sheet -> note 2 runs scripted
            typeJson,                               // stale plan line echoed on the list
            typeJson,                               // re-ask 1
            typeJson,                               // re-ask 2
            visitLeft,                              // recovery prompt 1 -> visited card, rejected
            visitLeft,                              // recovery prompt 2 -> rejected
            visitLeft,                              // recovery prompt 3 -> rejected (mirror right is visited too)
            tapJson(280, 700, "打开第 3 篇笔记"),     // after the gentle swipe fallback: next unvisited card
            tapJson(260, 930, "点击底部 说点什么"),  // comment sheet -> note 3 runs scripted, target reached
        )
        val state = RunLoop(
            brain,
            phone,
            rendered.goal,
            startHome = false,
            coordStore = coordStore,
            coordIntentKey = "xhs_search_comment",
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
        ).run()
        assertEquals("done", state.status)
        assertEquals(3, state.steps.count { it.action == "type" && it.value == "好棒" })
        assertTrue(phone.did.contains("swipe up"))
        assertTrue(phone.did.contains("tap 280,700"))
    }

    @Test fun runLoopSkipsProductPromotionNoteWhoseDetailPageHasNoCommentBar() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_G")
        val scope = coordStore.scopeKey("xhs_search_comment", 1200, 2600)
        val learned = mapOf(
            LearnedCoordStore.Slots.ALBUM_ICON to ListVisitTracker.Spot(240, 790),
            LearnedCoordStore.Slots.albumCheckbox(2) to ListVisitTracker.Spot(520, 310),
            LearnedCoordStore.Slots.ALBUM_DONE to ListVisitTracker.Spot(840, 915),
            LearnedCoordStore.Slots.SEND_ATTACHED to ListVisitTracker.Spot(850, 720),
            LearnedCoordStore.Slots.DETAIL_BACK to ListVisitTracker.Spot(75, 95),
        )
        repeat(3) { learned.forEach { (slot, spot) -> coordStore.commitRun(scope, mapOf(slot to listOf(spot))) } }

        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "露营",
                "comment_count" to "2",
                "comments" to "好棒",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )
        val phone = MovingPhone(frameW = 1200, frameH = 2600)
        val ocr = object : Ocr {
            override suspend fun read(s: Shot): List<TextLine> =
                // The note opened at (700,500) is a product-promotion note: its bottom bar is a shop card, no comment box.
                if (phone.did.lastOrNull() == "tap 700,500") {
                    listOf(TextLine("购买同款 ¥155", 60, 900, 300, 940))
                } else {
                    emptyList()
                }
        }
        val brain = ScriptedBrain(
            typed = listOf("露营"),
            typeJson,                               // search keyword via the model
            tapJson(890, 90, "点击 搜索"),           // confirm search
            tapJson(280, 710, "打开第 1 篇笔记"),    // open card 1
            tapJson(260, 930, "点击底部 说点什么"),  // comment sheet -> note 1 runs scripted
            typeJson,                               // stale plan line echoed on the list
            typeJson,                               // re-ask 1
            typeJson,                               // re-ask 2
            tapJson(700, 500, "打开下一篇笔记"),     // recovery one-line plan -> product-promotion note
            typeJson,                               // detail without comment bar: model echoes TYPE
            typeJson,                               // guard re-ask 1
            typeJson,                               // guard re-ask 2
            tapJson(500, 500, "打开另一篇笔记"),     // after skipping the promo note: next regular card
            tapJson(246, 948, "点击底部 说点什么"),  // comment sheet -> note 2 runs scripted, target reached
        )
        val state = RunLoop(
            brain,
            phone,
            rendered.goal,
            startHome = false,
            ocr = ocr,
            coordStore = coordStore,
            coordIntentKey = "xhs_search_comment",
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
        ).run()
        assertEquals("done", state.status)
        assertEquals(2, state.steps.count { it.action == "type" && it.value == "好棒" })
        // Skipped the promo note via the learned '<' back (3 backs: note 1, promo skip, note 2);
        // album flow ran only for the two commented notes.
        assertEquals(3, phone.did.count { it == "tap 75,95" })
        assertEquals(2, phone.did.count { it == "tap 240,790" })
    }

    @Test fun blocksStaleCommentStepTapBeforeCommentSheetOpens() {
        val tracker = ListVisitTracker(targetCount = 2, commentPool = listOf("好棒", "求链接"))
        tracker.onAction(Action("tap", 500, 700), changed = true)
        assertEquals(ListVisitTracker.Screen.DETAIL, tracker.screen)
        val blocked = tracker.guard(Action("tap", 948, 788), stepText = "点击相册右下角的完成按钮")
        assertNotNull(blocked)
        assertTrue(blocked!!.startsWith(ListVisitTracker.NEED_OPEN_COMMENT_PREFIX))
        // Tapping the bottom comment bar opens the sheet and passes; once open, the send button passes too.
        assertNull(tracker.guard(Action("tap", 250, 946), stepText = "点 说点什么"))
        tracker.onAction(Action("tap", 250, 946), changed = true, majorChange = true, stepText = "点 说点什么")
        assertTrue(tracker.isCommentSheetOpen)
        assertNull(tracker.guard(Action("tap", 900, 700), stepText = "点击红色 发送"))
    }

    @Test fun blocksAlbumDoneBeforeImageSelected() {
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("好棒"),
            requiresAlbumEmoji = true,
            albumEmojiPos = 1,
        )
        tracker.onAction(Action("tap", 500, 700), changed = true)
        tracker.onAction(Action("tap", 250, 946), changed = true, majorChange = true, stepText = "点 说点什么")
        tracker.onAction(Action("type", text = "好棒"), changed = true)
        tracker.onAction(Action("tap", 201, 528), changed = true, majorChange = true, stepText = "相册图标")
        assertEquals(ListVisitTracker.AlbumState.PICKING_IMAGE, tracker.albumState)
        val blocked = tracker.guard(Action("tap", 900, 951), stepText = "点击相册右下角的完成按钮")
        assertNotNull(blocked)
        assertTrue(blocked!!.startsWith(ListVisitTracker.ALBUM_REQUIRED_PREFIX))
        // The first thumbnail's checkbox circle is allowed; after selecting it, 完成(1) is allowed too.
        assertNull(tracker.guard(Action("tap", 278, 160), stepText = "点击第1张缩略图右上角的勾选圆圈"))
        tracker.onAction(Action("tap", 278, 160), changed = true, stepText = "点击第1张缩略图右上角的勾选圆圈")
        assertNull(tracker.guard(Action("tap", 900, 951), stepText = "点击相册右下角的完成按钮"))
    }

    @Test fun blocksStaleCommentStepTapOnSearchList() {
        val tracker = ListVisitTracker(targetCount = 2, commentPool = listOf("好棒", "求链接"))
        tracker.onAction(Action("tap", 500, 700), changed = true)
        tracker.onAction(Action("tap", 250, 946), changed = true, majorChange = true, stepText = "点 说点什么")
        tracker.onAction(Action("type", text = "好棒"), changed = true)
        tracker.onAction(Action("tap", 900, 700), changed = true, majorChange = true, stepText = "点击红色 发送")
        tracker.onAction(Action("tap", 50, 70), changed = true, majorChange = true, stepText = "返回列表")
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        val blocked = tracker.guard(Action("tap", 896, 481), stepText = "s tap \"发送\"")
        assertNotNull(blocked)
        assertTrue(blocked!!.startsWith(ListVisitTracker.LIST_STALE_COMMENT_PREFIX))
        assertTrue(tracker.insist(blocked).startsWith(ListVisitTracker.LIST_STALE_COMMENT_PREFIX))
        // A regular card tap is still allowed.
        assertNull(tracker.guard(Action("tap", 700, 500), stepText = "点击搜索结果中的第一篇笔记封面"))
    }

    @Test fun runLoopRecoversFromStaleCommentTapOnSearchList() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_H")
        val scope = coordStore.scopeKey("xhs_search_comment", 1200, 2600)
        val learned = mapOf(
            LearnedCoordStore.Slots.ALBUM_ICON to ListVisitTracker.Spot(240, 790),
            LearnedCoordStore.Slots.albumCheckbox(2) to ListVisitTracker.Spot(520, 310),
            LearnedCoordStore.Slots.ALBUM_DONE to ListVisitTracker.Spot(840, 915),
            LearnedCoordStore.Slots.SEND_ATTACHED to ListVisitTracker.Spot(850, 720),
            LearnedCoordStore.Slots.DETAIL_BACK to ListVisitTracker.Spot(75, 95),
        )
        repeat(3) { learned.forEach { (slot, spot) -> coordStore.commitRun(scope, mapOf(slot to listOf(spot))) } }

        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "露营",
                "comment_count" to "2",
                "comments" to "好棒",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )
        val phone = MovingPhone(frameW = 1200, frameH = 2600)
        val staleSend = tapJson(896, 481, "发送")
        val brain = ScriptedBrain(
            typed = listOf("露营"),
            typeJson,                               // search keyword via the model
            tapJson(890, 90, "点击 搜索"),           // confirm search
            tapJson(280, 710, "打开第 1 篇笔记"),    // open card 1
            tapJson(260, 930, "点击底部 说点什么"),  // comment sheet -> note 1 runs scripted
            staleSend,                              // model echoes tap 发送 on the results list
            staleSend,                              // guard re-ask 1
            staleSend,                              // guard re-ask 2
            tapJson(700, 500, "打开下一篇笔记"),     // recovery one-line plan -> next card
            tapJson(246, 948, "点击底部 说点什么"),  // comment sheet -> note 2 runs scripted, target reached
        )
        val state = RunLoop(
            brain,
            phone,
            rendered.goal,
            startHome = false,
            coordStore = coordStore,
            coordIntentKey = "xhs_search_comment",
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
        ).run()
        assertEquals("done", state.status)
        assertEquals(2, state.steps.count { it.action == "type" && it.value == "好棒" })
        assertFalse("stale comment tap must not reach the phone", phone.did.contains("tap 896,481"))
        assertTrue(phone.did.contains("tap 700,500"))
    }

    @Test fun runLoopSkipsAiSummaryPageWhenListTapLandsOnAiCard() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_I")
        val scope = coordStore.scopeKey("xhs_search_comment", 1200, 2600)
        val learned = mapOf(
            LearnedCoordStore.Slots.ALBUM_ICON to ListVisitTracker.Spot(240, 790),
            LearnedCoordStore.Slots.albumCheckbox(2) to ListVisitTracker.Spot(520, 310),
            LearnedCoordStore.Slots.ALBUM_DONE to ListVisitTracker.Spot(840, 915),
            LearnedCoordStore.Slots.SEND_ATTACHED to ListVisitTracker.Spot(850, 720),
            LearnedCoordStore.Slots.DETAIL_BACK to ListVisitTracker.Spot(75, 95),
        )
        repeat(3) { learned.forEach { (slot, spot) -> coordStore.commitRun(scope, mapOf(slot to listOf(spot))) } }

        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "露营",
                "comment_count" to "2",
                "comments" to "好棒",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "2",
            ),
            zh = true,
        )
        val phone = MovingPhone(frameW = 1200, frameH = 2600)
        val ocr = object : Ocr {
            override suspend fun read(s: Shot): List<TextLine> =
                // Tapping (896,481) opened Xiaohongshu's AI-summary page instead of a note detail.
                if (phone.did.lastOrNull() == "tap 896,481") {
                    listOf(
                        TextLine("问一问", 400, 60, 520, 100),
                        TextLine("ai总结7130人真实经验生成", 60, 180, 520, 240),
                        TextLine("接着问点什么", 80, 900, 420, 950),
                    )
                } else {
                    emptyList()
                }
        }
        val brain = ScriptedBrain(
            typed = listOf("露营"),
            typeJson,                               // search keyword via the model
            tapJson(890, 90, "点击 搜索"),           // confirm search
            tapJson(280, 710, "打开第 1 篇笔记"),    // open card 1
            tapJson(260, 930, "点击底部 说点什么"),  // comment sheet -> note 1 runs scripted
            tapJson(896, 481, "点击搜索结果中的第一篇笔记封面"), // lands on the AI-summary page
            tapJson(700, 500, "打开另一篇笔记"),     // after auto-returning to list: next regular card
            tapJson(246, 948, "点击底部 说点什么"),  // comment sheet -> note 2 runs scripted, target reached
        )
        val state = RunLoop(
            brain,
            phone,
            rendered.goal,
            startHome = false,
            ocr = ocr,
            coordStore = coordStore,
            coordIntentKey = "xhs_search_comment",
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
        ).run()
        assertEquals("done", state.status)
        assertEquals(2, state.steps.count { it.action == "type" && it.value == "好棒" })
        // AI summary page bounced back via the learned '<' (note 1, AI page skip, note 2 back = 3 backs).
        assertEquals(3, phone.did.count { it == "tap 75,95" })
        assertEquals(2, phone.did.count { it == "tap 240,790" })
    }

    @Test fun incompleteRunsDoNotLearnCoordinates() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_B")
        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf("keyword" to "露营", "comment_count" to "2", "comments" to "好棒"),
            zh = true,
        )

        repeat(3) {
            val phone = MovingPhone(frameW = 1200, frameH = 2600)
            val brain = object : Brain {
                private val queue = mutableListOf(
                    readAct(typeJson),
                    readAct(tapJson(890, 90, "搜索")),
                    readAct(tapJson(280, 710, "打开笔记")),
                    readAct(tapJson(260, 930, "说点什么")),
                    readAct(tapJson(850, 720, "发送")),
                    readAct(tapJson(75, 95, "返回")),
                    // Then stalled / requires manual intervention -> status = needs
                    ActResult("TAP", 1.0, "llm", "出现滑块验证码", null, null, 0.0, null),
                )
                override suspend fun plan(goal: String, image: String, runId: String, ask: Ask): String = ""
                override suspend fun act(goal: String, image: String, plan: String, history: String, runId: String): ActResult =
                    queue.removeAt(0)
            }
            val control = object : RunControl {
                override suspend fun help(reason: String, takingOver: Boolean): String = "stop"
            }
            val state = RunLoop(
                brain,
                phone,
                rendered.goal,
                startHome = false,
                control = control,
                coordStore = coordStore,
                coordIntentKey = "xhs_search_comment",
                listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
            ).run()
            assertEquals("needs", state.status)
        }
        val scope = coordStore.scopeKey("xhs_search_comment", 1200, 2600)
        assertNull(coordStore.entry(scope, LearnedCoordStore.Slots.SEND_TEXT))
        assertNull(coordStore.trusted(scope, LearnedCoordStore.Slots.SEND_TEXT))
    }

    @Test fun demotesBrokenLearnedSlotAfterTwoUnchangedTapsAndRecoversWithVisionModel() = runTest {
        val kv = MemoryKV()
        val coordStore = LearnedCoordStore(kv, deviceKey = "CustomPhone_C")
        val scope = coordStore.scopeKey("xhs_search_comment", 1200, 2600)

        // Pre-train trusted slots for text comment on CustomPhone_C
        repeat(3) {
            coordStore.commitRun(
                scope,
                mapOf(
                    LearnedCoordStore.Slots.SEND_TEXT to listOf(ListVisitTracker.Spot(850, 720)),
                    LearnedCoordStore.Slots.DETAIL_BACK to listOf(ListVisitTracker.Spot(75, 95)),
                ),
            )
        }
        assertNotNull(coordStore.trusted(scope, LearnedCoordStore.Slots.SEND_TEXT))

        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf("keyword" to "露营", "comment_count" to "1", "comments" to "好棒"),
            zh = true,
        )
        // Simulate app update: Send moved away from (850, 720) -> tapping (850, 720) leaves the screen unchanged!
        val phone = MovingPhone(frameW = 1200, frameH = 2600) { x, y -> x == 850 && y == 720 }
        val brain = ScriptedBrain(
            typed = listOf("露营"),
            typeJson,
            tapJson(890, 90, "搜索"),
            tapJson(280, 710, "打开笔记"),
            tapJson(260, 930, "说点什么"),
            // After 2 failed scripted taps at (850, 720), SEND_TEXT demotes -> vision model locates new button (860, 780)!
            tapJson(860, 780, "点击新位置 发送"),
        )
        val state = RunLoop(
            brain,
            phone,
            rendered.goal,
            startHome = false,
            coordStore = coordStore,
            coordIntentKey = "xhs_search_comment",
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal, coordStore, "xhs_search_comment"),
        ).run()
        assertEquals("done", state.status)
        // Tapped old (850, 720) twice -> auto-demoted -> vision model tapped new (860, 780) -> learned (860, 780)!
        assertEquals(2, phone.did.count { it == "tap 850,720" })
        assertTrue(phone.did.contains("tap 860,780"))
        assertNull(coordStore.trusted(scope, LearnedCoordStore.Slots.SEND_TEXT))
        assertEquals(ListVisitTracker.Spot(860, 780), ListVisitTracker.Spot(
            coordStore.entry(scope, LearnedCoordStore.Slots.SEND_TEXT)!!.x,
            coordStore.entry(scope, LearnedCoordStore.Slots.SEND_TEXT)!!.y,
        ))
    }

    @Test fun runLoopUsesOcrFallbackWithoutHardcodedCoordsAndPreservesExplicitCaptchaHandback() = runTest {
        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "露营装备",
                "comment_count" to "1",
                "xhs_sort" to "最新",
                "comments" to "不错",
            ),
            zh = true,
        )

        // Case 1: unreadable handback uses live OCR ("全部") to open filters dynamically on arbitrary screen positions
        val phone1 = MovingPhone(frameW = 1200, frameH = 2600)
        val helpCalls1 = mutableListOf<String>()
        val control1 = object : RunControl {
            override suspend fun help(reason: String, takingOver: Boolean): String {
                helpCalls1 += reason
                return "stop"
            }
        }
        val ocr1 = object : Ocr {
            override suspend fun read(s: Shot): List<TextLine> = listOf(
                TextLine("全部", 110, 140, 170, 168),
            )
        }
        val actResults1 = mutableListOf(
            readAct(typeJson),
            readAct(tapJson(890, 90)),
            ActResult("TAP", 1.0, "llm", "the model's answer could not be read", null, null, 0.0, null),
            readAct(tapJson(410, 275, "选择 最新")),
            readAct(tapJson(790, 620, "点击 ^ 收起")),
            readAct(doneJson),
        )
        val brain1 = object : Brain {
            override suspend fun plan(goal: String, image: String, runId: String, ask: Ask): String =
                if (ask.kind == "type") "露营装备" else "1. 搜索并筛选"
            override suspend fun act(goal: String, image: String, plan: String, history: String, runId: String): ActResult =
                actResults1.removeAt(0)
        }
        val state1 = RunLoop(
            brain1,
            phone1,
            rendered.goal,
            startHome = false,
            control = control1,
            ocr = ocr1,
            // This scenario ends right after the filter OCR flow; no comment target is needed to finish it.
            listTracker = ListVisitTracker.forPresetGoal(
                rendered.goal.replace(Regex("目标评论条数：1 条"), "目标评论条数：0 条"),
            ),
        ).run()
        assertEquals("done", state1.status)
        assertTrue(helpCalls1.isEmpty())
        assertEquals(listOf("type 露营装备", "tap 890,90", "tap 140,154", "tap 410,275", "tap 790,620"), phone1.did)

        // Case 2: stubborn duplicate TYPE with OCR finds "发送" dynamically instead of hardcoded coords
        val phone2 = MovingPhone(frameW = 1200, frameH = 2600)
        val ocr2 = object : Ocr {
            override suspend fun read(s: Shot): List<TextLine> = listOf(
                TextLine("发送", 820, 700, 880, 740),
            )
        }
        val brain2 = ScriptedBrain(
            typed = listOf("好棒"),
            tapJson(280, 710, "打开笔记"),
            tapJson(260, 930, "说点什么"),
            typeJson,
            typeJson,
            typeJson,
            typeJson,
            tapJson(75, 95, "左上角 < 返回"),
            doneJson,
        )
        val state2 = RunLoop(
            brain2,
            phone2,
            "xhs ocr albumless",
            startHome = false,
            ocr = ocr2,
            listTracker = ListVisitTracker(targetCount = 1, commentPool = listOf("好棒")),
        ).run()
        assertEquals("done", state2.status)
        assertEquals(listOf("tap 280,710", "tap 260,930", "type 好棒", "tap 850,720", "tap 75,95"), phone2.did)

        // Case 3: explicit CAPTCHA/risk HANDBACK still pauses and hands back to user
        val phone3 = MovingPhone()
        val helpCalls3 = mutableListOf<String>()
        val control3 = object : RunControl {
            override suspend fun help(reason: String, takingOver: Boolean): String {
                helpCalls3 += reason
                return "stop"
            }
        }
        val actResults3 = mutableListOf(
            readAct(typeJson),
            readAct(tapJson(876, 67)),
            ActResult("TAP", 1.0, "llm", "出现滑块验证码", null, null, 0.0, null),
        )
        val brain3 = object : Brain {
            override suspend fun plan(goal: String, image: String, runId: String, ask: Ask): String =
                when (ask.kind) {
                    "type" -> "露营装备"
                    "replan" -> ""
                    else -> "1. 搜索并筛选"
                }
            override suspend fun act(goal: String, image: String, plan: String, history: String, runId: String): ActResult =
                actResults3.removeAt(0)
        }
        val state3 = RunLoop(
            brain3,
            phone3,
            rendered.goal,
            startHome = false,
            control = control3,
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal),
        ).run()
        assertEquals("needs", state3.status)
        assertEquals(1, helpCalls3.size)
        assertEquals(listOf("type 露营装备", "tap 876,67"), phone3.did)
    }

    @Test fun withoutOcrOrLearnedCoordsBlockedDuplicateTypeDoesNotEmitHardcodedTaps() = runTest {
        val phone = MovingPhone()
        val helpCalls = mutableListOf<String>()
        val control = object : RunControl {
            override suspend fun help(reason: String, takingOver: Boolean): String {
                helpCalls += reason
                return "stop"
            }
        }
        val actResults = mutableListOf(
            readAct(tapJson(280, 710)),
            readAct(tapJson(260, 930)),
            readAct(typeJson),
        )
        val brain = object : Brain {
            override suspend fun plan(goal: String, image: String, runId: String, ask: Ask): String =
                when (ask.kind) {
                    "type" -> "好棒"
                    else -> ""
                }
            override suspend fun act(goal: String, image: String, plan: String, history: String, runId: String): ActResult =
                if (actResults.isNotEmpty()) actResults.removeAt(0) else readAct(typeJson)
        }
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("好棒"),
            requiresAlbumEmoji = true,
            albumEmojiPos = 1,
        )
        val state = RunLoop(brain, phone, "xhs no ocr goal", startHome = false, control = control, listTracker = tracker).run()
        assertEquals("needs", state.status)
        assertEquals(1, helpCalls.size)
        // No hardcoded album (194,660), checkbox (278,160), done (875,946), or send (890,588) taps were ever emitted!
        assertEquals(listOf("tap 280,710", "tap 260,930", "type 好棒"), phone.did)
    }

    @Test fun handlesBluetoothKeyboardCompactSheetCoordsGentleSwipeResidualAndBlocksTabOrReopen() {
        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "成都攀岩",
                "comment_count" to "5",
                "xhs_sort" to "最多点赞",
                "comments" to "太实用了",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "1",
            ),
            zh = true,
        )
        val tracker = ListVisitTracker.forPresetGoal(rendered.goal)
        assertEquals(ListVisitTracker.GENTLE_SWIPE_SHIFT_Y, tracker.swipeShiftY)

        // Search -> open filter -> select chip -> collapse -> back to LIST
        tracker.onAction(Action("type", text = "成都攀岩"), changed = true)
        tracker.onAction(Action("tap", 875, 64), changed = true, majorChange = true)
        tracker.onAction(Action("tap", 103, 125), changed = true, majorChange = true)
        tracker.onAction(Action("tap", 614, 215), changed = true, stepText = "最多点赞")
        tracker.onAction(Action("tap", 749, 701), changed = true, majorChange = true, stepText = "^ 收起")
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)

        // Real e540345a regressions: top "问点点" tab (876, 120) and OPEN 小红书 are strictly blocked!
        assertTrue(tracker.guard(Action("tap", 876, 120))!!.startsWith(ListVisitTracker.LIST_TOP_TAB_PREFIX))
        assertTrue(tracker.guard(Action("open"))!!.startsWith(ListVisitTracker.NO_REOPEN_PREFIX))

        // Open card at (249, 440), comment using compact Bluetooth-keyboard layout (album y=389, send y=319)
        // even when stepText contains generic/stale text!
        tracker.onAction(Action("tap", 249, 440), changed = true, majorChange = true)
        tracker.onAction(Action("tap", 268, 945), changed = true, majorChange = true)
        tracker.onAction(Action("type", text = "太实用了"), changed = true)
        tracker.onAction(Action("tap", 197, 389), changed = true, majorChange = true, stepText = "stale text")
        assertEquals(ListVisitTracker.AlbumState.PICKING_IMAGE, tracker.albumState)
        tracker.onAction(Action("tap", 278, 160), changed = true)
        tracker.onAction(Action("tap", 872, 945), changed = true, majorChange = true, stepText = "stale text")
        assertEquals(ListVisitTracker.AlbumState.ATTACHED, tracker.albumState)
        tracker.onAction(Action("tap", 872, 319), changed = true, majorChange = true, stepText = "stale text")
        assertEquals(1, tracker.completedCount)
        tracker.onAction(Action("tap", 56, 70), changed = true, majorChange = true)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)

        // Gentle swipe (Δy=260) shifts (249, 440) -> (249, 180) so top residual card at (150, 230) stays locked!
        tracker.onAction(Action("swipe", direction = "up"), changed = true)
        assertEquals(listOf(ListVisitTracker.Spot(249, 180)), tracker.visitedOnPage)
        assertTrue(tracker.guard(Action("tap", 150, 230))!!.startsWith(ListVisitTracker.REVISIT_PREFIX))
        assertNull(tracker.guard(Action("tap", 249, 630)))
    }

    @Test fun unlocksSearchingFromResidualDetailAndEnforcesSingleAlbumImageRule() {
        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "成都攀岩",
                "comment_count" to "5",
                "xhs_sort" to "最多点赞",
                "xhs_note_type" to "图文",
                "comments" to "太实用了，先收藏起来周末去试试！",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "1",
            ),
            zh = true,
        )
        val tracker = ListVisitTracker.forPresetGoal(rendered.goal)
        assertFalse(tracker.hasContentFilter)

        // Real 7a0cf1dd #1-#9: starting from a leftover detail page, tap '<' back -> LIST -> open filters ->
        // select chips with long multi-step plan text -> collapse '^ 收起' -> re-tapping '全部 ≡' is blocked!
        tracker.onAction(Action("tap", 56, 70), changed = true, majorChange = true)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)

        val longFilterPlanText =
            "2. 在搜索列表页点击顶部「全部 ≡」展开筛选面板，依次点选：排序依据=最多点赞、笔记类型=图文，然后点击右下角「^ 收起」返回列表"
        tracker.onAction(Action("tap", 97, 125), changed = true, majorChange = true, stepText = longFilterPlanText)
        assertEquals(ListVisitTracker.Screen.FILTERING, tracker.screen)
        tracker.onAction(Action("tap", 612, 215), changed = true, stepText = longFilterPlanText)
        tracker.onAction(Action("tap", 612, 359), changed = true, stepText = longFilterPlanText)
        tracker.onAction(Action("tap", 749, 701), changed = true, majorChange = true, stepText = longFilterPlanText)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertTrue(tracker.guard(Action("tap", 102, 124), stepText = longFilterPlanText)!!.startsWith(ListVisitTracker.FILTER_DONE_PREFIX))

        // Open note card: without content filter, first '<' tap before commenting is blocked to stop pointless skipping
        tracker.onAction(Action("tap", 250, 360), changed = true, majorChange = true)
        assertEquals(ListVisitTracker.Screen.DETAIL, tracker.screen)
        val skipWarn = tracker.guard(Action("tap", 56, 70), stepText = "返回列表")
        assertTrue(skipWarn!!.startsWith(ListVisitTracker.NEED_COMMENT_BEFORE_BACK_PREFIX))
        tracker.noteDetailBackGuardTriggered()
        assertNull(tracker.guard(Action("tap", 56, 70), stepText = "返回列表")) // 2nd try allowed for real ads/videos

        // Comment + album picker: long plan text containing "发送" must NOT block thumbnail #1 checkbox (278, 160)!
        tracker.onAction(Action("tap", 250, 946), changed = true, majorChange = true)
        tracker.onAction(Action("type", text = "太实用了，先收藏起来周末去试试！"), changed = true)
        tracker.onAction(Action("tap", 196, 389), changed = true, majorChange = true, stepText = "tap 相册图标")
        assertEquals(ListVisitTracker.AlbumState.PICKING_IMAGE, tracker.albumState)
        val longAlbumPlanText =
            "5. 点击第1张缩略图右上角空心圆圈 ○ 勾选，待底部变红色「完成(1)」后点「完成(1)」回到带图预览浮层，最后点右侧红色「发送」（严禁点左上 <）"
        assertNull(tracker.guard(Action("tap", 278, 160), stepText = longAlbumPlanText))

        // Once 1 image is checked, selecting a 2nd image (608, 159) is strictly blocked (single-image rule),
        // while red '完成(1)' (875, 942) is allowed; if 完成 did not majorChange, checkbox resets cleanly for retry.
        tracker.onAction(Action("tap", 278, 160), changed = true, stepText = longAlbumPlanText)
        val multiSelectBlock = tracker.guard(Action("tap", 608, 159), stepText = "tap 第2张缩略图")
        assertNotNull(multiSelectBlock)
        assertTrue(multiSelectBlock!!.startsWith(ListVisitTracker.ALBUM_DONE_REQUIRED_PREFIX))
        assertNull(tracker.guard(Action("tap", 875, 942), stepText = longAlbumPlanText))

        tracker.onAction(Action("tap", 875, 942), changed = true, majorChange = false, stepText = "tap 完成")
        assertEquals(ListVisitTracker.AlbumState.PICKING_IMAGE, tracker.albumState)
        assertNull(tracker.guard(Action("tap", 278, 160), stepText = "tap 第1张圆圈"))
        tracker.onAction(Action("tap", 278, 160), changed = true)
        tracker.onAction(Action("tap", 875, 942), changed = true, majorChange = true)
        assertEquals(ListVisitTracker.AlbumState.ATTACHED, tracker.albumState)

        // Direct comment TYPE while tracker still in SEARCHING self-heals into DETAIL instead of corrupting typedSearch!
        val commentInSearchingTracker = ListVisitTracker.forPresetGoal(rendered.goal)
        commentInSearchingTracker.onAction(Action("type", text = "太实用了，先收藏起来周末去试试！"), changed = true)
        assertEquals(ListVisitTracker.Screen.DETAIL, commentInSearchingTracker.screen)
        assertEquals(1, commentInSearchingTracker.completedCount)
    }

    @Test fun runLoopClicksAlbumDoneViaOcrAndRetriesTransientUnreadableWithoutHandback() = runTest {
        val rendered = PresetRenderer.render(
            PresetRegistry.xhsSearchComment,
            mapOf(
                "keyword" to "成都攀岩",
                "comment_count" to "1",
                "comments" to "太实用了",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "1",
            ),
            zh = true,
        )
        val phone = MovingPhone(frameW = 1080, frameH = 2400)
        val helpCalls = mutableListOf<String>()
        val control = object : RunControl {
            override suspend fun help(reason: String, takingOver: Boolean): String {
                helpCalls += reason
                return "stop"
            }
        }
        val ocr = object : Ocr {
            override suspend fun read(s: Shot): List<TextLine> = listOf(
                TextLine("完成(1)", 820, 820, 930, 868),
            )
        }
        val actResults = mutableListOf(
            readAct(tapJson(56, 70, "返回列表")),                                        // unlocks SEARCHING -> LIST
            readAct(tapJson(250, 360, "打开笔记")),                                      // enters DETAIL
            readAct(tapJson(250, 946, "点说点什么")),                                    // opens comment sheet -> TYPE scripted!
            readAct(tapJson(196, 389, "点击相册图标")),                                  // opens PICKING_IMAGE
            // Transient unreadable reply in the middle -> silent wait retry without pausing!
            ActResult("TAP", 1.0, "llm", "the model's answer could not be read", null, null, 0.0, null),
            readAct(tapJson(278, 160, "勾选第1张")),                                     // selects #1 -> albumChecked=true
            // Stubbornly tries to pick a 2nd image 3 times -> RunLoop blocks & clicks OCR "完成(1)" at (875, 944)!
            readAct(tapJson(608, 159, "再选第2张")),
            readAct(tapJson(608, 159, "再选第2张")),
            readAct(tapJson(608, 159, "再选第2张")),
            readAct(tapJson(891, 319, "点红色发送")),                                    // sends attached comment
            readAct(tapJson(56, 70, "点左上角 < 返回")),                                 // back to LIST -> DONE scripted!
        )
        val brain = object : Brain {
            override suspend fun plan(goal: String, image: String, runId: String, ask: Ask): String = "1. 搜索并评论"
            override suspend fun act(goal: String, image: String, plan: String, history: String, runId: String): ActResult =
                actResults.removeAt(0)
        }
        val state = RunLoop(
            brain,
            phone,
            rendered.goal,
            startHome = false,
            control = control,
            ocr = ocr,
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal),
        ).run()
        assertEquals("done", state.status)
        assertTrue("Transient unreadable reply must not trigger manual handback", helpCalls.isEmpty())
        assertEquals(
            listOf(
                "tap 56,70",
                "tap 250,360",
                "tap 250,946",
                "type 太实用了",
                "tap 196,389",
                "tap 278,160",
                "tap 875,844",
                "tap 891,319",
                "tap 56,70",
            ),
            phone.did,
        )
    }

    @Test fun detectsUnavailableNoteAndLeavesItOnSkipBackHint() {
        val tracker = ListVisitTracker(targetCount = 2, commentPool = listOf("话术1", "话术2"), searchKeyword = "")
        tracker.onAction(Action("tap", 500, 700), changed = true)
        assertEquals(ListVisitTracker.Screen.DETAIL, tracker.screen)
        assertNotNull(tracker.unavailableNoteReason(listOf("当前内容无法展示", "跳转Ta的主页 · 2秒")))
        assertNotNull(tracker.unavailableNoteReason(listOf("关注", "粉丝 12", "获赞 34")))
        assertNotNull(tracker.unavailableNoteReason(listOf("仅作者关注的人可评论", "暂不支持发评")))
        assertNotNull(tracker.unavailableNoteReason(listOf("暂不支持发评")))
        assertNull(tracker.unavailableNoteReason(listOf("说点什么...", "点赞", "收藏")))
        assertTrue(tracker.isCommentPromptWait("说点什么"))
        assertTrue(tracker.isCommentPromptWait("\"说点什么\" 8"))
        assertFalse(tracker.isCommentPromptWait("发送"))
        assertTrue(tracker.looksLikeNoteDetail(listOf("说点什么...", "点赞", "收藏", "评论 1")))
        assertTrue(tracker.looksLikeNoteDetail(listOf("留下你的想法吧", "发送")))
        assertFalse(tracker.looksLikeNoteDetail(listOf("全部", "用户", "商品", "图片")))
        assertFalse(tracker.looksLikeNoteDetail(listOf("当前内容无法展示")))
        // Back with the skip hint leaves the note without counting a comment, and the card stays locked as visited.
        tracker.onAction(Action("back"), changed = false, majorChange = false, stepText = ListVisitTracker.SKIP_NOTE_HINT)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertEquals(0, tracker.completedCount)
        assertNotNull(tracker.guard(Action("tap", 500, 700), "打开笔记"))
    }

    @Test fun guardListTypeBlocksCommentTypingOnSearchListOnly() {
        val tracker = ListVisitTracker(targetCount = 1, commentPool = listOf("好"), searchKeyword = "露营")
        tracker.onAction(Action("type", text = "露营"), changed = true)
        tracker.onAction(Action("tap", 875, 65), changed = true)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertNull(tracker.guardListType("露营"))
        assertNotNull(tracker.guardListType("好"))
        tracker.onAction(Action("tap", 500, 700), changed = true)
        assertEquals(ListVisitTracker.Screen.DETAIL, tracker.screen)
        assertNull(tracker.guardListType("好"))
    }

    @Test fun staleOcrFilterTapsAreBlockedOnceFiltersAreApplied() {
        val tracker = ListVisitTracker(
            hasFilterTask = true,
            filterChips = listOf(
                ListVisitTracker.FilterChip("排序依据", "最新"),
                ListVisitTracker.FilterChip("笔记类型", "图文"),
            ),
        )
        tracker.onAction(Action("tap", 119, 138), changed = true, majorChange = true, stepText = "全部")
        assertEquals(ListVisitTracker.Screen.FILTERING, tracker.screen)
        tracker.onAction(Action("tap", 383, 242), changed = true, majorChange = true, stepText = "最新")
        // A stale OCR plan line for a chip already selected is rejected while another chip is still pending.
        assertNotNull(tracker.staleOcrTapReason("最新"))
        assertNull(tracker.staleOcrTapReason("图文"))
        tracker.onAction(Action("tap", 617, 403), changed = false, majorChange = false, stepText = "图文")
        tracker.onAction(Action("tap", 746, 788), changed = true, majorChange = true, stepText = "收起")
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertNotNull(tracker.staleOcrTapReason("全部"))
        assertNotNull(tracker.staleOcrTapReason("收起"))
        assertNotNull(tracker.staleOcrTapReason("最新"))
        assertNull(tracker.staleOcrTapReason("发送"))
    }

    @Test fun wantsFilterToggleIsTrueOnlyForPendingFilterToggleTapsOnTheList() {
        val tracker = ListVisitTracker(
            hasFilterTask = true,
            searchKeyword = "露营",
            filterChips = listOf(ListVisitTracker.FilterChip("排序依据", "最多点赞")),
        )
        // Still SEARCHING: not a list tap yet.
        assertFalse(tracker.wantsFilterToggle(Action("tap", 95, 124), "全部"))
        tracker.onAction(Action("type", text = "露营"), changed = true)
        tracker.onAction(Action("tap", 875, 65), changed = true) // confirm search -> LIST
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        // Redmi 60fa8d7f step 4: the scripted 全部≡ tap sits inside OCR list chrome (tabs row) but must go through.
        assertTrue(tracker.wantsFilterToggle(Action("tap", 95, 124), "TAP 全部 ≡ 展开筛选面板"))
        // A filter-option chip or a card is not the toggle.
        assertFalse(tracker.wantsFilterToggle(Action("tap", 617, 216), "最新"))
        assertFalse(tracker.wantsFilterToggle(Action("tap", 250, 600), "打开笔记"))
    }

    @Test fun blocksOpeningNotesFromPreviousKeywordTopicPageUntilTargetKeywordIsShown() {
        val tracker = ListVisitTracker(
            targetCount = 2,
            commentPool = listOf("好"),
            searchKeyword = "#上海爬山",
            scriptedFlow = true,
        )
        // The phone is still on the previous run's topic page (#露营装备推荐), not the target keyword.
        tracker.observeScreenTexts(listOf("搜索", "全部", "用户", "商品", "图片", "# 露营装备推荐", "第一篇笔记"))
        val blockedTap = tracker.guard(Action("tap", 250, 500), "点击搜索结果中的第一篇笔记封面")
        assertNotNull(blockedTap)
        assertTrue(blockedTap!!.startsWith(ListVisitTracker.SEARCH_TARGET_PREFIX))
        assertNotNull(tracker.guard(Action("tap", 250, 946), "点击底部 说点什么"))
        // Search-entry taps and typing the target keyword are still allowed.
        assertNull(tracker.guard(Action("tap", 922, 65), "点击右上角的搜索图标"))
        assertNull(tracker.guard(Action("type", text = "#上海爬山"), "在搜索框输入「#上海爬山」"))
        // A home-feed title mentioning the keyword without search chrome is not enough.
        tracker.observeScreenTexts(listOf("关注", "发现", "#上海爬山", "露营装备推荐"))
        assertNotNull(tracker.guard(Action("tap", 250, 500), "点击搜索结果中的第一篇笔记封面"))
        // Nor is a long note title on the old results page that merely mentions the target keyword.
        tracker.observeScreenTexts(listOf("搜索", "全部", "用户", "#上海爬山超详细攻略分享", "第一篇笔记"))
        assertNotNull(tracker.guard(Action("tap", 250, 500), "点击搜索结果中的第一篇笔记封面"))
        // Once the target keyword appears alongside search chrome, card taps are allowed again.
        tracker.observeScreenTexts(listOf("搜索", "全部", "用户", "# 上海爬山", "第一篇笔记"))
        assertNull(tracker.guard(Action("tap", 250, 500), "点击搜索结果中的第一篇笔记封面"))
    }

    @Test fun tapOnSearchHistoryChipConfirmsSearchInsteadOfOpeningFilterPanel() {
        val tracker = ListVisitTracker(
            targetCount = 5,
            commentPool = listOf("好"),
            searchKeyword = "北京攀岩",
            hasFilterTask = true,
            filterChips = listOf(ListVisitTracker.FilterChip("排序依据", "最多点赞")),
            scriptedFlow = true,
        )
        tracker.onAction(Action("tap", 928, 64), changed = true)
        // Redmi 9d7f5a99 step 4: the suggestion page's history chip 「北京攀岩」 sits inside the old 全部≡
        // rectangle (x 15..260, y 75..200) — the tap only runs the search, it does not open the filter panel.
        tracker.onAction(Action("tap", 148, 172), changed = true, majorChange = true,
            stepText = "2. Type '北京攀岩' in the search bar and search")
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertFalse(tracker.isFilterPanelConfirmed)
        // A real 全部≡ tap (named in the step) still opens the filter panel.
        tracker.onAction(Action("tap", 98, 124), changed = true, majorChange = true,
            stepText = "3. Tap the '全部 ≡' button to open the filter panel")
        assertEquals(ListVisitTracker.Screen.FILTERING, tracker.screen)
    }

    @Test fun sectionHeadingMentioningFilterDoesNotTurnHistoryChipTapIntoFilterPanel() {
        val tracker = ListVisitTracker(
            targetCount = 5,
            commentPool = listOf("好"),
            searchKeyword = "北京攀岩",
            hasFilterTask = true,
            filterChips = listOf(ListVisitTracker.FilterChip("排序依据", "最多点赞")),
            scriptedFlow = true,
        )
        tracker.onAction(Action("tap", 928, 64), changed = true, stepText = "1. 搜索准备与筛选")
        // Redmi c55c4d7c step 2: the plan heading 「1. 搜索准备与筛选」 mentions 筛选, but the tap is still the
        // suggestion page's history chip 「北京攀岩」 at (150,170) — it runs the search, it is not the filter toggle.
        tracker.onAction(Action("tap", 150, 170), changed = true, majorChange = true, stepText = "1. 搜索准备与筛选")
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertFalse(tracker.isFilterPanelConfirmed)
    }

    @Test fun runLoopRejectsPrematureDoneOnFirstFrameAndContinues() = runTest {
        val phone = MovingPhone(frameW = 1200, frameH = 2600)
        val ocr = object : Ocr {
            override suspend fun read(s: Shot): List<TextLine> = listOf(
                TextLine("发送", 820, 700, 880, 740),
            )
        }
        val brain = ScriptedBrain(
            typed = listOf("好棒"),
            doneJson,                               // Redmi 114eb7b1: DONE on the opening frame, 0/1 comments
            tapJson(280, 710, "打开笔记"),           // the re-ask after the rejected DONE
            tapJson(260, 930, "说点什么"),
            typeJson,
            typeJson,
            typeJson,
            typeJson,
            tapJson(75, 95, "左上角 < 返回"),
            doneJson,
        )
        val tracker = ListVisitTracker(targetCount = 1, commentPool = listOf("好棒"))
        val state = RunLoop(
            brain, phone, "xhs premature done", startHome = false, ocr = ocr, listTracker = tracker,
        ).run()
        assertEquals("done", state.status)
        assertTrue(brain.historiesSeen.any { it.contains(ListVisitTracker.EARLY_DONE_PREFIX) })
        assertEquals(listOf("tap 280,710", "tap 260,930", "type 好棒", "tap 850,720", "tap 75,95"), phone.did)
        assertEquals(1, state.steps.count { it.action == "done" })
    }

    @Test fun runLoopPausesInsteadOfFalseDoneWhenModelKeepsAnsweringDoneBeforeTarget() = runTest {
        val phone = MovingPhone(frameW = 1200, frameH = 2600)
        val helpCalls = mutableListOf<String>()
        val control = object : RunControl {
            override suspend fun help(reason: String, takingOver: Boolean): String {
                helpCalls += reason
                return "stop"
            }
        }
        val brain = object : Brain {
            override suspend fun plan(goal: String, image: String, runId: String, ask: Ask): String = "1. 评论"
            override suspend fun act(goal: String, image: String, plan: String, history: String, runId: String): ActResult =
                readAct(doneJson)
        }
        val tracker = ListVisitTracker(targetCount = 1, commentPool = listOf("好棒"))
        val state = RunLoop(
            brain, phone, "xhs insists done", startHome = false, control = control, listTracker = tracker,
        ).run()
        assertTrue(state.status != "done")
        assertEquals("needs", state.status)
        assertEquals(RunLoop.PREMATURE_DONE_HELP, state.message)
        assertTrue(state.answer.isBlank())
        assertTrue(helpCalls.contains(RunLoop.PREMATURE_DONE_HELP))
    }

    @Test fun blocksAlbumPickOutsideFirstThumbnailAndRejectsVideoPick() {
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("好棒"),
            requiresAlbumEmoji = true,
            albumEmojiPos = 1,
        )
        tracker.onAction(Action("tap", 500, 700), changed = true)
        tracker.onAction(Action("tap", 250, 946), changed = true, majorChange = true, stepText = "点 说点什么")
        tracker.onAction(Action("type", text = "好棒"), changed = true)
        tracker.onAction(Action("tap", 201, 528), changed = true, majorChange = true, stepText = "相册图标")
        assertEquals(ListVisitTracker.AlbumState.PICKING_IMAGE, tracker.albumState)
        assertTrue(tracker.isAlbumPickingUnpicked)
        // Redmi 22bd93d5 step 32: the third column's circle (a video thumbnail) is not the first image.
        val blocked = tracker.guard(Action("tap", 944, 162), stepText = "点击第1张缩略图右上角的空心圆圈")
        assertNotNull(blocked)
        assertTrue(blocked!!.startsWith(ListVisitTracker.ALBUM_FIRST_IMAGE_PREFIX))
        assertNotNull(tracker.guard(Action("tap", 614, 162), stepText = "点击第1张缩略图右上角的空心圆圈"))
        // The first thumbnail (top-left cell) is allowed.
        assertNull(tracker.guard(Action("tap", 284, 161), stepText = "点击第1张缩略图右上角的空心圆圈"))
        // A picked video thumbnail is undone: selection cleared, wrong spot returned, observation dropped.
        tracker.onAction(Action("tap", 944, 162), changed = true, stepText = "点击第1张缩略图右上角的空心圆圈")
        assertTrue(tracker.isAlbumPicked)
        assertEquals(ListVisitTracker.Spot(944, 162), tracker.albumPickSpot)
        assertEquals(ListVisitTracker.Spot(944, 162), tracker.rejectAlbumPick())
        assertFalse(tracker.isAlbumPicked)
        assertNull(tracker.rejectAlbumPick())
        assertNull(tracker.guard(Action("tap", 284, 161), stepText = "点击第1张缩略图右上角的空心圆圈"))
    }

    @Test fun runLoopTapsPhotosTabBeforeAlbumPickAndKeepsFirstImage() = runTest {
        val phone = MovingPhone(frameW = 1200, frameH = 2600)
        val ocr = object : Ocr {
            override suspend fun read(s: Shot): List<TextLine> = listOf(
                TextLine("照片", 620, 90, 680, 120),
                TextLine("最多支持9张图片", 380, 900, 620, 930),
            )
        }
        val brain = ScriptedBrain(
            typed = listOf("好棒"),
            tapJson(280, 710, "打开笔记"),
            tapJson(260, 930, "说点什么"),
            typeJson,
            tapJson(193, 528, "相册图标"),     // opens the album picker (全部 tab: photos and videos)
            tapJson(284, 161, "勾选第1张"),    // after the loop's own 照片-tab tap
            tapJson(875, 942, "完成(1)"),
            tapJson(875, 320, "发送"),
            tapJson(56, 70, "返回"),
            doneJson,
        )
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("好棒"),
            requiresAlbumEmoji = true,
            albumEmojiPos = 1,
        )
        val state = RunLoop(
            brain, phone, "xhs album photos tab", startHome = false, ocr = ocr, listTracker = tracker,
        ).run()
        assertEquals(state.message, "done", state.status)
        assertEquals(
            listOf(
                "tap 280,710",
                "tap 260,930",
                "type 好棒",
                "tap 193,528",
                "tap 650,105",  // the loop's own tap on the 「照片」 tab, OCR-located
                "tap 284,161",
                "tap 875,942",
                "tap 875,320",
                "tap 56,70",
            ),
            phone.did,
        )
        assertTrue(state.steps.any { it.text == ListVisitTracker.ALBUM_PHOTO_TAB_HINT })
    }

    @Test fun runLoopUndoesAlbumVideoPickAndPicksFirstImageAgain() = runTest {
        val phone = MovingPhone(frameW = 1200, frameH = 2600)
        val ocr = object : Ocr {
            private var videoOnce = true
            override suspend fun read(s: Shot): List<TextLine> =
                if (videoOnce && phone.did.lastOrNull() == "tap 284,161") {
                    videoOnce = false
                    listOf(TextLine("最多只能选择1个视频", 380, 900, 700, 930))
                } else {
                    emptyList()
                }
        }
        val brain = ScriptedBrain(
            typed = listOf("好棒"),
            tapJson(280, 710, "打开笔记"),
            tapJson(260, 930, "说点什么"),
            typeJson,
            tapJson(193, 528, "相册图标"),
            tapJson(284, 161, "勾选第1张"),    // this pick turns out to be a video thumbnail
            tapJson(284, 161, "勾选第1张"),    // picked again after the loop undid it
            tapJson(875, 942, "完成(1)"),
            tapJson(875, 320, "发送"),
            tapJson(56, 70, "返回"),
            doneJson,
        )
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("好棒"),
            requiresAlbumEmoji = true,
            albumEmojiPos = 1,
        )
        val state = RunLoop(
            brain, phone, "xhs album video undo", startHome = false, ocr = ocr, listTracker = tracker,
        ).run()
        assertEquals(state.message, "done", state.status)
        assertEquals(
            listOf(
                "tap 280,710",
                "tap 260,930",
                "type 好棒",
                "tap 193,528",
                "tap 284,161",
                "tap 284,161",  // the loop's undo tap unselects the video
                "tap 284,161",
                "tap 875,942",
                "tap 875,320",
                "tap 56,70",
            ),
            phone.did,
        )
        assertTrue(state.steps.any { it.text == ListVisitTracker.ALBUM_UNDO_PICK_HINT })
    }

    @Test fun replyFlowMatchesCustomersExcludesAuthorEmojiRepliedAndKeepsUnlimitedLimits() {
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("主评论"),
            replyCustomers = true,
            replyMappings = listOf(
                ListVisitTracker.ReplyMapping("求链接", listOf("回复一")),
                ListVisitTracker.ReplyMapping("多少钱", listOf("回复二")),
            ),
            replyMaxPerNote = 0,
            replyMaxScreens = 0,
            scriptedFlow = true,
        )
        markMainCommentSent(tracker)
        assertEquals(1, tracker.completedCount)
        assertEquals(ListVisitTracker.ReplyStage.OPEN_COMMENTS, tracker.replyStage)
        assertTrue(tracker.promptSection().contains("打开评论区"))
        assertTrue(tracker.guardDone()!!.startsWith(ListVisitTracker.REPLY_PENDING_PREFIX))
        assertTrue(tracker.guard(Action("type"), "回复")!!.startsWith(ListVisitTracker.REPLY_PENDING_PREFIX))
        assertTrue(tracker.guard(Action("tap", 50, 75), "点击左上角返回")!!.startsWith(ListVisitTracker.REPLY_PENDING_PREFIX))

        val comments = listOf(
            line("共 5 条评论", 20, 120, 150),
            line("作者", 80, 520, 40, 24),
            line("求链接哪里买", 100, 570, 200), // author comment -> skipped by author badge above
            line("@求链接", 100, 650, 120), // pure @ mention -> skipped
            line("随便看看", 100, 730, 150), // no mapping keyword -> skipped
            line("多少钱呀", 100, 810, 150),
        )
        tracker.observeScreenLines(comments)
        assertEquals(ListVisitTracker.ReplyStage.BROWSING, tracker.replyStage)
        assertEquals(1, tracker.replyScreens)
        assertEquals("多少钱呀", tracker.targetComment)
        assertNull(tracker.replyStopReason())
        assertTrue(tracker.promptSection().contains("多少钱呀"))

        // Tapping a reply entry opens the reply input sheet (placeholder has 「回复 @」).
        tracker.observeScreenTexts(listOf("回复 @用户A", "发送"))
        assertEquals(ListVisitTracker.ReplyStage.COMPOSING, tracker.replyStage)
        assertTrue(tracker.isReplySheetOpen)
        assertNull(tracker.guard(Action("type"), "回复"))
        assertTrue(
            tracker.guard(Action("tap", 889, 520), "点击红色发送按钮")!!
                .startsWith(ListVisitTracker.REPLY_NEED_TYPE_PREFIX),
        )
        assertNull(tracker.guard(Action("tap", 50, 75), "返回")) // back corner closes the reply input sheet

        // Typing a reply never changes the main comment count or target progress.
        tracker.onAction(Action("type", text = "回复一"), changed = true)
        assertEquals(1, tracker.completedCount)
        assertTrue(tracker.guard(Action("type"), "回复")!!.startsWith(ListVisitTracker.REPLY_TYPED_PREFIX))

        val postSend = listOf(
            line("共 5 条评论", 20, 120, 150),
            line("多少钱呀", 100, 650, 150),
            line("求链接私信", 100, 730, 200),
            line("回复", 100, 780, 50, 24),
        )
        tracker.observeScreenLines(postSend)
        tracker.onAction(Action("tap", 889, 520), changed = true, majorChange = true, stepText = "点击红色发送按钮")
        assertEquals(ListVisitTracker.ReplyStage.BROWSING, tracker.replyStage)
        assertEquals(1, tracker.repliesForNote)
        assertEquals(1, tracker.repliesInRun)
        assertEquals(listOf("多少钱呀"), tracker.repliedCommentTexts)
        assertEquals("求链接私信", tracker.targetComment) // already-replied text is skipped; next match picked
        assertNull(tracker.replyStopReason())

        // A second reply is allowed because maxPerNote=0 means unlimited.
        tracker.observeScreenTexts(listOf("回复 @用户B", "发送"))
        assertEquals(ListVisitTracker.ReplyStage.COMPOSING, tracker.replyStage)
        tracker.onAction(Action("type", text = "回复二"), changed = true)
        assertEquals(1, tracker.completedCount)
        val secondPostSend = listOf(
            line("共 5 条评论", 20, 120, 150),
            line("没有更多评论", 100, 800),
        )
        tracker.observeScreenLines(secondPostSend)
        tracker.onAction(Action("tap", 889, 520), changed = true, majorChange = true, stepText = "点击红色发送按钮")
        assertEquals(ListVisitTracker.ReplyStage.BROWSING, tracker.replyStage)
        assertEquals(2, tracker.repliesForNote)
        assertEquals(2, tracker.repliesInRun)
        assertEquals(1, tracker.completedCount)
        assertNull(tracker.targetComment)
        assertEquals("已到评论区底部或无可回复评论", tracker.replyStopReason())
        tracker.finishReplyBrowsing()
        assertEquals(ListVisitTracker.ReplyStage.FINISHING, tracker.replyStage)
        assertNull(tracker.guardDone())
        assertTrue(tracker.promptSection().contains("回复一级评论阶段已结束"))
    }

    @Test fun replySkipsSameTargetWhenOcrMisreadsOneCharacterAfterReply() {
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("主评论"),
            replyCustomers = true,
            replyMappings = listOf(
                ListVisitTracker.ReplyMapping("老师", listOf("老师这边可以帮你留意～")),
                ListVisitTracker.ReplyMapping("二开", listOf("二开有消息第一时间通知你～")),
            ),
            replyMaxPerNote = 0,
            replyMaxScreens = 0,
            scriptedFlow = true,
        )
        markMainCommentSent(tracker)
        tracker.observeScreenLines(
            listOf(
                line("共 10 条评论", 20, 120, 150),
                line("老师你几排呀这个", 100, 430, 250),
                line("二开什么时候呀", 100, 620, 220),
                line("回复", 100, 670, 50, 24),
            ),
        )
        assertEquals("老师你几排呀这个", tracker.targetComment)
        tracker.observeScreenTexts(listOf("回复 @小值钱77", "发送"))
        tracker.onAction(Action("type", text = "老师这边可以帮你留意～"), changed = true)
        // Redmi 0847defc step 14: after replying, ML Kit read 「呀」 as 「吁」 on the next frame.
        tracker.observeScreenLines(
            listOf(
                line("共 11 条评论", 20, 120, 150),
                line("老师你几排吁这个", 100, 180, 250),
                line("二开什么时候呀", 100, 620, 220),
                line("回复", 100, 670, 50, 24),
            ),
        )
        tracker.onAction(Action("tap", 889, 520), changed = true, majorChange = true, stepText = "点击红色发送按钮")
        assertEquals(1, tracker.repliesForNote)
        assertEquals(1, tracker.repliedCommentTexts.size)
        assertEquals("二开什么时候呀", tracker.targetComment)
    }

    @Test fun replySkipsOwnCommentAndRepliedTargetAcrossOcrVariants() {
        val main = "薛之谦昆明演唱会期待住了！"
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf(main),
            replyCustomers = true,
            replyMappings = listOf(
                ListVisitTracker.ReplyMapping("老师", listOf("老师这边可以帮你留意～")),
                ListVisitTracker.ReplyMapping("二开", listOf("二开有消息第一时间通知你～")),
                ListVisitTracker.ReplyMapping("三开", listOf("三开有消息第一时间同步你～")),
            ),
            replyMaxPerNote = 0,
            replyMaxScreens = 0,
            scriptedFlow = true,
        )
        markMainCommentSent(tracker, main)
        tracker.observeScreenLines(
            listOf(
                line("共 13 条评论", 20, 120, 150),
                line("小红书6B26C2B4", 80, 300, 150, 24),
                line(main, 100, 330, 250),
                line("刚刚 四川 回复", 100, 370, 150, 24),
                line("小值钱77", 80, 500, 120, 24),
                line("老师你几排呀这个", 100, 530, 250),
                line("3天前 广东 回复", 100, 570, 150, 24),
                line("二开什么时候呀", 100, 650, 220),
                line("三开什么时候呀", 100, 730, 220),
            ),
        )
        assertEquals("老师你几排呀这个", tracker.targetComment)
        tracker.observeScreenTexts(listOf("回复 @小值钱77", "发送"))
        tracker.onAction(Action("type", text = "老师这边可以帮你留意～"), changed = true)
        // Redmi 56264e8d: after replying and swiping, OCR read the older own main comment with two errors and the
        // replied target with a third variant; both must be skipped without conflating 二开 with 三开.
        tracker.observeScreenLines(
            listOf(
                line("共 14 条评论", 20, 120, 150),
                line("老师你几持排呀这个", 100, 180, 250),
                line("3天前 广东 回复", 100, 220, 150, 24),
                line("薛之谦嫌昆明濱唱会期待住了!", 100, 500, 280),
                line("6分钟前 四川 回复", 100, 540, 150, 24),
                line("二开什么时候呀", 100, 650, 220),
                line("三开什么时候呀", 100, 730, 220),
            ),
        )
        tracker.onAction(Action("tap", 889, 520), changed = true, majorChange = true, stepText = "点击红色发送按钮")
        assertEquals(1, tracker.repliesForNote)
        assertEquals("二开什么时候呀", tracker.targetComment)

        tracker.observeScreenTexts(listOf("回复 @用户B", "发送"))
        tracker.onAction(Action("type", text = "二开有消息第一时间通知你～"), changed = true)
        tracker.observeScreenLines(
            listOf(
                line("共 15 条评论", 20, 120, 150),
                line("二开什么时候呀", 100, 180, 220),
                line("3天前 广东 回复", 100, 220, 150, 24),
                line("三开什么时候呀", 100, 300, 220),
                line("3天前 广东 回复", 100, 340, 150, 24),
            ),
        )
        tracker.onAction(Action("tap", 889, 520), changed = true, majorChange = true, stepText = "点击红色发送按钮")
        assertEquals(2, tracker.repliesForNote)
        assertEquals("三开什么时候呀", tracker.targetComment)
    }

    @Test fun replyRestoresMatchedTargetWhenOcrBrieflyMissesReplySheet() {
        val target = "充电宝如果不是3c的能带吗?"
        val other = "主播,充电宝有容量限定吗(2w毫安的能不能带)"
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("主评论"),
            replyCustomers = true,
            replyMappings = listOf(
                ListVisitTracker.ReplyMapping("能带", listOf("能带的话可以私信我～", "想一起进场可以私信我～")),
            ),
            replyMaxPerNote = 0,
            replyMaxScreens = 0,
            scriptedFlow = true,
        )
        markMainCommentSent(tracker)
        tracker.observeScreenLines(
            listOf(
                line("共 27 条评论", 20, 120, 150),
                line("弥小弥", 80, 800, 120, 24),
                line(target, 100, 830, 280),
                line("12-21 云南 回复", 100, 870, 180, 24),
                line(other, 100, 930, 320),
                line("12-21 云南 回复", 100, 970, 180, 24),
            ),
        )
        assertEquals(target, tracker.targetComment)
        // Redmi step 109-110: while the reply sheet is open, OCR misses its placeholder/send text for one frame;
        // the candidate scan sees only the dimmed list and clears currentTargetComment.
        tracker.observeScreenLines(
            listOf(
                line("共 27 条评论", 20, 120, 150),
                line("有成功带入拍立得的友友吗", 100, 500, 250),
            ),
        )
        assertNull(tracker.targetComment)
        // Next frame OCR recognizes the reply sheet; the remembered target is restored for tracking/dedupe.
        tracker.observeScreenTexts(listOf("回复 @弥小弥:", "发送"))
        assertEquals(ListVisitTracker.ReplyStage.COMPOSING, tracker.replyStage)
        assertEquals(target, tracker.targetComment)
        tracker.onAction(Action("type", text = "能带的话可以私信我～"), changed = true)
        tracker.observeScreenLines(
            listOf(
                line("共 28 条评论", 20, 120, 150),
                line(target, 100, 800, 280),
                line("12-21 云南 回复", 100, 840, 180, 24),
                line(other, 100, 900, 320),
                line("12-21 云南 回复", 100, 940, 180, 24),
            ),
        )
        tracker.onAction(Action("tap", 893, 528), changed = true, majorChange = true, stepText = "点击红色发送按钮")
        assertEquals(ListVisitTracker.ReplyStage.BROWSING, tracker.replyStage)
        assertEquals(1, tracker.repliesForNote)
        assertEquals(listOf(target), tracker.repliedCommentTexts)
        assertEquals(other, tracker.targetComment)
    }

    @Test fun replyBlocksModelTypingIntoReplySheetWithNoMatchedTarget() {
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("主评论"),
            replyCustomers = true,
            replyMappings = listOf(ListVisitTracker.ReplyMapping("老师", listOf("老师这边可以帮你留意～"))),
            replyMaxPerNote = 0,
            replyMaxScreens = 0,
            scriptedFlow = true,
        )
        markMainCommentSent(tracker)
        tracker.observeScreenLines(
            listOf(
                line("共 5 条评论", 20, 120, 150),
                line("普通评论", 100, 500, 180),
                line("12-21 云南 回复", 100, 540, 180, 24),
            ),
        )
        assertNull(tracker.targetComment)
        tracker.observeScreenTexts(listOf("回复 @弥小弥:", "发送"))
        assertEquals(ListVisitTracker.ReplyStage.COMPOSING, tracker.replyStage)
        assertNull(tracker.targetComment)
        // Model-opened reply sheet with no matched target must not accept typing (would send an unrecorded reply).
        val blocked = tracker.guard(Action("type"), "回复")
        assertNotNull(blocked)
        assertTrue(blocked!!.startsWith(ListVisitTracker.REPLY_PENDING_PREFIX))

        // Closing the sheet and tapping a real target still replies once with the right mapping.
        tracker.onAction(Action("back"), changed = true, majorChange = true, stepText = "返回")
        assertEquals(ListVisitTracker.ReplyStage.BROWSING, tracker.replyStage)
        tracker.observeScreenLines(
            listOf(
                line("共 5 条评论", 20, 120, 150),
                line("老师能帮忙吗", 100, 500, 200),
                line("12-21 云南 回复", 100, 540, 180, 24),
            ),
        )
        assertEquals("老师能帮忙吗", tracker.targetComment)
    }

    @Test fun replySkipsAllWrappedLinesOfSameCommentAfterReplying() {
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("主评论"),
            replyCustomers = true,
            replyMappings = listOf(
                ListVisitTracker.ReplyMapping("能带", listOf("能带的话可以私信我～")),
                ListVisitTracker.ReplyMapping("老师", listOf("老师这边可以帮你留意～")),
            ),
            replyMaxPerNote = 0,
            replyMaxScreens = 0,
            scriptedFlow = true,
        )
        markMainCommentSent(tracker)
        val lines = listOf(
            line("共 240 条评论", 20, 120, 150),
            line("开无轨列车的青提", 84, 596, 180, 24),
            line("这个荧光棒能带吗是很久之前dsp的手灯了，怕不", 84, 640, 420, 28),
            line("能带", 84, 674, 80, 28),
            line("3天前 云南 回复", 84, 716, 180, 24),
            line("老师能帮忙吗", 84, 800, 180, 28),
            line("3天前 云南 回复", 84, 844, 180, 24),
        )
        tracker.observeScreenLines(lines)
        assertEquals("这个荧光棒能带吗是很久之前dsp的手灯了，怕不", tracker.targetComment)
        tracker.observeScreenTexts(listOf("回复 @开无轨列车的青提:", "发送"))
        assertEquals(ListVisitTracker.ReplyStage.COMPOSING, tracker.replyStage)
        tracker.onAction(Action("type", text = "能带的话可以私信我～"), changed = true)
        tracker.observeScreenLines(lines)
        tracker.onAction(Action("tap", 893, 528), changed = true, majorChange = true, stepText = "点击红色发送按钮")
        assertEquals(1, tracker.repliesForNote)
        assertTrue(tracker.repliedCommentTexts.contains("这个荧光棒能带吗是很久之前dsp的手灯了，怕不能带"))
        assertTrue(tracker.repliedCommentTexts.contains("这个荧光棒能带吗是很久之前dsp的手灯了，怕不"))
        // Redmi 8d75233e: both wrapped fragment lines matched 能带, so the second line was replied to again.
        assertEquals("老师能帮忙吗", tracker.targetComment)
        tracker.observeScreenLines(
            listOf(
                line("共 240 条评论", 20, 120, 150),
                line("这个荧光棒能带吗是很久之前dsp的手灯了，怕不", 84, 400, 420, 28),
                line("3天前 云南 回复", 84, 440, 180, 24),
            ),
        )
        assertNull(tracker.targetComment)
    }

    @Test fun discardCurrentTargetMarksOcrLineHandledWithoutCountingReply() {
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("主评论"),
            replyCustomers = true,
            replyMappings = listOf(ListVisitTracker.ReplyMapping("唱", listOf("想听现场可以私信我～"))),
            replyMaxPerNote = 0,
            replyMaxScreens = 0,
            scriptedFlow = true,
        )
        markMainCommentSent(tracker)
        val lines = listOf(
            line("共 39 条评论", 20, 120, 150),
            line("薛之谦万兽之王巡回演唱会", 100, 400, 260),
        )
        tracker.observeScreenLines(lines)
        assertEquals("薛之谦万兽之王巡回演唱会", tracker.targetComment)
        tracker.discardCurrentTarget()
        assertEquals(0, tracker.repliesForNote)
        assertNull(tracker.targetComment)
        tracker.observeScreenLines(lines)
        assertNull(tracker.targetComment)
        assertEquals(0, tracker.repliesForNote)
    }

    @Test fun replySkipsLongCommentAcrossMultipleOcrMisreads() {
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("主评论"),
            replyCustomers = true,
            replyMappings = listOf(ListVisitTracker.ReplyMapping("求", listOf("求票可以私信我聊聊～"))),
            replyMaxPerNote = 0,
            replyMaxScreens = 0,
            scriptedFlow = true,
        )
        markMainCommentSent(tracker)
        val frame0 = listOf(
            line("共 27 条评论", 20, 120, 150),
            line("有设有27号d区26a下和26b下的呀,求求求艷參", 100, 500, 360),
            line("3天前 云南 回复", 100, 540, 180, 24),
        )
        tracker.observeScreenLines(frame0)
        assertEquals("有设有27号d区26a下和26b下的呀,求求求艷參", tracker.targetComment)
        tracker.observeScreenTexts(listOf("回复 @用户A:", "发送"))
        tracker.onAction(Action("type", text = "求票可以私信我聊聊～"), changed = true)
        tracker.observeScreenLines(frame0)
        tracker.onAction(Action("tap", 893, 528), changed = true, majorChange = true, stepText = "点击红色发送按钮")
        assertEquals(1, tracker.repliesForNote)
        // Redmi db1d9a5e: swiping re-read the same long comment with three different OCR variants.
        tracker.observeScreenLines(
            listOf(
                line("共 28 条评论", 20, 120, 150),
                line("有没设有27号d区26a下和26b下的吁,求求求熱總", 100, 300, 360),
                line("3天前 云南 回复", 100, 340, 180, 24),
                line("有设有27号d区26a下和26b下的吁,求求求廳8", 100, 420, 360),
                line("3天前 云南 回复", 100, 460, 180, 24),
            ),
        )
        assertNull(tracker.targetComment)
    }

    @Test fun replyDoesNotTreatMetaRowAndNextAtMentionCommentAsReplyInput() {
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("主评论"),
            replyCustomers = true,
            replyMappings = listOf(ListVisitTracker.ReplyMapping("老师", listOf("老师这边可以帮你留意～"))),
            replyMaxPerNote = 0,
            replyMaxScreens = 0,
            scriptedFlow = true,
        )
        markMainCommentSent(tracker)
        tracker.observeScreenLines(
            listOf(
                line("共 12 条评论", 20, 120, 150),
                line("老师这边可以帮你留意～", 125, 400, 220),
                line("刚刚 四川 回复", 125, 440, 160, 24),
                line("画不圆的圈", 84, 520, 120, 24),
                line("哇哇哇", 84, 550, 100),
                line("5小时前 云南 回复", 84, 590, 170, 24),
                line("Luvletter", 84, 640, 120, 24),
                line("@难道我不是一个温良的入吗 绿绿的是哪首", 84, 670, 300),
                line("5小时前 江苏 回复", 84, 710, 170, 24),
            ),
            540,
            1170,
        )
        assertEquals(ListVisitTracker.ReplyStage.BROWSING, tracker.replyStage)
        assertFalse(tracker.isReplySheetOpen)
        assertNull(tracker.targetComment)
        assertTrue(tracker.guard(Action("back"), "返回")!!.startsWith(ListVisitTracker.REPLY_PENDING_PREFIX))
        // A real reply sheet placeholder still switches to COMPOSING.
        tracker.observeScreenTexts(listOf("回复 @Luvletter:", "发送"))
        assertEquals(ListVisitTracker.ReplyStage.COMPOSING, tracker.replyStage)
        assertTrue(tracker.isReplySheetOpen)
    }

    @Test fun replySkipsLongCommentWhenOcrMisreadsDifferentCharactersOnNextFrame() {
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("主评论"),
            replyCustomers = true,
            replyMappings = listOf(ListVisitTracker.ReplyMapping("老师", listOf("老师这边可以帮你留意～"))),
            replyMaxPerNote = 0,
            replyMaxScreens = 0,
            scriptedFlow = true,
        )
        markMainCommentSent(tracker)
        val frame0 = listOf(
            line("共 155 条评论", 20, 120, 150),
            line("好帅呵薛老师,帅哥就是要穿西裝啊啊啊么", 100, 500, 360),
            line("昨天 下午1:51 湖北 回复", 100, 540, 200, 24),
        )
        tracker.observeScreenLines(frame0)
        assertEquals("好帅呵薛老师,帅哥就是要穿西裝啊啊啊么", tracker.targetComment)
        tracker.observeScreenTexts(listOf("回复 @用户A:", "发送"))
        tracker.onAction(Action("type", text = "老师这边可以帮你留意～"), changed = true)
        tracker.observeScreenLines(frame0)
        tracker.onAction(Action("tap", 893, 528), changed = true, majorChange = true, stepText = "点击红色发送按钮")
        assertEquals(1, tracker.repliesForNote)
        // Redmi 655f631b: four OCR misreads on the next frame were still the same replied comment.
        tracker.observeScreenLines(
            listOf(
                line("共 156 条评论", 20, 120, 150),
                line("9好帅啊薛老师,帅哥就是要穿西装啊啊啊鱼", 100, 300, 360),
                line("昨天 下午1:51 湖北 回复", 100, 340, 200, 24),
                line("老师内眼这么近吗k区第一排好爽", 100, 420, 360),
                line("昨天 下午1:51 湖北 回复", 100, 460, 200, 24),
            ),
        )
        assertEquals("老师内眼这么近吗k区第一排好爽", tracker.targetComment)
        tracker.observeScreenTexts(listOf("回复 @用户B:", "发送"))
        tracker.onAction(Action("type", text = "老师这边可以帮你留意～"), changed = true)
        tracker.observeScreenLines(
            listOf(
                line("共 157 条评论", 20, 120, 150),
                line("老师肉眼这么近吗 配第一排好爽", 100, 300, 360),
                line("昨天 下午1:51 湖北 回复", 100, 340, 200, 24),
            ),
        )
        tracker.onAction(Action("tap", 893, 528), changed = true, majorChange = true, stepText = "点击红色发送按钮")
        assertEquals(2, tracker.repliesForNote)
        assertNull(tracker.targetComment)
    }

    @Test fun replyIgnoresSuggestionHeaderAndKeepsBottomReachedAfterBounceSwipe() {
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("主评论"),
            replyCustomers = true,
            replyMappings = listOf(ListVisitTracker.ReplyMapping("唱", listOf("非常好"))),
            replyMaxPerNote = 0,
            replyMaxScreens = 0,
            scriptedFlow = true,
        )
        markMainCommentSent(tracker)
        tracker.observeScreenLines(
            listOf(
                line("共 192 条评论", 20, 120, 150),
                line("大家都在搜：薛之谦演唱会最强粉丝", 100, 360, 300),
                line("4天前 江苏 回复", 100, 410, 180, 24),
                line("到底了", 200, 900, 80, 24),
            ),
            540,
            1170,
        )
        assertNull(tracker.targetComment)
        // XHS overscroll keeps changing pixels at the bottom; the marker must keep the stop state.
        tracker.onAction(Action("swipe", direction = "up"), changed = true, majorChange = true)
        assertEquals("已到评论区底部或无可回复评论", tracker.replyStopReason())
    }

    @Test fun replyMaxScreensStopsAtLimitAndZeroMeansUnlimitedUntilBottom() {
        val limited = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("主评论"),
            replyCustomers = true,
            replyMappings = listOf(ListVisitTracker.ReplyMapping("求链接", listOf("回复"))),
            replyMaxPerNote = 0,
            replyMaxScreens = 1,
            scriptedFlow = true,
        )
        markMainCommentSent(limited)
        limited.observeScreenLines(
            listOf(
                line("共 2 条评论", 20, 120, 150),
                line("普通评论一", 100, 500, 180),
                line("回复", 100, 560, 50, 24),
            ),
        )
        assertEquals(ListVisitTracker.ReplyStage.BROWSING, limited.replyStage)
        assertEquals(1, limited.replyScreens)
        assertNull(limited.targetComment)
        assertEquals("达到最多浏览评论屏数", limited.replyStopReason())

        val unlimited = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("主评论"),
            replyCustomers = true,
            replyMappings = listOf(ListVisitTracker.ReplyMapping("求链接", listOf("回复"))),
            replyMaxPerNote = 0,
            replyMaxScreens = 0,
            scriptedFlow = true,
        )
        markMainCommentSent(unlimited)
        unlimited.observeScreenLines(
            listOf(
                line("共 2 条评论", 20, 120, 150),
                line("普通评论一", 100, 500, 180),
                line("回复", 100, 560, 50, 24),
            ),
        )
        assertEquals(ListVisitTracker.ReplyStage.BROWSING, unlimited.replyStage)
        assertEquals(1, unlimited.replyScreens)
        assertNull(unlimited.replyStopReason())
        unlimited.onAction(Action("swipe", direction = "up"), changed = true)
        assertEquals(2, unlimited.replyScreens)
        assertNull(unlimited.replyStopReason())
        unlimited.onAction(Action("swipe", direction = "up"), changed = false)
        assertEquals("已到评论区底部或无可回复评论", unlimited.replyStopReason())
    }

    @Test fun replyFlowSkipsOwnMainCommentAndNestedIndentedReplies() {
        val main = "请问这套装备链接能分享一下吗？"
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf(main),
            replyCustomers = true,
            replyMappings = listOf(
                ListVisitTracker.ReplyMapping("链接", listOf("泛链接回复")),
                ListVisitTracker.ReplyMapping("求链接", listOf("精准回复A", "精准回复B")),
            ),
            replyMaxPerNote = 1,
            replyMaxScreens = 3,
            scriptedFlow = true,
        )
        markMainCommentSent(tracker, main)
        val lines = listOf(
            line("共 4 条评论", 20, 120, 150),
            line("请问这套装备链接能分享一下吗？", 80, 420, 260, 30), // our own main comment
            line("刚刚 四川 回复", 80, 470, 160, 24),
            line("楼中楼用户 求链接", 130, 540, 220, 30), // nested reply, indented
            line("刚刚 四川 回复", 130, 590, 160, 24),
            line("顶层普通评论", 80, 640, 180, 30),
            line("回复", 80, 690, 50, 24),
            line("顶层 求链接吗", 80, 760, 180, 30),
            line("回复", 80, 810, 50, 24),
        )
        tracker.observeScreenLines(lines, width = 540, height = 1000)
        assertEquals(ListVisitTracker.ReplyStage.BROWSING, tracker.replyStage)
        assertEquals("顶层 求链接吗", tracker.targetComment)
    }

    @Test fun replyDetectsCommentSectionFromReplyMetaRowsWhenHeaderIsMisread() {
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("主评论"),
            replyCustomers = true,
            replyMappings = listOf(ListVisitTracker.ReplyMapping("帐篷", listOf("回复一", "回复二"))),
            replyMaxPerNote = 1,
            replyMaxScreens = 3,
            scriptedFlow = true,
        )
        markMainCommentSent(tracker)
        tracker.observeScreenLines(
            listOf(
                line("共 95 条评伦", 20, 120, 150), // OCR misread of 评论
                line("哈哈哈321 浪漫吗", 80, 450, 180),
                line("12-20 浙江 回复", 80, 500, 160, 24),
                line("Boneless 没有气垫行吗", 80, 600, 200),
                line("7天前 浙江 回复", 80, 650, 160, 24),
                line("冰麒灵 这帐篷三胞胎啊", 80, 720, 200),
                line("12-19 浙江 回复", 80, 770, 160, 24),
            ),
        )
        assertEquals(ListVisitTracker.ReplyStage.BROWSING, tracker.replyStage)
        assertEquals(1, tracker.replyScreens)
        assertEquals("冰麒灵 这帐篷三胞胎啊", tracker.targetComment)
    }

    @Test fun replyKeywordModePicksRandomMappingReplyAndSkipsUnmappedComments() {
        var pickedFrom: List<String>? = null
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("主评论"),
            replyCustomers = true,
            replyMappings = listOf(
                ListVisitTracker.ReplyMapping("链接", listOf("泛链接回复")),
                ListVisitTracker.ReplyMapping("求链接", listOf("精准回复A", "精准回复B")),
                ListVisitTracker.ReplyMapping("多少钱", listOf("价格回复A", "价格回复B")),
            ),
            replyPicker = { replies ->
                pickedFrom = replies
                replies.last()
            },
            replyMaxPerNote = 1,
            replyMaxScreens = 3,
            scriptedFlow = true,
        )
        // Longest matching keyword wins (求链接 over 链接); no matching keyword -> null.
        assertEquals("精准回复B", tracker.nextReplyForComment("求链接哪里买"))
        assertEquals(listOf("精准回复A", "精准回复B"), pickedFrom)
        assertEquals("价格回复B", tracker.nextReplyForComment("这个多少钱"))
        assertNull(tracker.nextReplyForComment("只是普通评论"))

        markMainCommentSent(tracker)
        tracker.observeScreenLines(
            listOf(
                line("共 3 条评论", 20, 120, 150),
                line("问问这个", 100, 430, 180),
                line("回复", 100, 480, 50, 24),
                line("求链接哪里买", 100, 530, 200),
                line("回复", 100, 580, 50, 24),
            ),
        )
        // 「问问这个」 has no mapping keyword, so it is skipped.
        assertEquals("求链接哪里买", tracker.targetComment)
        tracker.observeScreenTexts(listOf("回复 @用户A", "发送"))
        assertEquals(ListVisitTracker.ReplyStage.COMPOSING, tracker.replyStage)
        assertNull(tracker.guard(Action("type"), "输入关键字匹配回复"))
        val scripted = tracker.takeScripted()
        assertEquals(ListVisitTracker.Scripted.Type("精准回复B", reply = true), scripted)
        assertTrue(tracker.promptSection().contains("关键字匹配"))
        assertTrue(tracker.promptSection().contains("求链接"))
        tracker.onAction(Action("type", text = "精准回复B"), changed = true)
        assertTrue(tracker.promptSection().contains("回复已输入"))
        assertNull(tracker.takeScripted()) // SEND_TEXT not learned yet -> model taps Send
        tracker.onAction(Action("tap", 889, 520), changed = true, majorChange = true, stepText = "点击红色发送按钮")
        assertEquals(ListVisitTracker.ReplyStage.FINISHING, tracker.replyStage)
        assertEquals(1, tracker.repliesForNote)
        assertEquals(1, tracker.completedCount)
    }
}
