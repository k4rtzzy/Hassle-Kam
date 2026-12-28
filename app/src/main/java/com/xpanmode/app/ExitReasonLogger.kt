package com.xpanmode.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight exit-reason & crash/logcat diagnostics (adapted from AGC's ExitReasonLogger & LogcatDumper).
 */
object ExitReasonLogger {
    private const val LOG_FILE = "xpan_diagnostics.log"
    private const val MAX_BYTES = 128 * 1024

    @Volatile
    private var crashHandlerInstalled = false

    private fun logFile(ctx: Context): File = File(ctx.applicationContext.filesDir, LOG_FILE)

    private fun timestamp(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())

    fun installUncaughtHandler(ctx: Context) {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val app = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                recordEvent(app, "UNCAUGHT [${thread.name}]: ${sw}")
            } catch (_: Throwable) {
            }
            prev?.uncaughtException(thread, throwable)
        }
    }

    fun recordEvent(ctx: Context, message: String) {
        try {
            val f = logFile(ctx)
            if (f.exists() && f.length() > MAX_BYTES) {
                val tail = f.readText().takeLast(MAX_BYTES / 2)
                f.writeText(tail)
            }
            f.appendText("[${timestamp()}] $message\n")
        } catch (_: Throwable) {
        }
    }

    fun captureLastExitReason(ctx: Context): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        return try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
            val list = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 5)
            if (list.isEmpty()) return null
            val sb = StringBuilder()
            for (info in list) {
                val reason = when (info.reason) {
                    ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
                    ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
                    ApplicationExitInfo.REASON_CRASH -> "CRASH"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
                    ApplicationExitInfo.REASON_ANR -> "ANR"
                    ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INIT_FAILURE"
                    ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERM_CHANGE"
                    ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
                    ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
                    else -> "OTHER(${info.reason})"
                }
                val dt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(info.timestamp))
                sb.append("[$dt] reason=$reason status=${info.status} pss=${info.pss}KB rss=${info.rss}KB desc=${info.description ?: ""}\n")
            }
            sb.toString()
        } catch (_: Throwable) {
            null
        }
    }

    /** Export combined exit reasons, device metadata, diagnostics log, and recent logcat tail. */
    fun exportReport(ctx: Context, repo: LensRepository? = null): File {
        val out = File(ctx.cacheDir, "hassle_kam_diagnostic_report.txt")
        val sb = StringBuilder()
        sb.append("=== Hassle Kam Diagnostics ===\n")
        sb.append("Time: ${timestamp()}\n")
        sb.append("Device: ${DeviceMarketName.resolve(ctx)} (${Build.MANUFACTURER} ${Build.MODEL} / ${Build.DEVICE})\n")
        sb.append("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n")
        sb.append("OEM Profile: ${OemCameraProfile.kind.name}\n")
        sb.append("Failed physical IDs: ${CameraRouting.failedLensIds().joinToString()}\n\n")

        captureLastExitReason(ctx)?.let {
            sb.append("=== Historical Exit Reasons ===\n").append(it).append('\n')
        }
        repo?.let {
            sb.append("=== Camera Report ===\n").append(it.report()).append('\n')
        }
        val f = logFile(ctx)
        if (f.exists()) {
            sb.append("=== App Event & Crash Log ===\n").append(f.readText()).append('\n')
        }
        try {
            val proc = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "200", "-v", "time"))
            val tail = proc.inputStream.bufferedReader().readText()
            proc.waitFor()
            if (tail.isNotBlank()) {
                sb.append("=== Logcat Tail ===\n").append(tail).append('\n')
            }
        } catch (_: Throwable) {
        }
        out.writeText(sb.toString())
        return out
    }

    fun buildShareTextIntent(ctx: Context, repo: LensRepository? = null): Intent {
        val f = exportReport(ctx, repo)
        val snippet = f.readText().take(32_000)
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Hassle Kam diagnostic report (${Build.MODEL})")
            putExtra(Intent.EXTRA_TEXT, snippet)
        }
    }
}
