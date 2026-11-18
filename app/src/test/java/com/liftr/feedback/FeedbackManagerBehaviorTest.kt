package com.liftr.feedback

import android.app.Application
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Speech, haptic, audio focus and voice-availability behaviour of [FeedbackManager]. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class FeedbackManagerBehaviorTest {

    private class FakeFocus : SpeechAudioFocus {
        var requests = 0
        var abandons = 0
        var held = false
        var grant = true
        var onChange: (Int) -> Unit = {}
        override fun request(onFocusChange: (Int) -> Unit): Boolean {
            requests++
            onChange = onFocusChange
            held = grant
            return grant
        }
        override fun abandon() { abandons++; held = false }
    }

    private class FakeScheduler {
        class Task(val delayMs: Long, val runnable: Runnable) {
            var cancelled = false
            var ran = false
        }

        val tasks = mutableListOf<Task>()
        val pending get() = tasks.filter { !it.cancelled && !it.ran }
        fun schedule(delayMs: Long, runnable: Runnable): () -> Unit {
            val task = Task(delayMs, runnable)
            tasks += task
            return { task.cancelled = true }
        }
        fun fireAll() = pending.forEach { it.ran = true; it.runnable.run() }
    }

    private var now = 1_000_000L
    private val focus = FakeFocus()
    private val scheduler = FakeScheduler()
    private val vibrator = mockk<Vibrator>(relaxed = true)
    private val context: Context get() = RuntimeEnvironment.getApplication()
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
        manager = FeedbackManager(
            appContext = context,
            clock = { now },
            ttsFactory = { _, listener, _ ->
                initListeners += listener
                newTts().also { tts = it }
            },
            vibrator = vibrator,
            audioFocus = focus,
            scheduler = scheduler::schedule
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
        verify(exactly = 1) { tts.speak(any<CharSequence>(), any(), any(), any()) }

        // once the 1500 ms category cooldown has passed the warning speaks again
        now += 800
        manager.emit(FeedbackEvent.DepthInsufficient)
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

    private fun listener() = utteranceListeners.getValue(tts)

    @Test
    fun `focus is abandoned after the last utterance finishes and no cue follows within the idle window`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        listener().onDone(spokenIds.last())

        val pending = scheduler.pending.single()
        assertEquals(FeedbackManager.FOCUS_IDLE_RELEASE_MS, pending.delayMs)
        assertTrue("still ducking inside the idle window", focus.held)

        scheduler.fireAll()

        assertFalse(focus.held)
        assertEquals(1, focus.abandons)
    }

    @Test
    fun `a rep inside the idle window keeps focus and cancels the pending release`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        listener().onDone(spokenIds.last())
        val pending = scheduler.pending.single()

        now += 800
        manager.emit(FeedbackEvent.RepCounted(2))

        assertTrue(pending.cancelled)
        assertEquals(FeedbackManager.FOCUS_WATCHDOG_MS, scheduler.pending.single().delayMs)
        assertTrue(focus.held)
        assertEquals(1, focus.requests)
    }

    @Test
    fun `a stale release that already fired its callback does not drop focus after a new cue`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        listener().onDone(spokenIds.last())
        val stale = scheduler.pending.single()

        now += 800
        manager.emit(FeedbackEvent.RepCounted(2))
        stale.runnable.run()

        assertTrue(focus.held)
    }

    @Test
    fun `onDone of a flushed non-last utterance does not schedule a release`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        val first = spokenIds.last()
        now += 800
        manager.emit(FeedbackEvent.RepCounted(2))

        listener().onStop(first, true)
        listener().onDone(first)

        // only the watchdog of the last utterance is pending, no idle release
        assertEquals(FeedbackManager.FOCUS_WATCHDOG_MS, scheduler.pending.single().delayMs)
        assertTrue(focus.held)
    }

    @Test
    fun `a count-only set without SetComplete releases focus after the last count`() {
        initOk()
        repeat(3) {
            manager.emit(FeedbackEvent.RepCounted(it + 1))
            listener().onDone(spokenIds.last())
            now += 2_000
        }
        scheduler.fireAll()

        assertFalse(focus.held)
        assertEquals(1, focus.requests)
        assertEquals(1, focus.abandons)

        // the next set ducks again
        now += 30_000
        manager.emit(FeedbackEvent.RepCounted(1))
        assertEquals(2, focus.requests)
        assertTrue(focus.held)
    }

    @Test
    fun `an error on the last utterance releases focus at once`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))

        @Suppress("DEPRECATION")
        listener().onError(spokenIds.last())

        assertFalse(focus.held)
    }

    @Test
    fun `a speak call the engine rejects releases focus because no callback will come`() {
        initOk()
        every { tts.speak(any<CharSequence>(), any(), any(), any<String>()) } returns TextToSpeech.ERROR

        manager.emit(FeedbackEvent.RepCounted(1))

        assertFalse(focus.held)
        assertEquals(1, focus.abandons)
    }

    @Test
    fun `an error on an earlier utterance keeps focus`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        val first = spokenIds.last()
        now += 800
        manager.emit(FeedbackEvent.RepCounted(2))

        @Suppress("DEPRECATION")
        listener().onError(first)

        assertTrue(focus.held)
    }

    @Test
    fun `losing focus to another app clears the held state so the next cue asks again`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))

        focus.onChange(android.media.AudioManager.AUDIOFOCUS_LOSS)
        assertFalse(focus.held)
        now += 800
        manager.emit(FeedbackEvent.RepCounted(2))

        assertEquals(2, focus.requests)
    }

    @Test
    fun `a transient focus loss such as a call stops the current utterance`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))

        focus.onChange(android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)

        verify { tts.stop() }
    }

    @Test
    fun `a refused focus request does not speak but still vibrates and is asked again`() {
        initOk()
        focus.grant = false
        manager.emit(FeedbackEvent.RepCounted(1))
        manager.stopCurrentSpeech()

        verify(exactly = 0) { tts.speak(any<CharSequence>(), any(), any(), any()) }
        verify(exactly = 1) { vibrator.vibrate(any<android.os.VibrationEffect>()) }
        assertEquals(0, focus.abandons)
        now += 800
        manager.emit(FeedbackEvent.RepCounted(2))
        assertEquals(2, focus.requests)
    }

    @Test
    fun `two different rep numbers 200 ms apart are both spoken`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(4))
        now += 200
        manager.emit(FeedbackEvent.RepCounted(5))

        verify(exactly = 2) { tts.speak(any<CharSequence>(), any(), any(), any()) }
    }

    @Test
    fun `the same rep number twice is spoken once`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(4))
        now += 200
        manager.emit(FeedbackEvent.RepCounted(4))

        verify(exactly = 1) { tts.speak(any<CharSequence>(), any(), any(), any()) }
    }

    @Test
    fun `rep one of the next set is spoken even if the last set also ended on one`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        now += 20_000
        manager.emit(FeedbackEvent.RepCounted(1))

        verify(exactly = 2) { tts.speak(any<CharSequence>(), any(), any(), any()) }
    }

    @Test
    fun `SetComplete is queued behind the last count instead of cutting it off`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(5))
        now += 200
        manager.emit(FeedbackEvent.SetComplete)

        verify(exactly = 1) {
            tts.speak(any<CharSequence>(), TextToSpeech.QUEUE_ADD, any(), any())
        }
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
    fun `utterance ids are unique so a flushed cue cannot be mistaken for the last one`() {
        initOk()
        manager.emit(FeedbackEvent.PersonalRecord)
        now += 2_000
        manager.emit(FeedbackEvent.PersonalRecord)

        assertEquals(2, spokenIds.toSet().size)
    }

    private fun spokenCount() = spokenIds.size

    @Test
    fun `a TTS engine that dies without any callback releases focus through the watchdog`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))

        assertEquals(FeedbackManager.FOCUS_WATCHDOG_MS, scheduler.pending.single().delayMs)
        scheduler.fireAll()

        assertFalse(focus.held)
        assertEquals(1, focus.abandons)
    }

    @Test
    fun `onDone replaces the watchdog with the idle release`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        listener().onDone(spokenIds.last())

        assertEquals(FeedbackManager.FOCUS_IDLE_RELEASE_MS, scheduler.pending.single().delayMs)
    }

    @Test
    fun `a throwing tts speak releases focus and does not propagate`() {
        initOk()
        every { tts.speak(any<CharSequence>(), any(), any(), any<String>()) } throws RuntimeException("dead")

        manager.emit(FeedbackEvent.RepCounted(1))

        assertFalse(focus.held)
        assertEquals(1, focus.abandons)
    }

    @Test
    fun `a rep after a transient focus loss is not spoken but still vibrates`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        focus.onChange(android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        now += 800
        manager.emit(FeedbackEvent.RepCounted(2))

        assertEquals(1, spokenCount())
        verify(exactly = 2) { vibrator.vibrate(any<android.os.VibrationEffect>()) }
    }

    @Test
    fun `after the focus gain following a transient loss the next rep is spoken`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        focus.onChange(android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        focus.onChange(android.media.AudioManager.AUDIOFOCUS_GAIN)
        now += 800
        manager.emit(FeedbackEvent.RepCounted(2))

        assertEquals(2, spokenCount())
    }

    @Test
    fun `a transient loss whose gain never arrives does not silence the counter for good`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        focus.onChange(android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        now += 800
        manager.emit(FeedbackEvent.RepCounted(2))
        assertEquals(1, spokenCount())

        scheduler.fireAll()
        now += 30_000
        manager.emit(FeedbackEvent.RepCounted(3))

        assertEquals(2, spokenCount())
    }

    @Test
    fun `onError with a code on the last utterance releases focus`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))

        listener().onError(spokenIds.last(), TextToSpeech.ERROR_SYNTHESIS)

        assertFalse(focus.held)
    }

    @Test
    fun `onStop of the last utterance schedules one idle release that abandons focus`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        listener().onStop(spokenIds.last(), true)

        assertEquals(FeedbackManager.FOCUS_IDLE_RELEASE_MS, scheduler.pending.single().delayMs)
        scheduler.fireAll()
        assertFalse(focus.held)
        assertEquals(1, focus.abandons)
    }

    @Test
    fun `switching engine abandons focus and a late callback from the old engine is ignored`() {
        initOk()
        manager.emit(FeedbackEvent.RepCounted(1))
        val oldId = spokenIds.last()
        val oldListener = listener()
        val oldTts = tts

        manager.setTtsEngine("x")
        assertFalse(focus.held)
        oldListener.onDone(oldId)
        assertTrue(scheduler.pending.isEmpty())

        initOk()
        now += 800
        manager.emit(FeedbackEvent.RepCounted(2))
        verify(exactly = 1) { tts.speak(any<CharSequence>(), any(), any(), any()) }
        verify(exactly = 1) { oldTts.speak(any<CharSequence>(), any(), any(), any()) }
        assertTrue(focus.held)
    }

    @Test
    fun `a stale init error from the old engine does not switch the new engine off`() {
        manager.setTtsEngine("x")
        initListeners[1].onInit(TextToSpeech.SUCCESS)
        initListeners[0].onInit(TextToSpeech.ERROR)

        assertTrue(manager.voiceAvailable.value)
    }

    @Test
    fun `a stale init success from the old engine does not mark the new engine ready`() {
        manager.setTtsEngine("x")
        initListeners[0].onInit(TextToSpeech.SUCCESS)
        manager.emit(FeedbackEvent.RepCounted(1))

        assertFalse(manager.voiceAvailable.value)
        verify(exactly = 0) { tts.speak(any<CharSequence>(), any(), any(), any()) }
    }
}
