package app.opah.tv.ui.views

import androidx.core.graphics.withClip
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.media3.common.util.UnstableApi
import app.opah.tv.data.HistoryTracking
import app.opah.tv.data.TrackingBox
import app.opah.tv.playback.HistoryClock
import app.opah.tv.data.matchesPicture

@UnstableApi
// Constructed with an active player and recording clock, exclusively from code.
@android.annotation.SuppressLint("ViewConstructor")
internal class NativeHistoryTracking(
    context: Context,
    private val playerView: PlayerView,
    private val clock: HistoryClock,
    val data: HistoryTracking,
) : View(context) {
    var offsetMillis = data.config?.offsetMillis ?: 0
        set(value) { field = value; invalidate() }
    val recordingMoments get() = data.momentsInRange(clock.mediaStart, clock.mediaEnd, offsetMillis)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = resources.displayMetrics.density * 2 }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = resources.displayMetrics.scaledDensity * 14 }
    private val rect = RectF()
    private val origin = IntArray(2)
    private val video = IntArray(2)

    init { tag = "history:tracking-layer"; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) {
        val active = playerView.player ?: return
        if (active.isPlaying) postInvalidateDelayed(80)
        val surface = playerView.videoSurfaceView ?: return
        val config = data.config ?: return
        val size = active.videoSize
        if (!surface.isShown || active.playbackState != Player.STATE_READY || surface.width <= 0 || surface.height <= 0 ||
            !config.matchesPicture(size.width, size.height, size.pixelWidthHeightRatio)) return
        val time = clock.timestamp(active.currentPosition)
        val segment = clock.segments.firstOrNull { time >= it.startTime && time < it.endTime } ?: return
        val visible = data.visible(time, offsetMillis, segment)
        if (visible.isEmpty()) return
        getLocationInWindow(origin)
        surface.getLocationInWindow(video)
        val left = (video[0] - origin[0]).toFloat()
        val top = (video[1] - origin[1]).toFloat()
        val sx = surface.width.toFloat()
        val sy = surface.height.toFloat()
        fun outline(box: TrackingBox, text: String?, color: Int) {
            rect.set(left + box.x * sx, top + box.y * sy, left + (box.x + box.width) * sx, top + (box.y + box.height) * sy)
            stroke.color = color
            canvas.drawRect(rect, stroke)
            if (text != null) {
                val baseline = (rect.top - stroke.strokeWidth).coerceAtLeast(top + label.textSize)
                label.color = android.graphics.Color.BLACK
                label.style = Paint.Style.STROKE
                label.strokeWidth = stroke.strokeWidth
                canvas.drawText(text, rect.left, baseline, label)
                label.color = color
                label.style = Paint.Style.FILL
                canvas.drawText(text, rect.left, baseline, label)
            }
        }
        canvas.withClip(left, top, left + sx, top + sy) {
            for (item in visible) {
                item.box?.let { outline(it, item.label, 0xff6ff3dc.toInt()) }
                item.attributeBox?.let { outline(it, item.attribute, 0xffffdc86.toInt()) }
            }
        }
    }
}
