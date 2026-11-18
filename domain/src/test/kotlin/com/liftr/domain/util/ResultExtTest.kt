package com.liftr.domain.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

class ResultExtTest {

    @Test
    fun `flatMap whose transform throws yields failure but rethrows cancellation`() {
        val boom = IllegalStateException("boom")
        val failed = Result.success(1).flatMap<Int, Int> { throw boom }
        assertTrue(failed.isFailure)
        assertSame(boom, failed.exceptionOrNull())

        val cancel = CancellationException("cancelled")
        val thrown = assertThrows(CancellationException::class.java) {
            Result.success(1).flatMap<Int, Int> { throw cancel }
        }
        assertSame(cancel, thrown)
    }

    @Test
    fun `flatMap passes through success and upstream failure`() {
        assertEquals(2, Result.success(1).flatMap { Result.success(it + 1) }.getOrNull())
        val err = IllegalArgumentException("up")
        var called = false
        val r = Result.failure<Int>(err).flatMap { called = true; Result.success(it) }
        assertSame(err, r.exceptionOrNull())
        assertFalse(called)
    }
}
