package com.lanlink.ui.screens

import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.CallType
import com.lanlink.domain.model.ChatMessage
import com.lanlink.domain.model.MessageStatus
import com.lanlink.domain.model.MessageType
import com.lanlink.domain.model.TransferProgress
import com.lanlink.domain.model.TransferState
import com.lanlink.network.media.CircularVideoNoteEngine
import com.lanlink.ui.components.PeerAvatar
import com.lanlink.ui.theme.LanLinkColors
import com.lanlink.ui.viewmodel.ChatIntent
import com.lanlink.ui.viewmodel.ChatViewModel
import java.util.Locale

@Composable
fun ChatThreadScreen(
    viewModel: ChatViewModel,
    circularVideoNoteEngine: CircularVideoNoteEngine,
    onBack: () -> Unit,
    onPickFile: () -> Unit,
    onRequestAudioPermission: () -> Boolean,
    onRequestVideoPermission: () -> Boolean,
    onStartCall: (CallType) -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var showVideoRecorderDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Thread Top Bar
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                PeerAvatar(
                    initials = state.peer?.initials ?: "??",
                    colorPreset = state.peer?.avatarColor ?: AvatarColorPreset.SKY_INDIGO,
                    size = 38.dp,
                    isOnline = state.peer?.isOnline ?: false
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.peer?.displayName ?: "LAN Peer",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1
                    )
                    Text(
                        text = when {
                            state.isPeerTyping -> "typing..."
                            state.peer?.isOnline == true -> "Online • ${state.peer?.ipAddress}"
                            else -> "Offline • Messages will queue"
                        },
                        fontSize = 11.sp,
                        color = when {
                            state.isPeerTyping -> LanLinkColors.SkyPrimary
                            state.peer?.isOnline == true -> LanLinkColors.EmeraldOnline
                            else -> LanLinkColors.AmberWarning
                        }
                    )
                }
                IconButton(
                    onClick = { onStartCall(CallType.VOICE) },
                    enabled = state.peer?.hasReachableEndpoint == true
                ) {
                    Icon(Icons.Default.Call, contentDescription = "Voice Call", tint = LanLinkColors.EmeraldOnline)
                }
                IconButton(
                    onClick = { onStartCall(CallType.VIDEO) },
                    enabled = state.peer?.hasReachableEndpoint == true
                ) {
                    Icon(Icons.Default.Videocam, contentDescription = "Video Call", tint = LanLinkColors.SkyPrimary)
                }
            }
        }

        // Messages List
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(state.messages, key = { it.messageId }) { message ->
                val transfer = message.attachment?.transferId?.let { state.transfersById[it] }
                MessageBubbleRow(
                    message = message,
                    transfer = transfer,
                    isVoicePlaying = state.voicePlayback.playingMessageId == message.messageId &&
                        state.voicePlayback.isPlaying,
                    voiceProgress = if (state.voicePlayback.playingMessageId == message.messageId) {
                        state.voicePlayback.progressFraction
                    } else 0f,
                    videoProgress = if (state.videoPlayback.playingMessageId == message.messageId) {
                        state.videoPlayback.progressFraction
                    } else 0f,
                    onToggleVoicePlay = { path ->
                        viewModel.dispatch(ChatIntent.ToggleVoicePlayback(message.messageId, path))
                    },
                    onReact = { emoji ->
                        viewModel.dispatch(ChatIntent.ReactToMessage(message.messageId, emoji))
                    },
                    onAcceptTransfer = { id -> viewModel.dispatch(ChatIntent.AcceptTransfer(id)) },
                    onDeclineTransfer = { id -> viewModel.dispatch(ChatIntent.DeclineTransfer(id)) },
                    onCancelTransfer = { id -> viewModel.dispatch(ChatIntent.CancelTransfer(id)) },
                    onRetryTransfer = { id -> viewModel.dispatch(ChatIntent.RetryTransfer(id)) }
                )
            }
        }

        // Voice Recording Banner (if recording)
        if (state.voiceRecording.isRecording) {
            Surface(color = LanLinkColors.RoseDanger.copy(alpha = 0.14f)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(LanLinkColors.RoseDanger)
                        )
                        Text(
                            text = "Recording Voice Note • ${formatDuration(state.voiceRecording.elapsedMs)}",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = LanLinkColors.RoseDanger
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        IconButton(onClick = { viewModel.dispatch(ChatIntent.CancelVoiceNote) }) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel", tint = MaterialTheme.colorScheme.onSurface)
                        }
                        IconButton(onClick = { viewModel.dispatch(ChatIntent.StopAndSendVoiceNote) }) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send Voice Note", tint = LanLinkColors.SkyPrimary)
                        }
                    }
                }
            }
        }

        // Composer Bar
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onPickFile) {
                    Icon(Icons.Default.AttachFile, contentDescription = "Send File")
                }
                OutlinedTextField(
                    value = state.composerText,
                    onValueChange = { viewModel.dispatch(ChatIntent.UpdateComposer(it)) },
                    placeholder = { Text("Message over LAN...", fontSize = 13.sp) },
                    maxLines = 4,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.weight(1f)
                )
                if (state.composerText.isNotBlank()) {
                    IconButton(onClick = { viewModel.dispatch(ChatIntent.SendText()) }) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send",
                            tint = LanLinkColors.SkyPrimary
                        )
                    }
                } else {
                    IconButton(onClick = {
                        if (onRequestAudioPermission()) {
                            if (state.voiceRecording.isRecording) {
                                viewModel.dispatch(ChatIntent.StopAndSendVoiceNote)
                            } else {
                                viewModel.dispatch(ChatIntent.StartVoiceNote)
                            }
                        }
                    }) {
                        Icon(
                            if (state.voiceRecording.isRecording) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = "Voice Note",
                            tint = if (state.voiceRecording.isRecording) LanLinkColors.RoseDanger else LanLinkColors.SkyPrimary
                        )
                    }
                    IconButton(onClick = {
                        if (onRequestVideoPermission()) {
                            showVideoRecorderDialog = true
                        }
                    }) {
                        Icon(
                            Icons.Default.Videocam,
                            contentDescription = "Circular Video Note",
                            tint = LanLinkColors.EmeraldOnline
                        )
                    }
                }
            }
        }
    }

    if (showVideoRecorderDialog) {
        CircularVideoRecorderDialog(
            engine = circularVideoNoteEngine,
            isRecording = state.videoRecording.isRecording,
            elapsedMs = state.videoRecording.elapsedMs,
            progressFraction = state.videoRecording.progressFraction,
            onStart = { viewModel.dispatch(ChatIntent.StartCircularVideoNote) },
            onStopAndSend = {
                viewModel.dispatch(ChatIntent.StopCircularVideoNote)
                showVideoRecorderDialog = false
            },
            onFlip = { viewModel.dispatch(ChatIntent.FlipCircularVideoCamera) },
            onDismiss = {
                viewModel.dispatch(ChatIntent.CancelCircularVideoNote)
                showVideoRecorderDialog = false
            }
        )
    }
}

