package com.liftr.infrastructure.crash

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.PrintWriter
import java.nio.file.Files

class CrashLogTest {

    private lateinit var dir: File
    private var now = 1_700_000_000_000L
    private val device = DeviceInfo("1.0 (debug)", "14 (API 34)", "motorola edge 50 fusion")

    @Before
    fun setUp() {
        dir = File(Files.createTempDirectory("crashlog").toFile(), "crash")
    }

    @After
    fun tearDown() {
        dir.parentFile.deleteRecursively()
    }

    private fun log(maxFiles: Int = CrashLog.MAX_FILES, maxBytes: Long = CrashLog.MAX_TOTAL_BYTES) =
        CrashLog(dir, device, clock = { now++ }, maxFiles = maxFiles, maxTotalBytes = maxBytes)

    @Test
    fun anExceptionIsWrittenWithTimeVersionDeviceThreadAndStack() {
        val log = log()
        log.recordCrash("main", IllegalStateException("boom"))

        assertEquals(1, log.entryCount())
        val text = log.bundle()!!
        assertTrue(text.contains("kind: crash"))
        assertTrue(text.contains("time: 2023-11-14T22:13:20"))
        assertTrue(text.contains("app: 1.0 (debug)"))
        assertTrue(text.contains("android: 14 (API 34)"))
        assertTrue(text.contains("device: motorola edge 50 fusion"))
        assertTrue(text.contains("thread: main"))
        assertTrue(text.contains("java.lang.IllegalStateException: boom"))
    }

    @Test
    fun theFolderKeepsTheNewestFilesOnly() {
        val log = log(maxFiles = 3)
        repeat(5) { log.recordCrash("t$it", RuntimeException("e$it")) }

        assertEquals(3, log.entryCount())
        val text = log.bundle()!!
        assertFalse(text.contains("thread: t0"))
        assertFalse(text.contains("thread: t1"))
        assertTrue(text.contains("thread: t4"))
    }

    @Test
    fun theFolderStaysUnderTheByteCap() {
        val log = log(maxBytes = 12_000)
        repeat(10) { log.recordCrash("t", RuntimeException("x".repeat(500))) }

        val total = dir.listFiles()!!.sumOf { it.length() }
        assertTrue("$total bytes", total <= 12_000)
        assertTrue(log.entryCount() in 1..9)
    }

    @Test
    fun theHandlerWritesTheEntryAndChainsToThePreviousHandler() {
        val original = Thread.getDefaultUncaughtExceptionHandler()
        try {
            var chainedError: Throwable? = null
            Thread.setDefaultUncaughtExceptionHandler { _, e -> chainedError = e }
            val log = log()
            log.installUncaughtExceptionHandler()

            val error = RuntimeException("dying")
            Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), error)

