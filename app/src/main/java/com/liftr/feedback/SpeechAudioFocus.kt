package com.liftr.feedback

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/** Audio focus held while a set is running so spoken cues duck the user's music. */
internal interface SpeechAudioFocus {
    /** Asks for transient-may-duck focus; returns whether it was granted. [onFocusChange] gets focus-change codes. */
    fun request(onFocusChange: (Int) -> Unit): Boolean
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
    override fun request(onFocusChange: (Int) -> Unit): Boolean {
        if (request != null) return true
        val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(speechAudioAttributes())
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { onFocusChange(it) }
            .build()
        val granted = audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) request = focusRequest
        return granted
    }

    @Synchronized
    override fun abandon() {
        val held = request ?: return
        request = null
        audioManager.abandonAudioFocusRequest(held)
    }
}
