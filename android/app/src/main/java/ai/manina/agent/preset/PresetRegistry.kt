package ai.manina.agent.preset

import org.json.JSONArray

/**
 * Registry of built-in fixed business intents, with JSON array import support so new presets
 * can be added declaratively without rewriting the execution engine.
 */
object PresetRegistry {
    const val XHS_SEARCH_COMMENT_ID = "xhs_search_comment"

    private fun choicesOf(vararg items: String): List<ParamChoice> =
        items.map { ParamChoice(value = it, labelZh = it, labelEn = it) }

    val xhsSearchComment = PresetIntent(
        id = XHS_SEARCH_COMMENT_ID,
        nameZh = "小红书搜索留痕",
        nameEn = "Xiaohongshu Search & Comment",
        summaryZh = "按关键字自动搜索小红书笔记，支持筛选过滤、AI/话术评论、相册表情与拟人翻页。",
        summaryEn = "Search Xiaohongshu notes with filters, fixed/AI comments, custom album emojis, and human-like scrolling.",
        icon = "message.fill",
        color = "red",
        targetApp = "小红书",
        titleTemplateZh = "小红书搜索留痕｜关键词：{{keyword}}｜目标：{{comment_count}}条",
        titleTemplateEn = "XHS Search & Comment | Keyword: {{keyword}} | Target: {{comment_count}}",
        params = listOf(
            // 1. 基础搜索与目标
            ParamSpec(
                key = "keyword",
                type = ParamType.TEXT,
                labelZh = "搜索关键字",
                labelEn = "Search Keyword",
                hintZh = "多个关键字用中/英文逗号分隔，每次启动随机选用一个；例如：露营装备推荐,露营攻略",
                hintEn = "Separate keywords with , or ，; one is picked at random per launch",
                required = true,
                defaultValue = "露营装备推荐",
                group = "basic",
            ),
            ParamSpec(
                key = "topic_search",
                type = ParamType.BOOL,
                labelZh = "话题搜索",
                labelEn = "Topic Search",
                hintZh = "开启后在关键字前添加 # 按话题搜索",
                hintEn = "Prefix the keyword with # to search as a topic",
                required = false,
                defaultValue = "false",
                group = "basic",
                uiStyle = "inline_switch",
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
                group = "basic",
            ),

            // 2. 笔记与账号精准过滤（可选）
            ParamSpec(
                key = "title_include",
                type = ParamType.TEXT,
                labelZh = "标题包含关键字",
                labelEn = "Title Includes",
                hintZh = "可选，多个词用 ; 分隔，如：学校;旅游;大学生",
                hintEn = "Optional, separate with ;",
                required = false,
                defaultValue = "",
                group = "filter",
            ),
            ParamSpec(
                key = "title_exclude",
                type = ParamType.TEXT,
                labelZh = "标题排除关键字",
                labelEn = "Title Excludes",
                hintZh = "可选，多个词用 ; 分隔，如：旗舰",
                hintEn = "Optional, separate with ;",
                required = false,
                defaultValue = "",
                group = "filter",
            ),
            ParamSpec(
                key = "account_include",
                type = ParamType.TEXT,
                labelZh = "账号包含关键字",
                labelEn = "Account Includes",
                hintZh = "可选，多个词用 ; 分隔，如：姐;哥",
                hintEn = "Optional, separate with ;",
                required = false,
                defaultValue = "",
                group = "filter",
            ),
            ParamSpec(
                key = "account_exclude",
                type = ParamType.TEXT,
                labelZh = "账号排除关键字",
                labelEn = "Account Excludes",
                hintZh = "可选，多个词用 ; 分隔，如：华为;小米",
                hintEn = "Optional, separate with ;",
                required = false,
                defaultValue = "",
                group = "filter",
            ),
            ParamSpec(
                key = "topic_include",
                type = ParamType.TEXT,
                labelZh = "话题包含",
                labelEn = "Topic Includes",
                hintZh = "可选，多个话题用 ; 分隔，如：数码;消费电子",
                hintEn = "Optional, separate with ;",
                required = false,
                defaultValue = "",
                group = "filter",
            ),

            // 3. 小红书原生 5 维搜索筛选（可选，UI 默认收起）
            ParamSpec(
                key = "xhs_sort",
                type = ParamType.CHOICE,
                labelZh = "排序依据",
                labelEn = "Sort By",
                required = false,
                defaultValue = "综合",
                choices = choicesOf("综合", "最新", "最多点赞", "最多评论", "最多收藏"),
                group = "xhs_filter",
                uiStyle = "chips",
            ),
            ParamSpec(
                key = "xhs_note_type",
                type = ParamType.CHOICE,
                labelZh = "笔记类型",
                labelEn = "Note Type",
                required = false,
                defaultValue = "不限",
                choices = choicesOf("不限", "视频", "图文", "直播"),
                group = "xhs_filter",
                uiStyle = "chips",
            ),
            ParamSpec(
                key = "xhs_publish_time",
                type = ParamType.CHOICE,
                labelZh = "发布时间",
                labelEn = "Publish Time",
                required = false,
                defaultValue = "不限",
                choices = choicesOf("不限", "一天内", "一周内", "半年内"),
                group = "xhs_filter",
                uiStyle = "chips",
            ),
            ParamSpec(
                key = "xhs_scope",
                type = ParamType.CHOICE,
                labelZh = "搜索范围",
                labelEn = "Search Scope",
                required = false,
                defaultValue = "不限",
                choices = choicesOf("不限", "已看过", "未看过", "已关注"),
                group = "xhs_filter",
                uiStyle = "chips",
            ),
            ParamSpec(
                key = "xhs_distance",
                type = ParamType.CHOICE,
                labelZh = "位置距离",
                labelEn = "Location Distance",
                required = false,
                defaultValue = "不限",
                choices = choicesOf("不限", "同城", "附近"),
                group = "xhs_filter",
                uiStyle = "chips",
            ),

            // 4. 内容生成方式与评论内容
            ParamSpec(
                key = "comment_mode",
                type = ParamType.CHOICE,
                labelZh = "内容生成",
                labelEn = "Comment Mode",
                required = true,
                defaultValue = "fixed",
                choices = listOf(
                    ParamChoice("fixed", "多条固定评论随机生成", "Fixed Comments (Random)"),
                    ParamChoice("ai", "AI根据提示生成", "AI Generated by Prompt"),
                ),
                group = "comment",
                uiStyle = "segmented",
            ),
            ParamSpec(
                key = "comments",
                type = ParamType.MULTILINE_LIST,
                labelZh = "评论内容",
                labelEn = "Comment Templates",
                hintZh = "支持用 ; 分隔或每行一条评论话术，运行时自动轮换/随机选用",
                hintEn = "Separate by ; or one comment per line",
                required = true,
                defaultValue = "太实用了，先收藏起来周末去试试！\n请问这套装备链接能分享一下吗？\n画面好治愈，已点赞关注～",
                group = "comment",
                visibleWhenKey = "comment_mode",
                visibleWhenValue = "fixed",
            ),
            ParamSpec(
                key = "ai_prompt",
                type = ParamType.TEXT,
                labelZh = "AI 生成提示词",
                labelEn = "AI Comment Prompt",
                hintZh = "结合当前笔记画面与正文，例如：用真实宝妈口吻夸赞实用细节并提问，20字以内",
                hintEn = "e.g. Praise practical details naturally based on the note, under 20 words",
                required = true,
                defaultValue = "",
                group = "comment",
                visibleWhenKey = "comment_mode",
                visibleWhenValue = "ai",
            ),

            // 5. 评论区目标客户回复（可选，默认关闭）
            ParamSpec(
                key = "reply_customers",
                type = ParamType.BOOL,
                labelZh = "回复目标客户评论",
                labelEn = "Reply to Target Customers",
                hintZh = "开启后，主评论发送成功时进入评论区，自动翻滚并回复命中目标客户关键词的评论",
                hintEn = "After posting a comment, browse the comment section and reply to comments matching the target-customer keywords",
                required = false,
                defaultValue = "false",
                group = "reply",
                uiStyle = "inline_switch",
            ),
            ParamSpec(
                key = "reply_include",
                type = ParamType.TEXT,
                labelZh = "目标客户包含词",
                labelEn = "Target Customer Includes",
                hintZh = "评论正文命中任一关键词即视为目标客户；多个词用中/英文逗号或分号分隔，如：求链接,多少钱",
                hintEn = "Reply when a comment contains any keyword; separate with , ， ; or ；",
                required = true,
                defaultValue = "",
                group = "reply",
                visibleWhenKey = "reply_customers",
                visibleWhenValue = "true",
            ),
            ParamSpec(
                key = "reply_exclude",
                type = ParamType.TEXT,
                labelZh = "目标客户排除词",
                labelEn = "Target Customer Excludes",
                hintZh = "评论正文命中任一排除词则跳过（优先级高于包含词），如：广告,同行",
                hintEn = "Skip comments containing any of these keywords (takes priority over includes)",
                required = false,
                defaultValue = "",
                group = "reply",
                visibleWhenKey = "reply_customers",
                visibleWhenValue = "true",
            ),
            ParamSpec(
                key = "reply_mode",
                type = ParamType.CHOICE,
                labelZh = "回复方式",
                labelEn = "Reply Mode",
                required = true,
                defaultValue = "fixed",
                choices = listOf(
                    ParamChoice("fixed", "多条固定回复随机/轮换", "Fixed Replies (Random)"),
                    ParamChoice("ai", "AI根据评论生成", "AI Generated from Comment"),
                ),
                group = "reply",
                visibleWhenKey = "reply_customers",
                visibleWhenValue = "true",
                uiStyle = "segmented",
            ),
            ParamSpec(
                key = "reply_comments",
                type = ParamType.MULTILINE_LIST,
                labelZh = "回复话术",
                labelEn = "Reply Templates",
                hintZh = "每行一条或用 ; 分隔，回复时随机/轮换选用",
                hintEn = "One reply per line or separated by ;",
                required = true,
                defaultValue = "看到你的评论啦，有需要可以私信我详细聊聊～\n这个问题我可以帮你解答，欢迎私信～\n谢谢关注，方便的话私信告诉我你的具体需求～",
                group = "reply",
                visibleWhenKey = "reply_customers",
                visibleWhenValue = "true",
                visibleWhenKey2 = "reply_mode",
                visibleWhenValue2 = "fixed",
            ),
            ParamSpec(
                key = "reply_ai_prompt",
                type = ParamType.TEXT,
                labelZh = "AI 回复提示词",
                labelEn = "AI Reply Prompt",
                hintZh = "结合被回复评论的文字与当前笔记内容，例如：礼貌回应评论中的需求并引导私信咨询，20字以内",
                hintEn = "e.g. Respond naturally to the comment's request and invite a direct message, under 20 words",
                required = true,
                defaultValue = "",
                group = "reply",
                visibleWhenKey = "reply_customers",
                visibleWhenValue = "true",
                visibleWhenKey2 = "reply_mode",
                visibleWhenValue2 = "ai",
            ),
            ParamSpec(
                key = "reply_max_per_note",
                type = ParamType.INT,
                labelZh = "每篇最多回复条数（0=不限）",
                labelEn = "Max Replies per Note (0 = Unlimited)",
                hintZh = "每篇笔记最多回复几条目标客户评论；0 表示不限",
                hintEn = "Maximum target-customer replies per note; 0 means unlimited",
                required = true,
                defaultValue = "1",
                min = 0,
                max = 50,
                group = "reply",
                visibleWhenKey = "reply_customers",
                visibleWhenValue = "true",
            ),
            ParamSpec(
                key = "reply_max_screens",
                type = ParamType.INT,
                labelZh = "最多浏览评论屏数（0=不限）",
                labelEn = "Max Comment Screens (0 = Unlimited)",
                hintZh = "每篇笔记最多轻滑浏览多少屏评论；0 表示不限，滚动到底或无更多评论为止",
                hintEn = "Maximum comment screens to scroll per note; 0 means unlimited until the end",
                required = true,
                defaultValue = "3",
                min = 0,
                max = 50,
                group = "reply",
                visibleWhenKey = "reply_customers",
                visibleWhenValue = "true",
            ),

            // 6. 附加互动（表情：不添加 / 自定义表情 + 相册图片位置）
            ParamSpec(
                key = "emoji_mode",
                type = ParamType.CHOICE,
                labelZh = "表情",
                labelEn = "Emoji Attachment",
                hintZh = "选择「自定义表情」时从手机相册选择指定位置图片随文字合并发送",
                hintEn = "Pick a custom album image when set to Custom Emoji",
                required = true,
                defaultValue = "none",
                choices = listOf(
                    ParamChoice("none", "不添加", "None"),
                    ParamChoice("custom_album", "自定义表情", "Custom Album Image"),
                ),
                group = "emoji",
                uiStyle = "segmented",
            ),
            ParamSpec(
                key = "emoji_pos",
                type = ParamType.INT,
                labelZh = "相册图片位置（第几张）",
                labelEn = "Album Image Position",
                hintZh = "表示从手机相册中选择第几张图片（1–50）",
                hintEn = "Index of image to pick from phone album (1–50)",
                required = true,
                defaultValue = "1",
                min = 1,
                max = 50,
                group = "emoji",
                visibleWhenKey = "emoji_mode",
                visibleWhenValue = "custom_album",
            ),

            // 7. 拟人速度档位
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
                group = "pace",
            ),
        ),
        promptTemplate = """
[固定业务意图模板 · 已由用户点击启动直接授权]
- 目标应用：小红书
- 搜索关键字：{{keyword}}
- 目标评论条数：{{comment_count}} 条（每篇笔记严格只评论 1 次，发完 1 条立即返回列表，严禁在同一篇笔记发送第二条评论！）
- 小红书搜索筛选：{{xhs_filter_summary}}
- 笔记与账号过滤：{{note_filter_rules}}
{{comment_strategy_header}}
{{emoji_addon_header}}
{{reply_customer_header}}
- 操作速度档位：{{pace_label}}（{{pace_behavior}}）

执行步骤与拟人行为规范：
1. 搜索准备与筛选：若当前已在小红书内则直接点搜索入口，否则使用 OPEN 打开「小红书」（先关闭开屏广告、青少年模式或活动弹窗）；在搜索框输入「{{keyword}}」并确认搜索，确保停留在「全部」或「笔记」结果列表。若上方「小红书搜索筛选」存在非默认条件且底部【筛选状态】尚未标记完成，先点击顶部「全部 ≡」展开筛选面板依次点选，**再点击筛选面板底部右下角的「^ 收起」按钮返回列表**；**筛选只需做一次，收起后整轮运行期间严禁再次点击「全部 ≡」**！若筛选均为默认或【筛选状态】显示已完成，直接开始浏览列表笔记。
2. 逐篇筛选与严禁复点（结合底部【运行时实时进度账本】）：按从左到右、从上到下的顺序依次打开当前屏幕内**封面与标题完整可见**且尚未访问过的普通笔记；跳过广告、直播、商品推广、搜索页上半屏的 AI 总结大卡片，以及翻页后紧贴顶部分类栏下方（`y < 240`）仅露出半截尾巴的上一屏残留卡片。若配置了标题/账号/话题过滤规则，**列表页先初筛跳过明显不符的卡片，点开笔记后在详情页复核完整标题、作者昵称与正文 `#话题`，不符则绝不评论并立刻点左上角 `<` 返回列表跳过（不计入完成数）**！每次回到列表页时，必须核对底部【运行时实时进度账本】中的「当前列表屏禁点坐标」，**绝不重复点击已打开过或顶部残留的旧笔记**！
3. 分类型浏览与评论（每篇仅 1 条）：
   - 【普通图文笔记】：点开后短暂停留并向下轻滑浏览正文，复核过滤条件通过后，点击底部「说点什么…」输入框，{{comment_action_instruction}}{{emoji_action_instruction}}。
   - 【视频笔记】（表现为全屏视频播放、右侧竖排点赞/评论/收藏图标或底部进度条）：先执行 WAIT 播放观看几秒钟，然后轻点视频画面中央暂停播放，复核过滤条件通过后，点评论图标或底部输入框，{{comment_action_instruction}}{{emoji_action_instruction}}。
4. 发送确认与严禁同篇二评（必看红色「发送」按钮是否消失）：蓝牙键盘粘贴输入后，第 1 次点击红色「发送」通常仅收起输入光标；**若下一步截图中半屏评论浮层与右侧红色「发送」按钮仍然存在，必须再点 1 次红色「发送」（此时严禁点击左上角 `<`，否则会关掉输入框导致未发出）！** 只要下一步截图看到评论输入弹窗已关闭/收起（红色「发送」按钮消失、回到笔记正文页），即代表本篇笔记评论已发送成功（已完成数 +1）！绝不要翻评论区核对，也绝不要再点底部「说点什么…」发送第二条！{{reply_after_send_instruction}}
5. 立刻返回列表（优先点左上角 `<`）{{reply_step5_condition}}：确认评论输入弹窗已关闭/收起（或过滤校验不符需要跳过）后，立刻 TAP 屏幕左上角的返回箭头 `<` 返回搜索结果列表（不要点右侧边缘悬浮红包挂件叉号，也不要依赖 BACK 按键退出笔记页）。
6. 及时轻缓翻页：回到搜索列表页后，一旦当前屏幕内可见的普通笔记均已评完（或因过滤跳过）且尚未达到 {{comment_count}} 条时，**必须立即执行一次 SWIPE_UP 轻轻滑动列表**让下方的新笔记露出来，再继续逐条打开新笔记评论。
7. 达标结束：累计完成 {{comment_count}} 条不同笔记评论后，立即停止并返回 DONE，在 answer 中汇总实际完成条数及已评论笔记结果。
8. 风控与边界保护：如遇未登录弹窗、滑块/拼图验证码、账号异常提示或「操作频繁 / 评论受限 / 禁言」提示，或连续翻页已无新笔记可评，立即 HANDBACK 暂停交还人工，绝不强行重复点击或尝试绕过验证。
{{reply_flow_instructions}}
        """.trimIndent(),
        stepsTemplate = "",
        maxStepsBase = 100,
        maxStepsPerUnit = 16,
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
