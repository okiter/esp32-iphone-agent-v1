// Finds Android's mouse arrow in a screen frame. The mouse path over Bluetooth can't be trusted open loop: Android
// accelerates the pointer by speed and BLE delivers reports in bunches, so the same `move` landed 2.2 to 2.7 px per
// unit apart on the Mi Note (2026-11-30). The arrow is a black fill beside a bright area: a long vertical edge with
// the fill widening below the tip. Static things that look like it are ruled out by comparing with a frame taken
// before the move. ColorOS (OPPO PAAM00, Android 10) draws the arrow without a crisp white outline: its left edge is
// a mid-gray anti-aliased column (~90-100 luma) on white, so thresholds of 190/70 missed it completely and every mouse
// tap fell back to the poorly calibrated open loop (2026-12-21).
package ai.manina.agent.board

import android.graphics.Bitmap

object CursorFinder {
    data class Tip(val x: Int, val y: Int)

    /** Every arrow-like tip in [frame]; [s] scales the 1080p/xxhdpi arrow (densityDpi / 480). */
    fun candidates(frame: Bitmap, s: Float): List<Tip> {
        val w = frame.width
        val h = frame.height
        val px = IntArray(w * h).also { frame.getPixels(it, 0, w, 0, 0, w, h) }
        for (i in px.indices) px[i] = luma(px[i]) // in place: one pass, no per-pixel calls in the scan
        return scan(w, h, s, px)
    }

    /** Tests: a screen given as a function. */
    fun candidates(w: Int, h: Int, s: Float, luma: (Int, Int) -> Int): List<Tip> =
        scan(w, h, s, IntArray(w * h) { luma(it % w, it / w) })

    // A plain array, row by row with a run per column: a boxed (Int, Int) -> Int per pixel took 3 to 7 s a frame
    // on a 2014 phone.
    private fun scan(w: Int, h: Int, s: Float, l: IntArray): List<Tip> {
        val off = maxOf(1, Math.round(2 * s))
        val need = maxOf(4, Math.round(18 * s))
        val out = mutableListOf<Tip>()
        fun dark(x: Int, y: Int) = x in 0 until w && y in 0 until h && l[y * w + x] < EDGE_DARK
        val run = IntArray(w)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w - off) {
                if (l[row + x] > EDGE_LIGHT && l[row + x + off] < EDGE_DARK) {
                    if (++run[x] == need) {
                        val tx = x + 1
                        val ty = y - need + 1
                        val widens = intArrayOf(10, 16, 22, 28).all { k -> dark(tx + Math.round(0.4f * k * s), ty + Math.round(k * s)) }
                        if (widens && !dark(tx - off, ty + Math.round(10 * s))) out += Tip(tx, ty)
                    }
                } else run[x] = 0
            }
        }
        // ColorOS also swaps the arrow for the pointing-hand (link) cursor over clickable UI: a thin dark outline
        // around a bright finger interior, i.e. dark -> bright -> dark across the raised index finger. The fingertip
        // center is the hotspot.
        val g1 = maxOf(1, Math.round(5 * s))
        val g2 = maxOf(2, Math.round(9 * s))
        val fingerNeed = maxOf(4, Math.round(14 * s))
        val fingerRun = IntArray(w)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w - g2) {
                if (l[row + x] < EDGE_DARK && l[row + x + g1] > EDGE_LIGHT && l[row + x + g2] < EDGE_DARK) {
                    if (++fingerRun[x] == fingerNeed) out += Tip(x + g1, y - fingerNeed + 1)
                } else fingerRun[x] = 0
            }
        }
        return out
    }

    fun moved(before: List<Tip>, after: List<Tip>, nearX: Double, nearY: Double, s: Float): Tip? {
        val same = 4 * maxOf(1f, s)
        return after.filter { a -> before.none { b -> Math.abs(a.x - b.x) <= same && Math.abs(a.y - b.y) <= same } }
            .minByOrNull { (it.x - nearX) * (it.x - nearX) + (it.y - nearY) * (it.y - nearY) }
    }

    private const val EDGE_LIGHT = 175
    /**
     * Below XHS's red button (~111 luma: 完成(1)): at 115 the red surface itself counted as "dark", so the check
     * "nothing dark left of the arrow tip" (`!dark(tx - off, ...)`) rejected the cursor on the 完成(1) button and every
     * aim there fell back to the blind open loop (OPPO PAAM00, 2026-12-21). The arrow fill and hand outline are near
     * black, so 100 still reads them.
     */
    private const val EDGE_DARK = 100

    private fun luma(c: Int) = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
}
