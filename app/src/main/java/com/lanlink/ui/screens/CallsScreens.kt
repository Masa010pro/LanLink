package com.lanlink.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.CallMade
import androidx.compose.material.icons.filled.CallReceived
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.lanlink.domain.model.ActiveCallSession
import com.lanlink.domain.model.AudioRoute
import com.lanlink.domain.model.CallDirection
import com.lanlink.domain.model.CallLogEntry
import com.lanlink.domain.model.CallState
import com.lanlink.domain.model.CallType
import com.lanlink.domain.model.LocalProfile
import com.lanlink.network.call.LanWebRtcCallEngine
import com.lanlink.ui.components.PeerAvatar
import com.lanlink.ui.theme.LanLinkColors
import com.lanlink.ui.viewmodel.CallIntent
import kotlinx.coroutines.delay
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CallsTabContent(
    callHistory: List<CallLogEntry>,
    onCallPeer: (peerDeviceId: String, callType: CallType) -> Unit
) {
    if (callHistory.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(32.dp)
            ) {
                Icon(
                    Icons.Default.Call,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(40.dp)
                )
                Text("No LAN call history yet", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    "Direct WebRTC voice & video calls stay 100% inside your local Wi-Fi network.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    val dateFormatter = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(callHistory, key = { it.callId }) { log ->
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = if (log.direction == CallDirection.OUTGOING) {
                            Icons.Default.CallMade
                        } else {
                            Icons.Default.CallReceived
                        },
                        contentDescription = null,
                        tint = if (log.durationMs > 0L) LanLinkColors.EmeraldOnline else LanLinkColors.RoseDanger
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(log.peerDisplayName, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        val dur = if (log.durationMs > 0L) "${log.durationMs / 1000}s" else log.endReason.name
                        Text(
                            text = "${log.callType.name} • $dur • ${dateFormatter.format(Date(log.startedAtMs))}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { onCallPeer(log.peerDeviceId, log.callType) }) {
                        Icon(
                            if (log.callType == CallType.VIDEO) Icons.Default.Videocam else Icons.Default.Call,
                            contentDescription = "Redial",
                            tint = LanLinkColors.SkyPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ActiveCallOverlay(
    session: ActiveCallSession,
    callEngine: LanWebRtcCallEngine,
    onIntent: (CallIntent) -> Unit,
    onEnterPip: () -> Unit
) {
    var elapsedSec by remember(session.callId, session.connectedAtMs) { mutableLongStateOf(0L) }
    LaunchedEffect(session.connectedAtMs, session.state) {
        while (session.state == CallState.CONNECTED && session.connectedAtMs != null) {
            elapsedSec = ((System.currentTimeMillis() - session.connectedAtMs) / 1000L).coerceAtLeast(0L)
            delay(1000L)
        }
    }

    var remoteRenderer by remember { mutableStateOfRenderer() }
    var localRenderer by remember { mutableStateOfRenderer() }

    DisposableEffect(session.callId, session.callType) {
        onDispose {
            callEngine.attachVideoSinks(null, null)
            runCatching { remoteRenderer?.release() }
            runCatching { localRenderer?.release() }
            remoteRenderer = null
            localRenderer = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070B11))
    ) {
        if (session.callType == CallType.VIDEO && session.state == CallState.CONNECTED) {
            // Remote Fullscreen WebRTC Video Feed
            AndroidView(
                factory = { ctx ->
                    SurfaceViewRenderer(ctx).apply {
                        init(callEngine.eglBaseContext, null)
                        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                        setEnableHardwareScaler(true)
                        remoteRenderer = this
                        callEngine.attachVideoSinks(localRenderer, this)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            // Local Self-Preview Picture-in-Picture Card
            if (session.isCameraEnabled) {
                AndroidView(
                    factory = { ctx ->
                        SurfaceViewRenderer(ctx).apply {
                            init(callEngine.eglBaseContext, null)
                            setZOrderMediaOverlay(true)
                            setMirror(session.isFrontCamera)
                            setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                            localRenderer = this
                            callEngine.attachVideoSinks(this, remoteRenderer)
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 56.dp, end = 16.dp)
                        .size(width = 110.dp, height = 156.dp)
                        .clip(RoundedCornerShape(18.dp))
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar: LAN Direct badge + PiP button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = LanLinkColors.EmeraldOnline.copy(alpha = 0.2f),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = "HOST-ONLY LAN • ENCRYPTED",
                        color = LanLinkColors.EmeraldOnline,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
                if (session.state == CallState.CONNECTED) {
                    IconButton(onClick = onEnterPip) {
                        Icon(Icons.Default.PictureInPictureAlt, contentDescription = "PiP", tint = Color.White)
                    }
                }
            }

            // Center Peer Identity (shown for Voice calls or while ringing/connecting)
            if (session.callType == CallType.VOICE || session.state != CallState.CONNECTED) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    PeerAvatar(
                        initials = LocalProfile.computeInitials(session.peerDisplayName),
                        colorPreset = session.peerAvatarColor,
                        size = 96.dp
                    )
                    Text(
                        text = session.peerDisplayName,
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val subtitle = when (session.state) {
                        CallState.OUTGOING_RINGING -> "Ringing on local Wi-Fi..."
                        CallState.INCOMING_RINGING -> "Incoming LAN ${session.callType.name.lowercase()} call"
                        CallState.CONNECTING -> "Connecting direct LAN WebRTC..."
                        CallState.CONNECTED -> String.format(Locale.US, "%02d:%02d", elapsedSec / 60, elapsedSec % 60)
                        CallState.ENDED -> "Call ended (${session.endedReason?.name ?: ""})"
                        CallState.IDLE -> ""
                    }
                    Text(text = subtitle, color = Color(0xFF94A3B8), fontSize = 14.sp)
                }
            } else {
                Spacer(modifier = Modifier.height(1.dp))
            }

            // Peer Video Upgrade Request Banner
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (session.peerVideoUpgradeRequested) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = LanLinkColors.CardDark),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "${session.peerDisplayName} wants to switch to Video",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = { onIntent(CallIntent.AcceptVideoUpgrade) },
                                    colors = ButtonDefaults.buttonColors(containerColor = LanLinkColors.EmeraldOnline)
                                ) {
                                    Text("Switch to Video")
                                }
                                OutlinedButton(onClick = { onIntent(CallIntent.RejectVideoUpgrade) }) {
                                    Text("Keep Audio", color = Color.White)
                                }
                            }
                        }
                    }
                }

                // Controls Row
                if (session.state == CallState.INCOMING_RINGING) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(48.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CallActionCircle(
                            icon = Icons.Default.CallEnd,
                            bg = LanLinkColors.RoseDanger,
                            contentDescription = "Decline",
                            onClick = { onIntent(CallIntent.DeclineCall) }
                        )
                        CallActionCircle(
                            icon = Icons.Default.Call,
                            bg = LanLinkColors.EmeraldOnline,
                            contentDescription = "Accept",
                            onClick = { onIntent(CallIntent.AcceptCall) }
                        )
                    }
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CallActionCircle(
                            icon = if (session.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                            bg = if (session.isMuted) Color.White else LanLinkColors.ElevatedDark,
                            tint = if (session.isMuted) Color.Black else Color.White,
                            contentDescription = "Mute",
                            onClick = { onIntent(CallIntent.ToggleMute) }
                        )

                        val nextRoute = cycleAudioRoute(session.audioRoute, session.availableAudioRoutes)
                        val routeIcon = when (session.audioRoute) {
                            AudioRoute.SPEAKER -> Icons.Default.VolumeUp
                            AudioRoute.BLUETOOTH -> Icons.Default.BluetoothAudio
                            AudioRoute.WIRED_HEADSET -> Icons.Default.Headset
                            AudioRoute.EARPIECE -> Icons.Default.PhoneInTalk
                        }
                        CallActionCircle(
                            icon = routeIcon,
                            bg = if (session.audioRoute != AudioRoute.EARPIECE) LanLinkColors.SkyPrimary else LanLinkColors.ElevatedDark,
                            contentDescription = "Audio Route",
                            onClick = { onIntent(CallIntent.SelectAudioRoute(nextRoute)) }
                        )

                        if (session.callType == CallType.VIDEO) {
                            CallActionCircle(
                                icon = if (session.isCameraEnabled) Icons.Default.Videocam else Icons.Default.VideocamOff,
                                bg = if (!session.isCameraEnabled) Color.White else LanLinkColors.ElevatedDark,
                                tint = if (!session.isCameraEnabled) Color.Black else Color.White,
                                contentDescription = "Toggle Camera",
                                onClick = { onIntent(CallIntent.ToggleCamera) }
                            )
                            CallActionCircle(
                                icon = Icons.Default.Cameraswitch,
                                bg = LanLinkColors.ElevatedDark,
                                contentDescription = "Flip Camera",
                                onClick = { onIntent(CallIntent.FlipCamera) }
                            )
                        } else if (session.state == CallState.CONNECTED) {
                            CallActionCircle(
                                icon = Icons.Default.Videocam,
                                bg = LanLinkColors.ElevatedDark,
                                contentDescription = "Upgrade to Video",
                                onClick = { onIntent(CallIntent.RequestVideoUpgrade) }
                            )
                        }

                        CallActionCircle(
                            icon = Icons.Default.CallEnd,
                            bg = LanLinkColors.RoseDanger,
                            contentDescription = "Hang Up",
                            onClick = { onIntent(CallIntent.Hangup) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CallActionCircle(
    icon: ImageVector,
    bg: Color,
    tint: Color = Color.White,
    contentDescription: String,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(bg)
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(26.dp))
    }
}

private fun cycleAudioRoute(current: AudioRoute, available: Set<AudioRoute>): AudioRoute {
    val ordered = listOf(
        AudioRoute.EARPIECE,
        AudioRoute.SPEAKER,
        AudioRoute.BLUETOOTH,
        AudioRoute.WIRED_HEADSET
    ).filter { it in available }
    if (ordered.isEmpty()) return AudioRoute.SPEAKER
    val idx = ordered.indexOf(current)
    return ordered[(idx + 1) % ordered.size]
}

private fun mutableStateOfRenderer() = androidx.compose.runtime.mutableStateOf<SurfaceViewRenderer?>(null)
