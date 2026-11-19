package com.liftr.ui.screens.workout

import com.liftr.BuildConfig
import javax.inject.Inject

/**
 * Gates the development-only features. They are comparison tools, parked for later
 * work: a release build always records, then analyzes. Open so tests can set the
 * values without reading [BuildConfig] inside the ViewModels.
 */
open class RealTimeModeGate @Inject constructor() {
    /** Whether the legacy real-time analysis mode may be used at all. */
    open val allowed: Boolean = BuildConfig.DEBUG

    /**
     * Whether the approximate live rep counter may be used. It failed its check on the
     * phone (missed and extra counts on back and front squat), so release builds hide it
     * and ignore a stored setting.
     */
    open val repCounterAllowed: Boolean = BuildConfig.DEBUG

    /** Whether the About screen offers to force a native crash, to check the crash log on a phone. */
    open val nativeCrashAllowed: Boolean = BuildConfig.DEBUG
}
