package com.liftr.ui.screens.workout

import androidx.compose.runtime.compositionLocalOf

/** Width in dp of one cell unit of the rep score table at the default font size. */
private const val SCORE_CELL_UNIT_DP = 46f

/**
 * Width in dp of a rep score table cell of relative [weight]. It grows with the user's
 * [fontScale] (never shrinks below the default) so that text keeps its room and the table
 * becomes wider than the screen, where its horizontal scroll takes over.
 */
fun scoreCellWidthDp(weight: Float, fontScale: Float): Float = weight * SCORE_CELL_UNIT_DP * maxOf(fontScale, 1f)

/** The font scale cells of the scrolling score table size themselves by; null elsewhere (weighted cells). */
internal val LocalScoreTableFontScale = compositionLocalOf<Float?> { null }

/**
 * The font scale to size cells by: only above the default, where the table must scroll;
 * null keeps the weighted layout.
 */
fun scoreTableFixedFontScale(fontScale: Float): Float? = fontScale.takeIf { it > 1f }
