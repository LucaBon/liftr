package com.liftr.vision.video

import android.graphics.Bitmap
import com.liftr.domain.video.VideoTimeBase
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class FrameDecoderTest {

    private val realTime = VideoTimeBase.Result(timeScale = 1f, captureFps = 60f, isVariableSpeed = false)

    /** Frames at [timesUs]; [events] records each step and each pixel read, by frame index. */
    private class FakeDecoder(
        private val timesUs: List<Long>,
        val events: MutableList<String> = mutableListOf()
    ) : FrameDecoder {
        private var current = -1
        val read = mutableListOf<Int>()
        override val uprightWidth = 1080
        override val uprightHeight = 1920

        override fun nextFrameTimeUs(): Long? = timesUs.getOrNull(++current)

        override fun readFrame(): Bitmap {
            read += current
            events += "read $current"
            return mockk()
        }

        override fun close() = Unit
    }

    private suspend fun FrameDecoder.collectFrames(
        timeBase: VideoTimeBase.Result,
        include: (Long) -> Boolean
    ): List<VideoFrameExtractor.VideoFrame> = buildList {
        assertEquals(forEachFrame(timeBase, include) { add(it) }, size)
    }

    @Test fun `only included frames have their pixels read`() = runTest {
        val decoder = FakeDecoder(listOf(0L, 10_000L, 20_000L, 30_000L, 40_000L))
        decoder.collectFrames(realTime) { it % 20_000L == 0L }
        assertEquals(listOf(0, 2, 4), decoder.read)
    }

    @Test fun `a frame is chosen once and before it is read`() = runTest {
        val decoder = FakeDecoder(listOf(0L, 10_000L, 20_000L))
        decoder.collectFrames(realTime) { t ->
            decoder.events += "choose ${t / 10_000}"
            t != 10_000L
        }
        assertEquals(listOf("choose 0", "read 0", "choose 1", "choose 2", "read 2"), decoder.events)
    }

    @Test fun `refused frames are still emitted and counted, without a bitmap`() = runTest {
        // The first frame is refused too, as in the second pass over a jump.
        val frames = FakeDecoder(listOf(500_000L, 516_000L, 533_000L, 550_000L))
            .collectFrames(realTime) { it == 33_000L }
        assertEquals(listOf(0L, 16_000L, 33_000L, 50_000L), frames.map { it.timestampUs })
        assertEquals(listOf(0, 1, 2, 3), frames.map { it.frameIndex })
        assertEquals(listOf(2), frames.filter { it.bitmap != null }.map { it.frameIndex })
    }

    @Test fun `slow motion times come from the index of every frame, refused ones included`() = runTest {
        // 240 fps played at 30: uneven 33 ms steps in the file, 1/240 s apart in real time.
        val slowMotion = VideoTimeBase.Result(timeScale = 8f, captureFps = 240f, isVariableSpeed = false)
        val seen = mutableListOf<Long>()
        val frames = FakeDecoder(listOf(0L, 33_000L, 67_000L, 100_000L, 133_000L))
            .collectFrames(slowMotion) { t -> seen += t; seen.size == 5 }
        val expected = listOf(0L, 4_167L, 8_333L, 12_500L, 16_667L)
        assertEquals(expected, seen)
        assertEquals(expected, frames.map { it.timestampUs })
        assertEquals(listOf(4), frames.filter { it.bitmap != null }.map { it.frameIndex })
    }

    @Test fun `an empty stream counts no frames`() = runTest {
        assertEquals(0, FakeDecoder(emptyList()).collectFrames(realTime) { true }.size)
    }
}
