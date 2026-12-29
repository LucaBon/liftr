package com.liftr.ui.screens.workout

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.liftr.R
import com.liftr.domain.model.BarTrackSource
import com.liftr.domain.model.CameraView
import com.liftr.domain.model.ScoreGrade
import com.liftr.domain.model.SetSummary
import com.liftr.ui.common.depthPartLabelRes
import com.liftr.ui.common.formatKg
import com.liftr.ui.common.label
import com.liftr.ui.common.labelRes
import com.liftr.ui.components.VideoPreviewCard
import com.liftr.ui.components.common.StatItem
import com.liftr.ui.components.common.StatRow
import com.liftr.ui.theme.Spacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetSummarySheet(
    summary: SetSummary,
    onDismiss: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    annotatedVideo: AnnotatedVideoInfo? = null,
    playbackIsAnnotated: Boolean = false,
    videoActions: SummaryVideoActions = SummaryVideoActions(),
    plateReanalysis: PlateReanalysis? = null,
    loadPlateFrame: suspend (String) -> Bitmap? = { null },
    onPlateTapped: (Pair<Float, Float>) -> Unit = {}
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        SetSummaryContent(
            summary = summary,
            onDismiss = onDismiss,
            video = annotatedVideo?.let { video ->
                {
                    // The clip has the skeleton, the speed and the rep count burned in.
                    VideoPreviewCard(
                        videoPath = video.path,
                        sizeBytes = video.sizeBytes,
                        isAnnotated = playbackIsAnnotated,
                        savedToGallery = video.savedToGallery,
                        onShare = videoActions.onShare,
                        onSaveToGallery = videoActions.onSave,
                        onDelete = videoActions.onDelete
                    )
                }
            },
            plateNotice = if (summary.barIsEstimated) {
                { PlateNotFoundNotice(plateReanalysis, loadPlateFrame, onPlateTapped) }
            } else null
        )
    }
}

/**
 * How the set went, in the order it matters: the score, the best thing, the one to correct. The
 * numbers behind it wait under "Details". The close button stays on screen while the rest scrolls.
 */
@Composable
fun SetSummaryContent(
    summary: SetSummary,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    video: (@Composable () -> Unit)? = null,
    plateNotice: (@Composable () -> Unit)? = null
) {
    Column(modifier = modifier.padding(horizontal = Spacing.md).padding(bottom = Spacing.md)) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            SummaryHeader(summary)
            SummaryProblems(summary)
            when {
                summary.completedReps.value == 0 -> {
                    Text(
                        text = stringResource(R.string.set_summary_no_reps),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    // Showing where the plate is may find the reps.
                    plateNotice?.invoke()
                    video?.invoke()
                }
                else -> {
                    if (summary.exerciseType.isJumpExercise()) JumpHeadline(summary) else ScoreHeadline(summary)
                    SetHighlightCards(summary)
                    video?.invoke()
                    SetSummaryDetails(summary, plateNotice)
                }
            }
        }
        Button(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm)
        ) {
            Text(stringResource(R.string.set_summary_dismiss))
        }
    }
}

@Composable
private fun SummaryHeader(summary: SetSummary) {
    val weight = if (summary.exerciseType.hasExternalLoad()) " \u00B7 ${formatKg(summary.weight.value)}" else ""
    Column {
        Text(
            text = stringResource(R.string.set_summary_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = summary.exerciseType.label() + weight + " \u00B7 " + pluralStringResource(
                R.plurals.set_summary_reps_format,
                summary.targetReps.value,
                summary.completedReps.value,
                summary.targetReps.value
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Why the numbers may be wrong: read before them. */
@Composable
private fun SummaryProblems(summary: SetSummary) {
    val isJump = summary.exerciseType.isJumpExercise()
    val problems = listOfNotNull(
        (if (isJump) R.string.jump_filmed_from_front else R.string.lift_filmed_from_front)
            .takeIf { summary.cameraView == CameraView.FRONT },
        R.string.jump_head_out_of_frame.takeIf { summary.headOutOfFrame },
        R.string.video_speed_suspect.takeIf { summary.videoSpeedSuspect },
        R.string.jump_all_suspect.takeIf { isJump && summary.allJumpsSuspect }
    )
    problems.forEach { problem ->
        Text(
            text = stringResource(problem),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }
}

/** Without a scored rep there is no score: a zero would be read as a bad set. */
@Composable
private fun ScoreHeadline(summary: SetSummary) {
    if (summary.repScores.isEmpty()) return
    val exercise = summary.exerciseType
    val parts = listOfNotNull(
        exercise.depthPartLabelRes.takeIf { exercise.scoresDepth() },
        R.string.set_summary_bar_path_header.takeIf { exercise.scoresBarPath() },
        R.string.set_summary_tempo_header,
        R.string.set_summary_form_header
    ).map { stringResource(it).lowercase() }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        ScoreBar(score = summary.overallScore, grade = summary.overallGrade)
        Text(
            text = stringResource(R.string.set_summary_score_explained, parts.joinToString(", ")),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Depth, bar path and tempo do not apply to a jump: what counts is how high it went. */
@Composable
private fun JumpHeadline(summary: SetSummary) {
    val best = summary.bestJumpHeight ?: return
    val average = summary.avgJumpHeight
    StatRow {
        StatItem(
            label = stringResource(R.string.set_summary_best_jump),
            value = stringResource(R.string.jump_height_cm, best.value * 100),
            valueStyle = MaterialTheme.typography.headlineMedium
        )
        if (average != null && summary.repJumpHeights.size > 1) {
            StatItem(
                label = stringResource(R.string.set_summary_avg_jump),
                value = stringResource(R.string.jump_height_cm, average.value * 100),
                valueStyle = MaterialTheme.typography.headlineMedium
            )
        }
    }
}

@Composable
fun ScoreBar(score: Int, grade: ScoreGrade) {
    val gradeColor = Color(grade.colorHex)

    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "$score/100",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = gradeColor
            )
            Text(
                text = stringResource(grade.labelRes),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = gradeColor
            )
        }
        Spacer(modifier = Modifier.height(Spacing.xs))
        LinearProgressIndicator(
            progress = { score / 100f },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp),
            color = gradeColor,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
    }
}

/** The plate was not found: speeds and bar path come from the body. */
internal val SetSummary.barIsEstimated: Boolean
    get() = exerciseType.tracksBarPlate() && barTrackSource == BarTrackSource.LANDMARKS
