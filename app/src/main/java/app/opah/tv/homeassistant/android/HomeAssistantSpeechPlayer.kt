package app.opah.tv.homeassistant.android

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun interface HomeAssistantSpeaker {
    suspend fun read(text: String, allowed: () -> Boolean): Boolean
}

/** A single utterance, with no speech queue, network voice fallback, alarm stream or volume changes. */
internal class HomeAssistantSpeechPlayer(
    context: Context,
    private val utterance: (TextToSpeech, String, String) -> Int = { engine, text, id ->
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), id)
    },
    private val requestFocus: (AudioManager, AudioAttributes, () -> Unit) -> (() -> Unit)? = ::notificationFocus,
) : HomeAssistantSpeaker {
    private val app = context.applicationContext

    override suspend fun read(text: String, allowed: () -> Boolean): Boolean = withContext(Dispatchers.Main.immediate) {
        if (text.isBlank() || text.length > 500 || !allowed()) return@withContext false
        val initialized = CompletableDeferred<Int>()
        val finished = CompletableDeferred<Boolean>()
        val id = UUID.randomUUID().toString()
        var engine: TextToSpeech? = null
        var abandon: (() -> Unit)? = null
        try {
            val tts = TextToSpeech(app) { initialized.complete(it) }
            engine = tts
            if (withTimeoutOrNull(5_000) { initialized.await() } != TextToSpeech.SUCCESS || !allowed()) return@withContext false
            val locale = Locale.getDefault()
            val voice = tts.voices.orEmpty().filter {
                it.locale.language == locale.language && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
            }.maxWithOrNull(compareBy({ it.locale == locale }, { it.quality })) ?: return@withContext false
            if (tts.setVoice(voice) != TextToSpeech.SUCCESS || tts.voice?.name != voice.name) return@withContext false
            val attributes = AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build()
            if (tts.setAudioAttributes(attributes) != TextToSpeech.SUCCESS) return@withContext false
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) { if (utteranceId == id) finished.complete(true) }
                @Deprecated("Older engines still call this overload")
                override fun onError(utteranceId: String?) { finished.complete(false) }
                override fun onError(utteranceId: String?, errorCode: Int) { finished.complete(false) }
                override fun onStop(utteranceId: String?, interrupted: Boolean) { finished.complete(false) }
            })
            if (!allowed()) return@withContext false
            abandon = requestFocus(app.getSystemService(AudioManager::class.java), attributes) {
                finished.complete(false)
            } ?: return@withContext false
            if (!allowed() || finished.isCompleted || utterance(tts, text, id) != TextToSpeech.SUCCESS)
                return@withContext false
            withTimeoutOrNull(45_000) { finished.await() } == true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        } finally {
            runCatching { engine?.stop() }
            runCatching { abandon?.invoke() }
            runCatching { engine?.shutdown() }
        }
    }
}

@Suppress("DEPRECATION")
private fun notificationFocus(manager: AudioManager, attributes: AudioAttributes, lost: () -> Unit): (() -> Unit)? {
    val listener = AudioManager.OnAudioFocusChangeListener { change -> if (change < 0) lost() }
    val gain = AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
    if (Build.VERSION.SDK_INT >= 26) {
        val request = AudioFocusRequest.Builder(gain).setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener(listener, Handler(Looper.getMainLooper())).build()
        if (manager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return null
        return { manager.abandonAudioFocusRequest(request) }
    }
    if (manager.requestAudioFocus(listener, AudioManager.STREAM_NOTIFICATION, gain) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        return null
    return { manager.abandonAudioFocus(listener) }
}
