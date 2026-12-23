// How the board points on this phone. The board exposes a pen digitizer (absolute, `abs X Y`) and a relative mouse
// (`move DX DY`, `home`). Linux 4.x+ kernels take the pen as a direct touch device: taps land where we say. Old
// kernels (Android 6's 3.10) take it as a touchpad, and only the mouse works: home to the top-left corner, then move
// by a calibrated number of units per pixel.
package ai.manina.agent.board

import android.content.Context
import android.hardware.input.InputManager
import android.util.Log
import android.view.InputDevice
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Points in device pixels of the screen as it is now ([w] x [h] the real display size). */
interface PointerMode {
    val name: String
    suspend fun tap(x: Double, y: Double, w: Int, h: Int, rotation: Int)
    suspend fun swipe(x1: Double, y1: Double, x2: Double, y2: Double, w: Int, h: Int, rotation: Int)
}

/** The pen: absolute X/Y in 0..32767. */
class AbsPointer(
    private val board: BoardLink,
    private val swipeStep: Int = HidCommands.SWIPE_STEP,
    /** Pause before lifting at the end of a gentle swipe, so the list gets no fling velocity. */
    private val swipeHoldMs: Long = 0L,
) : PointerMode {
    override val name = "abs"

    override suspend fun tap(x: Double, y: Double, w: Int, h: Int, rotation: Int) {
        val (ax, ay) = Coords.toAbs(x, y, w, h, rotation)
        HidCommands.tap(ax, ay).forEach { board.ok(it) }
    }

    override suspend fun swipe(x1: Double, y1: Double, x2: Double, y2: Double, w: Int, h: Int, rotation: Int) {
        val (ax1, ay1) = Coords.toAbs(x1, y1, w, h, rotation)
        val (ax2, ay2) = Coords.toAbs(x2, y2, w, h, rotation)
        try {
            val commands = HidCommands.swipe(ax1, ay1, ax2, ay2, swipeStep)
            commands.dropLast(1).forEach { board.ok(it) }
            if (swipeHoldMs > 0) delay(swipeHoldMs)
            board.ok(commands.last())
        } catch (e: Exception) {
            board.send(HidCommands.RELEASE) // never leave the pen down
            throw e
        }
    }
}

/**
 * Where the mouse pointer lands after `home` + `move U U`: pixel = offset + U * pxPerUnit on each axis (linear,
 * measured on the Mi Note at ~1.9 px/unit with a small offset). Two calibration clicks give both numbers.
 */
data class MouseCalibration(val pxPerUnitX: Double, val pxPerUnitY: Double, val offsetX: Double, val offsetY: Double) {
    fun unitsX(px: Double) = ((px - offsetX) / pxPerUnitX).roundToInt().coerceAtLeast(0)
    fun unitsY(px: Double) = ((px - offsetY) / pxPerUnitY).roundToInt().coerceAtLeast(0)

    fun plausible() = pxPerUnitX in 0.05..100.0 && pxPerUnitY in 0.05..100.0

    companion object {
        /** The two calibration moves from the corner, in mouse units. */
        val UNITS = listOf(100, 300)

        /** From the screen pixels where the clicks after `move 100 100` and `move 300 300` landed. */
        fun from(p1: Pair<Float, Float>, p2: Pair<Float, Float>): MouseCalibration {
            val span = (UNITS[1] - UNITS[0]).toDouble()
            val sx = (p2.first - p1.first) / span
            val sy = (p2.second - p1.second) / span
            return MouseCalibration(sx, sy, p1.first - UNITS[0] * sx, p1.second - UNITS[0] * sy)
        }

        fun encode(c: MouseCalibration) = "${c.pxPerUnitX},${c.pxPerUnitY},${c.offsetX},${c.offsetY}"
        fun decode(s: String?): MouseCalibration? {
            val v = s?.split(',')?.mapNotNull { part -> part.toDoubleOrNull() } ?: return null
            return if (v.size == 4) MouseCalibration(v[0], v[1], v[2], v[3]) else null
        }
    }
}

