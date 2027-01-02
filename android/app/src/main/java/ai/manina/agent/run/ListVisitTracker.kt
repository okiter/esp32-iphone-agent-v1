package ai.manina.agent.run

import ai.manina.agent.act.Action
import ai.manina.agent.ocr.TapText
import ai.manina.agent.ocr.TextLine
import ai.manina.agent.ocr.approxFind
import ai.manina.agent.ocr.norm
import kotlin.math.abs

/**
 * Runtime memory ledger, anti-revisit guard, and adaptive coordinate observer for multi-item
 * list-detail-comment loops (such as parameterized Xiaohongshu search-and-comment runs).
 *
 * Tracks:
 * 1. Completed comment count and rotated comment templates across the whole run (immune to 5-step history truncation).
 * 2. Visited card coordinates on the current list screen, shifted vertically on `SWIPE_UP` / `SWIPE_DOWN`
 *    so partially visible residual cards at the top edge remain locked.
 * 3. In-detail single-comment guard preventing a second comment tap after sending, while filtering out
 *    right-edge floating promo close buttons.
 * 4. Verified UI slot observations fed into [LearnedCoordStore] on successful runs (`status == "done"`), with
 *    automatic demotion back to vision-model localization if a learned shortcut later stalls twice in a row.
 *    No hardcoded device coordinates are stored or emitted here.
 */
