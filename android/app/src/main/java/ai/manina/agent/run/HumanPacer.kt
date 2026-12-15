package ai.manina.agent.run

import ai.manina.agent.preset.PaceProfile

/**
 * Generates randomized human-like inter-step delays according to [profile].
 * Adds extra dwell time after opening an app (cold start) and typing text (review before send).
 */
class HumanPacer(
    val profile: PaceProfile,
    private val random: () -> Double = Math::random,
) {
    fun delayAfter(action: String?): Long {
        val r = random().coerceIn(0.0, 1.0)
        val span = (profile.maxSettleMs - profile.minSettleMs).coerceAtLeast(0L)
        val base = profile.minSettleMs + (span * r).toLong()
        val extra = when (action?.lowercase()) {
            "open" -> profile.afterOpenExtraMs
            "type" -> profile.afterTypeExtraMs
            else -> 0L
        }
        return base + extra
    }
}
