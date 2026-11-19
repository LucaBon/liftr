package com.liftr.service

import androidx.annotation.VisibleForTesting
import com.liftr.service.VideoAnalysisService.AnalysisState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-global, owner-keyed delivery of finished analyses. Kept a singleton
 * object (not Hilt-injected): the service and the screens that started the
 * analyses share it across the service's lifetime.
 */
object AnalysisResultBus {

    /** A finished analysis waiting for the screen that started it. */
    private class Finished(val owner: String, val state: AnalysisState)

    /** Deletes a video file; tests replace it. */
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    @Volatile
    internal var fileDeleter: (File) -> Unit = { it.delete() }

    @Volatile
    private var finished = MutableStateFlow<List<Finished>>(emptyList())
    private val releasedOwners = ConcurrentHashMap.newKeySet<String>()

    /**
     * Each finished analysis [owner] started, [AnalysisState.Complete] or
     * [AnalysisState.Error], in queue order and delivered once. Results wait
     * until collected, so none is lost while the screen isn't listening,
     * none overwrites another that finished just before it, and none
     * reaches a different workout.
     */
    fun results(owner: String): Flow<AnalysisState> = finished
        .map { all -> all.filter { it.owner == owner } }
        .filter { it.isNotEmpty() }
        .transform { mine ->
            finished.update { all -> all.filterNot { it in mine } }
            mine.forEach { emit(it.state) }
        }

    /**
     * [owner] is gone (its screen closed): drop its results, now and for
     * analyses still queued, with their videos, which nobody can open.
     */
    fun release(owner: String) {
        releasedOwners.add(owner)
        var dropped = emptyList<Finished>()
        finished.update { all ->
            dropped = all.filter { it.owner == owner }
            all - dropped.toSet()
        }
        dropped.forEach { deleteVideos(it.state) }
    }

    /** Only [VideoAnalysisService] may call this. */
    internal fun finish(owner: String, result: AnalysisState) {
        if (owner in releasedOwners) {
            deleteVideos(result)
        } else {
            finished.update { it + Finished(owner, result) }
        }
    }

    private fun deleteVideos(result: AnalysisState) {
        if (result is AnalysisState.Complete) {
            runCatching { fileDeleter(File(result.recordedVideoPath)) }
            result.sourceVideoPath?.let { runCatching { fileDeleter(File(it)) } }
        }
    }

    /** Back to the initial state and the real deleter, for tests. */
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    internal fun reset() {
        // A fresh flow, so collectors another test left subscribed are detached, not resumed.
        finished = MutableStateFlow(emptyList())
        releasedOwners.clear()
        fileDeleter = { it.delete() }
    }
}

/** How a run of [VideoAnalysisService] ended, for deciding which files go. */
internal sealed interface AnalysisEnd {
    /** The analysis produced a summary. */
    data class Finished(val annotatedPath: String?, val keepForTap: Boolean) : AnalysisEnd

    /** It failed: the recording may be the only copy of a live set, so it stays. */
    data object Failed : AnalysisEnd

    /**
     * The analysis finished but a timeout or destroy had already ended its request with an
     * error naming the raw recording: that file stays, and the export nobody will see goes.
     */
    data class Superseded(val annotatedPath: String?) : AnalysisEnd
}

/**
 * The raw recording [video] goes once an annotated export exists, unless
 * [AnalysisEnd.Finished.keepForTap]: the lifter can still tap the plate and
 * analyze again. A failed analysis deletes nothing.
 */
internal fun recordingsToDelete(end: AnalysisEnd, video: File): List<File> = when (end) {
    is AnalysisEnd.Finished -> if (end.annotatedPath != null && !end.keepForTap) listOf(video) else emptyList()
    AnalysisEnd.Failed -> emptyList()
    is AnalysisEnd.Superseded -> listOfNotNull(end.annotatedPath?.let(::File))
}

/**
 * One queued analysis' claim on a single terminal result. Every path that can end
 * the request (finished, failed, service timeout, destroy) goes through [finish],
 * so the owner gets exactly one result: a late second path is dropped.
 */
internal class AnalysisTicket(val owner: String, val video: File, val exercise: String = "unknown") {
    private val done = AtomicBoolean(false)

    /** Delivers [result] to the owner unless this request already ended; true if it was delivered. */
    fun finish(result: AnalysisState): Boolean {
        if (!done.compareAndSet(false, true)) return false
        AnalysisResultBus.finish(owner, result)
        return true
    }
}

/**
 * Ends every ticket that has no result yet with an error that keeps its recording, and returns
 * the ones this call ended (a ticket that already had its result is not in the list).
 */
internal fun failOpenTickets(tickets: Iterable<AnalysisTicket>, message: String): List<AnalysisTicket> =
    tickets.filter { it.finish(failedAnalysis(it.video, message, message)) }

/** A failed analysis of [video], which stays on disk: the retention sweep removes it. */
internal fun failedAnalysis(video: File, message: String?, fallback: String): AnalysisState.Error =
    AnalysisState.Error(message ?: fallback, recordingPath = video.absolutePath)

/**
 * Claims [ticket] for a finished analysis and says which files then go. Claiming comes first
 * so that a timeout or destroy that already ended the request with an error naming the raw
 * recording keeps it: the loser deletes only its own annotated export.
 */
internal fun claimComplete(
    ticket: AnalysisTicket,
    complete: AnalysisState.Complete,
    annotatedPath: String?,
    keepForTap: Boolean
): AnalysisEnd =
    if (ticket.finish(complete)) {
        AnalysisEnd.Finished(annotatedPath, keepForTap)
    } else {
        AnalysisEnd.Superseded(annotatedPath)
    }
