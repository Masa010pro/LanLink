package com.lanlink.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.lanlink.LanLinkApplication
import com.lanlink.R
import com.lanlink.domain.model.CallState
import com.lanlink.domain.model.CallType
import com.lanlink.domain.model.NetworkStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Android 14+ Compliant Typed Foreground Service keeping LanLink's offline LAN servers,
 * mDNS/UDP discovery, high-speed file transfers, and direct WebRTC calls alive reliably.
 *
 * Dynamically transitions Foreground Service types via [ServiceCompat.startForeground]:
 * - Idle / Discovery / File Transfer: FOREGROUND_SERVICE_TYPE_DATA_SYNC
 * - Active Voice Call: DATA_SYNC | PHONE_CALL | MICROPHONE
 * - Active Video Call: DATA_SYNC | PHONE_CALL | MICROPHONE | CAMERA
 */
class LanLinkForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        val container = (application as LanLinkApplication).container
        container.sessionCoordinator.start()

        promoteForeground(
            status = container.sessionCoordinator.networkStatus.value,
            hasActiveCall = false,
            isVideoCall = false
        )

        serviceScope.launch {
            combine(
                container.sessionCoordinator.networkStatus,
                container.callEngine.callSession
            ) { status, call ->
                val activeCall = call != null && call.state != CallState.IDLE && call.state != CallState.ENDED
                val videoCall = activeCall && call?.callType == CallType.VIDEO
                Triple(status, activeCall, videoCall)
            }.collect { (status, activeCall, videoCall) ->
                promoteForeground(status, activeCall, videoCall)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        val container = (application as LanLinkApplication).container
        container.sessionCoordinator.stop()
        super.onDestroy()
    }

    private fun promoteForeground(
        status: NetworkStatus,
        hasActiveCall: Boolean,
        isVideoCall: Boolean
    ) {
        val notification = buildNotification(status, hasActiveCall, isVideoCall)
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            if (hasActiveCall) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
                if (PermissionManager.hasAll(this, PermissionManager.requiredForVoiceNote())) {
                    types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }
                if (isVideoCall && PermissionManager.hasAll(this, PermissionManager.requiredForCircularVideoNote())) {
                    types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                }
            }
            types
        } else {
            0
        }

        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
        }
    }

    private fun buildNotification(
        status: NetworkStatus,
        hasActiveCall: Boolean,
        isVideoCall: Boolean
    ): Notification {
        val title = when {
            hasActiveCall && isVideoCall -> "LanLink Direct Video Call"
            hasActiveCall -> "LanLink Direct Voice Call"
            !status.isLanReady -> getString(R.string.notif_lan_offline)
            !status.isDiscoverable -> getString(R.string.notif_lan_stealth)
            else -> getString(R.string.notif_lan_active)
        }

        val text = if (status.isLanReady) {
            "${status.ssid ?: "LAN"} • ${status.localIpv4} • ${status.onlinePeerCount} online"
        } else {
            "Connect to Wi-Fi or local hotspot to discover peers"
        }

        val channelId = if (hasActiveCall) CHANNEL_CALLS else CHANNEL_PRESENCE
        return NotificationCompat.Builder(this, channelId)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .setCategory(if (hasActiveCall) NotificationCompat.CATEGORY_CALL else NotificationCompat.CATEGORY_SERVICE)
            .setPriority(if (hasActiveCall) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createNotificationChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PRESENCE,
                getString(R.string.channel_lan_presence),
                NotificationManager.IMPORTANCE_LOW
            )
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_CALLS,
                getString(R.string.channel_lan_calls),
                NotificationManager.IMPORTANCE_HIGH
            )
        )
    }

    companion object {
        private const val CHANNEL_PRESENCE = "lanlink_presence"
        private const val CHANNEL_CALLS = "lanlink_calls"
        private const val NOTIFICATION_ID = 7401
        const val ACTION_START = "com.lanlink.action.START"
        const val ACTION_STOP = "com.lanlink.action.STOP"

        fun start(context: Context) {
            val intent = Intent(context, LanLinkForegroundService::class.java).apply {
                action = ACTION_START
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, LanLinkForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
