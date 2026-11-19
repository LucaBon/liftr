package com.liftr.infrastructure.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitInfoMapperTest {

    private fun record(reason: ExitReason, trace: () -> ByteArray? = { null }) = ExitRecord(
        reason = reason,
        timestampMs = 5_000L,
        pid = 4242,
        processName = "com.liftr",
        description = "crash",
        status = 11,
        trace = trace
    )

    @Test
    fun aNativeCrashBecomesANativeCrashEntryWithItsFields() {
        val entry = ExitInfoMapper.toEntry(record(ExitReason.CRASH_NATIVE))!!

        assertEquals(CrashKind.NATIVE_CRASH, entry.kind)
        assertEquals(5_000L, entry.timeMs)
        assertTrue(entry.fields.contains("pid" to "4242"))
        assertTrue(entry.fields.contains("status" to "11"))
        assertTrue(entry.fields.contains("process" to "com.liftr"))
        assertEquals("(no trace available)", entry.body)
    }

    @Test
    fun anAnrKeepsItsTextTrace() {
        val entry = ExitInfoMapper.toEntry(record(ExitReason.ANR) { "main prio=5 tid=1 Blocked".toByteArray() })!!

        assertEquals(CrashKind.ANR, entry.kind)
        assertEquals("main prio=5 tid=1 Blocked", entry.body)
    }

    @Test
    fun aNativeTraceKeepsOnlyReadableRuns() {
        val bytes = byteArrayOf(0, 1, 2) + "signal 11 SIGSEGV".toByteArray() + byteArrayOf(0, 7, 9) +
            "ab".toByteArray() + byteArrayOf(0) + "libmediapipe_tasks_vision_jni.so".toByteArray()
        val entry = ExitInfoMapper.toEntry(record(ExitReason.CRASH_NATIVE) { bytes })!!

        assertEquals("signal 11 SIGSEGV\nlibmediapipe_tasks_vision_jni.so\n", entry.body)
    }

    @Test
    fun otherExitReasonsAreIgnored() {
        assertNull(ExitInfoMapper.toEntry(record(ExitReason.OTHER)))
    }

    @Test
    fun aTraceThatCannotBeReadStillGivesAnEntry() {
        val entry = ExitInfoMapper.toEntry(record(ExitReason.ANR) { error("stream closed") })
        assertNotNull(entry)
        assertEquals("(no trace available)", entry!!.body)
    }
}
