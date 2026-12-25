// `tap "删除"`: the words a plan line names, found by OCR on the screen as it is now (iOS Agent/TapText.swift).
// One place showing the words: tapped there. None or several: no OCR tap, the model's own point is used.
package ai.manina.agent.ocr

object TapText {
    sealed interface Found {
        /** Pixels of the frame the lines were read on. */
        data class At(val x: Double, val y: Double) : Found
        data object None : Found
        data class Several(val spots: List<At>) : Found
    }

    /** Below this share of the height: a tab bar, whose short labels sit under their icons. */
    const val TAB_BAR = 0.88

    /**
     * Where [target] is among [lines] on a [w] x [h] frame. A line that is exactly the words wins over lines that
     * contain them; within a longer line the spot is the words' share of the line's width.
     */
    fun find(target: String, lines: List<TextLine>, w: Int, h: Int): Found {
        val found = match(target, lines, w, h)
        // a store name with its branch, "示例餐厅(中心店)": the screen may show the name alone
        val cut = target.indexOfFirst { it in "(（[【" }
        if (found == Found.None && cut >= 2) return match(target.substring(0, cut), lines, w, h)
        return found
    }

    private fun match(target: String, lines: List<TextLine>, w: Int, h: Int): Found {
        val want = norm(target)
        if (want.isEmpty() || w <= 0 || h <= 0) return Found.None
        val keyboard = looksLikeKeyboard(lines, h)
        val exact = lines.filter { norm(it.text) == want }
        val hits = distinct(exact.ifEmpty { lines.filter { norm(it.text).contains(want) } })
        if (hits.isNotEmpty()) {
            val spots = hits.map { spot(want, it, h, start = -1, keyboard = keyboard) }
            return when (spots.size) {
                1 -> spots[0]
                else -> Found.Several(spots.take(4))
            }
        }
        // No exact/containing line: accept a line within one OCR edit (e.g. 「最薪」 for 「最新」) when it is the
        // closest match, so plan lines like tap "搜索" work with ML Kit's occasional one-character CJK misreads.
        val wantLen = want.codePointCount(0, want.length)
        if (wantLen < 2) return Found.None
        var fuzzy = lines.mapNotNull { line ->
            val t = norm(line.text)
            if (t.isEmpty()) return@mapNotNull null
            approxFind(t, want, maxEdits = 1)?.let { (edits, start) -> Triple(line, edits, start) }
        }
        if (fuzzy.isEmpty()) {
            // ColorOS/OPPO ML Kit sometimes reads a two-character control with an extra/wrong glyph (「搜索」 ->
            // 「搜投素」, distance 2). Allow a second edit only for a near-length line anchored on the first or last
            // character of the target, so unrelated lines cannot match.
            fuzzy = lines.mapNotNull { line ->
                val t = norm(line.text)
                if (t.isEmpty()) return@mapNotNull null
                val tlen = t.codePointCount(0, t.length)
                if (kotlin.math.abs(tlen - wantLen) > 1) return@mapNotNull null
                val firstSame = t.codePointAt(0) == want.codePointAt(0)
                val lastSame = t.codePointBefore(t.length) == want.codePointBefore(want.length)
                if (!firstSame && !lastSame) return@mapNotNull null
                approxFind(t, want, maxEdits = 2)?.let { (edits, start) -> Triple(line, edits, start) }
            }
        }
        if (fuzzy.isEmpty()) return Found.None
        val minEdits = fuzzy.minOf { it.second }
        val best = fuzzy.filter { it.second == minEdits }
        val spots = distinct(best.map { it.first }).map { line ->
            val start = best.first { it.first == line }.third
            spot(want, line, h, start = start, keyboard = keyboard)
        }
        return when (spots.size) {
            1 -> spots[0]
            else -> Found.Several(spots.take(4))
        }
    }

    /**
     * One line per visual spot. ML Kit on some phones reports the same control twice as overlapping boxes (Xiaomi
     * M2102J2SC: the filter chip 「未看过」 came back in 2 places at the same spot, so OCR refused to tap it).
     * Lines with genuinely different places (two separate buttons) stay apart.
     */
    private fun distinct(lines: List<TextLine>): List<TextLine> {
        val kept = mutableListOf<TextLine>()
        for (l in lines) {
            val duplicate = kept.any { k ->
                val h = maxOf(1, maxOf(l.height, k.height))
                val nearCenter = kotlin.math.abs(l.cx - k.cx) <= h * 1.5 && kotlin.math.abs(l.cy - k.cy) <= h * 0.6
                val ix = maxOf(0, minOf(l.right, k.right) - maxOf(l.left, k.left))
                val iy = maxOf(0, minOf(l.bottom, k.bottom) - maxOf(l.top, k.top))
                val inter = ix.toLong() * iy
                val smaller = minOf(
                    (l.right - l.left).toLong() * maxOf(1, l.height),
                    (k.right - k.left).toLong() * maxOf(1, k.height),
                )
                nearCenter || (smaller > 0 && inter * 2 >= smaller)
            }
            if (!duplicate) kept += l
        }
        return kept
    }

    /**
     * A soft keyboard is up (rows of single Latin letters or a qwerty row in the lower part of the frame). On
     * ColorOS + Sogou (OPPO PAAM00, run d76ae0cb) the lower-half 搜索 key is the IME action key: the bottom-tab
     * aim-up moved the tap 1.5 line heights up onto the ⌫ key, deleting one character on every tap.
     */
    private fun looksLikeKeyboard(lines: List<TextLine>, h: Int): Boolean {
        var shortLatin = 0
        for (l in lines) {
            if (l.cy <= h * 0.45 || l.cy >= h * 0.995) continue
            val t = norm(l.text)
            if (t.isEmpty()) continue
            if (t.contains("qwert") || t.contains("asdf") || t.contains("zxcv")) return true
            if (t.length <= 2 && t.all { it in 'a'..'z' || it in '0'..'9' }) shortLatin++
        }
        return shortLatin >= 4
    }

    private fun spot(want: String, line: TextLine, h: Int, start: Int, keyboard: Boolean = false): Found.At {
        val text = norm(line.text)
        val len = text.codePointCount(0, text.length)
        val wantLen = want.codePointCount(0, want.length)
        var x = line.cx
        if (start >= 0 && len > wantLen && kotlin.math.abs(len - wantLen) > 1) {
            x = line.left + (line.right - line.left) * (start + wantLen / 2.0) / len
        } else if (start < 0) {
            val at = text.indexOf(want)
            if (at >= 0 && len > wantLen) {
                val atCp = text.codePointCount(0, at)
                x = line.left + (line.right - line.left) * (atCp + wantLen / 2.0) / len
            }
        }
        var y = line.cy
        // a tab's label under its icon at the screen's foot: the tap goes on the icon (not on a keyboard key)
        if (!keyboard && y > TAB_BAR * h && len <= 4) y = maxOf(y - 1.5 * line.height, TAB_BAR * h)
        return Found.At(x, y)
    }

    /** Why there was no OCR tap, for the run's history. */
    fun miss(target: String, found: Found): String = when (found) {
        is Found.At -> ""
        Found.None -> "no \"$target\" read on this screen"
        is Found.Several -> "\"$target\" shows in ${found.spots.size} places (" +
            found.spots.joinToString(", ") { "${it.x.toInt()},${it.y.toInt()}" } + ")"
    }
}