class ListVisitTracker(
    val targetCount: Int = 0,
    val commentPool: List<String> = emptyList(),
    val searchKeyword: String = "",
    val aiCommentPrompt: String = "",
    val hasFilterTask: Boolean = false,
    val hasContentFilter: Boolean = false,
    val requiresAlbumEmoji: Boolean = false,
    val albumEmojiPos: Int = 1,
    val filterChips: List<FilterChip> = emptyList(),
    /** When true, [takeScripted] executes coordinate-free actions or trusted learned coordinates from [coordStore]. */
    val scriptedFlow: Boolean = false,
    val coordStore: LearnedCoordStore? = null,
    val coordIntentKey: String = "",
    /** Expected vertical shift (in 0..1000 screen units) of one `SWIPE_UP` / `SWIPE_DOWN` on the list screen. */
    val swipeShiftY: Int = DEFAULT_SWIPE_SHIFT_Y,
    /** Optional first-level comment keyword-match reply sub-flow (after a successful main comment). */
    val replyCustomers: Boolean = false,
    /** Keyword-match reply rules: one keyword -> multiple candidate reply texts (picked at random). */
    val replyMappings: List<ReplyMapping> = emptyList(),
    /** Max first-level comment replies per note; 0 means unlimited. */
    val replyMaxPerNote: Int = 1,
    /** Max comment screens to browse per note; 0 means unlimited. */
    val replyMaxScreens: Int = 3,
    /** Random picker for keyword-match replies; injectable for tests. */
    val replyPicker: (List<String>) -> String = { it.random() },
) {
    enum class Screen { SEARCHING, LIST, FILTERING, DETAIL }
    enum class AlbumState { NONE, PICKING_IMAGE, ATTACHED }
    enum class ReplyStage { NONE, OPEN_COMMENTS, BROWSING, COMPOSING, FINISHING }

    /** Purely semantic filter option inside the XHS 「全部 ≡」 panel (no hardcoded coordinates). */
    data class FilterChip(val dim: String, val label: String) {
        val slot: String get() = LearnedCoordStore.Slots.filterChip(dim, label)
        override fun toString(): String = "$dim=$label"
    }

    /** A deterministic next action the loop performs without asking the model. */
    sealed interface Scripted {
        data class Tap(val x: Int, val y: Int, val label: String, val slot: String? = null) : Scripted
        data class Type(val text: String, val reply: Boolean = false) : Scripted
        data class Done(val answer: String) : Scripted
    }

    data class Spot(val x: Int, val y: Int) {
        fun near(otherX: Int, otherY: Int): Boolean =
            abs(x - otherX) <= CARD_RADIUS_X && abs(y - otherY) <= CARD_RADIUS_Y

        override fun toString(): String = "($x, $y)"
    }

    /** One `关键字｜回复内容1，回复内容2` rule for keyword-match reply mode. */
    data class ReplyMapping(val keyword: String, val replies: List<String>)

    var screen: Screen = if (searchKeyword.isNotBlank()) Screen.SEARCHING else Screen.LIST
        private set

    private var coordScopeKey: String? = null
    private var typedSearch = false
    /** True when OCR shows [searchKeyword] together with search-results chrome (search bar/tabs). */
    private var keywordSeenOnScreen = false
    private var filtersApplied = false
    private var autoOpenFilterAttempted = false
    private val chipsDone = mutableSetOf<String>()
    private var panelConfirmed = false
    private var albumChecked = false
    private var pendingSearchConfirmSpot: Spot? = null
    private var pendingFilterToggleSpot: Spot? = null
    private var pendingFilterToggleSlot: String? = null
    private var detailBackWarned = false
    private var commentSent = false
    private var openedVideoCommentDrawer = false

    // First-level comment keyword-match reply sub-flow state (activated after the main comment is sent).
    private var replyStarted = false
    var replyStage: ReplyStage = ReplyStage.NONE
        private set
    private var replySheetOpen = false
    private var replyTyped = false
    private var replySendTaps = 0
    private var replyScreensViewed = 0
    private var commentSectionVisible = false
    private var replyBottomReached = false
    private var replyEndReason = ""
    private var currentTargetComment: String? = null
    /** Dedupe keys (wrapped block text + each visual line) of [currentTargetComment]. */
    private var currentTargetKeys: List<String> = emptyList()
    /** Last matched target, kept while an OCR-missed reply sheet momentarily hides the comment list. */
    private var pendingReplyTarget: String? = null
    private var pendingReplyTargetKeys: List<String> = emptyList()
    private var currentReplyText = ""
    private var totalReplies = 0
    private var repliesThisNote = 0
    private val repliedComments = mutableListOf<String>()
    private var lastObservedLines: List<String> = emptyList()
    private var lastObservedTextLines: List<TextLine> = emptyList()
    private var observedWidth: Int = 0
    private var replyFailure: String? = null
    private var stalledAction: Action? = null
    private var stalledRepeats = 0
    private var scriptFocusRetrySlot: String? = null

    private val visitedSpots = mutableListOf<Spot>()
    private val comments = mutableListOf<String>()
    private var commentedInCurrentDetail = false
    private var confirmedDetail = false
    private var openedCommentSheet = false
    var albumState: AlbumState = AlbumState.NONE
        private set
    /** Normalized spot of the last album-grid pick (the circle tapped to select a thumbnail). */
    var albumPickSpot: Spot? = null
        private set
    private var photoTabTapped = false
    private var sendTapsAfterType = 0
    private var lastExitHadSingleSendTap = false
    private var detailSwipes = 0
    var pageScrolls: Int = 0
        private set
    private var justScrolledList = false

    // Locally verified coordinates kept until the entire run ends with status == "done".
    private val confirmedRunObservations = linkedMapOf<String, MutableList<Spot>>()
    private val currentFilterObservations = linkedMapOf<String, Spot>()
    private val currentNoteObservations = linkedMapOf<String, Spot>()

    val visitedOnPage: List<Spot> get() = visitedSpots.toList()
    val completedComments: List<String> get() = comments.toList()
    val completedCount: Int get() = comments.size
    val isTargetReached: Boolean get() = targetCount > 0 && completedCount >= targetCount
    val isCommentSheetOpen: Boolean get() = openedCommentSheet || replySheetOpen
    val isReplyFlowStarted: Boolean get() = replyStarted
    val isReplyFlowPending: Boolean get() =
        replyStarted && replyStage != ReplyStage.NONE && replyStage != ReplyStage.FINISHING
    val isReplySheetOpen: Boolean get() = replySheetOpen
    val isCommentSectionVisible: Boolean get() = commentSectionVisible
    val repliesInRun: Int get() = totalReplies
    val repliesForNote: Int get() = repliesThisNote
    val replyScreens: Int get() = replyScreensViewed
    val targetComment: String? get() = currentTargetComment
    val repliedCommentTexts: List<String> get() = repliedComments.toList()
    val replyEnd: String get() = replyEndReason
    /** True while the album picker is open and no thumbnail is picked yet. */
    val isAlbumPickingUnpicked: Boolean
        get() = screen == Screen.DETAIL && albumState == AlbumState.PICKING_IMAGE && !albumChecked
    /** True while the album picker shows a picked thumbnail (before 「完成(1)」). */
    val isAlbumPicked: Boolean
        get() = screen == Screen.DETAIL && albumState == AlbumState.PICKING_IMAGE && albumChecked
    /** True once the loop tapped the album picker's 「照片」 tab for this pick. */
    val albumPhotoTabTapped: Boolean get() = photoTabTapped
    /** True on a freshly opened note detail page before its comment box has been opened or typed in. */
    val isFreshNoteDetail: Boolean get() =
        screen == Screen.DETAIL && !openedCommentSheet && !commentedInCurrentDetail && !commentSent
    val pendingFilterChips: List<FilterChip> get() = filterChips.filter { it.dim !in chipsDone }
    val isFilterPanelConfirmed: Boolean get() = panelConfirmed

    /** Binds the active phone resolution so learned coordinates are isolated per device + resolution + intent. */
    fun bindScreen(width: Int, height: Int) {
        val store = coordStore ?: return
        if (width <= 0 || height <= 0) return
        coordScopeKey = store.scopeKey(coordIntentKey, width, height)
    }

    /** Returns a device-learned trusted coordinate (0..1000) for [slot], or null if not yet learned. */
    fun trustedSpot(slot: String): Spot? {
        val store = coordStore ?: return null
        val scope = coordScopeKey ?: return null
        return store.trusted(scope, slot)
    }

    /** Slot and OCR labels corresponding to the next album-attachment step in [Screen.DETAIL]. */
    fun nextAlbumTarget(): Pair<String, List<String>> = when (albumState) {
        AlbumState.NONE -> LearnedCoordStore.Slots.ALBUM_ICON to emptyList()
        AlbumState.PICKING_IMAGE ->
            if (albumChecked) LearnedCoordStore.Slots.ALBUM_DONE to listOf("完成(1)", "完成")
            else LearnedCoordStore.Slots.albumCheckbox(albumEmojiPos) to emptyList()
        AlbumState.ATTACHED -> LearnedCoordStore.Slots.SEND_ATTACHED to listOf("发送")
    }

    /**
     * Next deterministic action for the current screen, or null to let the vision model locate elements dynamically.
     * Never returns hardcoded coordinates: coordinate taps are emitted only for same-run focus retries or slots that
     * reached device-level trust in [LearnedCoordStore].
     */
    fun takeScripted(): Scripted? {
        if (!scriptedFlow || stalledRepeats >= 3) return null
        when (screen) {
            Screen.SEARCHING -> return pendingSearchConfirmSpot?.let { Scripted.Tap(it.x, it.y, "确认搜索", slot = null) }
            Screen.LIST -> {
                pendingFilterToggleSpot?.let {
                    return Scripted.Tap(it.x, it.y, "全部 ≡ 展开筛选面板", slot = pendingFilterToggleSlot)
                }
                if (isTargetReached) return Scripted.Done("已完成 $completedCount/$targetCount 条笔记评论。")
                if (hasFilterTask && !filtersApplied && visitedSpots.isEmpty()) {
                    trustedSpot(LearnedCoordStore.Slots.FILTER_TOGGLE)?.let {
                        return Scripted.Tap(it.x, it.y, "全部 ≡ 展开筛选面板", slot = LearnedCoordStore.Slots.FILTER_TOGGLE)
                    }
                }
                return null
            }
            Screen.FILTERING -> {
                if (!panelConfirmed) return null
                val next = pendingFilterChips.firstOrNull()
                return if (next != null) {
                    trustedSpot(next.slot)?.let {
                        Scripted.Tap(it.x, it.y, "筛选项 ${next.label}", slot = next.slot)
                    }
                } else {
                    trustedSpot(LearnedCoordStore.Slots.FILTER_COLLAPSE)?.let {
                        Scripted.Tap(it.x, it.y, "^ 收起 筛选面板", slot = LearnedCoordStore.Slots.FILTER_COLLAPSE)
                    }
                }
            }
            Screen.DETAIL -> {
                if (replyStarted && replyStage != ReplyStage.NONE && replyStage != ReplyStage.FINISHING) {
                    if (replyStage == ReplyStage.COMPOSING && replySheetOpen) {
                        if (!replyTyped) {
                            replyTextForTarget()?.let { return Scripted.Type(it, reply = true) }
                        }
                        if (replyTyped) {
                            return trustedSpot(LearnedCoordStore.Slots.SEND_TEXT)?.let {
                                Scripted.Tap(
                                    it.x,
                                    it.y,
                                    "红色发送按钮（回复）",
                                    slot = LearnedCoordStore.Slots.SEND_TEXT,
                                )
                            }
                        }
                    }
                    return null
                }
                if (commentSent) {
                    if (replyStarted && replyStage == ReplyStage.FINISHING && commentSectionVisible) return null
                    return trustedSpot(LearnedCoordStore.Slots.DETAIL_BACK)?.let {
                        Scripted.Tap(it.x, it.y, "左上角 < 返回列表", slot = LearnedCoordStore.Slots.DETAIL_BACK)
                    }
                }
                if (!openedCommentSheet && !commentedInCurrentDetail) return null
                if (!commentedInCurrentDetail) {
                    if (albumState != AlbumState.NONE) return null
                    return nextComment()?.let { Scripted.Type(it) }
                }
                if (!requiresAlbumEmoji) {
                    return if (openedCommentSheet) {
                        trustedSpot(LearnedCoordStore.Slots.SEND_TEXT)?.let {
                            Scripted.Tap(it.x, it.y, "红色发送按钮", slot = LearnedCoordStore.Slots.SEND_TEXT)
                        }
                    } else {
                        trustedSpot(LearnedCoordStore.Slots.DETAIL_BACK)?.let {
                            Scripted.Tap(it.x, it.y, "左上角 < 返回列表", slot = LearnedCoordStore.Slots.DETAIL_BACK)
                        }
                    }
                }
                return when (albumState) {
                    AlbumState.NONE -> trustedSpot(LearnedCoordStore.Slots.ALBUM_ICON)?.let {
                        Scripted.Tap(it.x, it.y, "相册图标", slot = LearnedCoordStore.Slots.ALBUM_ICON)
                    }
                    AlbumState.PICKING_IMAGE -> if (albumChecked) {
                        trustedSpot(LearnedCoordStore.Slots.ALBUM_DONE)?.let {
                            Scripted.Tap(it.x, it.y, "完成 确认相册图片", slot = LearnedCoordStore.Slots.ALBUM_DONE)
                        }
                    } else {
                        trustedSpot(LearnedCoordStore.Slots.albumCheckbox(albumEmojiPos))?.let {
                            Scripted.Tap(
                                it.x,
                                it.y,
                                "勾选相册第 $albumEmojiPos 张",
                                slot = LearnedCoordStore.Slots.albumCheckbox(albumEmojiPos),
                            )
                        }
                    }
                    AlbumState.ATTACHED -> if (openedCommentSheet) {
                        trustedSpot(LearnedCoordStore.Slots.SEND_ATTACHED)?.let {
                            Scripted.Tap(it.x, it.y, "红色发送按钮", slot = LearnedCoordStore.Slots.SEND_ATTACHED)
                        }
                    } else {
                        trustedSpot(LearnedCoordStore.Slots.DETAIL_BACK)?.let {
                            Scripted.Tap(it.x, it.y, "左上角 < 返回列表", slot = LearnedCoordStore.Slots.DETAIL_BACK)
                        }
                    }
                }
            }
        }
    }

    /** Next rotated comment template to use for the upcoming note, or null if no pool exists. */
    fun nextComment(): String? =
        if (commentPool.isEmpty()) null else commentPool[completedCount % commentPool.size]

    /** The rule whose keyword appears in [comment]; the longest matching keyword wins (first on ties). */
    fun bestReplyMapping(comment: String): ReplyMapping? {
        if (comment.isBlank()) return null
        val lower = comment.lowercase()
        val matches = replyMappings.filter { it.keyword.isNotBlank() && lower.contains(it.keyword.lowercase()) }
        if (matches.isEmpty()) return null
        val longest = matches.maxOf { it.keyword.length }
        return matches.first { it.keyword.length == longest }
    }

    /**
     * Reply text for [comment]: a random pick from the replies of the longest matching keyword mapping
     * (null when no mapping keyword matches).
     */
    fun nextReplyForComment(comment: String?): String? {
        if (comment.isNullOrBlank()) return null
        val replies = bestReplyMapping(comment)?.replies.orEmpty()
        return if (replies.isEmpty()) null else replyPicker(replies)
    }

    private fun replyTextForTarget(): String? = nextReplyForComment(currentTargetComment)

    fun shouldAutoOpenFilters(): Boolean =
        screen == Screen.LIST && hasFilterTask && !filtersApplied && visitedSpots.isEmpty() && !autoOpenFilterAttempted

    /**
     * True when [a] is a tap on the list's 全部≡ filter toggle while filter options are still pending. Such a tap is
     * list chrome by position, but it is the one header tap that must go through (the list-chrome gate lets it by).
     */
    fun wantsFilterToggle(a: Action, stepText: String): Boolean {
        if (screen != Screen.LIST || !hasFilterTask || filtersApplied) return false
        val x = a.x ?: return false
        val y = a.y ?: return false
        return isFilterToggle(x, y, stepText)
    }

    /** True once the user flow is already inside Xiaohongshu search/list/detail (prevents reopening home screen). */
    fun isInAppFlow(): Boolean =
        screen != Screen.SEARCHING || typedSearch || visitedSpots.isNotEmpty() || completedCount > 0 || filtersApplied

    /** Marks that the model was already warned once about skipping an uncommented note via `<`. */
    fun noteDetailBackGuardTriggered() { detailBackWarned = true }

    /** Locks a list spot where a fallback card tap changed nothing (e.g., OCR read page chrome as a card title). */
    fun noteUnresponsiveSpot(x: Int, y: Int) {
        if (screen == Screen.LIST) rememberSpot(x, y)
    }

    fun noteAutoOpenFilter() { autoOpenFilterAttempted = true }

    /** Remembers that the album picker's 「照片」 tab was tapped for this pick (no repeat, no retry after a miss). */
    fun noteAlbumPhotoTabTapped() { photoTabTapped = true }

    /**
     * Undoes a wrong album pick (e.g. a video thumbnail: the requirement is the album's first image). Clears the
     * selection, drops the unverified album-checkbox observation, forgets the 「照片」 tab attempt and returns the
     * normalized spot that was picked so the caller can tap it again to unselect.
     */
    fun rejectAlbumPick(): Spot? {
        if (!albumChecked) return null
        albumChecked = false
        photoTabTapped = false
        currentNoteObservations.remove(LearnedCoordStore.Slots.albumCheckbox(albumEmojiPos))
        val spot = albumPickSpot
        albumPickSpot = null
        return spot
    }

    /**
     * True when OCR still shows a note detail page (comment bar or its like/collect/comment row), used to notice that
     * the hardware Back key didn't actually leave the note (ColorOS does not map Esc to Back).
     */
    fun looksLikeNoteDetail(lines: List<String>): Boolean {
        if (lines.isEmpty()) return false
        val joined = lines.joinToString(" ")
        if (NOTE_DETAIL_MARKERS.any { joined.contains(it) }) return true
        return joined.contains("点赞") && joined.contains("收藏")
    }

    /**
     * A tap on the search list opened a note even though the card-box heuristic didn't match it (right column cards
     * reach near the screen edge on 1080-wide phones; a tap at x≈948 opened a note on OPPO, 2026-12-21). OCR shows the
     * note detail; remember the tap so the card stays locked and switch to DETAIL.
     */
    fun enterDetailFromTap(x: Int?, y: Int?) {
        if (screen != Screen.LIST) return
        if (x != null && y != null) rememberSpot(x, y)
        lastExitHadSingleSendTap = false
        enterDetail()
    }

    /** True when a plan wait targets the note detail's comment bar/prompt (「说点什么」). */
    fun isCommentPromptWait(text: String): Boolean {
        val t = text.trim()
        return t.isNotEmpty() && (t.contains("说点什么") || t.contains("评论") || t.lowercase().contains("comment"))
    }

    /**
     * Why the screen shows an unavailable note or the author-profile redirect (「当前内容无法展示」/「跳转Ta的主页」/
     * 作者主页) while waiting for the comment bar, or null. The comment bar never appears there, so the loop goes back
     * to the list and skips the note instead of waiting until a manual hand-back (OPPO PAAM00, 2026-12-21).
     */
    fun unavailableNoteReason(lines: List<String>): String? {
        if (lines.isEmpty()) return null
        val joined = lines.joinToString(" ")
        DEAD_NOTE_MARKERS.firstOrNull { joined.contains(it) }?.let { return it }
        if (PROFILE_MARKERS.all { joined.contains(it) }) return "作者主页"
        return null
    }

    /** True when OCR shows the normal comment bar/prompt, i.e. the note is commentable rather than redirect/profile. */
    fun hasCommentPrompt(lines: List<String>): Boolean =
        lines.any { line -> NOTE_DETAIL_MARKERS.any { line.contains(it) } }

    /**
     * Blocks a plan OCR tap that would undo already-applied search filters (e.g. a stale `tap "全部"` line the model
     * echoed with WAIT after the panel was collapsed), so the loop re-asks the model instead of reopening the panel.
     */
    fun staleOcrTapReason(words: String): String? {
        val w = words.trim()
        if (w.isEmpty()) return null
        if (screen == Screen.FILTERING) {
            val pending = pendingFilterChips
            val doneHit = filterChips.firstOrNull { it.dim in chipsDone && w.contains(it.label) }
            if (doneHit != null) {
                return if (pending.isNotEmpty()) {
                    "${FILTER_CHIPS_PREFIX}「${doneHit.label}」 is already selected. " +
                        "Still to select: ${pending.joinToString()}. Tap「${pending.first().label}」now."
                } else {
                    "${FILTER_DONE_PREFIX}All filter options are already selected. " +
                        "Tap '^ 收起' at the bottom-right of the filter panel to return to the list now."
                }
            }
            return null
        }
        if (screen != Screen.LIST || !hasFilterTask || !filtersApplied) return null
        val isFilterWord = w.contains("全部") || w.contains("收起") || w.contains("筛选") ||
            filterChips.any { w.contains(it.label) }
        if (!isFilterWord) return null
        return "${FILTER_DONE_PREFIX}Search filters are ALREADY applied and collapsed; do NOT tap「$w」again. " +
            "Open an unvisited note card below or execute SWIPE_UP."
    }

    private fun stateSnapshot(): String =
        "$screen|$albumState|$panelConfirmed|${chipsDone.size}|$albumChecked|$openedCommentSheet|" +
            "$commentedInCurrentDetail|$commentSent|$openedVideoCommentDrawer|$completedCount|$pageScrolls|${visitedSpots.size}|" +
            "$pendingSearchConfirmSpot|$pendingFilterToggleSpot|$replyStage|$replySheetOpen|$replyTyped|" +
            "$repliesThisNote|${repliedComments.size}|$currentTargetComment|$replyScreensViewed|$commentSectionVisible|$replyBottomReached"

    /**
     * Observes the current frame's OCR text so [guard] can tell whether the screen is really the
     * search results/topic page for [searchKeyword] (not a stale page left by a previous keyword).
     */
    fun observeScreenTexts(lines: List<String>) {
        observeKeywordTexts(lines)
        lastObservedLines = lines
        lastObservedTextLines = emptyList()
        observeReplyScreen(lines, emptyList())
    }

    /** Geometry-aware observation used by RunLoop so author-badge and indentation checks can use OCR boxes. */
    fun observeScreenLines(lines: List<TextLine>, width: Int = 0, height: Int = 0) {
        if (width > 0 && height > 0) observedWidth = width
        val texts = lines.map { it.text }
        observeKeywordTexts(texts)
        lastObservedLines = texts
        lastObservedTextLines = lines
        observeReplyScreen(texts, lines)
    }

    private fun observeKeywordTexts(lines: List<String>) {
        if (searchKeyword.isBlank()) return
        val want = norm(searchKeyword)
        if (want.isEmpty()) return
        fun shows(line: String): Boolean {
            val n = norm(line)
            if (n.isEmpty()) return false
            // Search bar / topic heading lines are compact; a long note title merely mentioning the keyword is not
            // proof that this is the target keyword's results page.
            if (n.contains(want)) return n.length <= want.length + 2
            return want.length >= 4 && n.length <= want.length + 3 && approxFind(n, want, maxEdits = 1) != null
        }
        val hasKeyword = lines.any(::shows)
        val hasSearchChrome = lines.any { it.contains("搜索") } &&
            lines.any { it.contains("全部") || it.contains("用户") || it.contains("商品") || it.contains("问点点") }
        keywordSeenOnScreen = hasKeyword && hasSearchChrome
    }

    private fun observeReplyScreen(lines: List<String>, geom: List<TextLine>) {
        if (!replyStarted) return
        val hasReplyInput = looksLikeReplyInput(lines)
        val hasCommentSection = looksLikeCommentSection(lines)
        when (replyStage) {
            ReplyStage.OPEN_COMMENTS -> {
                if (hasCommentSection && !hasReplyInput) {
                    commentSectionVisible = true
                    replyStage = ReplyStage.BROWSING
                    if (replyScreensViewed == 0) replyScreensViewed = 1
                    refreshReplyCandidates(geom)
                    noteReplyBottom(lines)
                }
            }
            ReplyStage.BROWSING -> {
                if (hasReplyInput) {
                    replySheetOpen = true
                    replyStage = ReplyStage.COMPOSING
                    replyTyped = false
                    replySendTaps = 0
                    // The sheet hides the comment list; keep the target matched just before it opened.
                    if (currentTargetComment == null) {
                        currentTargetComment = pendingReplyTarget
                        currentTargetKeys = pendingReplyTargetKeys
                    }
                } else {
                    if (hasCommentSection) commentSectionVisible = true
                    refreshReplyCandidates(geom)
                    noteReplyBottom(lines)
                }
            }
            ReplyStage.COMPOSING -> {
                if (hasCommentSection) commentSectionVisible = true
            }
            ReplyStage.FINISHING -> {
                commentSectionVisible = hasCommentSection && !hasReplyInput
            }
            ReplyStage.NONE -> Unit
        }
    }

    private fun startReplyFlowIfEnabled() {
        if (!replyCustomers) return
        replyStarted = true
        replyStage = ReplyStage.OPEN_COMMENTS
        replySheetOpen = false
        replyTyped = false
        replySendTaps = 0
        replyScreensViewed = 0
        commentSectionVisible = false
        replyBottomReached = false
        replyEndReason = ""
        currentTargetComment = null
        currentTargetKeys = emptyList()
        pendingReplyTarget = null
        pendingReplyTargetKeys = emptyList()
        currentReplyText = ""
        repliesThisNote = 0
        repliedComments.clear()
        replyFailure = null
    }

    private fun resetReplyState() {
        replyStarted = false
        replyStage = ReplyStage.NONE
        replySheetOpen = false
        replyTyped = false
        replySendTaps = 0
        replyScreensViewed = 0
        commentSectionVisible = false
        replyBottomReached = false
        replyEndReason = ""
        currentTargetComment = null
        currentTargetKeys = emptyList()
        pendingReplyTarget = null
        pendingReplyTargetKeys = emptyList()
        currentReplyText = ""
        repliesThisNote = 0
        repliedComments.clear()
        replyFailure = null
        lastObservedLines = emptyList()
        lastObservedTextLines = emptyList()
    }

    /** Ends the browsing phase and lets the model close the comment section and return to the list. */
    fun finishReplyBrowsing(reason: String = "回复阶段结束") {
        if (!replyStarted) return
        if (replyStage == ReplyStage.OPEN_COMMENTS || replyStage == ReplyStage.BROWSING ||
            replyStage == ReplyStage.COMPOSING
        ) {
            replyStage = ReplyStage.FINISHING
            replyEndReason = reason
            currentTargetComment = null
        }
    }

    /**
     * Marks the current target as handled without replying: used when OCR finds a keyword line but no
     * 「回复」 entry near it (e.g. text inside a comment image), so the vision model is not sent to the wrong
     * comment. The caller should scroll on; this never increments the reply counters.
     */
    fun discardCurrentTarget() {
        val keys = currentTargetKeys.ifEmpty { pendingReplyTargetKeys }.ifEmpty {
            listOfNotNull(currentTargetComment ?: pendingReplyTarget)
        }
        val knownBefore = repliedComments.toList()
        for (key in keys) {
            if (knownBefore.none { isSameCommentText(it, key) }) repliedComments += key
        }
        currentTargetComment = null
        currentTargetKeys = emptyList()
        pendingReplyTarget = null
        pendingReplyTargetKeys = emptyList()
    }

    /**
     * Why the reply browsing loop should stop now, or null when it should keep browsing /
     * reply to [currentTargetComment]. A target on the current screen is always handled first
     * (so maxScreens=1 still replies on the single screen it is allowed to view).
     */
    fun replyStopReason(): String? {
        if (!replyStarted || replyStage != ReplyStage.BROWSING || replySheetOpen) return null
        if (replyMaxPerNote > 0 && repliesThisNote >= replyMaxPerNote) return "达到每篇最多回复条数"
        if (currentTargetComment != null) return null
        if (replyMaxScreens > 0 && replyScreensViewed >= replyMaxScreens) return "达到最多浏览评论屏数"
        if (replyBottomReached) return "已到评论区底部或无可回复评论"
        return null
    }

    fun consumeReplyFailure(): String? {
        val failure = replyFailure ?: return null
        replyFailure = null
        return failure
    }

    private fun completeReplySent() {
        val keys = currentTargetKeys.ifEmpty { pendingReplyTargetKeys }.ifEmpty {
            listOfNotNull(currentTargetComment ?: pendingReplyTarget)
        }
        if (replyTyped) {
            val knownBeforeReply = repliedComments.toList()
            for (key in keys) {
                if (knownBeforeReply.none { isSameCommentText(it, key) }) repliedComments += key
            }
            totalReplies += 1
            repliesThisNote += 1
        }
        pendingReplyTarget = null
        pendingReplyTargetKeys = emptyList()
        replySheetOpen = false
        replyTyped = false
        replySendTaps = 0
        currentReplyText = ""
        currentTargetComment = null
        currentTargetKeys = emptyList()
        if (replyMaxPerNote > 0 && repliesThisNote >= replyMaxPerNote) {
            replyStage = ReplyStage.FINISHING
            replyEndReason = "达到每篇最多回复条数"
            commentSectionVisible = looksLikeCommentSection(lastObservedLines)
        } else {
            replyStage = ReplyStage.BROWSING
            commentSectionVisible = looksLikeCommentSection(lastObservedLines) || commentSectionVisible
            refreshReplyCandidates(lastObservedTextLines)
            noteReplyBottom(lastObservedLines)
        }
    }

    private fun refreshReplyCandidates(geom: List<TextLine>) {
        if (replyStage != ReplyStage.BROWSING) return
        if (replyMaxPerNote > 0 && repliesThisNote >= replyMaxPerNote) {
            currentTargetComment = null
            currentTargetKeys = emptyList()
            return
        }
        val texts = if (geom.isNotEmpty()) geom.map { it.text } else lastObservedLines
        val authorBadges = geom.filter { isAuthorBadgeText(it.text) }
        val found = mutableListOf<Pair<String, List<String>>>() // visible candidate line to dedupe keys
        texts.forEachIndexed { idx, raw ->
            val text = raw.trim()
            if (!isTargetCustomerComment(text)) return@forEachIndexed
            if (isOwnPostedComment(text)) return@forEachIndexed
            if (geom.isNotEmpty() && idx < geom.size) {
                val tl = geom[idx]
                if (isAuthorBadgeText(tl.text) || isAuthorCommentLine(tl, authorBadges)) return@forEachIndexed
                // Nested replies are indented past the top-level comment column; requirement only replies top-level.
                if (observedWidth > 0 && tl.left > observedWidth * NESTED_COMMENT_LEFT_FRACTION) return@forEachIndexed
            } else {
                val previous = texts.getOrNull(idx - 1)?.trim()
                if (previous != null && isAuthorBadgeText(previous)) return@forEachIndexed
            }
            val blockLines = if (geom.isNotEmpty() && idx < geom.size) {
                commentBlockLines(geom, idx)
            } else {
                listOf(text)
            }
            val blockKey = blockLines.joinToString("")
            val keys = (listOf(blockKey) + blockLines).distinct()
            if (keys.any { isOwnPostedComment(it) }) return@forEachIndexed
            if (repliedComments.any { rec -> keys.any { isSameCommentText(rec, it) } }) return@forEachIndexed
            if (found.none { f -> keys.any { k -> f.second.any { isSameCommentText(it, k) } } }) {
                found += text to keys
            }
        }
        val first = found.firstOrNull()
        currentTargetComment = first?.first
        currentTargetKeys = first?.second.orEmpty()
        if (first != null) {
            pendingReplyTarget = first.first
            pendingReplyTargetKeys = first.second
        }
    }

    private fun isCommentMetaLine(raw: String): Boolean {
        val t = raw.trim()
        if (t.isEmpty()) return false
        if (t.contains("条回复") || t.contains("展开")) return true
        if (t == "回复" || t.equals("reply", ignoreCase = true)) return true
        if (!t.endsWith("回复")) return false
        return t.any { it.isDigit() } || t.contains("前") || t.contains("刚刚") || t.contains("昨天") ||
            t.contains("今天") || t.contains("分钟")
    }

    /**
     * Concatenates the wrapped OCR lines of one comment block (Redmi 8d75233e: a two-line comment had 「能带」 on
     * both lines, so treating each line as a separate comment replied to the same parent twice). Expansion stops at
     * metadata rows, indentation changes, font-height changes and normal gaps between separate comments.
     */
    private fun commentBlockLines(geom: List<TextLine>, index: Int): List<String> {
        val base = geom[index]
        val maxLeftDelta = maxOf(8, (observedWidth * 0.03).toInt())
        fun adjacent(prev: TextLine, cur: TextLine): Boolean {
            val pt = prev.text.trim()
            val ct = cur.text.trim()
            if (pt.isEmpty() || ct.isEmpty() || isCommentMetaLine(pt) || isCommentMetaLine(ct)) return false
            if (isAuthorBadgeText(pt) || isAuthorBadgeText(ct)) return false
            if (abs(prev.left - base.left) > maxLeftDelta) return false
            if (abs(prev.height - cur.height) > maxOf(6, cur.height / 2)) return false
            val gap = cur.top - prev.bottom
            val maxGap = maxOf(8, minOf(prev.height, cur.height).coerceAtLeast(20) / 2)
            return gap >= -6 && gap <= maxGap
        }
        var start = index
        while (start > 0 && adjacent(geom[start - 1], geom[start])) start--
        var end = index
        while (end + 1 < geom.size && adjacent(geom[end], geom[end + 1])) end++
        return geom.subList(start, end + 1).map { it.text.trim() }
    }

    /**
     * Longest common edit tolerance for two OCR readings of the same comment: longer lines accumulate up to two
     * misreads across frames (Redmi 0847defc/56264e8d: 「老师你几排呀这个」→「老师你几排吁这个」→「老师你几持排呀这个」).
     */
    private fun isSimilarCommentText(na: String, nb: String): Boolean {
        if (na.isEmpty() || nb.isEmpty()) return na == nb
        if (na == nb) return true
        val minLen = minOf(na.length, nb.length)
        val maxLen = maxOf(na.length, nb.length)
        val maxEdits = when {
            minLen >= 8 -> maxOf(2, minLen / 4)
            minLen >= 4 -> 1
            else -> return false
        }
        if (maxLen - minLen > maxEdits) return false
        return if (na.length >= nb.length) {
            approxFind(na, nb, maxEdits = maxEdits) != null
        } else {
            approxFind(nb, na, maxEdits = maxEdits) != null
        }
    }

    /** Same comment text (OCR-tolerant), never conflating comments matched to different reply keywords. */
    private fun isSameCommentText(a: String, b: String): Boolean {
        val na = norm(a)
        val nb = norm(b)
        if (na == nb) return true
        val ka = bestReplyMapping(a)?.keyword
        val kb = bestReplyMapping(b)?.keyword
        if (ka != null && kb != null && ka != kb) return false
        return isSimilarCommentText(na, nb)
    }

    private fun isOwnPostedComment(text: String): Boolean {
        val n = norm(text)
        if (n.isEmpty()) return false
        return comments.any { c -> isSimilarCommentText(n, norm(c)) }
    }

    private fun isTargetCustomerComment(text: String): Boolean {
        if (text.isEmpty()) return false
        if (text in COMMENT_UI_EXACT_LABELS) return false
        if (COMMENT_UI_MARKERS.any { text.contains(it) }) return false
        if (!hasSubstantiveText(text)) return false
        // Only first-level comments whose text matches a configured keyword mapping are replied to.
        return bestReplyMapping(text) != null
    }

    private fun hasSubstantiveText(raw: String): Boolean {
        val withoutMentions = MENTION_REGEX.replace(raw, " ")
        return withoutMentions.codePoints().anyMatch { Character.isLetterOrDigit(it) }
    }

    private fun isAuthorBadgeText(raw: String): Boolean {
        val t = raw.trim()
        return t == "作者" || norm(t) == "作者"
    }

    private fun isAuthorCommentLine(tl: TextLine, badges: List<TextLine>): Boolean {
        if (isAuthorBadgeText(tl.text)) return true
        if (badges.isEmpty()) return false
        val h = tl.height.coerceAtLeast(20)
        return badges.any { b ->
            b !== tl && b.cy >= tl.top - h * 3.2 && b.cy <= tl.top + h * 0.4
        }
    }

    private fun looksLikeReplyInput(lines: List<String>): Boolean {
        if (lines.isEmpty()) return false
        // Match one OCR line only: joining lines let a comment meta row ending in 「回复」 and the next
        // comment starting with 「@昵称」 look like the 「回复 @昵称」 reply placeholder (Redmi b2bf0222).
        if (lines.any { REPLY_INPUT_REGEX.containsMatchIn(it.trim()) }) return true
        // Some layouts drop the 「回复 @昵称」 placeholder after focusing; the copy/send toolbar plus a reply
        // label still identifies the reply input sheet.
        val hasSend = lines.any { it.trim() == "发送" || it.trim().equals("send", ignoreCase = true) }
        return hasSend && lines.any { it.contains("回复") || it.contains("reply", ignoreCase = true) }
    }

    private fun looksLikeCommentSection(lines: List<String>): Boolean {
        if (lines.isEmpty()) return false
        if (looksLikeReplyInput(lines)) return false
        val joined = lines.joinToString(" ")
        if (COMMENT_SECTION_MARKERS.any { joined.contains(it) }) return true
        // Comment rows carry meta lines like「12-20 浙江 回复」/「刚刚 回复」; several of them identify the panel
        // even when ML Kit misreads the「共 N 条评论」header (Redmi round 2, 2026-12-29).
        val replyMetas = lines.count { raw ->
            val t = raw.trim()
            t.endsWith("回复") && !t.contains("展开") && !t.contains("条回复")
        }
        if (replyMetas >= 2) return true
        if (replyMetas >= 1 && lines.any { it.contains("评论") || it.contains("说点什么") }) return true
        val replyButtons = lines.count { isReplyLinkText(it) }
        if (replyButtons >= 1 && lines.any { it.contains("评论") || it.contains("说点什么") }) return true
        return replyButtons >= 2
    }

    private fun isReplyLinkText(raw: String): Boolean {
        val t = raw.trim()
        val n = norm(t)
        return t == "回复" || n == "回复" || n == "reply"
    }

    private fun hasReplyBottomMarker(lines: List<String>): Boolean {
        if (lines.isEmpty()) return false
        val joined = lines.joinToString(" ")
        return REPLY_BOTTOM_MARKERS.any { joined.contains(it) }
    }

    private fun noteReplyBottom(lines: List<String>) {
        if (hasReplyBottomMarker(lines)) replyBottomReached = true
    }

    private fun isReplySendTap(x: Int, y: Int, stepText: String, scriptSlot: String?): Boolean {
        if (scriptSlot == LearnedCoordStore.Slots.SEND_TEXT) return true
        val hint = shortStepHint(stepText)
        if (nearTrusted(LearnedCoordStore.Slots.SEND_TEXT, x, y)) return true
        if (hint.containsAny("发送", "send") && x >= 600 && y in 200..950) return true
        return replyTyped && isSendButton(x, y, stepText)
    }

    fun onAction(
        a: Action,
        changed: Boolean,
        majorChange: Boolean = changed,
        stepText: String = "",
        fromScript: Boolean = false,
        scriptSlot: String? = null,
    ) {
        val before = stateSnapshot()
        when (screen) {
            Screen.SEARCHING -> onSearching(a, changed, majorChange, stepText)
            Screen.LIST -> onList(a, changed, majorChange, stepText, scriptSlot)
            Screen.FILTERING -> onFiltering(a, changed, majorChange, stepText, fromScript, scriptSlot)
            Screen.DETAIL -> onDetail(a, changed, majorChange, stepText, fromScript, scriptSlot)
        }
        val after = stateSnapshot()
        if (after != before) {
            stalledAction = null
            stalledRepeats = 0
        } else {
            val prev = stalledAction
            stalledRepeats = if (prev != null && Moves.same(a, prev)) stalledRepeats + 1 else 1
            stalledAction = a
        }

        val scope = coordScopeKey
        if (fromScript && scriptSlot != null && coordStore != null && scope != null) {
            val advanced = after != before
            val isFocusDismissOnly = !advanced && changed && !majorChange && scriptSlot in FOCUS_DISMISS_TOLERANT_SLOTS
            if (advanced) {
                scriptFocusRetrySlot = null
                coordStore.recordScriptSuccess(scope, scriptSlot)
            } else if (isFocusDismissOnly && scriptFocusRetrySlot != scriptSlot) {
                // First tap only dismissed MIUI IME focus bar ("单字 >"): allow one retry before counting failure.
                scriptFocusRetrySlot = scriptSlot
            } else {
                scriptFocusRetrySlot = null
                coordStore.recordScriptFailure(scope, scriptSlot)
            }
        } else if (!fromScript) {
            scriptFocusRetrySlot = null
        }
    }

    /** Commits all locally verified slot observations if and only if the full run succeeded (`status == "done"`). */
    fun onRunFinished(succeeded: Boolean) {
        if (!succeeded) {
            currentFilterObservations.clear()
            currentNoteObservations.clear()
            confirmedRunObservations.clear()
            return
        }
        if (commentSent && commentedInCurrentDetail) {
            flushNoteObservations()
        } else {
            currentNoteObservations.clear()
        }
        val store = coordStore ?: return
        val scope = coordScopeKey ?: return
        if (confirmedRunObservations.isNotEmpty()) {
            store.commitRun(scope, confirmedRunObservations)
        }
    }

    private fun onSearching(a: Action, changed: Boolean, majorChange: Boolean, stepText: String) {
        when (a.action) {
            "type" -> {
                val t = a.text.trim()
                if (t.isEmpty()) return
                val isSearchWord = searchKeyword.isNotBlank() &&
                    (t == searchKeyword || t.contains(searchKeyword) || searchKeyword.contains(t))
                if (commentPool.any { it == t } || (searchKeyword.isNotBlank() && !isSearchWord)) {
                    enterDetail()
                    recordCommentText(t)
                    return
                }
                typedSearch = true
                pendingSearchConfirmSpot = null
                return
            }
            "swipe" -> if ((a.direction == "up" || a.direction == "down") && changed) {
                screen = Screen.LIST
                shiftSpotsForListSwipe(a.direction)
                pageScrolls++
                justScrolledList = true
                return
            }
            "tap" -> {
                if (!changed) return
                val x = a.x ?: return
                val y = a.y ?: return
                // 全部≡ opens the filter panel only once the search was typed or the step itself names the button
                // (「全部」). A section heading such as 「1. 搜索准备与筛选」 mentions 筛选, but before a typed search
                // a tap in the same top-left block is a search history / suggestion chip (e.g. 「北京攀岩」 at
                // (148,172)): it only runs the search and lands on the list (Redmi c55c4d7c step 2 → group page).
                val filterHint = shortStepHint(stepText).contains("全部")
                if (isFilterToggle(x, y, stepText)) {
                    if (!typedSearch && !filterHint) {
                        if (majorChange) {
                            pendingSearchConfirmSpot = null
                            screen = Screen.LIST
                            visitedSpots.clear()
                        }
                        return
                    }
                    pendingSearchConfirmSpot = null
                    if (majorChange) {
                        screen = Screen.FILTERING
                        panelConfirmed = true
                        currentFilterObservations.clear()
                        currentFilterObservations[LearnedCoordStore.Slots.FILTER_TOGGLE] = Spot(x, y)
                    } else {
                        screen = Screen.LIST
                        pendingFilterToggleSpot = Spot(x, y)
                    }
                    return
                }
                if (!typedSearch) {
                    if (isBottomCommentBar(x, y, stepText) && majorChange) {
                        enterDetail()
                        confirmedDetail = true
                        openedCommentSheet = true
                    } else if (isBackCorner(x, y, stepText) && majorChange) {
                        // Starting from a residual note detail page and tapping `<` returns directly to the search results list.
                        screen = Screen.LIST
                        visitedSpots.clear()
                    } else if (majorChange && isCardSpot(x, y) && y > SEARCH_BAR_MAX_Y) {
                        visitedSpots.clear()
                        rememberSpot(x, y)
                        enterDetail()
                    }
                    return
                }
                val confirmedTopOrIme = y <= SEARCH_BAR_MAX_Y ||
                    (x >= IME_CONFIRM_MIN_X && y >= IME_CONFIRM_MIN_Y) ||
                    (shortStepHint(stepText).containsAny("搜索", "search") && y <= 240)
                if (confirmedTopOrIme) {
                    if (majorChange) {
                        pendingSearchConfirmSpot = null
                        screen = Screen.LIST
                        visitedSpots.clear()
                    } else {
                        pendingSearchConfirmSpot = Spot(x, y)
                    }
                } else if (majorChange && isCardSpot(x, y)) {
                    pendingSearchConfirmSpot = null
                    visitedSpots.clear()
                    rememberSpot(x, y)
                    enterDetail()
                }
            }
        }
    }

    private fun onList(
        a: Action,
        changed: Boolean,
        majorChange: Boolean,
        stepText: String,
        scriptSlot: String?,
    ) {
        if (a.action == "type" && a.text.isNotBlank()) {
            if (searchKeyword.isNotBlank() && a.text.trim() == searchKeyword) {
                visitedSpots.clear()
                lastExitHadSingleSendTap = false
            } else {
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
            if (isFilterToggle(x, y, stepText) || scriptSlot == LearnedCoordStore.Slots.FILTER_TOGGLE) {
                if (majorChange) {
                    pendingFilterToggleSpot = null
                    pendingFilterToggleSlot = null
                    screen = Screen.FILTERING
                    panelConfirmed = true
                    justScrolledList = false
                    lastExitHadSingleSendTap = false
                    currentFilterObservations.clear()
                    currentFilterObservations[LearnedCoordStore.Slots.FILTER_TOGGLE] = Spot(x, y)
                } else {
                    pendingFilterToggleSpot = Spot(x, y)
                    pendingFilterToggleSlot = scriptSlot
                }
                return
            }
            if (y > CARD_MAX_Y && lastExitHadSingleSendTap) {
                if (comments.isNotEmpty()) comments.removeAt(comments.lastIndex)
                enterDetail()
                confirmedDetail = true
                openedCommentSheet = true
                lastExitHadSingleSendTap = false
                return
            }
            if (majorChange && isCardSpot(x, y)) {
                rememberSpot(x, y)
                justScrolledList = false
                lastExitHadSingleSendTap = false
                enterDetail()
            }
        }
    }

    private fun onFiltering(
        a: Action,
        changed: Boolean,
        majorChange: Boolean,
        stepText: String,
        fromScript: Boolean,
        scriptSlot: String?,
    ) {
        when (a.action) {
            "back" -> if (changed) {
                screen = Screen.LIST
                if (pendingFilterChips.isNotEmpty()) {
                    autoOpenFilterAttempted = false
                    panelConfirmed = false
                    currentFilterObservations.clear()
                }
            }
            "tap" -> {
                val x = a.x ?: return
                val y = a.y ?: return
                val isCollapseAction = scriptSlot == LearnedCoordStore.Slots.FILTER_COLLAPSE ||
                    isFilterCollapse(x, y, stepText) ||
                    (isFilterToggle(x, y, stepText) && panelConfirmed)

                if (!isCollapseAction && pendingFilterChips.isNotEmpty()) {
                    val matched = matchFilterChip(x, y, stepText, scriptSlot)
                    if (matched != null) {
                        val (chip, explicit) = matched
                        if (changed) panelConfirmed = true
                        // Record an explicitly matched chip even when Shot.changed is false: OPPO's selected tint
                        // (pink vs grey, <=15 luma) does not cross the 24 threshold, so a changed-only rule kept the
                        // chip's learned coordinate one run behind the others.
                        if (explicit || fromScript) currentFilterObservations[chip.slot] = Spot(x, y)
                        // A chip's selected tint is too subtle for Shot.changed (pink vs grey differs by <=15 luma, 0
                        // of 16830 pixels above the 24 threshold on OPPO), so the tap's semantic match itself completes
                        // the option; requiring changed here leaves it pending forever once the panel reopens.
                        chipsDone += chip.dim
                        return
                    }
                }
                if (!majorChange) return
                if (isCollapseAction) {
                    if (isFilterToggle(x, y, stepText) && !panelConfirmed) return
                    if (pendingFilterChips.isEmpty()) {
                        filtersApplied = true
                        currentFilterObservations[LearnedCoordStore.Slots.FILTER_COLLAPSE] = Spot(x, y)
                        flushFilterObservations()
                    } else {
                        autoOpenFilterAttempted = false
                        currentFilterObservations.clear()
                    }
                    panelConfirmed = false
                    screen = Screen.LIST
                }
            }
        }
    }

    private fun onDetail(
        a: Action,
        changed: Boolean,
        majorChange: Boolean,
        stepText: String,
        fromScript: Boolean,
        scriptSlot: String?,
    ) {
        when (a.action) {
            "type" -> {
                val t = a.text.trim()
                if (t.isEmpty()) return
                if (replyStarted && replyStage == ReplyStage.COMPOSING) {
                    if (!replyTyped) {
                        replyTyped = true
                        currentReplyText = t
                        replySendTaps = 0
                    }
                    return
                }
                if (searchKeyword.isNotBlank() && t == searchKeyword) {
                    screen = Screen.SEARCHING
                    typedSearch = true
                    visitedSpots.clear()
                    currentNoteObservations.clear()
                    return
                }
                recordCommentText(t)
            }
            "tap" -> {
                val x = a.x ?: return
                val y = a.y ?: return
                if (replyStarted && replyStage != ReplyStage.FINISHING && replyStage != ReplyStage.NONE) {
                    handleReplyTap(x, y, changed, majorChange, stepText, scriptSlot)
                    return
                }
                if (albumState == AlbumState.PICKING_IMAGE) {
                    // The loop's own 照片-tab tap and the undo of a wrong (video) pick never change the selection.
                    if (stepText == ALBUM_PHOTO_TAB_HINT || stepText == ALBUM_UNDO_PICK_HINT) return
                    val doneTapped = scriptSlot == LearnedCoordStore.Slots.ALBUM_DONE || isAlbumDone(x, y, stepText)
                    val backTapped = isBackCorner(x, y, stepText)
                    if (doneTapped) {
                        if (majorChange) {
                            albumState = AlbumState.ATTACHED
                            openedCommentSheet = true
                            confirmedDetail = true
                            albumPickSpot = null
                            photoTabTapped = false
                            currentNoteObservations[LearnedCoordStore.Slots.ALBUM_DONE] = Spot(x, y)
                        } else {
                            // Tapped Done without returning to comment sheet (e.g. button still disabled because checkbox missed).
                            albumChecked = false
                            albumPickSpot = null
                            photoTabTapped = false
                        }
                    } else if (backTapped && majorChange) {
                        albumState = AlbumState.NONE
                        albumChecked = false
                        albumPickSpot = null
                        photoTabTapped = false
                        currentNoteObservations.remove(LearnedCoordStore.Slots.ALBUM_ICON)
                        currentNoteObservations.remove(LearnedCoordStore.Slots.albumCheckbox(albumEmojiPos))
                    } else if (changed && !albumChecked && isAlbumGridSpot(x, y, stepText)) {
                        albumChecked = true
                        albumPickSpot = Spot(x, y)
                        currentNoteObservations[LearnedCoordStore.Slots.albumCheckbox(albumEmojiPos)] = Spot(x, y)
                    }
                    return
                }
                val albumIconTapped = albumState == AlbumState.NONE && !replyStarted &&
                    (openedCommentSheet || commentedInCurrentDetail) &&
                    (scriptSlot == LearnedCoordStore.Slots.ALBUM_ICON || isAlbumIcon(x, y, stepText))
                if (albumIconTapped) {
                    confirmedDetail = true
                    openedCommentSheet = true
                    if (majorChange) {
                        albumState = AlbumState.PICKING_IMAGE
                        currentNoteObservations[LearnedCoordStore.Slots.ALBUM_ICON] = Spot(x, y)
                    }
                } else if (!openedCommentSheet && !commentedInCurrentDetail && x >= 850 && y in 520..800 && majorChange) {
                    confirmedDetail = true
                    openedVideoCommentDrawer = true
                } else if (isBottomCommentBar(x, y, stepText) && majorChange) {
                    confirmedDetail = true
                    openedCommentSheet = true
                    sendTapsAfterType = 0
                } else if ((scriptSlot == LearnedCoordStore.Slots.SEND_TEXT ||
                        scriptSlot == LearnedCoordStore.Slots.SEND_ATTACHED ||
                        isSendButton(x, y, stepText)) &&
                    (openedCommentSheet || commentedInCurrentDetail)
                ) {
                    if (changed) {
                        confirmedDetail = true
                        sendTapsAfterType++
                        if (majorChange || sendTapsAfterType >= 3) {
                            if (majorChange) {
                                commentSent = true
                                val sendSlot = if (requiresAlbumEmoji && albumState == AlbumState.ATTACHED) {
                                    LearnedCoordStore.Slots.SEND_ATTACHED
                                } else {
                                    LearnedCoordStore.Slots.SEND_TEXT
                                }
                                currentNoteObservations[sendSlot] = Spot(x, y)
                                if (replyCustomers && replyStage == ReplyStage.NONE) startReplyFlowIfEnabled()
                            }
                            openedCommentSheet = false
                        }
                    }
                } else if ((scriptSlot == LearnedCoordStore.Slots.DETAIL_BACK || isBackCorner(x, y, stepText)) && changed) {
                    if (openedCommentSheet && sendTapsAfterType == 0) {
                        openedCommentSheet = false
                    } else if (openedVideoCommentDrawer && majorChange) {
                        openedVideoCommentDrawer = false
                    } else if (majorChange) {
                        lastExitHadSingleSendTap = commentedInCurrentDetail && sendTapsAfterType == 1
                        if (commentedInCurrentDetail && (commentSent || !lastExitHadSingleSendTap)) {
                            currentNoteObservations[LearnedCoordStore.Slots.DETAIL_BACK] = Spot(x, y)
                            flushNoteObservations()
                        } else {
                            currentNoteObservations.clear()
                        }
                        screen = Screen.LIST
                    }
                }
            }
            "back" -> {
                if (replyStarted && replyStage != ReplyStage.FINISHING && replyStage != ReplyStage.NONE) {
                    if (replySheetOpen) {
                        // Back closes the reply input sheet; stay in the comment section.
                        replySheetOpen = false
                        replyTyped = false
                        replySendTaps = 0
                        currentReplyText = ""
                        replyStage = ReplyStage.BROWSING
                    }
                    return
                }
                if (stepText.contains(SKIP_NOTE_HINT)) {
                    returnToListFromDetail()
                } else if (changed) {
                    if (albumState == AlbumState.PICKING_IMAGE) {
                        albumState = AlbumState.NONE
                        albumChecked = false
                        albumPickSpot = null
                        photoTabTapped = false
                        currentNoteObservations.remove(LearnedCoordStore.Slots.albumCheckbox(albumEmojiPos))
                    } else if (openedCommentSheet && sendTapsAfterType == 0) {
                        openedCommentSheet = false
                    } else if (openedVideoCommentDrawer && majorChange) {
                        openedVideoCommentDrawer = false
                    } else if (majorChange) {
                        lastExitHadSingleSendTap = commentedInCurrentDetail && sendTapsAfterType == 1
                        if (commentedInCurrentDetail && (commentSent || !lastExitHadSingleSendTap)) {
                            flushNoteObservations()
                        } else {
                            currentNoteObservations.clear()
                        }
                        screen = Screen.LIST
                    }
                }
            }
            "swipe" -> {
                if (replyStarted && (replyStage == ReplyStage.OPEN_COMMENTS || replyStage == ReplyStage.BROWSING ||
                        replyStage == ReplyStage.COMPOSING)
                ) {
                    if (replyStage == ReplyStage.BROWSING && (a.direction == "up" || a.direction == "down")) {
                        if (a.direction == "up") {
                            if (changed) {
                                replyScreensViewed += 1
                                // At the bottom XHS bounces on repeated swipes (pixels change every time);
                                // keep the bottom state while the 「到底了」 marker is still on screen.
                                if (!hasReplyBottomMarker(lastObservedLines)) replyBottomReached = false
                            } else {
                                replyBottomReached = true
                            }
                        }
                    }
                    return
                }
                if ((a.direction == "up" || a.direction == "down") && changed) {
                    detailSwipes++
                    if (!confirmedDetail && detailSwipes >= 2) {
                        screen = Screen.LIST
                        currentNoteObservations.clear()
                        shiftSpotsForListSwipe(a.direction)
                        pageScrolls++
                        justScrolledList = true
                    }
                }
            }
        }
    }

    private fun handleReplyTap(
        x: Int,
        y: Int,
        changed: Boolean,
        majorChange: Boolean,
        stepText: String,
        scriptSlot: String?,
    ) {
        val hint = shortStepHint(stepText)
        when (replyStage) {
            ReplyStage.OPEN_COMMENTS -> {
                if (changed && majorChange && hint.containsAny("评论", "comment") &&
                    !isBackCorner(x, y, stepText) && !isReplySendTap(x, y, stepText, scriptSlot) &&
                    !isBottomCommentBar(x, y, stepText)
                ) {
                    // OCR did not recognize the comment panel: trust the tap that opened it for this frame.
                    replyStage = ReplyStage.BROWSING
                    if (replyScreensViewed == 0) replyScreensViewed = 1
                    commentSectionVisible = true
                    refreshReplyCandidates(lastObservedTextLines)
                }
            }
            ReplyStage.BROWSING -> Unit
            ReplyStage.COMPOSING -> {
                if (isBackCorner(x, y, stepText) && changed) {
                    if (majorChange) {
                        replySheetOpen = false
                        replyTyped = false
                        replySendTaps = 0
                        currentReplyText = ""
                        replyStage = ReplyStage.BROWSING
                    }
                    return
                }
                if (isReplySendTap(x, y, stepText, scriptSlot)) {
                    replySendTaps++
                    if (majorChange) {
                        if (replyTyped) {
                            completeReplySent()
                        } else {
                            replySheetOpen = false
                            replySendTaps = 0
                            replyStage = ReplyStage.BROWSING
                        }
                    } else if (replySendTaps >= 3) {
                        replySendTaps = 0
                        replySheetOpen = false
                        replyTyped = false
                        currentReplyText = ""
                        replyStage = ReplyStage.BROWSING
                        replyFailure = "回复一级评论发送失败（连续点击发送未生效），已停止并交还人工。"
                    }
                    return
                }
                if (changed && majorChange && !replySheetStillVisible(lastObservedLines)) {
                    // The sheet closed without Send (e.g. tapped outside): return to comment browsing.
                    replySheetOpen = false
                    replyTyped = false
                    replySendTaps = 0
                    currentReplyText = ""
                    replyStage = ReplyStage.BROWSING
                    refreshReplyCandidates(lastObservedTextLines)
                }
            }
            else -> Unit
        }
    }

    private fun replySheetStillVisible(lines: List<String>): Boolean =
        looksLikeReplyInput(lines) || lines.any { it.trim() == "发送" || it.trim().equals("send", ignoreCase = true) }

    private fun replyStageGuidance(): String = when (replyStage) {
        ReplyStage.OPEN_COMMENTS ->
            "Tap the bottom-right comment bubble icon to open this note's comment section first."
        ReplyStage.BROWSING ->
            currentTargetComment?.let {
                "Tap the reply entry of the first-level comment「$it」to open the reply input box (do not tap avatar/nickname)."
            } ?: "Swipe up in the comment section to browse more comments."
        ReplyStage.COMPOSING ->
            if (replyTyped) {
                "Tap the red '发送' button to send the reply."
            } else {
                "Type 1 reply for the first-level comment「${currentTargetComment.orEmpty()}」into the open reply input box."
            }
        ReplyStage.FINISHING ->
            "Close the comment section, then tap the top-left '<' back arrow to return to the results list."
        ReplyStage.NONE -> ""
    }

    private fun nearTrusted(slot: String, x: Int, y: Int, rx: Int = 55, ry: Int = 45): Boolean =
        trustedSpot(slot)?.let { abs(it.x - x) <= rx && abs(it.y - y) <= ry } ?: false

    private fun isCardSpot(x: Int, y: Int): Boolean =
        x in CARD_MIN_X..CARD_MAX_X && y in CARD_MIN_Y..CARD_MAX_Y

    /** Strips long multi-step plan sentences so keywords inside later steps (e.g. 发送/收起) never pollute single-tap matching. */
    private fun shortStepHint(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        if (t.length > 36 && t.containsAny("然后", "最后", "再点", "依次", "；", "严禁")) return ""
        return t
    }

    private fun isBackCorner(x: Int, y: Int, stepText: String): Boolean {
        val hint = shortStepHint(stepText)
        return nearTrusted(LearnedCoordStore.Slots.DETAIL_BACK, x, y) ||
            (hint.containsAny("返回", "<", "back") && x <= 260 && y <= 220) ||
            (x <= BACK_CORNER_MAX_X && y <= BACK_CORNER_MAX_Y)
    }

    private fun isFilterToggle(x: Int, y: Int, stepText: String): Boolean {
        val hint = shortStepHint(stepText)
        return nearTrusted(LearnedCoordStore.Slots.FILTER_TOGGLE, x, y) ||
            (hint.containsAny("全部", "筛选", "filter") && x <= 320 && y <= 250) ||
            (x in ALL_TAB_MIN_X..ALL_TAB_MAX_X && y in ALL_TAB_MIN_Y..ALL_TAB_MAX_Y)
    }

    private fun matchesFilterChipLabel(stepText: String): Boolean {
        val hint = shortStepHint(stepText)
        return hint.isNotBlank() && filterChips.any { hint.contains(it.label) }
    }

    private fun isFilterCollapse(x: Int, y: Int, stepText: String): Boolean {
        val hint = shortStepHint(stepText)
        if (hint.containsAny("收起", "collapse") && x >= 350 && y >= 450) return true
        if (matchesFilterChipLabel(stepText)) return false
        return nearTrusted(LearnedCoordStore.Slots.FILTER_COLLAPSE, x, y) ||
            (x in FILTER_COLLAPSE_MIN_X..FILTER_COLLAPSE_MAX_X && y in FILTER_COLLAPSE_MIN_Y..FILTER_COLLAPSE_MAX_Y)
    }

    private fun isBottomCommentBar(x: Int, y: Int, stepText: String): Boolean {
        val hint = shortStepHint(stepText)
        return (y > CARD_MAX_Y && x <= COMMENT_BAR_MAX_X) ||
            (hint.containsAny("说点什么", "评论框", "comment") && y >= 820 && x <= 700)
    }

    private fun isAlbumIcon(x: Int, y: Int, stepText: String): Boolean {
        val hint = shortStepHint(stepText)
        return nearTrusted(LearnedCoordStore.Slots.ALBUM_ICON, x, y) ||
            (hint.containsAny("相册", "图片", "album", "image", "photo") && x in 40..500 && y in 300..930) ||
            (x in ALBUM_ICON_MIN_X..ALBUM_ICON_MAX_X && y in ALBUM_ICON_MIN_Y..ALBUM_ICON_MAX_Y)
    }

    private fun isAlbumDone(x: Int, y: Int, stepText: String): Boolean {
        val hint = shortStepHint(stepText)
        return nearTrusted(LearnedCoordStore.Slots.ALBUM_DONE, x, y) ||
            (hint.containsAny("完成", "done") && x >= 600 && y >= 820) ||
            (x in ALBUM_DONE_MIN_X..ALBUM_DONE_MAX_X && y in ALBUM_DONE_MIN_Y..ALBUM_DONE_MAX_Y)
    }

    /** The album grid's first thumbnail: leftmost column, top row (its checkbox circle sits around 26%, 16%). */
    private fun isFirstAlbumThumbnail(x: Int, y: Int): Boolean =
        x in FIRST_ALBUM_MIN_X..FIRST_ALBUM_MAX_X && y in FIRST_ALBUM_MIN_Y..FIRST_ALBUM_MAX_Y

    private fun isAlbumGridSpot(x: Int, y: Int, stepText: String): Boolean {
        val hint = shortStepHint(stepText)
        if (hint.containsAny("发送", "send") && x >= SEND_BTN_MIN_X) return false
        if (isBackCorner(x, y, stepText) || isAlbumDone(x, y, stepText)) return false
        if (y > CARD_MAX_Y && x <= COMMENT_BAR_MAX_X) return false
        return y in 85..895
    }

    private fun isSendButton(x: Int, y: Int, stepText: String): Boolean {
        val hint = shortStepHint(stepText)
        return nearTrusted(LearnedCoordStore.Slots.SEND_ATTACHED, x, y) ||
            nearTrusted(LearnedCoordStore.Slots.SEND_TEXT, x, y) ||
            (hint.containsAny("发送", "send") && x >= 600 && y in 250..930) ||
            (x >= SEND_BTN_MIN_X && y in SEND_BTN_MIN_Y..CARD_MAX_Y)
    }

    private fun matchFilterChip(
        x: Int,
        y: Int,
        stepText: String,
        scriptSlot: String?,
    ): Pair<FilterChip, Boolean>? {
        val pending = pendingFilterChips
        if (scriptSlot != null) {
            pending.firstOrNull { it.slot == scriptSlot }?.let { return it to true }
            filterChips.firstOrNull { it.slot == scriptSlot }?.let { return it to true }
        }
        val hint = shortStepHint(stepText)
        if (hint.isNotBlank()) {
            pending.firstOrNull { hint.contains(it.label) }?.let { return it to true }
            filterChips.firstOrNull { hint.contains(it.label) }?.let { return it to true }
        }
        pending.firstOrNull { nearTrusted(it.slot, x, y, rx = 85, ry = 35) }?.let { return it to true }
        filterChips.firstOrNull { nearTrusted(it.slot, x, y, rx = 85, ry = 35) }?.let { return it to true }
        if (y in FILTER_PANEL_MIN_Y..FILTER_PANEL_MAX_Y && pending.isNotEmpty() && !hint.containsAny("收起", "collapse")) {
            return pending.first() to false
        }
        return null
    }

    private fun flushFilterObservations() {
        currentFilterObservations.forEach { (slot, spot) ->
            confirmedRunObservations.getOrPut(slot) { mutableListOf() }.add(spot)
        }
        currentFilterObservations.clear()
    }

    private fun flushNoteObservations() {
        currentNoteObservations.forEach { (slot, spot) ->
            confirmedRunObservations.getOrPut(slot) { mutableListOf() }.add(spot)
        }
        currentNoteObservations.clear()
    }

    private fun shiftSpotsForListSwipe(direction: String) {
        val dy = if (direction == "up") -swipeShiftY else swipeShiftY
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
        resetReplyState()
        commentedInCurrentDetail = false
        confirmedDetail = false
        openedCommentSheet = false
        albumState = AlbumState.NONE
        albumChecked = false
        albumPickSpot = null
        photoTabTapped = false
        commentSent = false
        openedVideoCommentDrawer = false
        detailBackWarned = false
        sendTapsAfterType = 0
        detailSwipes = 0
        currentNoteObservations.clear()
    }

    /** Leaves an unavailable/skipped note without counting a comment; its list spot stays locked in [visitedSpots]. */
    private fun returnToListFromDetail() {
        enterDetail()
        screen = Screen.LIST
        lastExitHadSingleSendTap = false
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
     * Parameter [stepText] gives extra semantic context when distinguishing album selection from accidental sends.
     */
    fun guard(next: Action, stepText: String = ""): String? {
        if (screen == Screen.FILTERING) {
            if (next.action == "swipe") {
                return "${FILTER_CLOSE_PREFIX}The search filter panel is currently open and does not scroll. " +
                    "Tap the '^ 收起' button at the bottom-right of the filter panel first to return to the note list!"
            }
            val pending = pendingFilterChips
            if (pending.isNotEmpty() && next.action == "tap") {
                val tx = next.x
                val ty = next.y
                if (tx != null && ty != null &&
                    (isFilterCollapse(tx, ty, stepText) || (panelConfirmed && isFilterToggle(tx, ty, stepText)))
                ) {
                    return "${FILTER_CHIPS_PREFIX}Do NOT collapse the filter panel yet! Still to select: ${pending.joinToString()}. " +
                        "Tap the first pending option「${pending.first().label}」on the screenshot now."
                }
            }
            return null
        }

        if (screen == Screen.SEARCHING && searchKeyword.isNotBlank() && !typedSearch && !keywordSeenOnScreen &&
            next.action == "tap"
        ) {
            val x = next.x
            val y = next.y
            if (x != null && y != null &&
                ((isCardSpot(x, y) && y > SEARCH_BAR_MAX_Y) || isBottomCommentBar(x, y, stepText))
            ) {
                return "${SEARCH_TARGET_PREFIX}The current screen is not the search results for「$searchKeyword」" +
                    " (it may still show a previous keyword's topic or list). Do NOT open a note from it. " +
                    "Tap the search bar, clear it, type「$searchKeyword」and confirm search first."
            }
        }

        if (screen == Screen.DETAIL && replyStarted && replyStage != ReplyStage.FINISHING && replyStage != ReplyStage.NONE) {
            if (next.action == "type") {
                if (replyStage == ReplyStage.COMPOSING && replySheetOpen && !replyTyped) {
                    if (currentTargetComment == null && pendingReplyTarget == null) {
                        return "${REPLY_PENDING_PREFIX}This reply box has no matched first-level comment target. " +
                            "Close it (tap outside or back) and tap the reply entry of a matched first-level comment. " +
                            replyStageGuidance()
                    }
                    // Reply input is open and no reply typed yet: allowed.
                } else if (replyStage == ReplyStage.COMPOSING && replyTyped) {
                    return "${REPLY_TYPED_PREFIX}Reply text is ALREADY typed! Never TYPE twice. " +
                        "Tap the red '发送' button to send the reply, or tap outside/back to cancel it."
                } else {
                    return "${REPLY_PENDING_PREFIX}Target-customer reply phase is not ready for typing yet. ${replyStageGuidance()}"
                }
            }
            if (next.action == "back" && !replySheetOpen) {
                return "${REPLY_PENDING_PREFIX}Do NOT leave this note before the first-level comment reply phase finishes. ${replyStageGuidance()}"
            }
        }

        if (screen == Screen.DETAIL && next.action == "type" && !openedCommentSheet && !commentedInCurrentDetail) {
            return "${NEED_OPEN_COMMENT_PREFIX}The comment input box is NOT open yet! " +
                "Locate and tap the bottom '说点什么…' comment bar on the screenshot first, then reply TYPE."
        }
        if (screen == Screen.DETAIL && next.action == "tap" && !openedCommentSheet && !commentedInCurrentDetail) {
            val tx = next.x
            val ty = next.y
            val hint = shortStepHint(stepText)
            val commentStep = hint.containsAny("发送", "相册", "缩略图", "完成(1)", "评论框", "评论输入")
            val commentBar = tx != null && ty != null && isBottomCommentBar(tx, ty, stepText)
            val videoComment = tx != null && ty != null && tx >= 850 && ty in 520..800 &&
                hint.containsAny("评论", "comment")
            if (commentStep && !commentBar && !videoComment) {
                return "${NEED_OPEN_COMMENT_PREFIX}The comment input box is NOT open yet! " +
                    "Locate and tap the bottom '说点什么…' comment bar on the screenshot first, then continue the comment flow."
            }
        }

        if (screen == Screen.DETAIL && next.action == "type" && commentedInCurrentDetail &&
            !(replyStarted && replyStage == ReplyStage.COMPOSING && replySheetOpen && !replyTyped)
        ) {
            return if (requiresAlbumEmoji && albumState != AlbumState.ATTACHED) {
                "${DUP_TYPE_PREFIX}Comment text is ALREADY typed on this note! Never TYPE a second time. " +
                    "Locate and tap the image/album icon on the bottom-left input toolbar to attach custom album image #$albumEmojiPos now!"
            } else {
                "${DUP_TYPE_PREFIX}Comment text is ALREADY typed on this note! Never TYPE a second time. " +
                    "Tap the red '发送' Send button on the current screenshot, or if already sent tap the top-left '<' back arrow."
            }
        }

        if (screen == Screen.LIST && hasFilterTask && !filtersApplied && next.action == "swipe") {
            return "${FILTER_OPEN_PREFIX}Search filters are NOT applied yet! " +
                "Locate and tap top-left '全部 ≡' on the screenshot first to apply filters."
        }

        if (next.action == "open" && isInAppFlow()) {
            return "${NO_REOPEN_PREFIX}Already inside Xiaohongshu search flow! Do NOT reopen the app (OPEN would reset applied filters). " +
                "Stay on the current screen, select an unvisited note card or swipe up."
        }
        if (screen == Screen.DETAIL && requiresAlbumEmoji && albumState == AlbumState.PICKING_IMAGE && !albumChecked && next.action == "back") {
            return "${ALBUM_REQUIRED_PREFIX}You are on the album grid: finish choosing image #$albumEmojiPos first! " +
                "Tap the top-right checkbox circle of image #$albumEmojiPos on screen, then tap red '完成(1)' at bottom-right."
        }

        if (next.action != "tap") return null
        val x = next.x ?: return null
        val y = next.y ?: return null

        if (screen == Screen.DETAIL) {
            if (replyStarted && replyStage != ReplyStage.FINISHING && replyStage != ReplyStage.NONE) {
                if (isBackCorner(x, y, stepText) && !replySheetOpen) {
                    return "${REPLY_PENDING_PREFIX}Do NOT leave this note yet. ${replyStageGuidance()}"
                }
                if (isBottomCommentBar(x, y, stepText) && commentedInCurrentDetail &&
                    sendTapsAfterType >= 1 && !replySheetOpen
                ) {
                    return "${REPLY_PENDING_PREFIX}The main comment is already sent; do NOT open the bottom main-comment bar again. " +
                        replyStageGuidance()
                }
                if (replyStage == ReplyStage.COMPOSING && replySheetOpen && !replyTyped &&
                    isReplySendTap(x, y, stepText, null)
                ) {
                    return "${REPLY_NEED_TYPE_PREFIX}Reply text is NOT typed yet! " +
                        "Type 1 reply for「${currentTargetComment.orEmpty()}」into the open reply input box before tapping red '发送'."
                }
                return null
            }
            if (openedCommentSheet && !commentedInCurrentDetail && aiCommentPrompt.isNotBlank() &&
                (isAlbumIcon(x, y, stepText) || isSendButton(x, y, stepText))
            ) {
                return "${NEED_TYPE_PREFIX}Type 1 AI-generated comment matching「$aiCommentPrompt」into the open comment box BEFORE picking an image or tapping Send!"
            }
            if (requiresAlbumEmoji && albumState == AlbumState.PICKING_IMAGE) {
                if (albumChecked) {
                    if (!isAlbumDone(x, y, stepText) && !isBackCorner(x, y, stepText)) {
                        return "${ALBUM_DONE_REQUIRED_PREFIX}Image #$albumEmojiPos is already selected (only 1 image allowed). " +
                            "Do NOT select another thumbnail! Tap the red '完成(1)' button at the bottom-right now."
                    }
                } else if (isBlockedTapInAlbumPicker(x, y, stepText)) {
                    return "${ALBUM_REQUIRED_PREFIX}You are on the album grid: finish choosing image #$albumEmojiPos first! " +
                        "Tap the top-right checkbox circle of image #$albumEmojiPos on screen, then tap red '完成(1)' at bottom-right."
                } else if (albumEmojiPos == 1 && y in FIRST_ALBUM_MIN_Y..CARD_MAX_Y && !isFirstAlbumThumbnail(x, y)) {
                    // Redmi 22bd93d5 step 32: the model tapped the top-right circle of a video in the third column;
                    // the requirement is the first image of the album, which sits in the grid's top-left cell.
                    return "${ALBUM_FIRST_IMAGE_PREFIX}That circle is not the first image thumbnail. " +
                        "The requirement is the first image of the album: tap the circle at the top-right corner of the " +
                        "FIRST thumbnail (top-left cell of the grid, left column and top row)."
                }
            }
            if (!hasContentFilter && !commentedInCurrentDetail && !openedCommentSheet &&
                !detailBackWarned && albumState == AlbumState.NONE && isBackCorner(x, y, stepText)
            ) {
                return "${NEED_COMMENT_BEFORE_BACK_PREFIX}You opened a note without keyword filters and have not commented yet! " +
                    "Locate and tap the bottom '说点什么…' comment bar to comment (only tap '<' again if this is an ad or live stream)."
            }
            if (requiresAlbumEmoji && (openedCommentSheet || commentedInCurrentDetail) &&
                albumState == AlbumState.NONE && isSendButton(x, y, stepText) && !isAlbumIcon(x, y, stepText)
            ) {
                return "${ALBUM_REQUIRED_PREFIX}Custom album image #$albumEmojiPos is REQUIRED for every comment! " +
                    "Do NOT tap Send yet. Locate and tap the image/album icon on the input toolbar first!"
            }
            if (isBottomCommentBar(x, y, stepText) && commentedInCurrentDetail && sendTapsAfterType >= 1) {
                return "${SAME_NOTE_PREFIX}You already typed and tapped Send on this note. " +
                    "Never open the bottom comment bar a second time on the same note! " +
                    "If the red '发送' button is still visible on screen, tap it; " +
                    "if the comment sheet already closed, tap the top-left '<' back arrow immediately to return to the list."
            }
            // The comment is done and the sheet closed, but the note is still open: tapping its image/body opens
            // XHS's full-screen image viewer (OPPO PAAM00, 2026-12-21), where the flow stalls. Only the top-left '<'
            // back arrow (or a still-visible 发送 button) moves the run forward.
            if (commentedInCurrentDetail && !openedCommentSheet && albumState != AlbumState.PICKING_IMAGE &&
                !(replyStarted && replyStage == ReplyStage.FINISHING && commentSectionVisible) &&
                y in CARD_MIN_Y..CARD_MAX_Y &&
                !isBackCorner(x, y, stepText) && !isSendButton(x, y, stepText) && !isBottomCommentBar(x, y, stepText)
            ) {
                return "${STILL_IN_DETAIL_PREFIX}This note's comment is done and the comment sheet is closed. " +
                    "Do NOT tap the note image or body. Locate and tap the top-left '<' back arrow to return to the results list now."
            }
            return null
        }

        if (screen != Screen.LIST) return null
        if (next.action == "tap") {
            // After a scripted note finishes, the local model sometimes echoes a comment-flow plan line
            // (发送/相册/完成…) with a made-up point on the results list; on OPPO it opened the AI summary card.
            val hint = shortStepHint(stepText)
            if (hint.containsAny("发送", "相册", "缩略图", "完成(1)", "评论框", "评论输入", "说点什么")) {
                return "${LIST_STALE_COMMENT_PREFIX}You are on the search results list, not inside a note; " +
                    "\"$hint\" belongs to a note's comment flow. Tap an unvisited note card below first."
            }
        }
        if (hasFilterTask && !filtersApplied && isCardSpot(x, y)) {
            return "${FILTER_OPEN_PREFIX}Search filters are NOT applied yet! " +
                "Do NOT open notes before applying filters. Locate and tap top-left '全部 ≡' now."
        }
        if (filtersApplied && hasFilterTask && isFilterToggle(x, y, stepText)) {
            return "${FILTER_DONE_PREFIX}Search filters are ALREADY applied and collapsed! " +
                "Do NOT tap '全部 ≡' again. Open an unvisited note card below or execute SWIPE_UP to scroll the list."
        }
        if ((filtersApplied || visitedSpots.isNotEmpty() || justScrolledList) &&
            x > ALL_TAB_MAX_X && y in LIST_TOP_TAB_MIN_Y..LIST_TOP_TAB_MAX_Y
        ) {
            return "${LIST_TOP_TAB_PREFIX}Do NOT tap top category tabs (用户/商品/图片/视频/问点点) on the search results page! " +
                "Tap a regular note card below (y >= 250) or execute SWIPE_UP to browse more notes."
        }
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

    /**
     * Guard for DONE: a tracked preset run is complete only after its comment target count is reached. The vision
     * model can reply DONE on the very first frame (Redmi cold-start run 114eb7b1 on the 发现 feed, 0/5 comments),
     * so a premature DONE is rejected instead of ending the run as a false "done".
     */
    fun guardDone(): String? {
        if (replyStarted && replyStage != ReplyStage.FINISHING && replyStage != ReplyStage.NONE) {
            return "${REPLY_PENDING_PREFIX}Finish the first-level comment reply phase on this note first " +
                "(replies=$repliesThisNote, comment screens=$replyScreensViewed). ${replyStageGuidance()}"
        }
        if (targetCount <= 0 || isTargetReached) return null
        return "${EARLY_DONE_PREFIX}only $completedCount/$targetCount comments completed. " +
            "Do the next step for the current screen; reply DONE only after $targetCount comments are done."
    }

    /** Guard for TYPE on the search results list: a comment cannot be typed there (open a note first). */
    fun guardListType(text: String): String? {
        if (screen != Screen.LIST || searchKeyword.isBlank()) return null
        val t = text.trim()
        if (t.isEmpty() || t == searchKeyword) return null
        return "${LIST_TYPE_PREFIX}A comment cannot be typed on the search results list. " +
            "Tap an unvisited note card to open it, then tap '说点什么…' and TYPE there."
    }

    private fun isBlockedTapInAlbumPicker(x: Int, y: Int, stepText: String): Boolean {
        // Before image #N is selected even 完成(1) is disabled: tapping it changes nothing and stalls the flow.
        if (isAlbumDone(x, y, stepText)) return true
        if (isBottomCommentBar(x, y, stepText)) return true
        // Don't leave the picker before the required image is chosen (top-left ✕ / back arrow).
        if (isBackCorner(x, y, stepText)) return true
        val hint = shortStepHint(stepText)
        if (x >= SEND_BTN_MIN_X && hint.containsAny("发送", "send")) return true
        if (hint.isBlank() && x in SEND_BTN_MIN_X..PICKING_SEND_ZONE_MAX_X && y in SEND_BTN_MIN_Y..PICKING_SEND_ZONE_MAX_Y) {
            return true
        }
        return false
    }

    /** Stronger second-round rejection message when the model repeats a blocked tap. */
    fun insist(previousReason: String): String = when {
        previousReason.startsWith(REPLY_PENDING_PREFIX) ->
            "${REPLY_PENDING_PREFIX}Do NOT leave the note or end yet. ${replyStageGuidance()}"
        previousReason.startsWith(REPLY_TYPED_PREFIX) ->
            "${REPLY_TYPED_PREFIX}Never TYPE twice. Tap the red '发送' button to send the reply right now."
        previousReason.startsWith(REPLY_NEED_TYPE_PREFIX) ->
            "${REPLY_NEED_TYPE_PREFIX}Type 1 reply for「${currentTargetComment.orEmpty()}」into the open reply input box first."
        previousReason.startsWith(TARGET_PREFIX) ->
            "${TARGET_PREFIX}You already finished $completedCount/$targetCount comments. Reply with DONE immediately."
        previousReason.startsWith(EARLY_DONE_PREFIX) ->
            "${EARLY_DONE_PREFIX}Do NOT reply DONE yet: only $completedCount/$targetCount comments are completed. " +
                "Continue with the next step on the current screen."
        previousReason.startsWith(ALBUM_FIRST_IMAGE_PREFIX) ->
            "${ALBUM_FIRST_IMAGE_PREFIX}Do NOT pick another thumbnail or a video. " +
                "Tap the top-right checkbox circle of the FIRST image thumbnail at the top-left of the album grid."
        previousReason.startsWith(SAME_NOTE_PREFIX) ->
            "${SAME_NOTE_PREFIX}Do NOT comment twice on this note. Locate and tap the top-left '<' back arrow right now to exit to the list."
        previousReason.startsWith(STILL_IN_DETAIL_PREFIX) ->
            "${STILL_IN_DETAIL_PREFIX}Do NOT tap the note image. Locate and tap the top-left '<' back arrow right now to return to the list."
        previousReason.startsWith(SEARCH_TARGET_PREFIX) ->
            "${SEARCH_TARGET_PREFIX}Do NOT open notes from a previous keyword's page. " +
            "Tap the search bar, clear it, type「$searchKeyword」and confirm search first."
        previousReason.startsWith(LIST_TYPE_PREFIX) ->
            "${LIST_TYPE_PREFIX}Do NOT reply TYPE on the list. Tap an unvisited note card below first."
        previousReason.startsWith(LIST_STALE_COMMENT_PREFIX) ->
            "${LIST_STALE_COMMENT_PREFIX}Do NOT run comment steps on the results list. Tap an unvisited note card below or reply SWIPE_UP."
        previousReason.startsWith(NEED_OPEN_COMMENT_PREFIX) ->
            "${NEED_OPEN_COMMENT_PREFIX}Tap the bottom '说点什么…' comment bar on the current screenshot right now, then TYPE the comment."
        previousReason.startsWith(DUP_TYPE_PREFIX) ->
            if (requiresAlbumEmoji && albumState != AlbumState.ATTACHED) {
                "${DUP_TYPE_PREFIX}Never TYPE twice. Locate and tap the image/album icon on the bottom-left toolbar right now!"
            } else {
                "${DUP_TYPE_PREFIX}Never TYPE twice. Locate and tap the red '发送' button right now!"
            }
        previousReason.startsWith(ALBUM_REQUIRED_PREFIX) ->
            "${ALBUM_REQUIRED_PREFIX}Do NOT send text-only! Follow the visual album steps: album icon -> checkbox of image #$albumEmojiPos -> red '完成(1)' -> red '发送'!"
        previousReason.startsWith(ALBUM_DONE_REQUIRED_PREFIX) ->
            "${ALBUM_DONE_REQUIRED_PREFIX}Only 1 image is allowed! Do NOT tap more thumbnails — tap the red '完成(1)' button at the bottom-right now!"
        previousReason.startsWith(NEED_COMMENT_BEFORE_BACK_PREFIX) ->
            "${NEED_COMMENT_BEFORE_BACK_PREFIX}Do NOT skip uncommented notes! Tap the bottom '说点什么…' box to leave 1 comment now!"
        previousReason.startsWith(FILTER_CHIPS_PREFIX) ->
            "${FILTER_CHIPS_PREFIX}Select the remaining filter options on screen first: ${pendingFilterChips.joinToString()}."
        previousReason.startsWith(FILTER_CLOSE_PREFIX) ->
            "${FILTER_CLOSE_PREFIX}Locate and tap '^ 收起' at the bottom-right of the filter panel right now."
        previousReason.startsWith(FILTER_DONE_PREFIX) ->
            "${FILTER_DONE_PREFIX}Filters are already set. Open a note card below or reply with SWIPE_UP right now."
        previousReason.startsWith(FILTER_OPEN_PREFIX) ->
            "${FILTER_OPEN_PREFIX}Locate and tap top-left '全部 ≡' right now to open the filter panel."
        previousReason.startsWith(NEED_TYPE_PREFIX) ->
            "${NEED_TYPE_PREFIX}Use TYPE right now to enter 1 comment matching「$aiCommentPrompt」."
        previousReason.startsWith(NO_REOPEN_PREFIX) ->
            "${NO_REOPEN_PREFIX}Do NOT call OPEN! Select an unvisited note card below (y >= 250) or SWIPE_UP."
        previousReason.startsWith(LIST_TOP_TAB_PREFIX) ->
            "${LIST_TOP_TAB_PREFIX}Stay on the 全部 notes feed! Tap a note card below (y >= 250) or SWIPE_UP."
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
            if (screen == Screen.FILTERING) {
                val pending = pendingFilterChips
                if (pending.isNotEmpty()) {
                    val done = filterChips.filter { it.dim in chipsDone }
                    append("\n- 【当前处于「全部 ≡」筛选面板内】：每一步**只点 1 个**待选项，按顺序从当前截图中视觉定位点选，选完之前严禁点「^ 收起」，严禁 SWIPE_UP！")
                    if (done.isNotEmpty()) append("\n- 已点选完成：").append(done.joinToString("、") { "${it.dim}=${it.label}" })
                    append("\n- 待点选（按顺序）：").append(pending.joinToString("；") { "${it.dim}=${it.label}" })
                    append("\n- 【本步只做】：请在当前截图中定位并点击 ${pending.first().dim} 下的「${pending.first().label}」按钮")
                } else {
                    append("\n- 【当前处于「全部 ≡」筛选面板内】：全部筛选项已点选完成！请在当前截图中定位并点击面板右下角「^ 收起」按钮返回列表，严禁 SWIPE_UP！")
                }
            } else if (hasFilterTask && !filtersApplied && visitedSpots.isEmpty()) {
                append("\n- 【当前待办（仅此一步）】：筛选条件尚未设置！这一步**只执行 1 次 TAP，在当前截图中定位并点击左上角「全部 ≡」** 展开筛选面板，不要输出计划或做其他动作！")
            } else if (hasFilterTask && filtersApplied) {
                append("\n- 【筛选状态】：小红书筛选条件已全部设置并收起完成！严禁再次点击顶部「全部 ≡」展开筛选面板，请直接点击下方未访问普通笔记或执行 SWIPE_UP。")
            } else if (screen == Screen.LIST && !isTargetReached) {
                append("\n- 【当前在搜索结果列表页】：请直接点开当前屏幕中一篇未访问的普通笔记卡片继续（不要在列表页等待「说点什么」；点击到不可展示的笔记会自动返回并跳过）。")
            }
            if (screen == Screen.DETAIL && replyStarted && replyStage != ReplyStage.NONE) {
                appendReplyPrompt()
            } else if (screen == Screen.DETAIL && albumState == AlbumState.PICKING_IMAGE) {
                if (albumChecked) {
                    append("\n- 【相册选图已完成（仅支持 1 张，严禁多选！）】：你已勾选第 $albumEmojiPos 张图片，本步**只点击屏幕右下角红色「完成(1)」按钮**回到评论浮层，严禁再点其他缩略图！")
                } else {
                    val order = if (albumEmojiPos == 1) "第 1 张（网格左上角第一张，必须是图片而不是视频）" else "第 $albumEmojiPos 张（必须是图片而不是视频）"
                    append("\n- 【相册选图必做（仅支持 1 张）】：当前正在相册页，请在当前截图中定位${order}缩略图右上角空心圆圈 ○ 并点击 1 次勾选出红色「1」，随后立即点击右下角红色「完成(1)」按钮！")
                }
            } else if (screen == Screen.DETAIL && !commentedInCurrentDetail && !openedCommentSheet && !isTargetReached) {
                if (!hasContentFilter) {
                    append("\n- 【当前在笔记详情页（尚未评论）】：无关键词过滤限制，请立即点击底部「说点什么…」输入框准备评论（视频笔记可先短暂观看暂停再点评论），严禁未评论直接点左上角 `<` 返回！")
                } else {
                    append("\n- 【当前在笔记详情页（尚未评论）】：请核对标题/作者/话题是否满足过滤规则；满足则立即点击底部「说点什么…」开始评论，不符才点左上角 `<` 跳过。")
                }
            } else if (screen == Screen.DETAIL && commentedInCurrentDetail) {
                if (requiresAlbumEmoji && albumState == AlbumState.NONE) {
                    append("\n- 【本篇必做（文字已输完，严禁再次 TYPE）】：本篇已输入文字，尚缺自定义相册图片 #$albumEmojiPos！请在当前截图中定位并点击输入框工具栏左侧「图片/相册」图标选图，选完图之前严禁点红色「发送」！")
                } else if (sendTapsAfterType == 0 && requiresAlbumEmoji && albumState == AlbumState.ATTACHED) {
                    append("\n- 【本篇必做（文字与相册图片已就绪，严禁再次 TYPE）】：请在当前截图中定位并立即点击右侧红色「发送」按钮提交评论！")
                } else if (sendTapsAfterType == 0) {
                    append("\n- 【本篇必做（文字已输完，严禁再次 TYPE）】：请在当前截图中定位并立即点击右侧红色「发送」按钮提交评论！")
                } else {
                    append("\n- 【本篇状态】：本篇笔记已输入评论并点击过发送！若半屏评论浮层和右侧红色「发送」按钮仍在屏幕上，请在当前截图中定位并再点 1 次红色「发送」；若半屏评论浮层已收起，请立即点屏幕左上角 `<` 返回箭头回到列表，严禁再点底部「说点什么…」发第二条！")
                }
            } else if (screen == Screen.DETAIL && openedCommentSheet && !commentedInCurrentDetail && aiCommentPrompt.isNotBlank()) {
                append("\n- 【本篇待输评论（AI生成）】：评论输入框已打开，请立即输出 TYPE，结合当前笔记画面与正文按「")
                    .append(aiCommentPrompt).append("」拟定并输入 1 条评论！")
            }
            if (isTargetReached) {
                when {
                    screen == Screen.DETAIL && replyStarted && replyStage != ReplyStage.FINISHING && replyStage != ReplyStage.NONE ->
                        append("\n- 【已达目标评论条数，但本篇回复一级评论阶段尚未完成】：请先按上方回复阶段指示完成本篇回复，再收起评论区、点击 `<` 返回列表并 DONE；严禁现在结束！")
                    screen == Screen.DETAIL && replyStarted && replyStage == ReplyStage.FINISHING && commentSectionVisible ->
                        append("\n- 【已达目标条数且回复阶段已完成】：请先收起评论区回到笔记详情，再点击左上角 `<` 返回列表后输出 DONE；不要在评论区未收起时直接 DONE。")
                    else ->
                        append("\n- 【已达目标条数】：累计评论已达标！若半屏评论浮层已收起，请立即输出 DONE（或先点左上角 `<` 返回列表后立即输出 DONE）结束并汇总结果，严禁再点开新的笔记卡片！")
                }
            } else if (!(screen == Screen.DETAIL && replyStarted && replyStage != ReplyStage.NONE)) {
                val next = nextComment()
                if (next != null) {
                    val idx = (completedCount % commentPool.size) + 1
                    append("\n- 下一篇笔记评论请轮换使用话术 #").append(idx).append("：「").append(next).append("」")
                } else if (aiCommentPrompt.isNotBlank()) {
                    append("\n- 下一篇笔记评论要求（AI实时生成）：请结合当前笔记画面与正文细节，按提示词「")
                        .append(aiCommentPrompt).append("」现场拟定 1 条贴合评论")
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

    private fun StringBuilder.appendReplyPrompt() {
        val maxPer = if (replyMaxPerNote > 0) replyMaxPerNote.toString() else "不限"
        val maxScreens = if (replyMaxScreens > 0) replyMaxScreens.toString() else "不限"
        val mappingKeywords = replyMappings.map { it.keyword }.filter { it.isNotBlank() }.distinct()
        when (replyStage) {
            ReplyStage.OPEN_COMMENTS ->
                append("\n- 【回复一级评论阶段·打开评论区】：主评论已发送成功！请点击当前笔记详情页底部右侧的评论气泡图标（带评论数的图标）打开评论区；不要点左上角 `<` 返回列表，也不要再点底部「说点什么…」发第二条主评论。")
            ReplyStage.BROWSING -> {
                append("\n- 【回复一级评论阶段·浏览评论区】：当前已回复 ").append(repliesThisNote)
                    .append("/").append(maxPer).append(" 条，已浏览 ").append(replyScreensViewed)
                    .append("/").append(maxScreens).append(" 屏。")
                append("\n- 关键字匹配规则：只处理一级评论，不处理楼中楼；一级评论正文命中以下任一映射关键字时随机选用该关键字对应的一条回复内容：[")
                    .append(mappingKeywords.joinToString(" / "))
                    .append("]；未命中任何映射关键字则跳过；跳过带「作者」标识、纯表情/@、本轮已回复过、自己发布的主评论。")
                val target = currentTargetComment
                if (target != null) {
                    val hit = bestReplyMapping(target)?.keyword.orEmpty()
                    append("\n- 【当前屏幕命中关键字「").append(hit).append("」的一级评论】：「").append(target)
                        .append("」。请点击这条评论的回复入口（评论下方/右侧的「回复」按钮或回复图标，**不要点头像/昵称**），打开回复输入框。")
                } else {
                    append("\n- 【当前屏幕未发现命中关键字的一级评论】：请稍候或向上轻滑评论区继续浏览；不要离开当前笔记，不要发主评论。")
                }
            }
            ReplyStage.COMPOSING -> {
                if (!replyTyped) {
                    val target = currentTargetComment.orEmpty()
                    val hit = bestReplyMapping(target)?.keyword.orEmpty()
                    append("\n- 【回复输入框已打开】一级评论：「").append(target).append("」。")
                    append("请立即输入 1 条关键字匹配回复内容（评论命中关键字「").append(hit)
                        .append("」，系统会从该关键字的回复内容中随机选用一条自动输入），随后点击红色「发送」按钮。")
                } else {
                    append("\n- 【回复已输入，待发送】：「").append(currentReplyText)
                        .append("」。请在当前截图中定位并立即点击右侧红色「发送」按钮发送这条回复；发送后继续浏览评论区。")
                }
            }
            ReplyStage.FINISHING ->
                append("\n- 【回复一级评论阶段已结束】：本篇已回复 ").append(repliesThisNote)
                    .append(" 条，已浏览 ").append(replyScreensViewed).append(" 屏（").append(replyEndReason)
                    .append("）。请先收起评论区回到笔记详情（点击空白处或返回），再点击左上角 `<` 返回搜索结果列表；不要再次回复或发主评论。")
            ReplyStage.NONE -> Unit
        }
    }

    private fun String.containsAny(vararg needles: String): Boolean =
        needles.any { this.contains(it, ignoreCase = true) }

    companion object {
        const val CARD_MIN_X = 35
        const val CARD_MAX_X = 900
        const val CARD_MIN_Y = 175
        const val CARD_MAX_Y = 905
        const val CARD_RADIUS_X = 150
        const val CARD_RADIUS_Y = 135
        const val DEFAULT_SWIPE_SHIFT_Y = 420
        const val GENTLE_SWIPE_SHIFT_Y = 260
        private const val LIST_VISIBLE_MIN_Y = 130
        private const val LIST_TOP_TAB_MIN_Y = 95
        private const val LIST_TOP_TAB_MAX_Y = 165
        private const val SEARCH_BAR_MAX_Y = 174
        private const val BACK_CORNER_MAX_X = 180
        private const val BACK_CORNER_MAX_Y = 160
        private const val SEND_BTN_MIN_X = 720
        private const val SEND_BTN_MIN_Y = 250
        private const val COMMENT_BAR_MAX_X = 620
        private const val ALBUM_ICON_MIN_X = 60
        private const val ALBUM_ICON_MAX_X = 420
        private const val ALBUM_ICON_MIN_Y = 320
        private const val ALBUM_ICON_MAX_Y = 905
        private const val ALBUM_DONE_MIN_X = 680
        private const val ALBUM_DONE_MAX_X = 990
        private const val ALBUM_DONE_MIN_Y = 850
        private const val ALBUM_DONE_MAX_Y = 995
        private const val ALL_TAB_MIN_X = 15
        private const val ALL_TAB_MAX_X = 260
        private const val ALL_TAB_MIN_Y = 75
        private const val ALL_TAB_MAX_Y = 200
        private const val FILTER_PANEL_MIN_Y = 150
        private const val FILTER_PANEL_MAX_Y = 680
        private const val FILTER_COLLAPSE_MIN_X = 620
        private const val FILTER_COLLAPSE_MAX_X = 990
        private const val FILTER_COLLAPSE_MIN_Y = 660
        private const val FILTER_COLLAPSE_MAX_Y = 800
        private const val IME_CONFIRM_MIN_X = 820
        private const val IME_CONFIRM_MIN_Y = 850
        private const val PICKING_SEND_ZONE_MAX_X = 915
        private const val PICKING_SEND_ZONE_MAX_Y = 700

        private val FOCUS_DISMISS_TOLERANT_SLOTS = setOf(
            LearnedCoordStore.Slots.FILTER_TOGGLE,
            LearnedCoordStore.Slots.ALBUM_ICON,
            LearnedCoordStore.Slots.SEND_TEXT,
            LearnedCoordStore.Slots.SEND_ATTACHED,
        )

        /** Step hint for the automatic Back that leaves an unavailable note (「当前内容无法展示」) without commenting. */
        const val SKIP_NOTE_HINT = "跳过不可展示笔记"
        /** Step hint for the loop's own tap on the album picker's 「照片」 tab (only photos, no video thumbnails). */
        const val ALBUM_PHOTO_TAB_HINT = "TAP 相册「照片」标签（只选图片）"
        /** Step hint for tapping a wrongly picked (video) thumbnail again to unselect it. */
        const val ALBUM_UNDO_PICK_HINT = "取消选中的视频缩略图"
        /** Step hint for the loop's own gentle swipe inside the comment section during reply browsing. */
        const val REPLY_SWIPE_HINT = "SWIPE_UP 轻滑评论区查找命中关键字的一级评论"
        private val COMMENT_UI_EXACT_LABELS = setOf(
            "回复", "发送", "作者", "赞", "评论", "分享", "收藏", "关注", "已关注", "喜欢", "置顶", "send", "reply",
        )
        private val COMMENT_UI_MARKERS = listOf(
            "条评论", "说点什么", "留下你的评论", "爱评论的人", "按热度", "按时间", "暂无评论",
            "没有更多评论", "已显示全部评论", "不要再划", "回复 @", "回复@",
            "大家都在搜", "猜你想搜", "相关搜索", "搜索发现",
        )
        private val COMMENT_SECTION_MARKERS = listOf(
            "条评论", "全部评论", "按热度", "按时间", "暂无评论", "留下你的评论",
            "没有更多评论", "已显示全部评论", "已到底", "到底了",
        )
        private val REPLY_BOTTOM_MARKERS = listOf(
            "没有更多评论", "没有更多了", "到底了", "已显示全部评论", "已到底", "暂无评论", "暂无更多",
        )
        private val MENTION_REGEX = Regex("""@[\p{L}\p{N}_]+""")
        private val REPLY_INPUT_REGEX = Regex("""^\s*回复\s*@""")
        /** Top-level comment text starts near ~17% of width; nested replies are indented past ~22%. */
        private const val NESTED_COMMENT_LEFT_FRACTION = 0.21
        // First thumbnail cell of the album grid in 0..1000 screen units: left column, top row.
        private const val FIRST_ALBUM_MIN_X = 120
        private const val FIRST_ALBUM_MIN_Y = 125
        private const val FIRST_ALBUM_MAX_X = 480
        private const val FIRST_ALBUM_MAX_Y = 300
        private val DEAD_NOTE_MARKERS = listOf(
            "当前内容无法展示", "内容无法展示", "笔记无法展示", "该内容无法展示",
            "笔记已被删除", "内容已被删除", "笔记已删除", "内容已删除",
            "笔记不存在", "内容不存在", "作者已删除", "笔记已失效", "内容已失效",
            "无法查看该内容", "跳转Ta的主页", "跳转ta的主页",
            "暂不支持发评", "暂不支持评论",
            "仅作者关注的人可评论", "仅关注的人可评论",
            "仅允许关注的人可评论", "仅允许关注的人评论", "仅作者关注可评论",
        )
        private val PROFILE_MARKERS = listOf("粉丝", "获赞")
        private val NOTE_DETAIL_MARKERS = listOf(
            "说点什么", "留下你的想法", "有话要说", "爱评论的人", "快来评论", "留下你的评论",
        )

        const val REVISIT_PREFIX = "Not done: card near "
        const val TARGET_PREFIX = "Not done: target reached — "
        const val EARLY_DONE_PREFIX = "Not done: target count not reached — "
        const val ALBUM_FIRST_IMAGE_PREFIX = "Not done: not the first album image — "
        const val SAME_NOTE_PREFIX = "Not done: already commented on this note — "
        const val STILL_IN_DETAIL_PREFIX = "Not done: still inside the commented note — "
        const val SEARCH_TARGET_PREFIX = "Not done: search keyword not confirmed — "
        const val LIST_TYPE_PREFIX = "Not done: comment typed on the list — "
        const val LIST_STALE_COMMENT_PREFIX = "Not done: comment step on the list — "
        const val NEED_OPEN_COMMENT_PREFIX = "Not done: comment input box not open — "
        const val DUP_TYPE_PREFIX = "Not done: comment already typed — "
        const val ALBUM_REQUIRED_PREFIX = "Not done: album emoji image required — "
        const val ALBUM_DONE_REQUIRED_PREFIX = "Not done: album image already selected (max 1) — "
        const val NEED_COMMENT_BEFORE_BACK_PREFIX = "Not done: note not commented yet — "
        const val FILTER_CLOSE_PREFIX = "Not done: filter panel open — "
        const val FILTER_DONE_PREFIX = "Not done: filters already applied — "
        const val FILTER_CHIPS_PREFIX = "Not done: filter options pending — "
        const val FILTER_OPEN_PREFIX = "Not done: search filters not applied yet — "
        const val NEED_TYPE_PREFIX = "Not done: comment text not typed yet — "
        const val LIST_TOP_TAB_PREFIX = "Not done: list top tab bar — "
        const val NO_REOPEN_PREFIX = "Not done: already inside target app — "
        const val REPLY_PENDING_PREFIX = "Not done: first-level comment reply pending — "
        const val REPLY_TYPED_PREFIX = "Not done: reply already typed — "
        const val REPLY_NEED_TYPE_PREFIX = "Not done: reply text not typed yet — "

        private val KEYWORD_REGEX = Regex("""(?m)^-\s*(?:搜索关键字|Search Keyword)[：:]\s*(.+)$""")
        private val TARGET_REGEX = Regex("""(?m)^-\s*(?:目标评论条数|Target Comments?)[：:]\s*(\d+)""")
        private val AI_PROMPT_REGEX = Regex("""(?m)^-\s*(?:AI 评论生成提示词|AI Comment Prompt)[：:]\s*(.+)$""")
        private val FILTER_TASK_REGEX = Regex("""(?m)^-\s*(?:小红书搜索筛选|XHS Search Filters?)[：:]\s*(?!默认|Default)\S+""")
        private val CONTENT_FILTER_REGEX = Regex("""(?m)^-\s*(?:笔记与账号过滤|Note & Account Filter)[：:]\s*(?!无额外|None)\S+""")
        private val FILTER_ITEMS_REGEX = Regex("""依次点选[：:](.+?)，然后""")
        private val ALBUM_POS_REGEX = Regex("""(?m)^-\s*(?:表情附加|Emoji Attachment)[：:].*(?:第\s*(\d+)\s*张|image\s*#(\d+))""")
        private val COMMENT_ITEM_REGEX = Regex("""^\s*\d+\.\s+(.+)$""")
        private val REPLY_ON_REGEX = Regex(
            """(?m)^-\s*(?:回复一级评论（关键字匹配）|回复目标客户评论|Reply to First-Level Comments|Reply to Target Customers)[：:]\s*(开启|on|true)\s*$""",
            RegexOption.IGNORE_CASE,
        )
        private val REPLY_MAP_HEADER = "关键字回复映射"
        private val REPLY_MAX_PER_NOTE_REGEX = Regex("""(?m)^-\s*(?:每篇最多回复条数|Max Replies per Note)[：:]\s*(\d+)""")
        private val REPLY_MAX_SCREENS_REGEX = Regex("""(?m)^-\s*(?:最多浏览评论屏数|Max Comment Screens)[：:]\s*(\d+)""")

        /** Infers a stable intent key when the caller did not supply one explicitly. */
        fun inferIntentKey(goal: String): String = when {
            goal.contains("小红书搜索留痕") || goal.contains("XHS Search & Comment") || goal.contains("小红书") ->
                "xhs_search_comment"
            else -> ""
        }

        /**
         * The filter panel lays out each dimension's chips left to right in this fixed order (same as PresetRegistry).
         * Redmi M2102J2SC's ML Kit misread 「已看过」 as 「未看过」, so OCR saw 「未看过」 in two places in the same row.
         */
        private val FILTER_DIM_OPTIONS = mapOf(
            "排序依据" to listOf("综合", "最新", "最多点赞", "最多评论", "最多收藏"),
            "笔记类型" to listOf("不限", "视频", "图文", "直播"),
            "发布时间" to listOf("不限", "一天内", "一周内", "半年内"),
            "搜索范围" to listOf("不限", "已看过", "未看过", "已关注"),
            "位置距离" to listOf("不限", "同城", "附近"),
            "Sort By" to listOf("综合", "最新", "最多点赞", "最多评论", "最多收藏"),
            "Note Type" to listOf("不限", "视频", "图文", "直播"),
            "Publish Time" to listOf("不限", "一天内", "一周内", "半年内"),
            "Search Scope" to listOf("不限", "已看过", "未看过", "已关注"),
            "Location Distance" to listOf("不限", "同城", "附近"),
        )

        /**
         * Resolves an ambiguous OCR hit for filter chip [label] of dimension [dim]. When the engine reads a
         * neighbouring chip as the target words, the candidates sit in the same row; chips keep the panel's
         * left-to-right option order, so the option's index points at the right line. Null if the row doesn't
         * line up with the known options (the model decides then).
         */
        fun pickFilterChipSpot(
            dim: String,
            label: String,
            spots: List<TapText.Found.At>,
            lines: List<TextLine>,
        ): TapText.Found.At? {
            val options = FILTER_DIM_OPTIONS[dim.trim()] ?: return null
            val index = options.indexOf(label.trim())
            if (index < 0 || spots.isEmpty()) return null
            val refY = spots.first().y
            val refH = lines.minByOrNull { abs(it.cy - refY) }?.height ?: return null
            val tolerance = maxOf(12.0, refH * 0.75)
            val row = lines.filter { abs(it.cy - refY) <= tolerance }.sortedBy { it.left }
            if (row.size != options.size) return null
            val line = row.getOrNull(index) ?: return null
            if (approxFind(norm(line.text), norm(label), maxEdits = 2) == null) return null
            return TapText.Found.At(line.cx, line.cy)
        }

        /** Parses target count, search keyword, filter flag, album emoji config, AI prompt, and comment pool from a rendered preset goal. */
        fun forPresetGoal(
            goal: String,
            coordStore: LearnedCoordStore? = null,
            coordIntentKey: String = "",
        ): ListVisitTracker {
            val keyword = KEYWORD_REGEX.find(goal)?.groupValues?.get(1)?.trim().orEmpty()
            val target = TARGET_REGEX.find(goal)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val aiPrompt = AI_PROMPT_REGEX.find(goal)?.groupValues?.get(1)?.trim().orEmpty()
            val chips = FILTER_ITEMS_REGEX.find(goal)?.groupValues?.get(1).orEmpty()
                .split("、")
                .mapNotNull { item ->
                    val kv = item.trim().split("=", limit = 2)
                    if (kv.size == 2) FilterChip(kv[0].trim(), kv[1].trim()) else null
                }
            val hasFilter = FILTER_TASK_REGEX.containsMatchIn(goal)
            val hasContentFilter = CONTENT_FILTER_REGEX.containsMatchIn(goal)
            val albumMatch = ALBUM_POS_REGEX.find(goal)
            val albumPos = albumMatch?.let { m -> (m.groupValues[1].ifEmpty { m.groupValues[2] }).toIntOrNull() }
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
            val replyOn = REPLY_ON_REGEX.containsMatchIn(goal)
            val replyMappingHeaderIdx = if (replyOn) {
                lines.indexOfFirst { it.contains(REPLY_MAP_HEADER) || it.contains("Keyword Reply Map", ignoreCase = true) }
            } else {
                -1
            }
            val replyMappings = mutableListOf<ReplyMapping>()
            if (replyOn && replyMappingHeaderIdx >= 0) {
                for (i in (replyMappingHeaderIdx + 1) until lines.size) {
                    val m = COMMENT_ITEM_REGEX.matchEntire(lines[i]) ?: break
                    parseReplyMappingLine(m.groupValues[1].trim())?.let { replyMappings += it }
                }
            }
            val replyMaxPerNote = if (replyOn) {
                REPLY_MAX_PER_NOTE_REGEX.find(goal)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            } else {
                1
            }
            val replyMaxScreens = if (replyOn) {
                REPLY_MAX_SCREENS_REGEX.find(goal)?.groupValues?.get(1)?.toIntOrNull() ?: 3
            } else {
                3
            }
            return ListVisitTracker(
                targetCount = target,
                commentPool = pool,
                searchKeyword = keyword,
                aiCommentPrompt = aiPrompt,
                hasFilterTask = hasFilter,
                hasContentFilter = hasContentFilter,
                requiresAlbumEmoji = albumPos != null,
                albumEmojiPos = albumPos ?: 1,
                filterChips = chips,
                scriptedFlow = true,
                coordStore = coordStore,
                coordIntentKey = coordIntentKey.ifBlank { inferIntentKey(goal) },
                swipeShiftY = GENTLE_SWIPE_SHIFT_Y,
                replyCustomers = replyOn,
                replyMappings = replyMappings,
                replyMaxPerNote = replyMaxPerNote,
                replyMaxScreens = replyMaxScreens,
            )
        }

        private fun parseReplyMappingLine(line: String): ReplyMapping? {
            val idx = line.indexOfFirst { it == '｜' || it == '|' }
            if (idx <= 0) return null
            val keyword = line.substring(0, idx).trim()
            val replies = line.substring(idx + 1).split(Regex("[,，]")).map { it.trim() }.filter { it.isNotEmpty() }
            if (keyword.isEmpty() || replies.isEmpty()) return null
            return ReplyMapping(keyword, replies)
        }
    }
}
