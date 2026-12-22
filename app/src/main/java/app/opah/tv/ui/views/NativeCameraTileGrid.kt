package app.opah.tv.ui.views

import android.content.Context
import android.view.View
import android.view.ViewGroup
import app.opah.tv.data.model.CameraTileRect
import app.opah.tv.data.model.LAYOUT_GRID_SIZE

/** Measures the same normalized geometry for the layout editor and the actual live players. */
internal class NativeCameraTileGrid(context: Context) : ViewGroup(context) {
    private val cameraIds = mutableListOf<String>()
    var tiles = emptyMap<String, CameraTileRect>()
        set(value) {
            field = value
            requestLayout()
        }

    fun addCamera(name: String, view: View) {
        cameraIds += name
        addView(view)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        cameraIds.forEachIndexed { index, camera ->
            val tile = tiles.getValue(camera)
            val w = edge(tile.x + tile.width, width) - edge(tile.x, width)
            val h = edge(tile.y + tile.height, height) - edge(tile.y, height)
            getChildAt(index).measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        cameraIds.forEachIndexed { index, camera ->
            val tile = tiles.getValue(camera)
            val child = getChildAt(index)
            val x = edge(tile.x, width)
            val y = edge(tile.y, height)
            child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
        }
    }

    private fun edge(position: Int, pixels: Int) = position * pixels / LAYOUT_GRID_SIZE
}
