package com.liftr.infrastructure.crash

import android.content.Context
import android.os.Build
import com.liftr.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The local crash log: one small text file per entry under `filesDir/crash/`. It holds uncaught
 * exceptions, native crash and ANR records Android keeps for the app, and one entry per failed
 * analysis. Nothing leaves the phone unless the person shares the bundle ([bundle]); the folder
 * is not in any backup rule.
 *
 * The folder is capped at [MAX_FILES] files and [MAX_TOTAL_BYTES] bytes, oldest dropped first.
 * Every write is synchronous, small and never throws, so it is safe in a dying process.
 */
@Singleton
class CrashLog(
    private val dir: File,
    private val device: DeviceInfo,
    private val exportDir: File? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxFiles: Int = MAX_FILES,
    private val maxTotalBytes: Long = MAX_TOTAL_BYTES
) {
    @Inject constructor(@ApplicationContext context: Context) : this(
        dir = File(context.filesDir, DIR_NAME),
        exportDir = File(context.cacheDir, EXPORT_DIR_NAME),
        device = DeviceInfo(
            app = "${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE})",
            android = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            device = "${Build.MANUFACTURER} ${Build.MODEL}"
        )
    )

    private val sequence = AtomicInteger()

    /** Installs the default handler: it records the exception, then calls the previous handler. */
    fun installUncaughtExceptionHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // The previous handler must run whatever happens here: it ends the process.
            try {
                recordCrash(thread.name, error)
            } catch (_: Throwable) {
                // Nothing more can be done in a dying process.
            } finally {
                previous?.uncaughtException(thread, error)
            }
        }
    }

    fun recordCrash(threadName: String, error: Throwable) {
        val body = try {
            // An OutOfMemoryError cannot afford a full printStackTrace: keep the head only.
            if (error is OutOfMemoryError) cheapTrace(error) else stackTrace(error)
        } catch (_: Throwable) {
            runCatching { cheapTrace(error) }.getOrDefault("(stack trace unavailable)")
        }
        write(CrashEntry(CrashKind.CRASH, clock(), listOf("thread" to threadName), body))
    }

    /**
     * One entry for a failed analysis. [stage] says how far it got; [error] is null when the
     * failure had no exception, and [message] then says what happened. Only the exercise name,
     * stage and exception text are kept.
     */
    fun recordAnalysisFailure(exercise: String, stage: String, error: Throwable?, message: String? = null) {
        write(
            CrashEntry(
                kind = CrashKind.ANALYSIS_FAILURE,
                timeMs = clock(),
                fields = listOf(
                    "exercise" to exercise,
                    "stage" to stage,
                    "exception" to (error?.javaClass?.name ?: "none"),
                    "message" to (error?.message ?: message ?: "")
                )
            )
        )
    }

    /**
     * Records the native crashes and ANRs in [records] that are newer than the last ones seen.
     * Blocking file work: call it off the main thread.
     */
    fun recordExits(records: List<ExitRecord>) {
        runCatching {
            val marker = File(dir, LAST_EXIT_FILE)
            val versionMarker = File(dir, LAST_VERSION_FILE)
            val seen = runCatching { marker.readText().trim().toLong() }.getOrDefault(0L)
            // The exits belong to earlier launches: stamp them with the version that wrote the marker.
            val previousApp = runCatching { versionMarker.readText().trim() }.getOrNull()
                ?.takeIf { it.isNotEmpty() }?.let { "$it (previous launch)" } ?: "unknown"
            records.filter { it.timestampMs > seen }
                .sortedBy { it.timestampMs }
                .forEach { record -> ExitInfoMapper.toEntry(record)?.let { write(it, device.copy(app = previousApp)) } }
            dir.mkdirs()
            val newest = records.maxOfOrNull { it.timestampMs } ?: 0L
            if (newest > seen) marker.writeText(newest.toString())
            versionMarker.writeText(device.app)
        }
    }

    /** The number of entries in the folder. */
    fun entryCount(): Int = entryFiles().size

    /** All entries, oldest first, as one text; null when there are none. */
    fun bundle(): String? {
        val files = entryFiles()
        if (files.isEmpty()) return null
        return buildString {
            appendLine("Liftr crash log, ${files.size} entries")
            files.forEach { file ->
                appendLine()
                appendLine("==== ${file.name} ====")
                append(runCatching { file.readText() }.getOrDefault("(unreadable)\n"))
            }
        }
    }

    /** Deletes the entries and the copies a share left in the export cache. */
    fun clear() {
        entryFiles().forEach { it.delete() }
        exportDir?.listFiles { f -> f.name.startsWith(SHARE_FILE_PREFIX) }?.forEach { it.delete() }
    }

    private fun write(entry: CrashEntry, info: DeviceInfo = device) {
        try {
            dir.mkdirs()
            var file: File
            do {
                val n = sequence.getAndIncrement()
                file = File(dir, String.format(Locale.ROOT, "%013d-%s-%03d.txt", entry.timeMs, entry.kind.label, n))
            } while (file.exists())
            file.writeText(entry.format(info))
            trim()
        } catch (_: Throwable) {
            // A failure to log must never replace or hide the failure being logged.
        }
    }

    private fun entryFiles(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }.orEmpty().sortedBy { it.name }

    private fun trim() {
        val files = entryFiles().toMutableList()
        var total = files.sumOf { it.length() }
        while (files.size > maxFiles || total > maxTotalBytes) {
            val oldest = files.removeFirstOrNull() ?: break
            total -= oldest.length()
            oldest.delete()
        }
    }

    companion object {
        const val DIR_NAME = "crash"
        const val MAX_FILES = 20
        const val MAX_TOTAL_BYTES = 512L * 1024
        const val EXPORT_DIR_NAME = "exports"
        const val SHARE_FILE_PREFIX = "liftr-crash-log-"
        private const val LAST_EXIT_FILE = "last-exit-ms"
        private const val LAST_VERSION_FILE = "last-version"
    }
}

private fun stackTrace(error: Throwable): String {
    val writer = StringWriter()
    error.printStackTrace(PrintWriter(writer))
    return writer.toString()
}

private const val CHEAP_TRACE_FRAMES = 20

/** A trace that allocates little: the throwable's text and its first frames. */
private fun cheapTrace(error: Throwable): String =
    error.toString() + "\n" + error.stackTrace.take(CHEAP_TRACE_FRAMES).joinToString("\n") { "\tat $it" }
