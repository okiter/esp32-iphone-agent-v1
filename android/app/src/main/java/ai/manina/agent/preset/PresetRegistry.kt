package ai.manina.agent.preset

import org.json.JSONArray

/**
 * Registry of built-in fixed business intents, with JSON array import support so new presets
 * can be added declaratively without rewriting the execution engine.
 */
object PresetRegistry {
    const val XHS_SEARCH_COMMENT_ID = "xhs_search_comment"

    val xhsSearchComment = PresetIntent(
        id = XHS_SEARCH_COMMENT_ID,
        nameZh = "小红书搜索留痕",
        nameEn = "Xiaohongshu Search & Comment",
        summaryZh = "按关键字自动搜索小红书笔记，拟人浏览、自动翻页并轮换话术评论。",
        summaryEn = "Search Xiaohongshu notes by keyword, browse naturally, auto-scroll pages, and post rotated comments.",
        icon = "message.fill",
        color = "red",
        targetApp = "小红书",
        titleTemplateZh = "小红书搜索留痕｜关键词：{{keyword}}｜目标：{{comment_count}}条",
        titleTemplateEn = "XHS Search & Comment | Keyword: {{keyword}} | Target: {{comment_count}}",
        params = listOf(
            ParamSpec(
                key = "keyword",
                type = ParamType.TEXT,
                labelZh = "搜索关键字",
                labelEn = "Search Keyword",
                hintZh = "例如：露营装备推荐",
                hintEn = "e.g. camping gear",
                required = true,
                defaultValue = "露营装备推荐",
            ),
            ParamSpec(
                key = "comment_count",
                type = ParamType.INT,
                labelZh = "目标评论条数（1–50）",
                labelEn = "Target Comment Count (1–50)",
                hintZh = "1 到 50 之间的整数",
                hintEn = "Integer between 1 and 50",
                required = true,
                defaultValue = "5",
                min = 1,
                max = 50,
            ),
            ParamSpec(
                key = "comments",
                type = ParamType.MULTILINE_LIST,
                labelZh = "评论话术（每行一条）",
                labelEn = "Comment Templates (one per line)",
                hintZh = "每行输入一条评论话术，运行时自动轮换/随机选用",
                hintEn = "One comment per line; rotated naturally across notes",
                required = true,
                defaultValue = "太实用了，先收藏起来周末去试试！\n请问这套装备链接能分享一下吗？\n画面好治愈，已点赞关注～",
            ),
            ParamSpec(
                key = "pace",
                type = ParamType.CHOICE,
                labelZh = "操作速度档位",
                labelEn = "Pacing Profile",
                required = true,
                defaultValue = PaceProfile.HUMAN_SLOW.raw,
                choices = PaceProfile.entries.map {
                    ParamChoice(
                        value = it.raw,
                        labelZh = it.labelZh,
                        labelEn = it.labelEn,
                        descZh = it.descZh,
                        descEn = it.descEn,
                    )
                },
            ),
        ),
        promptTemplate = """
[固定业务意图模板 · 已由用户点击启动直接授权]
- 目标应用：小红书
- 搜索关键字：{{keyword}}
- 目标评论条数：{{comment_count}} 条（每篇笔记严格只评论 1 次，发完 1 条立即返回列表，严禁在同一篇笔记发送第二条评论！）
- 操作速度档位：{{pace_label}}（{{pace_behavior}}）
- 评论话术池（共 {{comments_count}} 条，每换一篇新笔记轮换选用下一条话术，避免连续发送相同内容）：
{{comments_bulleted}}

执行步骤与拟人行为规范：
1. 搜索准备：若当前已在小红书内则直接点搜索入口，否则使用 OPEN 打开「小红书」（先关闭开屏广告、青少年模式或活动弹窗）；在搜索框输入「{{keyword}}」并确认搜索，确保停留在「全部」或「笔记」结果列表。
2. 逐篇筛选与严禁复点（结合底部【运行时实时进度账本】）：按从左到右、从上到下的顺序依次打开当前屏幕内**封面与标题完整可见**且尚未访问过的普通笔记；跳过广告、直播、商品推广、搜索页上半屏的 AI 总结大卡片，以及翻页后紧贴顶部分类栏下方（`y < 240`）仅露出半截尾巴的上一屏残留卡片。每次回到列表页时，必须核对底部【运行时实时进度账本】中的「当前列表屏禁点坐标」，**绝不重复点击已打开过或顶部残留的旧笔记**！
3. 分类型浏览与评论（每篇仅 1 条，严格选用账本指定的下一条轮换话术）：
   - 【普通图文笔记】：点开后短暂停留并向下轻滑浏览正文，点击底部「说点什么…」输入框，输入 1 条当前轮换话术，点击右侧红色「发送」按钮。
   - 【视频笔记】（表现为全屏视频播放、右侧竖排点赞/评论/收藏图标或底部进度条）：先执行 WAIT 播放观看几秒钟，然后轻点视频画面中央暂停播放，再点评论图标或底部输入框，输入 1 条当前轮换话术，点击右侧红色「发送」按钮。
4. 发送确认与严禁同篇二评（必看红色「发送」按钮是否消失）：蓝牙键盘粘贴输入后，第 1 次点击红色「发送」通常仅收起输入光标；**若下一步截图中半屏评论浮层与右侧红色「发送」按钮仍然存在，必须再点 1 次红色「发送」（此时严禁点击左上角 `<`，否则会关掉输入框导致未发出）！** 只要下一步截图看到评论输入弹窗已关闭/收起（红色「发送」按钮消失、回到笔记正文页），即代表本篇笔记评论已发送成功（已完成数 +1）！绝不要翻评论区核对，也绝不要再点底部「说点什么…」发送第二条！
5. 立刻返回列表（优先点左上角 `<`）：确认评论输入弹窗已关闭/收起后，立刻 TAP 屏幕左上角的返回箭头 `<` 返回搜索结果列表（不要点右侧边缘悬浮红包挂件叉号，也不要依赖 BACK 按键退出笔记页）。
6. 及时轻缓翻页：回到搜索列表页后，一旦当前屏幕内可见的普通笔记均已评完（例如首屏 AI 总结卡片下方仅露出的左右 2 篇笔记都已在已打开坐标中）且尚未达到 {{comment_count}} 条时，**必须立即执行一次 SWIPE_UP 轻轻滑动列表**让下方的新笔记露出来，再继续逐条打开新笔记评论。
7. 达标结束：累计完成 {{comment_count}} 条不同笔记评论后，立即停止并返回 DONE，在 answer 中汇总实际完成条数及已评论笔记结果。
8. 风控与边界保护：如遇未登录弹窗、滑块/拼图验证码、账号异常提示或「操作频繁 / 评论受限 / 禁言」提示，或连续翻页已无新笔记可评，立即 HANDBACK 暂停交还人工，绝不强行重复点击或尝试绕过验证。
        """.trimIndent(),
        stepsTemplate = "",
        maxStepsBase = 100,
        maxStepsPerUnit = 12,
        countParamKey = "comment_count",
        paceParamKey = "pace",
        targetPackage = "com.xingin.xhs",
    )

    val builtIn: List<PresetIntent> = listOf(xhsSearchComment)

    fun fromJsonArray(rawJson: String): List<PresetIntent> {
        val arr = JSONArray(rawJson)
        return (0 until arr.length()).map { PresetIntent.fromJson(arr.getJSONObject(it)) }
    }

    fun all(extraJson: String? = null): List<PresetIntent> {
        if (extraJson.isNullOrBlank()) return builtIn
        val extra = runCatching { fromJsonArray(extraJson) }.getOrDefault(emptyList())
        val byId = linkedMapOf<String, PresetIntent>()
        builtIn.forEach { byId[it.id] = it }
        extra.forEach { byId[it.id] = it }
        return byId.values.toList()
    }

    fun byId(id: String?, extraJson: String? = null): PresetIntent? =
        id?.let { target -> all(extraJson).firstOrNull { it.id == target } }
}
