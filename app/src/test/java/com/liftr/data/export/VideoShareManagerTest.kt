package com.liftr.data.export

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import com.liftr.domain.logging.Logger
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.io.OutputStream

/**
 * Gallery save through MediaStore (API 29+). The row is inserted with IS_PENDING=1,
 * so any failure after the insert must delete it: a pending row left behind is
 * an invisible, orphaned entry.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class VideoShareManagerTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val rowUri: Uri = Uri.parse("content://media/external/video/media/42")

    /** Records every call; each stage can be told to fail. ContentResolver's methods are final, so it is mocked. */
    private class FakeResolver(rowUri: Uri?) {
        var writeFails = false
        var nullStream = false
        var updateFails = false
        var updateRows = 1
        var deleteFails = false
        var inserted = 0
        val deleted = mutableListOf<Uri>()
        val updates = mutableListOf<ContentValues>()
        var bytesWritten = 0

        val resolver: ContentResolver = mockk {
            every { insert(any(), any()) } answers { inserted++; rowUri }
            every { openOutputStream(any()) } answers {
                if (nullStream) null else object : OutputStream() {
                    override fun write(b: Int) {
                        if (writeFails) throw IOException("disk full")
                        bytesWritten++
                    }
                }
            }
            every { update(any(), any(), any(), any()) } answers {
                if (updateFails) error("update failed")
                updates += ContentValues(secondArg<ContentValues>())
                updateRows
            }
            every { delete(any(), any(), any()) } answers {
                deleted += firstArg<Uri>()
                if (deleteFails) throw SecurityException("delete failed")
                1
            }
        }
    }

    private val logger = mockk<Logger>(relaxed = true)

    private fun manager(resolver: ContentResolver): VideoShareManager {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val ctx = object : ContextWrapper(base) {
            override fun getContentResolver(): ContentResolver = resolver
        }
        return VideoShareManager(ctx, logger)
    }

    private fun video() = temp.newFile("clip.mp4").also { it.writeBytes(ByteArray(8)) }

    @Test
    fun `successful save clears the pending flag and keeps the row`() {
        val resolver = FakeResolver(rowUri)

        assertTrue(manager(resolver.resolver).saveToGallery(video()))

        assertEquals(8, resolver.bytesWritten)
        assertEquals(0, resolver.updates.single().getAsInteger(MediaStore.Video.Media.IS_PENDING))
        assertTrue(resolver.deleted.isEmpty())
    }

    @Test
    fun `failed gallery save deletes the pending row`() {
        val resolver = FakeResolver(rowUri)
        resolver.writeFails = true

        assertFalse(manager(resolver.resolver).saveToGallery(video()))

        assertEquals(listOf(rowUri), resolver.deleted)
    }

    @Test
    fun `failure clearing the pending flag deletes the pending row`() {
        val resolver = FakeResolver(rowUri)
        resolver.updateFails = true

        assertFalse(manager(resolver.resolver).saveToGallery(video()))

        assertEquals(listOf(rowUri), resolver.deleted)
    }

    @Test
    fun `a pending flag that is not cleared deletes the row and reports failure`() {
        val resolver = FakeResolver(rowUri)
        resolver.updateRows = 0

        assertFalse(manager(resolver.resolver).saveToGallery(video()))

        assertEquals(listOf(rowUri), resolver.deleted)
    }

    @Test
    fun `a null output stream deletes the pending row`() {
        val resolver = FakeResolver(rowUri)
        resolver.nullStream = true

        assertFalse(manager(resolver.resolver).saveToGallery(video()))

        assertEquals(listOf(rowUri), resolver.deleted)
    }

    @Test
    fun `a null insert result has no row to delete and reports failure`() {
        val resolver = FakeResolver(null)

        assertFalse(manager(resolver.resolver).saveToGallery(video()))

        assertEquals(1, resolver.inserted)
        assertTrue(resolver.deleted.isEmpty())
    }

    @Test
    fun `a failing delete does not mask the original failure`() {
        val resolver = FakeResolver(rowUri)
        resolver.writeFails = true
        resolver.deleteFails = true

        // Must return false (the save failed) rather than propagate the delete's exception.
        assertFalse(manager(resolver.resolver).saveToGallery(video()))

        assertEquals(listOf(rowUri), resolver.deleted)
        // The log carries the write failure, not the delete's SecurityException.
        verify { logger.e(any(), any(), match { it is IOException }) }
    }
}
