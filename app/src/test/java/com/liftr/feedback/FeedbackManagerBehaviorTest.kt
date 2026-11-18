package com.liftr.feedback

import android.content.Context
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.liftr.domain.feedback.FeedbackLanguage
import com.liftr.domain.feedback.FeedbackVerbosity
import com.liftr.domain.model.FeedbackEvent
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Speech, haptic, audio focus and voice-availability behaviour of [FeedbackManager]. */
class FeedbackManagerBehaviorTest {

    private class FakeFocus : SpeechAudioFocus {
        var requests = 0
        var abandons = 0
        var held = false
        override fun request() { requests++; held = true }
        override fun abandon() { abandons++; held = false }
    }

    private var now = 1_000_000L
    private val focus = FakeFocus()
    private val vibrator = mockk<Vibrator>(relaxed = true)
    private val context = mockk<Context>(relaxed = true)
    private val initListeners = mutableListOf<TextToSpeech.OnInitListener>()
    private val engines = mutableListOf<TextToSpeech>()
    private val utteranceListeners = mutableMapOf<TextToSpeech, UtteranceProgressListener>()
    private val spokenIds = mutableListOf<String>()
    private lateinit var tts: TextToSpeech
    private lateinit var manager: FeedbackManager

    private fun newTts(): TextToSpeech {
        val engine = mockk<TextToSpeech>(relaxed = true)
        val listener = slot<UtteranceProgressListener>()
        every { engine.setOnUtteranceProgressListener(capture(listener)) } answers {
            utteranceListeners[engine] = listener.captured
            TextToSpeech.SUCCESS
        }
        val id = slot<String>()
        every { engine.speak(any<CharSequence>(), any(), any(), capture(id)) } answers {
            spokenIds += id.captured
            TextToSpeech.SUCCESS
        }
        engines += engine
        return engine
    }

    @Before
    fun setUp() {
        val localized = mockk<Context>(relaxed = true)
        every { localized.getString(any<Int>()) } returns "cue"
        every { context.createConfigurationContext(any()) } returns localized
        manager = FeedbackManager(
            appContext = context,
            clock = { now },
            ttsFactory = { _, listener, _ ->
                initListeners += listener
                newTts().also { tts = it }
            },
            vibrator = vibrator,
            audioFocus = focus
        )
    }

    private fun initOk() = initListeners.last().onInit(TextToSpeech.SUCCESS)

    @Test
    fun `two RepCounted events 800 ms apart are both spoken and both vibrate`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        now += 800
        manager.emit(FeedbackEvent.RepCounted(2))

