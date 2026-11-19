package com.liftr.service

import com.liftr.infrastructure.crash.CrashLog
import kotlinx.coroutines.CancellationException

/**
 * Decides what the failure journal (the local crash log) records about video analyses, kept
 * free of the service so it can be tested. One entry per analysis that failed or could not run;
 * a real cancellation is not a failure and writes nothing.
 */
internal class AnalysisJournal(private val crashLog: CrashLog) {

    /** A start that ran no analysis; [exercise] is whatever the start carried, or null. */
    fun refused(exercise: String?, reason: String) {
        crashLog.recordAnalysisFailure(exercise ?: UNKNOWN_EXERCISE, reason, null, reason)
    }

    /** Tickets the service ended with an error (queue closed, timeout, destroy): one entry each. */
    fun ended(tickets: List<AnalysisTicket>, stage: String) {
        tickets.forEach { crashLog.recordAnalysisFailure(it.exercise, stage, null, stage) }
    }

    /** The journal of one analysis run, which tracks how far it got. */
    fun run(exercise: String) = Run(exercise)

    inner class Run(private val exercise: String) {
        @Volatile
        private var phase: String = STAGE_SETUP

        @Volatile
        private var percent = 0

        /** How far the run got, in words; the decode stage carries the progress percent. */
        val stage: String
            get() = if (phase == STAGE_DECODE) "$STAGE_DECODE, $percent%" else phase

        fun checkingPoseModel() {
            phase = STAGE_POSE_MODEL
        }

        fun decoding(percent: Int) {
            phase = STAGE_DECODE
            this.percent = percent
        }

        /** Frames are done, the result is being handed over. */
        fun finishing() {
            phase = STAGE_FINISHING
        }

        fun renderingAnnotatedVideo() {
            phase = STAGE_ANNOTATED_VIDEO
        }

        /** The run ended without an exception, for [reason]. */
        fun failed(stage: String, reason: String) {
            phase = stage
            crashLog.recordAnalysisFailure(exercise, stage, null, reason)
        }

        /**
         * The run threw [error]. A [CancellationException] while the job is no longer
         * [jobActive] is the service going down: not a failure, nothing is written.
         */
        fun failed(error: Throwable, jobActive: Boolean) {
            if (error is CancellationException && !jobActive) return
            crashLog.recordAnalysisFailure(exercise, stage, error)
        }
    }

    companion object {
        const val STAGE_SETUP = "setup"
        const val STAGE_POSE_MODEL = "pose model check"
        const val STAGE_DECODE = "decode and pose"
        const val STAGE_FINISHING = "finishing"
        const val STAGE_ANNOTATED_VIDEO = "annotated video"
        const val STAGE_REFUSED_FOREGROUND = "start refused (foreground)"
        const val STAGE_REFUSED_PARAMETERS = "start refused (missing parameters)"
        const val STAGE_REFUSED_RECORDING = "start refused (recording missing)"
        const val STAGE_QUEUE_CLOSED = "queue closed"
        const val STAGE_TIMED_OUT = "timed out"
        const val STAGE_DESTROYED = "service destroyed"
        private const val UNKNOWN_EXERCISE = "unknown"
    }
}
