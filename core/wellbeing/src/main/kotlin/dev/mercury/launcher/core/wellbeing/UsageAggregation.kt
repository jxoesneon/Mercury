package dev.mercury.launcher.core.wellbeing

/**
 * Pure per-day usage aggregation for the wellbeing surfaces. Entries are
 * (epochDay, minutesUsedThatDay) pairs in no particular order; duplicate days
 * are summed. The "week" window is the trailing seven days ending on
 * [todayEpochDay], inclusive. Negative minute samples are defensive input
 * corruption and are clamped to zero rather than propagated.
 */
object UsageAggregation {

    private const val WEEK_WINDOW_DAYS = 7L

    /**
     * Returns (todayMinutes, weekMinutes) for the given raw per-day samples.
     */
    fun aggregateUsage(entries: List<Pair<Long, Int>>, todayEpochDay: Long): Pair<Int, Int> {
        var todayMinutes = 0
        var weekMinutes = 0
        val weekStart = todayEpochDay - (WEEK_WINDOW_DAYS - 1)
        for ((epochDay, minutes) in entries) {
            val clamped = minutes.coerceAtLeast(0)
            if (epochDay == todayEpochDay) {
                todayMinutes += clamped
            }
            if (epochDay in weekStart..todayEpochDay) {
                weekMinutes += clamped
            }
        }
        return todayMinutes to weekMinutes
    }
}
