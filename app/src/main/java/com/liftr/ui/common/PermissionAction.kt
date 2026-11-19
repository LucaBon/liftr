package com.liftr.ui.common

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.PermissionState
import com.google.accompanist.permissions.shouldShowRationale
import com.liftr.R
import com.liftr.data.local.preferences.DevicePromptFlags
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** What the button of a runtime permission does. */
enum class PermissionAction {
    /** Already granted: no button. */
    NONE,

    /** Never asked: the system prompt. */
    REQUEST,

    /** Denied once: explain why, then the system prompt. */
    RATIONALE,

    /** Denied for good (asked before, the system will not prompt again): the app's settings page. */
    OPEN_SETTINGS
}

/**
 * What to offer for a permission. [shouldShowRationale] is false both before the first request
 * and after a permanent denial, so [askedBefore] (kept across restarts) tells them apart.
 */
fun permissionAction(granted: Boolean, shouldShowRationale: Boolean, askedBefore: Boolean): PermissionAction = when {
    granted -> PermissionAction.NONE
    shouldShowRationale -> PermissionAction.RATIONALE
    askedBefore -> PermissionAction.OPEN_SETTINGS
    else -> PermissionAction.REQUEST
}

/**
 * The notification prompt is for API 33 and later (POST_NOTIFICATIONS is a runtime permission from
 * Tiramisu), when not granted and not yet offered on this device; below it nothing is asked.
 */
fun shouldRequestNotificationPermission(sdkInt: Int, granted: Boolean, askedBefore: Boolean): Boolean =
    sdkInt >= Build.VERSION_CODES.TIRAMISU && !granted && !askedBefore

/**
 * In the "asked before, no rationale" state the system may still prompt (on Android 11+ a dialog
 * dismissed with Back is not a denial), so a tap asks first and opens the settings page only
 * when the answer is not a grant.
 */
fun shouldOpenSettingsAfterRequest(tapped: PermissionAction, granted: Boolean): Boolean =
    tapped == PermissionAction.OPEN_SETTINGS && !granted

/** Which permission prompts this device has shown; the flags survive restarts, not a phone change. */
@HiltViewModel
class DevicePermissionPromptsViewModel @Inject constructor(
    private val flags: DevicePromptFlags
) : ViewModel() {
    private val _cameraAsked = MutableStateFlow(flags.cameraAsked)
    val cameraAsked: StateFlow<Boolean> = _cameraAsked

    private val _notificationAsked = MutableStateFlow(flags.notificationAsked)
    val notificationAsked: StateFlow<Boolean> = _notificationAsked

    fun markCameraAsked() {
        flags.cameraAsked = true
        _cameraAsked.value = true
    }

    fun markNotificationAsked() {
        flags.notificationAsked = true
        _notificationAsked.value = true
    }
}

/**
 * The button of a denied camera permission: it asks, explains and asks, or, once the system
 * has refused before, asks again and opens the app's settings page if that is not granted either.
 */
@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun CameraPermissionButton(
    permissionState: PermissionState,
    modifier: Modifier = Modifier,
    viewModel: DevicePermissionPromptsViewModel = hiltViewModel()
) {
    val asked by viewModel.cameraAsked.collectAsState()
    val context = LocalContext.current
    val action = permissionAction(
        granted = false,
        shouldShowRationale = permissionState.status.shouldShowRationale,
        askedBefore = asked
    )
    var tapped by remember { mutableStateOf(PermissionAction.REQUEST) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (shouldOpenSettingsAfterRequest(tapped, granted)) {
            val appPage = Uri.fromParts("package", context.packageName, null)
            val settings = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appPage)
            runCatching { context.startActivity(settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
    if (action == PermissionAction.RATIONALE) {
        Text(
            text = stringResource(R.string.camera_permission_rationale),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
    }
    Button(
        modifier = modifier,
        onClick = {
            tapped = action
            viewModel.markCameraAsked()
            launcher.launch(Manifest.permission.CAMERA)
        }
    ) {
        Text(
            stringResource(
                if (action == PermissionAction.OPEN_SETTINGS) R.string.camera_permission_open_settings
                else R.string.grant_permission
            )
        )
    }
}
