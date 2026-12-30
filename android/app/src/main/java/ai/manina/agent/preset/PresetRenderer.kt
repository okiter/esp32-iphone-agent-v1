package ai.manina.agent.preset

enum class ValidationError {
    REQUIRED,
    INVALID_INT,
    OUT_OF_RANGE,
    EMPTY_LIST,
    INVALID_CHOICE,
    INVALID_FORMAT,
}

data class RenderedPreset(
    val presetId: String,
    val displayTitle: String,
    val goal: String,
    val steps: String,
    val maxSteps: Int,
    val pace: PaceProfile,
    val normalizedParams: Map<String, String>,
    val targetPackage: String? = null,
)

/** Validates user-supplied parameters and injects them into a fixed PresetIntent template. */
object PresetRenderer {
    fun validLines(raw: String): List<String> =
        raw.split(Regex("[;；\\r\\n]+")).map { it.trim() }.filter { it.isNotEmpty() }

    /** Splits comma-separated search keywords (English or Chinese commas), dropping empty items. */
    fun keywordOptions(raw: String): List<String> =
        raw.split(Regex("[,，]")).map { it.trim() }.filter { it.isNotEmpty() }

    /** Parses one `关键字｜回复内容1，回复内容2` line; accepts full-width `｜` or ASCII `|`. */
    fun parseReplyKeywordLine(line: String): Pair<String, List<String>>? {
        val idx = line.indexOfFirst { it == '｜' || it == '|' }
        if (idx <= 0) return null
        val keyword = line.substring(0, idx).trim()
        val replies = line.substring(idx + 1).split(Regex("[,，]")).map { it.trim() }.filter { it.isNotEmpty() }
        if (keyword.isEmpty() || replies.isEmpty()) return null
        return keyword to replies
    }

    /** Parses the keyword-match reply map (one mapping per non-empty line). */
    fun replyKeywordMap(raw: String): List<Pair<String, List<String>>> =
        raw.lines().map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { parseReplyKeywordLine(it) }

    /** True when [raw] has at least one line and every non-empty line is a valid keyword mapping. */
    fun replyKeywordMapValid(raw: String): Boolean {
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return lines.isNotEmpty() && lines.all { parseReplyKeywordLine(it) != null }
    }

    fun defaultValues(preset: PresetIntent): Map<String, String> =
        preset.params.associate { it.key to it.defaultValue }

    fun validate(preset: PresetIntent, rawValues: Map<String, String>): Map<String, ValidationError> {
        val effective = defaultValues(preset) + rawValues
        val errors = linkedMapOf<String, ValidationError>()
        for (spec in preset.params) {
            if (!spec.isVisible(effective)) continue
            val raw = effective[spec.key].orEmpty()
            when (spec.type) {
                ParamType.TEXT -> {
                    if (spec.required && raw.trim().isEmpty()) {
                        errors[spec.key] = ValidationError.REQUIRED
                    } else if (preset.id == PresetRegistry.XHS_SEARCH_COMMENT_ID && spec.key == "keyword" &&
                        keywordOptions(raw).isEmpty()
                    ) {
                        errors[spec.key] = ValidationError.REQUIRED
                    } else if (preset.id == PresetRegistry.XHS_SEARCH_COMMENT_ID && spec.key == "reply_keyword_map" &&
                        raw.trim().isNotEmpty() && !replyKeywordMapValid(raw)
                    ) {
                        errors[spec.key] = ValidationError.INVALID_FORMAT
                    }
                }
                ParamType.INT -> {
                    val trimmed = raw.trim()
                    if (trimmed.isEmpty()) {
                        if (spec.required) errors[spec.key] = ValidationError.REQUIRED
                    } else {
                        val n = trimmed.toIntOrNull()
                        when {
                            n == null -> errors[spec.key] = ValidationError.INVALID_INT
                            spec.min != null && n < spec.min -> errors[spec.key] = ValidationError.OUT_OF_RANGE
                            spec.max != null && n > spec.max -> errors[spec.key] = ValidationError.OUT_OF_RANGE
                        }
                    }
                }
                ParamType.MULTILINE_LIST -> {
                    val lines = validLines(raw)
                    if (spec.required && lines.isEmpty()) {
                        errors[spec.key] = ValidationError.EMPTY_LIST
                    }
                }
                ParamType.CHOICE -> {
                    val trimmed = raw.trim()
                    if (trimmed.isEmpty()) {
                        if (spec.required) errors[spec.key] = ValidationError.REQUIRED
                    } else if (spec.choices.isNotEmpty() && spec.choices.none { it.value == trimmed }) {
                        errors[spec.key] = ValidationError.INVALID_CHOICE
                    }
                }
                ParamType.BOOL -> {
                    val trimmed = raw.trim().lowercase()
                    if (trimmed.isEmpty()) {
                        if (spec.required) errors[spec.key] = ValidationError.REQUIRED
                    } else if (trimmed != "true" && trimmed != "false") {
                        errors[spec.key] = ValidationError.INVALID_CHOICE
                    }
                }
            }
        }
        return errors
    }

