package com.liftr.domain.repository

import com.liftr.domain.model.WorkoutDraft

/** Keeps the one workout in progress on disk until it is saved or discarded. */
interface WorkoutDraftRepository {
    /** The stored draft, or null when there is none or it cannot be read. */
    suspend fun load(): WorkoutDraft?

    /** Replaces the stored draft. A failed write is logged and leaves the previous one in place. */
    suspend fun save(draft: WorkoutDraft)

    /** Removes the stored draft, if any. */
    suspend fun clear()
}
