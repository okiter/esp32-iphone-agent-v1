package ai.manina.agent.preset

enum class ValidationError {
    REQUIRED,
    INVALID_INT,
    OUT_OF_RANGE,
    EMPTY_LIST,
    INVALID_CHOICE,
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
        val maxSteps = if (preset.countParamKey != null && preset.maxStepsPerUnit > 0) {
            maxOf(preset.maxStepsBase, 25 + unitCount * preset.maxStepsPerUnit)
        } else {
            preset.maxStepsBase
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
