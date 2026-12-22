// On-device text recognition: the words on a frame with their boxes, like iOS Agent/UITreeOCR.swift (Apple Vision).
// RunLoop reads plan lines such as tap "删除" / wait "成功" / each / collect with it (OcrSteps.kt).
package ai.manina.agent.ocr

import ai.manina.agent.capture.Shot

/** One line of text, its box in the pixels of the Shot it was read on (upload size, the /act coordinates). */
data class TextLine(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val cx: Double get() = (left + right) / 2.0
    val cy: Double get() = (top + bottom) / 2.0
    val height: Int get() = bottom - top
}

interface Ocr {
    /** The lines on [s] (or on the full-size frame it was made from), boxes in [s]'s pixels. Empty when none. */
    suspend fun read(s: Shot): List<TextLine>
}

/** Text normalised for matching (iOS TapText.norm): full-width folded, lower case, letters and digits only. */
fun norm(s: String): String {
    val folded = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC).lowercase()
    val out = StringBuilder()
    var i = 0
    while (i < folded.length) {
        val cp = folded.codePointAt(i)
        if (Character.isLetterOrDigit(cp)) out.appendCodePoint(cp)
        i += Character.charCount(cp)
    }
    return out.toString()
}

/** Full-width folded, lower case, no spaces: "￥ 75.4" and "¥75.4" are the same (iOS Each.fold). Keeps signs. */
fun fold(s: String): String =
    java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC).lowercase().filterNot { it.isWhitespace() }

/**
 * Best approximate occurrence of [want] in [text] (edit distance up to [maxEdits], the matched stretch within one
 * character of [want]'s length); returns `edits to startIndex` in code points, or null when nothing is that close.
 * On-device ML Kit occasionally misreads CJK UI fonts by one character (OPPO PAAM00: 「搜索」 -> 「搜投素」,
 * 「推荐」 -> 「堆荐」); exact/contains matches still win, this is only the fallback.
 */
fun approxFind(text: String, want: String, maxEdits: Int = 1): Pair<Int, Int>? {
    if (want.isEmpty() || text.isEmpty() || maxEdits < 0) return null
    val a = text.codePoints().toArray()
    val b = want.codePoints().toArray()
    if (a.size <= b.size + maxEdits) {
        val d = editDistance(a, 0, a.size, b)
        return if (d <= maxEdits) d to 0 else null
    }
    var bestEdit = maxEdits + 1
    var bestStart = -1
    val lo = maxOf(1, b.size - maxEdits)
    val hi = minOf(a.size, b.size + maxEdits)
    for (len in lo..hi) {
        for (start in 0..a.size - len) {
            val d = editDistance(a, start, len, b)
            if (d < bestEdit) {
                bestEdit = d
                bestStart = start
                if (bestEdit == 0) return 0 to start
            }
        }
    }
    return if (bestStart >= 0) bestEdit to bestStart else null
}

/**
 * How many times [want] appears in [text] (normalized letters/digits only), tolerating one or two OCR misreads per
 * copy. Used on preset runs to detect a pasted comment that the IME inserted twice (ColorOS + Sogou on OPPO PAAM00:
 * one `Ctrl+V` sometimes doubles the text, 2026-12-21).
 */
fun countApprox(text: String, want: String, maxEdits: Int = 2): Int {
    val w = norm(want)
    val wLen = w.codePointCount(0, w.length)
    if (wLen < 4) return 0
    val budget = maxOf(1, minOf(maxEdits, wLen / 6))
    var rest = norm(text)
    var count = 0
    while (rest.isNotEmpty()) {
        val m = approxFind(rest, w, budget) ?: break
        count++
        val skip = m.second + maxOf(1, wLen - 1)
        if (skip >= rest.codePointCount(0, rest.length)) break
        rest = rest.substring(rest.offsetByCodePoints(0, skip))
    }
    return count
}

private fun editDistance(a: IntArray, start: Int, len: Int, b: IntArray): Int {
    var prev = IntArray(b.size + 1) { it }
    for (i in 1..len) {
        val cur = IntArray(b.size + 1)
        cur[0] = i
        for (j in 1..b.size) {
            val cost = if (a[start + i - 1] == b[j - 1]) 0 else 1
            cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
        }
        prev = cur
    }
    return prev[b.size]
}
