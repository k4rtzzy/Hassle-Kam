package com.xpanmode.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.atan
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Lightweight on-device Self-Test suite designed for verifying builds directly on
 * vivo X200 Ultra (V2454A / V2454DA, OriginOS 7 / Android 17) without PC/adb.
 *
 * - Stores NO Bitmap / ByteBuffer references (zero memory leak risk).
 * - Never resets or deletes user preferences or calibrations.
 * - Redacts secrets via [ExitReasonLogger.redactSecrets] before displaying/copying/sharing.
 */
object SelfTestRunner {

    private const val TRACE_PREFS = "xpan_last_trace"
    private const val KEY_TRACE_TEXT = "last_trace_v1"
    private const val KEY_TRACE_RING = "trace_ring_v1"
    const val MAX_TRACE_HISTORY = 8
    private const val MAX_RING_PERSIST_CHARS = 5800

    /** Pure-primitive/string trace of the most recent capture attempt (in-memory + persisted snapshot). */
    data class LastCaptureTrace(
        val timestamp: String = "",
        val lensId: String = "",
        val attempt: Int = -1,
        val mode: String = "",
        val upDeviceIsp: Boolean = false,
        val rawHqActive: Boolean = false,
        val inputFormat: String = "",
        val rawSkipReason: String = "",
        val framesCaptured: Int = 0,
        val framesMerged: Int = 0,
        val inputRes: String = "",
        val jpgRes: String = "",
        val jpgSizeBytes: Long = 0L,
        val dngInfo: String = "off/skipped",
        val previewRes: String = "",
        val quadBayerStatus: String = "",
        val durationMs: Long = 0L,
        val heapBeforeMb: Long = 0L,
        val heapAfterMb: Long = 0L,
        val availMemBeforeMb: Long = 0L,
        val availMemAfterMb: Long = 0L,
        val busyBlocked: Boolean = false,
        val lastError: String = ""
    ) {
        fun isEmpty(): Boolean = timestamp.isBlank() && mode.isBlank() && lastError.isBlank() && !busyBlocked
    }

    @Volatile
    private var lastTrace: LastCaptureTrace = LastCaptureTrace()

    private val traceHistory = ArrayList<LastCaptureTrace>(MAX_TRACE_HISTORY)

    @Volatile
    private var persistedTraceText: String = ""

    @Volatile
    private var persistedRingText: String = ""

    @Volatile
    private var busyBlockedCount: Int = 0

    private val traceLock = Any()

    fun getLastCaptureTrace(): LastCaptureTrace = lastTrace

    /** Pure ring-buffer helper (newest last, evicts oldest when size exceeds [maxSize]). */
    fun appendToRingBuffer(
        history: List<LastCaptureTrace>,
        entry: LastCaptureTrace,
        maxSize: Int = MAX_TRACE_HISTORY
    ): List<LastCaptureTrace> {
        val next = ArrayList<LastCaptureTrace>(history.size + 1)
        next.addAll(history)
        next.add(entry)
        val cap = maxSize.coerceAtLeast(1)
        while (next.size > cap) next.removeAt(0)
        return next
    }

    /** Pure one-line compact formatter for ring-buffer history entries. */
    fun formatCompactTraceLine(t: LastCaptureTrace): String {
        val errTag = if (t.lastError.isNotBlank()) " ERR=${t.lastError.take(60)}" else ""
        return "${t.timestamp} | id=${t.lensId.ifBlank { "?" }} | ${t.mode.ifBlank { "?" }} | " +
            "f=${t.framesCaptured}/${t.framesMerged} | ${t.inputRes.ifBlank { "?" }}->${t.jpgRes.ifBlank { "?" }} " +
            "(${formatBytesDual(t.jpgSizeBytes)}) | DNG=${t.dngInfo.ifBlank { "off" }} | ${t.durationMs}ms | " +
            "heap ${t.heapBeforeMb}->${t.heapAfterMb}MB | sys ${t.availMemBeforeMb}->${t.availMemAfterMb}MB$errTag"
    }

