package com.liftr.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.liftr.R
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.PersonalRecord
import com.liftr.domain.model.PersonalRecordType
import com.liftr.ui.common.label
import com.liftr.ui.theme.PrGold
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun PersonalRecordsCard(
    records: List<PersonalRecord>,
    /** Whether to name each record's exercise: needed when the list mixes several. */
    showExercise: Boolean,
    modifier: Modifier = Modifier
) {
    if (records.isEmpty()) return

    val dateFormat = remember { SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()) }

    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            records.forEachIndexed { index, record ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.EmojiEvents,
                            contentDescription = null,
                            tint = PrGold,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = recordLabel(record),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (showExercise) {
                                Text(
                                    text = record.exerciseType.label(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = dateFormat.format(Date(record.date)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = record.value,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        record.detail?.let { detail ->
                            Text(
                                text = stringResource(R.string.pr_detail_takeoff, detail),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (index < records.lastIndex) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                }
            }
        }
    }
}

/** Name of a record; a loaded jump's speed record is its takeoff speed, though stored as FASTEST_REP. */
@Composable
fun recordLabel(record: PersonalRecord): String =
    if (record.type == PersonalRecordType.FASTEST_REP && record.exerciseType == ExerciseType.LOADED_JUMP) {
        stringResource(R.string.pr_label_fastest_takeoff)
    } else {
        record.type.displayName
    }
