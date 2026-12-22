package app.opah.tv.playback

import app.opah.tv.data.model.RecordingSegment
import kotlin.math.roundToLong

/** Frigate VOD concatenates the available clips. Wall time skips ahead at each gap. */
class HistoryClock private constructor(
    val segments: List<RecordingSegment>,
    val initialPositionMillis: Long,
) {
    val mediaStart: Double get() = segments.first().startTime
    val mediaEnd: Double get() = segments.last().endTime

    fun timestamp(positionMillis: Long): Double {
        var remaining = positionMillis.coerceAtLeast(0L)
        for (segment in segments) {
            if (remaining < segment.lengthMillis) {
                return (segment.startTime + remaining / 1000.0).coerceAtMost(segment.endTime)
            }
            remaining -= segment.lengthMillis
        }
        return mediaEnd
    }

    companion object {
        fun create(
            recordings: List<RecordingSegment>,
            start: Double,
            end: Double,
            selected: Double,
        ): HistoryClock? {
            if (selected < start || selected >= end) return null
            // Request the whole first segment. A mid-segment VOD start may snap to a keyframe.
            val clips = recordings.filter { it.endTime > start && it.startTime < end }
                .sortedBy { it.startTime }
                .map { it.copy(endTime = minOf(it.endTime, end)) }
                .filter { it.lengthMillis >= 100 }
            var elapsed = 0L
            for (clip in clips) {
                if (selected >= clip.startTime && selected < clip.endTime) {
                    val offset = ((selected - clip.startTime) * 1000).roundToLong()
                    return HistoryClock(clips, elapsed + offset.coerceAtMost(clip.lengthMillis - 1))
                }
                elapsed += clip.lengthMillis
            }
            return null
        }

        private val RecordingSegment.lengthMillis: Long
            get() = ((endTime - startTime) * 1000).roundToLong()
    }
}
