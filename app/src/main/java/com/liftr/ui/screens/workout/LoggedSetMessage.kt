package com.liftr.ui.screens.workout

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import com.liftr.R

/**
 * Tells the athlete that [loggedSet] is in the workout, in a short snackbar.
 *
 * @param clear nothing covers the screen and no set runs, so the message can be read now;
 *   until then it waits
 * @param announced another message already says it: this one is dropped
 */
@Composable
fun LoggedSetMessage(
    loggedSet: LoggedSet?,
    clear: Boolean,
    announced: Boolean,
    snackbarHostState: SnackbarHostState,
    onShown: (LoggedSet) -> Unit
) {
    if (loggedSet == null) return
    val message = stringResource(R.string.set_logged_message, loggedSet.number)
    LaunchedEffect(loggedSet, clear, announced) {
        if (announced) {
            onShown(loggedSet)
        } else if (clear) {
            try {
                snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
            } finally {
                onShown(loggedSet)
            }
        }
    }
}
