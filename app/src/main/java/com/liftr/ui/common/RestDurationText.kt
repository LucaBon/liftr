package com.liftr.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.liftr.R

private const val SECONDS_PER_MINUTE = 60

/** "45 s", "2 min", "1 min 30 s". */
@Composable
fun restDurationText(seconds: Int): String = when {
    seconds < SECONDS_PER_MINUTE -> stringResource(R.string.duration_seconds, seconds)
    seconds % SECONDS_PER_MINUTE == 0 -> stringResource(R.string.duration_minutes, seconds / SECONDS_PER_MINUTE)
    else -> stringResource(
        R.string.duration_minutes_seconds,
        seconds / SECONDS_PER_MINUTE,
        seconds % SECONDS_PER_MINUTE
    )
}
