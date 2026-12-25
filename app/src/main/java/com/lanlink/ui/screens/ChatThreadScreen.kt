package com.lanlink.ui.screens

import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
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
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.domain.model.TransferProgress
import com.lanlink.domain.model.TransferState
import com.lanlink.network.media.CircularVideoNoteEngine
import com.lanlink.ui.components.PeerAvatar
import com.lanlink.ui.components.skyOutlinedFieldColors
import com.lanlink.ui.theme.LanLinkColors
import com.lanlink.ui.viewmodel.ChatEffect
import com.lanlink.ui.viewmodel.ChatIntent
import com.lanlink.ui.viewmodel.ChatViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class MediaPreviewModalData(
    val title: String,
    val meta: String,
    val localPathOrUri: String?,
    val mimeType: String,
    val icon: ImageVector
)

@Composable
fun ChatThreadScreen(
    viewModel: ChatViewModel,
    circularVideoNoteEngine: CircularVideoNoteEngine,
    onBack: () -> Unit,
    onPickPhoto: () -> Unit,
    onPickVideo: () -> Unit,
    onPickDocument: () -> Unit,
    onRequestAudioPermission: () -> Boolean,
    onRequestVideoPermission: () -> Boolean,
    onStartCall: (CallType) -> Unit,
    onShowToast: (String) -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    var showAttachmentDrawer by remember { mutableStateOf(false) }
    var originalQualityChecked by remember { mutableStateOf(true) }
    var videoNoteMode by remember { mutableStateOf(false) }
    var showVideoRecorderDialog by remember { mutableStateOf(false) }
    var previewModal by remember { mutableStateOf<MediaPreviewModalData?>(null) }

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is ChatEffect.ShowMessage -> onShowToast(effect.message)
                ChatEffect.CloseThread -> onBack()
            }
        }
    }

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    val isPeerOnline = state.isWifiConnected && state.peer?.isOnline == true
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            // Chat Top Bar
            Surface(color = MaterialTheme.colorScheme.surface) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                        PeerAvatar(
                            initials = state.peer?.initials ?: "??",
                            colorPreset = state.peer?.avatarColor ?: AvatarColorPreset.SKY_INDIGO,
                            size = 40.dp,
                            isOnline = isPeerOnline
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.peer?.displayName ?: "LAN Peer",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    state.isPeerTyping -> "typing..."
                                    isPeerOnline -> "On ${state.localSsid} • LAN"
                                    else -> "Not on this network"
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = when {
                                    state.isPeerTyping -> LanLinkColors.SkyPrimary
                                    isPeerOnline -> LanLinkColors.EmeraldOnline
                                    else -> LanLinkColors.AmberWarning
                                }
                            )
                        }
                        IconButton(
                            onClick = { onStartCall(CallType.VOICE) },
                            enabled = isPeerOnline
                        ) {
                            Icon(
                                Icons.Rounded.Call,
                                contentDescription = "Voice Call",
                                tint = if (isPeerOnline) MaterialTheme.colorScheme.onSurface else Color.Gray
                            )
                        }
                        IconButton(
                            onClick = { onStartCall(CallType.VIDEO) },
                            enabled = isPeerOnline
                        ) {
                            Icon(
                                Icons.Rounded.Videocam,
                                contentDescription = "Video Call",
                                tint = if (isPeerOnline) LanLinkColors.SkyPrimary else Color.Gray
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                }
            }

            // First-Contact Trust / Block Banner (NEW peers)
            if (state.peer?.trustState == PeerTrustState.NEW) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(LanLinkColors.SkyPrimary.copy(alpha = 0.1f))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "New peer on this LAN. Trust to auto-accept files?",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = LanLinkColors.SkyPrimary,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = { viewModel.dispatch(ChatIntent.TrustPeer) },
                            colors = ButtonDefaults.buttonColors(containerColor = LanLinkColors.SkyPrimary),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Text("Trust", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = LanLinkColors.RoseDanger.copy(alpha = 0.15f),
                            modifier = Modifier.clickable { viewModel.dispatch(ChatIntent.BlockPeer) }
                        ) {
                            Text(
                                text = "Block",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = LanLinkColors.RoseDanger,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }

            // Offline Peer Queue Notice Banner
            if (!isPeerOnline) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(LanLinkColors.AmberWarning.copy(alpha = 0.12f))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Peer isn't on this Wi-Fi right now — new messages will queue and auto-send on reconnect.",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = LanLinkColors.AmberWarning
                    )
                }
            }

            // Message Thread
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(state.messages, key = { it.messageId }) { message ->
                    val transfer = message.attachment?.transferId?.let { state.transfersById[it] }
                    MessageBubbleRow(
                        message = message,
                        timeText = timeFmt.format(Date(message.createdAtMs)),
                        readReceiptsEnabled = state.readReceiptsEnabled,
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
                        onOpenMediaPreview = { data -> previewModal = data },
                        onAcceptTransfer = { id -> viewModel.dispatch(ChatIntent.AcceptTransfer(id)) },
                        onDeclineTransfer = { id -> viewModel.dispatch(ChatIntent.DeclineTransfer(id)) },
                        onCancelTransfer = { id -> viewModel.dispatch(ChatIntent.CancelTransfer(id)) },
                        onRetryTransfer = { id -> viewModel.dispatch(ChatIntent.RetryTransfer(id)) }
                    )
                }
            }

            // Expandable 4-Tile Direct LAN Attachment Drawer
            if (showAttachmentDrawer) {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "DIRECT LAN TRANSFER",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.clickable { originalQualityChecked = !originalQualityChecked }
                            ) {
                                Checkbox(
                                    checked = originalQualityChecked,
                                    onCheckedChange = { originalQualityChecked = it },
                                    colors = CheckboxDefaults.colors(checkedColor = LanLinkColors.EmeraldOnline),
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Original Quality",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = LanLinkColors.EmeraldOnline
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AttachmentTile(
                                label = "Photo",
                                icon = Icons.Rounded.Image,
                                accent = LanLinkColors.SkyPrimary,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    showAttachmentDrawer = false
                                    onPickPhoto()
                                }
                            )
                            AttachmentTile(
                                label = "Video",
                                icon = Icons.Rounded.Movie,
                                accent = LanLinkColors.PurpleAccent,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    showAttachmentDrawer = false
                                    onPickVideo()
                                }
                            )
                            AttachmentTile(
                                label = "Graphics",
                                icon = Icons.Rounded.Palette,
                                accent = LanLinkColors.RoseDanger,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    showAttachmentDrawer = false
                                    onPickDocument()
                                }
                            )
                            AttachmentTile(
                                label = "Files",
                                icon = Icons.Rounded.Description,
                                accent = LanLinkColors.AmberWarning,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    showAttachmentDrawer = false
                                    onPickDocument()
                                }
                            )
                        }
                    }
                }
            }

            // Voice Note Recording Bar
            if (state.voiceRecording.isRecording) {
                Surface(color = LanLinkColors.RoseDanger.copy(alpha = 0.12f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(LanLinkColors.RoseDanger)
                            )
                            Column {
                                Text(
                                    text = "Recording Voice Note",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = LanLinkColors.RoseDanger
                                )
                                Text(
                                    text = formatDuration(state.voiceRecording.elapsedMs),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { viewModel.dispatch(ChatIntent.CancelVoiceNote) },
                                shape = RoundedCornerShape(16.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Text("Cancel", fontSize = 12.sp)
                            }
                            Button(
                                onClick = { viewModel.dispatch(ChatIntent.StopAndSendVoiceNote) },
                                colors = ButtonDefaults.buttonColors(containerColor = LanLinkColors.SkyPrimary),
                                shape = RoundedCornerShape(16.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
                            ) {
                                Text("Send", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Composer Bar (Attach + Outlined Sky Input + VID/MIC Badge + Primary Action Circle)
            Surface(color = MaterialTheme.colorScheme.surface) {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .size(40.dp)
                                .clickable { showAttachmentDrawer = !showAttachmentDrawer }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (showAttachmentDrawer) Icons.Rounded.Close else Icons.Rounded.Add,
                                    contentDescription = "Attach",
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        OutlinedTextField(
                            value = state.composerText,
                            onValueChange = { viewModel.dispatch(ChatIntent.UpdateComposer(it)) },
                            placeholder = { Text("Message over LAN...", fontSize = 12.sp) },
                            maxLines = 4,
                            shape = RoundedCornerShape(24.dp),
                            colors = skyOutlinedFieldColors(),
                            modifier = Modifier.weight(1f)
                        )

                        // VID / MIC Mode Switcher Badge
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.clickable {
                                videoNoteMode = !videoNoteMode
                                onShowToast(if (videoNoteMode) "Circular Video Note mode" else "Voice Note mode")
                            }
                        ) {
                            Text(
                                text = if (videoNoteMode) "MIC" else "VID",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }

                        val hasText = state.composerText.isNotBlank()
                        Surface(
                            shape = CircleShape,
                            color = LanLinkColors.SkyPrimary,
                            modifier = Modifier
                                .size(40.dp)
                                .clickable {
                                    when {
                                        hasText -> viewModel.dispatch(ChatIntent.SendText())
                                        videoNoteMode -> {
                                            if (onRequestVideoPermission()) {
                                                showVideoRecorderDialog = true
                                            }
                                        }
                                        else -> {
                                            if (onRequestAudioPermission()) {
                                                if (state.voiceRecording.isRecording) {
                                                    viewModel.dispatch(ChatIntent.StopAndSendVoiceNote)
                                                } else {
                                                    viewModel.dispatch(ChatIntent.StartVoiceNote)
                                                }
                                            }
                                        }
                                    }
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = when {
                                        hasText -> Icons.AutoMirrored.Rounded.Send
                                        videoNoteMode -> Icons.Rounded.Videocam
                                        else -> Icons.Rounded.Mic
                                    },
                                    contentDescription = "Primary Action",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Full-Screen Media / Graphic Preview Modal
        val activePreview = previewModal
        if (activePreview != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.92f))
                    .padding(20.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(activePreview.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(activePreview.meta, color = Color(0xFF94A3B8), fontSize = 11.sp)
                        }
                        Surface(
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.12f),
                            modifier = Modifier
                                .size(36.dp)
                                .clickable { previewModal = null }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                    }

                    Card(
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF111C2D)),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.15f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(76.dp)
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(Color.White.copy(alpha = 0.1f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(activePreview.icon, contentDescription = null, tint = LanLinkColors.SkyLight, modifier = Modifier.size(40.dp))
                            }
                            Text(
                                text = "Original-quality file transferred directly over local Wi-Fi LAN with SHA-256 verification.",
                                color = Color(0xFFCBD5E1),
                                fontSize = 12.sp
                            )
                        }
                    }

                    Button(
                        onClick = {
                            val src = activePreview.localPathOrUri
                            if (src != null) {
                                viewModel.dispatch(
                                    ChatIntent.SaveMediaToDevice(
                                        sourcePathOrUri = src,
                                        fileName = activePreview.title,
                                        mimeType = activePreview.mimeType
                                    )
                                )
                            } else {
                                onShowToast("File download is still in progress")
                            }
                            previewModal = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = LanLinkColors.SkyPrimary),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(19.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Save to Device Gallery / Downloads", fontWeight = FontWeight.Bold, fontSize = 13.sp)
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
private fun AttachmentTile(
    label: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.size(20.dp))
            }
            Text(label, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun MessageBubbleRow(
    message: ChatMessage,
    timeText: String,
    readReceiptsEnabled: Boolean,
    transfer: TransferProgress?,
    isVoicePlaying: Boolean,
    voiceProgress: Float,
    videoProgress: Float,
    onToggleVoicePlay: (String) -> Unit,
    onOpenMediaPreview: (MediaPreviewModalData) -> Unit,
    onAcceptTransfer: (String) -> Unit,
    onDeclineTransfer: (String) -> Unit,
    onCancelTransfer: (String) -> Unit,
    onRetryTransfer: (String) -> Unit
) {
    val alignment = if (message.isOutgoing) Alignment.End else Alignment.Start
    val bubbleColor = if (message.isOutgoing) LanLinkColors.SkyPrimary else MaterialTheme.colorScheme.surface
    val textColor = if (message.isOutgoing) Color.White else MaterialTheme.colorScheme.onSurface

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = alignment
    ) {
        if (message.type == MessageType.CIRCULAR_VIDEO_NOTE) {
            // Standalone circular 1:1 video note with radial progress ring
            Box(
                modifier = Modifier.size(144.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(134.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF152840)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Circular Video Note",
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = formatDuration(message.videoNote?.durationMs ?: 0L),
                            color = Color.White,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawArc(
                        color = Color.White.copy(alpha = 0.2f),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = Stroke(width = 4.dp.toPx())
                    )
                    drawArc(
                        color = LanLinkColors.SkyLight,
                        startAngle = -90f,
                        sweepAngle = (if (videoProgress > 0f) videoProgress else 1f) * 360f,
                        useCenter = false,
                        style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp)
            ) {
                Text("Circular Video Note • $timeText", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (message.isOutgoing) {
                    StatusIcon(message.status, readReceiptsEnabled, MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            return
        }

        Card(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (message.isOutgoing) 18.dp else 6.dp,
                bottomEnd = if (message.isOutgoing) 6.dp else 18.dp
            ),
            colors = CardDefaults.cardColors(containerColor = bubbleColor),
            border = if (message.isOutgoing) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier
                .widthIn(max = 290.dp)
                .then(
                    if (message.type == MessageType.FILE || message.type == MessageType.IMAGE || message.type == MessageType.VIDEO) {
                        Modifier.clickable {
                            val att = message.attachment
                            if (att != null) {
                                val icon = when (message.type) {
                                    MessageType.IMAGE -> Icons.Rounded.Image
                                    MessageType.VIDEO -> Icons.Rounded.Movie
                                    else -> Icons.AutoMirrored.Rounded.InsertDriveFile
                                }
                                onOpenMediaPreview(
                                    MediaPreviewModalData(
                                        title = att.fileName,
                                        meta = "Original Quality • ${formatBytes(att.fileSizeBytes)} • LAN",
                                        localPathOrUri = att.localFileUri ?: transfer?.localUri,
                                        mimeType = att.mimeType,
                                        icon = icon
                                    )
                                )
                            }
                        }
                    } else Modifier
                )
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (message.type) {
                    MessageType.TEXT -> {
                        Text(text = message.textContent.orEmpty(), color = textColor, fontSize = 13.sp)
                    }

                    MessageType.VOICE_NOTE -> {
                        val bars = message.voiceNote?.waveform ?: List(16) { 0.45f }
                        val localPath = message.attachment?.localFileUri ?: transfer?.localUri
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = if (message.isOutgoing) Color.White.copy(alpha = 0.2f) else LanLinkColors.SkyPrimary,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clickable(enabled = localPath != null) {
                                        if (localPath != null) onToggleVoicePlay(localPath)
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isVoicePlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = "Play Voice Note",
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(26.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                bars.take(18).forEachIndexed { idx, amp ->
                                    val barFraction = idx.toFloat() / 18f
                                    val active = barFraction <= voiceProgress && voiceProgress > 0f
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height((amp.coerceIn(0.18f, 1f) * 24f).dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(
                                                if (active) LanLinkColors.EmeraldOnline else textColor.copy(alpha = 0.75f)
                                            )
                                    )
                                }
                            }
                            Text(
                                text = formatDuration(message.voiceNote?.durationMs ?: 0L),
                                color = textColor.copy(alpha = 0.9f),
                                fontFamily = FontFamily.Monospace,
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

                    MessageType.FILE, MessageType.IMAGE, MessageType.VIDEO -> {
                        val icon = when (message.type) {
                            MessageType.IMAGE -> Icons.Rounded.Image
                            MessageType.VIDEO -> Icons.Rounded.Movie
                            else -> Icons.AutoMirrored.Rounded.InsertDriveFile
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (message.isOutgoing) Color.White.copy(alpha = 0.2f)
                                        else LanLinkColors.SkyPrimary.copy(alpha = 0.15f)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = if (message.isOutgoing) Color.White else LanLinkColors.SkyPrimary,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = message.attachment?.fileName ?: "File",
                                    color = textColor,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Original • ${formatBytes(message.attachment?.fileSizeBytes ?: 0L)}",
                                    color = textColor.copy(alpha = 0.78f),
                                    fontSize = 10.sp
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

                    else -> Unit
                }

                // Footer timestamp + delivery status tick
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = timeText,
                        fontSize = 10.sp,
                        color = textColor.copy(alpha = 0.72f)
                    )
                    if (message.isOutgoing) {
                        Spacer(modifier = Modifier.width(4.dp))
                        StatusIcon(message.status, readReceiptsEnabled, textColor.copy(alpha = 0.85f))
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
        when (transfer.state) {
            TransferState.TRANSFERRING, TransferState.VERIFYING_HASH -> {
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
                        fontFamily = FontFamily.Monospace,
                        color = textColor.copy(alpha = 0.85f),
                        fontSize = 10.sp
                    )
                    IconButton(onClick = { onCancel(transfer.transferId) }, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Rounded.Cancel, contentDescription = "Cancel", tint = textColor, modifier = Modifier.size(16.dp))
                    }
                }
            }
            TransferState.PENDING_APPROVAL -> {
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
            }
            TransferState.PAUSED_OFFLINE, TransferState.FAILED -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = transfer.errorReason ?: transfer.state.name,
                        color = LanLinkColors.AmberWarning,
                        fontSize = 10.sp,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { onRetry(transfer.transferId) }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Retry", tint = textColor, modifier = Modifier.size(18.dp))
                    }
                }
            }
            else -> {
                Text(
                    text = when (transfer.state) {
                        TransferState.COMPLETED -> "Direct LAN • Verified SHA-256"
                        TransferState.QUEUED -> "Queued for peer"
                        TransferState.CANCELLED -> "Cancelled"
                        else -> transfer.state.name
                    },
                    fontFamily = FontFamily.Monospace,
                    color = textColor.copy(alpha = 0.78f),
                    fontSize = 10.sp
                )
            }
        }
    }
}

@Composable
private fun StatusIcon(status: MessageStatus, readReceiptsEnabled: Boolean, tint: Color) {
    val icon = when (status) {
        MessageStatus.QUEUED, MessageStatus.SENDING -> Icons.Rounded.Schedule
        MessageStatus.SENT -> Icons.Rounded.Check
        MessageStatus.DELIVERED -> Icons.Rounded.DoneAll
        MessageStatus.READ -> if (readReceiptsEnabled) Icons.Rounded.DoneAll else Icons.Rounded.Check
        MessageStatus.FAILED -> Icons.Rounded.ErrorOutline
    }
    val resolvedTint = when (status) {
        MessageStatus.READ -> if (readReceiptsEnabled) Color(0xFFBAE6FD) else tint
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
                        Icon(Icons.Rounded.Close, contentDescription = "Cancel")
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
                        Icon(Icons.Rounded.Cameraswitch, contentDescription = "Flip Camera")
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
    return String.format(Locale.US, "%02d:%02d", min, sec)
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
