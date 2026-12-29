package com.xpanmode.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/**
 * Per-lens calibration profiles inspired by AGC's NoiseModels, ColorTransform, Awb, and SpatialGainMapValue.
 * Includes strict validation (finite checks, 3x3 CCM determinant check, bounded .gawb parsing).
 */
object LensCalibration {
    private const val PREFS_FILE = "xpan_lens_calib"
    private const val MAX_GAWB_BYTES = 64 * 1024
    private const val MIN_CCM_DET = 1e-4f

    data class NoiseProfile(
        val enabled: Boolean = false,
        val readScale: Float = 1.0f,
        val readOffset: Float = 0.0f,
        val shotScale: Float = 1.0f,
        val isoCoeff: Float = 0.5f,
        val manualIsoThreshold: Int = 6400
    )

    data class ColorProfile(
        val enabled: Boolean = false,
        val ccm: FloatArray = floatArrayOf(
            1f, 0f, 0f,
            0f, 1f, 0f,
            0f, 0f, 1f
        ),
        val ccmBlend: Float = 0.0f,
        val red: Float = 1.0f,
        val green: Float = 1.0f,
        val blue: Float = 1.0f,
        val yellow: Float = 1.0f,
        val cyan: Float = 1.0f
    )

    data class AwbProfile(
        val enabled: Boolean = false,
        val rgCoeff: Float = 1.0f,
        val bgCoeff: Float = 1.0f,
        val tablePath: String = ""
    )

    data class ShadingProfile(
        val enabled: Boolean = false,
        val gainScale: Float = 1.0f
    )

    data class Profile(
        val lensId: String,
        val noise: NoiseProfile = NoiseProfile(),
        val color: ColorProfile = ColorProfile(),
        val awb: AwbProfile = AwbProfile(),
        val shading: ShadingProfile = ShadingProfile()
    )

    private val IDENTITY_CCM = floatArrayOf(
        1f, 0f, 0f,
        0f, 1f, 0f,
        0f, 0f, 1f
    )

    private val cache = HashMap<String, Profile>()

    @Volatile
    private var activeLensId: String = "0"

    @Volatile
    private var disabledForSession: Boolean = false

    fun disableTemporarilyForSession() {
        disabledForSession = true
    }

    fun isDisabledForSession(): Boolean = disabledForSession

    fun setActiveLens(lensId: String?) {
        if (!lensId.isNullOrEmpty()) activeLensId = lensId
    }

    fun getActiveLens(): String = activeLensId

    @Synchronized
    fun get(ctx: Context?, lensId: String): Profile {
        cache[lensId]?.let { return it }
        if (ctx == null) return Profile(lensId)
        val raw = ctx.applicationContext
            .getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            .getString("lens_$lensId", null)
        val profile = if (raw.isNullOrBlank()) {
            Profile(lensId)
        } else {
            try {
                fromJsonStrict(lensId, raw)
            } catch (e: Throwable) {
                ExitReasonLogger.recordEvent(ctx, "LensCalibration: corrupt profile for lens=$lensId: ${e.message}")
                Profile(lensId)
            }
        }
        cache[lensId] = profile
        return profile
    }

    @Synchronized
    fun getCached(lensId: String = activeLensId): Profile? = cache[lensId]

    @Synchronized
    fun save(ctx: Context, profile: Profile) {
        val safe = sanitizeProfile(profile)
        cache[safe.lensId] = safe
        ctx.applicationContext
            .getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString("lens_${safe.lensId}", toJson(safe).toString())
            .apply()
    }

    @Synchronized
    fun clear(ctx: Context, lensId: String) {
        cache.remove(lensId)
        ctx.applicationContext
            .getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            .edit()
            .remove("lens_$lensId")
            .apply()
    }

