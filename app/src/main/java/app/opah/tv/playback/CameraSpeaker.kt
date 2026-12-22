package app.opah.tv.playback

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A producer's sendonly audio is the camera speaker. Consumer tracks describe other clients. */
internal fun cameraSpeakerCodecs(streamJson: String): Set<String> {
    val stream = Json.parseToJsonElement(streamJson) as? JsonObject ?: return emptySet()
    val producers = stream["producers"] as? JsonArray ?: return emptySet()
    return buildSet {
        for (producer in producers) {
            val media = (producer as? JsonObject)?.get("medias") as? JsonArray ?: continue
            for (line in media) {
                val parts = (line as? JsonPrimitive)?.content?.split(',')?.map(String::trim) ?: continue
                if (parts.size < 3 || parts[0] != "audio" || parts[1] != "sendonly") continue
                for (format in parts.drop(2)) {
                    when (format.uppercase()) {
                        "PCMA/8000" -> add("PCMA")
                        "PCMU/8000" -> add("PCMU")
                        "OPUS/48000/2", "OPUS/48000" -> add("opus")
                    }
                }
            }
        }
    }
}
