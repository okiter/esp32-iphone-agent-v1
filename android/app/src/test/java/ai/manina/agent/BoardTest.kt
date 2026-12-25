package ai.manina.agent

import ai.manina.agent.board.Coords
import ai.manina.agent.board.CursorFinder
import ai.manina.agent.board.HidCommands
import ai.manina.agent.board.MouseCalibration
import ai.manina.agent.board.MousePointer
import ai.manina.agent.board.PointerModes
import ai.manina.agent.board.looksLikeBoard
import android.view.InputDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardTest {
    @Test fun absMapping() {
        assertEquals(0 to 0, Coords.toAbs(0.0, 0.0, 1080, 1920))
        assertEquals(32767 to 32767, Coords.toAbs(1079.0, 1919.0, 1080, 1920))
        assertEquals(16384 to 16384, Coords.toAbs(539.5, 959.5, 1080, 1920))
        assertEquals(32767 to 0, Coords.toAbs(5000.0, -3.0, 1080, 1920)) // clamped
    }

    @Test fun rotation() {
        // Rotated 90°: the screen's top-left is the natural bottom-left.
        assertEquals(1.0 to 0.0, Coords.natural(0.0, 0.0, 1))
        assertEquals(0.0 to 1.0, Coords.natural(0.0, 0.0, 3))
        assertEquals(1.0 to 1.0, Coords.natural(0.0, 0.0, 2))
        assertEquals(0.25 to 0.75, Coords.natural(0.25, 0.75, 0))
    }

    @Test fun gentleSwipePathIsShorter() {
        val up = Coords.swipePath("up")!!
        val gentle = Coords.swipePath("up", gentle = true)!!
        assertEquals(0.26, gentle[1] - gentle[3], 1e-9)
        assertTrue(up[1] - up[3] > gentle[1] - gentle[3])
        assertTrue(gentle.all { it in 0.0..1.0 })
        val down = Coords.swipePath("down", gentle = true)!!
        assertEquals(gentle[1], down[3], 1e-9)
        assertNull(Coords.swipePath("sideways", gentle = true))
    }

    @Test fun commands() {
        assertEquals(listOf("abs 10 20", "click"), HidCommands.tap(10, 20))
        assertEquals(listOf("abs 1 2", "press", "abs 3 4 400", "release"), HidCommands.swipe(1, 2, 3, 4))
        assertEquals(listOf("abs 1 2", "press", "abs 3 4 64", "release"), HidCommands.swipe(1, 2, 3, 4, HidCommands.GENTLE_SWIPE_STEP))
        assertEquals("move 5 -6", HidCommands.move(5, -6))
        // gentle mouse swipe glides ~900 ms (112 reports of 8 ms) whatever the calibration; pace stays 1..40
        assertEquals(5, HidCommands.gentleMovePace(0, -500))
        assertEquals(5, HidCommands.gentleMovePace(300, -400)) // hypot length 500
        assertEquals(1, HidCommands.gentleMovePace(0, -50))
        assertEquals(40, HidCommands.gentleMovePace(0, 100000))
        assertEquals(listOf("key esc"), HidCommands.BACK)
        assertEquals(listOf("key cmd+enter"), HidCommands.HOME)
        assertEquals("key ctrl+a", HidCommands.SELECT_ALL)
        assertEquals("key ctrl+v", HidCommands.PASTE)
        assertEquals(7, HidCommands.typedCount("err typed 7 of 16: budget"))
        assertNull(HidCommands.typedCount("err unknown command"))
        assertTrue(HidCommands.isTypable("Hello, world!~"))
        assertFalse(HidCommands.isTypable("你好"))
        assertFalse(HidCommands.isTypable(""))
    }

    @Test fun mouseCalibration() {
        // Mi Note: ~1.9 px per unit with a small offset.
        val c = MouseCalibration.from(196f to 194f, 576f to 574f)
        assertEquals(1.9, c.pxPerUnitX, 1e-9)
        assertEquals(6.0, c.offsetX, 1e-9)
        assertEquals(4.0, c.offsetY, 1e-9)
        assertEquals(100, c.unitsX(196.0))
        assertEquals(0, c.unitsX(0.0))
        assertTrue(c.plausible())
        assertEquals(c, MouseCalibration.decode(MouseCalibration.encode(c)))
        assertNull(MouseCalibration.decode("1,2"))
        assertFalse(MouseCalibration.from(0f to 0f, 0f to 0f).plausible())
    }

    @Test fun cursorFinderReadsColorOsAntialiasedArrow() {
        // OPPO ColorOS arrow: white background, a mid-gray anti-aliased left edge (~95 luma), then the black fill
        // widening to the right below the tip. The old 190/70 thresholds found nothing here.
        val tipX = 120
        val tipY = 60
        val tips = CursorFinder.candidates(200, 200, 1f) { x, y ->
            when {
                y < tipY -> 240
                x == tipX - 1 -> 95
                x >= tipX && x <= tipX + (y - tipY) + 4 -> 0
                else -> 240
            }
        }
        assertTrue(tips.toString(), tips.any { kotlin.math.abs(it.x - (tipX - 1)) <= 2 && kotlin.math.abs(it.y - tipY) <= 2 })
    }

    @Test fun cursorFinderReadsArrowAndHandOnRedButton() {
        // XHS's red 完成(1) button is ~111 luma: with EDGE_DARK 115 its surface counted as dark and the arrow was
        // rejected, so taps there fell back to the blind open loop.
        val tipX = 120
        val tipY = 60
        val arrow = CursorFinder.candidates(200, 200, 1f) { x, y ->
            when {
                y < tipY -> 111
                x == tipX - 2 -> 255
                x >= tipX && x <= tipX + (y - tipY) + 4 -> 0
                else -> 111
            }
        }
        assertTrue(arrow.toString(), arrow.any { kotlin.math.abs(it.x - (tipX - 1)) <= 2 && kotlin.math.abs(it.y - tipY) <= 2 })
        val hand = CursorFinder.candidates(200, 200, 1f) { x, y ->
            when {
                y in 60..75 && (x in 120..123 || x in 128..131) -> 0
                y in 60..75 && x in 124..127 -> 240
                else -> 111
            }
        }
        assertTrue(hand.toString(), hand.any { it.x == 125 && it.y == 60 })
    }

    @Test fun cursorFinderReadsColorOsHandPointer() {
        // OPPO ColorOS shows a pointing-hand (link) cursor over clickable UI: thin dark outline around a bright
        // finger interior -> dark / bright / dark across the index finger, fingertip center is the hotspot.
        val tips = CursorFinder.candidates(200, 200, 1f) { x, y ->
            when {
                y in 60..75 && (x in 120..123 || x in 128..131) -> 0
                else -> 240
            }
        }
        assertTrue(tips.toString(), tips.any { it.x == 125 && it.y == 60 })
    }

    @Test fun mousePointerRejectsFarArrowFalsePositives() {
        // OPPO ColorOS: a refreshed home feed produced an arrow-like graphic at (15, 809) while the calibrated target
        // was (994, 160); the real pointer was not tracked. Corrections must be ignored unless close to the target.
        assertFalse(MousePointer.plausible(CursorFinder.Tip(15, 809), 994.0, 160.0, 1f))
        assertTrue(MousePointer.plausible(CursorFinder.Tip(985, 172), 994.0, 160.0, 1f))
        assertFalse(MousePointer.plausible(CursorFinder.Tip(700, 160), 994.0, 160.0, 1f))
    }

    @Test fun pointerModes() {
        assertEquals("abs", PointerModes.choose(listOf(InputDevice.SOURCE_MOUSE, InputDevice.SOURCE_TOUCHSCREEN)))
        assertEquals("abs", PointerModes.choose(listOf(InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_KEYBOARD)))
        assertEquals("mouse", PointerModes.choose(listOf(InputDevice.SOURCE_MOUSE, InputDevice.SOURCE_TOUCHPAD)))
        assertEquals("abs", PointerModes.choose(emptyList()))
        assertTrue(PointerModes.matchesBoard("Manina06 21DD Mouse", "Manina06 21DD"))
        assertFalse(PointerModes.matchesBoard("Logitech K380", "Manina06 21DD"))
        assertTrue(PointerModes.matchesBoard("ESP32 Agent 21DD", "Manina06 21DD")) // name back to the default
        assertTrue(PointerModes.matchesBoard("Manina06 21DD", "ESP32 Agent 21DD"))
        assertFalse(PointerModes.matchesBoard("ESP32 Agent 3A4F", "Manina06 21DD"))
        assertFalse(PointerModes.matchesBoard("Speaker 21DD", "Manina06 21DD"))
        assertTrue(looksLikeBoard("ESP32 Agent 1A2B"))
        assertTrue(looksLikeBoard("Manina06 21DD"))
        assertFalse(looksLikeBoard("HC-06"))
    }
}
