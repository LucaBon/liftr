package com.liftr.vision.pose

import android.content.Context
import android.content.res.AssetManager
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException

class PoseModelAssetTest {

    private fun context(assets: AssetManager) = mockk<Context> { every { this@mockk.assets } returns assets }

    @Test
    fun `a model asset that opens is available`() {
        val assets = mockk<AssetManager> { every { open("m.task") } returns ByteArrayInputStream(ByteArray(1)) }
        assertTrue(VideoFramePoseDetector.isModelAssetAvailable(context(assets), "m.task"))
    }

    @Test
    fun `a missing model asset is not available`() {
        val assets = mockk<AssetManager> { every { open("m.task") } throws FileNotFoundException("m.task") }
        assertFalse(VideoFramePoseDetector.isModelAssetAvailable(context(assets), "m.task"))
    }
}
