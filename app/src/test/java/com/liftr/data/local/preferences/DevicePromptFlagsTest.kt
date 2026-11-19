package com.liftr.data.local.preferences

import android.app.Application
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DevicePromptFlagsTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `both flags start false and round-trip through a new instance`() {
        val flags = DevicePromptFlags(context)
        assertFalse(flags.cameraAsked)
        assertFalse(flags.notificationAsked)

        flags.cameraAsked = true
        assertTrue(DevicePromptFlags(context).cameraAsked)
        assertFalse("independent", DevicePromptFlags(context).notificationAsked)

        flags.notificationAsked = true
        assertTrue(DevicePromptFlags(context).notificationAsked)
    }
}
