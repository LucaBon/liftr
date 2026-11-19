package com.liftr.service

import com.liftr.domain.usecase.AnalyzeVideoUseCase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressThrottleTest {

    private var now = 0L
    private val throttle = ProgressThrottle(clock = { now })

    @Test
    fun `100 updates in 100 ms publish at most 2`() {
        var published = 0
        repeat(100) {
            if (throttle.shouldPublish(percent = 7)) published++
            now += 1
        }
        assertTrue("published $published", published in 1..2)
    }

    @Test
    fun `the first update publishes at once`() {
        assertTrue(throttle.shouldPublish(percent = 0))
    }

    @Test
    fun `a percent change always publishes`() {
        assertTrue(throttle.shouldPublish(percent = 3))
        assertFalse(throttle.shouldPublish(percent = 3))
        assertTrue(throttle.shouldPublish(percent = 4))
        assertTrue(throttle.shouldPublish(percent = 5))
    }

    @Test
    fun `the same percent publishes again after 250 ms`() {
        assertTrue(throttle.shouldPublish(percent = 3))
        now = 249
        assertFalse(throttle.shouldPublish(percent = 3))
        now = 250
        assertTrue(throttle.shouldPublish(percent = 3))
        now = 499
        assertFalse(throttle.shouldPublish(percent = 3))
    }

    @Test
    fun `the last value is never throttled away`() {
        assertTrue(throttle.shouldPublish(percent = 99))
        assertTrue(throttle.shouldPublish(percent = 99, last = true))
        assertFalse(throttle.shouldPublish(percent = 99))
    }

    @Test
    fun `a new analysis has its own throttle and publishes at once`() {
        assertTrue(throttle.shouldPublish(percent = 100, last = true))
        val next = ProgressThrottle(clock = { now })
        assertTrue(next.shouldPublish(percent = 0))
    }

    @Test
    fun `notifications are capped by time alone, whatever the percent does`() {
        var notified = 0
        repeat(1000) { i ->
            if (throttle.shouldNotify()) notified++
            now += 1
            // percent changes on every update; only the time rule applies to notifications
            throttle.shouldPublish(percent = i % 100)
        }
        assertTrue("notified $notified", notified <= 5)
        assertTrue(notified >= 4)
    }

    @Test
    fun `the first and last notification are never throttled away`() {
        assertTrue(throttle.shouldNotify())
        assertFalse(throttle.shouldNotify())
        assertTrue(throttle.shouldNotify(last = true))
    }

    @Test
    fun `a dense jump pass with every frame at the last frame count is still throttled`() {
        // Pass 2 reports currentFrame == totalFrames on every frame; only percentComplete says it is the end.
        var published = 0
        repeat(100) { i ->
            val progress = AnalyzeVideoUseCase.Progress(50, 50, 0.5f + i * 0.0001f, 0)
            val percent = ProgressThrottle.percentOf(progress)
            if (throttle.shouldPublish(percent, ProgressThrottle.isLast(progress))) published++
            now += 1
        }
        assertTrue("published $published", published <= 2)
        assertTrue(ProgressThrottle.isLast(AnalyzeVideoUseCase.Progress(50, 50, 1f, 2)))
    }

    @Test
    fun `the last exemption is one-shot for notifications and for publishes`() {
        var notified = 0
        var published = 0
        repeat(50) {
            if (throttle.shouldNotify(last = true)) notified++
            if (throttle.shouldPublish(percent = 100, last = true)) published++
            now += 0 // all within the same millisecond
        }
        assertTrue("notified $notified", notified in 1..2)
        assertTrue("published $published", published in 1..2)
    }

    @Test
    fun `the first last is never dropped even right after a normal update`() {
        assertTrue(throttle.shouldNotify())
        assertTrue(throttle.shouldPublish(percent = 99))
        now = 1
        assertTrue(throttle.shouldNotify(last = true))
        assertTrue(throttle.shouldPublish(percent = 99, last = true))
    }
}
