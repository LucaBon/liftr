package com.liftr.ui.screens.about

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.liftr.data.export.FileExporter
import com.liftr.domain.model.ExportResult
import com.liftr.infrastructure.crash.CrashLog
import com.liftr.infrastructure.crash.NativeCrashTrigger
import com.liftr.ui.screens.workout.RealTimeModeGate
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject

/** The local crash log on the About screen: how many entries, share them, clear them. */
@HiltViewModel
class AboutViewModel internal constructor(
    private val crashLog: CrashLog,
    private val fileExporter: FileExporter,
    gate: RealTimeModeGate,
    private val ioDispatcher: CoroutineDispatcher
) : ViewModel() {

    @Inject constructor(crashLog: CrashLog, fileExporter: FileExporter, gate: RealTimeModeGate) :
        this(crashLog, fileExporter, gate, Dispatchers.IO)

    /** Whether the debug-only "force a native crash" entry is shown. */
    val nativeCrashAllowed: Boolean = gate.nativeCrashAllowed

    private val _entryCount = MutableStateFlow(0)
    val entryCount: StateFlow<Int> = _entryCount.asStateFlow()

    private val _shareFailed = MutableStateFlow(false)
    val shareFailed: StateFlow<Boolean> = _shareFailed.asStateFlow()

    init {
        refresh()
    }

    private fun refresh() {
        viewModelScope.launch {
            _entryCount.value = withContext(ioDispatcher) { crashLog.entryCount() }
        }
    }

    /** Bundles the entries into one text file and opens the share sheet; does nothing without entries. */
    fun share(chooserTitle: String) {
        viewModelScope.launch {
            val text = withContext(ioDispatcher) { crashLog.bundle() } ?: return@launch
            _shareFailed.value = false
            try {
                fileExporter.exportAndShare(
                    ExportResult(
                        content = text,
                        fileName = "${CrashLog.SHARE_FILE_PREFIX}${LocalDate.now()}.txt",
                        mimeType = "text/plain",
                        workoutCount = 0,
                        setCount = 0
                    ),
                    chooserTitle
                )
            } catch (_: Exception) {
                _shareFailed.value = true
            }
        }
    }

    fun clear() {
        viewModelScope.launch {
            withContext(ioDispatcher) { crashLog.clear() }
            refresh()
        }
    }

    /** Debug builds only: the gate decides, so a release build does nothing here. */
    fun forceNativeCrash() {
        if (nativeCrashAllowed) NativeCrashTrigger.trigger()
    }
}
