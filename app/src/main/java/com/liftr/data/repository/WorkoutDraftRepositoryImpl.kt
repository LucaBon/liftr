package com.liftr.data.repository

import android.content.Context
import com.liftr.data.local.database.entities.RepEntity
import com.liftr.data.local.database.entities.SetEntity
import com.liftr.data.mapper.RepMapper
import com.liftr.data.mapper.SetMapper
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.WorkoutDraft
import com.liftr.domain.repository.WorkoutDraftRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The draft as one JSON file in private storage, outside backups and transfers. It is written
 * beside the old one and then moved over it, so a kill mid-write leaves the previous draft.
 */
@Singleton
class WorkoutDraftRepositoryImpl @Inject constructor(
    @ApplicationContext context: Context,
    private val setMapper: SetMapper,
    private val repMapper: RepMapper,
    private val logger: Logger
) : WorkoutDraftRepository {

    @Serializable
    private data class StoredDraft(val startedAtMs: Long, val sets: List<StoredSet>)

    @Serializable
    private data class StoredSet(val set: SetEntity, val reps: List<RepEntity>)

    // A NaN measurement must not cost the athlete the whole draft.
    private val json = Json { ignoreUnknownKeys = true; allowSpecialFloatingPointValues = true }
    private val mutex = Mutex()
    private val file by lazy { File(context.noBackupFilesDir, FILE_NAME) }

    override suspend fun load(): WorkoutDraft? = onDisk("read") {
        if (!file.exists()) return@onDisk null
        val stored = json.decodeFromString<StoredDraft>(file.readText())
        WorkoutDraft(
            startedAtMs = stored.startedAtMs,
            sets = stored.sets.map { s -> setMapper.toDomain(s.set, s.reps.map { repMapper.toDomain(it) }) }
        ).takeIf { it.sets.isNotEmpty() }
    }

    override suspend fun save(draft: WorkoutDraft) {
        onDisk("write") {
            val stored = StoredDraft(
                draft.startedAtMs,
                draft.sets.map { StoredSet(setMapper.toEntity(it), it.reps.map(repMapper::toEntity)) }
            )
            val next = File(file.parentFile, "$FILE_NAME.tmp")
            next.writeText(json.encodeToString(stored))
            Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    override suspend fun clear() {
        onDisk("clear") { Files.deleteIfExists(file.toPath()) }
    }

    private suspend fun <T> onDisk(action: String, block: () -> T): T? = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching(block)
                .onFailure { logger.e(TAG, "Could not $action the workout draft", it) }
                .getOrNull()
        }
    }

    private companion object {
        const val TAG = "WorkoutDraftRepository"
        const val FILE_NAME = "workout_draft.json"
    }
}
