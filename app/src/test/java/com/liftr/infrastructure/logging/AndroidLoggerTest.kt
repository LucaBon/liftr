package com.liftr.infrastructure.logging

import android.util.Log
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import timber.log.Timber

class AndroidLoggerTest {

    private class Entry(val priority: Int, val tag: String?, val message: String, val t: Throwable?)

    private class RecordingTree : Timber.Tree() {
        val entries = mutableListOf<Entry>()
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            entries += Entry(priority, tag, message, t)
        }
    }

    private val logger = AndroidLogger()

    @Before
    fun setUp() = Timber.uprootAll()

    @After
    fun tearDown() = Timber.uprootAll()

    @Test
    fun `with no planted tree nothing is emitted`() {
        val probe = RecordingTree()
        Timber.plant(probe)
        Timber.uproot(probe)
        assertEquals(0, Timber.treeCount)

        logger.d("T", "d")
        logger.i("T", "i")
        logger.w("T", "w")
        logger.e("T", "e", RuntimeException("x"))

        assertEquals(0, probe.entries.size)
    }

    @Test
    fun `with a planted tree the tag and message arrive`() {
        val tree = RecordingTree()
        Timber.plant(tree)
        val boom = RuntimeException("boom")

        logger.d("TagD", "msgD")
        logger.i("TagI", "msgI")
        logger.w("TagW", "msgW")
        logger.e("TagE", "msgE", boom)
        logger.e("TagE2", "msgE2")

        assertEquals(5, tree.entries.size)
        assertEquals(listOf(Log.DEBUG, Log.INFO, Log.WARN, Log.ERROR, Log.ERROR), tree.entries.map { it.priority })
        assertEquals(listOf("TagD", "TagI", "TagW", "TagE", "TagE2"), tree.entries.map { it.tag })
        assertEquals("msgD", tree.entries[0].message)
        assertTrue(tree.entries[3].message.startsWith("msgE"))
        assertEquals("msgE2", tree.entries[4].message)
    }
}
