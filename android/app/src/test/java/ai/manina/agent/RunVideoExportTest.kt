package ai.manina.agent

import ai.manina.agent.service.RunVideoExport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RunVideoExportTest {

    @Test
    fun presentationTimesFollowRealFrameTimesAndHoldTheLastFrame() {
        val p = RunVideoExport.ptsMicros(listOf(100.0, 100.5, 108.0))
        assertEquals(listOf(0L, 500_000L, 8_000_000L, 8_500_000L), p.toList())
    }

    @Test
    fun presentationTimesStayStrictlyIncreasingForRepeatedTimes() {
        val p = RunVideoExport.ptsMicros(listOf(10.0, 10.0, 11.0))
        assertEquals(0L, p[0])
        assertTrue(p[1] > p[0])
        assertTrue(p[2] > p[1])
        assertEquals(1_000_000L, p[2])
        assertEquals(p[2] + 500_000L, p[3])
    }

    @Test
    fun emptyTimesGiveNoPresentationTimes() {
        assertEquals(0, RunVideoExport.ptsMicros(emptyList()).size)
    }

    @Test
    fun oddSidesRoundDownToEven() {
        assertEquals(442, RunVideoExport.even(443))
        assertEquals(454, RunVideoExport.even(454))
        assertEquals(960, RunVideoExport.even(960))
    }
}
