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

        override suspend fun plan(goal: String, image: String, runId: String, ask: Ask): String =
            if (ask.kind == "type") typeQueue.removeAt(0) else "1. 依次评论并翻页"

        override suspend fun act(goal: String, image: String, plan: String, history: String, runId: String): ActResult {
            actCalls++
            goalsSeen += goal
            historiesSeen += history
            return readAct(actQueue.removeAt(0))
        }
    }

    private fun tapJson(x: Int, y: Int, stepText: String = "tap") =
        """{"op":"TAP","op_prob":0.95,"step":"s","step_text":"$stepText","point":{"x":$x,"y":$y},"present_prob":0.95}"""

    private val typeJson = """{"op":"TYPE","op_prob":0.95,"step":"s","step_text":"type comment"}"""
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
            listTracker = ListVisitTracker.forPresetGoal(rendered.goal),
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
}
