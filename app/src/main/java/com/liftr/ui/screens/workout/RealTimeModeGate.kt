package com.liftr.ui.screens.workout

import com.liftr.BuildConfig
import javax.inject.Inject

/**
 * Whether the legacy real-time analysis mode may be used at all. It is a development
 * comparison tool: a release build always records, then analyzes. Open so tests can
 * set it without reading [BuildConfig] inside the ViewModels.
 */
open class RealTimeModeGate @Inject constructor() {
    open val allowed: Boolean = BuildConfig.DEBUG
}
