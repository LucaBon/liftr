package com.liftr.service

import com.liftr.domain.usecase.AnalyzeVideoUseCase

/**
 * Decides which progress updates of ONE analysis are worth publishing: the first,
 * the last, any whose integer percent changed, and otherwise one per
 * [minIntervalMs]. Frames arrive far faster than a notification or a screen can
 * use them. Create one per analysis: the service is long-lived, and a shared
 * instance would carry the previous analysis' percent and time into the next.
 */
class ProgressThrottle(
    private val clock: () -> Long,
    private val minIntervalMs: Long = DEFAULT_INTERVAL_MS
) {
    private var published = false
    private var publishLastUsed = false
    private var lastPercent = -1
    private var lastPublishedAt = 0L

    /**
     * @param last True for the final update of the analysis: the first one is always
     *   published, later ones follow the normal rule (a rep's 100% repeats in a tight loop,
     *   and an underestimated frame count makes every trailing frame look last).
     */
    @Synchronized
    fun shouldPublish(percent: Int, last: Boolean = false): Boolean {
        val now = clock()
        val lastPass = last && !publishLastUsed
        val publish = lastPass || !published || percent != lastPercent || now - lastPublishedAt >= minIntervalMs
        if (last) publishLastUsed = true
        if (publish) {
            published = true
            lastPercent = percent
            lastPublishedAt = now
        }
        return publish
    }

    private var notified = false
    private var notifyLastUsed = false
    private var lastNotifiedAt = 0L

    /**
     * Notifications are held to time alone, whatever the percent does: the system sheds
     * more than about 5 updates a second, and a short clip changes percent on every frame.
     */
    @Synchronized
    fun shouldNotify(last: Boolean = false): Boolean {
        val now = clock()
        val lastPass = last && !notifyLastUsed
        val notify = lastPass || !notified || now - lastNotifiedAt >= minIntervalMs
        if (last) notifyLastUsed = true
        if (notify) {
            notified = true
            lastNotifiedAt = now
        }
        return notify
    }

    companion object {
        const val DEFAULT_INTERVAL_MS = 250L
        private const val PERCENT = 100

        fun percentOf(progress: AnalyzeVideoUseCase.Progress): Int = (progress.percentComplete * PERCENT).toInt()

        /**
         * The dense jump pass reports currentFrame == totalFrames on every frame, and an
         * unknown frame count is raised to 1, so only the percent says the analysis is at its end.
         */
        fun isLast(progress: AnalyzeVideoUseCase.Progress): Boolean = progress.percentComplete >= 1f
    }
}
