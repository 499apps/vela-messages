package org.velamessages.app.platform.media

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Snapshot of the currently docked/playing voice memo managed by [VelaVoicePlayerController].
 */
data class ActiveVoicePlayback(
    val trackKey: String,
    val fileName: String,
    val uri: String?,
    val senderLabel: String? = null,
    val conversationId: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 18_000L,
    val speed: Float = 1f
) {
    val progress: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * App-wide voice memo playback controller decoupled from Compose / `LazyColumn` lifecycles.
 *
 * When a user starts listening to a voice note and opens the keyboard, scrolls off-screen,
 * or navigates to another screen, playback keeps running uninterrupted and stays accessible
 * via the floating top mini-player bar.
 */
object VelaVoicePlayerController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow<ActiveVoicePlayback?>(null)
    val state: StateFlow<ActiveVoicePlayback?> = _state.asStateFlow()

    private var mediaPlayer: MediaPlayer? = null
    private var tickerJob: Job? = null

    fun togglePlayPause(
        context: Context,
        trackKey: String,
        fileName: String,
        uri: String?,
        durationMs: Long?,
        senderLabel: String? = null,
        conversationId: String? = null,
        initialSpeed: Float? = null
    ) {
        val current = _state.value
        if (current != null && current.trackKey == trackKey) {
            toggleActivePlayPause(context)
            return
        }

        stopAndReleaseInternal()
        val fallbackDuration = (durationMs ?: 18_000L).coerceAtLeast(1_000L)
        val startSpeed = normalizeSpeed(initialSpeed ?: 1f)

        val realUri = isRealLocalUri(uri)
        val preparedPlayer = if (realUri && !uri.isNullOrBlank()) {
            runCatching {
                MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    setDataSource(context.applicationContext, Uri.parse(uri))
                    prepare()
                    setOnCompletionListener {
                        tickerJob?.cancel()
                        tickerJob = null
                        _state.value = _state.value?.copy(isPlaying = false, positionMs = 0L)
                    }
                }
            }.getOrNull()
        } else {
            null
        }

        mediaPlayer = preparedPlayer
        val resolvedDuration = preparedPlayer?.let {
            runCatching { it.duration.toLong() }.getOrNull()?.takeIf { d -> d > 0L }
        } ?: fallbackDuration

        _state.value = ActiveVoicePlayback(
            trackKey = trackKey,
            fileName = fileName,
            uri = uri,
            senderLabel = senderLabel,
            conversationId = conversationId,
            isPlaying = true,
            positionMs = 0L,
            durationMs = resolvedDuration,
            speed = startSpeed
        )

        if (preparedPlayer != null) {
            runCatching {
                preparedPlayer.playbackParams = preparedPlayer.playbackParams.setSpeed(startSpeed)
                preparedPlayer.start()
            }
        }
        startTicker()
    }

    fun toggleActivePlayPause(@Suppress("UNUSED_PARAMETER") context: Context) {
        val current = _state.value ?: return
        if (current.isPlaying) {
            tickerJob?.cancel()
            tickerJob = null
            runCatching {
                if (mediaPlayer?.isPlaying == true) {
                    mediaPlayer?.pause()
                }
            }
            _state.value = current.copy(isPlaying = false)
        } else {
            val mp = mediaPlayer
            if (mp != null) {
                runCatching {
                    mp.playbackParams = mp.playbackParams.setSpeed(current.speed)
                    if (current.positionMs >= current.durationMs) {
                        mp.seekTo(0)
                    }
                    mp.start()
                }
            }
            _state.value = current.copy(
                isPlaying = true,
                positionMs = if (current.positionMs >= current.durationMs) 0L else current.positionMs
            )
            startTicker()
        }
    }

    fun seekToFraction(fraction: Float) {
        val current = _state.value ?: return
        val clamped = fraction.coerceIn(0f, 1f)
        val targetMs = (clamped * current.durationMs.toFloat()).toLong().coerceIn(0L, current.durationMs)
        val mp = mediaPlayer
        if (mp != null) {
            runCatching {
                val dur = mp.duration.coerceAtLeast(1)
                mp.seekTo((clamped * dur.toFloat()).toInt())
            }
        }
        _state.value = current.copy(positionMs = targetMs)
    }

    fun cycleSpeed(forTrackKey: String? = null): Float {
        val current = _state.value ?: return 1f
        if (forTrackKey != null && current.trackKey != forTrackKey) {
            return current.speed
        }
        val nextSpeed = nextPlaybackSpeed(current.speed)
        val mp = mediaPlayer
        if (mp != null && current.isPlaying) {
            runCatching {
                mp.playbackParams = mp.playbackParams.setSpeed(nextSpeed)
            }
        }
        _state.value = current.copy(speed = nextSpeed)
        return nextSpeed
    }

    fun stopAndDismiss() {
        stopAndReleaseInternal()
        _state.value = null
    }

    fun resetForTest() {
        stopAndDismiss()
    }

    private fun stopAndReleaseInternal() {
        tickerJob?.cancel()
        tickerJob = null
        val mp = mediaPlayer
        mediaPlayer = null
        if (mp != null) {
            runCatching {
                if (mp.isPlaying) mp.stop()
            }
            runCatching { mp.release() }
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (true) {
                val cur = _state.value ?: break
                if (!cur.isPlaying) break
                delay(TICK_INTERVAL_MS)
                val latest = _state.value ?: break
                if (!latest.isPlaying) break
                val mp = mediaPlayer
                if (mp != null) {
                    val pos = runCatching { mp.currentPosition.toLong() }.getOrNull()
                    val dur = runCatching { mp.duration.toLong() }.getOrNull()
                    if (pos != null && dur != null && dur > 0L) {
                        _state.value = latest.copy(
                            positionMs = pos.coerceIn(0L, dur),
                            durationMs = dur
                        )
                    }
                } else {
                    val stepMs = (TICK_INTERVAL_MS * latest.speed).toLong().coerceAtLeast(1L)
                    val nextPos = latest.positionMs + stepMs
                    if (nextPos >= latest.durationMs) {
                        _state.value = latest.copy(isPlaying = false, positionMs = 0L)
                        break
                    } else {
                        _state.value = latest.copy(positionMs = nextPos)
                    }
                }
            }
        }
    }

    private fun isRealLocalUri(uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        return uriString.startsWith("content://") || uriString.startsWith("file://")
    }

    private fun normalizeSpeed(speed: Float): Float = when {
        speed >= 1.75f -> 2f
        speed >= 1.25f -> 1.5f
        else -> 1f
    }

    internal fun nextPlaybackSpeed(current: Float): Float = when {
        current < 1.25f -> 1.5f
        current < 1.75f -> 2f
        else -> 1f
    }

    private const val TICK_INTERVAL_MS = 80L
}