@Composable
private fun MessageBubbleRow(
    message: ChatMessage,
    transfer: TransferProgress?,
    isVoicePlaying: Boolean,
    voiceProgress: Float,
    videoProgress: Float,
    onToggleVoicePlay: (String) -> Unit,
    onReact: (String) -> Unit,
    onAcceptTransfer: (String) -> Unit,
    onDeclineTransfer: (String) -> Unit,
    onCancelTransfer: (String) -> Unit,
    onRetryTransfer: (String) -> Unit
) {
    val alignment = if (message.isOutgoing) Alignment.End else Alignment.Start
    val bubbleColor = if (message.isOutgoing) {
        LanLinkColors.BlueAccent
    } else {
        MaterialTheme.colorScheme.surface
    }
    val textColor = if (message.isOutgoing) Color.White else MaterialTheme.colorScheme.onSurface

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = alignment
    ) {
        Card(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (message.isOutgoing) 18.dp else 4.dp,
                bottomEnd = if (message.isOutgoing) 4.dp else 18.dp
            ),
            colors = CardDefaults.cardColors(containerColor = bubbleColor),
            modifier = Modifier.widthIn(max = 290.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (message.type) {
                    MessageType.TEXT -> {
                        Text(
                            text = message.textContent.orEmpty(),
                            color = textColor,
                            fontSize = 14.sp
                        )
                    }

                    MessageType.VOICE_NOTE -> {
                        val bars = message.voiceNote?.waveform ?: List(24) { 0.4f }
                        val localPath = message.attachment?.localFileUri ?: transfer?.localUri
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            IconButton(
                                onClick = { if (localPath != null) onToggleVoicePlay(localPath) },
                                enabled = localPath != null,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    if (isVoicePlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = "Play Voice Note",
                                    tint = textColor
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(26.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                bars.take(24).forEachIndexed { idx, amp ->
                                    val barFraction = idx.toFloat() / 24f
                                    val active = barFraction <= voiceProgress && voiceProgress > 0f
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height((amp.coerceIn(0.15f, 1f) * 24f).dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(
                                                if (active) LanLinkColors.EmeraldOnline else textColor.copy(alpha = 0.65f)
                                            )
                                    )
                                }
                            }
                            Text(
                                text = formatDuration(message.voiceNote?.durationMs ?: 0L),
                                color = textColor.copy(alpha = 0.85f),
                                fontSize = 11.sp
                            )
                        }
                        if (transfer != null && transfer.state != TransferState.COMPLETED) {
                            TransferControlsBlock(
                                transfer = transfer,
                                textColor = textColor,
                                onAccept = onAcceptTransfer,
                                onDecline = onDeclineTransfer,
                                onCancel = onCancelTransfer,
                                onRetry = onRetryTransfer
                            )
                        }
                    }

                    MessageType.CIRCULAR_VIDEO_NOTE -> {
                        Box(
                            modifier = Modifier
                                .size(150.dp)
                                .align(Alignment.CenterHorizontally),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(138.dp)
                                    .clip(CircleShape)
                                    .background(LanLinkColors.ElevatedDark),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        Icons.Default.Videocam,
                                        contentDescription = null,
                                        tint = LanLinkColors.SkyPrimary,
                                        modifier = Modifier.size(32.dp)
                                    )
                                    Text(
                                        text = formatDuration(message.videoNote?.durationMs ?: 0L),
                                        color = Color.White,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                drawArc(
                                    color = LanLinkColors.SkyPrimary,
                                    startAngle = -90f,
                                    sweepAngle = (videoProgress.coerceIn(0.05f, 1f)) * 360f,
                                    useCenter = false,
                                    style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                                )
                            }
                        }
                        if (transfer != null && transfer.state != TransferState.COMPLETED) {
                            TransferControlsBlock(
                                transfer = transfer,
                                textColor = textColor,
                                onAccept = onAcceptTransfer,
                                onDecline = onDeclineTransfer,
                                onCancel = onCancelTransfer,
                                onRetry = onRetryTransfer
                            )
                        }
                    }

                    MessageType.FILE, MessageType.IMAGE, MessageType.VIDEO -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.InsertDriveFile, contentDescription = null, tint = textColor)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = message.attachment?.fileName ?: "File",
                                    color = textColor,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = formatBytes(message.attachment?.fileSizeBytes ?: 0L),
                                    color = textColor.copy(alpha = 0.75f),
                                    fontSize = 11.sp
                                )
                            }
                        }
                        if (transfer != null) {
                            TransferControlsBlock(
                                transfer = transfer,
                                textColor = textColor,
                                onAccept = onAcceptTransfer,
                                onDecline = onDeclineTransfer,
                                onCancel = onCancelTransfer,
                                onRetry = onRetryTransfer
                            )
                        }
                    }
                }

                // Footer row: quick reaction & delivery status icon
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (message.reactions.isNotEmpty()) {
                        Text(
                            text = message.reactions.joinToString(" ") { it.emoji },
                            fontSize = 12.sp
                        )
                    } else {
                        Text(
                            text = "👍",
                            fontSize = 11.sp,
                            color = textColor.copy(alpha = 0.45f),
                            modifier = Modifier.clickable { onReact("👍") }
                        )
                    }
                    if (message.isOutgoing) {
                        StatusIcon(status = message.status, tint = textColor.copy(alpha = 0.85f))
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferControlsBlock(
    transfer: TransferProgress,
    textColor: Color,
    onAccept: (String) -> Unit,
    onDecline: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (transfer.state == TransferState.TRANSFERRING || transfer.state == TransferState.VERIFYING_HASH) {
            LinearProgressIndicator(
                progress = { transfer.progressFraction },
                modifier = Modifier.fillMaxWidth(),
                color = LanLinkColors.EmeraldOnline
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (transfer.state == TransferState.VERIFYING_HASH) {
                        "Verifying SHA-256..."
                    } else {
                        String.format(Locale.US, "%.1f MB/s • %d%%", transfer.speedMBps, (transfer.progressFraction * 100).toInt())
                    },
                    color = textColor.copy(alpha = 0.85f),
                    fontSize = 11.sp
                )
                IconButton(onClick = { onCancel(transfer.transferId) }, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.Cancel, contentDescription = "Cancel", tint = textColor, modifier = Modifier.size(16.dp))
                }
            }
        } else if (transfer.state == TransferState.PENDING_APPROVAL) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onAccept(transfer.transferId) },
                    colors = ButtonDefaults.buttonColors(containerColor = LanLinkColors.EmeraldOnline),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text("Accept", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = { onDecline(transfer.transferId) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text("Decline", fontSize = 11.sp, color = textColor)
                }
            }
        } else if (transfer.state == TransferState.PAUSED_OFFLINE || transfer.state == TransferState.FAILED) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = transfer.errorReason ?: transfer.state.name,
                    color = LanLinkColors.AmberWarning,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { onRetry(transfer.transferId) }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Refresh, contentDescription = "Retry", tint = textColor, modifier = Modifier.size(18.dp))
                }
            }
        } else {
            Text(
                text = when (transfer.state) {
                    TransferState.COMPLETED -> "Verified SHA-256 • Saved locally"
                    TransferState.QUEUED -> "Queued for peer"
                    TransferState.CANCELLED -> "Cancelled"
                    else -> transfer.state.name
                },
                color = textColor.copy(alpha = 0.8f),
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun StatusIcon(status: MessageStatus, tint: Color) {
    val icon = when (status) {
        MessageStatus.QUEUED, MessageStatus.SENDING -> Icons.Default.Schedule
        MessageStatus.SENT -> Icons.Default.Check
        MessageStatus.DELIVERED, MessageStatus.READ -> Icons.Default.DoneAll
        MessageStatus.FAILED -> Icons.Default.ErrorOutline
    }
    val resolvedTint = when (status) {
        MessageStatus.READ -> LanLinkColors.EmeraldOnline
        MessageStatus.QUEUED -> LanLinkColors.AmberWarning
        MessageStatus.FAILED -> LanLinkColors.RoseDanger
        else -> tint
    }
    Icon(icon, contentDescription = status.name, tint = resolvedTint, modifier = Modifier.size(14.dp))
}

@Composable
private fun CircularVideoRecorderDialog(
    engine: CircularVideoNoteEngine,
    isRecording: Boolean,
    elapsedMs: Long,
    progressFraction: Float,
    onStart: () -> Unit,
    onStopAndSend: () -> Unit,
    onFlip: () -> Unit,
    onDismiss: () -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(Unit) {
        onDispose { engine.unbindCamera() }
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("Circular Video Note (1:1)", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Box(
                    modifier = Modifier.size(230.dp),
                    contentAlignment = Alignment.Center
                ) {
                    AndroidView(
                        factory = { ctx ->
                            PreviewView(ctx).apply {
                                scaleType = PreviewView.ScaleType.FILL_CENTER
                                engine.bindCamera(lifecycleOwner, surfaceProvider)
                            }
                        },
                        modifier = Modifier
                            .size(214.dp)
                            .clip(CircleShape)
                    )
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawArc(
                            color = if (isRecording) LanLinkColors.RoseDanger else LanLinkColors.SkyPrimary,
                            startAngle = -90f,
                            sweepAngle = (if (isRecording) progressFraction else 1f) * 360f,
                            useCenter = false,
                            style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }
                }
                Text(
                    text = if (isRecording) formatDuration(elapsedMs) else "Tap Record to capture",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Cancel")
                    }
                    Button(
                        onClick = if (isRecording) onStopAndSend else onStart,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isRecording) LanLinkColors.RoseDanger else LanLinkColors.SkyPrimary
                        ),
                        shape = CircleShape
                    ) {
                        Text(if (isRecording) "Stop & Send" else "Record")
                    }
                    IconButton(onClick = onFlip, enabled = !isRecording) {
                        Icon(Icons.Default.Cameraswitch, contentDescription = "Flip Camera")
                    }
                }
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60
    val sec = totalSec % 60
    return String.format(Locale.US, "%d:%02d", min, sec)
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
