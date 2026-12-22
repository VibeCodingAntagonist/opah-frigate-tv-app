package app.opah.tv.playback.media3

import app.opah.tv.playback.compatibility.CompatibilityIdentityKey
import app.opah.tv.playback.compatibility.PlaybackCompatibilityIdentity

/** Remembers short-lived recovery across camera opens within this process. */
internal class SingleLiveFallbackHistory {
    private data class Observation(
        val source: CompatibilityIdentityKey,
        val observedAt: Long,
        val cooldownUntil: Long?,
    )

    private val observations = LinkedHashMap<PlaybackCompatibilityIdentity, Observation>()

    @Synchronized
    fun source(identity: PlaybackCompatibilityIdentity, now: Long): CompatibilityIdentityKey? {
        val observation = observations[identity] ?: return null
        val expiry = observation.cooldownUntil ?: return null
        if (now < expiry) return observation.source
        observations.remove(identity)
        return null
    }

    @Synchronized
    fun record(identity: PlaybackCompatibilityIdentity, source: CompatibilityIdentityKey, now: Long) {
        val previous = observations.remove(identity)
        val repeated = previous?.source == source && now - previous.observedAt in 0 until REPEAT_MILLIS
        observations[identity] = Observation(source, now, if (repeated) now + COOLDOWN_MILLIS else null)
        if (observations.size > MAX_CAMERAS) observations.remove(observations.keys.first())
    }

    @Synchronized
    fun clear(identity: PlaybackCompatibilityIdentity) {
        observations.remove(identity)
    }

    @Synchronized
    fun clear() {
        observations.clear()
    }

    private companion object {
        const val REPEAT_MILLIS = 300_000L
        const val COOLDOWN_MILLIS = 60_000L
        const val MAX_CAMERAS = 32
    }
}
