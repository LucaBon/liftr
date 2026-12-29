package com.liftr.ui.screens.workout

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.liftr.R
import com.liftr.ui.theme.Spacing

/** Track with the camera or type the set in. [onToggle] is called only for the other mode. */
@Composable
fun EntryModeChips(manual: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    // Over the camera picture the chip that is not selected needs a background to be read.
    val colors = FilterChipDefaults.filterChipColors(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        labelColor = MaterialTheme.colorScheme.onSurface
    )
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        FilterChip(
            selected = !manual,
            onClick = { if (manual) onToggle() },
            label = { Text(stringResource(R.string.mode_camera)) },
            colors = colors,
            modifier = Modifier.weight(1f)
        )
        FilterChip(
            selected = manual,
            onClick = { if (!manual) onToggle() },
            label = { Text(stringResource(R.string.mode_manual)) },
            colors = colors,
            modifier = Modifier.weight(1f)
        )
    }
}

/** The workout screen without the camera permission: ask for it, or log sets by hand. */
@Composable
fun NoCameraPanel(
    manual: Boolean,
    onToggleMode: () -> Unit,
    manualEntry: @Composable () -> Unit,
    permissionButton: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(Spacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.md, Alignment.Bottom)
    ) {
        if (!manual) {
            Text(
                text = stringResource(R.string.camera_permission_required),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center
            )
            permissionButton()
            Text(
                text = stringResource(R.string.camera_permission_manual_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        EntryModeChips(manual = manual, onToggle = onToggleMode)
        if (manual) manualEntry()
    }
}
