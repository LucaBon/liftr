package com.liftr.ui.components

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.liftr.R
import com.liftr.domain.model.PersonalRecord
import com.liftr.ui.common.label
import com.liftr.ui.theme.PrGold
import kotlinx.coroutines.delay

@Composable
fun PrCelebrationOverlay(
    records: List<PersonalRecord>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (records.isEmpty()) return

    // Auto-dismiss after 5 seconds
    LaunchedEffect(records) {
        delay(5000)
        onDismiss()
    }

    // Trophy bounce animation
    val infiniteTransition = rememberInfiniteTransition(label = "pr_bounce")
    val scale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(600, easing = EaseInOutCubic),
            repeatMode = RepeatMode.Reverse
        ),
        label = "trophy_scale"
    )

    // A window of its own, not a full-screen Box: the set summary is a bottom-sheet window,
    // and the PR is decided right after it opens, so a Box in the screen's composition
    // would sit behind the sheet and expire unseen. A Dialog is a separate top-level
    // application window, so it is above the sheet (a sub-window) whatever the order they
    // open in; it dims what is under it and leaves the sheet open when dismissed.
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = modifier
                .padding(32.dp)
                .widthIn(max = 480.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            )
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Default.EmojiEvents,
                    contentDescription = stringResource(R.string.pr_celebration_icon_description),
                    tint = PrGold,
                    modifier = Modifier
                        .size(64.dp)
                        .scale(scale)
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = stringResource(R.string.pr_celebration_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = PrGold,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(16.dp))

                records.forEach { record ->
                    Text(
                        text = record.exerciseType.label(),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "${recordLabel(record)}: ${record.value}",
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center
                    )
                    record.detail?.let { detail ->
                        Text(
                            text = stringResource(R.string.pr_detail_takeoff, detail),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(onClick = onDismiss) {
                    Text(stringResource(R.string.pr_celebration_dismiss))
                }
            }
        }
    }
}

private val EaseInOutCubic = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)
