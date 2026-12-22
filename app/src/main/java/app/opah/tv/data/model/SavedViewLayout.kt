package app.opah.tv.data.model

import kotlinx.serialization.Serializable

internal const val LAYOUT_GRID_SIZE = 6

@Serializable
data class CameraTileRect(val x: Int, val y: Int, val width: Int, val height: Int) {
    internal fun fitsGrid() = x in 0 until LAYOUT_GRID_SIZE && y in 0 until LAYOUT_GRID_SIZE &&
        width in 1..(LAYOUT_GRID_SIZE - x) && height in 1..(LAYOUT_GRID_SIZE - y)

    internal fun overlaps(other: CameraTileRect) =
        x < other.x + other.width && other.x < x + width && y < other.y + other.height && other.y < y + height
}

internal fun validSavedLayout(cameras: List<String>, tiles: Map<String, CameraTileRect>): Boolean {
    if (cameras.size !in 2..4 || tiles.keys != cameras.toSet() || tiles.size != cameras.size) return false
    val rects = tiles.values.toList()
    return rects.withIndex().all { (index, rect) ->
        rect.fitsGrid() && rects.drop(index + 1).none(rect::overlaps)
    }
}

internal fun initialSavedLayout(cameras: List<String>, featured: Boolean = false): Map<String, CameraTileRect> {
    if (cameras.size !in 2..4) return emptyMap()
    val size = LAYOUT_GRID_SIZE
    val rects = when {
        featured -> {
            val smallHeight = size / (cameras.size - 1)
            listOf(CameraTileRect(0, 0, 4, size)) + (0 until cameras.lastIndex).map { index ->
                CameraTileRect(4, index * smallHeight, 2, smallHeight)
            }
        }
        cameras.size < 4 -> cameras.indices.map { index ->
            val width = size / cameras.size
            CameraTileRect(index * width, 0, width, size)
        }
        else -> cameras.indices.map { index -> CameraTileRect((index % 2) * 3, (index / 2) * 3, 3, 3) }
    }
    return cameras.zip(rects).toMap()
}

internal fun adjustSavedTile(
    tiles: Map<String, CameraTileRect>,
    camera: String,
    dx: Int,
    dy: Int,
    resize: Boolean,
): Map<String, CameraTileRect> {
    val current = tiles[camera] ?: return tiles
    val next = if (resize) current.copy(width = current.width + dx, height = current.height + dy)
        else current.copy(x = current.x + dx, y = current.y + dy)
    if (!next.fitsGrid()) return tiles
    val collisions = tiles.filter { (key, rect) -> key != camera && rect.overlaps(next) }
    if (collisions.isEmpty()) return tiles + (camera to next)
    if (resize || collisions.size != 1) return tiles
    val neighbour = collisions.entries.single()
    return tiles + mapOf(camera to neighbour.value, neighbour.key to current)
}
