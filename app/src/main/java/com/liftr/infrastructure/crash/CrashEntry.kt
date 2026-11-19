package com.liftr.infrastructure.crash

import java.time.Instant

/** What a log entry records. [label] is written into the file and its name. */
enum class CrashKind(val label: String) {
    CRASH("crash"),
    NATIVE_CRASH("native-crash"),
    ANR("anr"),
    ANALYSIS_FAILURE("analysis-failure")
}

/** App, Android and device facts written at the top of every entry. */
data class DeviceInfo(val app: String, val android: String, val device: String)

/**
 * One log entry: a [kind], when it happened, a few `name: value` [fields] and a free [body]
 * (a stack trace or a trace excerpt). It never holds video, file content or body measurements.
 */
data class CrashEntry(
    val kind: CrashKind,
    val timeMs: Long,
    val fields: List<Pair<String, String>> = emptyList(),
    val body: String = ""
) {
    fun format(device: DeviceInfo): String = buildString {
        appendLine("kind: ${kind.label}")
        appendLine("time: ${Instant.ofEpochMilli(timeMs)}")
        appendLine("app: ${device.app}")
        appendLine("android: ${device.android}")
        appendLine("device: ${device.device}")
        fields.forEach { (name, value) -> appendLine("$name: ${value.take(MAX_FIELD_CHARS)}") }
        appendLine("---")
        append(body.take(MAX_BODY_CHARS))
        if (!endsWith("\n")) appendLine()
    }

    private companion object {
        const val MAX_FIELD_CHARS = 500
        const val MAX_BODY_CHARS = 32_000
    }
}
