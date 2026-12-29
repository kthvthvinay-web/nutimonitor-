package com.example.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.LocalLocalizationManager
import com.example.ui.theme.AppWhite
import com.example.ui.theme.Blue600
import com.example.ui.theme.Slate700

val VIDEO_CALL_PERMISSIONS = arrayOf(
    Manifest.permission.CAMERA,
    Manifest.permission.RECORD_AUDIO
)

fun hasVideoCallPermissions(context: Context): Boolean {
    return VIDEO_CALL_PERMISSIONS.all { permission ->
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }
}

/**
 * Returns a callback that verifies Camera & Microphone permissions before executing [onGranted].
 * If either permission was not granted earlier, it launches the system runtime permission dialog
 * and explains how to enable them in Settings if the user denies them.
 */
@Composable
fun rememberVideoCallPermissionGate(
    onPermissionStateChanged: (Boolean) -> Unit = {}
): ((() -> Unit) -> Unit) {
    val context = LocalContext.current
    val locManager = LocalLocalizationManager.current
    fun t(key: String): String = locManager.translate(key)

    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showPermissionRequiredDialog by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = VIDEO_CALL_PERMISSIONS.all { perm ->
            results[perm] == true ||
                ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
        onPermissionStateChanged(allGranted)
        val actionToRun = pendingAction
        pendingAction = null
        if (allGranted) {
            actionToRun?.invoke()
        } else {
            showPermissionRequiredDialog = true
        }
    }

    if (showPermissionRequiredDialog) {
        AlertDialog(
            onDismissRequest = { showPermissionRequiredDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.Videocam,
                    contentDescription = null,
                    tint = Blue600
                )
            },
            title = {
                Text(
                    text = t("Camera & Microphone Required"),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = t("Camera and microphone permissions are needed for video calls. Please allow them to continue."),
                    color = Slate700
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showPermissionRequiredDialog = false
                        val settingsIntent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(settingsIntent)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Blue600),
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("video_permission_settings_btn")
                ) {
                    Text(t("Open Settings"), color = AppWhite, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { showPermissionRequiredDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("video_permission_cancel_btn")
                ) {
                    Text(t("Cancel"))
                }
            }
        )
    }

    return { onGranted ->
        if (hasVideoCallPermissions(context)) {
            onPermissionStateChanged(true)
            onGranted()
        } else {
            pendingAction = onGranted
            permissionLauncher.launch(VIDEO_CALL_PERMISSIONS)
        }
    }
}
