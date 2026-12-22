package app.opah.tv.playback

import app.opah.tv.data.ManagedRenditions
import app.opah.tv.data.model.LiveStreamOption
import app.opah.tv.data.model.StreamMetadata
import app.opah.tv.data.model.VideoCodec

internal fun compatibleTvStreams(camera: String, selected: String?, streams: List<LiveStreamOption>): List<LiveStreamOption> {
    fun pixels(metadata: StreamMetadata?): Long? {
        val width = metadata?.width?.takeIf { it > 0 } ?: return null
        val height = metadata.height?.takeIf { it > 0 } ?: return null
        return width.toLong() * height
    }
    val currentPixels = pixels(streams.firstOrNull { it.streamName == selected }?.metadata)
    return streams.distinctBy { it.streamName }.filter { option ->
        val n = pixels(option.metadata)
        option.streamName != selected && option.metadata?.available != false && (
            option.metadata?.videoCodec == VideoCodec.AVC ||
            currentPixels != null && n != null && n < currentPixels ||
            option.streamName == ManagedRenditions.alias(camera) && option.label == ManagedRenditions.LABEL)
    }
}
