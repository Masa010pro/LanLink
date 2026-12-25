package com.lanlink.network.call

import android.content.Context
import com.lanlink.data.repository.CallLogRepository
import com.lanlink.data.repository.IdentityTrustRepository
import com.lanlink.domain.model.ActiveCallSession
import com.lanlink.domain.model.AudioRoute
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.CallDirection
import com.lanlink.domain.model.CallEndReason
import com.lanlink.domain.model.CallLogEntry
import com.lanlink.domain.model.CallState
import com.lanlink.domain.model.CallType
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.network.control.ControlChannelEngine
import com.lanlink.network.control.IncomingCallSignalEvent
import com.lanlink.network.protocol.CallSignalKind
import com.lanlink.network.protocol.CallSignalPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSink
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * Direct LAN Voice & Video Calling Engine powered by WebRTC (Host-Only ICE).
 *
 * Zero-Internet Guarantees:
 * - [PeerConnection.RTCConfiguration] uses `iceServers = emptyList()` — ZERO STUN or TURN servers.
 * - Both outgoing and incoming ICE candidates are filtered through [LanIceFilter] so only local
 *   RFC 1918 / link-local `typ host` candidates are ever exchanged or added.
 * - SDP Offer/Answer and ICE candidates travel exclusively over [ControlChannelEngine]'s encrypted
 *   LAN TCP socket.
 *
 * Full Call Lifecycle:
 * - IDLE -> OUTGOING_RINGING / INCOMING_RINGING -> CONNECTING -> CONNECTED -> ENDED
 * - Supports dynamic audio-to-video upgrade mid-call, Mute, Speaker/Bluetooth audio routing,
 *   Camera flip/off, PiP state, Wi-Fi drop mid-call teardown, and Room Call Log persistence.
 */
