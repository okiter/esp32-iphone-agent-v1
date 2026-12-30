// One task on this phone: the planner writes the steps, Manina's /act picks each action from the screen, the board
// does it. A port of the Manina CLI's internal/run (run.go, do.go), itself the web Playground's loop; keep them in step.
// Differences: no time-wheel setter (it needs uiautomator); the planner's one-line alarm/timer times go to the clock
// app's editor (ClockLine.kt), other wheels are the act model's,
// unattended only (a step only a person can do replans once, then ends as "needs"). An intent's recorded steps and
// scripts run first (ScriptRun.kt); Look ahead is LookAhead.kt.
package ai.manina.agent.run

import ai.manina.agent.act.AUTO_MIN_OP_PROB
import ai.manina.agent.act.Action
import ai.manina.agent.act.ActResult
import ai.manina.agent.act.Decision
import ai.manina.agent.act.appFromStep
import ai.manina.agent.act.decide
import ai.manina.agent.act.formatPlan
import ai.manina.agent.act.historyLine
import ai.manina.agent.act.historyText
import ai.manina.agent.act.lastStepDone
import ai.manina.agent.act.shouldReplan
import ai.manina.agent.act.tapAction
import ai.manina.agent.act.textFromStep
import ai.manina.agent.api.ApiError
import ai.manina.agent.api.Ask
import ai.manina.agent.board.HidCommands
import ai.manina.agent.capture.SecureScreen
import ai.manina.agent.capture.Shot
import ai.manina.agent.ocr.Ocr
import ai.manina.agent.ocr.OcrStep
import ai.manina.agent.ocr.TapText
import ai.manina.agent.ocr.TextLine
import ai.manina.agent.ocr.countApprox
import ai.manina.agent.ocr.norm
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import java.util.UUID

