package com.liftr.data.local.preferences

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Which permission prompts this device has shown. Kept in a plain SharedPreferences file that
 * the phone-to-phone transfer rules do not include, unlike the settings DataStore: on a new
 * phone nothing has been asked yet, whatever the old one did.
 */
@Singleton
class DevicePromptFlags @Inject constructor(@ApplicationContext context: Context) {

    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The camera permission was requested at least once on this device. */
    var cameraAsked: Boolean
        get() = prefs.getBoolean(CAMERA_ASKED, false)
        set(value) = prefs.edit().putBoolean(CAMERA_ASKED, value).apply()

    /** The notification permission was offered once on this device. */
    var notificationAsked: Boolean
        get() = prefs.getBoolean(NOTIFICATION_ASKED, false)
        set(value) = prefs.edit().putBoolean(NOTIFICATION_ASKED, value).apply()

    private companion object {
        const val FILE = "device_prompt_flags"
        const val CAMERA_ASKED = "camera_asked"
        const val NOTIFICATION_ASKED = "notification_asked"
    }
}
