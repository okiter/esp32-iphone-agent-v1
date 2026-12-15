package ai.manina.agent

import ai.manina.agent.data.KeyValues
import ai.manina.agent.preset.PaceProfile
import ai.manina.agent.preset.PresetIntent
import ai.manina.agent.preset.PresetParamStore
import ai.manina.agent.preset.PresetRegistry
import ai.manina.agent.preset.PresetRenderer
import ai.manina.agent.preset.ValidationError
import org.junit.Assert.assertEquals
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
        assertEquals(145, rendered.maxSteps) // max(100, 25 + 10 * 12)
        assertEquals("", rendered.steps)
        assertEquals("com.xingin.xhs", rendered.targetPackage)
    }

    @Test fun paramStorePersistsAndResets() {
        val store = PresetParamStore(MemoryKeyValues())
        val xhs = PresetRegistry.xhsSearchComment

        val initial = store.load(xhs)
        assertEquals("5", initial["comment_count"])

        store.save(xhs.id, initial + ("keyword" to "手冲咖啡") + ("comment_count" to "8"))
        val reloaded = store.load(xhs)
        assertEquals("手冲咖啡", reloaded["keyword"])
        assertEquals("8", reloaded["comment_count"])

        val afterReset = store.reset(xhs)
        assertEquals("露营装备推荐", afterReset["keyword"])
        assertEquals("5", afterReset["comment_count"])
    }
}
