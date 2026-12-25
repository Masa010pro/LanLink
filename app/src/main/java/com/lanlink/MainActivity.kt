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
import androidx.activity.result.contract.ActivityResultContracts
import com.lanlink.domain.model.CallState
import com.lanlink.service.LanLinkForegroundService
import com.lanlink.service.PermissionManager
import com.lanlink.ui.screens.LanLinkApp
import com.lanlink.ui.theme.LanLinkTheme

class MainActivity : ComponentActivity() {

    private var pendingFileCallback: ((String) -> Unit)? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.any { !it }) {
            Toast.makeText(this, "Grant requested permissions for full LAN functionality", Toast.LENGTH_SHORT).show()
        }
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
            pendingFileCallback?.invoke(uri.toString())
        }
        pendingFileCallback = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as LanLinkApplication).container
        requestMissingPermissions(PermissionManager.requiredForLanDiscovery())

        setContent {
            LanLinkTheme(darkTheme = true) {
                LanLinkApp(
                    container = container,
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
                    onPickFileForChat = { onPicked ->
                        pendingFileCallback = onPicked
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
                    onEnterPip = { enterCallPipIfSupported() }
                )
            }
        }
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
