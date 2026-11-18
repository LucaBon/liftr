package com.liftr.feedback

import android.app.Application
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The real Android audio calls behind [FeedbackManager]: focus request and TTS audio attributes. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SpeechAudioRobolectricTest {

    private lateinit var audioManager: AudioManager
    private lateinit var focus: AndroidSpeechAudioFocus

    @Before
    fun setUp() {
        audioManager = RuntimeEnvironment.getApplication().getSystemService(Context.AUDIO_SERVICE) as AudioManager
        focus = AndroidSpeechAudioFocus(audioManager)
    }

    @Test
    fun `focus request asks for transient may duck and does not pause when ducked`() {
        assertTrue(focus.request { })

        val request = shadowOf(audioManager).lastAudioFocusRequest!!.audioFocusRequest
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, request.focusGain)
        assertFalse(request.willPauseWhenDucked())
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, request.audioAttributes.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_SPEECH, request.audioAttributes.contentType)
    }

    @Test
    fun `focus is requested once and abandoned with the same request`() {
        focus.request { }
        val first = shadowOf(audioManager).lastAudioFocusRequest!!.audioFocusRequest
        focus.request { }
        assertSame(first, shadowOf(audioManager).lastAudioFocusRequest!!.audioFocusRequest)

        focus.abandon()
        assertSame(first, shadowOf(audioManager).lastAbandonedAudioFocusRequest)

        // abandoning twice does nothing
        focus.abandon()
        assertSame(first, shadowOf(audioManager).lastAbandonedAudioFocusRequest)
    }

    @Test
    fun `focus that was not granted is not kept and not abandoned`() {
        shadowOf(audioManager).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        assertFalse(focus.request { })
        focus.abandon()

        assertNull(shadowOf(audioManager).lastAbandonedAudioFocusRequest)
    }

    @Test
    fun `focus changes reach the callback`() {
        val seen = mutableListOf<Int>()
        focus.request { seen += it }

        val request = shadowOf(audioManager).lastAudioFocusRequest!!.audioFocusRequest
        // getOnAudioFocusChangeListener is @hide, so it is not in the compile-time stubs
        val listener = request.javaClass.getMethod("getOnAudioFocusChangeListener")
            .invoke(request) as AudioManager.OnAudioFocusChangeListener
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)

        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS), seen)
    }

    @Test
    fun `TTS gets speech audio attributes that duck media`() {
        val tts = mockk<TextToSpeech>(relaxed = true)
        val attributes = slot<AudioAttributes>()
        FeedbackManager(
            appContext = RuntimeEnvironment.getApplication(),
            clock = { 0L },
            ttsFactory = { _, _, _ -> tts },
            vibrator = mockk<Vibrator>(relaxed = true),
            audioFocus = focus,
            scheduler = { _, _ -> { } }
        )

        verify { tts.setAudioAttributes(capture(attributes)) }
        assertNotNull(attributes.captured)
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, attributes.captured.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_SPEECH, attributes.captured.contentType)
    }
}
