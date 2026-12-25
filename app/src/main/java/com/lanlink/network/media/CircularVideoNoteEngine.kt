package com.lanlink.network.media

import android.annotation.SuppressLint
import android.content.Context
import android.util.Rational
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.lanlink.data.storage.LanFileStorage
import com.lanlink.domain.model.MessageType
import com.lanlink.domain.model.VideoNoteMetadata
import com.lanlink.network.transfer.FileTransferEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

data class CircularVideoRecordingState(
    val isRecording: Boolean = false,
    val isFrontCamera: Boolean = true,
    val elapsedMs: Long = 0L,
    val maxDurationMs: Long = CircularVideoNoteEngine.MAX_DURATION_MS,
    val error: String? = null
) {
    val progressFraction: Float
        get() = if (maxDurationMs <= 0L) 0f else (elapsedMs.toFloat() / maxDurationMs.toFloat()).coerceIn(0f, 1f)
}

/**
 * Local playback state bound directly to the circular video note radial progress ring UI.
 */
data class CircularVideoPlaybackState(
    val playingMessageId: String? = null,
    val isPlaying: Boolean = false,
    val isMuted: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
) {
    val progressFraction: Float
        get() = if (durationMs <= 0L) 0f else (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
}

/**
 * CameraX-based Square 1:1 Circular Video Note Engine.
 * - Configures CameraX [ViewPort] with 1:1 square aspect ratio (720x720 / 480x480) + [VideoCapture<Recorder>].
 * - Saves local MP4 strictly on-device and sends over [FileTransferEngine] with [VideoNoteMetadata].
 * - Exposes live recording & radial playback progress [StateFlow]s for the circular video UI ring.
 */
class CircularVideoNoteEngine(
    private val context: Context,
    private val fileStorage: LanFileStorage,
    private val fileTransferEngine: FileTransferEngine,
    private val externalScope: CoroutineScope
) {
    private val engineJob = SupervisorJob(externalScope.coroutineContext[Job])
    private val scope = CoroutineScope(Dispatchers.IO + engineJob)

    private val _recordingState = MutableStateFlow(CircularVideoRecordingState())
    val recordingState: StateFlow<CircularVideoRecordingState> = _recordingState.asStateFlow()

    private val _playbackState = MutableStateFlow(CircularVideoPlaybackState())
    val playbackState: StateFlow<CircularVideoPlaybackState> = _playbackState.asStateFlow()

    private var cameraProvider: ProcessCameraProvider? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var activeOutputFile: File? = null
    private var boundLifecycleOwner: LifecycleOwner? = null
    private var boundSurfaceProvider: Preview.SurfaceProvider? = null
    private val recordingCancelled = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Binds CameraX with a 1:1 square [ViewPort] for circular video note preview and capture.
     */
    fun bindCamera(
        lifecycleOwner: LifecycleOwner,
        surfaceProvider: Preview.SurfaceProvider,
        useFrontCamera: Boolean = _recordingState.value.isFrontCamera,
        targetRotation: Int = Surface.ROTATION_0
    ) {
        boundLifecycleOwner = lifecycleOwner
        boundSurfaceProvider = surfaceProvider
        _recordingState.value = _recordingState.value.copy(isFrontCamera = useFrontCamera, error = null)

        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            runCatching {
                val provider = providerFuture.get()
                cameraProvider = provider

                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(surfaceProvider)
                }

                // Prefer HD (720p) with SD (480p) fallback for crisp circular video notes
                val qualitySelector = QualitySelector.fromOrderedList(
                    listOf(Quality.HD, Quality.SD)
                )
                val recorder = Recorder.Builder()
                    .setQualitySelector(qualitySelector)
                    .setAspectRatio(androidx.camera.core.AspectRatio.RATIO_4_3)
                    .build()
                val capture = VideoCapture.withOutput(recorder)
                videoCapture = capture

                // Enforce 1:1 square ViewPort crop group so both preview and recorded framing match circle UI
                val squareViewPort = ViewPort.Builder(Rational(1, 1), targetRotation)
                    .setScaleType(ViewPort.FILL_CENTER)
                    .build()
                val useCaseGroup = UseCaseGroup.Builder()
                    .addUseCase(preview)
                    .addUseCase(capture)
                    .setViewPort(squareViewPort)
                    .build()

                val selector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }

                provider.unbindAll()
                provider.bindToLifecycle(lifecycleOwner, selector, useCaseGroup)
            }.onFailure { err ->
                _recordingState.value = _recordingState.value.copy(error = err.message)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun flipCamera(targetRotation: Int = Surface.ROTATION_0) {
        if (_recordingState.value.isRecording) return
        val owner = boundLifecycleOwner ?: return
        val surface = boundSurfaceProvider ?: return
        bindCamera(
            lifecycleOwner = owner,
            surfaceProvider = surface,
            useFrontCamera = !_recordingState.value.isFrontCamera,
            targetRotation = targetRotation
        )
    }

    /**
     * Starts recording a square 1:1 MP4 circular video note; upon finalize, sends directly over LAN
     * via [FileTransferEngine] unless cancelled.
     */
    @SuppressLint("MissingPermission")
    fun startRecording(peerDeviceId: String) {
        val capture = videoCapture ?: run {
            _recordingState.value = _recordingState.value.copy(error = "Camera not bound")
            return
        }
        if (activeRecording != null) return

        val outputFile = fileStorage.getVideoNoteOutputFile(UUID.randomUUID().toString())
        activeOutputFile = outputFile
        recordingCancelled.set(false)
        val outputOptions = FileOutputOptions.Builder(outputFile).build()

        val recording = capture.output
            .prepareRecording(context, outputOptions)
            .withAudioEnabled()
            .start(ContextCompat.getMainExecutor(context)) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> {
                        _recordingState.value = _recordingState.value.copy(
                            isRecording = true,
                            elapsedMs = 0L,
                            error = null
                        )
                    }
                    is VideoRecordEvent.Status -> {
                        val elapsedMs = event.recordingStats.recordedDurationNanos / 1_000_000L
                        _recordingState.value = _recordingState.value.copy(
                            isRecording = true,
                            elapsedMs = elapsedMs
                        )
                        if (elapsedMs >= MAX_DURATION_MS) {
                            stopRecording()
                        }
                    }
                    is VideoRecordEvent.Finalize -> {
                        val durationMs = event.recordingStats.recordedDurationNanos / 1_000_000L
                        val wasCancelled = recordingCancelled.get()
                        activeRecording = null
                        _recordingState.value = _recordingState.value.copy(
                            isRecording = false,
                            elapsedMs = 0L
                        )
                        if (event.hasError() || wasCancelled || durationMs < MIN_DURATION_MS) {
                            runCatching { outputFile.delete() }
                            if (event.hasError() && !wasCancelled) {
                                _recordingState.value = _recordingState.value.copy(
                                    error = "Video note capture error (${event.error})"
                                )
                            }
                        } else {
                            scope.launch {
                                fileTransferEngine.sendFile(
                                    peerDeviceId = peerDeviceId,
                                    sourceUriOrPath = outputFile.absolutePath,
                                    messageType = MessageType.CIRCULAR_VIDEO_NOTE,
                                    videoNote = VideoNoteMetadata(
                                        durationMs = durationMs,
                                        widthPx = TARGET_SQUARE_SIZE_PX,
                                        heightPx = TARGET_SQUARE_SIZE_PX,
                                        isCircularVideoNote = true
                                    )
                                )
                            }
                        }
                    }
                }
            }
        activeRecording = recording
    }

    fun stopRecording() {
        runCatching { activeRecording?.stop() }
    }

    fun cancelRecording() {
        recordingCancelled.set(true)
        val file = activeOutputFile
        runCatching { activeRecording?.close() }
        activeRecording = null
        activeOutputFile = null
        runCatching { file?.delete() }
        _recordingState.value = _recordingState.value.copy(isRecording = false, elapsedMs = 0L)
    }

    /**
     * Updates radial progress state driven by the UI's local VideoView / ExoPlayer / TextureView.
     */
    fun updatePlaybackState(
        messageId: String?,
        isPlaying: Boolean,
        isMuted: Boolean,
        positionMs: Long,
        durationMs: Long
    ) {
        _playbackState.value = CircularVideoPlaybackState(
            playingMessageId = messageId,
            isPlaying = isPlaying,
            isMuted = isMuted,
            positionMs = positionMs,
            durationMs = durationMs
        )
    }

    fun togglePlaybackMute() {
        _playbackState.value = _playbackState.value.copy(isMuted = !_playbackState.value.isMuted)
    }

    fun stopPlayback() {
        _playbackState.value = CircularVideoPlaybackState()
    }

    fun unbindCamera() {
        cancelRecording()
        runCatching { cameraProvider?.unbindAll() }
        videoCapture = null
        boundLifecycleOwner = null
        boundSurfaceProvider = null
    }

    fun release() {
        unbindCamera()
        stopPlayback()
        engineJob.cancelChildren()
    }

    companion object {
        const val TARGET_SQUARE_SIZE_PX = 720
        const val MIN_DURATION_MS = 600L
        const val MAX_DURATION_MS = 60_000L
    }
}