    @Synchronized
    fun clearAll(ctx: Context) {
        cache.clear()
        ctx.applicationContext
            .getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    @Synchronized
    fun exportAllJson(ctx: Context): JSONObject {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
        val root = JSONObject()
        for ((k, v) in sp.all) {
            if (k.startsWith("lens_") && v is String) {
                try {
                    root.put(k.removePrefix("lens_"), JSONObject(v))
                } catch (_: Throwable) {
                }
            }
        }
        return root
    }

    /** Returns Pair(importedCount, skippedCount). Invalid profiles are skipped instead of crashing or poisoning state. */
    @Synchronized
    fun importAllJsonValidated(ctx: Context, root: JSONObject): Pair<Int, Int> {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
        val ed = sp.edit()
        var ok = 0
        var skipped = 0
        val keys = root.keys()
        while (keys.hasNext()) {
            val lensId = keys.next()
            if (!lensId.matches(Regex("^[0-9A-Za-z_.-]{1,16}$"))) {
                skipped++
                continue
            }
            val obj = root.optJSONObject(lensId)
            if (obj == null) {
                skipped++
                continue
            }
            try {
                val prof = fromJsonStrict(lensId, obj.toString())
                cache[lensId] = prof
                ed.putString("lens_$lensId", toJson(prof).toString())
                ok++
            } catch (_: Throwable) {
                skipped++
            }
        }
        ed.apply()
        return ok to skipped
    }

    /** Exact 3x3 determinant for row-major matrix. */
    fun determinant3(m: FloatArray): Float {
        if (m.size < 9) return 0f
        for (i in 0..8) if (!m[i].isFinite()) return 0f
        val d = m[0] * (m[4] * m[8] - m[5] * m[7]) -
            m[1] * (m[3] * m[8] - m[5] * m[6]) +
            m[2] * (m[3] * m[7] - m[4] * m[6])
        return if (d.isFinite()) d else 0f
    }

    fun isValidCcm(m: FloatArray): Boolean =
        m.size == 9 && m.all { it.isFinite() } && abs(determinant3(m)) >= MIN_CCM_DET

    /** Row-normalize a 3x3 CCM so each row sums to 1.0. Rejects NaN/Infinity and singular matrices safely. */
    fun normalizeCcm(m: FloatArray): FloatArray {
        if (!isValidCcm(m)) return IDENTITY_CCM.copyOf()
        val out = m.copyOf(9)
        for (r in 0..2) {
            val o = r * 3
            val sum = out[o] + out[o + 1] + out[o + 2]
            if (!sum.isFinite() || abs(sum) <= 1e-4f) return IDENTITY_CCM.copyOf()
            out[o] /= sum
            out[o + 1] /= sum
            out[o + 2] /= sum
            if (!out[o].isFinite() || !out[o + 1].isFinite() || !out[o + 2].isFinite()) {
                return IDENTITY_CCM.copyOf()
            }
        }
        return out
    }

    fun applyColorTransform(baseCcm: FloatArray, lensId: String = activeLensId): FloatArray {
        if (disabledForSession) return baseCcm
        val cp = cache[lensId]?.color ?: return baseCcm
        if (!cp.enabled) return baseCcm
        if (!isValidCcm(baseCcm)) return baseCcm
        val out = FloatArray(9)
        val t = finiteClamp(cp.ccmBlend, 0f, 1f, 0f)
        val custom = if (isValidCcm(cp.ccm)) normalizeCcm(cp.ccm) else baseCcm
        for (i in 0..8) {
            out[i] = baseCcm[i] * (1f - t) + custom[i] * t
        }
        val rScale = finiteClamp(cp.red * (0.5f + 0.5f * cp.yellow), 0.5f, 1.8f, 1f)
        val gScale = finiteClamp(cp.green * (0.5f + 0.25f * cp.yellow + 0.25f * cp.cyan), 0.5f, 1.8f, 1f)
        val bScale = finiteClamp(cp.blue * (0.5f + 0.5f * cp.cyan), 0.5f, 1.8f, 1f)
        out[0] *= rScale; out[1] *= rScale; out[2] *= rScale
        out[3] *= gScale; out[4] *= gScale; out[5] *= gScale
        out[6] *= bScale; out[7] *= bScale; out[8] *= bScale
        return normalizeCcm(out)
    }

    fun awbMultipliers(lensId: String = activeLensId): Triple<Float, Float, Float> {
        if (disabledForSession) return Triple(1f, 1f, 1f)
        val ap = cache[lensId]?.awb ?: return Triple(1f, 1f, 1f)
        if (!ap.enabled) return Triple(1f, 1f, 1f)
        return Triple(
            finiteClamp(ap.rgCoeff, 0.5f, 2.0f, 1f),
            1f,
            finiteClamp(ap.bgCoeff, 0.5f, 2.0f, 1f)
        )
    }

    fun adjustNoise(readVar: Float, shotSlope: Float, iso: Int, lensId: String = activeLensId): Pair<Float, Float> {
        if (disabledForSession) return readVar to shotSlope
        val np = cache[lensId]?.noise ?: return readVar to shotSlope
        if (!np.enabled) return readVar to shotSlope
        val isoRatio = (iso.coerceAtLeast(50).toFloat() / np.manualIsoThreshold.coerceAtLeast(100)).coerceIn(0f, 1f)
        val boost = 1f + finiteClamp(np.isoCoeff, -0.5f, 2.0f, 0.5f) * isoRatio
        val r = ((readVar + finiteClamp(np.readOffset, -0.05f, 0.05f, 0f)) *
            finiteClamp(np.readScale, 0.1f, 5.0f, 1f) * boost).coerceAtLeast(1e-7f)
        val s = (shotSlope * finiteClamp(np.shotScale, 0.1f, 5.0f, 1f) * boost).coerceAtLeast(1e-7f)
        return (if (r.isFinite()) r else readVar) to (if (s.isFinite()) s else shotSlope)
    }

    fun shadingScale(lensId: String = activeLensId): Float {
        if (disabledForSession) return 1f
        val sp = cache[lensId]?.shading ?: return 1f
        return if (sp.enabled) finiteClamp(sp.gainScale, 0.5f, 1.5f, 1f) else 1f
    }

    /** Parse a .gawb or .txt AWB illuminant table from raw text with size and range validation. */
    fun parseGawbText(rawText: String): List<Pair<Float, Float>> {
        if (rawText.length > MAX_GAWB_BYTES) {
            throw IllegalArgumentException("GAWB file exceeds ${MAX_GAWB_BYTES / 1024} KB limit")
        }
        val pairs = ArrayList<Pair<Float, Float>>()
        val regex = Regex("""[-+]?\d*\.?\d+(?:[eE][-+]?\d+)?""")
        rawText.lineSequence().forEach { line ->
            val clean = line.substringBefore('#').substringBefore("//").trim()
            if (clean.isEmpty()) return@forEach
            val nums = regex.findAll(clean).mapNotNull { it.value.toFloatOrNull() }.toList()
            if (nums.size >= 2) {
                val rg = nums[0]
                val bg = nums[1]
                if (rg.isFinite() && bg.isFinite() && rg in 0.1f..10.0f && bg in 0.1f..10.0f) {
                    pairs.add(rg to bg)
                }
            }
        }
        return pairs
    }

    /** Compute average (rg, bg) multipliers from a parsed .gawb table. */
    fun averageGawbRatios(pairs: List<Pair<Float, Float>>): Pair<Float, Float>? {
        if (pairs.isEmpty()) return null
        var sRg = 0.0
        var sBg = 0.0
        for ((rg, bg) in pairs) {
            sRg += rg
            sBg += bg
        }
        val avgRg = (sRg / pairs.size).toFloat().coerceIn(0.5f, 2.0f)
        val avgBg = (sBg / pairs.size).toFloat().coerceIn(0.5f, 2.0f)
        return avgRg to avgBg
    }

    fun parseGawbTable(file: File): List<Pair<Float, Float>> {
        if (!file.exists() || !file.isFile || !file.canRead()) {
            throw IllegalArgumentException("GAWB file unreadable")
        }
        if (file.length() > MAX_GAWB_BYTES) {
            throw IllegalArgumentException("GAWB file too large")
        }
        return parseGawbText(file.readText(Charsets.UTF_8))
    }

    private fun finiteClamp(v: Float, min: Float, max: Float, fallback: Float): Float =
        if (v.isFinite()) v.coerceIn(min, max) else fallback

    private fun sanitizeProfile(p: Profile): Profile = Profile(
        lensId = p.lensId,
        noise = NoiseProfile(
            enabled = p.noise.enabled,
            readScale = finiteClamp(p.noise.readScale, 0.1f, 5.0f, 1.0f),
            readOffset = finiteClamp(p.noise.readOffset, -0.05f, 0.05f, 0.0f),
            shotScale = finiteClamp(p.noise.shotScale, 0.1f, 5.0f, 1.0f),
            isoCoeff = finiteClamp(p.noise.isoCoeff, -0.5f, 2.0f, 0.5f),
            manualIsoThreshold = p.noise.manualIsoThreshold.coerceIn(100, 25600)
        ),
        color = ColorProfile(
            enabled = p.color.enabled,
            ccm = if (isValidCcm(p.color.ccm)) p.color.ccm.copyOf(9) else IDENTITY_CCM.copyOf(),
            ccmBlend = finiteClamp(p.color.ccmBlend, 0.0f, 1.0f, 0.0f),
            red = finiteClamp(p.color.red, 0.5f, 1.8f, 1.0f),
            green = finiteClamp(p.color.green, 0.5f, 1.8f, 1.0f),
            blue = finiteClamp(p.color.blue, 0.5f, 1.8f, 1.0f),
            yellow = finiteClamp(p.color.yellow, 0.5f, 1.8f, 1.0f),
            cyan = finiteClamp(p.color.cyan, 0.5f, 1.8f, 1.0f)
        ),
        awb = AwbProfile(
            enabled = p.awb.enabled,
            rgCoeff = finiteClamp(p.awb.rgCoeff, 0.5f, 2.0f, 1.0f),
            bgCoeff = finiteClamp(p.awb.bgCoeff, 0.5f, 2.0f, 1.0f),
            tablePath = p.awb.tablePath.take(256)
        ),
        shading = ShadingProfile(
            enabled = p.shading.enabled,
            gainScale = finiteClamp(p.shading.gainScale, 0.5f, 1.5f, 1.0f)
        )
    )

    private fun reqFinite(obj: JSONObject?, key: String, min: Float, max: Float, default: Float): Float {
        if (obj == null || !obj.has(key)) return default
        val raw = obj.optDouble(key, Double.NaN)
        if (!raw.isFinite()) throw IllegalArgumentException("Non-finite value for '$key'")
        val f = raw.toFloat()
        if (f < min || f > max) throw IllegalArgumentException("Out-of-range value for '$key': $f ($min..$max)")
        return f
    }

    private fun toJson(p: Profile): JSONObject = JSONObject().apply {
        put("noise", JSONObject().apply {
            put("enabled", p.noise.enabled)
            put("readScale", p.noise.readScale.toDouble())
            put("readOffset", p.noise.readOffset.toDouble())
            put("shotScale", p.noise.shotScale.toDouble())
            put("isoCoeff", p.noise.isoCoeff.toDouble())
            put("manualIsoThreshold", p.noise.manualIsoThreshold)
        })
        put("color", JSONObject().apply {
            put("enabled", p.color.enabled)
            put("ccm", JSONArray().apply { p.color.ccm.forEach { put(it.toDouble()) } })
            put("ccmBlend", p.color.ccmBlend.toDouble())
            put("red", p.color.red.toDouble())
            put("green", p.color.green.toDouble())
            put("blue", p.color.blue.toDouble())
            put("yellow", p.color.yellow.toDouble())
            put("cyan", p.color.cyan.toDouble())
        })
        put("awb", JSONObject().apply {
            put("enabled", p.awb.enabled)
            put("rgCoeff", p.awb.rgCoeff.toDouble())
            put("bgCoeff", p.awb.bgCoeff.toDouble())
            put("tablePath", p.awb.tablePath)
        })
        put("shading", JSONObject().apply {
            put("enabled", p.shading.enabled)
            put("gainScale", p.shading.gainScale.toDouble())
        })
    }

    /** Strict JSON parser that throws IllegalArgumentException on corrupt JSON, NaN/Infinity, or singular CCM. */
    fun fromJsonStrict(lensId: String, raw: String): Profile {
        val o = JSONObject(raw)
        val n = o.optJSONObject("noise")
        val c = o.optJSONObject("color")
        val a = o.optJSONObject("awb")
        val s = o.optJSONObject("shading")
        val ccm = if (c != null && c.has("ccm")) {
            val arr = c.getJSONArray("ccm")
            if (arr.length() != 9) throw IllegalArgumentException("CCM must have exactly 9 elements")
            val mat = FloatArray(9) { i ->
                val d = arr.optDouble(i, Double.NaN)
                if (!d.isFinite()) throw IllegalArgumentException("CCM contains non-finite element at index $i")
                d.toFloat()
            }
            if (!isValidCcm(mat)) throw IllegalArgumentException("CCM matrix is singular or degenerate (det=${determinant3(mat)})")
            mat
        } else {
            IDENTITY_CCM.copyOf()
        }
        return Profile(
            lensId = lensId,
            noise = NoiseProfile(
                enabled = n?.optBoolean("enabled", false) ?: false,
                readScale = reqFinite(n, "readScale", 0.1f, 5.0f, 1.0f),
                readOffset = reqFinite(n, "readOffset", -0.05f, 0.05f, 0.0f),
                shotScale = reqFinite(n, "shotScale", 0.1f, 5.0f, 1.0f),
                isoCoeff = reqFinite(n, "isoCoeff", -0.5f, 2.0f, 0.5f),
                manualIsoThreshold = (n?.optInt("manualIsoThreshold", 6400) ?: 6400).coerceIn(100, 25600)
            ),
            color = ColorProfile(
                enabled = c?.optBoolean("enabled", false) ?: false,
                ccm = ccm,
                ccmBlend = reqFinite(c, "ccmBlend", 0.0f, 1.0f, 0.0f),
                red = reqFinite(c, "red", 0.5f, 1.8f, 1.0f),
                green = reqFinite(c, "green", 0.5f, 1.8f, 1.0f),
                blue = reqFinite(c, "blue", 0.5f, 1.8f, 1.0f),
                yellow = reqFinite(c, "yellow", 0.5f, 1.8f, 1.0f),
                cyan = reqFinite(c, "cyan", 0.5f, 1.8f, 1.0f)
            ),
            awb = AwbProfile(
                enabled = a?.optBoolean("enabled", false) ?: false,
                rgCoeff = reqFinite(a, "rgCoeff", 0.5f, 2.0f, 1.0f),
                bgCoeff = reqFinite(a, "bgCoeff", 0.5f, 2.0f, 1.0f),
                tablePath = ""
            ),
            shading = ShadingProfile(
                enabled = s?.optBoolean("enabled", false) ?: false,
                gainScale = reqFinite(s, "gainScale", 0.5f, 1.5f, 1.0f)
            )
        )
    }
}