        verify(exactly = 2) { tts.speak(any<CharSequence>(), any(), any(), any()) }
        verify(exactly = 2) { vibrator.vibrate(any<android.os.VibrationEffect>()) }
    }

    @Test
    fun `two JumpMeasured events 800 ms apart are both spoken`() {
        initOk()
        manager.emit(FeedbackEvent.JumpMeasured(40))
        now += 800
        manager.emit(FeedbackEvent.JumpMeasured(41))

        verify(exactly = 2) { tts.speak(any<CharSequence>(), any(), any(), any()) }
    }

    @Test
    fun `RepCounted fired twice within the duplicate guard is spoken once`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        now += 100
        manager.emit(FeedbackEvent.RepCounted(1))

        verify(exactly = 1) { tts.speak(any<CharSequence>(), any(), any(), any()) }
    }

    @Test
    fun `warnings keep the cooldown`() {
        initOk()
        manager.setVerbosity(FeedbackVerbosity.NORMAL)
        manager.emit(FeedbackEvent.DepthInsufficient)
        now += 800
        manager.emit(FeedbackEvent.DepthInsufficient)
        manager.emit(FeedbackEvent.VelocityLossAlert(0.3f))
        now += 800
        manager.emit(FeedbackEvent.VelocityLossAlert(0.3f))

        // one depth warning and one velocity warning, the repeats are held back
        verify(exactly = 2) { tts.speak(any<CharSequence>(), any(), any(), any()) }
    }

    @Test
    fun `rep haptic is not skipped when audio is off`() {
        initOk()
        manager.setAudioEnabled(false)
        manager.emit(FeedbackEvent.RepCounted(1))

        verify(exactly = 0) { tts.speak(any<CharSequence>(), any(), any(), any()) }
        verify(exactly = 1) { vibrator.vibrate(any<android.os.VibrationEffect>()) }
    }

    @Test
    fun `rep haptic fires while the voice is still not ready`() {
        manager.emit(FeedbackEvent.RepCounted(1))

        verify(exactly = 1) { vibrator.vibrate(any<android.os.VibrationEffect>()) }
        assertEquals(0, focus.requests)
    }

    @Test
    fun `audio focus is requested once for a whole set, not per rep`() {
        initOk()
        repeat(3) {
            manager.emit(FeedbackEvent.RepCounted(it + 1))
            now += 800
        }

        assertEquals(1, focus.requests)
        assertTrue(focus.held)
    }

    @Test
    fun `audio focus is not requested while audio is off`() {
        initOk()
        manager.setAudioEnabled(false)
        manager.emit(FeedbackEvent.RepCounted(1))

        assertEquals(0, focus.requests)
    }

    @Test
    fun `audio focus is abandoned once the set complete cue has been spoken`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        now += 800
        manager.emit(FeedbackEvent.SetComplete)
        assertTrue("still ducking while the cue plays", focus.held)

        utteranceListeners.getValue(tts).onDone(spokenIds.last())

        assertFalse(focus.held)
        assertEquals(1, focus.abandons)
    }

    @Test
    fun `audio focus is abandoned when the set complete cue is cut off`() {
        initOk()
        manager.emit(FeedbackEvent.SetComplete)

        @Suppress("DEPRECATION")
        utteranceListeners.getValue(tts).onStop(spokenIds.last(), true)

        assertFalse(focus.held)
    }

    @Test
    fun `audio focus is abandoned when speech fails`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))

        @Suppress("DEPRECATION")
        utteranceListeners.getValue(tts).onError(spokenIds.last())

        assertFalse(focus.held)
    }

    @Test
    fun `audio focus is abandoned when speech is stopped`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))

        manager.stopCurrentSpeech()

        assertFalse(focus.held)
    }

    @Test
    fun `audio focus is abandoned on shutdown`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))

        manager.shutdown()

        assertFalse(focus.held)
    }

    @Test
    fun `audio focus is abandoned when audio is turned off mid set`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))

        manager.setAudioEnabled(false)

        assertFalse(focus.held)
    }

    @Test
    fun `a new set requests focus again after the previous one ended`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        manager.stopCurrentSpeech()
        now += 800
        manager.emit(FeedbackEvent.RepCounted(1))

        assertEquals(2, focus.requests)
    }

    @Test
    fun `voiceAvailable is false until the engine initialises`() {
        assertFalse(manager.voiceAvailable.value)
    }

    @Test
    fun `successful TTS init sets voiceAvailable to true`() {
        initOk()
        assertTrue(manager.voiceAvailable.value)
    }

    @Test
    fun `failed TTS init sets voiceAvailable to false`() {
        initOk()
        assertTrue(manager.voiceAvailable.value)

        // the engine reports an error after it was up (e.g. its service died)
        initListeners.last().onInit(TextToSpeech.ERROR)

        assertFalse(manager.voiceAvailable.value)
    }

    @Test
    fun `switching engine resets voiceAvailable until the new engine is up`() {
        initOk()

        manager.setTtsEngine("com.example.other")
        assertFalse(manager.voiceAvailable.value)
        initOk()

        assertTrue(manager.voiceAvailable.value)
    }

    @Test
    fun `a failed TTS init leaves speech and focus alone`() {
        initListeners.last().onInit(TextToSpeech.ERROR)
        manager.emit(FeedbackEvent.RepCounted(1))

        verify(exactly = 0) { tts.speak(any<CharSequence>(), any(), any(), any()) }
        assertEquals(0, focus.requests)
        assertFalse(manager.voiceAvailable.value)
    }

    @Test
    fun `voiceAvailable is false when neither the language nor English is supported`() {
        every { tts.setLanguage(any()) } returns TextToSpeech.LANG_NOT_SUPPORTED
        manager.setLanguage(FeedbackLanguage.ITALIAN)
        initOk()

        assertFalse(manager.voiceAvailable.value)
    }

    @Test
    fun `voiceAvailable is false when voice data is missing everywhere`() {
        every { tts.setLanguage(any()) } returns TextToSpeech.LANG_MISSING_DATA
        initOk()

        assertFalse(manager.voiceAvailable.value)
    }

    @Test
    fun `voiceAvailable stays true when only the English fallback works`() {
        every { tts.setLanguage(java.util.Locale.ITALIAN) } returns TextToSpeech.LANG_NOT_SUPPORTED
        every { tts.setLanguage(java.util.Locale.ENGLISH) } returns TextToSpeech.LANG_AVAILABLE
        manager.setLanguage(FeedbackLanguage.ITALIAN)
        initOk()

        assertTrue(manager.voiceAvailable.value)
    }

    @Test
    fun `voiceAvailable follows a later language change`() {
        initOk()
        assertTrue(manager.voiceAvailable.value)

        every { tts.setLanguage(any()) } returns TextToSpeech.LANG_NOT_SUPPORTED
        manager.setLanguage(FeedbackLanguage.ITALIAN)

        assertFalse(manager.voiceAvailable.value)
    }

    @Test
    fun `utterance ids are unique so repeated text still reports progress`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        now += 800
        manager.emit(FeedbackEvent.RepCounted(1))

        assertEquals(2, spokenIds.toSet().size)
    }
}
