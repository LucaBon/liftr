package com.liftr.domain.exercise

import com.liftr.domain.model.MovementPhase
import com.liftr.domain.model.PoseResult

/** A buffered rep frame with the phase detected for it. */
data class RepFrame(val pose: PoseResult, val phase: MovementPhase)
