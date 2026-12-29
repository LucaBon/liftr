package com.liftr.domain.model

/**
 * Camera alignment issues that can affect measurement accuracy
 */
enum class AlignmentIssue {
    NONE,           // Camera is properly aligned
    TILTED,         // Camera is tilted (rotated)
    SIDE_VIEW,      // Viewing from side angle instead of front
    TILTED_AND_SIDE,// Both issues present
    OFF_CENTER,     // Body not centered in frame (lens distortion risk)
    INSUFFICIENT_LANDMARKS // Landmarks missing, hidden or degenerate: alignment cannot be judged
}
