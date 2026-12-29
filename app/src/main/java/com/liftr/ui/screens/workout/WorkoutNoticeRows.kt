package com.liftr.ui.screens.workout

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.liftr.R
import com.liftr.ui.common.formatKg
import com.liftr.ui.common.label

/**
 * "Height not set" row of the workout screen's top stack. [onSetHeight] is null when leaving
 * the screen would ask a question first: the sentence stays, the action does not.
 */
@Composable
fun DefaultHeightBanner(
    onSetHeight: (() -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.96f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = stringResource(R.string.default_height_banner),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )
            if (onSetHeight != null) {
                TextButton(onClick = onSetHeight) { Text(stringResource(R.string.default_height_set)) }
            }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.default_height_dismiss)) }
        }
    }
}

/**
 * Failed analyses whose recording is still kept, as one persistent row of the top stack: with one
 * entry it names the set and the reason, with several it counts them. "Retry" and "Discard" act
 * on every entry that no analysis is working on; while all of them are busy the row shows progress
 * and no buttons. It stays until each entry is retried successfully or discarded.
 */
@Composable
fun FailedAnalysisRow(
    failed: List<FailedAnalysis>,
    onRetry: (String) -> Unit,
    onDiscard: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val actionable = failed.filter { it.actionsOffered }
    val busy = failed.size - actionable.size
    val several = actionable.size > 1
    val retryLabel = if (several) R.string.failed_analysis_retry_all else R.string.failed_analysis_retry
    val discardLabel = if (several) R.string.failed_analysis_discard_all else R.string.failed_analysis_discard
    val genericMessage = stringResource(R.string.analysis_failed)
    val text = when {
        actionable.isEmpty() && failed.none { it.retrying } -> stringResource(R.string.failed_analysis_finishing)
        actionable.isEmpty() -> stringResource(R.string.failed_analysis_retrying)
        several -> pluralStringResource(R.plurals.failed_analysis_many, actionable.size, actionable.size)
        else -> {
            val one = actionable.single()
            val what = one.exercise.label()
            val load = formatKg(one.weight.value)
            if (one.message.isBlank() || one.message.trim() == genericMessage) {
                stringResource(R.string.failed_analysis_one, what, load)
            } else {
                stringResource(R.string.failed_analysis_one_reason, what, load, one.message)
            }
        }
    }
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.96f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp)) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (busy > 0) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
            }
            if (actionable.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { actionable.forEach { onDiscard(it.recordingPath) } }) {
                        Text(stringResource(discardLabel))
                    }
                    TextButton(onClick = { actionable.forEach { onRetry(it.recordingPath) } }) {
                        Text(stringResource(retryLabel))
                    }
                }
            }
        }
    }
}
