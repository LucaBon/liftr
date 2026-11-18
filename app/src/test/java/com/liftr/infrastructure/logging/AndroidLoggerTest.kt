package com.liftr.infrastructure.logging

import android.util.Log
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import timber.log.Timber

// The plain Application matters: LiftrApplication plants a DebugTree in debug builds.
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class AndroidLoggerTest {

    private class Entry(val priority: Int, val tag: String?, val message: String, val t: Throwable?)

    private class RecordingTree : Timber.Tree() {
        val entries = mutableListOf<Entry>()
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            entries += Entry(priority, tag, message, t)
        }
    }

    private val logger = AndroidLogger()
    private val tags = listOf("TagD", "TagI", "TagW", "TagE", "TagE2")

    @Before
    fun setUp() {
        ShadowLog.clear()
        Timber.uprootAll()
    }

    @After
    fun tearDown() = Timber.uprootAll()

    private fun logAll(boom: Throwable = RuntimeException("boom")) {
        logger.d("TagD", "msgD")
        logger.i("TagI", "msgI")
        logger.w("TagW", "msgW")
        logger.e("TagE", "msgE", boom)
        logger.e("TagE2", "msgE2")
    }

    @Test
    fun `with no planted tree nothing is emitted`() {
        assertEquals(0, Timber.treeCount)

        logAll()

        val ours = ShadowLog.getLogs().filter { it.tag in tags }
        assertEquals(emptyList<ShadowLog.LogItem>(), ours)
    }

    @Test
    fun `with a planted DebugTree messages reach android log at the right level`() {
        Timber.plant(Timber.DebugTree())

        logAll()

        assertEquals("msgD", ShadowLog.getLogsForTag("TagD").single().msg)
        assertEquals(Log.DEBUG, ShadowLog.getLogsForTag("TagD").single().type)
        assertEquals(Log.INFO, ShadowLog.getLogsForTag("TagI").single().type)
        assertEquals(Log.WARN, ShadowLog.getLogsForTag("TagW").single().type)
        assertEquals(Log.ERROR, ShadowLog.getLogsForTag("TagE").single().type)
        assertEquals("msgE2", ShadowLog.getLogsForTag("TagE2").single().msg)
    }

    @Test
    fun `with a planted tree the tag and message arrive`() {
        val tree = RecordingTree()
        Timber.plant(tree)
        val boom = RuntimeException("boom")

        logAll(boom)

        assertEquals(5, tree.entries.size)
        assertEquals(listOf(Log.DEBUG, Log.INFO, Log.WARN, Log.ERROR, Log.ERROR), tree.entries.map { it.priority })
        assertEquals(tags, tree.entries.map { it.tag })
        assertEquals("msgD", tree.entries[0].message)
        assertTrue(tree.entries[3].message.startsWith("msgE"))
        assertSame(boom, tree.entries[3].t)
        assertEquals("msgE2", tree.entries[4].message)
        assertNull(tree.entries[4].t)
    }
}
