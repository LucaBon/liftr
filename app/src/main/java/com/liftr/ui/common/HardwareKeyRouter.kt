package com.liftr.ui.common

import android.view.KeyEvent
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hands the volume-down key to the screen that wants it, so [com.liftr.MainActivity] need not
 * know which screen that is. At most one handler is held: the workout screen registers it while
 * it is on screen and resumed, and removes it when it leaves. With none registered every key
 * goes to the system as before. Volume-up and every other key are never touched.
 */
@Singleton
class HardwareKeyRouter @Inject constructor() {

    fun interface VolumeDownHandler {
        /** True when the press was used (the key is consumed); false leaves it to the system. */
        fun onVolumeDown(): Boolean
    }

    private var handler: VolumeDownHandler? = null
    private var keyDownConsumed = false

    fun register(handler: VolumeDownHandler) {
        this.handler = handler
    }

    /** Removes [handler] only if it is still the registered one. */
    fun unregister(handler: VolumeDownHandler) {
        if (this.handler === handler) {
            this.handler = null
        }
    }

    /** True when the key-down is consumed. Only the first press (repeatCount 0) reaches the handler. */
    fun onKeyDown(keyCode: Int, repeatCount: Int): Boolean {
        val current = handler
        return when {
            keyCode != KeyEvent.KEYCODE_VOLUME_DOWN || current == null -> false
            repeatCount > 0 -> keyDownConsumed
            else -> current.onVolumeDown().also { keyDownConsumed = it }
        }
    }

    /** True for the key-up that matches a consumed key-down, whether or not a handler is still registered. */
    fun onKeyUp(keyCode: Int): Boolean {
        if (keyCode != KeyEvent.KEYCODE_VOLUME_DOWN || !keyDownConsumed) return false
        keyDownConsumed = false
        return true
    }
}

/** The router of this app, provided by the activity; null in a preview or a test. */
val LocalHardwareKeyRouter = androidx.compose.runtime.staticCompositionLocalOf<HardwareKeyRouter?> { null }
