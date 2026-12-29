package com.xpanmode.app

import android.graphics.ImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class HassleKamUnitTests {

    @Test(expected = org.json.JSONException::class)
    fun configShare_rejectsCorruptJson() {
        ConfigShare.validateEnvelope("{not valid json")
    }

    @Test(expected = IllegalArgumentException::class)
    fun configShare_rejectsWrongFormat() {
        ConfigShare.validateEnvelope("""{"format":"other","version":1}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun configShare_rejectsWrongVersion() {
        ConfigShare.validateEnvelope("""{"format":"hassle_kam_config","version":99}""")
    }

    @Test
    fun configShare_allowlistExcludesSecrets() {
        assertFalse(ConfigShare.ALLOWED_PREF_KEYS.contains("gemini_api_key"))
        assertFalse(ConfigShare.ALLOWED_PREF_KEYS.contains("entry"))
        assertTrue(ConfigShare.ALLOWED_PREF_KEYS.contains("filter"))
        assertTrue(ConfigShare.ALLOWED_PREF_KEYS.contains("quad_bayer_mode"))
    }

    @Test
    fun lensCalibration_normalizeCcm_rejectsSingularAndNaN() {
        val singular = floatArrayOf(
            1f, 2f, 3f,
            2f, 4f, 6f,
            3f, 6f, 9f
        )
        assertFalse(LensCalibration.isValidCcm(singular))
        val normSing = LensCalibration.normalizeCcm(singular)
        assertEquals(1f, normSing[0], 1e-5f)
        assertEquals(0f, normSing[1], 1e-5f)
        assertEquals(1f, normSing[4], 1e-5f)
        assertEquals(1f, normSing[8], 1e-5f)

        val withNaN = floatArrayOf(
            Float.NaN, 0f, 0f,
            0f, 1f, 0f,
            0f, 0f, 1f
        )
        assertFalse(LensCalibration.isValidCcm(withNaN))
        val normNaN = LensCalibration.normalizeCcm(withNaN)
        assertTrue(normNaN.all { it.isFinite() })
        assertEquals(1f, normNaN[0], 1e-5f)
    }

    @Test
    fun lensCalibration_normalizeCcm_preservesRowSumOne() {
        val valid = floatArrayOf(
            1.6f, -0.4f, 0.2f,
            -0.1f, 1.3f, 0.1f,
            0.05f, -0.5f, 1.75f
        )
        assertTrue(LensCalibration.isValidCcm(valid))
        val norm = LensCalibration.normalizeCcm(valid)
        assertEquals(1f, norm[0] + norm[1] + norm[2], 1e-4f)
        assertEquals(1f, norm[3] + norm[4] + norm[5], 1e-4f)
        assertEquals(1f, norm[6] + norm[7] + norm[8], 1e-4f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun lensCalibration_strictJson_rejectsSingularCcm() {
        LensCalibration.fromJsonStrict(
            "5",
            """{"color":{"enabled":true,"ccm":[1,1,1,1,1,1,1,1,1]}}"""
        )
    }

    @Test
    fun lensCalibration_parseGawbText_filtersAndAverages() {
        val pairs = LensCalibration.parseGawbText(
            """
            # comment line
            1.20 0.80
            1.40 1.00
            999.0 -5.0
            """.trimIndent()
        )
        assertEquals(2, pairs.size)
        val avg = LensCalibration.averageGawbRatios(pairs)
        assertNotNull(avg)
        assertEquals(1.30f, avg!!.first, 1e-3f)
        assertEquals(0.90f, avg.second, 1e-3f)
        assertNull(LensCalibration.averageGawbRatios(emptyList()))
    }

    @Test
    fun exitReasonLogger_redactsSecrets() {
        val sample1 = "url=https://generativelanguage.googleapis.com/v1beta/x?key=AIzaSyDummySecretKey1234567890"
        val r1 = ExitReasonLogger.redactSecrets(sample1)
        assertFalse(r1.contains("AIzaSyDummySecretKey"))
        assertTrue(r1.contains("REDACTED"))

        val sample2 = "url=https://example.com/api?foo=1&key=secret_token_999&bar=2"
        val r2 = ExitReasonLogger.redactSecrets(sample2)
        assertFalse(r2.contains("secret_token_999"))
        assertTrue(r2.contains("&key=[REDACTED]&bar=2"))
    }

    @Test
    fun configShare_validatePrefEntry_rejectsExtraKeyNaNAndOutOfRange() {
        assertNull(
            ConfigShare.validatePrefEntry("gemini_api_key", org.json.JSONObject("""{"t":"s","v":"AIzaSecret"}"""))
        )
        assertNull(
            ConfigShare.validatePrefEntry("unknown_key", org.json.JSONObject("""{"t":"b","v":true}"""))
        )
        assertNull(
            ConfigShare.validatePrefEntry("filterStrength", org.json.JSONObject("""{"t":"f","v":1e9}"""))
        )
        assertNull(
            ConfigShare.validatePrefEntry("filterStrength", org.json.JSONObject("""{"t":"f","v":"NaN"}"""))
        )
        assertEquals(
            0.75f,
            ConfigShare.validatePrefEntry("filterStrength", org.json.JSONObject("""{"t":"f","v":0.75}"""))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun lensCalibration_parseGawbText_rejectsOversizedFile() {
        val huge = "1.2 0.8\n".repeat(9000) // ~72 KB > 64 KB limit
        LensCalibration.parseGawbText(huge)
    }

    @Test
    fun quadBayerTools_detects2x2BayerVs4x4Quad() {
        val w = 32
        val h = 32
        val stride = w * 2

        // Synthetic 2x2 Bayer pattern: R=1000, G=400, B=100
        val bayerBuf = ByteBuffer.allocateDirect(stride * h).order(ByteOrder.LITTLE_ENDIAN)
        val bSb = bayerBuf.asShortBuffer()
        for (y in 0 until h) {
            for (x in 0 until w) {
                val v = when ((y and 1) * 2 + (x and 1)) {
                    0 -> 1000
                    3 -> 100
                    else -> 400
                }
                bSb.put(y * w + x, v.toShort())
            }
        }
        QuadBayerTools.resetCache()
        assertEquals(
            QuadBayerTools.RESULT_BAYER,
            QuadBayerTools.detect(bayerBuf, w, h, ImageFormat.RAW_SENSOR, stride)
        )

        // Synthetic 4x4 Quad-Bayer pattern: 2x2 blocks share color
        val quadBuf = ByteBuffer.allocateDirect(stride * h).order(ByteOrder.LITTLE_ENDIAN)
        val qSb = quadBuf.asShortBuffer()
        for (y in 0 until h) {
            for (x in 0 until w) {
                val by = (y / 2) and 1
                val bx = (x / 2) and 1
                val v = when (by * 2 + bx) {
                    0 -> 1000
                    3 -> 100
                    else -> 400
                }
                qSb.put(y * w + x, v.toShort())
            }
        }
        QuadBayerTools.resetCache()
        assertEquals(
            QuadBayerTools.RESULT_QUAD,
            QuadBayerTools.detect(quadBuf, w, h, ImageFormat.RAW_SENSOR, stride)
        )
    }

    @Test
    fun selfTestRunner_formatsTraceAndRedactsSecrets() {
        val trace = SelfTestRunner.LastCaptureTrace(
            timestamp = "2026-12-29 09:40:18",
            lensId = "5",
            attempt = 0,
            mode = "Normal RAW 1×",
            upDeviceIsp = false,
            rawHqActive = false,
            inputFormat = "RAW_SENSOR",
            rawSkipReason = "",
            framesCaptured = 5,
            framesMerged = 4,
            inputRes = "4080x3060",
            jpgRes = "4080x3060",
            jpgSizeBytes = 1_551_892L,
            dngInfo = "off/skipped",
            previewRes = "1800x1350",
            quadBayerStatus = "Skipped remosaic",
            durationMs = 2522L,
            heapBeforeMb = 71L,
            heapAfterMb = 190L,
            availMemBeforeMb = 5000L,
            availMemAfterMb = 4800L,
            busyBlocked = true,
            lastError = "IOException: disk full @ PhotoProcessor.kt:1"
        )
        val formatted = SelfTestRunner.formatLastCaptureTrace(trace)
        assertTrue(formatted.contains("LAST CAPTURE TRACE"))
        assertTrue(formatted.contains("Normal RAW 1×"))
        assertTrue(formatted.contains("captured=5"))
        assertTrue(formatted.contains("merged=4"))
        assertTrue(formatted.contains("4080x3060"))
        assertTrue(formatted.contains("1.55 MB (1.48 MiB)"))
        assertTrue(formatted.contains("DNG: off/skipped"))
        assertTrue(formatted.contains("prev=1800x1350"))
        assertTrue(formatted.contains("Busy blocked: YES"))

        val dirty = "https://api.example.com/x?key=AIzaSyDummySecretValue987654321&api_key=my_secret_tok"
        val clean = SelfTestRunner.sanitizeReport(dirty)
        assertFalse(clean.contains("AIzaSyDummySecretValue987654321"))
        assertFalse(clean.contains("my_secret_tok"))
        assertTrue(clean.contains("REDACTED"))
    }

    @Test
    fun lensRepository_hidesLowTierAuxLensWhenRaw10PeersExist() {
        // Exact specs from V2454A (vivo X200 Ultra) Self-Test report:
        // id=7: 28mm f/2.2, 5.3MP, rawSize=1920x1080 (~2.07MP), OIS=false, RAW10=false
        // Must be hidden regardless of whether HAL marked it standalone or probed
        assertTrue(
            LensRepository.isLowTierAuxLens(
                eq35 = 28f,
                hasOis = false,
                rawSizeMp = 1920f * 1080f / 1_000_000f,
                hasRaw10 = false,
                hasHighTierPeer = true
            )
        )
        // id=4 (14mm ultra-wide): keep visible
        assertFalse(
            LensRepository.isLowTierAuxLens(
                eq35 = 14f,
                hasOis = false,
                rawSizeMp = 4096f * 3072f / 1_000_000f,
                hasRaw10 = true,
                hasHighTierPeer = true
            )
        )
        // id=3 (35mm main): keep visible
        assertFalse(
            LensRepository.isLowTierAuxLens(
                eq35 = 35f,
                hasOis = true,
                rawSizeMp = 4096f * 3072f / 1_000_000f,
                hasRaw10 = true,
                hasHighTierPeer = true
            )
        )
        // id=5 (85mm periscope): keep visible
        assertFalse(
            LensRepository.isLowTierAuxLens(
                eq35 = 85f,
                hasOis = true,
                rawSizeMp = 4080f * 3060f / 1_000_000f,
                hasRaw10 = true,
                hasHighTierPeer = true
            )
        )
    }

    @Test
    fun selfTestRunner_ringBufferEvictsOldestAt8() {
        var ring: List<SelfTestRunner.LastCaptureTrace> = emptyList()
        for (i in 1..10) {
            val t = SelfTestRunner.LastCaptureTrace(
                timestamp = "2026-12-29 10:00:${String.format(java.util.Locale.US, "%02d", i)}",
                lensId = "3",
                mode = if (i == 10) "Normal" else "HQ RAW",
                framesCaptured = 1,
                framesMerged = 1,
                inputRes = "4096x3072",
                jpgRes = "4096x3072",
                jpgSizeBytes = 3_010_000L,
                durationMs = 724L
            )
            ring = SelfTestRunner.appendToRingBuffer(ring, t)
        }
        assertEquals(SelfTestRunner.MAX_TRACE_HISTORY, ring.size)
        // Oldest entries (01, 02) must be evicted; newest (10) first in formatted output
        val text = SelfTestRunner.formatTraceHistory(ring)
        assertFalse(text.contains("10:00:01"))
        assertFalse(text.contains("10:00:02"))
        assertTrue(text.contains("10:00:03"))
        assertTrue(text.contains("10:00:10"))
        assertTrue(text.contains("f=1/1"))
        assertTrue(text.contains("4096x3072->4096x3072"))
        assertTrue(text.contains("3.01 MB"))
    }

    @Test
    fun cameraRouting_blacklistResetsOnFirmwareChange() {
        val sigA = "V2454A|vivo/PD2454/PD2454:17/PD2454_A_17.2.14.8.W10"
        val sigB = "V2454A|vivo/PD2454/PD2454:17/PD2454_A_17.2.15.0.W10"
        assertTrue(CameraRouting.shouldLoadBlacklist(sigA, sigA))
        assertFalse(CameraRouting.shouldLoadBlacklist(sigA, sigB))
        assertFalse(CameraRouting.shouldLoadBlacklist(null, sigA))
        assertFalse(CameraRouting.shouldLoadBlacklist("", sigA))
    }

    @Test
    fun selfTestRunner_predictsUpBranchCorrectly() {
        assertTrue(SelfTestRunner.predictUpBranch(hasRawSize = true, hasHqSize = false).startsWith("RAW_SENSOR"))
        assertTrue(SelfTestRunner.predictUpBranch(hasRawSize = true, hasHqSize = true).contains("hqSize != null"))
        assertTrue(SelfTestRunner.predictUpBranch(hasRawSize = false, hasHqSize = false).contains("rawSize == null"))
        assertTrue(SelfTestRunner.predictUpBranch(hasRawSize = true, hasHqSize = false, upDeviceIsp = true).contains("upDeviceIsp=true"))
    }

    @Test
    fun deviceMarketName_mapsVivoX200UltraOverrides() {
        assertEquals("vivo X200 Ultra", DeviceMarketName.overrideFor("V2454A"))
        assertEquals("vivo X200 Ultra", DeviceMarketName.overrideFor("V2454DA"))
        assertEquals("vivo X200 Ultra", DeviceMarketName.overrideFor(" v2454a "))
        assertNull(DeviceMarketName.overrideFor("SM-S928B"))
        assertTrue(DeviceMarketName.isVivoX200Ultra("V2454A"))
        assertTrue(DeviceMarketName.isVivoX200Ultra("V2454DA"))
        assertFalse(DeviceMarketName.isVivoX200Ultra("24031PN0DC"))
    }
}
