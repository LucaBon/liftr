package com.liftr.ui.screens.workout

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.liftr.R

/**
 * What to do with the [completedSets] sets of this workout: save them, go on training, or delete
 * them. Deleting cannot be undone, so it is asked a second time before [onDiscard] is called.
 */
@Composable
fun FinishWorkoutDialog(
    completedSets: Int,
    onSave: () -> Unit,
    onContinue: () -> Unit,
    onDiscard: () -> Unit
) {
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    if (confirmDiscard) {
        DiscardWorkoutDialog(completedSets, onDiscard = onDiscard, onKeep = { confirmDiscard = false })
        return
    }
    AlertDialog(
        onDismissRequest = onContinue,
        title = { Text(stringResource(R.string.save_workout_title)) },
        text = { Text(pluralStringResource(R.plurals.save_workout_message, completedSets, completedSets)) },
        confirmButton = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = onSave, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.save_workout_save))
                }
                OutlinedButton(onClick = onContinue, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.save_workout_continue))
                }
                DestructiveTextButton(
                    text = stringResource(R.string.save_workout_discard),
                    onClick = { confirmDiscard = true },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    )
}

@Composable
private fun DiscardWorkoutDialog(completedSets: Int, onDiscard: () -> Unit, onKeep: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.discard_workout_title)) },
        text = { Text(pluralStringResource(R.plurals.discard_workout_message, completedSets, completedSets)) },
        confirmButton = {
            Button(
                onClick = onDiscard,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) {
                Text(stringResource(R.string.discard_workout_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onKeep) { Text(stringResource(R.string.discard_workout_keep)) }
        }
    )
}

/** A text button in the error colour, for actions that delete something. */
@Composable
fun DestructiveTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
    ) {
        Text(text)
    }
}
