package app.opah.tv.ui

import java.util.Calendar
import java.util.TimeZone

data class MotionScanOptions(
    val start: Long? = null,
    val end: Long? = null,
    val threshold: Int = 30,
    val minAreaTenths: Int = 50,
    val parallel: Boolean = false,
) {
    init {
        require(start == null && end == null || start != null && end != null && start < end)
        require(threshold in 1..255 && minAreaTenths in 1..1000)
    }
}

/** Resolve local wall time to zero, one or two epoch seconds across clock changes. */
internal fun motionWallTimes(year: Int, month: Int, day: Int, hour: Int, minute: Int, zone: TimeZone): List<Long> {
    val wall = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        isLenient = false
        set(year, month, day, hour, minute)
    }.timeInMillis
    val dayMillis = 86_400_000L
    return listOf(wall - dayMillis, wall, wall + dayMillis).map(zone::getOffset).distinct()
        .map { wall - it }.filter { it + zone.getOffset(it) == wall }.map { it / 1000 }.sorted()
}
