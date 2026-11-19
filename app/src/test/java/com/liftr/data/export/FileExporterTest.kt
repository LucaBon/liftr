package com.liftr.data.export

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class FileExporterTest {

    @get:Rule
    val cache = TemporaryFolder()

    @Test
    fun `stale export files are purged, fresh ones kept`() {
        val context = mockk<Context>()
        every { context.cacheDir } returns cache.root
        val dir = File(cache.root, "exports").apply { mkdirs() }
        val now = System.currentTimeMillis()
        val stale = File(dir, "old.csv").apply {
            writeText("x")
            setLastModified(now - TimeUnit.DAYS.toMillis(2))
        }
        val fresh = File(dir, "new.csv").apply {
            writeText("x")
            setLastModified(now - TimeUnit.HOURS.toMillis(1))
        }

        FileExporter(context).purgeStaleExports(maxAgeMs = TimeUnit.DAYS.toMillis(1))

        assertFalse(stale.exists())
        assertTrue(fresh.exists())
    }

    @Test
    fun `purging with no export directory does nothing`() {
        val context = mockk<Context>()
        every { context.cacheDir } returns cache.root

        FileExporter(context).purgeStaleExports(maxAgeMs = 1L)
    }
}
