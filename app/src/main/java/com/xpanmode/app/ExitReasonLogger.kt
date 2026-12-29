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
 * Redacts API keys / tokens before writing or sharing reports.
 */
object ExitReasonLogger {
    private const val LOG_FILE_BASE = "xpan_diagnostics"
    private const val MAX_BYTES = 128 * 1024
    private val ioLock = Any()

    @Volatile
    private var logSuffix: String = ""

    @Volatile
    private var crashHandlerInstalled = false

    fun configureLogFile(suffix: String) {
        logSuffix = suffix.replace(Regex("[^A-Za-z0-9_-]"), "")
    }

    private val REDACT_AIZA = Regex("""AIza[0-9A-Za-z\-_]{20,}""")
    private val REDACT_QUERY_KEY = Regex("""([?&]key=)[^&\s"']+""", RegexOption.IGNORE_CASE)
    private val REDACT_JSON_KEY = Regex("""("?(?:gemini_?api_?key|api_?key|token|password)"?\s*[:=]\s*"?)[^"',}\s]+""", RegexOption.IGNORE_CASE)

    fun redactSecrets(text: String): String = text
        .replace(REDACT_AIZA, "[REDACTED_API_KEY]")
        .replace(REDACT_QUERY_KEY, "$1[REDACTED]")
        .replace(REDACT_JSON_KEY, "$1[REDACTED]")

    private fun logFile(ctx: Context): File = File(ctx.applicationContext.filesDir, "${LOG_FILE_BASE}${logSuffix}.log")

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
                recordEvent(app, "UNCAUGHT [${thread.name}]: ${redactSecrets(sw.toString())}")
            } catch (_: Throwable) {
            }
            prev?.uncaughtException(thread, throwable)
        }
    }

    fun recordEvent(ctx: Context, message: String) {
        synchronized(ioLock) {
            try {
                val f = logFile(ctx)
                if (f.exists() && f.length() > MAX_BYTES) {
                    val tail = f.readText().takeLast(MAX_BYTES / 2)
                    f.writeText(tail)
                }
                f.appendText("[${timestamp()}] ${redactSecrets(message)}\n")
            } catch (_: Throwable) {
            }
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

    /** Export combined exit reasons, device metadata, camera report, diagnostics log, and app-UID logcat tail. */
    fun exportReport(ctx: Context, cameraReportText: String? = null): File {
        val out = File(ctx.cacheDir, "hassle_kam_diagnostic_report.txt")
        val sb = StringBuilder()
        sb.append("=== Hassle Kam Diagnostics ===\n")
        sb.append("Time: ${timestamp()}\n")
        sb.append("App: ${BuildConfig.VERSION_NAME} (versionCode=${BuildConfig.VERSION_CODE})\n")
        sb.append("Device: ${DeviceMarketName.resolve(ctx)} (${Build.MANUFACTURER} ${Build.MODEL} / ${Build.DEVICE})\n")
        sb.append("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n")
        sb.append("OEM Profile: ${OemCameraProfile.kind.name}\n")
        sb.append("Failed physical IDs: ${CameraRouting.failedLensIds().joinToString()}\n")
        if (QuadBayerTools.lastSkipReason.isNotBlank()) {
            sb.append("QuadBayer status: ${QuadBayerTools.lastSkipReason}\n")
        }
        sb.append('\n')

        captureLastExitReason(ctx)?.let {
            sb.append("=== Historical Exit Reasons ===\n").append(it).append('\n')
        }
        if (!cameraReportText.isNullOrBlank()) {
            sb.append("=== Camera Report ===\n").append(cameraReportText).append("\n\n")
        }
        val f = logFile(ctx)
        if (f.exists()) {
            sb.append("=== App Event & Crash Log ===\n").append(f.readText()).append('\n')
        }
        sb.append("=== Logcat Tail (app UID only on non-root devices) ===\n")
        try {
            val proc = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "200", "-v", "time"))
            val tail = proc.inputStream.bufferedReader().readText()
            proc.waitFor()
            if (tail.isNotBlank()) {
                sb.append(tail).append('\n')
            } else {
                sb.append("(empty)\n")
            }
        } catch (e: Throwable) {
            sb.append("(unavailable: ${e.message})\n")
        }
        out.writeText(redactSecrets(sb.toString()), Charsets.UTF_8)
        return out
    }

    fun buildShareTextIntent(ctx: Context, cameraReportText: String? = null): Intent {
        val f = exportReport(ctx, cameraReportText)
        val snippet = f.readText(Charsets.UTF_8).take(32_000)
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Hassle Kam diagnostic report (${Build.MODEL})")
            putExtra(Intent.EXTRA_TEXT, snippet)
        }
    }
}
