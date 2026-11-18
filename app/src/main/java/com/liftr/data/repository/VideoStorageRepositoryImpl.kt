package com.liftr.data.repository

import android.content.Context
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.RecordingInfo
import com.liftr.domain.repository.VideoStorageRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stores workout recordings in `filesDir/recordings/`. Filenames encode the
 * exercise type and start timestamp: `{exercise}_{timestamp}.mp4`.
 */
@Singleton
class VideoStorageRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val logger: Logger
) : VideoStorageRepository {

    private fun resolveRecordingsDir(): File =
        File(context.filesDir, RECORDINGS_DIR).also { it.mkdirs() }

    private fun resolveAnnotatedDir(): File =
        File(resolveRecordingsDir(), ANNOTATED_DIR).also { it.mkdirs() }

    override fun getRecordingFile(exerciseType: ExerciseType, timestamp: Long): File {
        val name = "${exerciseType.name.lowercase()}_$timestamp.mp4"
        return File(resolveRecordingsDir(), name)
    }

    override fun getAnnotatedFile(exerciseType: ExerciseType, timestamp: Long): File {
        val name = "liftr_${exerciseType.name.lowercase()}_$timestamp.mp4"
        return File(resolveAnnotatedDir(), name)
    }

    override fun getRecordingsDir(): File = resolveRecordingsDir()

    override fun deleteRecording(file: File): Boolean =
        runCatching { file.exists() && file.delete() }.getOrDefault(false)

    /**
     * Total bytes held by recordings, including the `annotated/` subdirectory.
     * A flat `listFiles()` sum reported only the raw recordings and silently
     * understated usage by the size of every annotated export.
     */
    override fun getStorageUsedBytes(): Long = usedBytesUnder(resolveRecordingsDir())

    /**
     * Deletes recordings older than [maxAgeMs].
     *
     * Walks recursively: `listFiles()` returns the `annotated/` directory too,
     * and `File.delete()` on a non-empty directory silently returns false, so
     * annotated exports were never reclaimable. Only files are removed — the
     * directories themselves are kept so nothing has to recreate them.
     *
     * Age is taken from the file's last-modified time, so a recording that is
     * still being written or analysed (seconds old) can never be caught by a
     * sane retention window.
     */
    override fun cleanupOldRecordings(maxAgeMs: Long) {
        val cutoff = System.currentTimeMillis() - maxAgeMs
        val (deletedCount, freedBytes) = deleteFilesOlderThan(resolveRecordingsDir(), cutoff) { file ->
            logger.w(TAG, "Could not delete stale recording: ${file.name}")
        }

        if (deletedCount > 0) {
            logger.i(TAG, "Retention: removed $deletedCount recording(s), freed ${freedBytes / 1_048_576} MB")
        }
    }

    override fun getAllRecordings(): List<RecordingInfo> {
        return resolveRecordingsDir().listFiles()
            ?.filter { it.extension == "mp4" }
            ?.map { file ->
                val (exerciseType, parsedTimestamp) = parseRecordingName(file.nameWithoutExtension)
                val timestamp = parsedTimestamp ?: file.lastModified()
                RecordingInfo(
                    file = file,
                    exerciseType = exerciseType,
                    timestamp = timestamp,
                    sizeBytes = file.length()
                )
            }
            ?.sortedByDescending { it.timestamp }
            ?: emptyList()
    }

    companion object {
        private const val TAG = "VideoStorageRepository"
        private const val RECORDINGS_DIR = "recordings"
        private const val ANNOTATED_DIR = "annotated"
    }
}

/** Total bytes of every file under [root], recursively (the `annotated/` subdirectory included). */
internal fun usedBytesUnder(root: File): Long =
    root.walkTopDown()
        .filter { it.isFile }
        .sumOf { it.length() }

/**
 * Deletes every file under [root] (recursively) last modified before [cutoffMs].
 * Directories are kept. Returns the number of files deleted and the bytes freed;
 * [onFailure] is called for each file that could not be deleted.
 */
internal fun deleteFilesOlderThan(
    root: File,
    cutoffMs: Long,
    onFailure: (File) -> Unit = {}
): Pair<Int, Long> {
    var deletedCount = 0
    var freedBytes = 0L
    root.walkBottomUp()
        .filter { it.isFile && it.lastModified() < cutoffMs }
        .forEach { file ->
            val size = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) {
                deletedCount++
                freedBytes += size
            } else {
                onFailure(file)
            }
        }
    return deletedCount to freedBytes
}

/**
 * Parses a recording name without extension, `{exercise}_{timestamp}`. Exercise
 * names contain underscores themselves (front_squat, bench_press), so the split
 * is anchored at the LAST underscore. Unknown exercise falls back to BACK_SQUAT;
 * an unparseable timestamp is null.
 */
internal fun parseRecordingName(nameWithoutExtension: String): Pair<ExerciseType, Long?> {
    val type = runCatching {
        ExerciseType.valueOf(nameWithoutExtension.substringBeforeLast('_').uppercase())
    }.getOrDefault(ExerciseType.BACK_SQUAT)
    val timestamp = nameWithoutExtension.substringAfterLast('_').toLongOrNull()
    return type to timestamp
}
