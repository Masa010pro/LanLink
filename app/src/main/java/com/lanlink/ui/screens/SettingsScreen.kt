package com.lanlink.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.ui.theme.LanLinkColors
import com.lanlink.ui.theme.toGradientBrush
import com.lanlink.ui.viewmodel.SettingsEffect
import com.lanlink.ui.viewmodel.SettingsIntent
import com.lanlink.ui.viewmodel.SettingsViewModel

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onCopyToClipboard: (String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val profile = state.profile

    var nameDraft by remember(profile?.displayName) { mutableStateOf(profile?.displayName.orEmpty()) }
    var tagDraft by remember(profile?.deviceTag) { mutableStateOf(profile?.deviceTag.orEmpty()) }
    var colorDraft by remember(profile?.avatarColor) {
        mutableStateOf(profile?.avatarColor ?: AvatarColorPreset.SKY_INDIGO)
    }

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is SettingsEffect.CopyToClipboard -> onCopyToClipboard(effect.value)
                is SettingsEffect.ShowMessage -> onShowMessage(effect.message)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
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
                Text("Profile & LAN Settings", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Profile Editor Card
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("LOCAL IDENTITY", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it },
                        label = { Text("Display Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = tagDraft,
                        onValueChange = { tagDraft = it },
                        label = { Text("Device Tag") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AvatarColorPreset.entries.forEach { preset ->
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(preset.toGradientBrush())
                                    .then(
                                        if (preset == colorDraft) Modifier.border(2.5.dp, Color.White, CircleShape)
                                        else Modifier
                                    )
                                    .clickable { colorDraft = preset }
                            )
                        }
                    }
                    Button(
                        onClick = {
                            if (nameDraft.isNotBlank()) {
                                viewModel.dispatch(SettingsIntent.UpdateProfile(nameDraft, tagDraft, colorDraft))
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = LanLinkColors.SkyPrimary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Save Local Profile")
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Device ID: ${profile?.deviceId.orEmpty()}", fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(
                                text = "Key SHA-256: ${profile?.publicKeyFingerprintHex?.take(20).orEmpty()}...",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { viewModel.dispatch(SettingsIntent.CopyDeviceId) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy Device ID", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // Privacy & Auto-Accept Policies
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("PRIVACY & TRUST POLICIES", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ToggleRow(
                        title = "Discoverable on Local Wi-Fi",
                        subtitle = "Turn off for Stealth Mode (stops mDNS & UDP beacons)",
                        checked = profile?.isDiscoverable ?: true,
                        onCheckedChange = { viewModel.dispatch(SettingsIntent.SetDiscoverable(it)) }
                    )
                    ToggleRow(
                        title = "Auto-Accept Files from Trusted Peers",
                        subtitle = "New peers still require manual approval",
                        checked = profile?.autoAcceptTrustedFiles ?: true,
                        onCheckedChange = { viewModel.dispatch(SettingsIntent.SetAutoAcceptTrustedFiles(it)) }
                    )
                    ToggleRow(
                        title = "Auto-Accept Calls from Trusted Peers",
                        subtitle = "Directly answer trusted LAN calls",
                        checked = profile?.autoAcceptTrustedCalls ?: false,
                        onCheckedChange = { viewModel.dispatch(SettingsIntent.SetAutoAcceptTrustedCalls(it)) }
                    )
                }
            }

            // Live LAN Diagnostics
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                val net = state.networkStatus
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("OFFLINE LAN DIAGNOSTICS", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    DiagRow("Wi-Fi / SSID", net.ssid ?: "Not connected")
                    DiagRow("Local IPv4", net.localIpv4 ?: "—")
                    DiagRow("Control Socket Port", if (net.controlPort > 0) "${net.controlPort} (AES-256-GCM)" else "Stopped")
                    DiagRow("File Stream Port", if (net.filePort > 0) "${net.filePort} (Chunked TCP)" else "Stopped")
                    DiagRow("MulticastLock", if (net.isMulticastLockHeld) "Active" else "Released")
                    DiagRow("Internet / STUN / Cloud", "Disabled (0 external hosts)")
                }
            }

            // Blocked Peers List
            if (state.blockedPeers.isNotEmpty()) {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("BLOCKED PEERS (${state.blockedPeers.size})", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = LanLinkColors.RoseDanger)
                        state.blockedPeers.forEach { peer ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(peer.displayName, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    Text(peer.deviceId, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                OutlinedButton(onClick = {
                                    viewModel.dispatch(SettingsIntent.UpdatePeerTrust(peer.deviceId, PeerTrustState.NEW))
                                }) {
                                    Text("Unblock", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
    }
}
