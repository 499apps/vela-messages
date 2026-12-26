package org.velamessages.app.platform.media

import android.content.Context
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import org.velamessages.app.data.Attachment
import java.io.File

/**
 * Lightweight AAC/M4A voice note recorder saving clips into `cacheDir/vela_voice`.
 * Safe against repeated [stop] / [cancel] calls and handles API 31+ MediaRecorder construction.
 */
class VoiceRecorder(private val context: Context) {

    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var startedAtElapsedMs: Long = 0L
    private var recording: Boolean = false

    @Synchronized
    fun isRecording(): Boolean = recording

    @Synchronized
    fun elapsedMs(): Long =
        if (recording && startedAtElapsedMs > 0L) {
            (SystemClock.elapsedRealtime() - startedAtElapsedMs).coerceAtLeast(0L)
        } else {
            0L
        }

    /**
     * Returns normalized microphone amplitude in `0f..1f`.
     */
    @Synchronized
    fun currentAmplitude(): Float {
        if (!recording) return 0f
        val r = recorder ?: return 0f
        return runCatching {
            (r.maxAmplitude.toFloat() / 32767f).coerceIn(0f, 1f)
        }.getOrDefault(0f)
    }

    /**
     * Starts recording a mono 48 kbps AAC/M4A voice clip. Returns `true` on success.
     */
    @Synchronized
    fun start(): Boolean {
        if (recording) return true
        val dir = File(context.cacheDir, "vela_voice").apply { mkdirs() }
        val target = File(dir, "voice_${System.currentTimeMillis()}.m4a")
        val instance = createMediaRecorder()
        return try {
            instance.setAudioSource(MediaRecorder.AudioSource.MIC)
            instance.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            instance.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            instance.setAudioEncodingBitRate(48_000)
            instance.setAudioSamplingRate(44_100)
            instance.setAudioChannels(1)
            instance.setOutputFile(target.absolutePath)
            instance.prepare()
            instance.start()
            recorder = instance
            outputFile = target
            startedAtElapsedMs = SystemClock.elapsedRealtime()
            recording = true
            true
        } catch (_: Throwable) {
            runCatching { instance.release() }
            runCatching { target.delete() }
            recorder = null
            outputFile = null
            startedAtElapsedMs = 0L
            recording = false
            false
        }
    }

    /**
     * Stops the active recording and returns an [Attachment] pointing to the saved M4A file,
     * or `null` if recording failed or produced an empty file.
     */
    @Synchronized
    fun stop(): Attachment? {
        val active = recorder
        val file = outputFile
        val duration = elapsedMs()
        recorder = null
        outputFile = null
        startedAtElapsedMs = 0L
        recording = false

        if (active == null || file == null) {
            runCatching { file?.delete() }
            return null
        }

        val stoppedCleanly = runCatching {
            active.stop()
            true
        }.getOrDefault(false)
        runCatching { active.release() }

        if (!stoppedCleanly || !file.exists() || file.length() <= 0L) {
            runCatching { file.delete() }
            return null
        }

        return Attachment(
            messageId = "",
            mimeType = "audio/mp4",
            fileName = file.name,
            localUri = Uri.fromFile(file).toString(),
            byteSize = file.length(),
            durationMs = duration.coerceAtLeast(1L)
        )
    }

    /**
     * Cancels the active recording and deletes any partial clip file.
     */
    @Synchronized
    fun cancel() {
        val active = recorder
        val file = outputFile
        recorder = null
        outputFile = null
        startedAtElapsedMs = 0L
        recording = false

        if (active != null) {
            runCatching { active.stop() }
            runCatching { active.release() }
        }
        runCatching { file?.delete() }
    }

    private fun createMediaRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
}
