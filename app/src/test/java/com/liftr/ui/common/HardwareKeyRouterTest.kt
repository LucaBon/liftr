package com.liftr.ui.common

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareKeyRouterTest {

    private val down = KeyEvent.KEYCODE_VOLUME_DOWN
    private val up = KeyEvent.KEYCODE_VOLUME_UP

    private class Handler(var consume: Boolean = true) : HardwareKeyRouter.VolumeDownHandler {
        var calls = 0
        override fun onVolumeDown(): Boolean {
            calls++
            return consume
        }
    }

    @Test
    fun `the router has no handler off the workout route`() {
        val router = HardwareKeyRouter()
        assertFalse(router.onKeyDown(down, 0))
        assertFalse(router.onKeyUp(down))
    }

    @Test
    fun `a registered handler gets the first key-down and the key-up is consumed`() {
        val router = HardwareKeyRouter()
        val handler = Handler()
        router.register(handler)

        assertTrue(router.onKeyDown(down, 0))
        assertTrue(router.onKeyDown(down, 1))
        assertTrue(router.onKeyDown(down, 2))
        assertEquals("repeats are ignored", 1, handler.calls)
        assertTrue(router.onKeyUp(down))
        assertFalse("only one key-up per consumed key-down", router.onKeyUp(down))
    }

    @Test
    fun `a handler that declines leaves the key to the system`() {
        val router = HardwareKeyRouter()
        router.register(Handler(consume = false))

        assertFalse(router.onKeyDown(down, 0))
        assertFalse(router.onKeyDown(down, 1))
        assertFalse(router.onKeyUp(down))
    }

    @Test
    fun `volume up and other keys are never touched`() {
        val router = HardwareKeyRouter()
        val handler = Handler()
        router.register(handler)

        assertFalse(router.onKeyDown(up, 0))
        assertFalse(router.onKeyDown(KeyEvent.KEYCODE_BACK, 0))
        assertFalse(router.onKeyUp(up))
        assertEquals(0, handler.calls)
    }

    @Test
    fun `an unregistered handler gets nothing, and a stale unregister keeps the new one`() {
        val router = HardwareKeyRouter()
        val first = Handler()
        val second = Handler()
        router.register(first)
        router.register(second)
        router.unregister(first)

        assertTrue(router.onKeyDown(down, 0))
        assertEquals(0, first.calls)
        assertEquals(1, second.calls)

        router.unregister(second)
        assertFalse(router.onKeyDown(down, 0))
    }

    @Test
    fun `a key-up after the handler left is still consumed once`() {
        val router = HardwareKeyRouter()
        val handler = Handler()
        router.register(handler)
        assertTrue(router.onKeyDown(down, 0))

        router.unregister(handler)

        assertTrue("the up of a consumed down never reaches the system alone", router.onKeyUp(down))
        assertFalse(router.onKeyUp(down))
    }
}
