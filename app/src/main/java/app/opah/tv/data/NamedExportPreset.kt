package app.opah.tv.data

import kotlinx.serialization.Serializable

@Serializable
data class NamedExportPreset(
    val name: String,
    val speed: Int = 4,
    val halfSize: Boolean = false,
    val codec: ExportCodec = ExportCodec.AVC,
) {
    init {
        require(name.isNotBlank() && name == name.trim() && name.length <= 40 && name.none(Char::isISOControl))
        require(speed in SPEEDS)
    }

    val description: String get() = "$speed× • MP4 • ${codec.label} • " +
        (if (halfSize) "Half size" else "Original size") + (if (speed == 1) "" else " • Silent")
    internal val receiptBinding get() = "${name.length}:$name/$speed/${codec.name}/$halfSize"
    internal val inputArgs get() = if (speed == 1) "" else "-an"
    internal val outputArgs: String get() {
        val factor = when (speed) { 1 -> "1"; 4 -> "0.25"; 10 -> "0.1"; else -> "0.04" }
        val scale = if (halfSize) ",scale=trunc(iw/4)*2:trunc(ih/4)*2" else ""
        val encoder = when (codec) {
            ExportCodec.AVC -> "-c:v libx264 -profile:v high"
            ExportCodec.HEVC -> "-c:v libx265 -profile:v main -tag:v hvc1"
        }
        val audio = if (speed == 1) " -c:a aac" else ""
        return "-vf setpts=$factor*PTS$scale -r 30 $encoder -pix_fmt yuv420p$audio"
    }

    companion object { val SPEEDS = listOf(1, 4, 10, 25) }
}

@Serializable
enum class ExportCodec(val label: String) { AVC("H.264"), HEVC("H.265") }
