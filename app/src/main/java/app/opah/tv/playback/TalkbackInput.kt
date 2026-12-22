package app.opah.tv.playback

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import java.nio.ByteBuffer

/** PCM input for a single held press. The buffer is mono 48 kHz, signed PCM16. */
internal interface TalkbackInput {
    fun start()
    fun read(buffer: ByteBuffer): Int
    fun close()
}

internal data class TalkbackRoute(val id: Int, val permissionNeeded: Boolean, val open: () -> TalkbackInput)

internal fun tvTalkbackRoute(context: Context): TalkbackRoute? {
    val device = talkbackInputDevice(context) ?: return null
    val needed = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
    return TalkbackRoute(device.id, needed) { TvMicrophone(context, device) }
}

internal fun talkbackInputDevice(context: Context): AudioDeviceInfo? {
    val audio = context.getSystemService(AudioManager::class.java)
    if (audio.isMicrophoneMute) return null
    val inputs = audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
    val external = buildSet {
        add(AudioDeviceInfo.TYPE_USB_DEVICE)
        add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
        if (android.os.Build.VERSION.SDK_INT >= 26) add(AudioDeviceInfo.TYPE_USB_HEADSET)
        if (android.os.Build.VERSION.SDK_INT >= 31) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
    }
    return inputs.firstOrNull { it.isSource && it.type in external }
        ?: inputs.firstOrNull { it.isSource && it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE) }
}

internal class TvMicrophone(private val context: Context, private val device: AudioDeviceInfo) : TalkbackInput {
    private var recorder: AudioRecord? = null

    @Synchronized override fun start() {
        check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        val format = AudioFormat.Builder().setSampleRate(48_000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
        val minBuffer = AudioRecord.getMinBufferSize(48_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minBuffer > 0)
        val record = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setAudioFormat(format).setBufferSizeInBytes(maxOf(minBuffer, 3840)).build()
        recorder = record
        check(record.state == AudioRecord.STATE_INITIALIZED && record.setPreferredDevice(device))
        record.startRecording()
        check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
    }

    @Synchronized override fun read(buffer: ByteBuffer): Int {
        val record = recorder ?: return 0
        if (record.routedDevice?.id != device.id) return -1
        return record.read(buffer, buffer.capacity(), AudioRecord.READ_NON_BLOCKING)
    }

    @Synchronized override fun close() {
        val record = recorder ?: return
        recorder = null
        try {
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
        } finally {
            record.release()
        }
    }
}