    /** Pure formatter for the 8-shot ring buffer history (newest first). */
    fun formatTraceHistory(history: List<LastCaptureTrace>): String = buildString {
        append("=== CAPTURE HISTORY (last ").append(history.size).append('/').append(MAX_TRACE_HISTORY).append(") ===\n")
        if (history.isEmpty()) {
            append("(no history recorded yet)\n")
            return@buildString
        }
        for (entry in history.asReversed()) {
            append("• ").append(formatCompactTraceLine(entry)).append('\n')
        }
    }

    private fun nowStamp(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    private fun usedHeapMb(): Long {
        val rt = Runtime.getRuntime()
        return (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
    }

    private fun availSysMemMb(ctx: Context?): Long {
        if (ctx == null) return 0L
        return try {
            val am = ctx.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return 0L
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            QuadBayerTools.updateSystemMemoryHint(mi.availMem, mi.lowMemory)
            mi.availMem / (1024L * 1024L)
        } catch (_: Throwable) {
            0L
        }
    }

    private fun persistTraceLocked(ctx: Context?, trace: LastCaptureTrace, appendRing: Boolean = false) {
        if (appendRing && !trace.isEmpty()) {
            val updated = appendToRingBuffer(traceHistory, trace, MAX_TRACE_HISTORY)
            traceHistory.clear()
            traceHistory.addAll(updated)
        }
        if (ctx == null) return
        try {
            val text = sanitizeReport(formatLastCaptureTrace(trace)).take(1000)
            val ringText = sanitizeReport(formatTraceHistory(traceHistory)).take(MAX_RING_PERSIST_CHARS)
            persistedTraceText = text
            persistedRingText = ringText
            ctx.applicationContext.getSharedPreferences(TRACE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TRACE_TEXT, text)
                .putString(KEY_TRACE_RING, ringText)
                .apply()
        } catch (_: Throwable) {
        }
    }

    fun loadPersistedRingText(ctx: Context?): String {
        if (persistedRingText.isNotBlank()) return persistedRingText
        if (ctx == null) return ""
        return try {
            val saved = ctx.applicationContext.getSharedPreferences(TRACE_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_TRACE_RING, "")
                .orEmpty()
            persistedRingText = saved
            saved
        } catch (_: Throwable) {
            ""
        }
    }

    fun loadPersistedTraceText(ctx: Context?): String {
        if (persistedTraceText.isNotBlank()) return persistedTraceText
        if (ctx == null) return ""
        return try {
            val saved = ctx.applicationContext.getSharedPreferences(TRACE_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_TRACE_TEXT, "")
                .orEmpty()
            persistedTraceText = saved
            saved
        } catch (_: Throwable) {
            ""
        }
    }

    fun recordBusyBlocked(ctx: Context? = null) {
        synchronized(traceLock) {
            busyBlockedCount++
            lastTrace = lastTrace.copy(
                busyBlocked = true,
                timestamp = lastTrace.timestamp.ifBlank { nowStamp() }
            )
            persistTraceLocked(ctx, lastTrace)
        }
    }

    fun recordCaptureStart(
        ctx: Context?,
        lensId: String,
        attempt: Int,
        mode: String,
        upDeviceIsp: Boolean,
        rawHqActive: Boolean,
        rawSkipReason: String,
        framesCaptured: Int
    ) {
        val heap = usedHeapMb()
        val avail = availSysMemMb(ctx)
        synchronized(traceLock) {
            busyBlockedCount = 0
            lastTrace = LastCaptureTrace(
                timestamp = nowStamp(),
                lensId = lensId,
                attempt = attempt,
                mode = mode,
                upDeviceIsp = upDeviceIsp,
                rawHqActive = rawHqActive,
                inputFormat = if (rawHqActive || mode == "Normal RAW 1×") "RAW_SENSOR" else "JPEG",
                rawSkipReason = rawSkipReason,
                framesCaptured = framesCaptured,
                heapBeforeMb = heap,
                availMemBeforeMb = avail,
                busyBlocked = false
            )
            persistTraceLocked(ctx, lastTrace)
        }
    }

    /**
     * Record a capture failure/timeout/Camera2 error occurring before PhotoProcessor.process().
     * Clears fields from any previous successful shot so stale resolution/size values are never shown.
     */
    fun recordCaptureError(ctx: Context?, message: String) {
        val heap = usedHeapMb()
        val avail = availSysMemMb(ctx)
        synchronized(traceLock) {
            val cur = lastTrace
            lastTrace = cur.copy(
                timestamp = nowStamp(),
                framesMerged = 0,
                inputRes = "",
                jpgRes = "",
                jpgSizeBytes = 0L,
                dngInfo = "off/skipped",
                previewRes = "",
                quadBayerStatus = "",
                durationMs = 0L,
                heapAfterMb = heap,
                availMemAfterMb = avail,
                lastError = message.ifBlank { "Capture error" }
            )
            persistTraceLocked(ctx, lastTrace, appendRing = true)
        }
    }

    fun recordCaptureComplete(
        ctx: Context?,
        inputFormat: String,
        framesCaptured: Int,
        framesMerged: Int,
        inputRes: String,
        jpgRes: String,
        jpgSizeBytes: Long,
        dngInfo: String,
        previewRes: String,
        quadBayerStatus: String,
        durationMs: Long,
        error: Throwable? = null
    ) {
        val heap = usedHeapMb()
        val avail = availSysMemMb(ctx)
        val errStr = if (error != null) {
            val top = error.stackTrace.firstOrNull()?.let { " @ ${it.className}.${it.methodName}:${it.lineNumber}" }.orEmpty()
            "${error.javaClass.simpleName}: ${error.message ?: "no message"}$top"
        } else ""
        synchronized(traceLock) {
            val cur = lastTrace
            lastTrace = cur.copy(
                timestamp = cur.timestamp.ifBlank { nowStamp() },
                inputFormat = inputFormat.ifBlank { cur.inputFormat },
                framesCaptured = if (framesCaptured > 0) framesCaptured else cur.framesCaptured,
                framesMerged = if (framesMerged > 0) framesMerged else cur.framesMerged,
                inputRes = inputRes,
                jpgRes = jpgRes,
                jpgSizeBytes = jpgSizeBytes.coerceAtLeast(0L),
                dngInfo = dngInfo.ifBlank { "off/skipped" },
                previewRes = previewRes,
                quadBayerStatus = quadBayerStatus,
                durationMs = durationMs,
                heapAfterMb = heap,
                availMemAfterMb = avail,
                lastError = errStr
            )
            persistTraceLocked(ctx, lastTrace, appendRing = true)
        }
    }

    private fun formatBytesDual(bytes: Long): String {
        if (bytes <= 0L) return "0.00 MB (0.00 MiB)"
        val mb = bytes.toDouble() / 1_000_000.0
        val mib = bytes.toDouble() / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.2f MB (%.2f MiB)", mb, mib)
    }

    /** Pure formatting function for unit tests (no Android context required). */
    fun formatLastCaptureTrace(trace: LastCaptureTrace): String = buildString {
        append("=== LAST CAPTURE TRACE ===\n")
        if (trace.isEmpty()) {
            append("(no capture recorded in this process yet — take 1-2 shots and refresh)\n")
            return@buildString
        }
        append("Time: ").append(trace.timestamp).append('\n')
        append("Lens: id=").append(trace.lensId.ifBlank { "?" })
            .append(" · attempt=").append(if (trace.attempt >= 0) trace.attempt else "?")
            .append(" · mode=").append(trace.mode.ifBlank { "?" }).append('\n')
        append("Flags: upDeviceIsp=").append(trace.upDeviceIsp)
            .append(" · rawHqActive=").append(trace.rawHqActive)
            .append(" · inputFmt=").append(trace.inputFormat.ifBlank { "?" }).append('\n')
        if (trace.rawSkipReason.isNotBlank()) {
            append("RAW fallback reason: ").append(trace.rawSkipReason).append('\n')
        }
        append("Frames: captured=").append(trace.framesCaptured)
            .append(" · merged=").append(trace.framesMerged)
            .append(" · in=").append(trace.inputRes.ifBlank { "?" }).append('\n')
        append("JPG: ").append(trace.jpgRes.ifBlank { "?" })
            .append(" · ").append(formatBytesDual(trace.jpgSizeBytes)).append('\n')
        append("DNG: ").append(trace.dngInfo.ifBlank { "off/skipped" })
            .append(" · prev=").append(trace.previewRes.ifBlank { "?" }).append('\n')
        if (trace.quadBayerStatus.isNotBlank()) {
            append("QuadBayer: ").append(trace.quadBayerStatus).append('\n')
        }
        append("Duration: ").append(trace.durationMs).append(" ms\n")
        append("Heap: ").append(trace.heapBeforeMb).append(" MB -> ").append(trace.heapAfterMb).append(" MB\n")
        append("Sys availMem: ").append(trace.availMemBeforeMb).append(" MB -> ").append(trace.availMemAfterMb).append(" MB\n")
        append("Busy blocked: ").append(if (trace.busyBlocked) "YES" else "NO").append('\n')
        if (trace.lastError.isNotBlank()) {
            append("Last error: ").append(trace.lastError).append('\n')
        }
    }

    /** Pure secret-redacting formatter for reports (safe to unit-test without Android context). */
    fun sanitizeReport(rawReport: String): String = ExitReasonLogger.redactSecrets(rawReport)

    /** Pure helper predicting whether UP mode (with !upDeviceIsp) will take RAW_SENSOR or fall back to JPEG. */
    fun predictUpBranch(
        hasRawSize: Boolean,
        hasHqSize: Boolean,
        upDeviceIsp: Boolean = false
    ): String = when {
        upDeviceIsp -> "JPEG (upDeviceIsp=true)"
        !hasRawSize -> "JPEG (rawSize == null)"
        hasHqSize -> "JPEG (SILENT FALLBACK: hqSize != null blocks rawHqActive)"
        else -> "RAW_SENSOR (rawHqActive=true)"
    }

    /** Run the full instant diagnostic report. Call on a background thread. */
    fun runReport(ctx: Context): String {
        val app = ctx.applicationContext
        val t0 = SystemClock.elapsedRealtime()
        val sb = StringBuilder(8192)

        // 0. Last capture trace + 8-slot ring buffer history (falls back to persisted across LOW_MEMORY kills)
        if (!lastTrace.isEmpty()) {
            sb.append(formatLastCaptureTrace(lastTrace)).append('\n')
        } else {
            val saved = loadPersistedTraceText(app)
            if (saved.isNotBlank()) {
                sb.append(saved).append(" (persisted from previous process)\n\n")
            } else {
                sb.append(formatLastCaptureTrace(lastTrace)).append('\n')
            }
        }
        val ringSnap = synchronized(traceLock) {
            if (traceHistory.isNotEmpty()) formatTraceHistory(traceHistory) else loadPersistedRingText(app)
        }
        if (ringSnap.isNotBlank()) {
            sb.append(ringSnap).append('\n')
        }

        sb.append("=== HASSLE KAM SELF-TEST ===\n")
        sb.append("Generated: ").append(nowStamp())
            .append(" · App: ").append(BuildConfig.VERSION_NAME)
            .append(" (code ").append(BuildConfig.VERSION_CODE).append(")\n")
        sb.append("OEM Profile: ").append(OemCameraProfile.kind.name).append("\n\n")

        // 1. Device & Memory
        sb.append("--- DEVICE & MEMORY ---\n")
        val mfr = Build.MANUFACTURER.orEmpty()
        val brand = Build.BRAND.orEmpty()
        val model = Build.MODEL.orEmpty()
        val isVivo = "vivo" in "$mfr $brand".lowercase(Locale.ROOT)
        val market = try { DeviceMarketName.resolve(app) } catch (t: Throwable) { "ERR(${t.message})" }
        val cacheState = try { DeviceMarketName.cacheStatus(app) } catch (t: Throwable) { "ERR(${t.message})" }
        sb.append("MANUFACTURER: ").append(mfr).append('\n')
        sb.append("BRAND: ").append(brand).append('\n')
        sb.append("MODEL: ").append(model).append('\n')
        sb.append("DEVICE: ").append(Build.DEVICE).append('\n')
        sb.append("DISPLAY: ").append(Build.DISPLAY).append('\n')
        sb.append("ANDROID: ").append(Build.VERSION.RELEASE)
            .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
        sb.append("INCREMENTAL: ").append(Build.VERSION.INCREMENTAL).append('\n')
        sb.append("MarketName: ").append(market).append(" [").append(cacheState).append("]\n")

        val rt = Runtime.getRuntime()
        val maxMb = rt.maxMemory() / (1024L * 1024L)
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
        val freeMb = maxMb - usedMb
        sb.append("Java Heap: used=").append(usedMb).append(" MB / max=").append(maxMb)
            .append(" MB / free=").append(freeMb).append(" MB\n")

        try {
            val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val mi = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                QuadBayerTools.updateSystemMemoryHint(mi.availMem, mi.lowMemory)
                sb.append("System RAM: total=").append(mi.totalMem / (1024L * 1024L))
                    .append(" MB · avail=").append(mi.availMem / (1024L * 1024L))
                    .append(" MB · threshold=").append(mi.threshold / (1024L * 1024L))
                    .append(" MB · lowMemory=").append(mi.lowMemory).append('\n')
            }
        } catch (t: Throwable) {
            sb.append("System RAM: ERR ").append(t.javaClass.simpleName).append('\n')
        }
        sb.append('\n')

        // 2. Gallery Check
        sb.append("--- GALLERY CHECK ---\n")
        val pm = app.packageManager
        try {
            val galIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY)
            val resolvedGal = pm.resolveActivity(galIntent, 0)
            val galList = pm.queryIntentActivities(galIntent, 0)
                .mapNotNull { it.activityInfo?.packageName }.distinct()
            sb.append("CATEGORY_APP_GALLERY resolveActivity: ")
                .append(resolvedGal?.activityInfo?.packageName ?: "null").append('\n')
            sb.append("CATEGORY_APP_GALLERY list (${galList.size}): ")
                .append(galList.ifEmpty { listOf("none") }.joinToString()).append('\n')
        } catch (t: Throwable) {
            sb.append("CATEGORY_APP_GALLERY ERR: ").append(t.message).append('\n')
        }
        try {
            val viewIntent = Intent(Intent.ACTION_VIEW).setType("image/*")
            val resolvedView = pm.resolveActivity(viewIntent, 0)
            val viewList = pm.queryIntentActivities(viewIntent, 0)
                .mapNotNull { it.activityInfo?.packageName }.distinct()
            sb.append("ACTION_VIEW image/* resolveActivity: ")
                .append(resolvedView?.activityInfo?.packageName ?: "null").append('\n')
            sb.append("ACTION_VIEW image/* list (${viewList.size}): ")
                .append(viewList.ifEmpty { listOf("none") }.joinToString()).append('\n')
        } catch (t: Throwable) {
            sb.append("ACTION_VIEW image/* ERR: ").append(t.message).append('\n')
        }
        val vivoGalVisible = try {
            val pi = pm.getPackageInfo("com.vivo.gallery", 0)
            "VISIBLE (v${pi.versionName ?: "?"})"
        } catch (_: PackageManager.NameNotFoundException) {
            "NOT_VISIBLE (NameNotFoundException)"
        } catch (t: Throwable) {
            "ERR(${t.javaClass.simpleName})"
        }
        sb.append("com.vivo.gallery: ").append(vivoGalVisible).append('\n')
        sb.append("Note: ACTION_VIEW image/* may resolve to com.android.filemanager on OriginOS; gallery button uses CATEGORY_APP_GALLERY -> com.vivo.gallery.\n\n")

        // 3. Luna.FR Safety Check
        sb.append("--- LUNA.FR SAFETY ---\n")
        val isMi = try { LunaCameraAccessibilityService.isXiaomiDevice() } catch (_: Throwable) { false }
        val accEnabled = try {
            val enabled = Settings.Secure.getString(
                app.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            enabled.contains(app.packageName) && enabled.contains("LunaCameraAccessibilityService")
        } catch (_: Throwable) {
            false
        }
        val canOverlay = try { Settings.canDrawOverlays(app) } catch (_: Throwable) { false }
        sb.append("isXiaomiDevice(): ").append(isMi).append('\n')
        sb.append("AccessibilityService enabled: ").append(accEnabled).append('\n')
        sb.append("SYSTEM_ALERT_WINDOW (canDrawOverlays): ").append(canOverlay).append('\n')
        if (isVivo) {
            val tag = if (!isMi) "PASS" else "FAIL"
            sb.append("[$tag] Vivo/OriginOS guard: ")
                .append(if (!isMi) "Xiaomi overlay blocked; will NOT hijack com.android.camera."
                else "WARNING: isXiaomiDevice()=true on Vivo!")
                .append('\n')
        } else {
            sb.append("[INFO] Non-Vivo device; Xiaomi overlay active=").append(isMi).append('\n')
        }
        sb.append('\n')

        // 4. CrashLoopGuard & Calibrations
        sb.append("--- CRASHLOOP & CALIBRATIONS ---\n")
        try {
            val sp = app.getSharedPreferences("xpan_crash_loop_guard", Context.MODE_PRIVATE)
            val pending = sp.getBoolean("pending", false)
            val count = sp.getInt("count", 0)
            sb.append("CrashLoopGuard: pending=").append(pending)
                .append(" · count=").append(count)
                .append(" · crashLoopDetected=").append(HassleKamApp.crashLoopDetected).append('\n')
        } catch (t: Throwable) {
            sb.append("CrashLoopGuard: ERR ").append(t.message).append('\n')
        }
        sb.append("LensCalibration: activeLens=").append(LensCalibration.getActiveLens())
            .append(" · disabledForSession=").append(LensCalibration.isDisabledForSession()).append('\n')
        val failedIds = CameraRouting.failedLensIds()
        sb.append("CameraRouting.failedLensIds: ")
            .append(if (failedIds.isEmpty()) "none" else failedIds.joinToString()).append('\n')
        val qbMode = try { QuadBayerTools.getMode(app) } catch (_: Throwable) { QuadBayerTools.MODE_AUTO }
        val qbSafeMb = try { QuadBayerTools.safeMaxBytes(app) / (1024L * 1024L) } catch (_: Throwable) { -1L }
        sb.append("QuadBayerTools: mode=").append(QuadBayerTools.modeLabel(qbMode))
            .append(" (").append(qbMode).append(") · safeMaxBytes=").append(qbSafeMb)
            .append(" MB · lastSkipReason='").append(QuadBayerTools.lastSkipReason).append("'\n\n")

        // 5. Cameras & RAW summary
        sb.append("--- CAMERAS & RAW SUMMARY ---\n")
        try {
            val repo = LensRepository(app)
            repo.scan()
            sb.append("Listed IDs: ").append(repo.listedIds.joinToString()).append('\n')
            sb.append("Logical IDs: ").append(if (repo.logicalIds.isEmpty()) "none" else repo.logicalIds.joinToString()).append('\n')
            if (repo.skipped.isNotEmpty()) {
                sb.append("Skipped: ").append(repo.skipped.joinToString("; ")).append('\n')
            }
            val curUpDev = try { Prefs(app).upDeviceIsp } catch (_: Throwable) { false }
            sb.append("Current pref upDeviceIsp=").append(curUpDev).append('\n')
            for (l in repo.lenses.sortedBy { it.eq35 }) {
                val cc = repo.chars[l.id]
                val hwLv = when (cc?.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
                    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
                    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
                    else -> "?"
                }
                val isLogical = cc?.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                    ?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA) == true
                val sMap = cc?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val r16 = sMap?.getOutputSizes(ImageFormat.RAW_SENSOR)?.isNotEmpty() == true
                val r10 = sMap?.getOutputSizes(ImageFormat.RAW10)?.isNotEmpty() == true
                val r12 = sMap?.getOutputSizes(ImageFormat.RAW12)?.isNotEmpty() == true
                val hz = try { repo.hqSize(l) } catch (_: Throwable) { null }
                val aovStr = if (l.sensorW > 0f && l.focalMm > 0f) {
                    val diag = hypot(l.sensorW.toDouble(), l.sensorH.toDouble())
                    String.format(Locale.US, "%.1f°", Math.toDegrees(2.0 * atan(diag / (2.0 * l.focalMm))))
                } else "?"
                val arrSz = cc?.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
                val pitchStr = if (arrSz != null && arrSz.width > 0 && l.sensorW > 0f) {
                    String.format(Locale.US, "%.2fµm", (l.sensorW / arrSz.width) * 1000f)
                } else "?"
                val upBranch = predictUpBranch(l.rawSize != null, hz != null, upDeviceIsp = false)
                val estAttempt = when {
                    l.standalone -> 0
                    l.parentId != null -> 1
                    else -> 2
                }
                sb.append("• id=").append(l.id)
                    .append(" standalone=").append(l.standalone)
                    .append(" phys=").append(l.parentId ?: "none")
                    .append(" attempt=").append(estAttempt)
                    .append(" logical=").append(isLogical)
                    .append(" hidden=").append(l.hidden)
                    .append('\n')
                sb.append("  eq35=").append(l.eq35.roundToInt()).append("mm")
                    .append(" f/").append(String.format(Locale.US, "%.1f", l.aperture))
                    .append(" OIS=").append(l.hasOis)
                    .append(" hw=").append(hwLv)
                    .append(" AoV=").append(aovStr)
                    .append(" pitch=").append(pitchStr).append('\n')
                sb.append("  RAW16=").append(r16)
                    .append(" RAW10=").append(r10)
                    .append(" RAW12=").append(r12)
                    .append(" rawSize=").append(l.rawSize?.let { "${it.width}x${it.height}" } ?: "null")
                    .append(" hqSize=").append(hz?.let { "${it.width}x${it.height}" } ?: "null").append('\n')
                sb.append("  UP(!upDeviceIsp) -> ").append(upBranch).append('\n')
            }
        } catch (t: Throwable) {
            sb.append("Lens scan ERR: ").append(t.javaClass.simpleName).append(": ").append(t.message).append('\n')
        }
        sb.append('\n')

        // 6. QuadBayerTools mini self-test (tiny 32x32 synthetic buffer)
        sb.append("--- QUADBAYER MINI SELF-TEST ---\n")
        try {
            val qt0 = SystemClock.elapsedRealtimeNanos()
            val w = 32
            val h = 32
            val stride = w * 2
            val bayerBuf = ByteBuffer.allocateDirect(stride * h).order(ByteOrder.LITTLE_ENDIAN)
            val bSb = bayerBuf.asShortBuffer()
            val quadBuf = ByteBuffer.allocateDirect(stride * h).order(ByteOrder.LITTLE_ENDIAN)
            val qSb = quadBuf.asShortBuffer()
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val bv = when ((y and 1) * 2 + (x and 1)) {
                        0 -> 1000; 3 -> 100; else -> 400
                    }
                    val qv = when (((y / 2) and 1) * 2 + ((x / 2) and 1)) {
                        0 -> 1000; 3 -> 100; else -> 400
                    }
                    bSb.put(y * w + x, bv.toShort())
                    qSb.put(y * w + x, qv.toShort())
                }
            }
            val detB = QuadBayerTools.detectIsolated(bayerBuf, w, h, ImageFormat.RAW_SENSOR, stride)
            val detQ = QuadBayerTools.detectIsolated(quadBuf, w, h, ImageFormat.RAW_SENSOR, stride)
            val qMs = (SystemClock.elapsedRealtimeNanos() - qt0) / 1_000_000.0
            val okB = detB == QuadBayerTools.RESULT_BAYER
            val okQ = detQ == QuadBayerTools.RESULT_QUAD
            sb.append("[").append(if (okB && okQ) "PASS" else "FAIL").append("] ")
                .append("2x2 Bayer=").append(if (okB) "OK" else "FAIL($detB)")
                .append(" · 4x4 Quad=").append(if (okQ) "OK" else "FAIL($detQ)")
                .append(" · ").append(String.format(Locale.US, "%.2f ms", qMs)).append('\n')
        } catch (t: Throwable) {
            sb.append("[FAIL] ").append(t.javaClass.simpleName).append(": ").append(t.message).append('\n')
        }
        sb.append('\n')

        // 7. Logs & Crashes
        sb.append("--- LOGS & EXIT REASONS ---\n")
        if (Build.VERSION.SDK_INT >= 30) {
            val exits = ExitReasonLogger.captureLastExitReason(app)
            sb.append("ApplicationExitInfo (API 30+):\n")
            sb.append(if (exits.isNullOrBlank()) "(none)\n" else exits).append('\n')
        } else {
            sb.append("ApplicationExitInfo: unavailable (SDK < 30)\n\n")
        }

        sb.append("Logcat tail (own UID ").append(Process.myUid())
            .append(" — NOTE: Camera HAL/vendor logs are unavailable without root):\n")
        try {
            val proc = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "250", "-v", "time"))
            val rx = Regex("""(com\.xpanmode\.app|AndroidRuntime|OutOfMemoryError|QuadBayer|CrashLoop)""", RegexOption.IGNORE_CASE)
            val lines = proc.inputStream.bufferedReader().readLines().filter { rx.containsMatchIn(it) }.takeLast(40)
            proc.waitFor()
            if (lines.isEmpty()) sb.append("(no matching lines)\n")
            else lines.forEach { sb.append(it).append('\n') }
        } catch (t: Throwable) {
            sb.append("(unavailable: ").append(t.message).append(")\n")
        }
        sb.append('\n')

        appendLogTail(sb, File(app.filesDir, "xpan_diagnostics.log"), "xpan_diagnostics.log", 30)
        appendLogTail(sb, File(app.filesDir, "xpan_diagnostics_luna_fr.log"), "xpan_diagnostics_luna_fr.log", 30)

        val elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
        sb.append("--- DONE in ").append(elapsedMs).append(" ms ---\n")

        return sanitizeReport(sb.toString())
    }

    private fun appendLogTail(sb: StringBuilder, file: File, label: String, maxLines: Int) {
        sb.append("=== ").append(label).append(" (tail) ===\n")
        try {
            if (!file.exists()) {
                sb.append("(file not present)\n\n")
                return
            }
            val lines = file.readLines(Charsets.UTF_8).takeLast(maxLines)
            if (lines.isEmpty()) sb.append("(empty)\n")
            else lines.forEach { sb.append(it).append('\n') }
            sb.append('\n')
        } catch (t: Throwable) {
            sb.append("(read error: ").append(t.message).append(")\n\n")
        }
    }

    /**
     * Trigger the same gallery-open Intent strategy as MainActivity thumbnail tap
     * and return a short status string describing what actually launched or failed.
     */
    fun testOpenGallery(ctx: Context): String {
        val blockedPkgs = setOf(
            "com.tencent.mm", "com.tencent.mobileqq", "com.tencent.tim",
            "com.zing.zalo", "org.telegram.messenger", "org.telegram.messenger.web",
            "com.whatsapp", "com.whatsapp.w4b", "com.facebook.orca",
            "com.facebook.katana", "com.instagram.android", "jp.naver.line.android",
            "com.viber.voip", "com.ss.android.ugc.aweme", "com.zhiliaoapp.musically",
            "com.xingin.xhs", "com.sina.weibo", ctx.packageName
        )
        val preferredGalleries = listOf(
            "com.miui.gallery", "com.coloros.gallery3d", "com.oplus.gallery3d",
            "com.oneplus.gallery", "com.sec.android.gallery3d", "com.vivo.gallery",
            "com.huawei.photos", "com.hihonor.photos", "com.android.gallery3d",
            "com.google.android.apps.photos", "com.google.android.apps.photosgo",
            "com.sonyericsson.album", "com.asus.gallery"
        )
        val pm = ctx.packageManager
        val appGalleryPkgs = LinkedHashSet<String>()
        try {
            val galQuery = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY)
            pm.queryIntentActivities(galQuery, 0).forEach { ri ->
                val pkg = ri.activityInfo?.packageName
                if (!pkg.isNullOrEmpty() && pkg !in blockedPkgs) appGalleryPkgs.add(pkg)
            }
        } catch (_: Throwable) {}

        val targetGal = preferredGalleries.firstOrNull { it in appGalleryPkgs } ?: appGalleryPkgs.firstOrNull()
        return try {
            if (targetGal != null) {
                val launch = pm.getLaunchIntentForPackage(targetGal)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(launch)
                    "OK: launched $targetGal"
                } else {
                    "WARN: getLaunchIntentForPackage($targetGal) returned null"
                }
            } else {
                val selector = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(selector)
                "OK: launched CATEGORY_APP_GALLERY selector"
            }
        } catch (t: Throwable) {
            "ERR: ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    /** Build a shareable plain-text Intent with secrets already redacted. */
    fun buildShareIntent(reportText: String): Intent {
        val safeText = sanitizeReport(reportText).take(48_000)
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Hassle Kam Self-Test (${Build.MODEL})")
            putExtra(Intent.EXTRA_TEXT, safeText)
        }
    }
}
