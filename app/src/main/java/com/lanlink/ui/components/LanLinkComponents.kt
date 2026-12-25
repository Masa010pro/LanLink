package com.lanlink.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.ThemeMode
import com.lanlink.ui.theme.LanLinkColors
import com.lanlink.ui.theme.toGradientBrush
import java.io.File

/**
 * Loads a local device image file into an [ImageBitmap] safely offline (with downsampling to avoid OOM).
 */
@Composable
fun rememberLocalImageBitmap(path: String?, maxDimPx: Int = 1080): ImageBitmap? {
    return remember(path) {
        if (path.isNullOrBlank()) return@remember null
        val file = File(path)
        if (!file.exists()) return@remember null
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > maxDimPx || bounds.outHeight / sampleSize > maxDimPx) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeFile(file.absolutePath, decodeOpts)?.asImageBitmap()
        }.getOrNull()
    }
}

@Composable
fun PeerAvatar(
    initials: String,
    colorPreset: AvatarColorPreset,
    size: Dp = 44.dp,
    photoPath: String? = null,
    isOnline: Boolean? = null,
    modifier: Modifier = Modifier
) {
    val bitmap = rememberLocalImageBitmap(photoPath, maxDimPx = 320)

    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(colorPreset.toGradientBrush()),
            contentAlignment = Alignment.Center
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = "Profile Picture",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = initials,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = (size.value * 0.34f).sp
                )
            }
        }
        if (isOnline != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(13.dp)
                    .clip(CircleShape)
                    .background(if (isOnline) LanLinkColors.EmeraldOnline else Color(0xFF94A3B8))
                    .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
            )
        }
    }
}

fun ThemeMode.toRoundedIcon(): ImageVector = when (this) {
    ThemeMode.SYSTEM -> Icons.Rounded.Devices
    ThemeMode.LIGHT -> Icons.Rounded.LightMode
    ThemeMode.DARK -> Icons.Rounded.DarkMode
}

@Composable
fun skyOutlinedFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = LanLinkColors.SkyPrimary,
    unfocusedBorderColor = LanLinkColors.SkyPrimary,
    focusedContainerColor = LanLinkColors.SkyPrimary.copy(alpha = 0.05f),
    unfocusedContainerColor = Color.Transparent,
    cursorColor = LanLinkColors.SkyPrimary
)