    fun render(
        preset: PresetIntent,
        rawValues: Map<String, String>,
        zh: Boolean = true,
        keywordPicker: (List<String>) -> String = { it.random() },
    ): RenderedPreset {
        val errs = validate(preset, rawValues)
        require(errs.isEmpty()) { "Invalid preset parameters for ${preset.id}: $errs" }

        val effective = defaultValues(preset) + rawValues
        val normalized = linkedMapOf<String, String>()
        val tokens = linkedMapOf<String, String>()

        for (spec in preset.params) {
            val raw = effective[spec.key] ?: spec.defaultValue
            val visible = spec.isVisible(effective)
            when (spec.type) {
                ParamType.TEXT -> {
                    val v = if (preset.id == PresetRegistry.XHS_SEARCH_COMMENT_ID && spec.key == "keyword") {
                        val options = keywordOptions(raw).ifEmpty { listOf(raw.trim()) }
                        val picked = keywordPicker(options)
                        val topic = (effective["topic_search"] ?: "false").trim().lowercase() == "true"
                        if (topic) "#" + picked.trimStart('#') else picked
                    } else {
                        raw.trim()
                    }
                    normalized[spec.key] = v
                    tokens[spec.key] = v
                }
                ParamType.INT -> {
                    val parsed = raw.trim().toIntOrNull()
                    val v = if (visible) raw.trim().toInt().toString() else (parsed?.toString() ?: spec.defaultValue)
                    normalized[spec.key] = v
                    tokens[spec.key] = v
                }
                ParamType.MULTILINE_LIST -> {
                    val lines = validLines(raw)
                    val joined = lines.joinToString("\n")
                    normalized[spec.key] = joined
                    tokens[spec.key] = joined
                    tokens["${spec.key}_bulleted"] = lines.mapIndexed { idx, line -> "  ${idx + 1}. $line" }.joinToString("\n")
                    tokens["${spec.key}_count"] = lines.size.toString()
                }
                ParamType.CHOICE -> {
                    val v = raw.trim().ifEmpty { spec.defaultValue }
                    normalized[spec.key] = v
                    tokens[spec.key] = v
                    val chosen = spec.choices.firstOrNull { it.value == v }
                    tokens["${spec.key}_label"] = chosen?.label(zh) ?: v
                }
                ParamType.BOOL -> {
                    val v = raw.trim().lowercase().ifEmpty { spec.defaultValue.ifEmpty { "false" }.lowercase() }
                    normalized[spec.key] = v
                    tokens[spec.key] = v
                }
            }
        }

        val pace = preset.paceParamKey
            ?.let { key -> PaceProfile.fromRaw(normalized[key]) }
            ?: PaceProfile.HUMAN_SLOW
        tokens["pace_label"] = pace.label(zh)
        tokens["pace_behavior"] = pace.desc(zh)

        injectDerivedTokens(preset.id, normalized, tokens)

        val unitCount = preset.countParamKey?.let { normalized[it]?.toIntOrNull() } ?: 0
        val replyBudget = if (preset.id == PresetRegistry.XHS_SEARCH_COMMENT_ID &&
            normalized["reply_customers"].orEmpty() == "true"
        ) {
            val per = normalized["reply_max_per_note"]?.toIntOrNull() ?: 0
            val screens = normalized["reply_max_screens"]?.toIntOrNull() ?: 0
            val perBudget = if (per in 1..50) per * 6 else 20
            val screenBudget = if (screens in 1..50) screens * 3 else 20
            20 + perBudget + screenBudget
        } else {
            0
        }
        val maxSteps = if (preset.countParamKey != null && preset.maxStepsPerUnit > 0) {
            maxOf(preset.maxStepsBase, 25 + unitCount * preset.maxStepsPerUnit) + replyBudget
        } else {
            preset.maxStepsBase + replyBudget
        }

        val title = substitute(preset.titleTemplate(zh), tokens).trim()
        val body = substitute(preset.promptTemplate, tokens).trim()
        val fullGoal = if (body.isEmpty()) title else "$title\n\n$body"
        val steps = substitute(preset.stepsTemplate, tokens).trim()

        return RenderedPreset(
            presetId = preset.id,
            displayTitle = title,
            goal = fullGoal,
            steps = steps,
            maxSteps = maxSteps,
            pace = pace,
            normalizedParams = normalized,
            targetPackage = preset.targetPackage,
        )
    }