class LanWebRtcCallEngine(
    private val context: Context,
    private val identityTrustRepository: IdentityTrustRepository,
    private val callLogRepository: CallLogRepository,
    private val controlChannel: ControlChannelEngine,
    private val audioRouteManager: CallAudioRouteManager,
    private val externalScope: CoroutineScope
) {
    private val engineJob = SupervisorJob(externalScope.coroutineContext[Job])
    private val scope = CoroutineScope(Dispatchers.Default + engineJob)
    private val callMutex = Mutex()

    private val _callSession = MutableStateFlow<ActiveCallSession?>(null)
    val callSession: StateFlow<ActiveCallSession?> = _callSession.asStateFlow()

    val eglBaseContext: EglBase.Context
        get() = getOrInitEglBase().eglBaseContext

    @Volatile private var eglBase: EglBase? = null
    @Volatile private var peerConnectionFactory: PeerConnectionFactory? = null
    private val factoryInitialized = AtomicBoolean(false)

    private var peerConnection: PeerConnection? = null
    private var localAudioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null
    private var localVideoSource: VideoSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var remoteVideoTrack: VideoTrack? = null

    private var localVideoSink: VideoSink? = null
    private var remoteVideoSink: VideoSink? = null

    private var pendingIncomingOfferSdp: String? = null
    private val pendingRemoteIceCandidates = CopyOnWriteArrayList<IceCandidate>()
    private var callStartedAtMs: Long = 0L
    private var ringTimeoutJob: Job? = null

    @Volatile private var currentVideoQuality = com.lanlink.domain.model.CallVideoQuality.HIGHEST
    @Volatile private var currentAudioQuality = com.lanlink.domain.model.CallAudioQuality.HIGHEST

    init {
        subscribeControlSignals()
        subscribeAudioRouteChanges()
        subscribeQualitySettings()
    }

    private fun subscribeQualitySettings() {
        scope.launch {
            identityTrustRepository.observeLocalProfile().collect { profile ->
                val videoChanged = currentVideoQuality != profile.videoQuality
                val audioChanged = currentAudioQuality != profile.audioQuality
                currentVideoQuality = profile.videoQuality
                currentAudioQuality = profile.audioQuality
                if (videoChanged) {
                    runCatching {
                        videoCapturer?.changeCaptureFormat(
                            profile.videoQuality.widthPx,
                            profile.videoQuality.heightPx,
                            profile.videoQuality.fps
                        )
                    }
                    applySenderBitrate("video", profile.videoQuality.maxBitrateBps)
                }
                if (audioChanged) {
                    applySenderBitrate("audio", profile.audioQuality.maxBitrateBps)
                }
            }
        }
    }

    private fun applySenderBitrate(mediaKind: String, maxBitrateBps: Int) {
        val pc = peerConnection ?: return
        runCatching {
            pc.senders.firstOrNull { it.track()?.kind() == mediaKind }?.let { sender ->
                val params = sender.parameters
                params.encodings.forEach { enc -> enc.maxBitrateBps = maxBitrateBps }
                sender.parameters = params
            }
        }
    }

    private fun subscribeControlSignals() {
        scope.launch {
            controlChannel.incomingCallSignals.collect { event ->
                handleIncomingSignal(event)
            }
        }
    }

    private fun subscribeAudioRouteChanges() {
        scope.launch {
            audioRouteManager.currentRoute.collect { route ->
                _callSession.value = _callSession.value?.copy(audioRoute = route)
            }
        }
        scope.launch {
            audioRouteManager.availableRoutes.collect { routes ->
                _callSession.value = _callSession.value?.copy(availableAudioRoutes = routes)
            }
        }
    }

    fun attachVideoSinks(localSink: VideoSink?, remoteSink: VideoSink?) {
        localVideoSink?.let { old -> localVideoTrack?.removeSink(old) }
        remoteVideoSink?.let { old -> remoteVideoTrack?.removeSink(old) }
        localVideoSink = localSink
        remoteVideoSink = remoteSink
        localSink?.let { localVideoTrack?.addSink(it) }
        remoteSink?.let { remoteVideoTrack?.addSink(it) }
    }

    /**
     * Initiates an outgoing direct LAN voice or video call.
     */
    suspend fun startOutgoingCall(peerDeviceId: String, callType: CallType): Boolean = callMutex.withLock {
        val current = _callSession.value
        if (current != null && current.state != CallState.IDLE && current.state != CallState.ENDED) {
            return@withLock false
        }
        if (identityTrustRepository.isPeerBlocked(peerDeviceId)) return@withLock false
        val peer = identityTrustRepository.getPeer(peerDeviceId) ?: return@withLock false

        val callId = UUID.randomUUID().toString()
        callStartedAtMs = System.currentTimeMillis()
        pendingRemoteIceCandidates.clear()

        val session = ActiveCallSession(
            callId = callId,
            peerDeviceId = peer.deviceId,
            peerDisplayName = peer.displayName,
            peerAvatarColor = peer.avatarColor,
            direction = CallDirection.OUTGOING,
            callType = callType,
            state = CallState.OUTGOING_RINGING,
            isMuted = false,
            isCameraEnabled = callType == CallType.VIDEO,
            isFrontCamera = true,
            audioRoute = if (callType == CallType.VIDEO) AudioRoute.SPEAKER else AudioRoute.EARPIECE,
            availableAudioRoutes = audioRouteManager.availableRoutes.value
        )
        _callSession.value = session
        audioRouteManager.startCallAudio(defaultToSpeaker = callType == CallType.VIDEO)

        try {
            val pc = createPeerConnection(callId, peer.deviceId)
            addLocalAudioTrack(pc)
            if (callType == CallType.VIDEO) {
                addLocalVideoTrack(pc, useFrontCamera = true)
            }

            val offer = pc.createSdpOffer(includeVideo = callType == CallType.VIDEO)
                ?: throw IllegalStateException("Failed to create WebRTC SDP offer")
            pc.setLocalSdp(offer)

            val sent = controlChannel.sendCallSignal(
                peerDeviceId = peer.deviceId,
                signal = CallSignalPayload(
                    callId = callId,
                    kind = CallSignalKind.OFFER,
                    callType = callType,
                    sdp = offer.description
                )
            )
            if (!sent) {
                endCallLocked(CallEndReason.ERROR, notifyPeer = false)
                return@withLock false
            }
            startRingTimeout(callId, CallEndReason.MISSED)
            true
        } catch (_: Exception) {
            endCallLocked(CallEndReason.ERROR, notifyPeer = false)
            false
        }
    }

    /**
     * Accepts a ringing incoming LAN call.
     */
    suspend fun acceptIncomingCall(): Boolean = callMutex.withLock {
        val session = _callSession.value ?: return@withLock false
        if (session.state != CallState.INCOMING_RINGING) return@withLock false
        val remoteOfferSdp = pendingIncomingOfferSdp ?: return@withLock false

        ringTimeoutJob?.cancel()
        _callSession.value = session.copy(
            state = CallState.CONNECTING,
            isCameraEnabled = session.callType == CallType.VIDEO
        )
        audioRouteManager.startCallAudio(defaultToSpeaker = session.callType == CallType.VIDEO)

        try {
            val pc = createPeerConnection(session.callId, session.peerDeviceId)
            addLocalAudioTrack(pc)
            if (session.callType == CallType.VIDEO) {
                addLocalVideoTrack(pc, useFrontCamera = true)
            }

            pc.setRemoteSdp(SessionDescription(SessionDescription.Type.OFFER, remoteOfferSdp))
            drainPendingIceCandidates(pc)

            val answer = pc.createSdpAnswer()
                ?: throw IllegalStateException("Failed to create WebRTC SDP answer")
            pc.setLocalSdp(answer)

            controlChannel.sendCallSignal(
                peerDeviceId = session.peerDeviceId,
                signal = CallSignalPayload(
                    callId = session.callId,
                    kind = CallSignalKind.ANSWER,
                    callType = session.callType,
                    sdp = answer.description
                )
            )
            pendingIncomingOfferSdp = null
            true
        } catch (_: Exception) {
            endCallLocked(CallEndReason.ERROR, notifyPeer = true)
            false
        }
    }

    suspend fun declineIncomingCall() = callMutex.withLock {
        val session = _callSession.value ?: return@withLock
        if (session.state != CallState.INCOMING_RINGING) return@withLock
        controlChannel.sendCallSignal(
            peerDeviceId = session.peerDeviceId,
            signal = CallSignalPayload(
                callId = session.callId,
                kind = CallSignalKind.DECLINE,
                callType = session.callType
            )
        )
        endCallLocked(CallEndReason.DECLINED, notifyPeer = false)
    }

    suspend fun hangup() = callMutex.withLock {
        val session = _callSession.value ?: return@withLock
        val reason = if (session.state == CallState.OUTGOING_RINGING) {
            CallEndReason.CANCELLED
        } else {
            CallEndReason.COMPLETED
        }
        endCallLocked(reason, notifyPeer = true)
    }

    /**
     * Requests upgrading an active LAN voice call to a video call via live renegotiation.
     */
    suspend fun requestVideoUpgrade() = callMutex.withLock {
        val session = _callSession.value ?: return@withLock
        if (session.state != CallState.CONNECTED || session.callType == CallType.VIDEO) return@withLock
        controlChannel.sendCallSignal(
            peerDeviceId = session.peerDeviceId,
            signal = CallSignalPayload(
                callId = session.callId,
                kind = CallSignalKind.VIDEO_UPGRADE_REQUEST,
                callType = CallType.VIDEO
            )
        )
    }

    /**
     * Accepts a peer's request to upgrade an active voice call to video, adding a local camera track
     * and triggering an SDP renegotiation offer over the LAN Control Channel.
     */
    suspend fun acceptVideoUpgrade() = callMutex.withLock {
        val session = _callSession.value ?: return@withLock
        val pc = peerConnection ?: return@withLock
        if (session.state != CallState.CONNECTED) return@withLock

        addLocalVideoTrack(pc, useFrontCamera = session.isFrontCamera)
        audioRouteManager.selectRoute(AudioRoute.SPEAKER)
        _callSession.value = session.copy(
            callType = CallType.VIDEO,
            isCameraEnabled = true,
            peerVideoUpgradeRequested = false
        )

        val renegotiationOffer = pc.createSdpOffer(includeVideo = true) ?: return@withLock
        pc.setLocalSdp(renegotiationOffer)
        controlChannel.sendCallSignal(
            peerDeviceId = session.peerDeviceId,
            signal = CallSignalPayload(
                callId = session.callId,
                kind = CallSignalKind.VIDEO_UPGRADE_ACCEPT,
                callType = CallType.VIDEO,
                sdp = renegotiationOffer.description
            )
        )
    }

    suspend fun rejectVideoUpgrade() = callMutex.withLock {
        val session = _callSession.value ?: return@withLock
        _callSession.value = session.copy(peerVideoUpgradeRequested = false)
        controlChannel.sendCallSignal(
            peerDeviceId = session.peerDeviceId,
            signal = CallSignalPayload(
                callId = session.callId,
                kind = CallSignalKind.VIDEO_UPGRADE_REJECT,
                callType = CallType.VOICE
            )
        )
    }

    fun toggleMute() {
        val session = _callSession.value ?: return
        val newMuted = !session.isMuted
        localAudioTrack?.setEnabled(!newMuted)
        _callSession.value = session.copy(isMuted = newMuted)
    }

    fun toggleCamera() {
        val session = _callSession.value ?: return
        if (session.callType != CallType.VIDEO) return
        val newEnabled = !session.isCameraEnabled
        localVideoTrack?.setEnabled(newEnabled)
        _callSession.value = session.copy(isCameraEnabled = newEnabled)
    }

    fun flipCamera() {
        if (_callSession.value == null) return
        val capturer = videoCapturer ?: return
        capturer.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFront: Boolean) {
                _callSession.value = _callSession.value?.copy(isFrontCamera = isFront)
            }

            override fun onCameraSwitchError(errorDescription: String?) = Unit
        })
    }

    fun selectAudioRoute(route: AudioRoute) {
        audioRouteManager.selectRoute(route)
    }

    fun setPipMode(enabled: Boolean) {
        _callSession.value = _callSession.value?.copy(isPipMode = enabled)
    }

    /**
     * Triggered immediately when [com.lanlink.network.discovery.WifiNetworkMonitor] reports Wi-Fi loss.
     */
    fun onWifiDisconnected() {
        scope.launch {
            callMutex.withLock {
                if (_callSession.value != null) {
                    endCallLocked(CallEndReason.WIFI_DISCONNECTED, notifyPeer = false)
                }
            }
        }
    }

    fun release() {
        scope.launch {
            callMutex.withLock {
                cleanupCallResources()
            }
        }
        runCatching { peerConnectionFactory?.dispose() }
        peerConnectionFactory = null
        runCatching { eglBase?.release() }
        eglBase = null
        engineJob.cancelChildren()
    }

    // =========================================================================
    // Incoming Control Channel Call Signaling State Machine
    // =========================================================================

    private suspend fun handleIncomingSignal(event: IncomingCallSignalEvent) = callMutex.withLock {
        val signal = event.signal
        if (identityTrustRepository.isPeerBlocked(event.peerDeviceId)) {
            controlChannel.sendCallSignal(
                event.peerDeviceId,
                CallSignalPayload(callId = signal.callId, kind = CallSignalKind.DECLINE, reason = "Blocked")
            )
            return@withLock
        }

        val current = _callSession.value

        when (signal.kind) {
            CallSignalKind.OFFER -> {
                // Case 1: Renegotiation OFFER for the already-active call
                if (current != null && current.callId == signal.callId && peerConnection != null) {
                    val sdp = signal.sdp ?: return@withLock
                    peerConnection?.setRemoteSdp(SessionDescription(SessionDescription.Type.OFFER, sdp))
                    val answer = peerConnection?.createSdpAnswer() ?: return@withLock
                    peerConnection?.setLocalSdp(answer)
                    controlChannel.sendCallSignal(
                        event.peerDeviceId,
                        CallSignalPayload(
                            callId = signal.callId,
                            kind = CallSignalKind.ANSWER,
                            callType = signal.callType,
                            sdp = answer.description
                        )
                    )
                    return@withLock
                }

                // Case 2: Already busy on another call
                if (current != null && current.state != CallState.IDLE && current.state != CallState.ENDED) {
                    controlChannel.sendCallSignal(
                        event.peerDeviceId,
                        CallSignalPayload(callId = signal.callId, kind = CallSignalKind.BUSY)
                    )
                    return@withLock
                }

                // Case 3: Fresh incoming LAN call
                val peer = identityTrustRepository.getPeer(event.peerDeviceId)
                callStartedAtMs = System.currentTimeMillis()
                pendingIncomingOfferSdp = signal.sdp
                pendingRemoteIceCandidates.clear()

                val incomingSession = ActiveCallSession(
                    callId = signal.callId,
                    peerDeviceId = event.peerDeviceId,
                    peerDisplayName = peer?.displayName ?: event.peerDeviceId,
                    peerAvatarColor = peer?.avatarColor ?: AvatarColorPreset.SKY_INDIGO,
                    direction = CallDirection.INCOMING,
                    callType = signal.callType,
                    state = CallState.INCOMING_RINGING,
                    availableAudioRoutes = audioRouteManager.availableRoutes.value
                )
                _callSession.value = incomingSession
                startRingTimeout(signal.callId, CallEndReason.MISSED)

                // Check Trust policy for auto-accept
                val trust = identityTrustRepository.getTrustState(event.peerDeviceId)
                val profile = identityTrustRepository.observeLocalProfile().first()
                if (trust == PeerTrustState.TRUSTED && profile.autoAcceptTrustedCalls) {
                    scope.launch { acceptIncomingCall() }
                }
            }

            CallSignalKind.ANSWER -> {
                if (current == null || current.callId != signal.callId) return@withLock
                val sdp = signal.sdp ?: return@withLock
                ringTimeoutJob?.cancel()
                _callSession.value = current.copy(state = CallState.CONNECTING)
                val pc = peerConnection ?: return@withLock
                pc.setRemoteSdp(SessionDescription(SessionDescription.Type.ANSWER, sdp))
                drainPendingIceCandidates(pc)
            }

            CallSignalKind.ICE_CANDIDATE -> {
                if (current == null || current.callId != signal.callId) return@withLock
                val candSdp = signal.iceCandidateSdp ?: return@withLock
                // Enforce host-only LAN ICE candidate check on inbound candidates as well
                if (!LanIceFilter.isLocalLanHostCandidate(candSdp)) return@withLock
                val candidate = IceCandidate(
                    signal.iceSdpMid.orEmpty(),
                    signal.iceSdpMLineIndex ?: 0,
                    candSdp
                )
                val pc = peerConnection
                if (pc != null && pc.remoteDescription != null) {
                    pc.addIceCandidate(candidate)
                } else {
                    pendingRemoteIceCandidates.add(candidate)
                }
            }

            CallSignalKind.VIDEO_UPGRADE_REQUEST -> {
                if (current != null && current.callId == signal.callId && current.state == CallState.CONNECTED) {
                    _callSession.value = current.copy(peerVideoUpgradeRequested = true)
                }
            }

            CallSignalKind.VIDEO_UPGRADE_ACCEPT -> {
                if (current == null || current.callId != signal.callId) return@withLock
                val pc = peerConnection ?: return@withLock
                val sdp = signal.sdp ?: return@withLock
                addLocalVideoTrack(pc, useFrontCamera = current.isFrontCamera)
                audioRouteManager.selectRoute(AudioRoute.SPEAKER)
                _callSession.value = current.copy(
                    callType = CallType.VIDEO,
                    isCameraEnabled = true,
                    peerVideoUpgradeRequested = false
                )
                pc.setRemoteSdp(SessionDescription(SessionDescription.Type.OFFER, sdp))
                val answer = pc.createSdpAnswer() ?: return@withLock
                pc.setLocalSdp(answer)
                controlChannel.sendCallSignal(
                    event.peerDeviceId,
                    CallSignalPayload(
                        callId = signal.callId,
                        kind = CallSignalKind.ANSWER,
                        callType = CallType.VIDEO,
                        sdp = answer.description
                    )
                )
            }

            CallSignalKind.VIDEO_UPGRADE_REJECT -> {
                if (current != null && current.callId == signal.callId) {
                    _callSession.value = current.copy(peerVideoUpgradeRequested = false)
                }
            }

            CallSignalKind.DECLINE -> {
                if (current != null && current.callId == signal.callId) {
                    endCallLocked(CallEndReason.DECLINED, notifyPeer = false)
                }
            }

            CallSignalKind.BUSY -> {
                if (current != null && current.callId == signal.callId) {
                    endCallLocked(CallEndReason.BUSY, notifyPeer = false)
                }
            }

            CallSignalKind.HANGUP -> {
                if (current != null && current.callId == signal.callId) {
                    val reason = if (current.state == CallState.INCOMING_RINGING) {
                        CallEndReason.MISSED
                    } else {
                        CallEndReason.COMPLETED
                    }
                    endCallLocked(reason, notifyPeer = false)
                }
            }
        }
    }

    // =========================================================================
    // WebRTC Factory, Host-Only PeerConnection & Resource Cleanup
    // =========================================================================

    private fun getOrInitEglBase(): EglBase {
        return eglBase ?: EglBase.create().also { eglBase = it }
    }

    private fun getOrInitFactory(): PeerConnectionFactory {
        peerConnectionFactory?.let { return it }
        if (factoryInitialized.compareAndSet(false, true)) {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions()
            )
        }
        val egl = getOrInitEglBase()
        val audioDeviceModule = JavaAudioDeviceModule.builder(context.applicationContext)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .createAudioDeviceModule()

        val factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioDeviceModule)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
        audioDeviceModule.release()
        peerConnectionFactory = factory
        return factory
    }

    private fun createPeerConnection(callId: String, peerDeviceId: String): PeerConnection {
        val factory = getOrInitFactory()
        // NON-NEGOTIABLE: Strictly empty ICE servers -> 100% local LAN host candidates, ZERO STUN/TURN.
        val rtcConfig = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        }

        val observer = object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                // Strictly filter outbound ICE candidates to local LAN host candidates only
                if (!LanIceFilter.isLocalLanHostCandidate(candidate.sdp)) return
                scope.launch {
                    controlChannel.sendCallSignal(
                        peerDeviceId = peerDeviceId,
                        signal = CallSignalPayload(
                            callId = callId,
                            kind = CallSignalKind.ICE_CANDIDATE,
                            iceCandidateSdp = candidate.sdp,
                            iceSdpMid = candidate.sdpMid,
                            iceSdpMLineIndex = candidate.sdpMLineIndex
                        )
                    )
                }
            }

            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) {
                when (newState) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> {
                        val current = _callSession.value
                        if (current != null && current.callId == callId) {
                            ringTimeoutJob?.cancel()
                            _callSession.value = current.copy(
                                state = CallState.CONNECTED,
                                connectedAtMs = current.connectedAtMs ?: System.currentTimeMillis()
                            )
                        }
                    }
                    PeerConnection.IceConnectionState.FAILED,
                    PeerConnection.IceConnectionState.DISCONNECTED -> {
                        scope.launch {
                            callMutex.withLock {
                                if (_callSession.value?.callId == callId) {
                                    endCallLocked(CallEndReason.ICE_FAILED, notifyPeer = false)
                                }
                            }
                        }
                    }
                    else -> Unit
                }
            }

            override fun onTrack(transceiver: RtpTransceiver) {
                val track = transceiver.receiver.track()
                if (track is VideoTrack) {
                    remoteVideoTrack = track
                    remoteVideoSink?.let { track.addSink(it) }
                }
            }

            override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
            override fun onAddStream(stream: MediaStream) = Unit
            override fun onRemoveStream(stream: MediaStream) = Unit
            override fun onDataChannel(channel: DataChannel) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) = Unit
        }

        val pc = factory.createPeerConnection(rtcConfig, observer)
            ?: throw IllegalStateException("Failed to create WebRTC PeerConnection")
        peerConnection = pc
        return pc
    }

    private fun addLocalAudioTrack(pc: PeerConnection) {
        if (localAudioTrack != null) return
        val factory = getOrInitFactory()
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
        }
        val audioSource = factory.createAudioSource(constraints)
        val audioTrack = factory.createAudioTrack("lanlink_audio_0", audioSource)
        audioTrack.setEnabled(true)
        localAudioSource = audioSource
        localAudioTrack = audioTrack
        pc.addTrack(audioTrack, listOf("lanlink_stream"))
        applySenderBitrate("audio", currentAudioQuality.maxBitrateBps)
    }

    private fun addLocalVideoTrack(pc: PeerConnection, useFrontCamera: Boolean) {
        if (localVideoTrack != null) return
        val factory = getOrInitFactory()
        val egl = getOrInitEglBase()
        val capturer = createCameraCapturer(useFrontCamera) ?: return
        val textureHelper = SurfaceTextureHelper.create("LanLinkCameraThread", egl.eglBaseContext)
        val videoSource = factory.createVideoSource(capturer.isScreencast)
        capturer.initialize(textureHelper, context.applicationContext, videoSource.capturerObserver)
        val q = currentVideoQuality
        capturer.startCapture(q.widthPx, q.heightPx, q.fps)

        val videoTrack = factory.createVideoTrack("lanlink_video_0", videoSource)
        videoTrack.setEnabled(true)
        localVideoSink?.let { videoTrack.addSink(it) }

        videoCapturer = capturer
        surfaceTextureHelper = textureHelper
        localVideoSource = videoSource
        localVideoTrack = videoTrack
        pc.addTrack(videoTrack, listOf("lanlink_stream"))
        applySenderBitrate("video", q.maxBitrateBps)
    }

    private fun createCameraCapturer(preferFront: Boolean): CameraVideoCapturer? {
        val enumerator = Camera2Enumerator(context.applicationContext)
        val names = enumerator.deviceNames
        val chosen = names.firstOrNull { if (preferFront) enumerator.isFrontFacing(it) else enumerator.isBackFacing(it) }
            ?: names.firstOrNull()
            ?: return null
        return enumerator.createCapturer(chosen, null)
    }

    private fun drainPendingIceCandidates(pc: PeerConnection) {
        val queued = pendingRemoteIceCandidates.toList()
        pendingRemoteIceCandidates.clear()
        queued.forEach { pc.addIceCandidate(it) }
    }

    private fun startRingTimeout(callId: String, timeoutReason: CallEndReason) {
        ringTimeoutJob?.cancel()
        ringTimeoutJob = scope.launch {
            delay(RING_TIMEOUT_MS)
            callMutex.withLock {
                val active = _callSession.value
                if (active != null && active.callId == callId &&
                    (active.state == CallState.OUTGOING_RINGING || active.state == CallState.INCOMING_RINGING)
                ) {
                    endCallLocked(timeoutReason, notifyPeer = active.direction == CallDirection.OUTGOING)
                }
            }
        }
    }

    private suspend fun endCallLocked(reason: CallEndReason, notifyPeer: Boolean) {
        ringTimeoutJob?.cancel()
        ringTimeoutJob = null
        val session = _callSession.value ?: return

        if (notifyPeer) {
            runCatching {
                controlChannel.sendCallSignal(
                    peerDeviceId = session.peerDeviceId,
                    signal = CallSignalPayload(
                        callId = session.callId,
                        kind = CallSignalKind.HANGUP,
                        callType = session.callType,
                        reason = reason.name
                    )
                )
            }
        }

        val durationMs = session.connectedAtMs?.let { (System.currentTimeMillis() - it).coerceAtLeast(0L) } ?: 0L
        runCatching {
            callLogRepository.recordCall(
                CallLogEntry(
                    callId = session.callId,
                    peerDeviceId = session.peerDeviceId,
                    peerDisplayName = session.peerDisplayName,
                    direction = session.direction,
                    callType = session.callType,
                    endReason = reason,
                    startedAtMs = callStartedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    durationMs = durationMs
                )
            )
        }

        _callSession.value = session.copy(state = CallState.ENDED, endedReason = reason)
        cleanupCallResources()

        // Reset session back to null (IDLE) after UI observes ENDED briefly
        scope.launch {
            delay(1_200L)
            callMutex.withLock {
                if (_callSession.value?.callId == session.callId && _callSession.value?.state == CallState.ENDED) {
                    _callSession.value = null
                }
            }
        }
    }

    private fun cleanupCallResources() {
        pendingIncomingOfferSdp = null
        pendingRemoteIceCandidates.clear()

        localVideoSink?.let { sink -> runCatching { localVideoTrack?.removeSink(sink) } }
        remoteVideoSink?.let { sink -> runCatching { remoteVideoTrack?.removeSink(sink) } }

        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        videoCapturer = null

        runCatching { surfaceTextureHelper?.dispose() }
        surfaceTextureHelper = null

        runCatching { localVideoTrack?.dispose() }
        localVideoTrack = null
        runCatching { localVideoSource?.dispose() }
        localVideoSource = null

        runCatching { localAudioTrack?.dispose() }
        localAudioTrack = null
        runCatching { localAudioSource?.dispose() }
        localAudioSource = null
        remoteVideoTrack = null

        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        peerConnection = null

        audioRouteManager.stopCallAudio()
    }

    private suspend fun PeerConnection.createSdpOffer(includeVideo: Boolean): SessionDescription? =
        suspendCoroutine { cont ->
            val constraints = MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", includeVideo.toString()))
            }
            createOffer(object : SdpObserver {
                override fun onCreateSuccess(desc: SessionDescription?) = cont.resume(desc)
                override fun onCreateFailure(err: String?) = cont.resume(null)
                override fun onSetSuccess() = Unit
                override fun onSetFailure(err: String?) = Unit
            }, constraints)
        }

    private suspend fun PeerConnection.createSdpAnswer(): SessionDescription? =
        suspendCoroutine { cont ->
            createAnswer(object : SdpObserver {
                override fun onCreateSuccess(desc: SessionDescription?) = cont.resume(desc)
                override fun onCreateFailure(err: String?) = cont.resume(null)
                override fun onSetSuccess() = Unit
                override fun onSetFailure(err: String?) = Unit
            }, MediaConstraints())
        }

    private suspend fun PeerConnection.setLocalSdp(desc: SessionDescription): Boolean =
        suspendCoroutine { cont ->
            setLocalDescription(object : SdpObserver {
                override fun onSetSuccess() = cont.resume(true)
                override fun onSetFailure(err: String?) = cont.resume(false)
                override fun onCreateSuccess(d: SessionDescription?) = Unit
                override fun onCreateFailure(err: String?) = Unit
            }, desc)
        }

    private suspend fun PeerConnection.setRemoteSdp(desc: SessionDescription): Boolean =
        suspendCoroutine { cont ->
            setRemoteDescription(object : SdpObserver {
                override fun onSetSuccess() = cont.resume(true)
                override fun onSetFailure(err: String?) = cont.resume(false)
                override fun onCreateSuccess(d: SessionDescription?) = Unit
                override fun onCreateFailure(err: String?) = Unit
            }, desc)
        }

    companion object {
        private const val VIDEO_WIDTH = 1280
        private const val VIDEO_HEIGHT = 720
        private const val VIDEO_FPS = 30
        private const val RING_TIMEOUT_MS = 45_000L
    }
}
