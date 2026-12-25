package com.lanlink.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Android 14+ runtime permission helper grouped by LanLink feature flow.
 * Note: Zero legacy WRITE_EXTERNAL_STORAGE / READ_EXTERNAL_STORAGE permissions are requested;
 * file selection and export rely strictly on Android Scoped Storage (SAF + MediaStore).
 */
object PermissionManager {

    fun requiredForLanDiscovery(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
            add(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    fun requiredForVoiceNote(): List<String> = listOf(
        Manifest.permission.RECORD_AUDIO
    )

    fun requiredForCircularVideoNote(): List<String> = listOf(
        Manifest.permission.CAMERA,
        Manifest.permission.RECORD_AUDIO
    )

    fun requiredForVoiceCall(): List<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
    }

    fun requiredForVideoCall(): List<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
    }

    fun missingPermissions(context: Context, permissions: List<String>): List<String> {
        return permissions.filter { perm ->
            ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasAll(context: Context, permissions: List<String>): Boolean =
        missingPermissions(context, permissions).isEmpty()
}
