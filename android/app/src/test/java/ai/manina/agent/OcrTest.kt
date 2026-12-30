package ai.manina.agent

import ai.manina.agent.act.Action
import ai.manina.agent.act.ActResult
import ai.manina.agent.act.readAct
import ai.manina.agent.api.Ask
import ai.manina.agent.capture.Shot
import ai.manina.agent.ocr.Lists
import ai.manina.agent.ocr.Ocr
import ai.manina.agent.ocr.OcrStep
import ai.manina.agent.ocr.TapText
import ai.manina.agent.ocr.TextLine
import ai.manina.agent.ocr.countApprox
import ai.manina.agent.ocr.norm
import ai.manina.agent.run.Brain
import ai.manina.agent.run.ListVisitTracker
import ai.manina.agent.run.OcrRunner
import ai.manina.agent.run.Phone
import ai.manina.agent.run.RunControl
import ai.manina.agent.run.RunLoop
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrTest {
    private fun line(text: String, x: Int, y: Int, w: Int = 100, h: Int = 30) = TextLine(text, x, y, x + w, y + h)

    /** A phone whose screen is a list of screens (OCR lines); taps, swipes and back move between them. */
    private class Screens(var at: String, val map: Map<String, List<TextLine>>, val moves: (String, String) -> String) : Phone, Ocr {
        val did = mutableListOf<String>()
        private val levels = mutableMapOf<String, Int>()
        override suspend fun shot(): Shot {
            val l = levels.getOrPut(at) { (levels.size + 1) * 60 }
            return Shot("img", 540, 1000, 1080, 2000, 0, ByteArray(Shot.THUMB_W * Shot.THUMB_H) { l.toByte() }, ByteArray(0))
        }
        override suspend fun read(s: Shot) = map[at].orEmpty()
        private fun go(what: String) { did += what; at = moves(at, what) }
        override suspend fun tap(s: Shot, x: Double, y: Double, what: String) = go("tap ${x.toInt()} ${y.toInt()}")
        override suspend fun swipe(s: Shot, direction: String) = go("swipe $direction")
        override suspend fun back() = go("back")
        override suspend fun home() = go("home")
        override suspend fun type(text: String) = go("type $text")
        override suspend fun erase(count: Int) = go("erase $count")
        override suspend fun open(app: String): Boolean { go("open $app"); return true }
        override fun isInstalled(app: String) = false
        override suspend fun reset() {}
    }

    @Test fun parsesSteps() {
        assertEquals(OcrStep.Tap("删除"), OcrStep.parse("3. tap \"删除\""))
        assertEquals(OcrStep.Tap("Wi-Fi"), OcrStep.parse("点击「Wi-Fi」"))
        assertEquals(OcrStep.Tap("Don't allow"), OcrStep.parse("tap \"Don't allow\""))
        assertNull(OcrStep.parse("点WLAN"))
        assertNull(OcrStep.parse("tap the Settings icon"))
        assertEquals(OcrStep.Wait("支付成功", false, 5.0), OcrStep.parse("wait \"支付成功\""))
        assertEquals(OcrStep.Wait("加载中", true, 20.0), OcrStep.parse("wait gone \"加载中\" 20"))
        assertEquals(OcrStep.Wait("x", false, 90.0), OcrStep.parse("wait \"x\" 600"))
        assertEquals(OcrStep.Wait("加载中", true, 5.0), OcrStep.parse("等待「加载中」消失"))
        assertNull(OcrStep.parse("wait"))
        assertEquals(OcrStep.Each("已完成", "店名, 金额", 20, "查看更多"),
            OcrStep.parse("each \"已完成\" read \"店名, 金额\" max 20 open \"查看更多\""))
        assertEquals(OcrStep.Each("¥*", "金额", 10), OcrStep.parse("each \"¥*\" read \"金额\""))
        assertEquals(300, (OcrStep.parse("each \"a\" read \"b\" max 9999") as OcrStep.Each).max)
        assertNull(OcrStep.parse("each \"已完成\""))
        assertEquals(OcrStep.Collect("订单", 20), OcrStep.parse("collect 订单 (max 20)"))
        assertEquals(OcrStep.Collect("the services", null), OcrStep.parse("collect \"the services\""))
    }

    @Test fun findsWords() {
        val lines = listOf(line("删除", 100, 100), line("删除全部", 100, 300, 200), line("确认删除", 300, 500))
        assertEquals(TapText.Found.At(150.0, 115.0), TapText.find("删除", lines, 540, 1000)) // the exact line wins
        assertEquals(TapText.Found.None, TapText.find("发送", lines, 540, 1000))
        assertTrue(TapText.find("全部", listOf(line("全部", 0, 0), line("查看全部", 0, 100)), 540, 1000) is TapText.Found.At)
        assertTrue(TapText.find("x", listOf(line("x", 0, 0), line("X", 0, 100)), 540, 1000) is TapText.Found.Several)
        // inside a longer line: the words' share of its width
        assertEquals(TapText.Found.At(175.0, 15.0), TapText.find("设置", listOf(line("打开设置", 100, 0)), 540, 1000))
        // a branch in brackets the screen leaves out; full-width folded
        assertTrue(TapText.find("示例餐厅(中心店)", listOf(line("示例餐厅", 0, 0)), 540, 1000) is TapText.Found.At)
        assertEquals("abc12", norm("ＡＢＣ 1-2"))
        // a tab label at the foot: aimed up at its icon
        val tab = TapText.find("订单", listOf(line("订单", 0, 960, 100, 20)), 540, 1000) as TapText.Found.At
        assertEquals(940.0, tab.y, 0.01)
        // OPPO ColorOS ML Kit misreads: 「搜索」 read as 「搜投素」; one edit still hits the button centre
        val fuzzy = TapText.find("搜索", listOf(line("搜投素", 400, 70)), 540, 1000) as TapText.Found.At
        assertEquals(450.0, fuzzy.x, 0.01)
        assertEquals(85.0, fuzzy.y, 0.01)
        // an unrelated line stays unmatched
        assertEquals(TapText.Found.None, TapText.find("搜索", listOf(line("推荐清单", 0, 200)), 540, 1000))
    }

    @Test fun keepsSoftKeyboardSearchKeyTapAtKeyCenter() {
        // OPPO PAAM00 (ColorOS 10 + Sogou, run d76ae0cb): the green 搜索 key sits at y≈955‰; the bottom-tab aim-up
        // moved the OCR tap 1.5 line heights up onto the ⌫ key, deleting one character on every tap.
        val kb = listOf(
            line("qwertyuiop", 20, 820, 460, 30),
            line("asdfghjkl", 40, 880, 420, 30),
            line("zxcvbnm", 90, 940, 360, 30),
            line("搜索", 460, 1070, 70, 40),
        )
        val at = TapText.find("搜索", kb, 540, 1140) as TapText.Found.At
        assertEquals(495.0, at.x, 0.01)
        assertEquals(1090.0, at.y, 0.01)
        // Without a keyboard the bottom tab aim-up still applies to a short label at the screen's foot.
        val tab = TapText.find("搜索", listOf(line("搜索", 460, 1070, 70, 40)), 540, 1140) as TapText.Found.At
        assertEquals(1030.0, tab.y, 0.01)
    }

    @Test fun mergesDuplicateOcrBoxesForOneControl() {
        // Xiaomi M2102J2SC: ML Kit reported the filter chip 「未看过」 twice on overlapping boxes at the same spot.
        val dup = TapText.find("未看过", listOf(line("未看过", 282, 636, 96, 36), line("未看过", 285, 639, 93, 33)), 540, 1170)
        assertTrue(dup is TapText.Found.At)
        assertEquals(330.0, (dup as TapText.Found.At).x, 1.0)
        // two separate controls with the same label still need the model
        assertTrue(TapText.find("未看过", listOf(line("未看过", 282, 436, 96, 36), line("未看过", 282, 636, 96, 36)), 540, 1170) is TapText.Found.Several)
    }

    @Test fun picksFilterChipByRowOptionOrderWhenOcrReadsNeighbourAsSameWords() {
        // Redmi M2102J2SC: ML Kit read 「已看过」 as 「未看过」, so 未看过 appeared at 207 (已看过) and 332 (未看过).
        val lines = listOf(
            line("不限", 30, 620, 50, 30),
            line("未看过", 180, 620, 54, 30),
            line("未看过", 305, 620, 54, 30),
            line("已关注", 430, 620, 50, 30),
        )
        val spots = listOf(TapText.Found.At(207.0, 635.0), TapText.Found.At(332.0, 635.0))
        val picked = ListVisitTracker.pickFilterChipSpot("搜索范围", "未看过", spots, lines)
        assertEquals(332.0, picked!!.x, 0.01)
        // a row that does not match the known option layout is left to the model
        assertNull(ListVisitTracker.pickFilterChipSpot("搜索范围", "未看过", spots, lines.take(3)))
        assertNull(ListVisitTracker.pickFilterChipSpot("未知维度", "未看过", spots, lines))
    }

    @Test fun cardsAndRows() {
        val lines = listOf(
            line("示例餐厅", 10, 200), line("已完成", 300, 200), line("¥75.4", 10, 240),
            line("咖啡店", 10, 500), line("已完成", 300, 500), line("￥ 20", 10, 540),
            line("已完成", 300, 950), // under the band: cut off
        )
        val cards = Lists.cards("已完成", lines, 540, 1000)
        assertEquals(2, cards.size)
        assertEquals(350.0, cards[0].x, 0.01)
        assertTrue(cards[0].key.startsWith("已完成|示例餐厅"))
        assertEquals(listOf(10.0 + 50, 10.0 + 50), Lists.cards("¥*", lines, 540, 1000).map { it.x })
        assertEquals(cards[1], Lists.next(cards, setOf(cards[0].key)))
        assertEquals(listOf("示例餐厅  已完成", "¥75.4", "咖啡店  已完成", "￥ 20"), Lists.rows(lines, 1000))
    }

    @Test fun waitsAndTimesOut() = runTest {
        var t = 0L
        val shown = Screens("a", mapOf("b" to listOf(line("支付成功", 100, 400)))) { s, _ -> s }
        var reads = 0
        val ocr = object : Ocr { override suspend fun read(s: Shot) = if (++reads >= 3) shown.map["b"]!! else emptyList() }
        val r = OcrRunner(shown, ocr, clock = { t.also { t += 800 } })
        val ok = r.wait(OcrStep.Wait("支付成功", false, 5.0))
        assertTrue(ok.ok)
        val never = OcrRunner(shown, object : Ocr { override suspend fun read(s: Shot) = emptyList<TextLine>() }, clock = { t.also { t += 1000 } })
        val late = never.wait(OcrStep.Wait("支付成功", false, 3.0))
        assertFalse(late.ok)
        assertTrue(late.line, late.line.contains("did not show after 3 s"))
    }

    @Test fun collectsUntilTheListStops() = runTest {
        val pages = mapOf(
            "p1" to listOf(line("订单 A", 0, 200), line("订单 B", 0, 400)),
            "p2" to listOf(line("订单 B", 0, 200), line("订单 C", 0, 400)),
        )
        val phone = Screens("p1", pages) { s, m -> if (m == "swipe up" && s == "p1") "p2" else s }
        val r = OcrRunner(phone, phone, settleMs = 0)
        val o = r.collect(OcrStep.Collect("订单", null))
        assertEquals(listOf("订单 A", "订单 B", "订单 C"), r.notebook)
        assertTrue(o.listDone)
        assertTrue(o.line, o.line.contains("stopped moving"))
        val first = OcrRunner(Screens("p1", pages) { s, _ -> s }, object : Ocr { override suspend fun read(s: Shot) = pages["p1"]!! }, settleMs = 0)
        assertTrue(first.collect(OcrStep.Collect("订单", 1)).line.contains("the number asked for"))
        assertEquals(1, first.notebook.size)
    }

    @Test fun eachOpensReadsAndGoesBack() = runTest {
        val list = listOf(line("店 A", 0, 200), line("已完成", 300, 200), line("店 B", 0, 500), line("已完成", 300, 500))
        val pages = mapOf("list" to list, "A" to listOf(line("店 A 详情", 0, 300)), "B" to listOf(line("店 B 详情", 0, 300)))
        val phone = Screens("list", pages) { s, m ->
            when {
                s == "list" && m == "tap 350 215" -> "A"
                s == "list" && m == "tap 350 515" -> "B"
                m == "back" -> "list"
                else -> s
            }
        }
        val r = OcrRunner(phone, phone, settleMs = 0)
        val o = r.each(OcrStep.Each("已完成", "店名", 10))
        assertEquals(listOf("店 A 详情", "店 B 详情"), r.notebook)
        assertEquals(2, o.added)
        assertTrue(o.ok && o.listDone)
        assertFalse(r.each(OcrStep.Each("删除", "x", 10)).ok) // words that delete are never tapped through
    }

    private class OneBrain(val answers: MutableList<String>) : Brain {
        val asks = mutableListOf<String>()
        override suspend fun plan(goal: String, image: String, runId: String, ask: Ask): String { asks += ask.kind; return "" }
        override suspend fun act(goal: String, image: String, plan: String, history: String, runId: String): ActResult = readAct(answers.removeAt(0))
    }

    /** tap "WLAN" in an intent's steps: tapped where OCR read it, not at the model's point. */
    @Test fun runLoopTapsTheWords() = runTest {
        val phone = Screens("s", mapOf("s" to listOf(line("WLAN", 100, 300)))) { _, m -> m }
        val brain = OneBrain(mutableListOf(
            """{"op":"TAP","op_prob":0.9,"step":"step 1","step_text":"tap \"WLAN\"","point":{"x":10,"y":10},"present_prob":0.9}""",
            """{"op":"DONE","op_prob":0.9,"step":"done"}""",
        ))
        val s = RunLoop(brain, phone, "打开WLAN", steps = "tap \"WLAN\"", ocr = phone).run()
        assertEquals("done", s.status)
        assertEquals("tap 150 315", phone.did.first())
    }

    /**
     * OPPO ColorOS mouse-pointer mode: the black cursor arrow sits over 「搜索」 so on-device OCR returns None and
     * the actor defers with WAIT. The loop asks once more for the model's own coordinates and taps there instead of
     * waiting forever.
     */
    @Test fun runLoopFallsBackToModelTapWhenOcrMissesPlanLine() = runTest {
        val phone = Screens("s", emptyMap()) { _, m -> m }
        val brain = OneBrain(mutableListOf(
            """{"op":"WAIT","op_prob":0.9,"step":"tap \"搜索\"","step_text":"tap \"搜索\""}""",
            """{"op":"TAP","op_prob":0.9,"step":"tap \"搜索\"","step_text":"tap \"搜索\"","point":{"x":486,"y":80},"present_prob":0.9}""",
            """{"op":"DONE","op_prob":0.9,"step":"done"}""",
        ))
        val s = RunLoop(brain, phone, "搜索装备", steps = "tap \"搜索\"", ocr = phone).run()
        assertEquals("done", s.status)
        assertEquals(listOf("tap 486 80"), phone.did)
        assertTrue(s.steps.any { it.action == "tap" })
    }

    /** wait "X" that never shows: the person is asked (no planner here), never a silent loop. */
    @Test fun runLoopWaitTimeoutAsks() = runTest {
        val phone = Screens("s", emptyMap()) { s, _ -> s }
        val brain = OneBrain(mutableListOf("""{"op":"WAIT","op_prob":0.9,"step":"step 1","step_text":"wait \"成功\" 1"}"""))
        var asked = ""
        val control = object : RunControl { override suspend fun help(reason: String, takingOver: Boolean): String { asked = reason; return "stop" } }
        val s = RunLoop(brain, phone, "g", steps = "wait \"成功\" 1", control = control, ocr = phone).run()
        assertEquals("needs", s.status)
        assertTrue(asked, asked.contains("did not show"))
        assertEquals("wait", s.steps.last().action)
    }

    @Test fun countsApproximateRepeatedPaste() {
        val text = "太实用了，先收藏起来周末去试试！"
        assertEquals(1, countApprox(text, text))
        assertEquals(2, countApprox("$text$text", text))
        // ML Kit misreads one glyph of one copy: still counted as two
        assertEquals(2, countApprox("${text}太实用了，先收藏起来周末去试拭！", text))
        assertEquals(1, countApprox("太实用了，先收藏起来周末去试试！", text))
        assertEquals(0, countApprox("这里没有任何相同的话", text))
    }

    /**
     * OPPO dead note: tapping a card shows 「当前内容无法展示」 then auto-jumps to the author's profile; the plan's
     * `wait "说点什么"` used to time out and hand back to the person. The loop stops the wait, asks the model to tap
     * the visible '<' back arrow (hardware Back is not mapped on ColorOS), and when the model echoes the same wait
     * line on the list it re-asks the model instead of waiting on the wrong screen.
     */
    @Test fun runLoopSkipsUnavailableNoteAndReturnsToList() = runTest {
        // No comment target: this scenario ends with the model's DONE once the dead note is skipped.
        val tracker = ListVisitTracker(targetCount = 0, commentPool = listOf("好"), searchKeyword = "")
        tracker.onAction(Action("tap", 500, 700), changed = true) // LIST -> DETAIL
        val dead = listOf(line("当前内容无法展示", 150, 400, 300), line("跳转Ta的主页 · 2秒", 100, 470, 350))
        val phone = Screens("detail", mapOf("detail" to dead, "list" to emptyList())) { s, m ->
            if (m.startsWith("tap ") || m == "back") "list" else s
        }
        val brain = OneBrain(mutableListOf(
            """{"op":"WAIT","op_prob":0.9,"step":"s","step_text":"wait \"说点什么\" 8"}""",
            """{"op":"TAP","op_prob":0.9,"step":"s","step_text":"点击左上角的返回箭头","point":{"x":48,"y":60},"present_prob":0.9}""",
            """{"op":"WAIT","op_prob":0.9,"step":"s","step_text":"wait \"说点什么\" 8"}""",
            """{"op":"DONE","op_prob":0.9,"step":"done","answer":"ok"}""",
        ))
        val state = RunLoop(
            brain, phone, "g", steps = "wait \"说点什么\" 8",
            ocr = phone, listTracker = tracker, startHome = false,
        ).run()
        assertEquals("done", state.status)
        assertEquals(listOf("tap 48 60"), phone.did)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertEquals(0, tracker.completedCount)
        assertTrue(state.steps.any { it.action == "tap" && it.value.contains("跳过不可评论笔记") })
    }

    /**
     * Redmi run 2cc7e960: a note whose author restricts comments shows 「仅作者关注的人可评论」 and 「暂不支持发评」;
     * the model used to wait and hand back (needs). Skip it automatically with '<' without commenting.
     */
    @Test fun runLoopAutoSkipsNoteRestrictedToFollowedUsersWithoutCommenting() = runTest {
        val tracker = ListVisitTracker(targetCount = 0, commentPool = listOf("好"), searchKeyword = "")
        tracker.onAction(Action("tap", 500, 700), changed = true) // LIST -> DETAIL
        val restricted = listOf(
            line("仅作者关注的人可评论", 100, 900, 300),
            line("暂不支持发评", 30, 950, 120),
            line("返回", 20, 60, 60),
        )
        val phone = Screens("detail", mapOf("detail" to restricted, "list" to emptyList())) { s, m ->
            if (m.startsWith("tap ") || m == "back") "list" else s
        }
        val brain = OneBrain(mutableListOf(
            """{"op":"DONE","op_prob":0.9,"step":"done","answer":"ok"}""",
        ))
        val state = RunLoop(
            brain, phone, "g", steps = "打开笔记并评论",
            ocr = phone, listTracker = tracker, startHome = false,
        ).run()
        assertEquals("done", state.status)
        assertEquals(listOf("tap 50 75"), phone.did)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertEquals(0, tracker.completedCount)
        assertTrue(state.steps.any { it.action == "tap" && it.text == ListVisitTracker.SKIP_NOTE_HINT })
        assertTrue("no comment may be typed or sent on a restricted note", state.steps.none { it.action == "type" })
    }

    /**
     * ColorOS does not map Esc to Back: the note stays open even if an unrelated toast/overlay changed the frame.
     * The loop reports that Back as "screen did NOT change" (OCR still sees the note detail) so the model taps '<'.
     */
    @Test fun runLoopReportsBackAsUnchangedWhileNoteDetailRemains() = runTest {
        val tracker = ListVisitTracker(targetCount = 1, commentPool = listOf("好"), searchKeyword = "")
        tracker.onAction(Action("tap", 500, 700), changed = true) // LIST -> DETAIL
        tracker.onAction(Action("type", text = "好"), changed = true) // commented, then sent (sheet closed)
        tracker.onAction(Action("tap", 885, 484), changed = true, majorChange = true, stepText = "tap 发送")
        val detail = listOf(line("说点什么...", 100, 950, 200))
        val phone = Screens("detail1", mapOf("detail1" to detail, "detail2" to detail, "list" to emptyList())) { s, m ->
            when {
                m == "back" -> "detail2" // Back didn't leave the note, but the frame still changed (toast/overlay)
                m.startsWith("tap ") -> "list"
                else -> s
            }
        }
        val histories = mutableListOf<String>()
        val answers = ArrayDeque(mutableListOf(
            readAct("""{"op":"BACK","op_prob":0.9,"step":"返回"}"""),
            readAct("""{"op":"TAP","op_prob":0.9,"step":"s","step_text":"点击左上角 < 返回列表","point":{"x":50,"y":75},"present_prob":0.9}"""),
            readAct("""{"op":"DONE","op_prob":0.9,"step":"done","answer":"ok"}"""),
        ))
        val brain = object : Brain {
            override suspend fun plan(goal: String, image: String, runId: String, ask: Ask): String = ""
            override suspend fun act(goal: String, image: String, plan: String, history: String, runId: String): ActResult {
                histories += history
                return answers.removeFirst()
            }
        }
        val state = RunLoop(brain, phone, "g", steps = "返回", ocr = phone, listTracker = tracker, startHome = false).run()
        assertEquals("done", state.status)
        assertEquals(listOf("back", "tap 50 75"), phone.did)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertTrue(histories[1], histories[1].contains("\"action\": \"back\"} -> screen did NOT change"))
    }

    /** A preset run retries a transient "offscreen"/"lost" model reply instead of pausing for a person. */
    @Test fun runLoopRetriesTransientOffscreenReplyInPresetFlow() = runTest {
        // No comment target: this scenario only covers the transient offscreen retry before the model's DONE.
        val tracker = ListVisitTracker(targetCount = 0, commentPool = listOf("好"), searchKeyword = "")
        val phone = Screens("s", emptyMap()) { s, _ -> s }
        val brain = OneBrain(mutableListOf(
            """{"op":"TAP","op_prob":0.9,"step":"s","step_text":"点击卡片","point":{"x":300,"y":600},"present_prob":0.1}""",
            """{"op":"DONE","op_prob":0.9,"step":"done","answer":"ok"}""",
        ))
        val state = RunLoop(brain, phone, "g", steps = "x", ocr = phone, listTracker = tracker, startHome = false).run()
        assertEquals("done", state.status)
        assertTrue(state.steps.any { it.action == "wait" })
    }

    /** The IME's candidate strip mirrors the clipboard text below the input box; that must not count as a 2nd copy. */
    @Test fun runLoopKeepsSingleCommentMirroredByImeSuggestion() = runTest {
        val text = "太实用了，先收藏起来周末去试试！"
        val tracker = ListVisitTracker(targetCount = 1, commentPool = listOf(text), searchKeyword = "", scriptedFlow = true)
        tracker.onAction(Action("tap", 500, 700), changed = true) // LIST -> DETAIL
        tracker.onAction(Action("tap", 212, 962), changed = true) // open the comment sheet
        assertTrue(tracker.isCommentSheetOpen)
        val pages = mapOf(
            "detail" to emptyList<TextLine>(),
            "typed" to listOf(
                line(text, 20, 520, 800),                    // comment input box (cy 535 of 1000)
                line("来自剪贴板", 10, 700, 120),             // IME toolbar
                line(text, 20, 760, 800),                    // IME candidate strip mirroring the clipboard
            ),
        )
        val phone = Screens("detail", pages) { s, m -> if (m.startsWith("type ")) "typed" else s }
        val brain = OneBrain(mutableListOf("""{"op":"DONE","op_prob":0.9,"step":"done","answer":"ok"}"""))
        val state = RunLoop(brain, phone, "g", steps = "输入评论", ocr = phone, listTracker = tracker, startHome = false).run()
        assertEquals("done", state.status)
        assertEquals(listOf("type $text"), phone.did)
    }

    /** OPPO Sogou IME pasted a comment twice; the loop trims the trailing copy with backspaces before moving on. */
    @Test fun runLoopErasesSecondCopyOfDoublePastedComment() = runTest {
        val text = "太实用了，先收藏起来周末去试试！"
        val n = text.codePointCount(0, text.length)
        val tracker = ListVisitTracker(targetCount = 1, commentPool = listOf(text), searchKeyword = "", scriptedFlow = true)
        tracker.onAction(Action("tap", 500, 700), changed = true) // LIST -> DETAIL
        tracker.onAction(Action("tap", 212, 962), changed = true) // open the comment sheet
        assertTrue(tracker.isCommentSheetOpen)
        val pages = mapOf(
            "detail" to emptyList<TextLine>(),
            "typed" to listOf(line("$text$text", 20, 520, 800)),
            "repaired" to listOf(line(text, 20, 520, 800)),
        )
        val phone = Screens("detail", pages) { s, m ->
            when {
                m.startsWith("type ") -> "typed"
                m.startsWith("erase ") -> "repaired"
                else -> s
            }
        }
        val brain = OneBrain(mutableListOf("""{"op":"DONE","op_prob":0.9,"step":"done","answer":"ok"}"""))
        val state = RunLoop(brain, phone, "g", steps = "输入评论", ocr = phone, listTracker = tracker, startHome = false).run()
        assertEquals("done", state.status)
        assertEquals(listOf("type $text", "erase $n"), phone.did)
    }

    /**
     * Reply-to-target-customers flow: after the main comment is sent, the loop opens the comment section, OCR finds
     * a comment matching the include keywords, taps its reply entry, types the fixed reply pool text, sends it, then
     * closes the comment section and returns to the list. Replies never count toward the main comment target.
     */
    @Test fun runLoopRepliesToTargetCustomerCommentAfterMainCommentAndContinues() = runTest {
        val replyText = "感谢留言，我私信你～"
        val tracker = ListVisitTracker(
            targetCount = 1,
            commentPool = listOf("主评论"),
            replyCustomers = true,
            replyMappings = listOf(
                ListVisitTracker.ReplyMapping("求链接", listOf(replyText)),
                ListVisitTracker.ReplyMapping("多少钱", listOf("另一种回复")),
            ),
            replyMaxPerNote = 1,
            replyMaxScreens = 3,
            scriptedFlow = true,
        )
        // Main comment already sent successfully -> reply sub-flow starts in OPEN_COMMENTS.
        tracker.onAction(Action("tap", 500, 700), changed = true)
        tracker.onAction(Action("tap", 200, 946), changed = true)
        tracker.onAction(Action("type", text = "主评论"), changed = true)
        tracker.onAction(Action("tap", 889, 520), changed = true, majorChange = true, stepText = "点击红色发送按钮")
        assertEquals(ListVisitTracker.ReplyStage.OPEN_COMMENTS, tracker.replyStage)
        assertEquals(1, tracker.completedCount)

        val pages = mapOf(
            "detail" to listOf(line("说点什么...", 100, 950, 200)),
            "comments" to listOf(
                line("共 3 条评论", 20, 120, 150),
                line("用户B 路过看看", 80, 450, 200, 30),
                line("回复", 80, 500, 50, 24),
                line("楼中楼用户 求链接", 130, 540, 220, 30), // indented nested reply -> never reply
                line("刚刚 四川 回复", 130, 590, 160, 24),
                line("用户A 求链接，多少钱", 80, 640, 260, 30),
                line("刚刚 四川 回复", 80, 690, 160, 24), // merged meta row: reply link sits at its end
            ),
            "reply" to listOf(
                line("回复 @用户A", 50, 880, 200, 30),
                line("发送", 430, 880, 60, 30),
            ),
            "typed" to listOf(
                line(replyText, 50, 520, 300, 30),
                line("发送", 430, 520, 60, 30),
            ),
            "comments_after" to listOf(
                line("共 3 条评论", 20, 120, 150),
                line("用户A 求链接，多少钱", 80, 640, 260, 30),
                line("刚刚 四川 回复", 80, 690, 160, 24),
            ),
            "detail2" to listOf(line("说点什么...", 100, 950, 200)),
            "list" to emptyList(),
        )
        val phone = Screens("detail", pages) { s, m ->
            when {
                s == "detail" && m == "tap 486 940" -> "comments"
                s == "comments" && m == "tap 220 702" -> "reply"
                s == "reply" && m.startsWith("type ") -> "typed"
                s == "typed" && m == "tap 450 535" -> "comments_after"
                s == "comments_after" && m == "tap 500 120" -> "detail2"
                s == "detail2" && m == "tap 50 75" -> "list"
                else -> s
            }
        }
        val brain = OneBrain(mutableListOf(
            """{"op":"TAP","op_prob":0.9,"step":"s","step_text":"点击底部右侧评论气泡图标打开评论区","point":{"x":486,"y":940},"present_prob":0.9}""",
            """{"op":"TAP","op_prob":0.9,"step":"s","step_text":"点击红色发送按钮发送回复","point":{"x":450,"y":535},"present_prob":0.9}""",
            """{"op":"TAP","op_prob":0.9,"step":"s","step_text":"点击空白处收起评论区","point":{"x":500,"y":120},"present_prob":0.9}""",
            """{"op":"TAP","op_prob":0.9,"step":"s","step_text":"点击左上角 < 返回列表","point":{"x":50,"y":75},"present_prob":0.9}""",
        ))
        val state = RunLoop(
            brain, phone, "g", steps = "打开笔记并评论",
            ocr = phone, listTracker = tracker, startHome = false,
        ).run()
        assertEquals(state.message, "done", state.status)
        assertEquals(
            listOf(
                "tap 486 940",       // model opens the comment section
                "tap 220 702",       // loop taps the 回复 substring of the target comment's merged meta row
                "type $replyText",   // loop scripts the fixed reply template
                "tap 450 535",       // model taps the red Send button for the reply
                "tap 500 120",       // model closes the comment section
                "tap 50 75",         // model taps '<' back to the list
            ),
            phone.did,
        )
        assertEquals(1, tracker.completedCount) // replies do not count toward comment_count
        assertEquals(1, tracker.repliesInRun)
        assertEquals(listOf("用户A 求链接，多少钱"), tracker.repliedCommentTexts)
        assertEquals(ListVisitTracker.ReplyStage.FINISHING, tracker.replyStage)
        assertEquals(ListVisitTracker.Screen.LIST, tracker.screen)
        assertTrue(state.steps.any { it.action == "tap" && it.text.contains("TAP 回复一级评论") })
        assertTrue(state.steps.any { it.action == "type" && it.text == "TYPE 关键字匹配回复" })
    }
}