    private fun injectDerivedTokens(
        presetId: String,
        normalized: Map<String, String>,
        tokens: MutableMap<String, String>,
    ) {
        if (presetId != PresetRegistry.XHS_SEARCH_COMMENT_ID) return

        // 1. 小红书 5 维筛选摘要
        val sort = normalized["xhs_sort"].orEmpty().ifEmpty { "综合" }
        val noteType = normalized["xhs_note_type"].orEmpty().ifEmpty { "不限" }
        val pubTime = normalized["xhs_publish_time"].orEmpty().ifEmpty { "不限" }
        val scope = normalized["xhs_scope"].orEmpty().ifEmpty { "不限" }
        val distance = normalized["xhs_distance"].orEmpty().ifEmpty { "不限" }

        val nonDefaultFilters = buildList {
            if (sort != "综合") add("排序依据=$sort")
            if (noteType != "不限") add("笔记类型=$noteType")
            if (pubTime != "不限") add("发布时间=$pubTime")
            if (scope != "不限") add("搜索范围=$scope")
            if (distance != "不限") add("位置距离=$distance")
        }
        tokens["xhs_filter_summary"] = if (nonDefaultFilters.isEmpty()) {
            "默认（综合排序，类型/时间/范围/距离均不限，搜索后无需点开筛选面板）"
        } else {
            "需在搜索结果页点击左上「全部 ≡」展开筛选面板，依次点选：${nonDefaultFilters.joinToString("、")}，然后收起筛选面板再浏览笔记"
        }

        // 2. 笔记与账号精准过滤规则（列表初筛 + 详情页复核）
        val titleInc = validLines(normalized["title_include"].orEmpty())
        val titleExc = validLines(normalized["title_exclude"].orEmpty())
        val accInc = validLines(normalized["account_include"].orEmpty())
        val accExc = validLines(normalized["account_exclude"].orEmpty())
        val topicInc = validLines(normalized["topic_include"].orEmpty()).map { "#" + it.removePrefix("#") }

        val filterRules = buildList {
            if (titleInc.isNotEmpty()) add("标题必须包含任一关键词：[${titleInc.joinToString(" / ")}]")
            if (titleExc.isNotEmpty()) add("标题严禁包含：[${titleExc.joinToString(" / ")}]")
            if (accInc.isNotEmpty()) add("作者账号必须包含任一关键词：[${accInc.joinToString(" / ")}]")
            if (accExc.isNotEmpty()) add("作者账号严禁包含：[${accExc.joinToString(" / ")}]")
            if (topicInc.isNotEmpty()) add("笔记正文必须包含任一话题：[${topicInc.joinToString(" / ")}]")
        }
        tokens["note_filter_rules"] = if (filterRules.isEmpty()) {
            "无额外关键词过滤（跳过广告、直播、商品推广及 AI 总结大卡片即可）"
        } else {
            filterRules.joinToString("；") +
                "。执行「列表初筛 + 详情页复核」：列表页先跳过标题或作者明显违背条件的卡片；点开笔记后核对完整标题、作者昵称与正文话题，若不满足上述任意条件，严禁评论，立刻点左上角 `<` 返回列表跳过（不计入完成数）"
        }

        // 3. 评论生成方式（固定话术随机/轮换 vs AI 根据提示结合单篇笔记画面实时生成）
        val commentMode = normalized["comment_mode"].orEmpty().ifEmpty { "fixed" }
        val aiPrompt = normalized["ai_prompt"].orEmpty()
        val commentsCount = tokens["comments_count"] ?: "0"
        val commentsBulleted = tokens["comments_bulleted"].orEmpty()

        if (commentMode == "ai") {
            tokens["comment_strategy_header"] =
                "- 评论内容生成模式：AI根据提示生成\n- AI 评论生成提示词：$aiPrompt"
            tokens["comment_action_instruction"] =
                "结合当前打开笔记的截图画面与正文细节，严格按照 AI 提示词「$aiPrompt」现场拟定 1 条真实自然的评论文字并输入（每换一篇新笔记须结合该篇画面重新生成，避免雷同）"
        } else {
            tokens["comment_strategy_header"] =
                "- 评论内容生成模式：多条固定评论随机生成\n" +
                "- 评论话术池（共 $commentsCount 条，每换一篇新笔记随机/轮换选用下一条话术，避免连续发送相同内容）：\n$commentsBulleted"
            tokens["comment_action_instruction"] =
                "输入 1 条当前轮换/随机选用的固定话术（严格参考运行时进度账本指定的下一条话术）"
        }

        // 4. 自定义表情（不添加 vs 从相册选第 N 张图片与文字合并发送）
        val emojiMode = normalized["emoji_mode"].orEmpty().ifEmpty { "none" }
        val emojiPos = normalized["emoji_pos"].orEmpty().ifEmpty { "1" }
        if (emojiMode == "custom_album") {
            tokens["emoji_addon_header"] = "- 表情附加：自定义表情（从手机相册选择第 $emojiPos 张图片），单次仅限 1 张"
            tokens["emoji_action_instruction"] =
                "，然后点击评论输入浮层左侧的「图片/相册」图标打开相册网格；**每次评论严格只支持选择 1 张图片，务必只点击第 $emojiPos 张缩略图右上角的空心圆圈 ○ 勾选出红色「1」（严禁再选第 2 张或点图片正中央放大预览）**，看到底部变成红色「完成(1)」后必须立即点击右下角「完成(1)」回到带图预览浮层（若不慎点进大图预览页，请点击右上角「○ 选择」或左上角 `<` 退回相册网格，切勿按 BACK 或重开 App），最后将文字与图片合并点击右侧红色「发送」按钮"
        } else {
            tokens["emoji_addon_header"] = "- 表情附加：不添加"
            tokens["emoji_action_instruction"] = "，再点击右侧红色「发送」按钮"
        }

        // 5. 回复一级评论（关键字匹配，可选，默认关闭）
        val replyOn = normalized["reply_customers"].orEmpty().trim().lowercase() == "true"
        if (!replyOn) {
            tokens["reply_customer_header"] = "- 回复一级评论（关键字匹配）：关闭"
            tokens["reply_after_send_instruction"] = ""
            tokens["reply_step5_condition"] = ""
            tokens["reply_flow_instructions"] = ""
        } else {
            val replyMaxPerNote = normalized["reply_max_per_note"].orEmpty().ifEmpty { "1" }
            val replyMaxScreens = normalized["reply_max_screens"].orEmpty().ifEmpty { "3" }
            val replyMappingEntries = replyKeywordMap(normalized["reply_keyword_map"].orEmpty())

            val header = buildList {
                add("- 回复一级评论（关键字匹配）：开启")
                add("- 关键字回复映射（每行格式：关键字｜回复内容1，回复内容2；多条回复用逗号分隔，一级评论命中关键字时随机选用一条回复内容；多个关键字命中时优先最长关键字）：")
                addAll(
                    replyMappingEntries.mapIndexed { idx, (keyword, replies) ->
                        "  ${idx + 1}. $keyword｜${replies.joinToString("，")}"
                    },
                )
                add("- 每篇最多回复条数：$replyMaxPerNote（0 表示不限）")
                add("- 最多浏览评论屏数：$replyMaxScreens（0 表示不限）")
                add("- 回复计数说明：回复不计入目标评论条数。")
            }
            tokens["reply_customer_header"] = header.joinToString("\n")
            tokens["reply_after_send_instruction"] =
                "**若上方「回复一级评论（关键字匹配）」为开启：本篇主评论发送成功后不要立刻点左上角 `<` 返回列表，" +
                    "先按第 9 条进入回复一级评论阶段，回复阶段结束后再返回列表。**"
            tokens["reply_step5_condition"] = "（仅当回复一级评论阶段已完成或未开启时）"
            tokens["reply_flow_instructions"] = """
9. 回复一级评论（关键字匹配，仅当上方「回复一级评论（关键字匹配）」为开启时执行）：
   - 触发：每篇笔记主评论发送成功并回到笔记详情后，不要点左上角 `<` 返回列表，先点击底部右侧的评论气泡图标（带评论数的图标）打开评论区。
   - 浏览：在评论区向上轻滑逐屏查看；只处理一级评论，不处理楼中楼二级回复。系统底部【运行时实时进度账本】会标出当前屏幕命中关键字的一级评论并自动轻滑/点击回复入口，请严格按账本提示操作。
   - 关键字匹配：每行映射为「关键字｜回复内容1，回复内容2」。只对正文命中映射关键字的一级评论回复；未命中任何映射关键字的评论跳过不回复；多个关键字同时命中时取最长关键字，等长取配置靠前的规则，并从对应回复内容中随机选用一条。
   - 自动排除：带「作者」标识的评论、纯表情/@无文字评论、本轮已回复过的评论、自己刚发布的主评论。
   - 回复：点击目标评论的回复入口（评论下方/右侧的「回复」按钮或回复图标，不要点头像/昵称）打开回复输入框，输入随机选中的关键字匹配回复内容，再点击红色「发送」按钮发送；发送后回到评论区继续浏览。
   - 结束：达到每篇最多回复条数或最多浏览评论屏数（0=不限）后停止，或评论区已滚动到底/无可回复评论时停止；回复不计入目标评论条数。回复阶段结束后收起评论区回到笔记详情，再点左上角 `<` 返回搜索结果列表继续原有流程；若这是达标前最后一条主评论，也须先完成回复阶段再返回列表并结束。
   - 风控：回复属于公开发布内容；遇验证码、频控、评论失败等提示立即停止并交还人工，绝不循环重试或尝试绕过验证。
            """.trimIndent()
        }
    }

    private fun substitute(template: String, tokens: Map<String, String>): String {
        if (template.isEmpty()) return ""
        return PLACEHOLDER.replace(template) { m ->
            val key = m.groupValues[1]
            tokens[key] ?: m.value
        }
    }

    private val PLACEHOLDER = Regex("""\{\{([A-Za-z0-9_]+)\}\}""")
}
