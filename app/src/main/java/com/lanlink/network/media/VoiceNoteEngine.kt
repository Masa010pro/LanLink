package com.lanlink.network.media

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import com.lanlink.data.storage.LanFileStorage
import com.lanlink.domain.model.MessageType
import com.lanlink.domain.model.TransferProgress
import com.lanlink.domain.model.VoiceNoteMetadata
import com.lanlink.network.transfer.FileTransferEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

data class VoiceRecordingState(
    val isRecording: Boolean = false,
    val elapsedMs: Long = 0L,
    val liveWaveform: List<Float> = emptyList(),
    val error: String? = null
)

data class VoicePlaybackState(
    val playingMessageId: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
) {
    val progressFraction: Float
        get() = if (durationMs <= 0L) 0f else (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
}

data class RecordedVoiceNote(
    val file: File,
    val metadata: VoiceNoteMetadata
)

/**
 * Local Voice Note Recorder & Playback Engine.
 * - Records high-clarity AAC-LC (M4A) locally without any network call.
 * - Samples live microphone amplitude every 50ms and downsamples into a smooth 32-bar
 *   normalized waveform array for LanLink's chat bubble visualizer.
 * - Transmits completed voice notes via [FileTransferEngine] with [VoiceNoteMetadata].
 */
class VoiceNoteEngine(
    private val context: Context,
    private val fileStorage: LanFileStorage,
    private val fileTransferEngine: FileTransferEngine,
    private val externalScope: CoroutineScope
) {
    private val engineJob = SupervisorJob(externalScope.coroutineContext[Job])
    private val scope = CoroutineScope(Dispatchers.IO + engineJob)

    private val _recordingState = MutableStateFlow(VoiceRecordingState())
    val recordingState: StateFlow<VoiceRecordingState> = _recordingState.asStateFlow()

    private val _playbackState = MutableStateFlow(VoicePlaybackState())
    val playbackState: StateFlow<VoicePlaybackState> = _playbackState.asStateFlow()

    private var mediaRecorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var recordingStartMs: Long = 0L
    private var amplitudeSamplingJob: Job? = null
    private val rawAmplitudes = mutableListOf<Float>()

    private var mediaPlayer: MediaPlayer? = null
    private var playbackProgressJob: Job? = null

    @Synchronized
    fun startRecording(): Boolean {
        if (_recordingState.value.isRecording) return false
        stopPlayback()

        val outputFile = fileStorage.getVoiceNoteOutputFile(UUID.randomUUID().toString())
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        return try {
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(96_000)
                setAudioSamplingRate(44_100)
                setAudioChannels(1)
                setOutputFile(outputFile.absolutePath)
                prepare()
                start()
            }
            mediaRecorder = recorder
            recordingFile = outputFile
            recordingStartMs = System.currentTimeMillis()
            rawAmplitudes.clear()
            _recordingState.value = VoiceRecordingState(isRecording = true)

            amplitudeSamplingJob = scope.launch {
                while (isActive && _recordingState.value.isRecording) {
                    val amp = runCatching { mediaRecorder?.maxAmplitude ?: 0 }.getOrDefault(0)
                    val normalized = normalizeAmplitude(amp)
                    synchronized(rawAmplitudes) {
                        rawAmplitudes.add(normalized)
                    }
                    val elapsed = System.currentTimeMillis() - recordingStartMs
                    _recordingState.value = VoiceRecordingState(
                        isRecording = true,
                        elapsedMs = elapsed,
                        liveWaveform = synchronized(rawAmplitudes) { rawAmplitudes.takeLast(WAVEFORM_BAR_COUNT) }
                    )
                    if (elapsed >= MAX_VOICE_NOTE_DURATION_MS) {
                        break
                    }
                    delay(AMPLITUDE_POLL_MS)
                }
            }
            true
        } catch (e: Exception) {
            releaseRecorder()
            runCatching { outputFile.delete() }
            _recordingState.value = VoiceRecordingState(isRecording = false, error = e.message)
            false
        }
    }

    @Synchronized
    fun stopRecording(): RecordedVoiceNote? {
        if (!_recordingState.value.isRecording) return null
        amplitudeSamplingJob?.cancel()
        amplitudeSamplingJob = null

        val file = recordingFile
        val durationMs = (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(0L)
        val waveformSamples = synchronized(rawAmplitudes) { rawAmplitudes.toList() }

        val stoppedCleanly = runCatching {
            mediaRecorder?.stop()
        }.isSuccess
        releaseRecorder()
        _recordingState.value = VoiceRecordingState(isRecording = false)

        if (!stoppedCleanly || file == null || !file.exists() || durationMs < MIN_VOICE_NOTE_DURATION_MS) {
            runCatching { file?.delete() }
            return null
        }

        val normalizedBars = resampleWaveform(waveformSamples, WAVEFORM_BAR_COUNT)
        return RecordedVoiceNote(
            file = file,
            metadata = VoiceNoteMetadata(
                durationMs = durationMs,
                waveform = normalizedBars,
                codec = "audio/mp4a-latm",
                sampleRateHz = 44_100
            )
        )
    }

    @Synchronized
    fun cancelRecording() {
        amplitudeSamplingJob?.cancel()
        amplitudeSamplingJob = null
        val file = recordingFile
        runCatching { mediaRecorder?.stop() }
        releaseRecorder()
        runCatching { file?.delete() }
        rawAmplitudes.clear()
        _recordingState.value = VoiceRecordingState(isRecording = false)
    }

    suspend fun stopAndSendVoiceNote(peerDeviceId: String): TransferProgress? {
        val recorded = stopRecording() ?: return null
        return fileTransferEngine.sendFile(
            peerDeviceId = peerDeviceId,
            sourceUriOrPath = recorded.file.absolutePath,
            messageType = MessageType.VOICE_NOTE,
            voiceNote = recorded.metadata
        )
    }

    @Synchronized
    fun togglePlayback(messageId: String, localFilePath: String) {
        val current = _playbackState.value
        if (current.playingMessageId == messageId && mediaPlayer != null) {
            if (current.isPlaying) {
                runCatching { mediaPlayer?.pause() }
                _playbackState.value = current.copy(isPlaying = false)
            } else {
                runCatching { mediaPlayer?.start() }
                _playbackState.value = current.copy(isPlaying = true)
                startPlaybackTicker(messageId)
            }
            return
        }

        stopPlayback()
        val player = MediaPlayer()
        try {
            player.setDataSource(localFilePath)
            player.prepare()
            val duration = player.duration.toLong().coerceAtLeast(1L)
            player.setOnCompletionListener {
                stopPlayback()
            }
            player.start()
            mediaPlayer = player
            _playbackState.value = VoicePlaybackState(
                playingMessageId = messageId,
                isPlaying = true,
                positionMs = 0L,
                durationMs = duration
            )
            startPlaybackTicker(messageId)
        } catch (_: Exception) {
            runCatching { player.release() }
            _playbackState.value = VoicePlaybackState()
        }
    }

    @Synchronized
    fun seekTo(fraction: Float) {
        val player = mediaPlayer ?: return
        val current = _playbackState.value
        val targetMs = (current.durationMs * fraction.coerceIn(0f, 1f)).toInt()
        runCatching {
            player.seekTo(targetMs)
            _playbackState.value = current.copy(positionMs = targetMs.toLong())
        }
    }

    @Synchronized
    fun stopPlayback() {
        playbackProgressJob?.cancel()
        playbackProgressJob = null
        mediaPlayer?.let { p ->
            runCatching { if (p.isPlaying) p.stop() }
            runCatching { p.release() }
        }
        mediaPlayer = null
        _playbackState.value = VoicePlaybackState()
    }

    fun release() {
        cancelRecording()
        stopPlayback()
        engineJob.cancelChildren()
    }

    private fun startPlaybackTicker(messageId: String) {
        playbackProgressJob?.cancel()
        playbackProgressJob = scope.launch {
            while (isActive) {
                val player = mediaPlayer ?: break
                val state = _playbackState.value
                if (!state.isPlaying || state.playingMessageId != messageId) break
                val pos = runCatching { player.currentPosition.toLong() }.getOrDefault(state.positionMs)
                _playbackState.value = state.copy(positionMs = pos)
                delay(60L)
            }
        }
    }

    private fun releaseRecorder() {
        mediaRecorder?.let { r ->
            runCatching { r.reset() }
            runCatching { r.release() }
        }
        mediaRecorder = null
        recordingFile = null
    }

    companion object {
        const val WAVEFORM_BAR_COUNT = 32
        private const val AMPLITUDE_POLL_MS = 50L
        private const val MIN_VOICE_NOTE_DURATION_MS = 500L
        private const val MAX_VOICE_NOTE_DURATION_MS = 300_000L // 5 min cap

        /** Logarithmic normalization of 16-bit PCM peak amplitude to [0.1f..1.0f]. */
        fun normalizeAmplitude(maxAmplitude: Int): Float {
            if (maxAmplitude <= 0) return 0.1f
            val db = 20.0 * log10(maxAmplitude.toDouble() / 32767.0) // [-90..0]
            val linear = ((db + 55.0) / 55.0).toFloat()
            return min(1f, max(0.1f, linear))
        }

        /** Resamples arbitrary raw amplitude samples into an exact [targetCount]-bar waveform. */
        fun resampleWaveform(raw: List<Float>, targetCount: Int = WAVEFORM_BAR_COUNT): List<Float> {
            if (raw.isEmpty()) return List(targetCount) { 0.15f }
            if (raw.size == targetCount) return raw
            return List(targetCount) { bucket ->
                val start = (bucket * raw.size) / targetCount
                val end = max(start + 1, ((bucket + 1) * raw.size) / targetCount).coerceAtMost(raw.size)
                var peak = 0.1f
                for (i in start until end) {
                    if (raw[i] > peak) peak = raw[i]
                }
                peak
            }
        }
    }
}
