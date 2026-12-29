package com.liftr.ui.screens.workout

/** What the video in the summary can be asked to do. */
class SummaryVideoActions(
    val onShare: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onDelete: () -> Unit = {}
)
