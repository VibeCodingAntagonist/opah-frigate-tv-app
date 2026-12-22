package app.opah.tv.ui

import app.opah.tv.data.FrigateVersionPolicy
import app.opah.tv.data.model.ConnectionProfile
import app.opah.tv.data.model.FrigateApiGeneration
import app.opah.tv.data.model.RecordingSegment
import app.opah.tv.playback.HistoryClock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal fun historyMomentLabel(seconds: Double, zone: TimeZone = TimeZone.getDefault()): String =
    SimpleDateFormat("MMM d, HH:mm:ss Z", Locale.getDefault()).apply { timeZone = zone }
        .format(Date((seconds * 1000).toLong()))

internal fun historyTimestampUrl(
    profile: ConnectionProfile,
    version: String,
    camera: String,
    timestamp: Double,
): String? {
    if (FrigateVersionPolicy().evaluate(version).apiGeneration != FrigateApiGeneration.V0_18) return null
    if (profile.withoutSignIn && profile.proxyId == null) return null
    if (camera.isBlank() || !timestamp.isFinite() || timestamp < 1) return null
    val base = profile.apiBaseUrl.toHttpUrlOrNull() ?: return null
    if (base.username.isNotEmpty() || base.password.isNotEmpty() || base.port == 5000) return null
    return base.newBuilder().query(null).fragment(null)
        .addPathSegment("review")
        .addQueryParameter("timestamp", "${camera}_${timestamp.toLong()}")
        .build().toString()
}

internal sealed interface HistoryMoment {
    data class Available(val slot: HistorySlot, val clock: HistoryClock) : HistoryMoment
    data class Gap(val selected: Double, val next: Double?) : HistoryMoment
}

internal fun resolveHistoryMoment(
    segments: List<RecordingSegment>,
    timestamp: Double,
    now: Double,
    hour: Double = hourStart(timestamp),
): HistoryMoment {
    val slot = historySlots(hour, segments, now).firstOrNull { timestamp >= it.startTime && timestamp < it.endTime }
    if (slot != null) {
        val clock = HistoryClock.create(segments, slot.startTime, slot.endTime, timestamp)
        if (clock != null) return HistoryMoment.Available(slot, clock)
    }
    return HistoryMoment.Gap(timestamp, segments.asSequence()
        .filter { it.startTime > timestamp && it.startTime < now && it.endTime - it.startTime >= 0.1 }
        .minOfOrNull { it.startTime })
}

internal data class HistoryRange(val start: Long, val end: Long) {
    val duration: Long get() = end - start

    fun hasFootage(segments: List<RecordingSegment>): Boolean =
        segments.any { it.startTime < end && it.endTime > start }

    fun adjust(isStart: Boolean, delta: Long, first: Long, last: Long): HistoryRange =
        if (isStart) copy(start = (start + delta).coerceIn(first, end - 1))
        else copy(end = (end + delta).coerceIn(start + 1, last))

    fun hasGaps(segments: List<RecordingSegment>): Boolean {
        var cursor = start.toDouble()
        for (segment in segments) {
            if (segment.endTime <= cursor) continue
            if (segment.startTime > cursor) return true
            cursor = segment.endTime
            if (cursor >= end) return false
        }
        return cursor < end
    }
}

internal data class HistoryCoverage(val hasFootage: Boolean, val hasGaps: Boolean)

/** Inspect one hour at a time so a long selection never retains an entire camera archive in memory. */
internal suspend fun inspectHistoryRange(
    range: HistoryRange,
    load: suspend (HistoryRange) -> List<RecordingSegment>,
): HistoryCoverage {
    require(range.start >= 0 && range.end > range.start)
    var until = range.end
    var footage = false
    var gaps = false
    while (until > range.start && !(footage && gaps)) {
        val page = HistoryRange(maxOf(range.start, until - 3600), until)
        val segments = load(page)
        footage = footage || page.hasFootage(segments)
        gaps = gaps || page.hasGaps(segments)
        until = page.start
    }
    return HistoryCoverage(footage, gaps)
}
