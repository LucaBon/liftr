package com.liftr.ui.screens.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.liftr.R

private const val DIGIT_FRACTION_OF_SMALLER_SIDE = 0.4f
private val DIGIT_MAX = 200.dp
private val TOP_STACK_CLEARANCE = 64.dp

/**
 * The get-ready countdown over the preview: the seconds left in a very large number, readable
 * from the bar. The digit is sized from the space it has (not from the font scale) and sits in
 * the upper part, so the setup panel at the bottom never covers it. A tap anywhere cancels.
 * TalkBack speaks the sentence each second.
 */
@Composable
fun CountdownOverlay(secondsLeft: Int, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val description = pluralStringResource(R.plurals.countdown_a11y, secondsLeft, secondsLeft)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.35f))
            .clickable(onClickLabel = stringResource(R.string.countdown_cancel), role = Role.Button, onClick = onCancel)
            .semantics {
                contentDescription = description
                liveRegion = LiveRegionMode.Polite
            },
        contentAlignment = Alignment.TopCenter
    ) {
        val digit = min(min(maxWidth, maxHeight) * DIGIT_FRACTION_OF_SMALLER_SIDE, DIGIT_MAX)
        val size = with(LocalDensity.current) { digit.toSp() }
        Text(
            text = secondsLeft.toString(),
            modifier = Modifier
                .padding(top = TOP_STACK_CLEARANCE)
                .clearAndSetSemantics { },
            style = MaterialTheme.typography.displayLarge,
            fontSize = size,
            lineHeight = size,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
    }
}
