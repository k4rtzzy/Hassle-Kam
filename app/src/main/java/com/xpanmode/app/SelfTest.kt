package com.xpanmode.app

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.os.Build
import android.os.SystemClock
import android.util.Rational
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Standalone on-device Self-Test suite for verifying Hassle Kam builds directly on
 * target hardware (e.g. vivo X200 Ultra V2454A / V2454DA, OriginOS 7 / Android 17)
 * without a PC or adb connection.
 *
 * All checks are non-destructive: user preferences, calibrations, and active camera
 * sessions are never modified.
 */
object SelfTest {
    enum class Status(val tag: String) {
        PASS("PASS"),
        WARN("WARN"),
        FAIL("FAIL"),
        SKIP("SKIP")
    }

    data class Check(
        val group: String,
        val name: String,
        val status: Status,
        val detail: String
    )

    data class Report(
        val checks: List<Check>,
        val elapsedMs: Long,
        val timestamp: String,
        val deviceSummary: String,
        val rawLensReport: String
    ) {
        val passCount: Int get() = checks.count { it.status == Status.PASS }
        val warnCount: Int get() = checks.count { it.status == Status.WARN }
        val failCount: Int get() = checks.count { it.status == Status.FAIL }
        val skipCount: Int get() = checks.count { it.status == Status.SKIP }

        val overallStatus: Status
            get() = when {
                failCount > 0 -> Status.FAIL
                warnCount > 0 -> Status.WARN
                else -> Status.PASS
            }

        fun formatSummary(): String =
            "PASS: $passCount · WARN: $warnCount · FAIL: $failCount · SKIP: $skipCount (${elapsedMs}ms)"

        fun formatText(): String = buildString {
            append("=== Hassle Kam Self-Test Report ===\n")
            append("Time: $timestamp\n")
            append("App: ${WhatsNew.VERSION}\n")
            append("Device: $deviceSummary\n")
            append("Result: ${overallStatus.tag} — ${formatSummary()}\n\n")
            var lastGroup = ""
            for (c in checks) {
                if (c.group != lastGroup) {
                    lastGroup = c.group
                    append("--- $lastGroup ---\n")
                }
                append("[${c.status.tag}] ${c.name}: ${c.detail}\n")
            }
            if (rawLensReport.isNotBlank()) {
                append("\n=== Lens Report Snapshot ===\n")
                append(rawLensReport.trim()).append('\n')
            }
        }
    }

