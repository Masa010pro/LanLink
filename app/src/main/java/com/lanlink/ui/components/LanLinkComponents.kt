package com.lanlink.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.NetworkStatus
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.ui.theme.LanLinkColors
import com.lanlink.ui.theme.toGradientBrush

@Composable
fun PeerAvatar(
    initials: String,
    colorPreset: AvatarColorPreset,
    size: Dp = 44.dp,
    isOnline: Boolean? = null,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(colorPreset.toGradientBrush()),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initials,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.36f).sp
            )
        }
        if (isOnline != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(13.dp)
                    .clip(CircleShape)
                    .background(if (isOnline) LanLinkColors.EmeraldOnline else Color(0xFF64748B))
                    .border(2.dp, LanLinkColors.SurfaceDark, CircleShape)
            )
        }
    }
}

@Composable
fun PersistentLanStatusStrip(
    status: NetworkStatus,
    modifier: Modifier = Modifier
) {
    val isReady = status.isLanReady
    val accent = when {
        !isReady -> LanLinkColors.AmberWarning
        !status.isDiscoverable -> Color(0xFF94A3B8)
        else -> LanLinkColors.EmeraldOnline
    }
    val statusText = when {
        !isReady -> "No Wi-Fi / Hotspot • Messages queued locally"
        else -> "${status.ssid ?: "Local LAN"} • ${status.localIpv4} • ${status.onlinePeerCount} online"
    }
    val badgeText = when {
        !isReady -> "OFFLINE"
        !status.isDiscoverable -> "STEALTH"
        else -> "VISIBLE"
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(accent.copy(alpha = 0.12f))
            .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Text(
                text = statusText,
                color = accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(accent.copy(alpha = 0.18f))
                .padding(horizontal = 8.dp, vertical = 2.dp)
        ) {
            Text(
                text = badgeText,
                color = accent,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun TrustBadge(trustState: PeerTrustState) {
    val (label, color) = when (trustState) {
        PeerTrustState.TRUSTED -> "Trusted" to LanLinkColors.EmeraldOnline
        PeerTrustState.NEW -> "New Peer" to LanLinkColors.AmberWarning
        PeerTrustState.BLOCKED -> "Blocked" to LanLinkColors.RoseDanger
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
