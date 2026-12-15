package ai.manina.agent

import ai.manina.agent.act.ActResult
import ai.manina.agent.act.readAct
import ai.manina.agent.api.Ask
import ai.manina.agent.capture.Shot
import ai.manina.agent.preset.PaceProfile
import ai.manina.agent.run.Brain
import ai.manina.agent.run.HumanPacer
import ai.manina.agent.run.Phone
import ai.manina.agent.run.RunLoop
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HumanPacerTest {
    @Test fun boundsAndActionExtras() {
        val slowMin = HumanPacer(PaceProfile.HUMAN_SLOW) { 0.0 }
        val slowMax = HumanPacer(PaceProfile.HUMAN_SLOW) { 1.0 }
        assertEquals(1_800L, slowMin.delayAfter("tap"))
        assertEquals(3_800L, slowMax.delayAfter("tap"))
        assertEquals(1_800L + 2_800L, slowMin.delayAfter("open"))
        assertEquals(3_800L + 1_500L, slowMax.delayAfter("type"))

        val stdMid = HumanPacer(PaceProfile.STANDARD) { 0.5 }
        assertEquals(1_350L, stdMid.delayAfter("swipe"))
        assertEquals(1_350L + 1_500L, stdMid.delayAfter("OPEN"))
    }

    @Test fun runLoopWithHumanPacerCompletesCleanly() = runTest {
        val n = Shot.THUMB_W * Shot.THUMB_H
        val phone = object : Phone {
            var level = 0
            override suspend fun shot(): Shot {
                level += 40
                return Shot("img", 540, 960, 1080, 1920, 0, ByteArray(n) { level.toByte() }, ByteArray(0))
            }
            override suspend fun tap(s: Shot, x: Double, y: Double, what: String) {}
            override suspend fun swipe(s: Shot, direction: String) {}
            override suspend fun back() {}
            override suspend fun home() {}
            override suspend fun type(text: String) {}
            override suspend fun open(app: String) = true
            override fun isInstalled(app: String) = false
            override suspend fun reset() {}
        }
        val answers = mutableListOf(
            """{"op":"OPEN","op_prob":0.9,"step":"1","step_text":"打开小红书"}""",
            """{"op":"DONE","op_prob":0.9,"step":"done"}""",
        )
        val brain = object : Brain {
            override suspend fun plan(goal: String, image: String, runId: String, ask: Ask) = "1. 打开小红书"
            override suspend fun act(goal: String, image: String, plan: String, history: String, runId: String): ActResult =
                readAct(answers.removeAt(0))
        }
        val state = RunLoop(brain, phone, "小红书搜索留痕", pacer = HumanPacer(PaceProfile.HUMAN_SLOW) { 0.0 }).run()
        assertEquals("done", state.status)
    }

    @Test fun startHomeFalseSkipsInitialHomeAndBlockedOpenAddsHint() = runTest {
        val n = Shot.THUMB_W * Shot.THUMB_H
        val did = mutableListOf<String>()
        val phone = object : Phone {
            override val goesHomeOnStart = true
            var level = 0
            override suspend fun shot(): Shot {
                level += 40
                return Shot("img", 540, 960, 1080, 1920, 0, ByteArray(n) { level.toByte() }, ByteArray(0))
            }
            override suspend fun tap(s: Shot, x: Double, y: Double, what: String) { did += "tap" }
            override suspend fun swipe(s: Shot, direction: String) { did += "swipe" }
            override suspend fun back() { did += "back" }
            override suspend fun home() { did += "home" }
            override suspend fun type(text: String) { did += "type" }
            override suspend fun open(app: String): Boolean { did += "open:$app"; return false }
            override fun isInstalled(app: String) = false
            override suspend fun reset() {}
        }
        val answers = mutableListOf(
            """{"op":"OPEN","op_prob":0.9,"step":"1","step_text":"打开小红书"}""",
            """{"op":"DONE","op_prob":0.9,"step":"done"}""",
        )
        val histories = mutableListOf<String>()
        val brain = object : Brain {
            override suspend fun plan(goal: String, image: String, runId: String, ask: Ask) = "1. 打开小红书"
            override suspend fun act(goal: String, image: String, plan: String, history: String, runId: String): ActResult {
                histories += history
                return readAct(answers.removeAt(0))
            }
        }
        val state = RunLoop(brain, phone, "小红书搜索留痕", startHome = false).run()
        assertEquals("done", state.status)
        // Only the fallback home() after blocked OPEN should fire; no initial home() before step 1.
        assertEquals(listOf("open:小红书", "home"), did)
        assertFalse(histories[0].contains("blocked"))
        assertTrue(histories[1].contains("blocked by the system or not found"))
    }
}
