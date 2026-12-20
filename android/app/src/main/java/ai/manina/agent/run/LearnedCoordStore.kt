package ai.manina.agent.run

import ai.manina.agent.data.KeyValues
import org.json.JSONObject
import kotlin.math.abs

/**
 * Device-local, resolution-scoped learned coordinate store for deterministic UI shortcuts.
 *
 * Coordinates are stored in normalized `0..1000` screenshot space per `(deviceKey, width x height, intentKey, slot)`.
 * A slot becomes trusted only after [MIN_TRUSTED_RUNS] full successful runs (`status == "done"`) where its verified
 * coordinates cluster within ±[CLUSTER_TOLERANCE]. If a trusted shortcut later fails [MAX_CONSECUTIVE_FAILS] times in
 * a row (e.g. app update, IME height change), it is automatically demoted back to vision-model localization.
 */
class LearnedCoordStore(
    private val kv: KeyValues,
    private val deviceKey: String = "default",
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class LearnedPoint(
        val x: Int,
        val y: Int,
        val trustedRuns: Int,
        val consecutiveFails: Int,
        val updatedAt: Long,
    ) {
        val isTrusted: Boolean
            get() = trustedRuns >= MIN_TRUSTED_RUNS && consecutiveFails < MAX_CONSECUTIVE_FAILS
    }

    object Slots {
        const val FILTER_TOGGLE = "list.filter_toggle"
        const val FILTER_COLLAPSE = "filter.collapse"
        const val ALBUM_ICON = "comment.album_icon"
        const val ALBUM_DONE = "comment.album_done"
        const val SEND_TEXT = "comment.send_text"
        const val SEND_ATTACHED = "comment.send_attached"
        const val DETAIL_BACK = "detail.back"

        fun filterChip(dim: String, label: String): String = "filter.chip.$dim.$label"
        fun albumCheckbox(pos: Int): String = "comment.album_pos_$pos"
    }

    fun scopeKey(intentKey: String, width: Int, height: Int): String =
        "learned_coords_v1_${sanitize(deviceKey)}_${width}x${height}_${sanitize(intentKey.ifBlank { "default" })}"

    @Synchronized
    fun trusted(scopeKey: String, slot: String): ListVisitTracker.Spot? =
        loadAll(scopeKey)[slot]?.takeIf { it.isTrusted }?.let { ListVisitTracker.Spot(it.x, it.y) }

    @Synchronized
    fun entry(scopeKey: String, slot: String): LearnedPoint? = loadAll(scopeKey)[slot]

    /** Commits all locally verified slot observations from a completed (`done`) run. */
    @Synchronized
    fun commitRun(scopeKey: String, observations: Map<String, List<ListVisitTracker.Spot>>) {
        if (observations.isEmpty()) return
        val map = loadAll(scopeKey).toMutableMap()
        var changed = false
        val now = clock()
        for ((slot, spots) in observations) {
            if (spots.isEmpty()) continue
            val n = spots.size
            val mx = (spots.sumOf { it.x } + n / 2) / n
            val my = (spots.sumOf { it.y } + n / 2) / n
            val consistent = spots.all { abs(it.x - mx) <= MAX_RUN_SPREAD && abs(it.y - my) <= MAX_RUN_SPREAD }
            if (!consistent) continue

            val old = map[slot]
            val next = if (
                old != null &&
                old.trustedRuns > 0 &&
                abs(mx - old.x) <= CLUSTER_TOLERANCE &&
                abs(my - old.y) <= CLUSTER_TOLERANCE
            ) {
                val runs = (old.trustedRuns + 1).coerceAtMost(MAX_RUNS_CAP)
                val total = old.trustedRuns + 1
                val avgX = (old.x * old.trustedRuns + mx + total / 2) / total
                val avgY = (old.y * old.trustedRuns + my + total / 2) / total
                LearnedPoint(avgX, avgY, runs, consecutiveFails = 0, updatedAt = now)
            } else {
                LearnedPoint(mx, my, trustedRuns = 1, consecutiveFails = 0, updatedAt = now)
            }
            map[slot] = next
            changed = true
        }
        if (changed) saveAll(scopeKey, map)
    }

    /** Clears transient consecutive failure streak once a trusted scripted tap advances state. */
    @Synchronized
    fun recordScriptSuccess(scopeKey: String, slot: String) {
        val map = loadAll(scopeKey).toMutableMap()
        val old = map[slot] ?: return
        if (old.consecutiveFails == 0) return
        map[slot] = old.copy(consecutiveFails = 0, updatedAt = clock())
        saveAll(scopeKey, map)
    }

    /**
     * Records a scripted tap failure for [slot]. Once [MAX_CONSECUTIVE_FAILS] failures accumulate,
     * the slot is demoted (`trustedRuns = 0`) and returns `true` so callers switch back to vision localization.
     */
    @Synchronized
    fun recordScriptFailure(scopeKey: String, slot: String): Boolean {
        val map = loadAll(scopeKey).toMutableMap()
        val old = map[slot] ?: return true
        val fails = old.consecutiveFails + 1
        val next = if (fails >= MAX_CONSECUTIVE_FAILS) {
            old.copy(trustedRuns = 0, consecutiveFails = fails, updatedAt = clock())
        } else {
            old.copy(consecutiveFails = fails, updatedAt = clock())
        }
        map[slot] = next
        saveAll(scopeKey, map)
        return !next.isTrusted
    }

    @Synchronized
    fun clear(scopeKey: String) {
        kv.putString(scopeKey, null)
    }

    private fun loadAll(scopeKey: String): Map<String, LearnedPoint> {
        val raw = kv.string(scopeKey) ?: return emptyMap()
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        val out = linkedMapOf<String, LearnedPoint>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val slot = keys.next()
            val obj = root.optJSONObject(slot) ?: continue
            if (!obj.has("x") || !obj.has("y")) continue
            out[slot] = LearnedPoint(
                x = obj.optInt("x"),
                y = obj.optInt("y"),
                trustedRuns = obj.optInt("trusted_runs", 0),
                consecutiveFails = obj.optInt("consecutive_fails", 0),
                updatedAt = obj.optLong("updated_at", 0L),
            )
        }
        return out
    }

    private fun saveAll(scopeKey: String, map: Map<String, LearnedPoint>) {
        val root = JSONObject()
        for ((slot, p) in map) {
            root.put(
                slot,
                JSONObject()
                    .put("x", p.x)
                    .put("y", p.y)
                    .put("trusted_runs", p.trustedRuns)
                    .put("consecutive_fails", p.consecutiveFails)
                    .put("updated_at", p.updatedAt),
            )
        }
        kv.putString(scopeKey, root.toString())
    }

    private fun sanitize(raw: String): String =
        raw.trim().replace(Regex("""[/\s:|\\]+"""), "_").trim('_').ifEmpty { "default" }

    companion object {
        const val MIN_TRUSTED_RUNS = 3
        const val MAX_CONSECUTIVE_FAILS = 2
        const val CLUSTER_TOLERANCE = 40
        const val MAX_RUN_SPREAD = 40
        private const val MAX_RUNS_CAP = 99
    }
}
