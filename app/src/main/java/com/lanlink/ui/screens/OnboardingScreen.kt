package com.lanlink.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.ui.components.PeerAvatar
import com.lanlink.ui.components.skyOutlinedFieldColors
import com.lanlink.ui.components.toRoundedIcon
import com.lanlink.ui.theme.LanLinkColors
import com.lanlink.ui.viewmodel.OnboardingEffect
import com.lanlink.ui.viewmodel.OnboardingIntent
import com.lanlink.ui.viewmodel.OnboardingViewModel

/**
 * Screen 1: Minimalist One-Time Local Setup matching `lanlink_ui_prototype.html`.
 * Keeps ONLY: top brand + top-right 3-way Theme switcher, device-uploadable Profile Picture
 * (with Remove option), outlined Full Name field, outlined IPv4-derived Local Device ID card + Copy,
 * and an outlined Sky-blue Continue button with no solid fill.
 */
@Composable
fun OnboardingScreen(
    viewModel: OnboardingViewModel,
    onPickAvatarPhoto: () -> Unit,
    onCopyToClipboard: (String) -> Unit,
    onShowToast: (String) -> Unit,
    onSetupComplete: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is OnboardingEffect.CopyToClipboard -> onCopyToClipboard(effect.text)
                is OnboardingEffect.ShowToast -> onShowToast(effect.message)
                OnboardingEffect.NavigateToMain -> onSetupComplete()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Top Row: Minimal Brand Mark & Top-Right Theme Mode Switcher (System / Light / Dark)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "LanLink",
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.clickable {
                    viewModel.dispatch(OnboardingIntent.CycleThemeMode)
                }
            ) {
                Box(
                    modifier = Modifier.padding(10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = state.themeMode.toRoundedIcon(),
                        contentDescription = "Switch Theme (System / Light / Dark)",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }

        // Center Minimalist Form
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            // Uploadable Circular Profile Picture
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(modifier = Modifier.size(112.dp)) {
                    Box(
                        modifier = Modifier
                            .size(112.dp)
                            .clip(CircleShape)
                            .border(4.dp, MaterialTheme.colorScheme.surface, CircleShape)
                            .clickable(onClick = onPickAvatarPhoto)
                    ) {
                        PeerAvatar(
                            initials = state.initialsPreview,
                            colorPreset = AvatarColorPreset.SKY_INDIGO,
                            size = 112.dp,
                            photoPath = state.avatarPhotoPath
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(LanLinkColors.SkyPrimary)
                            .border(3.dp, MaterialTheme.colorScheme.background, CircleShape)
                            .clickable(onClick = onPickAvatarPhoto),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhotoCamera,
                            contentDescription = "Choose photo from device",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Upload Photo",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = LanLinkColors.SkyPrimary,
                        modifier = Modifier.clickable(onClick = onPickAvatarPhoto)
                    )
                    if (state.avatarPhotoPath != null) {
                        Text(
                            text = "Remove",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = LanLinkColors.RoseDanger,
                            modifier = Modifier.clickable {
                                viewModel.dispatch(OnboardingIntent.RemoveAvatarPhoto)
                            }
                        )
                    }
                }
            }

            // Full Name (Display Name) — Matching Rounded Outlined Sky-Blue Style
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Full Name (Display Name)",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp)
                )
                OutlinedTextField(
                    value = state.displayName,
                    onValueChange = { viewModel.dispatch(OnboardingIntent.UpdateDisplayName(it)) },
                    placeholder = { Text("Enter your full name", fontSize = 14.sp) },
                    singleLine = true,
                    isError = state.validationError != null,
                    supportingText = state.validationError?.let { err -> { Text(err) } },
                    shape = RoundedCornerShape(24.dp),
                    colors = skyOutlinedFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Local Device ID Generated from Active IPv4 — Matching Outlined Sky-Blue Style
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Local Device ID",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .border(2.dp, LanLinkColors.SkyPrimary, RoundedCornerShape(24.dp))
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.displayDeviceId,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = LanLinkColors.SkyPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (state.isWifiConnected && !state.localIpv4.isNullOrBlank()) {
                                "IPv4 • ${state.localIpv4}"
                            } else {
                                "IPv4 • No local Wi-Fi"
                            },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = { viewModel.dispatch(OnboardingIntent.CopyDeviceId) },
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, LanLinkColors.SkyPrimary.copy(alpha = 0.6f)),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "Copy",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = LanLinkColors.SkyPrimary
                        )
                    }
                }
            }
        }

        // Bottom Continue CTA — Outlined, No Solid Fill, Larger Bold Text, Rounded Border
        OutlinedButton(
            onClick = { viewModel.dispatch(OnboardingIntent.CompleteSetup) },
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(2.dp, LanLinkColors.SkyPrimary),
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(bottom = 4.dp)
        ) {
            Text(
                text = "Continue",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = LanLinkColors.SkyPrimary
            )
        }
    }
}
