package com.lanlink.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.CallAudioQuality
import com.lanlink.domain.model.CallVideoQuality
import com.lanlink.domain.model.NotificationCategory
import com.lanlink.domain.model.ThemeMode
import com.lanlink.ui.components.PeerAvatar
import com.lanlink.ui.components.rememberLocalImageBitmap
import com.lanlink.ui.components.skyOutlinedFieldColors
import com.lanlink.ui.components.toRoundedIcon
import com.lanlink.ui.theme.LanLinkColors
import com.lanlink.ui.viewmodel.SettingsEffect
import com.lanlink.ui.viewmodel.SettingsIntent
import com.lanlink.ui.viewmodel.SettingsViewModel
import java.util.Locale

/**
 * Screen 5: Strictly structured Account Settings vs. App Settings matching `lanlink_ui_prototype.html`.
 */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    hasStoragePermission: Boolean,
    onBack: () -> Unit,
    onPickAvatarPhoto: () -> Unit,
    onPickCallBackground: (isVideo: Boolean) -> Unit,
    onRequestStoragePermission: (onGranted: () -> Unit) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val profile = state.profile
    val net = state.networkStatus

    var fullNameDraft by remember(profile?.displayName) { mutableStateOf(profile?.displayName.orEmpty()) }

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is SettingsEffect.ShowMessage -> onShowMessage(effect.message)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Settings Top Bar with Top-Right Theme Switcher Icon
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                        Text("Settings", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.clickable {
                            viewModel.dispatch(SettingsIntent.CycleThemeMode)
                        }
                    ) {
                        Box(modifier = Modifier.padding(9.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = (profile?.themeMode ?: ThemeMode.SYSTEM).toRoundedIcon(),
                                contentDescription = "Switch Theme",
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // =================================================================
            // GROUP 1: ACCOUNT SETTINGS
            // =================================================================
            SettingsGroupHeader("ACCOUNT SETTINGS")

            // Update Profile Photo & Inline Change Full Name
            SettingsCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(modifier = Modifier.size(64.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onPickAvatarPhoto)
                            ) {
                                PeerAvatar(
                                    initials = profile?.initials ?: "LL",
                                    colorPreset = profile?.avatarColor ?: AvatarColorPreset.SKY_INDIGO,
                                    size = 64.dp,
                                    photoPath = profile?.avatarPhotoPath
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(LanLinkColors.SkyPrimary)
                                    .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
                                    .clickable(onClick = onPickAvatarPhoto),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Rounded.PhotoCamera,
                                    contentDescription = "Upload photo",
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = profile?.displayName.orEmpty().ifBlank { "LanLink User" },
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "ID: ${net.ipv4DisplayDeviceId}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = LanLinkColors.SkyPrimary
                            )
                            Text(
                                text = if (net.isLanReady) "IPv4: ${net.localIpv4}" else "IPv4: Offline",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        OutlinedButton(
                            onClick = onPickAvatarPhoto,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, LanLinkColors.SkyPrimary.copy(alpha = 0.5f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("Update Profile", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = LanLinkColors.SkyPrimary)
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Change Full Name",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = fullNameDraft,
                                onValueChange = { fullNameDraft = it.take(28) },
                                placeholder = { Text("Full Name", fontSize = 12.sp) },
                                singleLine = true,
                                shape = RoundedCornerShape(24.dp),
                                colors = skyOutlinedFieldColors(),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = { viewModel.dispatch(SettingsIntent.SaveFullName(fullNameDraft)) },
                                shape = RoundedCornerShape(24.dp),
                                border = BorderStroke(2.dp, LanLinkColors.SkyPrimary),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
                            ) {
                                Text("Save", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = LanLinkColors.SkyPrimary)
                            }
                        }
                    }
                }
            }

            // Account Privacy & LAN Presence Toggles
            SettingsCard {
                Column {
                    SettingsToggleRow(
                        title = "Discoverable on LAN",
                        subtitle = "Allow others on the same Wi-Fi to find you",
                        checked = profile?.isDiscoverable ?: true,
                        checkedColor = LanLinkColors.EmeraldOnline,
                        onCheckedChange = { viewModel.dispatch(SettingsIntent.SetDiscoverable(it)) }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    SettingsToggleRow(
                        title = "Auto-Accept Files from Trusted Users",
                        subtitle = "Skip confirmation prompt for trusted LAN peers",
                        checked = profile?.autoAcceptTrustedFiles ?: true,
                        checkedColor = LanLinkColors.EmeraldOnline,
                        onCheckedChange = { viewModel.dispatch(SettingsIntent.SetAutoAcceptTrustedFiles(it)) }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    SettingsToggleRow(
                        title = "Read Receipts",
                        subtitle = "Show blue double ticks when messages are read",
                        checked = profile?.readReceiptsEnabled ?: true,
                        checkedColor = LanLinkColors.EmeraldOnline,
                        onCheckedChange = { viewModel.dispatch(SettingsIntent.SetReadReceipts(it)) }
                    )
                }
            }

            // =================================================================
            // GROUP 2: APP SETTINGS
            // =================================================================
            Spacer(modifier = Modifier.height(2.dp))
            SettingsGroupHeader("APP SETTINGS")

            // 1. Notifications Master + 6 Sub-Category Toggles
            val notifPrefs = profile?.notifications
            SettingsCard {
                Column {
                    SettingsToggleRow(
                        title = "Notifications",
                        subtitle = "Alerts for local calls, chats & incoming files",
                        checked = notifPrefs?.masterEnabled ?: true,
                        checkedColor = LanLinkColors.SkyPrimary,
                        onCheckedChange = { viewModel.dispatch(SettingsIntent.SetNotificationsMaster(it)) }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Column(
                        modifier = Modifier.alpha(if (notifPrefs?.masterEnabled != false) 1f else 0.45f)
                    ) {
                        Text(
                            text = "NOTIFICATION CATEGORIES",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 6.dp)
                        )
                        NotificationCategory.entries.forEachIndexed { idx, cat ->
                            val isActive = notifPrefs?.isCategoryActive(cat) ?: (cat != NotificationCategory.OTHERS)
                            val catIcon = when (cat) {
                                NotificationCategory.CALLS -> Icons.Rounded.Call
                                NotificationCategory.MESSAGES -> Icons.Rounded.ChatBubble
                                NotificationCategory.IMAGES -> Icons.Rounded.Image
                                NotificationCategory.MEDIA -> Icons.Rounded.VideoLibrary
                                NotificationCategory.FILES -> Icons.Rounded.Description
                                NotificationCategory.OTHERS -> Icons.Rounded.Notifications
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(
                                                if (isActive) LanLinkColors.SkyPrimary.copy(alpha = 0.15f)
                                                else MaterialTheme.colorScheme.surfaceVariant
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = catIcon,
                                            contentDescription = cat.title,
                                            tint = if (isActive) LanLinkColors.SkyPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                    Column {
                                        Text(cat.title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                        Text(cat.description, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Switch(
                                    checked = isActive,
                                    onCheckedChange = { checked ->
                                        viewModel.dispatch(SettingsIntent.SetNotificationCategory(cat, checked))
                                    },
                                    colors = SwitchDefaults.colors(checkedTrackColor = LanLinkColors.SkyPrimary)
                                )
                            }
                            if (idx < NotificationCategory.entries.lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                }
            }

            // 2. Call Theme — NO Presets: Two Separate Photo Uploaders (Audio & Video Call Backgrounds)
            SettingsCard {
                Column {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Call Theme", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(
                            text = "Upload separate background photos for audio & video calls",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    CallBackgroundUploadRow(
                        title = "Audio Call Background",
                        defaultStatus = "Default dark backdrop",
                        photoPath = profile?.audioCallBgPath,
                        fallbackIcon = Icons.Rounded.Call,
                        onUpload = { onPickCallBackground(false) },
                        onRemove = { viewModel.dispatch(SettingsIntent.RemoveCallBackground(isVideo = false)) }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    CallBackgroundUploadRow(
                        title = "Video Call Background",
                        defaultStatus = "Default video backdrop",
                        photoPath = profile?.videoCallBgPath,
                        fallbackIcon = Icons.Rounded.Videocam,
                        onUpload = { onPickCallBackground(true) },
                        onRemove = { viewModel.dispatch(SettingsIntent.RemoveCallBackground(isVideo = true)) }
                    )
                }
            }

            // 3. Keep in Background & Auto Scan
            SettingsCard {
                Column {
                    SettingsToggleRow(
                        title = "Keep in Background",
                        subtitle = "Run local foreground service for instant calls",
                        checked = profile?.keepInBackground ?: true,
                        checkedColor = LanLinkColors.EmeraldOnline,
                        onCheckedChange = { viewModel.dispatch(SettingsIntent.SetKeepInBackground(it)) }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    SettingsToggleRow(
                        title = "Auto Scan",
                        subtitle = "Automatically scan subnet for new peers",
                        checked = profile?.autoScan ?: true,
                        checkedColor = LanLinkColors.EmeraldOnline,
                        onCheckedChange = { viewModel.dispatch(SettingsIntent.SetAutoScan(it)) }
                    )
                }
            }

            // 4. Call Quality (Video & Audio: Highest [Default], Medium, Low)
            val currentVideoQ = profile?.videoQuality ?: CallVideoQuality.HIGHEST
            val currentAudioQ = profile?.audioQuality ?: CallAudioQuality.HIGHEST
            SettingsCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("Video Quality During Calls", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(currentVideoQ.hint, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(LanLinkColors.SkyPrimary.copy(alpha = 0.12f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text("LAN", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = LanLinkColors.SkyPrimary)
                            }
                        }
                        SegmentedThreeWaySelector(
                            options = CallVideoQuality.entries.map { it.label },
                            selectedIndex = CallVideoQuality.entries.indexOf(currentVideoQ),
                            onSelect = { idx -> viewModel.dispatch(SettingsIntent.SetVideoQuality(CallVideoQuality.entries[idx])) }
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column {
                            Text("Audio Quality During Calls", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(currentAudioQ.hint, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        SegmentedThreeWaySelector(
                            options = CallAudioQuality.entries.map { it.label },
                            selectedIndex = CallAudioQuality.entries.indexOf(currentAudioQ),
                            onSelect = { idx -> viewModel.dispatch(SettingsIntent.SetAudioQuality(CallAudioQuality.entries[idx])) }
                        )
                    }
                }
            }

            // 5. Storage Settings (Gated by Android Storage Permission)
            SettingsCard {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Storage Settings", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text("Save incoming media to phone gallery & files", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val badgeAccent = if (hasStoragePermission) LanLinkColors.EmeraldOnline else LanLinkColors.AmberWarning
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = badgeAccent.copy(alpha = 0.15f),
                            modifier = Modifier.clickable {
                                if (!hasStoragePermission) {
                                    onRequestStoragePermission {
                                        viewModel.dispatch(SettingsIntent.SetSaveToGallery(true))
                                        viewModel.dispatch(SettingsIntent.SetSaveToFiles(true))
                                    }
                                } else {
                                    onShowMessage("Storage permission already granted")
                                }
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (hasStoragePermission) Icons.Rounded.CheckCircle else Icons.Rounded.LockOpen,
                                    contentDescription = null,
                                    tint = badgeAccent,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = if (hasStoragePermission) "Allowed" else "Grant Permission",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = badgeAccent
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                    SettingsToggleRow(
                        title = "Save Media to Phone Gallery",
                        subtitle = "Photos, graphics & received videos",
                        checked = hasStoragePermission && (profile?.saveToGallery == true),
                        checkedColor = LanLinkColors.SkyPrimary,
                        onCheckedChange = { desired ->
                            if (!hasStoragePermission) {
                                onRequestStoragePermission {
                                    viewModel.dispatch(SettingsIntent.SetSaveToGallery(true))
                                }
                            } else {
                                viewModel.dispatch(SettingsIntent.SetSaveToGallery(desired))
                            }
                        }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    SettingsToggleRow(
                        title = "Save Documents to Phone Files",
                        subtitle = "Downloads/LanLink folder (APK, ZIP, PSD, PDF)",
                        checked = hasStoragePermission && (profile?.saveToFiles == true),
                        checkedColor = LanLinkColors.SkyPrimary,
                        onCheckedChange = { desired ->
                            if (!hasStoragePermission) {
                                onRequestStoragePermission {
                                    viewModel.dispatch(SettingsIntent.SetSaveToFiles(true))
                                }
                            } else {
                                viewModel.dispatch(SettingsIntent.SetSaveToFiles(desired))
                            }
                        }
                    )
                }
            }

            // 6. Usage History & Occupied Space
            val usage = state.usageSummary
            val safeTotal = usage.totalSpaceMB.coerceAtLeast(0.01)
            SettingsCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Usage History", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text("Local calls & storage breakdown on device", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            text = String.format(Locale.US, "%.1f MB", usage.totalSpaceMB),
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = LanLinkColors.SkyPrimary
                        )
                    }

                    // 4-Color Segmented Storage Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        val wMedia = (usage.mediaSpaceMB / safeTotal).toFloat().coerceAtLeast(0.04f)
                        val wDocs = (usage.docsSpaceMB / safeTotal).toFloat().coerceAtLeast(0.04f)
                        val wCalls = (usage.callsSpaceMB / safeTotal).toFloat().coerceAtLeast(0.04f)
                        val wOther = (usage.otherSpaceMB / safeTotal).toFloat().coerceAtLeast(0.04f)
                        Box(modifier = Modifier.weight(wMedia).fillMaxHeight().background(LanLinkColors.SkyPrimary))
                        Box(modifier = Modifier.weight(wDocs).fillMaxHeight().background(LanLinkColors.AmberWarning))
                        Box(modifier = Modifier.weight(wCalls).fillMaxHeight().background(LanLinkColors.EmeraldOnline))
                        Box(modifier = Modifier.weight(wOther).fillMaxHeight().background(LanLinkColors.PurpleAccent))
                    }

                    UsageBreakdownRow(
                        dotColor = LanLinkColors.EmeraldOnline,
                        icon = Icons.Rounded.Videocam,
                        label = "Video & Audio Calls (${usage.videoCallsCount} vid • ${usage.audioCallsCount} aud)",
                        mb = usage.callsSpaceMB
                    )
                    UsageBreakdownRow(
                        dotColor = LanLinkColors.SkyPrimary,
                        icon = Icons.Rounded.PhotoLibrary,
                        label = "Photos, Videos & Graphics",
                        mb = usage.mediaSpaceMB
                    )
                    UsageBreakdownRow(
                        dotColor = LanLinkColors.AmberWarning,
                        icon = Icons.Rounded.Description,
                        label = "Documents & Direct Files",
                        mb = usage.docsSpaceMB
                    )
                    UsageBreakdownRow(
                        dotColor = LanLinkColors.PurpleAccent,
                        icon = Icons.Rounded.Mic,
                        label = "Voice Notes & Local Logs",
                        mb = usage.otherSpaceMB
                    )

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = LanLinkColors.RoseDanger.copy(alpha = 0.12f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.dispatch(SettingsIntent.ClearLocalMediaCache) }
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 11.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Clear Local Media Cache",
                                color = LanLinkColors.RoseDanger,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            // 7. Appearance (System / Light / Dark)
            val currentTheme = profile?.themeMode ?: ThemeMode.SYSTEM
            SettingsCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column {
                        Text("Appearance", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("System, Light, or Dark mode", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    SegmentedThreeWaySelector(
                        options = listOf("System", "Light", "Dark"),
                        selectedIndex = ThemeMode.entries.indexOf(currentTheme),
                        onSelect = { idx -> viewModel.dispatch(SettingsIntent.SetThemeMode(ThemeMode.entries[idx])) }
                    )
                }
            }

            // 8. Local Network Diagnostics (Offline) — 2x2 Grid
            SettingsCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "NETWORK DIAGNOSTICS (OFFLINE)",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DiagTile("Active Wi-Fi SSID", net.ssid ?: "Disconnected", monospace = false, modifier = Modifier.weight(1f))
                        DiagTile("Local IPv4", net.localIpv4 ?: "Offline", monospace = true, modifier = Modifier.weight(1f))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DiagTile("Discovery Protocol", "mDNS :5353", monospace = false, modifier = Modifier.weight(1f))
                        DiagTile("Local Media Cache", String.format(Locale.US, "%.1f MB", usage.totalSpaceMB), monospace = true, modifier = Modifier.weight(1f))
                    }
                }
            }

            // Blocked Peers List (if any)
            if (state.blockedPeers.isNotEmpty()) {
                SettingsCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "BLOCKED PEERS (${state.blockedPeers.size})",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = LanLinkColors.RoseDanger
                        )
                        state.blockedPeers.forEach { peer ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(peer.displayName, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    Text(peer.deviceId, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                OutlinedButton(onClick = { viewModel.dispatch(SettingsIntent.UnblockPeer(peer.deviceId)) }) {
                                    Text("Unblock", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SettingsGroupHeader(title: String) {
    Text(
        text = title,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        color = LanLinkColors.SkyPrimary,
        modifier = Modifier.padding(start = 4.dp)
    )
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
        content = { content() }
    )
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    checkedColor: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedTrackColor = checkedColor)
        )
    }
}

@Composable
private fun CallBackgroundUploadRow(
    title: String,
    defaultStatus: String,
    photoPath: String?,
    fallbackIcon: ImageVector,
    onUpload: () -> Unit,
    onRemove: () -> Unit
) {
    val previewBitmap = rememberLocalImageBitmap(photoPath, maxDimPx = 240)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (previewBitmap != null) {
                    Image(
                        bitmap = previewBitmap,
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = fallbackIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Column {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = if (previewBitmap != null) "Custom photo active" else defaultStatus,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (photoPath != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = LanLinkColors.RoseDanger.copy(alpha = 0.12f),
                    modifier = Modifier
                        .size(34.dp)
                        .clickable(onClick = onRemove)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Remove background",
                            tint = LanLinkColors.RoseDanger,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            OutlinedButton(
                onClick = onUpload,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, LanLinkColors.SkyPrimary.copy(alpha = 0.6f)),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = null, tint = LanLinkColors.SkyPrimary, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Upload", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = LanLinkColors.SkyPrimary)
            }
        }
    }
}

@Composable
private fun SegmentedThreeWaySelector(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(idx) }
            ) {
                Box(
                    modifier = Modifier.padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) LanLinkColors.SkyPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun UsageBreakdownRow(
    dotColor: Color,
    icon: ImageVector,
    label: String,
    mb: Double
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        ) {
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(dotColor))
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
            Text(label, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            text = String.format(Locale.US, "%.1f MB", mb),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun DiagTile(
    label: String,
    value: String,
    monospace: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(10.dp)
    ) {
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
