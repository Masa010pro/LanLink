package com.lanlink

import android.app.PictureInPictureParams
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.lanlink.domain.model.CallState
import com.lanlink.service.LanLinkForegroundService
import com.lanlink.service.PermissionManager
import com.lanlink.ui.screens.LanLinkApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var pendingImageCallback: ((String) -> Unit)? = null
    private var pendingVideoCallback: ((String) -> Unit)? = null
    private var pendingDocumentCallback: ((String) -> Unit)? = null
    private var pendingStorageGrantedCallback: (() -> Unit)? = null

    private var hasStoragePermissionState by mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasStoragePermissionState = PermissionManager.hasStoragePermission(this)
        if (results.values.any { !it }) {
            Toast.makeText(this, "Grant requested permissions for full LAN functionality", Toast.LENGTH_SHORT).show()
        }
    }

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val granted = PermissionManager.hasStoragePermission(this)
        hasStoragePermissionState = granted
        if (granted) {
            pendingStorageGrantedCallback?.invoke()
            Toast.makeText(this, "Storage permission granted", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Storage permission denied", Toast.LENGTH_SHORT).show()
        }
        pendingStorageGrantedCallback = null
    }

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pendingImageCallback?.invoke(uri.toString())
        }
        pendingImageCallback = null
    }

    private val pickVideoLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pendingVideoCallback?.invoke(uri.toString())
        }
        pendingVideoCallback = null
    }

    private val openDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            pendingDocumentCallback?.invoke(uri.toString())
        }
        pendingDocumentCallback = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as LanLinkApplication).container
        hasStoragePermissionState = PermissionManager.hasStoragePermission(this)
        requestMissingPermissions(PermissionManager.requiredForLanDiscovery())

        // Respect "Keep in Background" setting on process background/foreground transitions
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                lifecycleScope.launch {
                    val profile = container.identityTrustRepository.observeLocalProfile().first()
                    val call = container.callEngine.callSession.value
                    val hasActiveCall = call != null && call.state != CallState.IDLE && call.state != CallState.ENDED
                    if (!profile.keepInBackground && !hasActiveCall) {
                        LanLinkForegroundService.stop(this@MainActivity)
                    }
                }
            }

            override fun onStart(owner: LifecycleOwner) {
                lifecycleScope.launch {
                    val profile = container.identityTrustRepository.observeLocalProfile().first()
                    if (profile.isOnboarded) {
                        LanLinkForegroundService.start(this@MainActivity)
                    }
                }
            }
        })

        setContent {
            LanLinkApp(
                container = container,
                hasStoragePermission = hasStoragePermissionState,
                onStartForegroundService = {
                    LanLinkForegroundService.start(this)
                },
                onCopyToClipboard = { text ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("LanLink", text))
                    Toast.makeText(this, "Copied: $text", Toast.LENGTH_SHORT).show()
                },
                onShowToast = { msg ->
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                },
                onPickImage = { onPicked ->
                    pendingImageCallback = onPicked
                    pickImageLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onPickVideo = { onPicked ->
                    pendingVideoCallback = onPicked
                    pickVideoLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                    )
                },
                onPickDocument = { onPicked ->
                    pendingDocumentCallback = onPicked
                    openDocumentLauncher.launch(arrayOf("*/*"))
                },
                onEnsurePermissions = { perms ->
                    val missing = PermissionManager.missingPermissions(this, perms)
                    if (missing.isEmpty()) {
                        true
                    } else {
                        permissionLauncher.launch(missing.toTypedArray())
                        false
                    }
                },
                onRequestStoragePermission = { onGranted ->
                    if (PermissionManager.hasStoragePermission(this)) {
                        hasStoragePermissionState = true
                        onGranted()
                    } else {
                        pendingStorageGrantedCallback = onGranted
                        storagePermissionLauncher.launch(PermissionManager.requiredForStorage().toTypedArray())
                    }
                },
                onEnterPip = { enterCallPipIfSupported() }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        hasStoragePermissionState = PermissionManager.hasStoragePermission(this)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val call = (application as LanLinkApplication).container.callEngine.callSession.value
        if (call != null && call.state == CallState.CONNECTED) {
            enterCallPipIfSupported()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        (application as LanLinkApplication).container.callEngine.setPipMode(isInPictureInPictureMode)
    }

    private fun enterCallPipIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(9, 16))
                .build()
            runCatching { enterPictureInPictureMode(params) }
        }
    }

    private fun requestMissingPermissions(permissions: List<String>) {
        val missing = PermissionManager.missingPermissions(this, permissions)
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }
}
