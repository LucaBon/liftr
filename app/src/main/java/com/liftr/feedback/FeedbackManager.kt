package com.liftr.feedback

import timber.log.Timber
import android.content.Context
import android.content.res.Configuration
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.liftr.R
import com.liftr.domain.feedback.FeedbackLanguage
import com.liftr.domain.feedback.FeedbackVerbosity
import com.liftr.domain.feedback.IFeedbackEmitter
import com.liftr.domain.feedback.TtsEngineInfo
import com.liftr.domain.model.FeedbackEvent
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android implementation of [IFeedbackEmitter].
 *
 * Uses [TextToSpeech] for voice cues, [Vibrator] for haptic feedback,
 * and [ToneGenerator] for simple beeps.
 *
 * Language, verbosity and TTS engine are configured from settings via
 * [setLanguage], [setVerbosity] and [setTtsEngine]. Spoken strings are loaded
 * from a locale-specific Android [Context] so the text handed to TTS always
 * matches the voice locale — otherwise an Italian voice would try to read
 * English words, which is what made pronunciation sound garbled.
 */
@Singleton
class FeedbackManager internal constructor(
    private val appContext: Context,
    private val clock: () -> Long,
    private val ttsFactory: (Context, TextToSpeech.OnInitListener, String?) -> TextToSpeech,
    private val vibrator: Vibrator,
    private val audioFocus: SpeechAudioFocus,
    private val scheduler: (Long, Runnable) -> (() -> Unit)
) : IFeedbackEmitter {

    @Inject
    constructor(@ApplicationContext appContext: Context) : this(
        appContext,
        System::currentTimeMillis,
        ::createAndroidTts,
        systemVibrator(appContext),
        AndroidSpeechAudioFocus(appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager),
        mainLooperScheduler()
    )

    companion object {
        /** Per-category minimum interval — no event category fires more often than this. */
        const val GLOBAL_CATEGORY_COOLDOWN_MS = 1500L

        /** Guards against a double-fired jump event: every real jump is announced. */
        const val JUMP_DUPLICATE_GUARD_MS = 300L

        /** The same rep number inside this window is a double-fired event, not a new rep. */
        const val REP_DUPLICATE_WINDOW_MS = 1500L

        /** Focus is given back this long after the last cue ends, unless another cue follows. */
        const val FOCUS_IDLE_RELEASE_MS = 8_000L

        /** Last resort when TTS never reports back (its process died): focus is dropped this long after a cue. */
        const val FOCUS_WATCHDOG_MS = FOCUS_IDLE_RELEASE_MS + 10_000L
        const val FORM_WARNING_COOLDOWN_NORMAL_MS = 10_000L
        const val FORM_WARNING_COOLDOWN_VERBOSE_MS = 5_000L
        const val VELOCITY_ALERT_COOLDOWN_NORMAL_MS = 5_000L
        const val VELOCITY_ALERT_COOLDOWN_VERBOSE_MS = 3_000L

        private fun mainLooperScheduler(): (Long, Runnable) -> (() -> Unit) {
            val handler = Handler(Looper.getMainLooper())
            return { delayMs, task ->
                handler.postDelayed(task, delayMs)
                ({ handler.removeCallbacks(task) })
            }
        }

        private fun createAndroidTts(
            context: Context,
            listener: TextToSpeech.OnInitListener,
            engine: String?
        ): TextToSpeech =
            if (engine.isNullOrBlank()) TextToSpeech(context, listener)
            else TextToSpeech(context, listener, engine)

        // Vibrator service (API 31+ uses VibratorManager)
        private fun systemVibrator(context: Context): Vibrator =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
    }

    private val audioEnabled = AtomicBoolean(true)
    private val hapticEnabled = AtomicBoolean(true)
    private val verbosity = AtomicReference(FeedbackVerbosity.DEFAULT)
    private val currentLocale = AtomicReference(resolveLocale(FeedbackLanguage.DEFAULT))
    private val currentEngine = AtomicReference<String?>(null)

    /** Context bound to the selected TTS locale — used for `getString` lookups. */
    @Volatile
    private var localizedContext: Context = localizedContextFor(currentLocale.get())

    // Debounce tracking
    private val lastCategoryTime = ConcurrentHashMap<String, Long>()
    private val lastFormWarningTime = ConcurrentHashMap<String, Long>()
    private val lastVelocityAlertTime = AtomicLong(0L)

    /**
     * Focus ends when the last utterance handed to TTS has finished (or was cut off) and no
     * cue follows within [FOCUS_IDLE_RELEASE_MS]. Callbacks for earlier, flushed utterances are ignored.
     */
    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onDone(utteranceId: String?) = scheduleReleaseIfLast(utteranceId)

        override fun onStop(utteranceId: String?, interrupted: Boolean) = scheduleReleaseIfLast(utteranceId)

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            Timber.w("TTS utterance %s failed", utteranceId)
            releaseIfLast(utteranceId)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            Timber.w("TTS utterance %s failed (error=%d)", utteranceId, errorCode)
            releaseIfLast(utteranceId)
        }
    }

    // TTS engine — initialized eagerly for low-latency first utterance.
    private val ttsReady = AtomicBoolean(false)

    /** True once a TTS engine initialised and a usable voice language is set. */
    private val _voiceAvailable = MutableStateFlow(false)
    override val voiceAvailable: StateFlow<Boolean> = _voiceAvailable.asStateFlow()

    // Audio focus is held from the first spoken cue until the speech has been idle for
    // FOCUS_IDLE_RELEASE_MS. All of this state is guarded by focusLock: TTS and audio-focus
    // callbacks arrive on binder threads while cues come from the main thread.
    private val focusLock = Any()
    private var focusHeld = false
    private var lastUtteranceId: String? = null
    private var cancelPendingRelease: (() -> Unit)? = null
    // a call or another transient holder took focus: stay quiet (haptics still fire) until GAIN or the watchdog
    private var suspendedByTransientLoss = false
    private val ttsGeneration = AtomicInteger(0)
    private val utteranceCounter = AtomicLong(0L)
    private val lastRep = AtomicReference<Pair<Int, Long>?>(null)
    @Volatile
    private var tts: TextToSpeech = createTts(engine = null)

    /**
     * Built lazily and defensively: the ToneGenerator constructor throws
     * RuntimeException("Init failed") when the media server cannot allocate a
     * tone resource. As an eagerly-initialised field of a @Singleton that
     * exception escapes Hilt construction and crashes the app the first time
     * anything injects feedback. Audio cues are optional, so degrade to silence.
     */
    private val toneGenerator: ToneGenerator? by lazy {
        runCatching {
            ToneGenerator(AudioManager.STREAM_MUSIC, ToneGenerator.MAX_VOLUME)
        }.onFailure {
            Timber.w(it, "ToneGenerator unavailable, tone cues disabled")
        }.getOrNull()
    }

    // ── IFeedbackEmitter ──────────────────────────────────────────────

    override fun emit(event: FeedbackEvent) {
        val level = verbosity.get()
        when (event) {
            is FeedbackEvent.RepCounted -> {
                if (isDuplicateRep(event.repNumber)) return
                speak("${event.repNumber}", TextToSpeech.QUEUE_FLUSH)
                vibrateShort()
            }
            is FeedbackEvent.JumpMeasured -> {
                if (!throttleCategory("rep", JUMP_DUPLICATE_GUARD_MS)) return
                speak(
                    localizedContext.resources.getQuantityString(
                        R.plurals.tts_jump_height, event.heightCm, event.heightCm
                    ),
                    TextToSpeech.QUEUE_FLUSH
                )
                vibrateShort()
            }
            is FeedbackEvent.SetComplete -> {
                if (!throttleCategory("set")) return
                speakRes(R.string.tts_set_complete, TextToSpeech.QUEUE_ADD)
                vibrateDouble()
            }
            is FeedbackEvent.VelocityLossAlert -> {
                if (level == FeedbackVerbosity.MINIMAL) return
                if (!shouldAlertVelocity(level)) return
                if (!throttleCategory("velocity")) return
                speakRes(R.string.tts_velocity_drop, TextToSpeech.QUEUE_ADD)
                vibrateLong()
            }
            is FeedbackEvent.FormWarning -> {
                if (level == FeedbackVerbosity.MINIMAL) return
                if (!shouldAlertForm(event.issue.message, level)) return
                if (!throttleCategory("form_warning")) return
                speakRes(R.string.tts_form_warning, TextToSpeech.QUEUE_ADD)
                vibrateMedium()
            }
            is FeedbackEvent.FormCritical -> {
                if (!shouldAlertForm(event.issue.message, level)) return
                if (!throttleCategory("form_critical")) return
                speakRes(R.string.tts_form_critical, TextToSpeech.QUEUE_FLUSH)
                vibrateTriple()
            }
            is FeedbackEvent.DepthAchieved -> {
                if (!throttleCategory("depth")) return
                playTone()
                if (level != FeedbackVerbosity.MINIMAL) vibrateShort()
            }
            is FeedbackEvent.DepthInsufficient -> {
                if (!throttleCategory("depth_insufficient")) return
                speakRes(R.string.tts_depth_insufficient, TextToSpeech.QUEUE_ADD)
                vibrateDouble()
            }
            is FeedbackEvent.PersonalRecord -> {
                if (!throttleCategory("pr")) return
                speakRes(R.string.tts_personal_record, TextToSpeech.QUEUE_FLUSH)
                vibrateTriple()
            }
            is FeedbackEvent.RestComplete -> {
                if (!throttleCategory("rest")) return
                speakRes(R.string.tts_rest_complete, TextToSpeech.QUEUE_FLUSH)
                vibrateDouble()
            }
            is FeedbackEvent.TempoCountdown -> {
                if (!throttleCategory("tempo_count")) return
                speak("${event.remainingSeconds}", TextToSpeech.QUEUE_FLUSH)
            }
            is FeedbackEvent.TempoHold -> {
                if (event.remainingSeconds <= 0) return
                if (!throttleCategory("tempo_hold")) return
                speak(
                    localizedContext.getString(R.string.tts_tempo_hold, event.remainingSeconds),
                    TextToSpeech.QUEUE_FLUSH
                )
            }
            is FeedbackEvent.VoiceTest -> speakRes(R.string.tts_voice_test, TextToSpeech.QUEUE_FLUSH)
            is FeedbackEvent.TempoSpeedCue -> {
                if (!throttleCategory("tempo_speed")) return
                val resId = if (event.isTooFast) R.string.tts_tempo_slower else R.string.tts_tempo_faster
                speakRes(resId, TextToSpeech.QUEUE_FLUSH)
                vibrateMedium()
            }
        }
    }

    override fun setAudioEnabled(enabled: Boolean) {
        audioEnabled.set(enabled)
        if (!enabled) {
            if (ttsReady.get()) tts.stop()
            releaseFocus()
        }
    }

    override fun setHapticEnabled(enabled: Boolean) {
        hapticEnabled.set(enabled)
    }

    override fun setLanguage(language: FeedbackLanguage) {
        val locale = resolveLocale(language)
        if (locale == currentLocale.get()) return
        currentLocale.set(locale)
        localizedContext = localizedContextFor(locale)
        if (ttsReady.get()) _voiceAvailable.value = applyLocaleToTts(locale)
    }

    override fun setVerbosity(verbosity: FeedbackVerbosity) {
        this.verbosity.set(verbosity)
    }

    override fun setTtsEngine(packageName: String?) {
        val desired = packageName?.takeIf { it.isNotBlank() }
        if (desired == currentEngine.get()) return
        currentEngine.set(desired)
        // Re-init the engine. stop()+shutdown() first to release the old instance.
        runCatching { tts.stop() }
        runCatching { tts.shutdown() }
        ttsReady.set(false)
        _voiceAvailable.value = false
        releaseFocus()
        tts = createTts(engine = desired)
    }

    override fun getAvailableEngines(): List<TtsEngineInfo> {
        return try {
            tts.engines.orEmpty().map { info ->
                val label = runCatching { info.label.ifBlank { info.name } }.getOrDefault(info.name)
                TtsEngineInfo(packageName = info.name, label = label)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    override fun playCountdownBeep() = playTone()

    override fun stopCurrentSpeech() {
        runCatching { tts.stop() }
        releaseFocus()
    }

    override fun shutdown() {
        runCatching { tts.stop() }
        runCatching { tts.shutdown() }
        runCatching { toneGenerator?.release() }
        ttsReady.set(false)
        _voiceAvailable.value = false
        releaseFocus()
    }

    // ── TTS bootstrap ─────────────────────────────────────────────────

    private fun createTts(engine: String?): TextToSpeech {
        val generation = ttsGeneration.incrementAndGet()
        val listener = TextToSpeech.OnInitListener { status ->
            if (generation != ttsGeneration.get()) return@OnInitListener // an engine that was replaced
            if (status == TextToSpeech.SUCCESS) {
                val usable = applyLocaleToTts(currentLocale.get())
                ttsReady.set(true)
                _voiceAvailable.value = usable
            } else {
                Timber.w("TextToSpeech init failed (status=%d), spoken cues disabled", status)
                ttsReady.set(false)
                _voiceAvailable.value = false
            }
        }
        return ttsFactory(appContext, listener, engine).also { engineTts ->
            runCatching { engineTts.setAudioAttributes(speechAudioAttributes()) }
                .onFailure { Timber.w(it, "Could not set TTS audio attributes") }
            engineTts.setOnUtteranceProgressListener(progressListener)
        }
    }

    /**
     * Set the TTS language to [locale] and select the highest-quality installed
     * voice for it — this is what makes pronunciation actually sound decent,
     * since many devices ship both a compressed and a neural voice per locale.
     */
    private fun applyLocaleToTts(locale: Locale): Boolean {
        var usable = languageUsable(setTtsLanguage(locale))
        if (!usable) {
            // Fall back to English — the default resource strings are English.
            usable = languageUsable(setTtsLanguage(Locale.ENGLISH))
            if (!usable) Timber.w("No usable TTS language for %s or English", locale)
        }
        val bestVoice = pickBestVoice(locale) ?: pickBestVoice(Locale.ENGLISH)
        if (bestVoice != null) {
            runCatching { tts.voice = bestVoice }
        }
        return usable
    }

    private fun setTtsLanguage(locale: Locale): Int =
        runCatching { tts.setLanguage(locale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)

    private fun languageUsable(result: Int): Boolean =
        result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED

    private fun pickBestVoice(locale: Locale): Voice? {
        val voices = runCatching { tts.voices }.getOrNull().orEmpty()
        if (voices.isEmpty()) return null
        return voices.asSequence()
            .filter { it.locale.language == locale.language }
            .filter { !it.isNetworkConnectionRequired }
            .filter { !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
            .maxByOrNull { it.quality }
    }

    // ── Helpers ───────────────────────────────────────────────────────

    private fun speakRes(resId: Int, queueMode: Int) {
        speak(localizedContext.getString(resId), queueMode)
    }

    private fun speak(text: String, queueMode: Int) {
        if (!audioEnabled.get() || !ttsReady.get()) return
        val id = "liftr-${utteranceCounter.incrementAndGet()}"
        if (!claimFocusFor(id)) return
        // a rejected call never reports back, so nothing would end the focus we just took
        val result = runCatching { tts.speak(text, queueMode, null, id) }
            .onFailure { Timber.w(it, "TTS speak failed") }
            .getOrDefault(TextToSpeech.ERROR)
        if (result == TextToSpeech.ERROR) releaseIfLast(id)
    }

    /** Takes (or keeps) focus for utterance [id] and arms the watchdog; false means stay silent. */
    private fun claimFocusFor(id: String): Boolean = synchronized(focusLock) {
        if (suspendedByTransientLoss) return@synchronized false
        cancelPendingReleaseLocked()
        if (!focusHeld) {
            focusHeld = runCatching { audioFocus.request(::onFocusChange) }
                .onFailure { Timber.w(it, "Audio focus request failed") }
                .getOrDefault(false)
        }
        if (focusHeld) {
            lastUtteranceId = id
            // if the TTS process dies no end callback ever comes; onDone/onStop replace this
            scheduleReleaseLocked(FOCUS_WATCHDOG_MS, id)
        }
        focusHeld
    }

    private fun isDuplicateRep(repNumber: Int): Boolean {
        val now = clock()
        val previous = lastRep.getAndSet(repNumber to now)
        return previous != null && previous.first == repNumber && now - previous.second < REP_DUPLICATE_WINDOW_MS
    }

    private fun onFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> releaseFocus()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                synchronized(focusLock) {
                    suspendedByTransientLoss = true
                    // GAIN may never come; the watchdog then gives focus up and clears the flag
                    scheduleReleaseLocked(FOCUS_WATCHDOG_MS, lastUtteranceId)
                }
                runCatching { tts.stop() }
            }
            AudioManager.AUDIOFOCUS_GAIN -> synchronized(focusLock) { suspendedByTransientLoss = false }
        }
    }

    private fun scheduleReleaseIfLast(utteranceId: String?) {
        synchronized(focusLock) {
            if (utteranceId == null || utteranceId != lastUtteranceId || !focusHeld) return
            scheduleReleaseLocked(FOCUS_IDLE_RELEASE_MS, utteranceId)
        }
    }

    private fun scheduleReleaseLocked(delayMs: Long, utteranceId: String?) {
        cancelPendingReleaseLocked()
        cancelPendingRelease = scheduler(delayMs) {
            synchronized(focusLock) {
                // a cue spoken after this fired but before it got the lock replaced the id
                if (lastUtteranceId == utteranceId) releaseFocusLocked()
            }
        }
    }

    private fun releaseIfLast(utteranceId: String?) {
        synchronized(focusLock) {
            if (utteranceId != null && utteranceId == lastUtteranceId) releaseFocusLocked()
        }
    }

    private fun releaseFocus() = synchronized(focusLock) { releaseFocusLocked() }

    private fun releaseFocusLocked() {
        cancelPendingReleaseLocked()
        lastUtteranceId = null
        suspendedByTransientLoss = false
        if (focusHeld) {
            focusHeld = false
            runCatching { audioFocus.abandon() }.onFailure { Timber.w(it, "Audio focus abandon failed") }
        }
    }

    private fun cancelPendingReleaseLocked() {
        cancelPendingRelease?.invoke()
        cancelPendingRelease = null
    }

    private fun playTone() {
        if (!audioEnabled.get()) return
        val generator = toneGenerator ?: return
        runCatching { generator.startTone(ToneGenerator.TONE_PROP_BEEP, 150) }
    }

    // ── Haptic helpers ────────────────────────────────────────────────

    private fun vibrateShort() {
        vibrate(VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun vibrateDouble() {
        vibrate(VibrationEffect.createWaveform(longArrayOf(0, 80, 100, 80), -1))
    }

    private fun vibrateMedium() {
        vibrate(VibrationEffect.createOneShot(100, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun vibrateLong() {
        vibrate(VibrationEffect.createOneShot(300, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun vibrateTriple() {
        vibrate(VibrationEffect.createWaveform(longArrayOf(0, 60, 80, 60, 80, 60), -1))
    }

    private fun vibrate(effect: VibrationEffect) {
        if (!hapticEnabled.get()) return
        vibrator.vibrate(effect)
    }

    // ── Throttling ────────────────────────────────────────────────────

    private fun throttleCategory(category: String, cooldownMs: Long = GLOBAL_CATEGORY_COOLDOWN_MS): Boolean {
        val now = clock()
        val last = lastCategoryTime[category] ?: 0L
        if (now - last < cooldownMs) return false
        lastCategoryTime[category] = now
        return true
    }

    private fun shouldAlertVelocity(level: FeedbackVerbosity): Boolean {
        val cooldown = if (level == FeedbackVerbosity.VERBOSE)
            VELOCITY_ALERT_COOLDOWN_VERBOSE_MS else VELOCITY_ALERT_COOLDOWN_NORMAL_MS
        val now = clock()
        val last = lastVelocityAlertTime.get()
        if (now - last < cooldown) return false
        return lastVelocityAlertTime.compareAndSet(last, now)
    }

    private fun shouldAlertForm(issueKey: String, level: FeedbackVerbosity): Boolean {
        val cooldown = if (level == FeedbackVerbosity.VERBOSE)
            FORM_WARNING_COOLDOWN_VERBOSE_MS else FORM_WARNING_COOLDOWN_NORMAL_MS
        val now = clock()
        val last = lastFormWarningTime[issueKey] ?: 0L
        if (now - last < cooldown) return false
        lastFormWarningTime[issueKey] = now
        return true
    }

    // ── Locale resolution ─────────────────────────────────────────────

    private fun resolveLocale(language: FeedbackLanguage): Locale = when (language) {
        FeedbackLanguage.SYSTEM -> {
            val system = Locale.getDefault()
            if (system.language == "it") Locale.ITALIAN else Locale.ENGLISH
        }
        FeedbackLanguage.ENGLISH -> Locale.ENGLISH
        FeedbackLanguage.ITALIAN -> Locale.ITALIAN
    }

    private fun localizedContextFor(locale: Locale): Context {
        val config = Configuration(appContext.resources.configuration)
        config.setLocale(locale)
        return appContext.createConfigurationContext(config)
    }
}
