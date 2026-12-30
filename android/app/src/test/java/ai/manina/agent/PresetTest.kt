package ai.manina.agent

import ai.manina.agent.data.KeyValues
import ai.manina.agent.preset.PaceProfile
import ai.manina.agent.preset.ParamType
import ai.manina.agent.preset.PresetIntent
import ai.manina.agent.preset.PresetParamStore
import ai.manina.agent.preset.PresetRegistry
import ai.manina.agent.preset.PresetRenderer
import ai.manina.agent.preset.ValidationError
import ai.manina.agent.run.ListVisitTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetTest {
    private class MemoryKeyValues : KeyValues {
        private val map = linkedMapOf<String, String>()
        override fun bool(key: String, default: Boolean) = map[key]?.toBooleanStrictOrNull() ?: default
        override fun putBool(key: String, value: Boolean) { map[key] = value.toString() }
        override fun string(key: String) = map[key]
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    @Test fun registryHasXiaohongshuAndRoundTripsJson() {
        val xhs = PresetRegistry.byId(PresetRegistry.XHS_SEARCH_COMMENT_ID)
        assertNotNull(xhs)
        assertEquals("com.xingin.xhs", xhs!!.targetPackage)
        val parsed = PresetIntent.fromJson(xhs.toJson())
        assertEquals(xhs.id, parsed.id)
        assertEquals(xhs.params.size, parsed.params.size)
        assertEquals(xhs.promptTemplate, parsed.promptTemplate)
        assertEquals(xhs.maxStepsPerUnit, parsed.maxStepsPerUnit)
        assertEquals(xhs.targetPackage, parsed.targetPackage)
        assertEquals(xhs.params.map { it.group }, parsed.params.map { it.group })
        assertEquals(xhs.params.map { it.visibleWhenKey }, parsed.params.map { it.visibleWhenKey })
        assertEquals(xhs.params.map { it.visibleWhenValue }, parsed.params.map { it.visibleWhenValue })
        assertEquals(xhs.params.map { it.uiStyle }, parsed.params.map { it.uiStyle })
        assertEquals(ParamType.BOOL, xhs.params.first { it.key == "topic_search" }.type)
        assertEquals(ParamType.BOOL, parsed.params.first { it.key == "topic_search" }.type)
        val replySwitch = xhs.params.first { it.key == "reply_customers" }
        assertEquals(ParamType.BOOL, replySwitch.type)
        assertEquals("false", replySwitch.defaultValue)
        assertEquals("reply_customers", xhs.params.first { it.key == "reply_keyword_map" }.visibleWhenKey)
        assertEquals("true", xhs.params.first { it.key == "reply_keyword_map" }.visibleWhenValue)
        assertTrue(xhs.params.first { it.key == "reply_keyword_map" }.visibleWhenKey2 == null)
        assertEquals("reply_customers", parsed.params.first { it.key == "reply_keyword_map" }.visibleWhenKey)
        assertEquals(
            emptyList<String>(),
            xhs.params.map { it.key }.filter {
                it in setOf("reply_include", "reply_exclude", "reply_mode", "reply_comments", "reply_ai_prompt")
            },
        )
        assertEquals(0, xhs.params.first { it.key == "reply_max_per_note" }.min)
        assertEquals(0, xhs.params.first { it.key == "reply_max_screens" }.min)
        // UI renders params in registry order: reply block sits below 表情 and above 操作速度档位.
        val groups = xhs.params.map { it.group }
        assertTrue(groups.indexOf("emoji") < groups.indexOf("reply"))
        assertTrue(groups.indexOf("reply") < groups.indexOf("pace"))
        assertEquals("reply", parsed.params.first { it.key == "reply_customers" }.group)
    }

    @Test fun validateCatchesInvalidInputs() {
        val xhs = PresetRegistry.xhsSearchComment
        val errs = PresetRenderer.validate(
            xhs,
            mapOf(
                "keyword" to "   ",
                "comment_count" to "51",
                "comments" to "\n  \n",
                "pace" to "turbo",
            ),
        )
        assertEquals(ValidationError.REQUIRED, errs["keyword"])
        assertEquals(ValidationError.OUT_OF_RANGE, errs["comment_count"])
        assertEquals(ValidationError.EMPTY_LIST, errs["comments"])
        assertEquals(ValidationError.INVALID_CHOICE, errs["pace"])

        val nonInt = PresetRenderer.validate(
            xhs,
            mapOf(
                "keyword" to "露营",
                "comment_count" to "abc",
                "comments" to "赞",
                "pace" to "human_slow",
            ),
        )
        assertEquals(ValidationError.INVALID_INT, nonInt["comment_count"])
    }

    @Test fun renderInjectsParamsAndComputesMaxSteps() {
        val xhs = PresetRegistry.xhsSearchComment
        val rendered = PresetRenderer.render(
            xhs,
            mapOf(
                "keyword" to "  露营装备推荐  ",
                "comment_count" to "10",
                "comments" to "  很实用！ \n\n 请问链接？ \n",
                "pace" to "standard",
            ),
            zh = true,
        )
        assertEquals("小红书搜索留痕｜关键词：露营装备推荐｜目标：10条", rendered.displayTitle)
        assertTrue(rendered.goal.startsWith(rendered.displayTitle))
        assertTrue(rendered.goal.contains("搜索关键字：露营装备推荐"))
        assertTrue(rendered.goal.contains("目标评论条数：10 条"))
        assertTrue(rendered.goal.contains("1. 很实用！"))
        assertTrue(rendered.goal.contains("2. 请问链接？"))
        assertTrue(rendered.goal.contains("共 2 条"))
        assertTrue(rendered.goal.contains("评论输入弹窗已关闭/收起"))
        assertTrue(rendered.goal.contains("左上角的返回箭头 `<`"))
        assertTrue(rendered.goal.contains("视频笔记"))
        assertEquals(PaceProfile.STANDARD, rendered.pace)
        assertEquals(185, rendered.maxSteps) // max(100, 25 + 10 * 16)
        assertEquals("", rendered.steps)
        assertEquals("com.xingin.xhs", rendered.targetPackage)
    }

    @Test fun validLinesSupportsSemicolonsAndNewlines() {
        assertEquals(
            listOf("评论1", "评论2", "评论3"),
            PresetRenderer.validLines("评论1; 评论2；\n  评论3 \n"),
        )
    }

    @Test fun conditionalVisibilityAndValidationRespectsMode() {
        val xhs = PresetRegistry.xhsSearchComment
        // fixed mode ignores empty ai_prompt; none emoji ignores out-of-range emoji_pos
        val fixedErrs = PresetRenderer.validate(
            xhs,
            mapOf(
                "keyword" to "露营",
                "comment_count" to "5",
                "comment_mode" to "fixed",
                "comments" to "不错",
                "ai_prompt" to "",
                "emoji_mode" to "none",
                "emoji_pos" to "0",
                "pace" to "human_slow",
            ),
        )
        assertTrue(fixedErrs.isEmpty())

        // ai mode requires ai_prompt and ignores empty comments; custom_album validates emoji_pos 1..50
        val aiErrs = PresetRenderer.validate(
            xhs,
            mapOf(
                "keyword" to "露营",
                "comment_count" to "5",
                "comment_mode" to "ai",
                "comments" to "",
                "ai_prompt" to "",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "0",
                "pace" to "human_slow",
            ),
        )
        assertEquals(ValidationError.REQUIRED, aiErrs["ai_prompt"])
        assertEquals(ValidationError.OUT_OF_RANGE, aiErrs["emoji_pos"])
        assertTrue(!aiErrs.containsKey("comments"))
    }

    @Test fun renderInjectsV2FiltersAiPromptAndCustomAlbumEmoji() {
        val xhs = PresetRegistry.xhsSearchComment
        val rendered = PresetRenderer.render(
            xhs,
            mapOf(
                "keyword" to "母婴品牌 旗舰店",
                "comment_count" to "5",
                "title_include" to "测评;攻略",
                "title_exclude" to "广告；广子",
                "account_include" to "妈妈",
                "account_exclude" to "旗舰",
                "topic_include" to "育儿;#母婴好物",
                "xhs_sort" to "最新",
                "xhs_note_type" to "图文",
                "xhs_publish_time" to "一天内",
                "xhs_scope" to "未看过",
                "xhs_distance" to "不限",
                "comment_mode" to "ai",
                "ai_prompt" to "以宝妈口吻夸赞细节并提问",
                "emoji_mode" to "custom_album",
                "emoji_pos" to "3",
                "pace" to "human_slow",
            ),
            zh = true,
        )
        assertTrue(rendered.goal.contains("排序依据=最新"))
        assertTrue(rendered.goal.contains("笔记类型=图文"))
        assertTrue(rendered.goal.contains("发布时间=一天内"))
        assertTrue(rendered.goal.contains("搜索范围=未看过"))
        assertTrue(rendered.goal.contains("标题必须包含任一关键词：[测评 / 攻略]"))
        assertTrue(rendered.goal.contains("标题严禁包含：[广告 / 广子]"))
        assertTrue(rendered.goal.contains("作者账号必须包含任一关键词：[妈妈]"))
        assertTrue(rendered.goal.contains("作者账号严禁包含：[旗舰]"))
        assertTrue(rendered.goal.contains("笔记正文必须包含任一话题：[#育儿 / #母婴好物]"))
        assertTrue(rendered.goal.contains("AI 评论生成提示词：以宝妈口吻夸赞细节并提问"))
        assertTrue(rendered.goal.contains("自定义表情（从手机相册选择第 3 张图片）"))
        assertTrue(rendered.goal.contains("第 3 张缩略图右上角的空心圆圈"))
        assertTrue(rendered.goal.contains("完成(1)"))
    }

    @Test fun keywordSupportsCommaSeparatedListAndValidation() {
        val xhs = PresetRegistry.xhsSearchComment
        assertEquals(
            listOf("攀岩", "露营", "北京攀岩"),
            PresetRenderer.keywordOptions("攀岩, 露营，北京攀岩,， , "),
        )
        val errs = PresetRenderer.validate(
            xhs,
            mapOf(
                "keyword" to " , ,， ",
                "comment_count" to "5",
                "comments" to "好棒",
                "pace" to "human_slow",
            ),
        )
        assertEquals(ValidationError.REQUIRED, errs["keyword"])

        val badBool = PresetRenderer.validate(
            xhs,
            mapOf(
                "keyword" to "攀岩",
                "comment_count" to "5",
                "comments" to "好棒",
                "topic_search" to "yes",
                "pace" to "human_slow",
            ),
        )
        assertEquals(ValidationError.INVALID_CHOICE, badBool["topic_search"])
    }

    @Test fun renderPicksOneKeywordFromCommaListPerLaunch() {
        val xhs = PresetRegistry.xhsSearchComment
        val rendered = PresetRenderer.render(
            xhs,
            mapOf(
                "keyword" to "攀岩, 露营，北京攀岩",
                "comment_count" to "5",
                "comments" to "好棒",
                "pace" to "human_slow",
            ),
            zh = true,
            keywordPicker = { it.last() },
        )
        assertEquals("北京攀岩", rendered.normalizedParams["keyword"])
        assertTrue(rendered.displayTitle.contains("关键词：北京攀岩"))
        assertTrue(rendered.goal.contains("- 搜索关键字：北京攀岩"))
        assertTrue(rendered.goal.contains("在搜索框输入「北京攀岩」并确认搜索"))
        assertFalse(rendered.goal.contains("露营"))

        val seen = (0 until 30).map {
            PresetRenderer.render(
                xhs,
                mapOf(
                    "keyword" to "攀岩,露营,北京攀岩",
                    "comment_count" to "5",
                    "comments" to "好棒",
                    "pace" to "human_slow",
                ),
                zh = true,
            ).normalizedParams["keyword"]
        }.toSet()
        assertTrue(seen.all { it in setOf("攀岩", "露营", "北京攀岩") })
        assertTrue("expected random keyword selection across launches, got $seen", seen.size >= 2)
    }

    @Test fun topicSearchSwitchPrefixesHashInRenderedGoal() {
        val xhs = PresetRegistry.xhsSearchComment
        val topic = PresetRenderer.render(
            xhs,
            mapOf(
                "keyword" to "攀岩, 露营",
                "topic_search" to "true",
                "comment_count" to "5",
                "comments" to "好棒",
                "pace" to "human_slow",
            ),
            zh = true,
            keywordPicker = { it.first() },
        )
        assertEquals("#攀岩", topic.normalizedParams["keyword"])
        assertTrue(topic.displayTitle.contains("关键词：#攀岩"))
        assertTrue(topic.goal.contains("- 搜索关键字：#攀岩"))
        assertTrue(topic.goal.contains("在搜索框输入「#攀岩」并确认搜索"))

        val alreadyHash = PresetRenderer.render(
            xhs,
            mapOf(
                "keyword" to "#攀岩",
                "topic_search" to "true",
                "comment_count" to "5",
                "comments" to "好棒",
                "pace" to "human_slow",
            ),
            zh = true,
            keywordPicker = { it.first() },
        )
        assertEquals("#攀岩", alreadyHash.normalizedParams["keyword"])

        val off = PresetRenderer.render(
            xhs,
            mapOf(
                "keyword" to "攀岩",
                "topic_search" to "false",
                "comment_count" to "5",
                "comments" to "好棒",
                "pace" to "human_slow",
            ),
            zh = true,
            keywordPicker = { it.first() },
        )
        assertEquals("攀岩", off.normalizedParams["keyword"])
        assertFalse(off.displayTitle.contains("#"))

        val tracker = ListVisitTracker.forPresetGoal(topic.goal)
        assertEquals("#攀岩", tracker.searchKeyword)
    }

    @Test fun replyCustomersParamsValidateAndRenderWhenEnabled() {
        val xhs = PresetRegistry.xhsSearchComment
        val base = mapOf(
            "keyword" to "露营",
            "comment_count" to "5",
            "comments" to "好棒",
            "pace" to "human_slow",
        )

        // Off by default: reply fields stay hidden and do not fail validation.
        val offErrs = PresetRenderer.validate(
            xhs,
            base + mapOf(
                "reply_customers" to "false",
                "reply_keyword_map" to "无效映射",
                "reply_max_per_note" to "99",
            ),
        )
        assertFalse(offErrs.containsKey("reply_keyword_map"))
        assertFalse(offErrs.containsKey("reply_max_per_note"))

        // On: keyword mapping required, ranges 0..50, malformed lines rejected.
        val onBase = base + mapOf(
            "reply_customers" to "true",
            "reply_keyword_map" to " ",
            "reply_max_per_note" to "51",
            "reply_max_screens" to "0",
        )
        val errs = PresetRenderer.validate(xhs, onBase)
        assertEquals(ValidationError.REQUIRED, errs["reply_keyword_map"])
        assertEquals(ValidationError.OUT_OF_RANGE, errs["reply_max_per_note"])
        assertFalse(errs.containsKey("reply_max_screens"))

        val malformedErrs = PresetRenderer.validate(
            xhs,
            onBase + mapOf(
                "reply_keyword_map" to "求链接没有分隔符\n只有关键字｜\n｜没有关键字",
                "reply_max_per_note" to "0",
            ),
        )
        assertEquals(ValidationError.INVALID_FORMAT, malformedErrs["reply_keyword_map"])

        val missingRepliesErrs = PresetRenderer.validate(
            xhs,
            onBase + mapOf(
                "reply_keyword_map" to "求链接｜有回复\n多少钱｜ ",
                "reply_max_per_note" to "0",
            ),
        )
        assertEquals(ValidationError.INVALID_FORMAT, missingRepliesErrs["reply_keyword_map"])

        val rendered = PresetRenderer.render(
            xhs,
            base + mapOf(
                "reply_customers" to "true",
                "reply_keyword_map" to "求链接｜关键词回复A，关键词回复B\n多少钱|回复C,回复D",
                "reply_max_per_note" to "0",
                "reply_max_screens" to "5",
            ),
            zh = true,
        )
        assertTrue(rendered.goal.contains("- 回复一级评论（关键字匹配）：开启"))
        assertTrue(rendered.goal.contains("关键字回复映射"))
        assertTrue(rendered.goal.contains("1. 求链接｜关键词回复A，关键词回复B"))
        assertTrue(rendered.goal.contains("2. 多少钱｜回复C，回复D"))
        assertFalse(rendered.goal.contains("目标客户包含词"))
        assertFalse(rendered.goal.contains("回复话术池"))
        assertTrue(rendered.goal.contains("每篇最多回复条数：0（0 表示不限）"))
        assertTrue(rendered.goal.contains("最多浏览评论屏数：5（0 表示不限）"))
        assertTrue(rendered.goal.contains("回复不计入目标评论条数"))
        assertTrue(rendered.goal.contains("9. 回复一级评论"))
        assertEquals(
            listOf("求链接" to listOf("关键词回复A", "关键词回复B"), "多少钱" to listOf("回复C", "回复D")),
            PresetRenderer.replyKeywordMap("求链接｜关键词回复A，关键词回复B\n多少钱|回复C,回复D"),
        )
        val tracker = ListVisitTracker.forPresetGoal(rendered.goal)
        assertTrue(tracker.replyCustomers)
        assertEquals(listOf("求链接", "多少钱"), tracker.replyMappings.map { it.keyword })
        assertEquals(listOf("关键词回复A", "关键词回复B"), tracker.replyMappings[0].replies)
        assertEquals(listOf("回复C", "回复D"), tracker.replyMappings[1].replies)
        assertEquals(0, tracker.replyMaxPerNote)
        assertEquals(5, tracker.replyMaxScreens)
        assertTrue("enabled reply flow needs a larger step budget", rendered.maxSteps > 119)

        val off = PresetRenderer.render(xhs, base, zh = true)
        assertTrue(off.goal.contains("- 回复一级评论（关键字匹配）：关闭"))
        assertFalse(off.goal.contains("关键字回复映射"))
        assertFalse(off.goal.contains("9. 回复一级评论"))
        assertFalse(ListVisitTracker.forPresetGoal(off.goal).replyCustomers)
    }

    @Test fun paramStorePersistsAndResets() {
        val store = PresetParamStore(MemoryKeyValues())
        val xhs = PresetRegistry.xhsSearchComment

        val initial = store.load(xhs)
        assertEquals("5", initial["comment_count"])
        assertEquals("false", initial["topic_search"])

        assertEquals("false", initial["reply_customers"])
        assertEquals("1", initial["reply_max_per_note"])
        assertEquals("3", initial["reply_max_screens"])
        assertTrue(initial["reply_keyword_map"]!!.contains("求链接｜"))

        store.save(
            xhs.id,
            initial + ("keyword" to "手冲咖啡,挂耳咖啡") + ("comment_count" to "8") + ("topic_search" to "true") +
                ("reply_customers" to "true") + ("reply_keyword_map" to "咖啡｜休息一下，提提神") +
                ("reply_max_per_note" to "0"),
        )
        val reloaded = store.load(xhs)
        assertEquals("手冲咖啡,挂耳咖啡", reloaded["keyword"])
        assertEquals("8", reloaded["comment_count"])
        assertEquals("true", reloaded["topic_search"])
        assertEquals("true", reloaded["reply_customers"])
        assertEquals("咖啡｜休息一下，提提神", reloaded["reply_keyword_map"])
        assertEquals("0", reloaded["reply_max_per_note"])

        val afterReset = store.reset(xhs)
        assertEquals("露营装备推荐", afterReset["keyword"])
        assertEquals("5", afterReset["comment_count"])
        assertEquals("false", afterReset["topic_search"])
        assertEquals("false", afterReset["reply_customers"])
        assertEquals("1", afterReset["reply_max_per_note"])
        assertEquals("3", afterReset["reply_max_screens"])
    }
}
