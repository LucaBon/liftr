package com.liftr.infrastructure.crash

import android.os.Process

/**
 * Debug-only: kills the app with a native crash, to check that the exit record shows up in the
 * log. A SIGSEGV sent to the own process is handled by Android's native crash handler like a
 * real fault, and the Java exception handler never runs. Callers must check a gate first.
 */
object NativeCrashTrigger {
    private const val SIGSEGV = 11

    fun trigger() = Process.sendSignal(Process.myPid(), SIGSEGV)
}