            assertEquals(1, log.entryCount())
            assertSame(error, chainedError)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(original)
        }
    }

    @Test
    fun writingNeverThrowsWhenTheFolderCannotBeCreated() {
        val blocker = File(dir.parentFile, "blocker").also { it.writeText("a file, not a folder") }
        val log = CrashLog(File(blocker, "crash"), device)

        log.recordCrash("main", RuntimeException("x"))

        assertEquals(0, log.entryCount())
    }

    @Test
    fun aFailedAnalysisIsWrittenWithExerciseStageExceptionAndMessage() {
        val log = log()
        log.recordAnalysisFailure("BACK_SQUAT", "decode and pose, frame 12 of 900", IOException("cannot decode"))

        val text = log.bundle()!!
        assertTrue(text.contains("kind: analysis-failure"))
        assertTrue(text.contains("exercise: BACK_SQUAT"))
        assertTrue(text.contains("stage: decode and pose, frame 12 of 900"))
        assertTrue(text.contains("exception: java.io.IOException"))
        assertTrue(text.contains("message: cannot decode"))
    }

    @Test
    fun aFailureWithoutAnExceptionKeepsItsMessage() {
        val log = log()
        log.recordAnalysisFailure("DEADLIFT", "pose model check", null, "model missing")

        val text = log.bundle()!!
        assertTrue(text.contains("exception: none"))
        assertTrue(text.contains("message: model missing"))
    }

    @Test
    fun exitRecordsAreWrittenOnceAndOldOnesSkipped() {
        val log = log()
        val records = listOf(
            record(ExitReason.CRASH_NATIVE, 100L),
            record(ExitReason.ANR, 200L),
            record(ExitReason.OTHER, 300L)
        )

        log.recordExits(records)
        log.recordExits(records)

        assertEquals(2, log.entryCount())
        log.recordExits(records + record(ExitReason.ANR, 400L))
        assertEquals(3, log.entryCount())
    }

    @Test
    fun theBundleIsNullWithoutEntriesAndClearEmptiesTheFolder() {
        val log = log()
        assertNull(log.bundle())

        log.recordCrash("main", RuntimeException("x"))
        assertNotNull(log.bundle())
        assertTrue(log.bundle()!!.startsWith("Liftr crash log, 1 entries"))

        log.clear()
        assertEquals(0, log.entryCount())
        assertNull(log.bundle())
    }

    @Test
    fun theHandlerStillChainsWhenTheStackTraceCannotBePrinted() {
        val original = Thread.getDefaultUncaughtExceptionHandler()
        try {
            var chained = false
            Thread.setDefaultUncaughtExceptionHandler { _, _ -> chained = true }
            val log = log()
            log.installUncaughtExceptionHandler()
            val hostile = object : RuntimeException("hostile") {
                override fun printStackTrace(s: PrintWriter) = error("cannot print")
            }

            Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), hostile)

            assertTrue(chained)
            assertTrue(log.bundle()!!.contains("hostile"))
        }  finally {
            Thread.setDefaultUncaughtExceptionHandler(original)
        }
    }

    @Test
    fun theHandlerStillChainsWhenRecordingThrowsOutright() {
        val original = Thread.getDefaultUncaughtExceptionHandler()
        try {
            var chained = false
            Thread.setDefaultUncaughtExceptionHandler { _, _ -> chained = true }
            val log = CrashLog(dir, device, clock = { throw OutOfMemoryError() })
            log.installUncaughtExceptionHandler()

            val handler = Thread.getDefaultUncaughtExceptionHandler()!!
            handler.uncaughtException(Thread.currentThread(), RuntimeException("x"))

            assertTrue(chained)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(original)
        }
    }

    @Test
    fun anOutOfMemoryErrorGetsACheapTrace() {
        val log = log()
        log.recordCrash("worker", OutOfMemoryError("Failed to allocate"))

        val text = log.bundle()!!
        assertTrue(text.contains("java.lang.OutOfMemoryError: Failed to allocate"))
        assertTrue(text.contains("thread: worker"))
    }

    @Test
    fun clearAlsoDeletesTheSharedCopiesInTheExportCache() {
        val exports = File(dir.parentFile, "exports").also { it.mkdirs() }
        val shared = File(exports, "${CrashLog.SHARE_FILE_PREFIX}2026-11-19.txt").also { it.writeText("copy") }
        val other = File(exports, "workout.csv").also { it.writeText("keep") }
        val log = CrashLog(dir, device, exportDir = exports, clock = { now++ })
        log.recordCrash("main", RuntimeException("x"))

        log.clear()

        assertEquals(0, log.entryCount())
        assertFalse(shared.exists())
        assertTrue(other.exists())
    }

    @Test
    fun exitEntriesCarryTheVersionOfThePreviousLaunch() {
        val first = CrashLog(dir, device.copy(app = "1.0 (release)"), clock = { now++ })
        first.recordExits(listOf(record(ExitReason.ANR, 100L)))
        assertTrue(first.bundle()!!.contains("app: unknown"))

        val second = CrashLog(dir, device.copy(app = "2.0 (release)"), clock = { now++ })
        second.recordExits(listOf(record(ExitReason.CRASH_NATIVE, 200L)))

        val text = second.bundle()!!
        assertTrue(text.contains("app: 1.0 (release) (previous launch)"))
        assertEquals(2, second.entryCount())
    }

    @Test
    fun fileNamesDoNotDependOnTheLocale() {
        val saved = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG"))
            val log = log()
            log.recordCrash("main", RuntimeException("x"))
            val name = dir.listFiles()!!.single().name
            assertTrue(name, Regex("\\d{13}-crash-\\d{3}\\.txt").matches(name))
        } finally {
            java.util.Locale.setDefault(saved)
        }
    }

    private fun record(reason: ExitReason, at: Long) =
        ExitRecord(reason, at, pid = 42, processName = "com.liftr", description = "d", status = 11, trace = { null })
}
