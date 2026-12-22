package app.opah.tv.homeassistant.android

import android.app.Activity
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.ui.PlayerView
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** A memory-only source keeps the decoder away from the authenticated client and any other URL. */
@androidx.annotation.OptIn(UnstableApi::class)
internal suspend fun Activity.playHomeAssistantClip(data: ByteArray, allowed: () -> Boolean): Boolean {
    if (!withContext(Dispatchers.IO) { supportedClip(data) } || isFinishing || !allowed()) return false
    val video = PlayerView(this).apply {
        useController = false
        isFocusable = true
        tag = "ha:clip"
        setKeepContentOnPlayerReset(false)
        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
    }
    val player = ExoPlayer.Builder(applicationContext).build()
    val check = Handler(Looper.getMainLooper())
    try {
        player.volume = 0f
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        video.player = player
        video.setOnKeyListener { _, key, event ->
            when (key) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && allowed()) {
                        player.playWhenReady = when (key) {
                            KeyEvent.KEYCODE_MEDIA_PLAY -> true
                            KeyEvent.KEYCODE_MEDIA_PAUSE -> false
                            else -> !player.playWhenReady
                        }
                    }
                    true
                }
                else -> false
            }
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            addView(video)
        })
        video.requestFocus()
        val source = ProgressiveMediaSource.Factory({ ByteArrayDataSource(data) }, ExtractorsFactory { arrayOf(Mp4Extractor()) })
            .createMediaSource(MediaItem.fromUri("memory:///clip.mp4".toUri()))
        return suspendCancellableCoroutine { result ->
            fun done(success: Boolean) {
                if (result.isActive) result.resume(success)
            }
            var firstFrame = false
            val deadline = SystemClock.elapsedRealtime() + 8_000L
            player.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    if (!allowed()) { done(false); return }
                    firstFrame = true
                    video.tag = "ha:playing"
                }
                override fun onPlayerError(error: PlaybackException) = done(false)
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) done(firstFrame)
                }
            })
            check.post(object : Runnable {
                override fun run() {
                    if (!result.isActive) return
                    if (isFinishing || !allowed() || !firstFrame && SystemClock.elapsedRealtime() >= deadline) done(false)
                    else check.postDelayed(this, 250)
                }
            })
            player.setMediaSource(source)
            player.prepare()
            player.play()
        }
    } finally {
        check.removeCallbacksAndMessages(null)
        video.visibility = View.GONE
        video.player = null
        player.release()
    }
}

/** Limit decoder work before allocating a player. Only a single short HD AVC track is supported. */
private fun supportedClip(data: ByteArray): Boolean {
    if (data.size < 12 || String(data, 4, 4, Charsets.US_ASCII) != "ftyp") return false
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(object : MediaDataSource() {
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (position < 0 || position >= data.size) return -1
                val count = minOf(size, data.size - position.toInt())
                data.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
                return count
            }
            override fun getSize() = data.size.toLong()
            override fun close() = Unit
        })
        if (extractor.trackCount !in 1..4) return false
        val format = (0 until extractor.trackCount).map(extractor::getTrackFormat)
            .singleOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: return false
        val width = format.getInteger(MediaFormat.KEY_WIDTH)
        val height = format.getInteger(MediaFormat.KEY_HEIGHT)
        format.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_VIDEO_AVC &&
            maxOf(width, height) in 1..1920 && minOf(width, height) in 1..1080 &&
            format.getLong(MediaFormat.KEY_DURATION) in 1..60_000_000L &&
            (!format.containsKey(MediaFormat.KEY_FRAME_RATE) || format.getInteger(MediaFormat.KEY_FRAME_RATE) in 1..60)
    } catch (_: Exception) { false } finally { extractor.release() }
}
