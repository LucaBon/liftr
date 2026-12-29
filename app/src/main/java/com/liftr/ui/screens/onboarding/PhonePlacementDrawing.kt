package com.liftr.ui.screens.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.liftr.R

/** Where the phone goes: on a support at hip height, 2 to 3 metres to the side of the person. */
@Composable
internal fun PhonePlacementDrawing(modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.onPrimaryContainer
    val accent = MaterialTheme.colorScheme.primary
    val description = stringResource(R.string.onboarding_camera_drawing)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(190.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .clearAndSetSemantics { contentDescription = description }
    ) {
        Canvas(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp)) {
            drawLine(line.copy(alpha = 0.4f), Offset(0f, size.height), Offset(size.width, size.height), 2.dp.toPx())
            drawPhone(line, accent)
            drawLifter(line, accent)
            drawLine(
                color = accent,
                start = Offset(size.width * PHONE_X + 20.dp.toPx(), size.height * HIP_Y),
                end = Offset(size.width * LIFTER_X - 34.dp.toPx(), size.height * HIP_Y),
                strokeWidth = 2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))
            )
        }
        Text(
            text = stringResource(R.string.onboarding_camera_distance),
            style = MaterialTheme.typography.titleMedium,
            color = line,
            modifier = Modifier.align(Alignment.Center).padding(end = 48.dp, bottom = 28.dp)
        )
    }
}

/** The phone upright on a stand, its middle at the height of the hips. */
private fun DrawScope.drawPhone(line: Color, accent: Color) {
    val x = size.width * PHONE_X
    val hip = size.height * HIP_Y
    val phone = Size(22.dp.toPx(), 40.dp.toPx())
    drawRoundRect(
        color = line,
        topLeft = Offset(x - phone.width / 2, hip - phone.height / 2),
        size = phone,
        cornerRadius = CornerRadius(4.dp.toPx()),
        style = Stroke(3.dp.toPx())
    )
    drawCircle(accent, 4.dp.toPx(), Offset(x, hip))
    val top = Offset(x, hip + phone.height / 2)
    stroke(line, top, Offset(x, size.height), 3f)
    stroke(line, Offset(x - 14.dp.toPx(), size.height), Offset(x + 14.dp.toPx(), size.height), 3f)
}

/** Someone standing sideways to the phone, the end of the bar and its plate at the shoulders. */
private fun DrawScope.drawLifter(line: Color, accent: Color) {
    val x = size.width * LIFTER_X
    val shoulder = Offset(x, size.height * SHOULDER_Y)
    val hip = Offset(x - 3.dp.toPx(), size.height * HIP_Y)
    val knee = Offset(x + 4.dp.toPx(), size.height * KNEE_Y)
    val foot = Offset(x - 2.dp.toPx(), size.height - 3.dp.toPx())
    drawCircle(line, 11.dp.toPx(), Offset(x + 3.dp.toPx(), 11.dp.toPx()))
    stroke(line, shoulder, hip, 11f)
    stroke(line, hip, knee, 9f)
    stroke(line, knee, foot, 8f)
    stroke(line, foot, foot + Offset(13.dp.toPx(), 0f), 6f)
    drawCircle(accent, 20.dp.toPx(), shoulder, style = Stroke(4.dp.toPx()))
    drawCircle(accent, 4.dp.toPx(), shoulder)
}

private fun DrawScope.stroke(color: Color, from: Offset, to: Offset, widthDp: Float) =
    drawLine(color, from, to, widthDp.dp.toPx(), StrokeCap.Round)

private const val PHONE_X = 0.1f
private const val LIFTER_X = 0.82f
private const val SHOULDER_Y = 0.27f
private const val HIP_Y = 0.55f
private const val KNEE_Y = 0.77f
