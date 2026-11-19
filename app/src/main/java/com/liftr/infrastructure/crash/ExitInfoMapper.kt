package com.liftr.infrastructure.crash

/** The exit reasons the log keeps; every other reason Android reports is ignored. */
enum class ExitReason { CRASH_NATIVE, ANR, OTHER }

/**
 * A process exit as Android reports it (`ApplicationExitInfo`), copied into plain values so the
 * mapping below needs no framework. [trace] reads the trace stream, already size-capped, or
 * returns null when Android has none.
 */
data class ExitRecord(
    val reason: ExitReason,
    val timestampMs: Long,
    val pid: Int,
    val processName: String,
    val description: String?,
    val status: Int,
    val trace: () -> ByteArray?
)

/** Turns [ExitRecord]s into log entries: only native crashes and ANRs become entries. */
object ExitInfoMapper {
    private const val MIN_PRINTABLE_RUN = 6
    private const val BYTE_MASK = 0xFF
    private const val FIRST_PRINTABLE = 0x20
    private const val LAST_PRINTABLE = 0x7E

    fun toEntry(record: ExitRecord): CrashEntry? {
        val kind = when (record.reason) {
            ExitReason.CRASH_NATIVE -> CrashKind.NATIVE_CRASH
            ExitReason.ANR -> CrashKind.ANR
            ExitReason.OTHER -> return null
        }
        val trace = runCatching { record.trace() }.getOrNull()
        val body = when {
            trace == null -> "(no trace available)"
            // The native tombstone is a protobuf: keep only the readable strings in it.
            kind == CrashKind.NATIVE_CRASH -> printableRuns(trace)
            else -> trace.toString(Charsets.UTF_8)
        }
        return CrashEntry(
            kind = kind,
            timeMs = record.timestampMs,
            fields = listOf(
                "process" to record.processName,
                "pid" to record.pid.toString(),
                "status" to record.status.toString(),
                "description" to (record.description ?: "")
            ),
            body = body
        )
    }

    private fun printableRuns(bytes: ByteArray): String {
        val out = StringBuilder()
        val run = StringBuilder()
        fun flush() {
            if (run.length >= MIN_PRINTABLE_RUN) out.appendLine(run)
            run.setLength(0)
        }
        for (b in bytes) {
            val c = b.toInt() and BYTE_MASK
            if (c in FIRST_PRINTABLE..LAST_PRINTABLE) run.append(c.toChar()) else flush()
        }
        flush()
        return out.toString()
    }
}
