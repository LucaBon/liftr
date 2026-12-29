package com.liftr.ui.screens.workout

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.liftr.R

/**
 * The workout screen's top bar. From the first logged set on it also says how many sets the
 * workout holds and offers "Finish", so that ending a workout does not depend on pressing Back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkoutTopBar(completedSets: Int, onBack: () -> Unit, onFinish: () -> Unit) {
    TopAppBar(
        title = {
            Column {
                Text(
                    text = stringResource(R.string.workout_title),
                    // Two lines and a button share the bar: a smaller title keeps its word whole.
                    style = if (completedSets > 0) MaterialTheme.typography.titleMedium else LocalTextStyle.current,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (completedSets > 0) {
                    Text(
                        text = pluralStringResource(R.plurals.workout_sets_logged, completedSets, completedSets),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.content_desc_back)
                )
            }
        },
        actions = {
            if (completedSets > 0) {
                Button(onClick = onFinish, modifier = Modifier.padding(end = 8.dp)) {
                    Text(stringResource(R.string.workout_finish), maxLines = 1)
                }
            }
        }
    )
}