/** The mouse: `home` (top-left corner), then one paced `move` to the target (the firmware takes ~1000 units fine). */
class MousePointer(
    private val board: BoardLink,
    private val cal: MouseCalibration,
    /** A fresh full-size frame (ScreenCapture.freshFrame); null: open loop only. */
    private val frame: (suspend () -> android.graphics.Bitmap?)? = null,
    /** The arrow's scale on this screen: densityDpi / 480. */
    private val arrowScale: Float = 1f,
    /** Slow paced drag + pause before lifting: a list scroll that does not fling past pages. */
    private val gentleSwipe: Boolean = false,
) : PointerMode {
    override val name = "mouse"

    override suspend fun tap(x: Double, y: Double, w: Int, h: Int, rotation: Int) {
        try {
            // A failed arrow track resets to the open-loop target; try the closed-loop approach once more before
            // trusting that blind position (a blind click on OPPO's album grid opened a thumbnail preview instead of
            // the bottom-right 完成 button, 2026-12-21).
            var tracked = false
            repeat(2) { if (!tracked) tracked = goTo(x, y, w, h) }
            board.ok(HidCommands.CLICK)
        } finally {
            park()
        }
    }

    override suspend fun swipe(x1: Double, y1: Double, x2: Double, y2: Double, w: Int, h: Int, rotation: Int) {
        try {
            var tracked = false
            repeat(2) { if (!tracked) tracked = goTo(x1, y1, w, h) }
            val dx = ((x2 - x1) / cal.pxPerUnitX).roundToInt()
            val dy = ((y2 - y1) / cal.pxPerUnitY).roundToInt()
            board.ok(HidCommands.PRESS)
            board.ok(
                if (gentleSwipe) HidCommands.move(dx, dy, HidCommands.gentleMovePace(dx, dy))
                else HidCommands.move(dx, dy),
            )
            if (gentleSwipe) delay(HidCommands.GENTLE_SWIPE_HOLD_MS)
            board.ok(HidCommands.RELEASE)
        } catch (e: Exception) {
            runCatching { board.send(HidCommands.RELEASE) }
            throw e
        } finally {
            park()
        }
    }

    /**
     * Parks the system mouse arrow in the top-left corner (the top 4% status bar is ignored by screenshot diffing)
     * after every action. ColorOS/OPPO (and other phones in mouse-pointer mode) keep drawing the arrow at the last
     * click; left there it covers button text (e.g. 「搜索」) and makes on-device OCR / vision miss the control.
     */
    private suspend fun park() {
        runCatching { board.ok(HidCommands.HOME_CORNER) }
    }

    /**
     * Corner, then the calibrated move, then up to [FIXES] slow corrections towards the target, measured on the
     * screen (CursorFinder). The corner frame is the "before": anything arrow-like already there isn't the pointer.
     */
    /** True when the pointer was tracked onto the target; false when it fell back to the blind calibrated position. */
    private suspend fun goTo(x: Double, y: Double, w: Int, h: Int): Boolean {
        // Stop short of the target at an interior approach point first. The open-loop distance varies with BLE report
        // bunching/Android acceleration (OPPO PAAM00, 2026-12-21: a 426-unit move for x=994 landed at 975 once and
        // past the right edge another time, where the pointer is clipped and invisible), so heading straight to a
        // target near an edge can strand the cursor off-screen. Detecting it at the interior point and correcting the
        // rest with closed-loop moves keeps every measurement inside the screen.
        val wx = x + (w / 2.0 - x) * APPROACH
        val wy = y + (h / 2.0 - y) * APPROACH
        board.ok(HidCommands.HOME_CORNER)
        val grab = frame
        val before = grab?.invoke()?.let { CursorFinder.candidates(it, arrowScale) }
        moveOpenLoop(wx, wy)
        if (grab == null || before == null) return true
        var guessX = cal.offsetX + cal.unitsX(wx) * cal.pxPerUnitX
        var guessY = cal.offsetY + cal.unitsY(wy) * cal.pxPerUnitY
        // Slow moves get less acceleration than the calibration's: learn their pixels per unit from each fix.
        var gainX = cal.pxPerUnitX
        var gainY = cal.pxPerUnitY
        var last: CursorFinder.Tip? = null
        var lastUx = 0
        var lastUy = 0
        var nudged = false
        repeat(FIXES) {
            var found = awaitTip(grab, before, guessX, guessY, attempts = if (last == null) 3 else 2)
            if (found == null && last == null && !nudged) {
                // The arrow on dark content (a calculator's digits) isn't found: a small move and one more look, not a
                // click where it stands (it typed into the display and scrambled the sum, Android 13).
                nudged = true
                board.ok(HidCommands.move(NUDGE, NUDGE, FIX_PACE))
                guessX += NUDGE * cal.pxPerUnitX; guessY += NUDGE * cal.pxPerUnitY
                found = awaitTip(grab, before, guessX, guessY, attempts = 3)
            }
            if (found == null) {
                // The last tracked tip was already within reach and its correction was just sent: the cursor may
                // simply be invisible now (e.g. over a coloured button). Better to click near the target than to
                // reset to the open loop whose error there can open the wrong control (OPPO album grid, 2026-12-21).
                if (last != null && Math.abs(x - last.x) <= NEAR_PX * arrowScale && Math.abs(y - last.y) <= NEAR_PX * arrowScale) {
                    Log.i("NewMediaAgent", "mouse: arrow hidden near ${x.roundToInt()},${y.roundToInt()}; using last tracked tip ${last.x},${last.y}")
                    return true
                }
                Log.i("NewMediaAgent", "mouse: arrow not found near ${x.roundToInt()},${y.roundToInt()}; resetting open loop")
                resetOpenLoop(x, y)
                return false
            }
            var tip: CursorFinder.Tip = found
            last?.let { p ->
                val owedMove = Math.abs(lastUx) >= 4 || Math.abs(lastUy) >= 4
                var dx = tip.x - p.x
                var dy = tip.y - p.y
                if (Math.abs(dx) <= 2 && Math.abs(dy) <= 2 && owedMove) {
                    // The frame may still show the pointer before the last correction arrived (ColorOS/BLE can lag):
                    // look again briefly before deciding tracking is stale.
                    delay(180)
                    awaitTip(grab, before, guessX, guessY, attempts = 2)?.let {
                        tip = it
                        dx = tip.x - p.x
                        dy = tip.y - p.y
                    }
                }
                // A frame that still did not show the arrow moving after a correction (stale capture, or a static
                // graphic mistaken for the pointer) must not send the next corrections: go back to the calibrated target.
                if (Math.abs(dx) <= 2 && Math.abs(dy) <= 2 && owedMove) {
                    Log.i("NewMediaAgent", "mouse: arrow did not follow move; resetting open loop")
                    resetOpenLoop(x, y)
                    return false
                }
                // A candidate that moved the opposite way from our move (a false positive on another glyph, or a
                // different pointer graphic) would poison the learned gain and send a wild correction (-152 units on
                // OPPO's filter panel): treat it as untracked and fall back instead.
                val wrongX = Math.abs(lastUx) >= 4 && Math.abs(dx) > 3 && (dx > 0) != (lastUx > 0)
                val wrongY = Math.abs(lastUy) >= 4 && Math.abs(dy) > 3 && (dy > 0) != (lastUy > 0)
                if (wrongX || wrongY) {
                    Log.i("NewMediaAgent", "mouse: arrow moved opposite to command; resetting open loop")
                    resetOpenLoop(x, y)
                    return false
                }
                if (Math.abs(lastUx) >= 4) gainX = (dx / lastUx.toDouble()).coerceIn(0.2 * cal.pxPerUnitX, 3 * cal.pxPerUnitX)
                if (Math.abs(lastUy) >= 4) gainY = (dy / lastUy.toDouble()).coerceIn(0.2 * cal.pxPerUnitY, 3 * cal.pxPerUnitY)
            }
            val ex = x - tip.x
            val ey = y - tip.y
            Log.i("NewMediaAgent", "mouse: aim ${x.roundToInt()},${y.roundToInt()} arrow ${tip.x},${tip.y}")
            if (Math.abs(ex) <= CLOSE_PX * arrowScale && Math.abs(ey) <= CLOSE_PX * arrowScale) return true
            val ux = (ex / gainX).roundToInt()
            val uy = (ey / gainY).roundToInt()
            if (ux == 0 && uy == 0) return true
            board.ok(HidCommands.move(ux, uy, FIX_PACE))
            last = tip; lastUx = ux; lastUy = uy
            guessX = x
            guessY = y
        }
        return false
    }

    /**
     * Looks for the arrow across up to [attempts] frames (each grab waits for a new frame or ~0.4 s). On ColorOS the
     * cursor is sometimes missing from the first frames after a BLE move; giving up after one frame left the mouse
     * path on its inaccurate open loop.
     */
    private suspend fun awaitTip(
        grab: suspend () -> android.graphics.Bitmap?,
        before: List<CursorFinder.Tip>,
        guessX: Double,
        guessY: Double,
        attempts: Int,
    ): CursorFinder.Tip? {
        repeat(attempts) {
            val f = grab() ?: return null
            val tip = CursorFinder.moved(before, CursorFinder.candidates(f, arrowScale), guessX, guessY, arrowScale)
                ?.takeIf { plausible(it, guessX, guessY, arrowScale) }
            if (tip != null) return tip
            delay(120)
        }
        return null
    }

    /** Calibrated open-loop moves from the home corner to the target in chunks the board does not fall short on. */
    private suspend fun moveOpenLoop(x: Double, y: Double) {
        // In moves no longer than the calibration's: one long move fell short (Redmi Note 11: ~1,000 units down
        // stopped near y 1040 whatever the target), so bottom-row taps started from the wrong half of the screen.
        var restX = cal.unitsX(x)
        var restY = cal.unitsY(y)
        while (restX > 0 || restY > 0) {
            val mx = minOf(restX, MouseCalibration.UNITS.last())
            val my = minOf(restY, MouseCalibration.UNITS.last())
            board.ok(HidCommands.move(mx, my))
            restX -= mx; restY -= my
        }
    }

    /** Rewinds to the corner and repeats the calibrated moves to the target, discarding any bad correction path. */
    private suspend fun resetOpenLoop(x: Double, y: Double) {
        board.ok(HidCommands.HOME_CORNER)
        moveOpenLoop(x, y)
    }

    companion object {
        const val FIXES = 4
        const val CLOSE_PX = 8.0
        const val FIX_PACE = 2
        /** Units of the one small move made when the arrow isn't found. */
        const val NUDGE = 20
        /**
         * How far a searched arrow may be from the calibrated open-loop position and still be taken as the pointer.
         * ColorOS/OPPO home feeds that refresh between frames produce arrow-like graphics hundreds of pixels away
         * (e.g. (15, 809) against a (994, 160) target); trusting one sent four wild corrections and a tap on the
         * status bar, which opened the notification shade.
         */
        const val MAX_TRACK_PX = 240.0
        /** Fraction of the way from the target back towards the screen centre for the first, decidable approach point. */
        const val APPROACH = 0.4
        /** A tracked tip this close to the target (after sending its correction) is trusted even if the arrow hides. */
        const val NEAR_PX = 80.0

        internal fun plausible(tip: CursorFinder.Tip, guessX: Double, guessY: Double, arrowScale: Float): Boolean =
            Math.abs(tip.x - guessX) <= MAX_TRACK_PX * arrowScale && Math.abs(tip.y - guessY) <= MAX_TRACK_PX * arrowScale
    }
}