/** The planner and /act, as the loop uses them (ApiClient; a fake in tests). */
class RunLoop(
    internal val brain: Brain,
    internal val phone: Phone,
    private val goal: String,
    /** The person's own steps, one per line (a saved intent); empty: the planner writes them. */
    steps: String = "",
    /** The CLI's default: tasks take 3-10 steps, so 100 is 10x the longest; it ends as max_steps, never silently. */
    private val maxSteps: Int = DEFAULT_MAX_STEPS,
    private val update: (RunState) -> Unit = {},
    internal val trace: (n: Int, s: Shot) -> Unit = { _, _ -> },
    internal val control: RunControl = object : RunControl {},
    private val askMode: ai.manina.agent.data.AskMode = ai.manina.agent.data.AskMode.Payments,
    /** What Manina remembers that fits this goal (MemoryStore.promptSection), for the planner only. */
    private val memory: String = "",
    /** The earlier runs this one follows up on (FollowUp.context), for the planner only. */
    private val context: String = "",
    /** Where REMEMBER and LEARN go (iOS AgentLoop+Memory); null: they are refused. */
    private val notes: ai.manina.agent.files.RunMemory? = null,
    /** On-device OCR for the plan lines the app runs itself (tap "X", wait "X", each, collect); null: none. */
    ocr: Ocr? = null,
    /** Saves a list's result (title, Markdown) where the person finds it; the path, or null when not saved. */
    private val saveResult: (title: String, text: String) -> String? = { _, _ -> null },
    /** A saved plan (PlanCache): the first round skips the planner, which still replans when stuck. */
    cachedPlan: String = "",
    /** A saved intent's recorded steps, done first without the model while the screen matches (Replay). */
    private val recorded: List<ReplayStep> = emptyList(),
    /** The intent's Repeat until and its rounds (ScriptRun). */
    private val until: String? = null,
    private val maxLoops: Int = ScriptRun.DEFAULT_LOOPS,
    /** The yes/no look of Repeat until (own model's planner); null: asked of /act. */
    internal val judge: Looker? = null,
    /** Puts text on the clipboard (a script's `write`); null: not available. */
    internal val copy: (suspend (String) -> Boolean)? = null,
    /** Settings › Look ahead: the next look goes once the screen is nearly still, checked against a fresh frame after. */
    private val lookAhead: Boolean = false,
    /** RECORD runs (Record.kt): the reader model that copies the plan's RECORD fields off each screen; null: no RECORD. */
    private val reader: Looker? = null,
    /** The planner model that checks the records before the first done (RecordAudit); null: no check. */
    private val auditor: Looker? = null,
    private val ocrForRecord: Ocr? = ocr,
    /** Human-like pacing for parameterized fixed business intents; null keeps standard SETTLE_MS / lookAhead. */
    private val pacer: HumanPacer? = null,
    /** Go Home before step 1; false when the caller already launched the target app from the foreground. */
    private val startHome: Boolean = true,
    /** Device-local learned coordinate store for adaptive shortcut acceleration across completed runs. */
    private val coordStore: LearnedCoordStore? = null,
    /** Stable intent key scoping learned coordinates per device + resolution + intent. */
    private val coordIntentKey: String = "",
    /** Runtime memory ledger & anti-revisit guard for multi-item list-detail preset loops; auto-enabled with [pacer]. */
    internal val listTracker: ListVisitTracker? = if (pacer != null) {
        ListVisitTracker.forPresetGoal(goal, coordStore = coordStore, coordIntentKey = coordIntentKey)
    } else null,
) {
    companion object {
        const val DEFAULT_MAX_STEPS = 100
        const val SETTLE_MS = 700L
        /** Extra wait after launching an app: a cold start on an older phone takes well over SETTLE_MS. */
        const val OPEN_MS = 1500L
        const val LIMIT = "limit"
        /** The help reason while the board is being reconnected (no answer is asked for). */
        const val RECOVER = "recover"
        const val STEER = "steer"
        /** A record the RECORD reader kept (n 0: no frame of its own). */
        const val RECORD = "RECORD"
        /** A done held back by the record check: what it found. */
        const val AUDIT = "audit"
        /** Ops that move nothing on screen: memory and look-ups. */
        private val KEPT = setOf("REMEMBER", "LEARN", "TOOL", "GUIDE")
        /** A recorded step done without the model. */
        const val REPLAY = "REPLAY"
        /** A help reason that asks the person to allow a tap (PayGuard): "confirm: money|irreversible:<label>". */
        const val CONFIRM = "confirm: "
        /** Help asked because the app on screen limits the run (RateLimit): "app_limit: <the app's words>". */
        const val APP_LIMIT = "app_limit: "
        /** Manina moving to the background after the person used it mid-run, before the next frame. */
        const val LEAVE_MS = 900L
        const val TYPE_HELP = "type the text"
        const val OPEN_HELP = "open the app"
        /** Help reason when the model keeps answering DONE while a tracked preset's comment target is unreached. */
        const val PREMATURE_DONE_HELP = "评论目标还没完成，模型却反复要求结束"
        /** Help reason when the model keeps answering DONE while target-customer replies are still pending. */
        const val REPLY_DONE_HELP = "一级评论回复还没完成，模型却反复要求结束"
        /** Top share of the screen treated as the comment input box (below it: the IME candidate strip/keyboard). */
        private const val PASTE_BOX_BAND = 0.62
        /** Top share of the screen where the album picker's tab row (全部 / 视频 / 照片 / 实况图) sits. */
        private const val ALBUM_TAB_BAND = 0.2
        /** Bottom-bar words of product-promotion notes, whose detail page replaces the comment bar with a shop card. */
        private val PROMO_BAR_MARKERS = listOf("购买同款", "进店逛逛", "立即购买", "去购买", "同款", "商品")
        /** Share of the screen height below which the product-promotion shop bar sits. */
        private const val PROMO_BAR_BAND = 0.75
        /** OCR words on Xiaohongshu's AI-summary 「问一问」 page opened from an AI 总结 card on the list. */
        private val AI_SUMMARY_PAGE_MARKERS = listOf("问一问", "ai总结", "ai 总结", "真实经验生成", "接着问点什么")
        /** OCR words inside the inline AI 总结 card on the search results list (not a note card). */
        private val AI_SUMMARY_CARD_MARKERS = listOf("ai总结", "ai 总结", "真实经验生成", "接着问点什么")

        /**
         * True when OCR shows the real 「问一问」 AI-summary page rather than the search results list, which also
         * has a 「问一问」 tab and an inline AI 总结 card mentioning 「ai总结…真实经验生成」. The list is told apart
         * by its search/tab chrome (「全部」 with 「搜索/用户/商品/图片」).
         */
        internal fun looksLikeAiSummaryPage(texts: List<String>): Boolean {
            val lower = texts.map { it.lowercase() }
            if (lower.none { t -> AI_SUMMARY_PAGE_MARKERS.any { t.contains(it) } }) return false
            val hasListChrome = texts.any { it.contains("全部") } &&
                texts.any { t -> t.contains("搜索") || t.contains("用户") || t.contains("商品") || t.contains("图片") }
            return !hasListChrome
        }

        /** True for an OCR line inside that inline AI 总结 card (recommendation percentages, summary footer). */
        internal fun aiSummaryCardLine(text: String): Boolean {
            val t = text.lowercase()
            return t.contains("人推荐") || AI_SUMMARY_CARD_MARKERS.any { t.contains(it) }
        }

        /** Sort/filter chip labels shown in one horizontal row above the note cards on the XHS results list. */
        private val LIST_CHIP_LABELS = listOf(
            "综合", "最新", "最热", "可购买", "二手闲置", "穷人版", "一整套", "爆款", "求购", "附近", "同城",
        )

        /** Top share of the list screen where the tabs / filter chip rows sit above the first note cards. */
        private const val LIST_HEADER_BAND = 0.30

        /**
         * True for the list's sort/filter chip row. On some phones ML Kit merges the whole row into one OCR line
         * (「综合 最新 二手闲置 穷人版 一整套」); it is page chrome, not a note title. Xiaohongshu also adds
         * query-specific chips outside [LIST_CHIP_LABELS] (「搭子组队」「体验课」「公开课」「人少」…), so a merged row
         * with at least two known labels and only short label tokens still counts.
         */
        internal fun isListChipRow(text: String): Boolean {
            val t = text.trim()
            if (t in LIST_CHIP_LABELS) return true
            val tokens = t.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.size >= 3 && tokens.all { tok -> LIST_CHIP_LABELS.any { tok.contains(it) } }) return true
            if (LIST_CHIP_LABELS.count { t.contains(it) } >= 4) return true
            val known = tokens.count { tok -> LIST_CHIP_LABELS.any { tok.contains(it) } }
            return tokens.size >= 4 && known >= 2 && tokens.all { it.length <= 4 }
        }
        /** Help reasons, in English (run.json, history); ui shows them localized (AppViewModel.helpText). */
        val WHY = mapOf(
            "home" to "go to the Home Screen", "wait" to "wait for the phone", "unsure" to "Manina isn't sure about this step",
            "offscreen" to "what Manina wants to tap isn't on the screen", "lost" to "Manina is lost on this screen",
        )
    }

    var state = RunState(UUID.randomUUID().toString(), goal)
        private set

    private var auto = steps.isBlank()
    private var doneCheckedAt: String? = null
    private var plan = formatPlan(ai.manina.agent.act.planLines(steps.ifBlank { cachedPlan }))
    /** The run started from a saved plan. */
    val usedCachedPlan = steps.isBlank() && plan.isNotEmpty()
    /** The plan this run started from: the saved one or the planner's first (what PlanCache keeps). */
    var firstPlan = if (usedCachedPlan) plan else ""
        private set
    internal val history = mutableListOf<String>()
    private var last: Shot? = null
    private var cur: Shot? = null
    private var action: Action? = null
    private var actionStepText = ""
    private var actionFromScript = false
    private var actionScriptSlot: String? = null
    private var pendingScriptSlot: String? = null
    private var unresolvedBlockWaits = 0
    private var consecutiveUnsureRetries = 0
    /** Steps in a row where the model's DONE was refused because the tracked comment target is not reached. */
    private var prematureDoneWaits = 0
    /** Steps in a row where the model's DONE was refused because target-customer replies are still pending. */
    private var replyDoneWaits = 0
    private var same = 0
    /** Clock lines (ClockLine.kt) already set in this run. */
    private val clockLines = mutableSetOf<String>()
    private var retried = false
    internal var lastOpen = ""
    internal var prev = ""
    private var lastStep = ""
    private var prevStep = ""
    private var prevChanged = false
    private val yesAt = mutableListOf<Pair<ai.manina.agent.act.PayGuard.Kind, Int>>()
    private val noLabels = mutableSetOf<String>()
    internal val ocrRunner = ocr?.let { OcrRunner(phone, it, gate = { if (control.gate()) delay(LEAVE_MS) }) }
    private var emptyLists = 0
    /** The step's action when OCR ran it with no Action of its own (wait, each, collect). */
    private var ocrKind = ""
    // Guards.kt: the moves sent (each judged on the next screen), whether the last one changed it, the screen's text.
    private val moves = mutableListOf<Action>()
    private var moveChanged = true
    private var pingHeldAt: Int? = null
    private val noProgress = NoProgress()
    private var seenLines = emptyList<String>()
    private var recorder: Recorder? = null
    /** The step going on's stopwatch (StepTiming.kt): stamped on its row with when it began. */
    internal var clock = StepClock()
    /** The plan as the action model sees it (a RECORD line is the app's job, not a step). */
    private fun actPlan() = if (recorder?.on == true) Record.forActor(plan) else plan

    private fun emit(s: RunState) { state = s; update(s) }
    internal fun end(status: String, message: String, error: ApiError? = null) =
        emit(state.copy(status = status, message = message, error = error, plan = plan))

    suspend fun run(): RunState {
        val ctx = currentCoroutineContext()
        recorder = reader?.let { Recorder(it, auditor, ocrForRecord, goal, CoroutineScope(ctx + SupervisorJob(ctx[Job]))) }
        ocrRunner?.recordItem = recorder?.let { r -> r::now }
        try {
            // The task starts from Manina itself: go Home first, or the planner plans for Manina's own screen
            // (Mi Note 2026-11-30: "在设置里搜索蓝牙" planned "tap Start"). Guide mode leaves it to the person;
            // foreground-launched presets skip Home and wait for the target app to finish opening.
            if (phone.goesHomeOnStart) {
                if (startHome) { runCatching { phone.home() }; delay(SETTLE_MS * 2) }
                else delay(OPEN_MS)
            }
            var n = ScriptRun(this, recorded, until, maxLoops).run(1)
            var budget = maxSteps
            while (n != null) {
                if (budget > 0 && n > budget) {
                    // iOS: "That's N steps", Keep Going gives another N.
                    if (ask(LIMIT) == "stop") { end("max_steps", "stopped after $budget steps without finishing"); break }
                    budget += maxSteps
                }
                if (control.gate()) delay(LEAVE_MS)
                val more = tryStep(n) ?: continue
                if (!more) break
                settle()
                n++
            }
        } catch (e: CancellationException) {
            end("stopped", "stopped")
            runCatching { recorder?.close() }.onFailure { android.util.Log.w("NewMediaAgent", "recorder close failed", it) }
            throw e
        } catch (e: SecureScreen) {
            end("secure", "this screen is protected: Manina doesn't capture it")
        } catch (e: ApiError) {
            end("error", e.message.orEmpty(), e)
        } catch (e: Exception) {
            end("error", e.message ?: e.toString())
        }
        // Keep cleanup steps independent: a recorder failure must never skip lesson/coordinate learning on a done run.
        runCatching { recorder?.close() }.onFailure { android.util.Log.w("NewMediaAgent", "recorder close failed", it) }
        runCatching { notes?.keepLessons(state.status == "done") }.onFailure { android.util.Log.w("NewMediaAgent", "keepLessons failed", it) }
        runCatching { listTracker?.onRunFinished(state.status == "done") }.onFailure { android.util.Log.w("NewMediaAgent", "onRunFinished failed", it) }
        return state
    }

    /** One step; null when the board dropped and came back (the step is asked again on a fresh frame). */
    internal suspend fun tryStep(n: Int): Boolean? = try {
        step(n)
    } catch (e: Exception) {
        if (e is CancellationException || e is ApiError || e is SecureScreen) throw e
        emit(state.copy(help = RECOVER))
        val back = control.recover(e)
        emit(state.copy(help = ""))
        if (!back) throw e
        action = null; last = null
        null
    }

    /** The frame the next look takes when Look ahead found the screen still (LookAhead.settle), else a new one. */
    private var settled: Shot? = null

    /** Between steps: HumanPacer randomized dwell when configured, else LookAhead or SETTLE_MS. */
    internal suspend fun settle() {
        if (pacer != null) delay(pacer.delayAfter(prev))
        else if (lookAhead) settled = LookAhead.settle(phone)
        else delay(SETTLE_MS)
    }

    /** The part of a script the model does now (ScriptRun), and whether it said done. */
    private var part: String? = null
    internal var partDone = false
        private set

    internal fun beginPart(text: String): Pair<String, Boolean> {
        val saved = plan to auto
        part = text; partDone = false; plan = formatPlan(listOf(text)); auto = false
        return saved
    }

    internal fun endPart(saved: Pair<String, Boolean>) {
        part = null; plan = saved.first; auto = saved.second
        emit(state.copy(plan = plan))
    }

    /** What the run read so far (OCR lists and RECORD fields). */
    internal fun notebook(): List<String> = ocrRunner?.notebook.orEmpty() + recorder?.book?.all().orEmpty()

    /** A script's Repeat until holds: the run is done (iOS scriptFinished). */
    internal fun scriptDone(answer: String) {
        val listed = notebook().joinToString("\n")
        if (listed.isNotEmpty() && listSaved == null) listSaved = saveResult(goal, "# $goal\n\n" + notebook().joinToString("\n") { "- $it" } + "\n")
        state = state.copy(answer = listOf(answer, listed).filter { it.isNotEmpty() }.joinToString("\n\n"))
        addStep(Step(0, "DONE", answer, action = "done"))
        end("done", listed.ifEmpty { "done" })
    }

    private fun goalText(): String {
        val base = part?.let { "$it\n(This is one part of: $goal. Say done as soon as this part is done.)" } ?: goal
        val ledger = listTracker?.promptSection().orEmpty()
        val added = state.steps.filter { it.op == STEER }.map { it.text }
        if (added.isEmpty()) return base + ledger
        return base + ledger + "\n\nThe user added while you worked (follow these; the last one wins where they differ):\n" +
            added.joinToString("\n") { "- $it" }
    }

    /** Queued words become steer rows, and the plan is redone with them on a fresh frame (null: there were none). */
    private suspend fun takeSteering(): Shot? {
        val words = control.steering().map { it.trim().take(500) }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        delay(LEAVE_MS) // they were typed in Manina, which is on its way out
        val s = phone.shot()
        for (w in words) addStep(Step(0, STEER, w, action = STEER)) // n 0: no frame of its own
        if (auto || plan.isNotEmpty()) {
            val next = runCatching { brain.plan(goalText(), s.base64, state.id, if (plan.isEmpty()) Ask("plan") else Ask("replan", plan, historyText(history))) }.getOrDefault("")
            if (next.isNotEmpty()) { plan = next; same = 0; emit(state.copy(plan = plan)) }
        }
        return s
    }

    /** Shows the help panel and waits. Take over lets go of the phone and asks again: Continue or Skip. */
    internal suspend fun ask(reason: String): String {
        var takingOver = false
        while (true) {
            emit(state.copy(help = reason, takingOver = takingOver))
            val answer = clock.waiting { control.help(reason, takingOver) }
            emit(state.copy(help = "", takingOver = false))
            moves.clear(); pingHeldAt = null; noProgress.reset(); moveChanged = true // the person may have changed the screen
            if (answer != "takeover") return answer
            runCatching { phone.reset() }
            takingOver = true
        }
    }

    fun setPaused(p: Boolean) = emit(state.copy(paused = p))

    private suspend fun planner(s: Shot, ask: Ask): String {
        if (!auto) return ""
        return try {
            clock.model { brain.plan(listOf(goalText(), memory, context).filter { it.isNotEmpty() }.joinToString("\n\n"), s.base64, state.id, ask) }
        } catch (e: ApiError) {
            android.util.Log.w("NewMediaAgent", "planner ${ask.kind}: ${e.status} ${e.kind} ${e.code} ${e.detail.take(200)}") // else an empty plan says nothing
            // Out for today, or no balance for the planner: carry on with what we have, ask no more this run.
            if (e.kind == "limit" || e.kind == "topup" || e.kind == "rate_day") auto = false
            if (e.kind == "signin" || e.kind == "content" || e.kind == ai.manina.agent.trial.TrialWire.KIND) throw e // free line: final
            ""
        }
    }

    private fun record(a: Action, stepHint: String = "", fromScript: Boolean = false, scriptSlot: String? = null) {
        if (a.action != "wait") {
            prematureDoneWaits = 0
            replyDoneWaits = 0
        }
        action = a
        actionStepText = stepHint
        actionFromScript = fromScript
        actionScriptSlot = scriptSlot
        retried = false
    }

    private fun semanticHint(res: ActResult): String =
        if (res.step == "script") res.text else "${res.step} ${res.text}".trim()

    /** The last step with a frame learns whether the screen changed after it. */
    private fun markChanged(changed: Boolean) {
        val i = state.steps.indexOfLast { it.n > 0 }.takeIf { it >= 0 } ?: return
        emit(state.copy(steps = state.steps.toMutableList().also { it[i] = it[i].copy(changed = changed) }))
    }

    internal fun addStep(st: Step) =
        emit(state.copy(steps = state.steps + if (st.n > 0 && st.timing == null) st.copy(t = clock.t, timing = clock.timing()) else st, plan = plan))

    /** One /act call, timed as the step's model part. */
    private suspend fun askModel(s: Shot, planOverride: String? = null, historyOverride: String? = null) = clock.model {
        brain.act(goalText(), s.base64, planOverride ?: actPlan(), historyOverride ?: historyText(history), state.id)
    }

    /** OCR-derived page chrome on the list: AI 总结/chip header bottom, and top of a 大家都在搜 suggestion block. */
    private data class ListChrome(val headerBottom: Double?, val suggestionsTop: Double?)

    private fun listChromeOf(lines: List<TextLine>, height: Int): ListChrome {
        // Tabs and query-specific chips (综合 / 最新 / 搭子组队 / 体验课 …) form horizontal rows of short labels
        // above the note cards. ML Kit sometimes merges a row into one line (isListChipRow), sometimes reads each
        // chip on its own; count both as header chrome so a model tap on a chip can never pass as a note card.
        val topShort = lines.filter { line ->
            val n = norm(line.text).length
            n in 1..6 && line.cy <= height * LIST_HEADER_BAND
        }
        val shortRows = topShort.filter { line ->
            topShort.count { other -> kotlin.math.abs(other.cy - line.cy) <= maxOf(12.0, line.height * 1.2) } >= 3
        }
        val chromeLines = lines.filter { aiSummaryCardLine(it.text) || isListChipRow(it.text) } + shortRows
        val headerBottom = chromeLines.maxOfOrNull { it.bottom.toDouble() }
        val suggestionsTop = lines.filter {
            it.text.contains("大家都在搜") || it.text.contains("猜你想搜")
        }.minOfOrNull { it.cy }
        return ListChrome(headerBottom, suggestionsTop)
    }

    /** True when a pixel point is list chrome OCR reads (AI 总结/chip header or left-column 大家都在搜 block). */
    private fun inListChrome(chrome: ListChrome, s: Shot, xPx: Double, yPx: Double): Boolean {
        chrome.headerBottom?.let { if (yPx <= it) return true }
        chrome.suggestionsTop?.let { top ->
            if (xPx < s.width * 0.5 && yPx >= top && yPx <= top + 0.36 * s.height) return true
        }
        return false
    }

    /**
     * A card-title text OCR reads inside the card grid and away from already visited cards: a fallback tap point
     * when the local model keeps pointing at a visited card. Short UI labels (chips, tabs, buttons) are ignored.
     */
    private suspend fun cardFromOcr(s: Shot, tracker: ListVisitTracker): Pair<Double, Double>? {
        val runner = ocrRunner ?: return null
        val lines = try {
            runner.lines(s)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        val chrome = listChromeOf(lines, s.height)
        for (line in lines) {
            if (norm(line.text).length < 6) continue
            // Note titles live in a single column of the two-column grid; a near-full-width line is page chrome.
            if (line.right - line.left > s.width * 0.6) continue
            val nx = (line.cx / s.width * 1000).roundToInt()
            val rawNy = (line.cy / s.height * 1000).roundToInt()
            // With the inline AI card pushing the first row down, its title text can sit just below CARD_MAX_Y;
            // tap the same column slightly higher (still inside the card) so the tracker and phone agree on a card tap.
            val ny = if (rawNy > ListVisitTracker.CARD_MAX_Y && rawNy <= 980) ListVisitTracker.CARD_MAX_Y - 15 else rawNy
            if (nx !in ListVisitTracker.CARD_MIN_X..ListVisitTracker.CARD_MAX_X) continue
            if (ny !in ListVisitTracker.CARD_MIN_Y..ListVisitTracker.CARD_MAX_Y) continue
            val tapY = ny / 1000.0 * s.height
            // Text inside the AI 总结 card, chip row or 大家都在搜 suggestion block is not a note title.
            if (inListChrome(chrome, s, line.cx, line.cy) || inListChrome(chrome, s, line.cx, tapY)) continue
            if (tracker.guard(Action("tap", nx, ny), line.text) != null) continue
            return line.cx to tapY
        }
        return null
    }

    private suspend fun listOcrChrome(s: Shot): ListChrome? {
        val runner = ocrRunner ?: return null
        val lines = try {
            runner.lines(s)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        return listChromeOf(lines, s.height)
    }

    private data class ListChoice(val res: ActResult, val decision: Decision, val text: String)

    /**
     * After a scripted note finishes, the local model can keep echoing finished plan lines (TYPE, 发送, 相册…)
     * on the search results list. Ask it with fresh history and a one-line plan for the next unvisited card;
     * if it still points at a visited card, fall back to the same row's other column (XHS search is a
     * two-column grid) or a card-title text OCR reads away from visited cards. Returns null when nothing safe
     * was found.
     */
    private suspend fun recoverListChoice(s: Shot, tracker: ListVisitTracker?): ListChoice? {
        var rejectedTap: Decision? = null
        val chrome = listOcrChrome(s)
        val prompts = listOf(
            "1. 点击搜索结果中的第一篇笔记封面",
            "1. 点击搜索结果中的第二篇笔记封面",
            "1. 点击搜索结果中另一篇未评论过的笔记封面",
        )
        for (planOverride in prompts) {
            val rr = askModel(s, planOverride = planOverride, historyOverride = "")
            val dd = decide(rr, AUTO_MIN_OP_PROB)
            if (dd.kind == "done") {
                if (tracker?.isTargetReached == true) return ListChoice(rr, dd, rr.text)
                history += "Not done yet: ${tracker?.completedCount ?: 0}/${tracker?.targetCount ?: 0} comments " +
                    "completed. Do not DONE; tap the next unvisited note card."
                continue
            }
            val candidate = when (dd.kind) {
                "tap" -> tapAction(dd.x, dd.y, s.width.toDouble(), s.height.toDouble())
                "swipe" -> Action("swipe", direction = dd.direction)
                else -> null
            }
            val onListChrome = dd.kind == "tap" && chrome?.let { inListChrome(it, s, dd.x, dd.y) } == true
            val why = when {
                candidate == null -> "not a tap/swipe"
                onListChrome -> "list header, AI summary card or search suggestions"
                else -> tracker?.guard(candidate, rr.text)
            }
            if (candidate != null && why == null) return ListChoice(rr, dd, rr.text)
            if (onListChrome) {
                history += "Not accepted: that is page chrome (AI summary card / filter chips / search suggestions); " +
                    "tap a regular note card below it on the results list."
                continue
            }
            if (dd.kind == "tap" && rejectedTap == null) rejectedTap = dd
            history += "Not accepted: tap an unvisited note card (not a visited one) on the results list."
        }
        if (tracker == null) return null
        val mirrored = rejectedTap?.let { dd ->
            val ax = (dd.x / s.width * 1000).roundToInt()
            val ay = (dd.y / s.height * 1000).roundToInt()
            val mx = 1000 - ax
            val mxPx = mx / 1000.0 * s.width
            val myPx = ay / 1000.0 * s.height
            if (mx in ListVisitTracker.CARD_MIN_X..ListVisitTracker.CARD_MAX_X &&
                ay in ListVisitTracker.CARD_MIN_Y..ListVisitTracker.CARD_MAX_Y &&
                (chrome == null || !inListChrome(chrome, s, mxPx, myPx)) &&
                tracker.guard(Action("tap", mx, ay), "下一张未访问笔记卡片") == null
            ) mxPx to myPx else null
        } ?: cardFromOcr(s, tracker)
        if (mirrored != null) {
            val (x, y) = mirrored
            if (tracker.guard(tapAction(x, y, s.width.toDouble(), s.height.toDouble()), "下一张未访问笔记卡片") == null) {
                history += "Tapping another unvisited note card away from the visited ones."
                val rr = ActResult("TAP", 1.0, "script", "TAP 下一张未访问笔记卡片", null, x to y, 1.0, null)
                return ListChoice(rr, Decision("tap", x, y), rr.text)
            }
        }
        // XHS can refresh/reorder the results list after returning from a note, so fresh cards may overlap visited
        // spots. When no unvisited card can be located, gently scroll the list for new notes instead of waiting.
        if (tracker.guard(Action("swipe", direction = "up"), "轻滑列表") == null) {
            history += "No safe unvisited card found on this screen; scrolling the list gently for fresh notes."
            val rr = ActResult("SWIPE_UP", 1.0, "script", "SWIPE_UP 轻滑列表加载下方未评论笔记", null, null, 1.0, null)
            return ListChoice(rr, Decision("swipe", direction = "up"), rr.text)
        }
        return null
    }

    private suspend fun step(n: Int): Boolean {
        clock = StepClock()
        val still = settled.also { settled = null }
        val s = takeSteering() ?: still ?: clock.frame { phone.shot() }
        cur = s
        listTracker?.bindScreen(if (s.frameW > 0) s.frameW else s.width, if (s.frameH > 0) s.frameH else s.height)
        trace(n, s)
        takeRecords()
        val a = action
        val rawLines = clock.check { screenLines(s) }
        val lines = rawLines.map { it.text }
        listTracker?.observeScreenLines(rawLines, s.width, s.height)
        moveChanged = true
        if (last != null && a != null) {
            var changed = Shot.changed(last!!.gray, s.gray)
            var major = changed && Shot.majorChange(last!!.gray, s.gray)
            // The board's Back is Esc, which ColorOS doesn't map to Android Back: the note stays open while a toast,
            // notification or live-photo refresh can still make the frame look "changed". When OCR still shows a note
            // detail, report no change so the model taps the visible '<' arrow instead of assuming it is on the list.
            if (a.action == "back" && listTracker?.screen == ListVisitTracker.Screen.DETAIL &&
                listTracker.looksLikeNoteDetail(lines)
            ) {
                changed = false
                major = false
            }
            same = if (changed) 0 else same + 1
            history += historyLine(a, changed)
            if (a.action == "swipe") Feed.reached(lines, seenLines)?.let { history[history.lastIndex] += "; " + Feed.result(it) }
            markChanged(changed)
            val stepHint = actionStepText
            val fromScript = actionFromScript
            val scriptSlot = actionScriptSlot
            actionStepText = ""
            actionFromScript = false
            actionScriptSlot = null
            prev = a.action; action = null
            prevStep = lastStep; prevChanged = changed
            moves += a; moveChanged = changed
            listTracker?.onAction(a, changed, major, stepText = stepHint, fromScript = fromScript, scriptSlot = scriptSlot)
            val trackerAfter = listTracker
            if (a.action == "tap" && changed && trackerAfter != null && trackerAfter.screen == ListVisitTracker.Screen.LIST &&
                trackerAfter.isInAppFlow() && trackerAfter.looksLikeNoteDetail(lines)
            ) {
                trackerAfter.enterDetailFromTap(a.x, a.y)
            }
            // A fallback "next unvisited card" tap that changed nothing (e.g., OCR read page chrome as a title)
            // must not be chosen again: lock that list spot so the next recovery picks a different card.
            if (a.action == "tap" && !changed && stepHint == "TAP 下一张未访问笔记卡片" &&
                trackerAfter?.screen == ListVisitTracker.Screen.LIST && a.x != null && a.y != null
            ) {
                trackerAfter.noteUnresponsiveSpot(a.x, a.y)
            }
            RateLimit.shown(lines, seenLines)?.let { seenLines = lines; return appLimit(it) }
            if (noProgress.note(a, changed)) { seenLines = lines; return handBack(NoProgress.REASON) }
        }
        seenLines = lines
        if (plan.isEmpty()) {
            firstPlan = planner(s, Ask("plan"))
            plan = firstPlan.ifEmpty { formatPlan(listOf(goal)) } // no planner: the goal is the one step
            emit(state.copy(plan = plan))
        }
        recorder?.let { it.plan(plan); it.offer(s) }
        scriptedTypeText = null
        pendingScriptSlot = null
        albumPhotoTabStep(s)?.let { return actOn(n, s, it) }
        albumPickCheckStep(s, lines)?.let { return actOn(n, s, it) }
        listTracker?.consumeReplyFailure()?.let { return handBack(it) }
        replyCustomerStep(rawLines)?.let { return actOn(n, s, it) }
        unavailableNoteStep(s, lines)?.let { return actOn(n, s, it) }
        listTracker?.takeScripted()?.let { sc -> return actOn(n, s, scriptedResult(sc, s)) }
        dynamicFilterStep(s)?.let { return actOn(n, s, it) }
        aiSummaryStep(s)?.let { return actOn(n, s, it) }
        val res = askModel(s)
        if (lookAhead) LookAhead.fresh(phone, s)?.let { now -> // the screen moved while the model looked: asked again on it
            cur = now; trace(n, now)
            return actOn(n, now, askModel(now))
        }
        return actOn(n, s, res)
    }

    /** The rest of a step once the model answered for [s]. */
    private suspend fun actOn(n: Int, s: Shot, first: ActResult): Boolean {
        var res = first
        if (res.op in KEPT) return keep(n, res)
        val isScript = res.step == "script"
        var d = decide(res, AUTO_MIN_OP_PROB)
        if (!isScript && isReadOrUnsureFailure(res, d)) {
            if (listTracker?.shouldAutoOpenFilters() == true) {
                val filterPos = resolveDynamicTap(s, LearnedCoordStore.Slots.FILTER_TOGGLE, listOf("全部"))
                if (filterPos != null) {
                    listTracker.noteAutoOpenFilter()
                    consecutiveUnsureRetries = 0
                    history += "Auto-opening top-left '全部 ≡' filter panel after search because the model could not answer."
                    res = res.copy(op = "TAP", stepText = "TAP 全部 ≡ 展开筛选面板", point = filterPos, presentProb = 1.0)
                    d = Decision("tap", x = filterPos.first, y = filterPos.second)
                }
            }
            if (d.kind == "handback" && listTracker != null &&
                !isRiskOrAuthHandback("${res.step} ${res.text} ${res.answer}") &&
                consecutiveUnsureRetries < 2
            ) {
                consecutiveUnsureRetries++
                history += "Transient unreadable/unsure model reply; waiting briefly to capture a fresh frame instead of pausing."
                d = Decision("handback", reason = "wait")
            }
        }
        var why = if (isScript) null else guard(d, s, semanticHint(res))
        if (why == PingPong.STUCK) return handBack(why)
        for (round in 0 until 2) { // held back: the model is asked again on this screen, a repeat once more plainly
            if (why == null) break
            if (why.startsWith(ListVisitTracker.NEED_COMMENT_BEFORE_BACK_PREFIX)) listTracker?.noteDetailBackGuardTriggered()
            history += why
            res = askModel(s)
            if (res.op in KEPT) return keep(n, res)
            d = decide(res, AUTO_MIN_OP_PROB)
            val nextWhy = guard(d, s, semanticHint(res))
            if (nextWhy?.startsWith(ListVisitTracker.NEED_COMMENT_BEFORE_BACK_PREFIX) == true) {
                listTracker?.noteDetailBackGuardTriggered()
            }
            why = when {
                round != 0 || nextWhy == null -> null
                nextWhy.startsWith(RepeatGuard.PREFIX) -> RepeatGuard.insist(candidate(d, s)!!.action)
                nextWhy.startsWith(ListVisitTracker.REVISIT_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.TARGET_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.EARLY_DONE_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.SAME_NOTE_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.STILL_IN_DETAIL_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.NEED_OPEN_COMMENT_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.SEARCH_TARGET_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.LIST_STALE_COMMENT_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.DUP_TYPE_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.ALBUM_REQUIRED_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.ALBUM_DONE_REQUIRED_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.NEED_COMMENT_BEFORE_BACK_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.FILTER_CHIPS_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.FILTER_CLOSE_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.FILTER_DONE_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.FILTER_OPEN_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.NEED_TYPE_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.LIST_TOP_TAB_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.REPLY_PENDING_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.REPLY_TYPED_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.REPLY_NEED_TYPE_PREFIX) ||
                    nextWhy.startsWith(ListVisitTracker.NO_REOPEN_PREFIX) ->
                    listTracker?.insist(nextWhy)
                else -> null
            }
        }
        val stillBlocked = if (isScript) null else trackerCandidate(d, s)?.let { listTracker?.guard(it, semanticHint(res)) }
        var handledByUnresolvedWait = false
        if (stillBlocked != null) {
            if (stillBlocked.startsWith(ListVisitTracker.TARGET_PREFIX)) {
                res = res.copy(
                    op = "DONE",
                    step = "done",
                    stepText = "target comments completed",
                    answer = "已完成 ${listTracker?.completedCount}/${listTracker?.targetCount} 条笔记评论。",
                )
                d = Decision("done")
            } else if (stillBlocked.startsWith(ListVisitTracker.FILTER_CLOSE_PREFIX)) {
                val closePos = resolveDynamicTap(s, LearnedCoordStore.Slots.FILTER_COLLAPSE, listOf("收起"))
                if (closePos != null) {
                    history += "Auto-closing filter panel via '^ 收起' dynamically."
                    res = res.copy(op = "TAP", stepText = "TAP ^ 收起 筛选面板", point = closePos, presentProb = 1.0)
                    d = Decision("tap", x = closePos.first, y = closePos.second)
                } else {
                    handledByUnresolvedWait = true
                    history += stillBlocked
                    d = Decision("handback", reason = "wait")
                }
            } else if (stillBlocked.startsWith(ListVisitTracker.FILTER_DONE_PREFIX)) {
                history += "Auto-scrolling list (SWIPE_UP) instead of reopening already-applied filters."
                res = res.copy(op = "SWIPE_UP", stepText = "SWIPE_UP 跳过重复筛选继续浏览笔记")
                d = Decision("swipe", direction = "up")
            } else if (stillBlocked.startsWith(ListVisitTracker.FILTER_OPEN_PREFIX)) {
                val openPos = resolveDynamicTap(s, LearnedCoordStore.Slots.FILTER_TOGGLE, listOf("全部"))
                if (openPos != null) {
                    history += "Auto-opening '全部 ≡' filter panel dynamically before browsing notes."
                    res = res.copy(op = "TAP", stepText = "TAP 全部 ≡ 展开筛选面板", point = openPos, presentProb = 1.0)
                    d = Decision("tap", x = openPos.first, y = openPos.second)
                } else {
                    handledByUnresolvedWait = true
                    history += stillBlocked
                    d = Decision("handback", reason = "wait")
                }
            } else if (stillBlocked.startsWith(ListVisitTracker.FILTER_CHIPS_PREFIX)) {
                val chip = listTracker?.pendingFilterChips?.firstOrNull()
                val chipPos = chip?.let { resolveFilterChipTap(s, it) }
                if (chip != null && chipPos != null) {
                    history += "Auto-selecting pending filter option ${chip.dim}=${chip.label} dynamically."
                    res = res.copy(op = "TAP", stepText = "TAP 筛选项 ${chip.label}", point = chipPos, presentProb = 1.0)
                    d = Decision("tap", x = chipPos.first, y = chipPos.second)
                } else {
                    handledByUnresolvedWait = true
                    history += stillBlocked
                    d = Decision("handback", reason = "wait")
                }
            } else if (stillBlocked.startsWith(ListVisitTracker.ALBUM_DONE_REQUIRED_PREFIX)) {
                val donePos = resolveDynamicTap(s, LearnedCoordStore.Slots.ALBUM_DONE, listOf("完成(1)", "完成"))
                if (donePos != null) {
                    history += "Auto-tapping bottom-right red '完成(1)' button dynamically after 1 image is selected."
                    res = res.copy(op = "TAP", stepText = "TAP 完成(1)", point = donePos, presentProb = 1.0)
                    d = Decision("tap", x = donePos.first, y = donePos.second)
                } else {
                    handledByUnresolvedWait = true
                    history += stillBlocked
                    d = Decision("handback", reason = "wait")
                }
            } else if (stillBlocked.startsWith(ListVisitTracker.NEED_COMMENT_BEFORE_BACK_PREFIX)) {
                listTracker?.noteDetailBackGuardTriggered()
                handledByUnresolvedWait = true
                history += stillBlocked
                d = Decision("handback", reason = "wait")
            } else if (stillBlocked.startsWith(ListVisitTracker.NEED_OPEN_COMMENT_PREFIX)) {
                val barPos = resolveCommentBarTap(s)
                if (barPos != null) {
                    history += "Auto-tapping the bottom comment bar dynamically to open the comment sheet before typing."
                    res = res.copy(
                        op = "TAP",
                        stepText = "TAP 底部 说点什么 打开评论框",
                        point = barPos,
                        presentProb = 1.0,
                    )
                    d = Decision("tap", x = barPos.first, y = barPos.second)
                } else if (promoNoteBar(s) != null) {
                    // Product-promotion note: the shop bar replaces the comment bar, so skip this note via '<'.
                    listTracker?.noteDetailBackGuardTriggered()
                    val backPos = resolveDynamicTap(s, LearnedCoordStore.Slots.DETAIL_BACK, listOf("<", "‹", "返回"))
                    if (backPos != null) {
                        history += "This note shows a product-promotion bar instead of the comment bar; tapping '<' to skip it."
                        res = res.copy(
                            op = "TAP",
                            stepText = ListVisitTracker.SKIP_NOTE_HINT,
                            point = backPos,
                            presentProb = 1.0,
                        )
                        d = Decision("tap", x = backPos.first, y = backPos.second)
                    } else {
                        handledByUnresolvedWait = true
                        history += stillBlocked
                        d = Decision("handback", reason = "wait")
                    }
                } else {
                    handledByUnresolvedWait = true
                    history += stillBlocked
                    d = Decision("handback", reason = "wait")
                }
            } else if (stillBlocked.startsWith(ListVisitTracker.LIST_STALE_COMMENT_PREFIX)) {
                // The model keeps echoing a comment-flow plan line (发送/相册/完成…) on the results list after the
                // scripted note finished. Recover with the same fresh-history one-line card choice as list TYPE.
                val tracker = listTracker
                val historyBefore = history.toList()
                history += stillBlocked
                val choice = recoverListChoice(s, tracker)
                if (choice != null) {
                    history += "Recovered on the search results list: picking the next unvisited note card."
                    res = choice.res
                    d = choice.decision
                } else {
                    handledByUnresolvedWait = true
                    d = Decision("handback", reason = "wait")
                }
                history.clear()
                history.addAll(historyBefore)
            } else if (stillBlocked.startsWith(ListVisitTracker.ALBUM_REQUIRED_PREFIX)) {
                val target = listTracker?.nextAlbumTarget()
                val albumPos = target?.let { (slot, labels) -> resolveDynamicTap(s, slot, labels) }
                if (albumPos != null) {
                    history += "Auto-advancing custom album step dynamically instead of sending early."
                    res = res.copy(op = "TAP", stepText = "TAP 相册选图下一步", point = albumPos, presentProb = 1.0)
                    d = Decision("tap", x = albumPos.first, y = albumPos.second)
                } else {
                    handledByUnresolvedWait = true
                    history += stillBlocked
                    d = Decision("handback", reason = "wait")
                }
            } else if (stillBlocked.startsWith(ListVisitTracker.DUP_TYPE_PREFIX)) {
                if (listTracker?.requiresAlbumEmoji == true && listTracker.albumState != ListVisitTracker.AlbumState.ATTACHED) {
                    val (slot, labels) = listTracker.nextAlbumTarget()
                    val albumPos = resolveDynamicTap(s, slot, labels)
                    if (albumPos != null) {
                        history += "Auto-advancing custom album step dynamically instead of duplicate TYPE."
                        res = res.copy(op = "TAP", stepText = "TAP 相册选图下一步", point = albumPos, presentProb = 1.0)
                        d = Decision("tap", x = albumPos.first, y = albumPos.second)
                    } else {
                        handledByUnresolvedWait = true
                        history += stillBlocked
                        d = Decision("handback", reason = "wait")
                    }
                } else if (listTracker?.isCommentSheetOpen == false) {
                    val backPos = resolveDynamicTap(s, LearnedCoordStore.Slots.DETAIL_BACK)
                    if (backPos != null) {
                        history += "Auto-returning via learned '<' instead of duplicate TYPE because comment sheet is closed."
                        res = res.copy(op = "TAP", stepText = "TAP 左上角 < 返回列表", point = backPos, presentProb = 1.0)
                        d = Decision("tap", x = backPos.first, y = backPos.second)
                    } else {
                        handledByUnresolvedWait = true
                        history += stillBlocked
                        d = Decision("handback", reason = "wait")
                    }
                } else {
                    val attached = listTracker?.albumState == ListVisitTracker.AlbumState.ATTACHED
                    val sendSlot = if (attached) LearnedCoordStore.Slots.SEND_ATTACHED else LearnedCoordStore.Slots.SEND_TEXT
                    val sendPos = resolveDynamicTap(s, sendSlot, listOf("发送"))
                    if (sendPos != null) {
                        history += "Auto-tapping red Send button dynamically instead of duplicate TYPE."
                        res = res.copy(op = "TAP", stepText = "TAP 红色发送按钮提交评论", point = sendPos, presentProb = 1.0)
                        d = Decision("tap", x = sendPos.first, y = sendPos.second)
                    } else {
                        handledByUnresolvedWait = true
                        history += stillBlocked
                        d = Decision("handback", reason = "wait")
                    }
                }
            } else if (stillBlocked.startsWith(ListVisitTracker.SAME_NOTE_PREFIX) ||
                stillBlocked.startsWith(ListVisitTracker.STILL_IN_DETAIL_PREFIX)
            ) {
                val backPos = resolveDynamicTap(s, LearnedCoordStore.Slots.DETAIL_BACK)
                if (backPos != null) {
                    history += "Auto-returning via learned '<' because this note's comment is already done."
                    res = res.copy(op = "TAP", stepText = "TAP 左上角 < 返回列表", point = backPos, presentProb = 1.0)
                    d = Decision("tap", x = backPos.first, y = backPos.second)
                } else {
                    handledByUnresolvedWait = true
                    history += stillBlocked
                    d = Decision("handback", reason = "wait")
                }
            } else if (stillBlocked.startsWith(ListVisitTracker.REVISIT_PREFIX)) {
                history += "Auto-scrolling list (SWIPE_UP) because all tapped candidates on this screen were already visited."
                res = res.copy(op = "SWIPE_UP", stepText = "SWIPE_UP 轻滑列表加载下方未评论笔记")
                d = Decision("swipe", direction = "up")
            } else {
                handledByUnresolvedWait = true
                history += stillBlocked
                d = Decision("handback", reason = "wait")
            }
        }
        if (handledByUnresolvedWait) {
            unresolvedBlockWaits++
            if (unresolvedBlockWaits >= 3) {
                unresolvedBlockWaits = 0
                return handBack(stillBlocked ?: "unsure")
            }
        } else {
            unresolvedBlockWaits = 0
        }
        // After a scripted note returns to the list (or opens a fresh note detail), the local model can stick on a
        // finished comment-flow plan line and answer low-confidence WAIT (「未在当前屏幕找到目标…」). Recover
        // deterministically instead of waiting until hand-back: pick the next unvisited card on the list, or open
        // the comment box by OCR on a fresh detail page.
        if (!isScript && d.kind == "handback" && listTracker?.let { it.isInAppFlow() } == true &&
            !isRiskOrAuthHandback("${res.step} ${res.text} ${res.answer}")
        ) {
            val tracker = listTracker!!
            val historyBefore = history.toList()
            if (tracker.screen == ListVisitTracker.Screen.LIST && tracker.completedCount > 0) {
                val choice = recoverListChoice(s, tracker)
                if (choice != null) {
                    history += "Recovered on the search results list: picking the next unvisited note card instead of a stale comment step."
                    res = choice.res
                    d = choice.decision
                    history.clear()
                    history.addAll(historyBefore)
                }
            } else if (tracker.isFreshNoteDetail) {
                val barPos = resolveCommentBarTap(s)
                if (barPos != null) {
                    history += "Recovered on a fresh note detail: tapping the bottom comment bar to open the comment box."
                    res = ActResult("TAP", 1.0, "script", "TAP 底部 说点什么 打开评论框", null, barPos, 1.0, null)
                    d = Decision("tap", x = barPos.first, y = barPos.second)
                }
            }
        }
        // Done with plan lines left (the model skipped one): asked once more per line, naming the line.
        if (!isScript && listTracker?.isTargetReached != true && d.kind == "done" && part == null && doneCheckedAt != lastStep) ai.manina.agent.act.lineLeftAfter(plan, lastStep)?.let { next ->
            doneCheckedAt = lastStep
            val ocr = if (ocrRunner != null) OcrStep.parse(next, recorder?.fields.orEmpty()) else null
            if (ocr != null && ocr !is OcrStep.Tap) {
                // A line the app runs itself (wait, each, collect): run it, the action model doesn't pick these well.
                // A tap "X" line goes to the model below: its point is the fallback when OCR can't read X (a calculator's
                // "=" isn't a word), else the step only waited and the next done was taken.
                res = res.copy(op = "TAP", stepText = next); d = Decision("handback", reason = "wait")
            } else {
                history += "Not done yet: the plan still has \"$next\". Do that step now."
                res = askModel(s)
                d = decide(res, AUTO_MIN_OP_PROB)
            }
        }
        var st = Step(n, res.op, res.text, confidence = res.confidence)
        if (!isScript && listTracker == null && auto && shouldReplan(d, same)) {
            val next = planner(s, Ask("replan", plan, historyText(history)))
            if (next.isNotEmpty()) {
                plan = next; same = 0
                if (d.kind == "handback") { addStep(st.copy(value = "replanned")); return true }
            }
        }
        if (lastStepDone(d, res.text, plan, prevStep, prevChanged)) d = Decision("done")
        lastStep = res.text
        ocrKind = ""
        val more = clock.actions { act(d, res, s) { st = st.copy(value = it) } }
        action?.let { a -> st = st.copy(action = a.action, x = a.x, y = a.y, value = st.value.ifEmpty { a.direction }) } ?: ocrKind.ifEmpty { null }?.let { st = st.copy(action = it) }
        if (!more && d.kind == "done") st = st.copy(action = "done") // not "" (shown as handed back)
        addStep(st)
        if (more) last = s
        return more
    }

    /** Where the list's result was saved (each, collect, RECORD), so the done doesn't write it twice. */
    private var listSaved: String? = null

    /** The records the reader kept since the last step: a row each in the run, and a line in the history. */
    private fun takeRecords() {
        val lines = recorder?.drain().orEmpty()
        if (lines.isEmpty()) return
        lines.forEach { history += "recorded (RECORD): $it" }
        emit(state.copy(steps = state.steps + lines.map { Step(0, RECORD, it, action = "record") }, plan = plan))
    }

    /** REMEMBER / LEARN: into memory (or refused), a row in the run and a line in the history; the phone isn't touched. */
    private fun candidate(d: Decision, s: Shot): Action? = when (d.kind) {
        "tap" -> tapAction(d.x, d.y, s.width.toDouble(), s.height.toDouble())
        "swipe" -> Action("swipe", direction = d.direction)
        "back" -> Action("back")
        else -> null
    }

    private fun trackerCandidate(d: Decision, s: Shot): Action? = when (d.kind) {
        "type" -> Action("type")
        "open" -> Action("open")
        else -> candidate(d, s)
    }

    /** Text a scripted comment step types (fixed comment pool), consumed by [act]. */
    private var scriptedTypeText: String? = null

    /** Set by an OCR wait that met an unavailable/uncommentable note; [act] then asks the model to leave it. */
    private var deadNoteSkip: String? = null

    /**
     * Bottom comment input bar on a note detail page, found with on-device OCR when the model echoes TYPE before
     * opening the comment sheet (Redmi M2102J2SC, 2026-12-22). Never hardcoded: no OCR read means no tap.
     */
    private suspend fun resolveCommentBarTap(s: Shot): Pair<Double, Double>? {
        val runner = ocrRunner ?: return null
        val lines = try {
            runner.lines(s)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        for (label in listOf("说点什么", "留下你的想法")) {
            when (val found = TapText.find(label, lines, s.width, s.height)) {
                is TapText.Found.At -> return found.x to found.y
                is TapText.Found.Several -> found.spots.maxByOrNull { it.y }?.let { return it.x to it.y }
                TapText.Found.None -> Unit
            }
        }
        return null
    }

    /**
     * The bottom-bar text of a product-promotion note (「购买同款」 etc.), which replaces the comment bar on its
     * detail page (Redmi M2102J2SC, 2026-12-22), or null when the bottom bar is a normal comment box.
     */
    private suspend fun promoNoteBar(s: Shot): String? {
        val runner = ocrRunner ?: return null
        val lines = try {
            runner.lines(s)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        return lines.firstOrNull { line ->
            line.cy >= PROMO_BAR_BAND * s.height && PROMO_BAR_MARKERS.any { line.text.contains(it) }
        }?.text
    }

    /**
     * Xiaohongshu's AI-summary page (「问一问」/「ai总结」) has no comment box; when a stale list tap opened it,
     * the tracker is in DETAIL by mistake. Return to the list with the learned/OCR '<' back arrow.
     */
    private suspend fun aiSummaryStep(s: Shot): ActResult? {
        val tracker = listTracker ?: return null
        if (tracker.screen != ListVisitTracker.Screen.DETAIL || tracker.isCommentSheetOpen) return null
        val runner = ocrRunner ?: return null
        val lines = try {
            runner.lines(s)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        if (!looksLikeAiSummaryPage(lines.map { it.text })) return null
        val backPos = resolveDynamicTap(s, LearnedCoordStore.Slots.DETAIL_BACK, listOf("<", "‹", "返回")) ?: return null
        tracker.noteDetailBackGuardTriggered()
        return ActResult("TAP", 1.0, "script", "TAP 问一问返回列表", null, backPos, 1.0, null)
    }

    /**
     * A note whose author disallows comments (「暂不支持发评」/「仅作者关注的人可评论」) or an unavailable note/profile
     * redirect: skip it without commenting and tap the learned/OCR '<' back arrow to return to the list. Only runs on
     * a fresh note detail with no normal comment prompt, so a regular note is never skipped.
     */
    private suspend fun unavailableNoteStep(s: Shot, lines: List<String>): ActResult? {
        val tracker = listTracker ?: return null
        if (!tracker.isFreshNoteDetail) return null
        val reason = tracker.unavailableNoteReason(lines) ?: return null
        // Generic author-profile markers (粉丝/获赞) need no normal comment prompt; explicit dead/restricted markers win.
        if (reason == "作者主页" && tracker.hasCommentPrompt(lines)) return null
        val backPos = resolveDynamicTap(s, LearnedCoordStore.Slots.DETAIL_BACK, listOf("<", "‹", "返回")) ?: return null
        history += "This note cannot be commented ($reason). Skip it without commenting and tap '<' to return to the results list."
        tracker.noteDetailBackGuardTriggered()
        return ActResult("TAP", 1.0, "script", ListVisitTracker.SKIP_NOTE_HINT, null, backPos, 1.0, null)
    }

    /**
     * Drives the target-customer reply sub-flow while the comment section is being browsed: auto-swipes when
     * no target comment is on the current screen, and taps the OCR-found reply entry beside a matched comment.
     * Falls back to the vision model when OCR cannot place the reply entry. Never hardcodes coordinates.
     */
    private fun replyCustomerStep(rawLines: List<TextLine>): ActResult? {
        val t = listTracker ?: return null
        if (!t.replyCustomers || t.replyStage != ListVisitTracker.ReplyStage.BROWSING) return null
        t.replyStopReason()?.let { reason ->
            t.finishReplyBrowsing(reason)
            history += "Target-customer reply browsing finished: $reason."
            return null
        }
        val target = t.targetComment
        if (target != null) {
            val targetLine = rawLines.firstOrNull { it.text.trim() == target }
                ?: rawLines.firstOrNull { it.text.contains(target) }
                ?: return null
            val h = targetLine.height.coerceAtLeast(20)
            val link = rawLines
                .filter { it !== targetLine }
                .mapNotNull { line -> replyEntryPoint(line)?.let { point -> line to point } }
                .filter { (line, _) -> line.cy >= targetLine.cy - h && line.cy <= targetLine.bottom + h * 4 }
                .minByOrNull { (line, _) -> kotlin.math.abs(line.cy - targetLine.bottom) }
            if (link != null) {
                history += "Tapping the reply entry beside first-level comment「$target」."
                return ActResult(
                    "TAP", 1.0, "script", "TAP 回复一级评论「$target」", null,
                    link.second, 1.0, null,
                )
            }
            // OCR found a keyword line without a nearby reply entry (often text inside a comment image):
            // do not send the vision model to a possibly wrong comment; skip it and keep scrolling.
            t.discardCurrentTarget()
            history += "Skipped unreplyable target (no reply entry nearby):「$target」."
            return ActResult(
                "SWIPE_UP", 1.0, "script", ListVisitTracker.REPLY_SWIPE_HINT,
                null, null, 1.0, null,
            )
        }
        return ActResult(
            "SWIPE_UP", 1.0, "script", ListVisitTracker.REPLY_SWIPE_HINT,
            null, null, 1.0, null,
        )
    }

    /**
     * Point on the 「回复」 link of a comment meta row such as 「刚刚 四川 回复」, 「3天前 澳大利亚 回复」
     * or a standalone 「回复」. ML Kit usually merges the time/region with the link; tapping the line centre
     * would hit the time text, so aim at the 回复 substring's share of the line width. Nested-reply counters
     * like 「展开 6 条回复」 are not reply entries.
     */
    private fun replyEntryPoint(line: TextLine): Pair<Double, Double>? {
        val text = line.text.trim()
        if (text.isEmpty()) return null
        if (text.contains("条回复") || text.contains("展开")) return null
        val idx = text.lastIndexOf("回复")
        if (idx < 0) return null
        if (!text.substring(idx + 2).isBlank()) return null
        if (text.length <= 2) return line.cx to line.cy
        val w = (line.right - line.left).toDouble()
        val start = line.left + w * idx / text.length
        val end = line.left + w * (idx + 2) / text.length
        return (start + end) / 2.0 to line.cy
    }

    /**
     * Tap point for a pending search filter chip: trusted learned spot, else on-device OCR. When OCR reads the
     * label in several places in one row (Redmi M2102J2SC read 「已看过」 as 「未看过」), the known option order of
     * that row picks the right one instead of giving up and asking the model. Never hardcoded.
     */
    private suspend fun resolveFilterChipTap(s: Shot, chip: ListVisitTracker.FilterChip): Pair<Double, Double>? {
        listTracker?.trustedSpot(chip.slot)?.let { spot ->
            pendingScriptSlot = chip.slot
            return (spot.x * s.width / 1000.0) to (spot.y * s.height / 1000.0)
        }
        val runner = ocrRunner ?: return null
        val lines = try {
            runner.lines(s)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        return when (val found = TapText.find(chip.label, lines, s.width, s.height)) {
            is TapText.Found.At -> found.x to found.y
            is TapText.Found.Several -> {
                val picked = ListVisitTracker.pickFilterChipSpot(chip.dim, chip.label, found.spots, lines)
                if (picked != null) {
                    android.util.Log.i(
                        "NewMediaAgent",
                        "filter chip \"${chip.label}\" read in ${found.spots.size} places; picked " +
                            "(${picked.x.toInt()},${picked.y.toInt()}) by ${chip.dim} option order",
                    )
                } else {
                    android.util.Log.w("NewMediaAgent", "ocr place \"${chip.label}\" missed: ${TapText.miss(chip.label, found)} (${lines.size} lines)")
                }
                picked?.let { it.x to it.y }
            }
            TapText.Found.None -> {
                android.util.Log.w("NewMediaAgent", "ocr place \"${chip.label}\" missed: ${TapText.miss(chip.label, found)} (${lines.size} lines)")
                null
            }
        }
    }

    private suspend fun resolveDynamicTap(
        s: Shot,
        slot: String,
        ocrLabels: List<String> = emptyList(),
    ): Pair<Double, Double>? {
        listTracker?.trustedSpot(slot)?.let { spot ->
            pendingScriptSlot = slot
            return (spot.x * s.width / 1000.0) to (spot.y * s.height / 1000.0)
        }
        val runner = ocrRunner
        if (runner != null && ocrLabels.isNotEmpty()) {
            for (label in ocrLabels) {
                val found = try {
                    runner.place(label, s)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    TapText.Found.None
                }
                if (found is TapText.Found.At) {
                    pendingScriptSlot = null
                    return found.x to found.y
                }
            }
        }
        return null
    }

    /**
     * While the search filter panel is open, the next tap is deterministic (the next pending chip, else '^ 收起'):
     * use a trusted learned coordinate or locate the label with on-device OCR without asking the model. The model can
     * echo a stale plan line (`wait "全部" 10`) mid-panel; OCR still finds the option even when its slot isn't trusted
     * yet (e.g. a chip whose tint doesn't trip Shot.changed on OPPO).
     */
    private suspend fun dynamicFilterStep(s: Shot): ActResult? {
        val tracker = listTracker ?: return null
        if (tracker.screen != ListVisitTracker.Screen.FILTERING || !tracker.isFilterPanelConfirmed) return null
        val chip = tracker.pendingFilterChips.firstOrNull()
        val pos = if (chip != null) resolveFilterChipTap(s, chip)
        else resolveDynamicTap(s, LearnedCoordStore.Slots.FILTER_COLLAPSE, listOf("收起"))
        pos ?: return null
        val text = if (chip != null) "TAP 筛选项 ${chip.label}" else "TAP ^ 收起 筛选面板"
        return ActResult("TAP", 1.0, "script", text, null, pos, 1.0, null)
    }

    /**
     * The album picker's default 「全部」 tab mixes videos with photos and the requirement is the album's first
     * image. Tap the picker's 「照片」 tab once per pick (OCR, top tab row) so a video thumbnail cannot be picked:
     * Redmi 22bd93d5 step 32 picked a video, 「完成(1)」 then opened the video trim editor and the scripted
     * send/back landed on the wrong screen.
     */
    private suspend fun albumPhotoTabStep(s: Shot): ActResult? {
        val t = listTracker ?: return null
        if (!t.isAlbumPickingUnpicked || t.albumPhotoTabTapped) return null
        t.noteAlbumPhotoTabTapped()
        val runner = ocrRunner ?: return null
        val found = try {
            runner.place("照片", s)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            TapText.Found.None
        }
        if (found !is TapText.Found.At || found.y > s.height * ALBUM_TAB_BAND) return null
        return ActResult("TAP", 1.0, "script", ListVisitTracker.ALBUM_PHOTO_TAB_HINT, null, found.x to found.y, 1.0, null)
    }

    /**
     * After a thumbnail is picked in the album picker, verify it is a photo: the picker footer reads
     * 「最多只能选择1个视频」 when a video is selected (「最多支持9张图片」 for photos). Undo a video pick by tapping
     * the same circle again so the next step re-taps 「照片」 and the model picks the first image again.
     */
    private fun albumPickCheckStep(s: Shot, lines: List<String>): ActResult? {
        val t = listTracker ?: return null
        if (!t.isAlbumPicked || !albumVideoSelected(lines)) return null
        val spot = t.rejectAlbumPick() ?: return null
        history += "The picked album thumbnail is a video, not an image. " +
            "The requirement is the first image of the album: pick the top-left thumbnail's circle instead."
        val point = (spot.x * s.width / 1000.0) to (spot.y * s.height / 1000.0)
        return ActResult("TAP", 1.0, "script", ListVisitTracker.ALBUM_UNDO_PICK_HINT, null, point, 1.0, null)
    }

    /** OCR footer of the album picker while a video thumbnail is selected. */
    private fun albumVideoSelected(lines: List<String>): Boolean =
        lines.any { l ->
            (l.contains("视频") && (l.contains("最多") || l.contains("只能"))) ||
                (l.contains("video", ignoreCase = true) && l.contains("max", ignoreCase = true))
        }

    /** A tracker-driven step as the loop's own answer: no model call, same guards and recording as any other. */
    private fun scriptedResult(sc: ListVisitTracker.Scripted, s: Shot): ActResult = when (sc) {
        is ListVisitTracker.Scripted.Tap -> {
            pendingScriptSlot = sc.slot
            ActResult(
                "TAP", 1.0, "script", "TAP ${sc.label}", null,
                sc.x * s.width / 1000.0 to sc.y * s.height / 1000.0, 1.0, null,
            )
        }
        is ListVisitTracker.Scripted.Type -> {
            scriptedTypeText = sc.text
            pendingScriptSlot = null
            ActResult(
                "TYPE", 1.0, "script",
                if (sc.reply) "TYPE 关键字匹配回复" else "TYPE 固定评论话术",
                null, null, null, null,
            )
        }
        is ListVisitTracker.Scripted.Done -> {
            pendingScriptSlot = null
            ActResult("DONE", 1.0, "script", "已完成目标评论", null, null, null, null, answer = sc.answer)
        }
    }
    private fun isReadOrUnsureFailure(res: ActResult, d: Decision): Boolean =
        d.kind == "handback" && (
            d.reason == "unsure" || d.reason == "offscreen" || d.reason == "lost" ||
                res.text.trim().let { it.isEmpty() || it == "the model's answer could not be read" }
            )

    private fun isRiskOrAuthHandback(text: String): Boolean =
        RISK_OR_AUTH_WORDS.any { text.contains(it, ignoreCase = true) }

    private val RISK_OR_AUTH_WORDS = listOf(
        "验证码", "滑块", "拼图", "安全验证", "登录", "风控", "受限", "禁言", "异常", "操作频繁",
        "captcha", "verify", "login", "risk", "blocked",
    )

    /** Why [d] isn't sent as it is (Guards.kt), or null; [PingPong.STUCK]: asking the model again won't help. */
    private fun guard(d: Decision, s: Shot, stepText: String = ""): String? {
        if (d.kind == "done") listTracker?.guardDone()?.let { return it }
        trackerCandidate(d, s)?.let { listTracker?.guard(it, stepText) }?.let { return it }
        val c = candidate(d, s) ?: return null
        if (RepeatGuard.repeated(c, moves.lastOrNull(), moveChanged)) return RepeatGuard.reason(c.action)
        if (!PingPong.repeated(moves, c, pingHeldAt)) return null
        if (PingPong.again(moves, c, pingHeldAt)) return PingPong.STUCK
        pingHeldAt = moves.size
        return PingPong.REASON
    }

    /** The screen's OCR lines (with boxes) when the run reads text, else none: for RateLimit, Feed and replies. */
    private suspend fun screenLines(s: Shot): List<TextLine> {
        val r = ocrRunner ?: return emptyList()
        return try { r.lines(s) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    }

    /** The app on screen says it limits how often this can be done: the person decides; unattended, it stops (iOS RateLimit). */
    private suspend fun appLimit(line: String): Boolean {
        val msg = RateLimit.reason(line)
        history += msg
        if (ask(APP_LIMIT + line) != "stop") { history += "The user said to go on."; return true }
        end("needs", msg)
        return false
    }

    /**
     * REMEMBER / LEARN: into memory (or refused); TOOL / GUIDE (own model): looked up by the brain, [ActResult.answer] says
     * what came back. A row in the run and a line in the history; the phone isn't touched.
     */
    private fun keep(n: Int, res: ActResult): Boolean {
        val lookup = res.op == "TOOL" || res.op == "GUIDE"
        val line = if (lookup) res.text else res.answer.trim()
        val said = when {
            lookup -> if (res.op == "TOOL") "looked up: " + res.answer.take(160) else res.answer
            notes == null -> "not kept: memory isn't available in this run"
            res.op == "REMEMBER" -> notes.remember(line)
            else -> notes.learn(line)
        }
        history += "{\"action\": \"${res.op.lowercase()}\", \"text\": ${org.json.JSONObject.quote(line)}} -> $said"
        addStep(Step(n, res.op, line, value = said, action = res.op.lowercase()))
        return true
    }

    /** PayGuard: a tap that pays or can't be undone waits for the person's yes; after a no it is never made. */
    internal suspend fun allowed(stepText: String): Boolean {
        val hit = ai.manina.agent.act.PayGuard.guarded(ai.manina.agent.act.PayGuard.labels(stepText)) ?: return true
        val (kind, label) = hit
        val n = state.steps.size
        if (label in noLabels) { history += "The user said no to tapping \"$label\": don't tap it, do the rest or finish."; return false }
        if (!ai.manina.agent.act.PayGuard.asks(kind, askMode, yesAt, n)) return true
        if (ask(CONFIRM + kind.name.lowercase() + ":" + label) == "resume") { yesAt += kind to n; return true }
        noLabels += label
        history += "The user said no to tapping \"$label\": don't tap it, do the rest or finish."
        return false
    }

    /** One step only a person can do: plan again once from this screen, else the run ends as "needs". */
    private suspend fun handBack(reason: String): Boolean {
        val msg = WHY[reason] ?: reason
        val s = cur
        if (listTracker == null && auto && !retried && s != null) {
            retried = true
            val next = planner(s, Ask("replan", plan, historyText(history)))
            if (next.isNotEmpty()) { plan = next; same = 0; return true }
        }
        when (ask(msg)) {
            "resume" -> { history += "The user helped with this step and said to continue."; same = 0; return true }
            "skip" -> {
                history += "The user skipped the step \"$lastStep\"; go on with the rest."
                if (listTracker == null && auto && s != null) planner(s, Ask("replan", plan, historyText(history))).takeIf { it.isNotEmpty() }?.let { plan = it }
                same = 0; action = null; return true
            }
        }
        end("needs", msg)
        return false
    }

    /** Runs what /act chose. Returns false when the run ends here. */
    private suspend fun act(decision: Decision, res: ActResult, s: Shot, value: (String) -> Unit): Boolean {
        var d = decision
        var r = res
        var text = r.text
        if (d.kind != "handback" || d.reason != "wait") {
            consecutiveUnsureRetries = 0
        }
        if (d.kind == "done") return finishDone(r, s, value)
        val ocrStep = if (ocrRunner != null) OcrStep.parse(text, recorder?.fields.orEmpty()) else null
        if (ocrStep != null) {
            val tracker = listTracker
            val staleCommentStep = tracker != null && tracker.screen == ListVisitTracker.Screen.LIST && tracker.isInAppFlow() && (
                (ocrStep is OcrStep.Wait && tracker.isCommentPromptWait(ocrStep.text)) ||
                    (ocrStep is OcrStep.Tap && tracker.isCommentPromptWait(ocrStep.words))
                )
            val staleFilterTap = (ocrStep as? OcrStep.Tap)?.let { tracker?.staleOcrTapReason(it.words) }
            if (staleCommentStep) {
                // Back on the results list (e.g. the previous note was unavailable and got skipped): waiting for or
                // tapping 「说点什么」 here would only burn the timeout on the wrong screen. Let the model pick a card.
                history += "On the search results list now: a comment prompt (说点什么) only appears inside a note. " +
                    "Open the next unvisited note card instead."
                r = askModel(s)
                d = decide(r, AUTO_MIN_OP_PROB)
                text = r.text
                if (d.kind == "done") return finishDone(r, s, value)
            } else if (staleFilterTap != null) {
                // A stale plan line (`tap "全部"` etc.) echoed after the filter panel was already applied/closed, or
                // a chip already selected while others remain: executing it by OCR would reopen the panel / re-tap
                // the selected chip. When a chip is still pending, tap it directly (dynamic OCR or learned spot).
                history += staleFilterTap
                val chip = tracker?.pendingFilterChips?.firstOrNull()
                val chipPos = chip?.let { resolveFilterChipTap(s, it) }
                val scriptSlot = pendingScriptSlot
                pendingScriptSlot = null
                if (chip != null && chipPos != null) {
                    history += "Auto-selecting pending filter option ${chip.dim}=${chip.label} dynamically."
                    value("自动点选 ${chip.label}")
                    phone.tap(s, chipPos.first, chipPos.second, chip.label)
                    record(
                        tapAction(chipPos.first, chipPos.second, s.width.toDouble(), s.height.toDouble()),
                        "点击筛选项 ${chip.label}",
                        fromScript = scriptSlot != null,
                        scriptSlot = scriptSlot,
                    )
                    return true
                }
                if (tracker?.screen == ListVisitTracker.Screen.FILTERING && tracker.pendingFilterChips.isEmpty()) {
                    val closePos = resolveDynamicTap(s, LearnedCoordStore.Slots.FILTER_COLLAPSE, listOf("收起"))
                    val closeSlot = pendingScriptSlot
                    pendingScriptSlot = null
                    if (closePos != null) {
                        history += "All filter options selected; auto-tapping '^ 收起' dynamically."
                        value("自动点击 收起")
                        phone.tap(s, closePos.first, closePos.second, "收起")
                        record(
                            tapAction(closePos.first, closePos.second, s.width.toDouble(), s.height.toDouble()),
                            "收起",
                            fromScript = closeSlot != null,
                            scriptSlot = closeSlot,
                        )
                        return true
                    }
                }
                r = askModel(s)
                d = decide(r, AUTO_MIN_OP_PROB)
                text = r.text
                if (d.kind == "done") return finishDone(r, s, value)
            } else {
                runOcrStep(ocrStep, s, value)?.let { return it }
                val dead = deadNoteSkip
                if (dead != null) {
                    deadNoteSkip = null
                    history += "This note cannot be commented ($dead). Do not wait for 说点什么 and do NOT reply BACK " +
                        "(the Back key does not work on this phone): locate and tap the top-left '<' back arrow with TAP to return to the results list and skip this note."
                    listTracker?.noteDetailBackGuardTriggered()
                    r = askModel(s)
                    d = decide(r, AUTO_MIN_OP_PROB)
                    text = r.text
                    if (d.kind == "back") {
                        history += "BACK does not work here. Reply TAP with the point of the top-left '<' back arrow."
                        r = askModel(s)
                        d = decide(r, AUTO_MIN_OP_PROB)
                        text = r.text
                    }
                    if (d.kind == "done") return finishDone(r, s, value)
                    if (d.kind == "handback") {
                        // The model offered no usable exit action: fall back to a learned/OCR '<' or hardware Back.
                        val backPos = resolveDynamicTap(s, LearnedCoordStore.Slots.DETAIL_BACK, listOf("<", "‹", "返回"))
                        pendingScriptSlot = null
                        if (backPos != null) {
                            record(tapAction(backPos.first, backPos.second, s.width.toDouble(), s.height.toDouble()), ListVisitTracker.SKIP_NOTE_HINT)
                            phone.tap(s, backPos.first, backPos.second, ListVisitTracker.SKIP_NOTE_HINT)
                        } else {
                            record(Action("back"), ListVisitTracker.SKIP_NOTE_HINT)
                            runCatching { phone.back() }
                        }
                        return true
                    }
                } else if (ocrStep is OcrStep.Tap && d.kind == "handback" && d.reason == "wait") {
                    // Plan line `tap "WORDS"` missed in on-device OCR (e.g. covered by the system mouse pointer) and the
                    // actor answered WAIT deferring to that OCR step. Ask it once more for its own TAP point now that
                    // history says the words were not read; otherwise the step would wait forever.
                    r = askModel(s)
                    d = decide(r, AUTO_MIN_OP_PROB)
                    text = r.text
                }
            }
        }
        // The planner's alarm/timer line: the clock's own editor opens with the time set (ClockLine.start clears the
        // clock's task, so the editor the plan's "+" line opened is gone) and the plan's next line saves it. Once per
        // line: with an editor left under it the model picked this line again (Redmi Note 11, Android 12: 45 saves).
        ClockLine.parse(text)?.let { line ->
            if (text in clockLines) history += "\"$text\" is already done (the clock app's editor opened with that time). Do the next plan line."
            else {
                clockLines += text
                if (runCatching { phone.setClock(line) }.getOrDefault(false)) {
                    history += "{\"action\": \"clock\", \"text\": ${org.json.JSONObject.quote(text)}} -> the clock app's editor opened with that time set; save or start it next"
                    value(text); action = null; ocrKind = "clock"
                    delay(OPEN_MS)
                    return true
                }
            }
        }
        // Preset flow on the search results list: a comment cannot be typed here (the note must be opened first).
        // After fast scripted back/album steps the model sometimes echoes the plan's TYPE line on the list; routing
        // it back to "open a card" avoids typing into the feed and the tracker entering DETAIL wrongly.
        val blockedListType = if (d.kind == "type") listTracker?.let {
            if (it.screen == ListVisitTracker.Screen.LIST) it.guardListType(text.ifBlank { "comment" }) else null
        } else null
        if (blockedListType != null) {
            val tracker = listTracker
            val historyBefore = history.toList()
            var prematureDone = false
            var tries = 0
            while (d.kind == "type" && tries < 2) {
                tries++
                history += blockedListType
                r = askModel(s)
                d = decide(r, AUTO_MIN_OP_PROB)
                text = r.text
                if (d.kind == "done") {
                    if (tracker?.isTargetReached == true) return finishDone(r, s, value)
                    history += "Not done yet: only ${tracker?.completedCount ?: 0}/${tracker?.targetCount ?: 0} comments " +
                        "completed. Open the next unvisited note card."
                    prematureDone = true
                    break
                }
            }
            // The learned shortcut may just have finished the whole note (type/album/send/back); the local model
            // then keeps echoing the plan's comment line on the list (or gives up with DONE). Ask with a one-line
            // plan: pick the next unvisited card.
            if ((d.kind == "type" && (tracker?.completedCount ?: 0) > 0) || prematureDone) {
                history += "The app's learned shortcut already did the old comment lines (输入/相册/发送/返回) for " +
                    "the previous note. You are on the search results list now; progress is " +
                    "${tracker?.completedCount ?: 0}/${tracker?.targetCount ?: 0}. Tap the next unvisited note " +
                    "card (reply TAP with its point)."
                // Fresh history + a one-line plan: pick the next unvisited card (mirror/OCR fallback inside).
                recoverListChoice(s, tracker)?.let { choice ->
                    r = choice.res; d = choice.decision; text = choice.text
                    if (d.kind == "done") return finishDone(r, s, value)
                }
            }
            if (d.kind == "type" || d.kind == "done") {
                history += "Still tried to TYPE/DONE on the search results list; waiting briefly for a fresh frame."
                record(Action("wait"), semanticHint(r), false, null)
                return true
            }
            // The retry chatter above is for this step only; keep it out of the next model call's 5-line history
            // so the next step (e.g. tapping 说点什么 on the note just opened) is not confused by it.
            history.clear()
            history.addAll(historyBefore)
        }
        // A tap on the search results header chrome (tabs, filter chip rows, AI 总结 card or search suggestions) is
        // never a note card, even when its y falls inside CARD_MIN_Y..CARD_MAX_Y (Redmi: 「搭子组队」 chip at
        // y≈175‰). The list TYPE retry above can return such a tap directly, so validate every list tap before it runs.
        val listTapTracker = listTracker
        if (d.kind == "tap" && listTapTracker != null &&
            listTapTracker.screen == ListVisitTracker.Screen.LIST && listTapTracker.isInAppFlow()
        ) {
            val chrome = listOcrChrome(s)
            // 全部≡ is header chrome by position, but while filters are pending it is the step to take (the
            // scripted filter flow or the model both tap it) — only note-card chrome must be rejected.
            val filterToggleTap = listTapTracker.wantsFilterToggle(
                tapAction(d.x, d.y, s.width.toDouble(), s.height.toDouble()), semanticHint(r),
            )
            if (chrome != null && inListChrome(chrome, s, d.x, d.y) && !filterToggleTap) {
                val historyBefore = history.toList()
                history += "Not accepted: that is page chrome (search bar, tabs, filter chips, AI summary card or " +
                    "search suggestions); tap a regular note card below it on the results list."
                val choice = recoverListChoice(s, listTapTracker)
                if (choice != null) {
                    r = choice.res; d = choice.decision; text = choice.text
                    history.clear()
                    history.addAll(historyBefore)
                    if (d.kind == "done") return finishDone(r, s, value)
                } else {
                    history.clear()
                    history.addAll(historyBefore)
                    history += "Waiting briefly for a fresh frame instead of tapping list page chrome."
                    record(Action("wait"), semanticHint(r), false, null)
                    return true
                }
            }
        }
        val known = { name: String -> phone.isInstalled(name) }
        // A step "打开X" naming an app we know always goes through Open, whatever op the model picked. Not twice in a row.
        val stepApp = appFromStep(text, known)
        if (stepApp.isNotEmpty() && d.kind != "type" && listTracker?.isInAppFlow() != true && !(prev == "open" && lastOpen == stepApp)) d = Decision("open")
        val hint = semanticHint(r)
        val fromScript = r.step == "script" || pendingScriptSlot != null
        val scriptSlot = pendingScriptSlot
        pendingScriptSlot = null
        if (d.kind == "handback" && d.reason == "unsure") {
            if (stepApp.isNotEmpty()) d = Decision("open") else {
                val quoted = textFromStep(text)
                if (quoted.isNotEmpty() && runCatching { phone.type(quoted) }.isSuccess) {
                    value(quoted); record(Action("type", text = quoted), hint, fromScript, scriptSlot); return true
                }
            }
        }
        if (d.kind == "handback" && d.reason == "wait") { delay(1000); record(Action("wait"), hint, fromScript, scriptSlot); return true }
        if (d.kind == "handback" && d.reason == "home") {
            if (runCatching { phone.home() }.isSuccess) { record(Action("home"), hint, fromScript, scriptSlot); return true }
        }
        if (d.kind == "handback" && d.reason == "unsure") return handBack("unsure") // unattended: no guesses
        if (d.kind == "handback") return handBack(d.reason)

        if (d.kind == "type" || d.kind == "open") {
            var v = if (d.kind == "open") stepApp else ""
            if (v.isEmpty() && d.kind == "type") v = scriptedTypeText.orEmpty()
            scriptedTypeText = null
            if (v.isEmpty()) v = planner(s, Ask(d.kind, plan, historyText(history), text))
            if (v.isEmpty()) return handBack((if (d.kind == "type") TYPE_HELP else OPEN_HELP) + " ($text)")
            value(v)
            val ok = if (d.kind == "type") {
                record(Action("type", text = v), hint, fromScript, scriptSlot)
                val typed = runCatching { phone.type(v) }.isSuccess
                if (typed) repairDuplicatedPaste(v)
                typed
            } else {
                record(Action("open", app = v), hint, fromScript, scriptSlot); lastOpen = v
                val opened = runCatching { phone.open(v) }.getOrDefault(false)
                if (opened) true
                else runCatching { phone.home() }.isSuccess.also {
                    // Not installed under that name or blocked in background (MIUI): go Home and tell the model to find the icon.
                    if (it) {
                        record(Action("home"), hint, false, null)
                        history += "OPEN \"$v\" was blocked by the system or not found; you are on the Home screen now. " +
                            "Swipe left/right across home pages or open the app drawer to find and tap the \"$v\" icon instead of calling OPEN again."
                    }
                }
            }
            return ok || handBack("${d.kind} \"$v\"")
        }

        when (d.kind) {
            "tap" -> {
                if (!allowed(text)) return true
                phone.tap(s, d.x, d.y, text); record(tapAction(d.x, d.y, s.width.toDouble(), s.height.toDouble()), hint, fromScript, scriptSlot)
            }
            "swipe" -> { phone.swipe(s, d.direction); record(Action("swipe", direction = d.direction), hint, fromScript, scriptSlot) }
            "back" -> { phone.back(); record(Action("back"), hint, fromScript, scriptSlot) }
        }
        return true
    }

    /** Finishes a run the model (or an OCR/guard fallback) answered DONE for; false ends the loop here. */
    private suspend fun finishDone(r: ActResult, s: Shot, value: (String) -> Unit): Boolean {
        val text = r.text
        if (part != null) { partDone = true; history += "part done: ${r.answer.trim().ifEmpty { text }}"; return false }
        // A tracked preset run has not reached its comment target yet (e.g. the vision model answered DONE on the
        // opening 发现 feed): keep the run going and wait for a fresh frame; a second consecutive refusal hands the
        // run back to the person instead of reporting a false "done".
        listTracker?.guardDone()?.let { why ->
            history += why
            if (why.startsWith(ListVisitTracker.REPLY_PENDING_PREFIX)) {
                replyDoneWaits++
                if (replyDoneWaits >= 2) {
                    replyDoneWaits = 0
                    return handBack(REPLY_DONE_HELP)
                }
                record(Action("wait"), "一级评论回复未完成不结束", false, null)
                return true
            }
            prematureDoneWaits++
            if (prematureDoneWaits >= 2) {
                prematureDoneWaits = 0
                return handBack(PREMATURE_DONE_HELP)
            }
            record(Action("wait"), "未达目标不结束", false, null)
            return true
        }
        recorder?.audit(goalText(), s)?.let { reason ->
            // iOS recordAudit: the run goes on to fix what the check found
            history += reason
            value(reason); action = null; ocrKind = AUDIT
            return true
        }
        takeRecords()
        val records = recorder?.book?.all().orEmpty()
        if (records.isNotEmpty() && listSaved == null) listSaved = saveResult(goal, "# $goal\n\n" + records.joinToString("\n") { "- $it" } + "\n")
        val listed = (ocrRunner?.notebook.orEmpty() + records).joinToString("\n")
        state = state.copy(answer = listOf(r.answer.trim(), listed).filter { it.isNotEmpty() }.joinToString("\n\n"))
        end("done", listed.ifEmpty { "done" })
        return false
    }

    /**
     * Some IMEs (ColorOS + Sogou on OPPO PAAM00: keyboard visible, a single `key ctrl+v`) occasionally paste the same
     * clipboard text twice. Verify the comment box on a fresh frame; when the comment shows twice, trim the trailing
     * copy with backspaces so exactly one comment is sent. No-op while the comment sheet isn't open (search text is
     * fine and search suggestions repeat the keyword) or when OCR reads a single copy.
     */
    private suspend fun repairDuplicatedPaste(text: String) {
        val runner = ocrRunner ?: return
        val tracker = listTracker ?: return
        if (HidCommands.isTypable(text) || tracker.screen != ListVisitTracker.Screen.DETAIL || !tracker.isCommentSheetOpen) return
        if (norm(text).length < 4) return
        delay(350)
        val s1 = runCatching { phone.shot() }.getOrNull() ?: return
        val lines1 = runCatching { runner.lines(s1) }.getOrNull() ?: return
        // Only the comment input box (upper part of the sheet): Sogou mirrors the clipboard text in its candidate
        // strip above the keyboard, which would otherwise read as a second copy and make us delete the only one.
        val box1 = lines1.filter { it.cy < s1.height * PASTE_BOX_BAND }
        if (countApprox(box1.joinToString(" ") { it.text }, text) < 2) return
        val n = text.codePointCount(0, text.length)
        history += "Paste appeared twice on screen; removing the duplicate copy ($n backspaces)."
        runCatching { phone.erase(n) }
        delay(350)
        val s2 = runCatching { phone.shot() }.getOrNull() ?: return
        val lines2 = runCatching { runner.lines(s2) }.getOrNull() ?: return
        val box2 = lines2.filter { it.cy < s2.height * PASTE_BOX_BAND }
        if (countApprox(box2.joinToString(" ") { it.text }, text) >= 2) {
            history += "Duplicate paste is still visible after $n backspaces."
        }
    }

    /** A plan line the app runs itself with OCR; null: not done that way, the model's own action goes on. */
    private suspend fun runOcrStep(step: OcrStep, s: Shot, value: (String) -> Unit): Boolean? {
        val runner = ocrRunner ?: return null
        when (step) {
            is OcrStep.Tap -> {
                if (!allowed(step.words)) return true
                // OCR failing is no reason to stop: the model's own point is the fallback
                val found = try { runner.place(step.words, s) } catch (e: CancellationException) { throw e } catch (e: Exception) { TapText.Found.None }
                if (found !is TapText.Found.At) {
                    history += "tap \"${step.words}\" by its words: ${TapText.miss(step.words, found)}; OCR could not tap it — if it is visible on the screenshot, reply TAP with its x/y instead of waiting"
                    return null
                }
                value(step.words)
                phone.tap(s, found.x, found.y, step.words); record(tapAction(found.x, found.y, s.width.toDouble(), s.height.toDouble()), stepHint = step.words)
                return true
            }
            is OcrStep.Wait -> {
                val tracker = listTracker
                val o = if (tracker != null && tracker.isCommentPromptWait(step.text)) {
                    runner.wait(step) { lines ->
                        if (tracker.screen == ListVisitTracker.Screen.DETAIL) tracker.unavailableNoteReason(lines) else null
                    }
                } else {
                    runner.wait(step)
                }
                val unavailable = o.stop
                    ?: if (!o.ok && tracker != null && tracker.screen == ListVisitTracker.Screen.DETAIL) "wait timeout (${o.line})" else null
                if (unavailable != null) {
                    // Dead note / image viewer / any screen without the comment bar: let the model tap the visible
                    // '<' back arrow (hardware Back is not mapped on ColorOS) instead of waiting for a person.
                    value("跳过不可评论笔记（$unavailable）")
                    deadNoteSkip = unavailable
                    return null
                }
                history += "{\"action\": \"wait\", \"text\": ${org.json.JSONObject.quote(step.text)}} -> ${o.line}"
                value(o.line); action = null; ocrKind = "wait"
                return o.ok || handBack("wait: ${o.line}")
            }
            is OcrStep.Each, is OcrStep.Collect -> {
                val o = if (step is OcrStep.Each) runner.each(step) else runner.collect(step as OcrStep.Collect)
                takeRecords()
                emptyLists = if (o.added == 0) emptyLists + 1 else 0
                var line = o.line
                val kept = runner.notebook + recorder?.book?.all().orEmpty()
                if (o.listDone && kept.isNotEmpty()) {
                    val path = saveResult(goal, "# $goal\n\n" + kept.joinToString("\n") { "- $it" } + "\n").also { listSaved = it }
                    line += if (path != null) ". The list is done and saved to $path: finish with done" else ". The list is done: finish with done"
                }
                history += line
                value(line); action = null; ocrKind = if (step is OcrStep.Each) "each" else "collect"
                // the same list step bringing nothing twice: another round would only scroll on
                if (!o.ok || emptyLists >= 2) return handBack(line)
                return true
            }
        }
    }
}