    /** Build a shareable plain-text Intent with secrets redacted. */
    fun buildShareIntent(report: Report): Intent {
        val safeText = ExitReasonLogger.redactSecrets(report.formatText()).take(48_000)
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Hassle Kam Self-Test [${report.overallStatus.tag}] (${Build.MODEL})")
            putExtra(Intent.EXTRA_TEXT, safeText)
        }
    }

    /** Run the full diagnostic suite. Safe to call on a background thread. */
    fun run(ctx: Context, lensReportText: String? = null): Report {
        val app = ctx.applicationContext
        val t0 = SystemClock.elapsedRealtime()
        val checks = ArrayList<Check>(24)

        fun add(group: String, name: String, block: () -> Pair<Status, String>) {
            try {
                val (st, detail) = block()
                checks.add(Check(group, name, st, detail))
            } catch (t: Throwable) {
                checks.add(
                    Check(
                        group,
                        name,
                        Status.FAIL,
                        "${t.javaClass.simpleName}: ${t.message ?: "unexpected error"}"
                    )
                )
            }
        }

        val mfr = Build.MANUFACTURER.orEmpty()
        val brand = Build.BRAND.orEmpty()
        val model = Build.MODEL.orEmpty()
        val isVivo = "vivo" in "$mfr $brand".lowercase(Locale.ROOT)
        val marketName = DeviceMarketName.resolve(app)
        val deviceSummary = "$marketName ($mfr $model / ${Build.DEVICE}, Android ${Build.VERSION.RELEASE} API ${Build.VERSION.SDK_INT})"

        // --- 1. Device & Platform ---
        add("Device & OS", "Build & Android API") {
            val api = Build.VERSION.SDK_INT
            val st = if (api >= 29) Status.PASS else Status.FAIL
            st to "$mfr $model · device=${Build.DEVICE} · Android ${Build.VERSION.RELEASE} (SDK $api)"
        }

        add("Device & OS", "Market name database") {
            val raw = app.assets.open("device_market_names.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(raw)
            val vivoBucket = root.optJSONObject("VIVO")
            val hasV2454A = vivoBucket?.optString("V2454A")?.isNotBlank() == true
            val hasV2454DA = vivoBucket?.optString("V2454DA")?.isNotBlank() == true
            val resolvedMatch = model.isNotBlank() && marketName != "$mfr $model"
            val detail = "resolved='$marketName' · V2454A=$hasV2454A · V2454DA=$hasV2454DA"
            when {
                hasV2454A && hasV2454DA && (resolvedMatch || !isVivo) -> Status.PASS to detail
                hasV2454A && hasV2454DA -> Status.WARN to "$detail (using fallback until cache warms)"
                else -> Status.WARN to "$detail (missing X200 Ultra model key)"
            }
        }

        add("Device & OS", "OemCameraProfile") {
            val k = OemCameraProfile.kind
            val st = if (isVivo && k != OemCameraProfile.Kind.DEFAULT) Status.FAIL else Status.PASS
            st to "kind=${k.name} · probeHiddenIds=${OemCameraProfile.probeHiddenIds} · physicalStream=${OemCameraProfile.allowPhysicalStream} · normalRaw1x=${OemCameraProfile.allowNormalRaw1x}"
        }

        add("Device & OS", "Luna Xiaomi guard") {
            val isMi = LunaCameraAccessibilityService.isXiaomiDevice()
            if (isVivo && isMi) {
                Status.FAIL to "isXiaomiDevice()=true on Vivo (would hijack com.android.camera!)"
            } else {
                Status.PASS to "isXiaomiDevice()=$isMi (Vivo stock camera safe=${!isMi || !isVivo})"
            }
        }

        add("Device & OS", "Required assets") {
            val hasJson = try {
                app.assets.open("device_market_names.json").use { it.available() > 0 || it.read() >= 0 }
            } catch (_: Throwable) { false }
            val hasFont = try {
                app.assets.open("fonts/xpan_mech.ttf").use { it.available() > 0 || it.read() >= 0 }
            } catch (_: Throwable) { false }
            val ok = hasJson && hasFont
            (if (ok) Status.PASS else Status.FAIL) to "device_market_names.json=$hasJson · xpan_mech.ttf=$hasFont"
        }

        if (isVivo) {
            add("Device & OS", "Vivo Gallery package") {
                val installed = try {
                    app.packageManager.getPackageInfo("com.vivo.gallery", 0)
                    true
                } catch (_: PackageManager.NameNotFoundException) {
                    false
                } catch (_: Throwable) {
                    false
                }
                if (installed) Status.PASS to "com.vivo.gallery installed"
                else Status.WARN to "com.vivo.gallery not visible (package visibility / system variant)"
            }
        }

        // --- 2. Camera2 & Lenses ---
        val hasCamPerm = app.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        add("Camera2", "CAMERA permission") {
            if (hasCamPerm) Status.PASS to "GRANTED"
            else Status.FAIL to "DENIED — grant Camera permission in Android Settings"
        }

        add("Camera2", "CameraManager & rear lenses") {
            val cm = app.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val ids = cm.cameraIdList
            var rearCount = 0
            var rawCount = 0
            var logicalCount = 0
            var fullPlusCount = 0
            val physIds = LinkedHashSet<String>()
            val details = ArrayList<String>()
            for (id in ids) {
                val cc = try { cm.getCameraCharacteristics(id) } catch (_: Throwable) { continue }
                val facing = cc.get(CameraCharacteristics.LENS_FACING)
                if (facing != CameraCharacteristics.LENS_FACING_BACK) continue
                rearCount++
                val caps = cc.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
                val hasRaw = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW)
                val isLogical = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
                if (hasRaw) rawCount++
                if (isLogical) logicalCount++
                val hwLevel = cc.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL) ?: -1
                if (hwLevel == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL ||
                    hwLevel == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3
                ) {
                    fullPlusCount++
                }
                val focal = cc.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                val zoomRange = if (Build.VERSION.SDK_INT >= 30) {
                    cc.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
                } else null
                val pIds = try { cc.physicalCameraIds } catch (_: Throwable) { emptySet() }
                physIds.addAll(pIds)
                details.add(
                    "id=$id(${if (isLogical) "L" else "P"},${if (hasRaw) "RAW" else "noRAW"}," +
                        "f=${focal?.let { String.format(Locale.US, "%.1f", it) } ?: "?"}mm" +
                        "${if (zoomRange != null) ",z=${zoomRange.lower}-${zoomRange.upper}" else ""}" +
                        "${if (pIds.isNotEmpty()) ",phys=${pIds.joinToString("/")}" else ""})"
                )
            }
            val summary = "listed=${ids.size} · rear=$rearCount · logical=$logicalCount · phys=${physIds.size} · RAW=$rawCount · FULL/LVL3=$fullPlusCount | ${details.joinToString("; ")}"
            when {
                rearCount == 0 -> Status.FAIL to "No rear cameras found ($summary)"
                rawCount == 0 -> Status.WARN to "No RAW-capable rear camera ($summary)"
                else -> Status.PASS to summary
            }
        }

        add("Camera2", "LensRepository scan") {
            val repo = LensRepository(app)
            repo.scan()
            val count = repo.lenses.size
            val hidden = repo.lenses.count { it.hidden }
            val withRaw = repo.lenses.count { it.rawSize != null }
            val eqList = repo.lenses.map { "${it.id}:${it.eq35.toInt()}mm" }.joinToString(", ")
            val detail = "lenses=$count (hidden=$hidden, withRaw=$withRaw, skipped=${repo.skipped.size}) [$eqList]"
            when {
                count == 0 -> Status.FAIL to detail
                count == 1 -> Status.WARN to "$detail (only 1 lens detected)"
                else -> Status.PASS to detail
            }
        }

        add("Camera2", "CameraRouting blacklist") {
            val failed = CameraRouting.failedLensIds()
            if (failed.isEmpty()) Status.PASS to "No blacklisted physical IDs"
            else Status.WARN to "Blacklisted IDs: ${failed.joinToString()} (clear in DEVICE settings if needed)"
        }

        // --- 3. AGC-Ported Modules ---
        add("AGC Modules", "CrashLoopGuard logic") {
            val c1 = CrashLoopGuard.nextFailedCount(false, 0)
            val c2 = CrashLoopGuard.nextFailedCount(true, 1)
            val ok = c1 == 0 && c2 == CrashLoopGuard.LOOP_THRESHOLD
            (if (ok) Status.PASS else Status.FAIL) to "nextFailedCount(false,0)=$c1 · (true,1)=$c2 · threshold=${CrashLoopGuard.LOOP_THRESHOLD}"
        }

        add("AGC Modules", "ConfigShare validation & export") {
            var rejectsBad = false
            var rejectsFmt = false
            var rejectsVer = false
            try { ConfigShare.validateEnvelope("{broken") } catch (_: Throwable) { rejectsBad = true }
            try { ConfigShare.validateEnvelope("""{"format":"other","version":1}""") } catch (_: IllegalArgumentException) { rejectsFmt = true }
            try { ConfigShare.validateEnvelope("""{"format":"hassle_kam_config","version":99}""") } catch (_: IllegalArgumentException) { rejectsVer = true }
            val noSecret = !ConfigShare.ALLOWED_PREF_KEYS.contains("gemini_api_key")
            val rejectsNaN = ConfigShare.validatePrefEntry("filterStrength", JSONObject("""{"t":"f","v":"NaN"}""")) == null
            val roundTrip = ConfigShare.exportToJson(app).toString()
            ConfigShare.validateEnvelope(roundTrip)
            val ok = rejectsBad && rejectsFmt && rejectsVer && noSecret && rejectsNaN
            (if (ok) Status.PASS else Status.FAIL) to "roundTrip=${roundTrip.length}B · rejectsBad=$rejectsBad · noSecret=$noSecret · rejectsNaN=$rejectsNaN"
        }

        add("AGC Modules", "LensCalibration math & validation") {
            val singular = floatArrayOf(1f, 2f, 3f, 2f, 4f, 6f, 3f, 6f, 9f)
            val rejectsSing = !LensCalibration.isValidCcm(singular)
            val normSing = LensCalibration.normalizeCcm(singular)
            val fallbackId = abs(normSing[0] - 1f) < 1e-4f && abs(normSing[4] - 1f) < 1e-4f && abs(normSing[8] - 1f) < 1e-4f

            val valid = floatArrayOf(1.6f, -0.4f, 0.2f, -0.1f, 1.3f, 0.1f, 0.05f, -0.5f, 1.75f)
            val norm = LensCalibration.normalizeCcm(valid)
            val rowOk = abs(norm[0] + norm[1] + norm[2] - 1f) < 1e-3f &&
                abs(norm[3] + norm[4] + norm[5] - 1f) < 1e-3f &&
                abs(norm[6] + norm[7] + norm[8] - 1f) < 1e-3f

            var strictRejects = false
            try {
                LensCalibration.fromJsonStrict("selftest", """{"color":{"enabled":true,"ccm":[1,1,1,1,1,1,1,1,1]}}""")
            } catch (_: IllegalArgumentException) {
                strictRejects = true
            }

            val pairs = LensCalibration.parseGawbText("# test\n1.20 0.80\n1.40 1.00\n999 -5")
            val avg = LensCalibration.averageGawbRatios(pairs)
            val gawbOk = pairs.size == 2 && avg != null && abs(avg.first - 1.3f) < 1e-2f && abs(avg.second - 0.9f) < 1e-2f
            val ok = rejectsSing && fallbackId && rowOk && strictRejects && gawbOk
            (if (ok) Status.PASS else Status.FAIL) to "activeLens=${LensCalibration.getActiveLens()} · ccmRowOk=$rowOk · strictRejects=$strictRejects · gawbOk=$gawbOk"
        }

        add("AGC Modules", "QuadBayerTools detect & remosaic") {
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
            QuadBayerTools.resetCache()
            val detB = QuadBayerTools.detect(bayerBuf, w, h, ImageFormat.RAW_SENSOR, stride)
            QuadBayerTools.resetCache()
            val detQ = QuadBayerTools.detect(quadBuf, w, h, ImageFormat.RAW_SENSOR, stride)
            val rem = QuadBayerTools.remosaic(quadBuf, w, h, ImageFormat.RAW_SENSOR, stride)
            val remOk = rem !== quadBuf && rem.remaining() > 0 && QuadBayerTools.lastSkipReason.isBlank()
            QuadBayerTools.resetCache()
            QuadBayerTools.releaseBuffer()

            val curMode = QuadBayerTools.getMode(app)
            val modeLbl = QuadBayerTools.modeLabel(curMode)
            val detail = "mode=$modeLbl · detectBayer=${detB == QuadBayerTools.RESULT_BAYER} · detectQuad=${detQ == QuadBayerTools.RESULT_QUAD} · remosaicOk=$remOk"
            when {
                detB != QuadBayerTools.RESULT_BAYER || detQ != QuadBayerTools.RESULT_QUAD || !remOk -> Status.FAIL to detail
                curMode == QuadBayerTools.MODE_FORCE -> Status.WARN to "$detail (Force mode ruins binned 12.5MP RAW!)"
                else -> Status.PASS to detail
            }
        }

        add("AGC Modules", "MetadataFallback neutral cache") {
            val testId = "__selftest_lens__"
            val neutral = arrayOf(Rational(1, 2), Rational(1, 1), Rational(2, 3))
            val stored = MetadataFallback.recordNeutral(testId, neutral)
            val recalled = MetadataFallback.recordNeutral(testId, null)
            val ok = abs(stored[0] - 0.5f) < 1e-3f && abs(recalled[2] - 2f / 3f) < 1e-3f
            (if (ok) Status.PASS else Status.FAIL) to "cached=${stored.joinToString(",") { String.format(Locale.US, "%.2f", it) }}"
        }

        add("AGC Modules", "ExitReasonLogger redaction") {
            val s1 = ExitReasonLogger.redactSecrets("https://x?key=AIzaSyDummySecretKey1234567890")
            val s2 = ExitReasonLogger.redactSecrets("""{"api_key":"secret_abc","ok":true}""")
            val ok = !s1.contains("AIzaSyDummySecretKey") && !s2.contains("secret_abc")
            (if (ok) Status.PASS else Status.FAIL) to "redactsAIza=${!s1.contains("AIzaSyDummySecretKey")} · redactsJson=${!s2.contains("secret_abc")}"
        }

        add("AGC Modules", "ExifSanitizer inputs") {
            val ok = mfr.isNotBlank() && model.isNotBlank()
            (if (ok) Status.PASS else Status.WARN) to "Make='$mfr' · Model='$model' · Software='Hassle Kam ${WhatsNew.VERSION}'"
        }

        // --- 4. Stability, Memory & Storage ---
        add("Health", "Historical exit reasons") {
            val text = ExitReasonLogger.captureLastExitReason(app)
            if (text.isNullOrBlank()) {
                Status.PASS to "No abnormal process exits recorded"
            } else {
                val lines = text.trim().lines()
                val latest = lines.firstOrNull().orEmpty()
                val hasCrash = lines.any {
                    "CRASH" in it || "ANR" in it || "SIGNALED" in it || "LOW_MEMORY" in it
                }
                if (hasCrash) Status.WARN to "Recent issues found (${lines.size}): $latest"
                else Status.PASS to "Latest (${lines.size}): $latest"
            }
        }

        add("Health", "JVM heap & system RAM") {
            val rt = Runtime.getRuntime()
            val maxMb = rt.maxMemory() / (1024 * 1024)
            val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
            val freeMb = maxMb - usedMb
            val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            val sysAvailMb = mi.availMem / (1024 * 1024)
            val sysTotalMb = mi.totalMem / (1024 * 1024)
            val detail = "heap=${usedMb}/${maxMb}MB (free=${freeMb}MB) · sys=${sysAvailMb}/${sysTotalMb}MB · lowMem=${mi.lowMemory}"
            when {
                mi.lowMemory || freeMb < 48 -> Status.WARN to detail
                else -> Status.PASS to detail
            }
        }

        add("Health", "Internal storage") {
            val usableMb = app.filesDir.usableSpace / (1024 * 1024)
            val logFile = app.filesDir.listFiles()?.firstOrNull { it.name.startsWith("xpan_diagnostics") && it.name.endsWith(".log") }
            val logKb = (logFile?.length() ?: 0L) / 1024L
            val detail = "free=${usableMb}MB · diagLog=${logKb}KB"
            when {
                usableMb < 200 -> Status.WARN to "$detail (low storage)"
                else -> Status.PASS to detail
            }
        }

        val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        return Report(
            checks = checks,
            elapsedMs = elapsed,
            timestamp = ts,
            deviceSummary = deviceSummary,
            rawLensReport = lensReportText.orEmpty()
        )
    }
}