object PointerModes {
    /** Android has the board connected as an input device (its pointer and keyboard) right now. */
    fun present(context: Context, boardName: String?): Boolean {
        val im = context.getSystemService(Context.INPUT_SERVICE) as InputManager
        return im.inputDeviceIds.toList().mapNotNull { im.getInputDevice(it) }.any { matchesBoard(it.name, boardName) }
    }

    /**
     * Which path works on this phone: the board's input device with a touchscreen or stylus source is the pen as a
     * direct device (abs); only a mouse source means the mouse path. Unknown (not connected yet): abs.
     */
    fun detect(context: Context, boardName: String?): String {
        val im = context.getSystemService(Context.INPUT_SERVICE) as InputManager
        val sources = im.inputDeviceIds.toList().mapNotNull { im.getInputDevice(it) }
            .filter { matchesBoard(it.name, boardName) }.map { it.sources }
        return choose(sources)
    }

    fun choose(sources: List<Int>): String = when {
        sources.any { it.has(InputDevice.SOURCE_TOUCHSCREEN) || it.has(InputDevice.SOURCE_STYLUS) } -> "abs"
        sources.any { it.has(InputDevice.SOURCE_MOUSE) } -> "mouse"
        else -> "abs"
    }

    /** The HID device's name starts with the board's Bluetooth name ("Manina06 21DD", "ESP32 Agent 1A2B"). */
    fun matchesBoard(deviceName: String?, boardName: String?): Boolean {
        if (deviceName.isNullOrBlank() || boardName.isNullOrBlank()) return false
        if (deviceName.startsWith(boardName) || boardName.startsWith(deviceName)) return true
        // Renamed in Bluetooth settings, or the name went back to the default after re-pairing: the default name keeps
        // the board's tag ("ESP32 Agent 21DD" for "Manina06 21DD"). Before, the board was then taken for a touch screen.
        val a = TAG.find(deviceName)?.groupValues?.get(1)?.uppercase()
        val b = TAG.find(boardName)?.groupValues?.get(1)?.uppercase()
        return a != null && a == b && (deviceName.startsWith(DEFAULT_NAME) || boardName.startsWith(DEFAULT_NAME))
    }

    private const val DEFAULT_NAME = "ESP32 Agent "
    private val TAG = Regex("""\b([0-9A-Fa-f]{4})\b(?:\s+(?:Mouse|Keyboard|Touch))?\s*$""")

    private fun Int.has(source: Int) = (this and source) == source
}
