package com.liftr.feedback

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/** Audio focus held while a set is running so spoken cues duck the user's music. */
internal interface SpeechAudioFocus {
    fun request()
    fun abandon()
}

/** Attributes for spoken cues: speech that ducks media instead of pausing it. */
internal fun speechAudioAttributes(): AudioAttributes =
    AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

internal class AndroidSpeechAudioFocus(
    private val audioManager: AudioManager
) : SpeechAudioFocus {
    private var request: AudioFocusRequest? = null

    @Synchronized
    override fun request() {
        if (request != null) return
        val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(speechAudioAttributes())
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { }
            .build()
        audioManager.requestAudioFocus(focusRequest)
        request = focusRequest
    }

    @Synchronized
    override fun abandon() {
        val held = request ?: return
        request = null
        audioManager.abandonAudioFocusRequest(held)
    }
}
