package ai.manina.agent.run

import ai.manina.agent.act.Action
import kotlin.math.abs

/**
 * Runtime memory ledger and anti-revisit guard for multi-item list-detail-comment loops
 * (such as parameterized Xiaohongshu search-and-comment runs).
 *
 * Tracks:
 * 1. Completed comment count and rotated comment templates across the whole run (immune to 5-step history truncation).
 * 2. Visited card coordinates on the current list screen, shifted vertically by [SWIPE_SHIFT_Y] on `SWIPE_UP` /
 *    `SWIPE_DOWN` so partially visible residual cards at the top edge after a gentle half-screen scroll remain locked.
 * 3. In-detail single-comment guard preventing a second comment tap on the bottom bar (`y > CARD_MAX_Y`) after sending,
 *    while filtering out right-edge floating promo close buttons (`x > CARD_MAX_X`).
 */
class ListVisitTracker(
    val targetCount: Int = 0,
    val commentPool: List<String> = emptyList(),
    val searchKeyword: String = "",
) {
    enum class Screen { SEARCHING, LIST, DETAIL }

    data class Spot(val x: Int, val y: Int) {
        fun near(otherX: Int, otherY: Int): Boolean =
            abs(x - otherX) <= CARD_RADIUS_X && abs(y - otherY) <= CARD_RADIUS_Y

        override fun toString(): String = "($x, $y)"
    }

    var screen: Screen = if (searchKeyword.isNotBlank()) Screen.SEARCHING else Screen.LIST
        private set

    private var typedSearch = false
    private val visitedSpots = mutableListOf<Spot>()
    private val comments = mutableListOf<String>()
    private var commentedInCurrentDetail = false
    private var confirmedDetail = false
    private var openedCommentSheet = false
    private var sendTapsAfterType = 0
    private var lastExitHadSingleSendTap = false
    private var detailSwipes = 0
    var pageScrolls: Int = 0
        private set
    private var justScrolledList = false

    val visitedOnPage: List<Spot> get() = visitedSpots.toList()
    val completedComments: List<String> get() = comments.toList()
    val completedCount: Int get() = comments.size
    val isTargetReached: Boolean get() = targetCount > 0 && completedCount >= targetCount

    /** Next rotated comment template to use for the upcoming note, or null if no pool exists. */
    fun nextComment(): String? =
        if (commentPool.isEmpty()) null else commentPool[completedCount % commentPool.size]

    /** Updates state after an action [a] finished with screen change outcome [changed]. */
    fun onAction(a: Action, changed: Boolean) {
        when (screen) {
            Screen.SEARCHING -> onSearching(a, changed)
            Screen.LIST -> onList(a, changed)
            Screen.DETAIL -> onDetail(a, changed)
        }
    }

    private fun onSearching(a: Action, changed: Boolean) {
        if (a.action == "type" && a.text.isNotBlank()) {
            typedSearch = true
            return
        }
        if (!typedSearch || a.action != "tap" || !changed) return
        val x = a.x ?: return
        val y = a.y ?: return
        val confirmedTopOrIme = y <= SEARCH_BAR_MAX_Y || (x >= IME_CONFIRM_MIN_X && y >= IME_CONFIRM_MIN_Y)
        if (confirmedTopOrIme) {
            screen = Screen.LIST
            visitedSpots.clear()
        } else if (isCardSpot(x, y)) {
            visitedSpots.clear()
            rememberSpot(x, y)
            enterDetail()
        }
    }

    private fun onList(a: Action, changed: Boolean) {
        if (a.action == "type" && a.text.isNotBlank()) {
            if (searchKeyword.isNotBlank() && a.text.trim() == searchKeyword) {
                visitedSpots.clear()
                lastExitHadSingleSendTap = false
            } else {
                // Self-heal: still inside the previous note detail typing a comment.
                val rollBackDraft = lastExitHadSingleSendTap && comments.isNotEmpty()
                enterDetail()
                if (rollBackDraft) comments.removeAt(comments.lastIndex)
                recordCommentText(a.text)
            }
            return
        }
        if (a.action == "swipe" && (a.direction == "up" || a.direction == "down") && changed) {
            shiftSpotsForListSwipe(a.direction)
            pageScrolls++
            justScrolledList = true
            lastExitHadSingleSendTap = false
            return
        }
        if (a.action == "tap" && changed) {
            val x = a.x ?: return
            val y = a.y ?: return
            if (y > CARD_MAX_Y && lastExitHadSingleSendTap) {
                // Self-heal (run a88f383e #12->#15): 1st send tap only cleared focus and '<' only closed the sheet;
                // tapping the bottom "说点什么…" bar proves we are still on the SAME note retrying the unsent draft.
                if (comments.isNotEmpty()) comments.removeAt(comments.lastIndex)
                enterDetail()
                confirmedDetail = true
                openedCommentSheet = true
                lastExitHadSingleSendTap = false
                return
            }
            if (isCardSpot(x, y)) {
                rememberSpot(x, y)
                justScrolledList = false
                lastExitHadSingleSendTap = false
                enterDetail()
            }
        }
    }

    private fun onDetail(a: Action, changed: Boolean) {
        when (a.action) {
            "type" -> {
                val t = a.text.trim()
                if (t.isEmpty()) return
                if (searchKeyword.isNotBlank() && t == searchKeyword) {
                    screen = Screen.SEARCHING
                    typedSearch = true
                    visitedSpots.clear()
                    return
                }
                recordCommentText(t)
            }
            "tap" -> {
                val x = a.x ?: return
                val y = a.y ?: return
                if (y > CARD_MAX_Y) {
                    // Bottom comment bar ("说点什么…")
                    confirmedDetail = true
                    openedCommentSheet = true
                    sendTapsAfterType = 0
                } else if (x >= SEND_BTN_MIN_X && y in SEND_BTN_MIN_Y..CARD_MAX_Y && (openedCommentSheet || commentedInCurrentDetail)) {
                    // Red "发送" button on the half-screen comment sheet (BLE paste often takes 2 taps: focus then send)
                    confirmedDetail = true
                    sendTapsAfterType++
                    if (sendTapsAfterType >= 2) openedCommentSheet = false
                } else if (x <= BACK_CORNER_MAX_X && y <= BACK_CORNER_MAX_Y && changed) {
                    if (openedCommentSheet && sendTapsAfterType == 0) {
                        // Tapping the upper backdrop before tapping Send only dismissed the input sheet.
                        openedCommentSheet = false
                    } else {
                        lastExitHadSingleSendTap = commentedInCurrentDetail && sendTapsAfterType == 1
                        screen = Screen.LIST
                    }
                }
            }
            "back" -> if (changed) {
                if (openedCommentSheet && sendTapsAfterType == 0) {
                    openedCommentSheet = false
                } else {
                    lastExitHadSingleSendTap = commentedInCurrentDetail && sendTapsAfterType == 1
                    screen = Screen.LIST
                }
            }
            "swipe" -> if ((a.direction == "up" || a.direction == "down") && changed) {
                detailSwipes++
                if (!confirmedDetail && detailSwipes >= 2) {
                    // Self-heal: previous tap was an in-list filter/chip rather than a detail page.
                    screen = Screen.LIST
                    shiftSpotsForListSwipe(a.direction)
                    pageScrolls++
                    justScrolledList = true
                }
            }
        }
    }

    private fun isCardSpot(x: Int, y: Int): Boolean =
        x in CARD_MIN_X..CARD_MAX_X && y in CARD_MIN_Y..CARD_MAX_Y

    /**
     * Coords.swipePath("up") glides from y=0.72 to y=0.30 (Δy = -420 in 0..1000).
     * Shifting visited spots instead of clearing all of them keeps residual half-cards at the top
     * of the viewport locked while freeing the middle/lower viewport for newly revealed cards.
     */
    private fun shiftSpotsForListSwipe(direction: String) {
        val dy = if (direction == "up") -SWIPE_SHIFT_Y else SWIPE_SHIFT_Y
        val shifted = visitedSpots.mapNotNull { s ->
            val ny = s.y + dy
            if (ny in LIST_VISIBLE_MIN_Y..CARD_MAX_Y) Spot(s.x, ny) else null
        }
        visitedSpots.clear()
        visitedSpots.addAll(shifted)
    }

    private fun rememberSpot(x: Int, y: Int) {
        if (visitedSpots.none { it.near(x, y) }) visitedSpots += Spot(x, y)
    }

    private fun enterDetail() {
        screen = Screen.DETAIL
        commentedInCurrentDetail = false
        confirmedDetail = false
        openedCommentSheet = false
        sendTapsAfterType = 0
        detailSwipes = 0
    }

    private fun recordCommentText(raw: String) {
        val cleaned = raw.replace("\b", "").trim()
        if (cleaned.isEmpty()) return
        confirmedDetail = true
        openedCommentSheet = true
        sendTapsAfterType = 0
        if (!commentedInCurrentDetail) {
            commentedInCurrentDetail = true
            comments += cleaned
        } else if (comments.isNotEmpty()) {
            comments[comments.lastIndex] = cleaned
        }
    }

    /**
     * Checks a proposed action [next] before sending it to the board.
     * Blocks:
     * - Re-opening an already-visited card (including shifted residual top cards after `SWIPE_UP`) on [Screen.LIST].
     * - Opening extra cards after reaching [targetCount] on [Screen.LIST].
     * - Tapping the bottom comment bar (`y > CARD_MAX_Y`) a second time on the same note in [Screen.DETAIL] after sending.
     */
    fun guard(next: Action): String? {
        if (next.action != "tap") return null
        val x = next.x ?: return null
        val y = next.y ?: return null

        if (screen == Screen.DETAIL) {
            if (y > CARD_MAX_Y && commentedInCurrentDetail && sendTapsAfterType >= 1) {
                return "${SAME_NOTE_PREFIX}You already typed and tapped Send on this note. " +
                    "Never open the bottom comment bar a second time on the same note! " +
                    "If the red Send button is still visible on the half-screen sheet, tap Send (~891, 661); " +
                    "if the sheet already closed, tap the top-left '<' back arrow (52, 70) immediately to return to the list."
            }
            return null
        }

        if (screen != Screen.LIST) return null
        if (y !in CARD_MIN_Y..CARD_MAX_Y || x !in CARD_MIN_X..CARD_MAX_X) return null
        if (isTargetReached) {
            return "$TARGET_PREFIX$completedCount/$targetCount comments are already completed. " +
                "Do NOT open another note card; reply with DONE and summarize the completed comments now."
        }
        val hit = visitedSpots.firstOrNull { it.near(x, y) } ?: return null
        return "$REVISIT_PREFIX$hit on this list screen was already opened in this run " +
            "(locked positions on this screen: ${visitedSpots.joinToString()}). Do NOT tap already-visited or top-edge residual cards; " +
            "tap a fully visible unvisited note card further down (y >= 250) or execute SWIPE_UP to gently scroll for new notes."
    }

    /** Stronger second-round rejection message when the model repeats a blocked tap. */
    fun insist(previousReason: String): String = when {
        previousReason.startsWith(TARGET_PREFIX) ->
            "${TARGET_PREFIX}You already finished $completedCount/$targetCount comments. Reply with DONE immediately."
        previousReason.startsWith(SAME_NOTE_PREFIX) ->
            "${SAME_NOTE_PREFIX}Do NOT comment twice on this note. Tap the top-left '<' back button (x=52, y=70) right now to exit to the list."
        else ->
            "${REVISIT_PREFIX}You tried to tap an already-visited card a second time (${visitedSpots.joinToString()}). " +
                "Tap a different fully visible unvisited card below or reply with SWIPE_UP right now."
    }

    /** Persistent concise progress block appended to `goalText()` on every step so the stateless model never forgets. */
    fun promptSection(): String {
        if (screen == Screen.SEARCHING && completedCount == 0 && visitedSpots.isEmpty()) return ""
        return buildString {
            append("\n\n[运行时实时进度账本（系统自动统计，请严格以此为准）]")
            if (targetCount > 0) {
                append("\n- 当前评论进度：已完成 ").append(completedCount).append(" / ").append(targetCount).append(" 条")
            } else if (completedCount > 0) {
                append("\n- 当前评论进度：已完成 ").append(completedCount).append(" 条")
            }
            if (screen == Screen.DETAIL && commentedInCurrentDetail && sendTapsAfterType >= 1) {
                append("\n- 【本篇状态】：本篇笔记已输入评论并点击过发送！若半屏评论框和右侧红色「发送」按钮仍在屏幕上，请再点 1 次红色「发送」；若半屏评论框已收起，请立即点左上角 `<` (52, 70) 返回列表，严禁再点底部「说点什么…」发第二条！")
            }
            if (isTargetReached) {
                append("\n- 【已达目标条数】：累计评论已达标！若半屏评论浮层已收起，请立即输出 DONE（或先点左上角 `<` 返回列表后立即输出 DONE）结束并汇总结果，严禁再点开新的笔记卡片！")
            } else {
                nextComment()?.let { next ->
                    val idx = (completedCount % commentPool.size) + 1
                    append("\n- 下一篇笔记评论请轮换使用话术 #").append(idx).append("：「").append(next).append("」")
                }
            }
            if (visitedSpots.isNotEmpty()) {
                append("\n- 当前列表屏禁点坐标（含已评及上滑残留旧卡片）：").append(visitedSpots.joinToString(", "))
                    .append(" —— 回到列表页时严禁点击这些坐标附近（±135）的卡片！请优先点击屏幕中下部封面标题完整可见的未评新卡片（y >= 250），若当前屏所有可见完整普通笔记均已评完，请立即执行 SWIPE_UP 轻滑翻页！")
            } else if (justScrolledList) {
                append("\n- 翻页提示：刚刚已执行 SWIPE_UP 向上轻滑约半屏（累计翻页 ").append(pageScrolls)
                    .append(" 次），忽略顶部紧贴分类栏（y < 240）仅露半截尾巴的残留卡片，请优先打开中下部完整可见的新笔记卡片。")
            }
        }
    }

    companion object {
        const val CARD_MIN_X = 35
        const val CARD_MAX_X = 900
        const val CARD_MIN_Y = 175
        const val CARD_MAX_Y = 905
        const val CARD_RADIUS_X = 150
        const val CARD_RADIUS_Y = 135
        const val SWIPE_SHIFT_Y = 420
        private const val LIST_VISIBLE_MIN_Y = 130
        private const val SEARCH_BAR_MAX_Y = 174
        private const val BACK_CORNER_MAX_X = 145
        private const val BACK_CORNER_MAX_Y = 145
        private const val SEND_BTN_MIN_X = 780
        private const val SEND_BTN_MIN_Y = 520
        private const val IME_CONFIRM_MIN_X = 820
        private const val IME_CONFIRM_MIN_Y = 850

        const val REVISIT_PREFIX = "Not done: card near "
        const val TARGET_PREFIX = "Not done: target reached — "
        const val SAME_NOTE_PREFIX = "Not done: already commented on this note — "

        private val KEYWORD_REGEX = Regex("""(?m)^-\s*(?:搜索关键字|Search Keyword)[：:]\s*(.+)$""")
        private val TARGET_REGEX = Regex("""(?m)^-\s*(?:目标评论条数|Target Comments?)[：:]\s*(\d+)""")
        private val COMMENT_ITEM_REGEX = Regex("""^\s*\d+\.\s+(.+)$""")

        /** Parses target count, search keyword, and comment pool from a rendered preset goal. */
        fun forPresetGoal(goal: String): ListVisitTracker {
            val keyword = KEYWORD_REGEX.find(goal)?.groupValues?.get(1)?.trim().orEmpty()
            val target = TARGET_REGEX.find(goal)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val lines = goal.lines()
            val poolHeaderIdx = lines.indexOfFirst {
                it.contains("评论话术池") || it.contains("Comment Pool", ignoreCase = true)
            }
            val pool = mutableListOf<String>()
            if (poolHeaderIdx >= 0) {
                for (i in (poolHeaderIdx + 1) until lines.size) {
                    val m = COMMENT_ITEM_REGEX.matchEntire(lines[i]) ?: break
                    m.groupValues[1].trim().takeIf { it.isNotEmpty() }?.let { pool += it }
                }
            }
            return ListVisitTracker(
                targetCount = target,
                commentPool = pool,
                searchKeyword = keyword,
            )
        }
    }
}
