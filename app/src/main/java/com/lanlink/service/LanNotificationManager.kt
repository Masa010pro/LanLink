package com.lanlink.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.lanlink.MainActivity
import com.lanlink.domain.model.NotificationCategory
import com.lanlink.domain.model.NotificationPreferences

/**
 * Local Android notification dispatcher respecting LanLink's master toggle and 6 sub-categories:
 * Calls, Messages, Images, Media, Files, and Others.
 */
class LanNotificationManager(private val context: Context) {
    private val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        ensureChannels()
    }

    fun ensureChannels() {
        NotificationCategory.entries.forEach { cat ->
            val importance = when (cat) {
                NotificationCategory.CALLS -> NotificationManager.IMPORTANCE_HIGH
                NotificationCategory.MESSAGES,
                NotificationCategory.IMAGES,
                NotificationCategory.MEDIA,
                NotificationCategory.FILES -> NotificationManager.IMPORTANCE_DEFAULT
                NotificationCategory.OTHERS -> NotificationManager.IMPORTANCE_LOW
            }
            nm.createNotificationChannel(
                NotificationChannel(channelId(cat), cat.title, importance).apply {
                    description = cat.description
                }
            )
        }
    }

    fun postIfAllowed(
        prefs: NotificationPreferences,
        category: NotificationCategory,
        title: String,
        body: String,
        notificationId: Int
    ) {
        if (!prefs.isCategoryActive(category)) return
        if (!PermissionManager.hasAll(context, PermissionManager.requiredForLanDiscovery().filter { it.contains("POST_NOTIFICATIONS") })) {
            return
        }

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            notificationId,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, channelId(category))
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(
                if (category == NotificationCategory.CALLS) NotificationCompat.PRIORITY_HIGH
                else NotificationCompat.PRIORITY_DEFAULT
            )

        if (category == NotificationCategory.CALLS) {
            builder.setCategory(NotificationCompat.CATEGORY_CALL)
            builder.setFullScreenIntent(pi, true)
        }

        runCatching { nm.notify(notificationId, builder.build()) }
    }

    private fun channelId(cat: NotificationCategory): String = "lanlink_cat_${cat.name.lowercase()}"
}
