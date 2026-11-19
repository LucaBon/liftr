package com.liftr.infrastructure.crash

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Reads the process exits Android kept for this app (API 30+). Blocking: call it off the main thread. */
object ExitReasonReader {
    private const val MAX_TRACE_BYTES = 64 * 1024
    private const val READ_BUFFER_BYTES = 4096

    fun read(context: Context): List<ExitRecord> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        return runCatching {
            val manager = context.getSystemService(ActivityManager::class.java)
            manager.getHistoricalProcessExitReasons(context.packageName, 0, 0).map(::toRecord)
        }.getOrDefault(emptyList())
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun toRecord(info: ApplicationExitInfo) = ExitRecord(
        reason = when (info.reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> ExitReason.CRASH_NATIVE
            ApplicationExitInfo.REASON_ANR -> ExitReason.ANR
            else -> ExitReason.OTHER
        },
        timestampMs = info.timestamp,
        pid = info.pid,
        processName = info.processName,
        description = info.description,
        status = info.status,
        trace = { info.traceInputStream?.use { readCapped(it) } }
    )

    private fun readCapped(stream: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(READ_BUFFER_BYTES)
        while (out.size() < MAX_TRACE_BYTES) {
            val n = stream.read(buffer, 0, minOf(buffer.size, MAX_TRACE_BYTES - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}
