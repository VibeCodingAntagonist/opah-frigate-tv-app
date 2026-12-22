package app.opah.tv.data

import app.opah.tv.data.model.RecordingExport
import app.opah.tv.data.network.AuthenticationExpiredException
import java.io.File
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** The viewer confirmed these recordings before choosing a destination. */
internal data class IncidentArchive(
    val id: String,
    val account: String,
    val name: String,
    val clips: List<RecordingExport>,
)

internal fun archiveFileName(name: String): String =
    name.map { if (it.isLetterOrDigit() || it in " _-") it else '_' }.joinToString("")
        .trim().take(96).ifBlank { "Recording" }

internal suspend fun copyRecording(
    client: OkHttpClient,
    url: String,
    destination: OutputStream,
    maxBytes: Long = Long.MAX_VALUE,
    allowed: () -> Boolean,
): Unit = coroutineScope {
    check(allowed()) { "Clip access changed" }
    val call = client.newCall(Request.Builder().url(url).get().build())
    val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { call.cancel() }
    }
    try {
        withContext(Dispatchers.IO) {
            call.execute().use { response ->
                if (response.code == 401) throw AuthenticationExpiredException()
                check(response.isSuccessful) { "Frigate could not send this recording" }
                val expected = response.body.contentLength()
                check(expected <= maxBytes) { "This clip is too large to share from the TV" }
                val source = response.body.source()
                check(source.request(12) && source.peek().readByteString(8).substring(4, 8).utf8() == "ftyp") {
                    "Frigate did not return a recording"
                }
                val buffer = ByteArray(64 * 1024)
                var written = 0L
                while (true) {
                    ensureActive()
                    val count = source.read(buffer)
                    if (count < 0) break
                    check(allowed()) { "Clip access changed" }
                    check(count <= maxBytes - written) { "This clip is too large to share from the TV" }
                    destination.write(buffer, 0, count)
                    written += count
                }
                check(expected < 0 || expected == written) { "The recording was interrupted" }
            }
        }
    } finally {
        cancellation.cancel()
    }
}

internal suspend fun shareRecordingFile(
    cacheDir: File,
    download: suspend (OutputStream) -> Unit,
    allowed: suspend () -> Boolean,
    openChooser: (File) -> Boolean,
) {
    var file: File? = null
    var shared = false
    try {
        check(allowed()) { "Clip access changed" }
        withContext(Dispatchers.IO) {
            val directory = File(cacheDir, "shared-clips").canonicalFile
            check(directory.parentFile == cacheDir.canonicalFile && (directory.isDirectory || directory.mkdirs()))
            // A recipient can still hold its old URI. Never replace the file behind it.
            val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            directory.listFiles()?.filter { it.name.startsWith("opah-") && it.isFile && it.lastModified() < cutoff }
                ?.forEach { it.delete() }
            val target = File.createTempFile("opah-share-", ".mp4", directory)
            file = target
            target.outputStream().use { download(it) }
        }
        check(allowed()) { "Clip access changed" }
        shared = openChooser(checkNotNull(file))
        check(shared) { "Could not open the share menu" }
    } finally {
        if (!shared) file?.delete()
    }
}

internal suspend fun writeIncidentArchive(
    clips: List<RecordingExport>,
    destination: OutputStream,
    writeClip: suspend (RecordingExport, OutputStream) -> Unit,
    recheck: suspend () -> Unit,
) {
    require(clips.isNotEmpty() && clips.distinctBy(RecordingExport::id).size == clips.size)
    val archive = object : ZipOutputStream(destination.buffered()) {
        var verified = false
        override fun finish() {
            if (verified) super.finish()
        }
    }
    archive.use { zip ->
        zip.setLevel(Deflater.NO_COMPRESSION)
        for ((index, clip) in clips.withIndex()) {
            val entry = ZipEntry((index + 1).toString() + " - " + archiveFileName(clip.name) + ".mp4")
            zip.putNextEntry(entry)
            writeClip(clip, zip)
            zip.closeEntry()
        }
        recheck()
        zip.verified = true
    }
}
