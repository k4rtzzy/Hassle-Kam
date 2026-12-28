package com.xpanmode.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/**
 * Per-lens calibration profiles inspired by AGC's NoiseModels, ColorTransform, Awb, and SpatialGainMapValue.
 * Allows fine-tuning sensor noise, 3x3 CCM color matrix, 5-channel color coefficients (R/G/B/Y/C),
 * AWB RG/BG gains (and optional .gawb/.txt illuminant table), and lens-shading gain scale per camera ID.
 */
object LensCalibration {
    private const val PREFS_FILE = "xpan_lens_calib"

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
        /** Optional 3x3 CCM row-major (rr, rg, rb, gr, gg, gb, br, bg, bb). */
        val ccm: FloatArray = floatArrayOf(
            1f, 0f, 0f,
            0f, 1f, 0f,
            0f, 0f, 1f
        ),
        /** Blend factor with device metadata CCM (0 = device only, 1 = custom only). */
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
        /** Optional path to imported .gawb / .txt illuminant table (pairs of rg, bg ratios). */
        val tablePath: String = ""
    )

    data class ShadingProfile(
        val enabled: Boolean = false,
        /** Multiplier applied on top of lens shading gain (1.0 = unchanged). */
        val gainScale: Float = 1.0f
    )

    data class Profile(
        val lensId: String,
        val noise: NoiseProfile = NoiseProfile(),
        val color: ColorProfile = ColorProfile(),
        val awb: AwbProfile = AwbProfile(),
        val shading: ShadingProfile = ShadingProfile()
    )

    private val cache = HashMap<String, Profile>()

    @Volatile
    private var activeLensId: String = "0"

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
        val profile = if (raw.isNullOrBlank()) Profile(lensId) else fromJson(lensId, raw)
        cache[lensId] = profile
        return profile
    }

    @Synchronized
    fun getCached(lensId: String = activeLensId): Profile? = cache[lensId]

    @Synchronized
    fun save(ctx: Context, profile: Profile) {
        cache[profile.lensId] = profile
        ctx.applicationContext
            .getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString("lens_${profile.lensId}", toJson(profile).toString())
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

    @Synchronized
    fun importAllJson(ctx: Context, root: JSONObject): Int {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
        val ed = sp.edit()
        var count = 0
        val keys = root.keys()
        while (keys.hasNext()) {
            val lensId = keys.next()
            val obj = root.optJSONObject(lensId) ?: continue
            val prof = fromJson(lensId, obj.toString())
            cache[lensId] = prof
            ed.putString("lens_$lensId", toJson(prof).toString())
            count++
        }
        ed.apply()
        return count
    }

    /** Row-normalize a 3x3 CCM so each row sums to 1.0 (preserving neutral grey). */
    fun normalizeCcm(m: FloatArray): FloatArray {
        val out = m.copyOf(9)
        for (r in 0..2) {
            val o = r * 3
            val sum = out[o] + out[o + 1] + out[o + 2]
            if (abs(sum) > 1e-4f) {
                out[o] /= sum
                out[o + 1] /= sum
                out[o + 2] /= sum
            }
        }
        return out
    }

    /** Blend device CCM with per-lens ColorProfile and apply 5-channel R/G/B/Y/C tuning. */
    fun applyColorTransform(baseCcm: FloatArray, lensId: String = activeLensId): FloatArray {
        val cp = cache[lensId]?.color ?: return baseCcm
        if (!cp.enabled) return baseCcm
        val out = FloatArray(9)
        val t = cp.ccmBlend.coerceIn(0f, 1f)
        val custom = if (cp.ccm.size == 9) normalizeCcm(cp.ccm) else baseCcm
        for (i in 0..8) {
            out[i] = baseCcm[i] * (1f - t) + custom[i] * t
        }
        // Apply subtle R/G/B/Y/C channel scaling (Yellow affects R+G, Cyan affects G+B).
        val rScale = (cp.red * (0.5f + 0.5f * cp.yellow)).coerceIn(0.5f, 1.8f)
        val gScale = (cp.green * (0.5f + 0.25f * cp.yellow + 0.25f * cp.cyan)).coerceIn(0.5f, 1.8f)
        val bScale = (cp.blue * (0.5f + 0.5f * cp.cyan)).coerceIn(0.5f, 1.8f)
        out[0] *= rScale; out[1] *= rScale; out[2] *= rScale
        out[3] *= gScale; out[4] *= gScale; out[5] *= gScale
        out[6] *= bScale; out[7] *= bScale; out[8] *= bScale
        return normalizeCcm(out)
    }

    /** Compute per-lens AWB multipliers (returns Triple of rGainMul, gGainMul, bGainMul). */
    fun awbMultipliers(lensId: String = activeLensId): Triple<Float, Float, Float> {
        val ap = cache[lensId]?.awb ?: return Triple(1f, 1f, 1f)
        if (!ap.enabled) return Triple(1f, 1f, 1f)
        return Triple(ap.rgCoeff.coerceIn(0.5f, 2.0f), 1f, ap.bgCoeff.coerceIn(0.5f, 2.0f))
    }

    /** Adjust sensor noise variance parameters using per-lens NoiseProfile. */
    fun adjustNoise(readVar: Float, shotSlope: Float, iso: Int, lensId: String = activeLensId): Pair<Float, Float> {
        val np = cache[lensId]?.noise ?: return readVar to shotSlope
        if (!np.enabled) return readVar to shotSlope
        val isoRatio = (iso.coerceAtLeast(50).toFloat() / np.manualIsoThreshold.coerceAtLeast(100)).coerceIn(0f, 1f)
        val boost = 1f + np.isoCoeff.coerceIn(-0.5f, 2.0f) * isoRatio
        val r = ((readVar + np.readOffset) * np.readScale.coerceIn(0.1f, 5.0f) * boost).coerceAtLeast(1e-7f)
        val s = (shotSlope * np.shotScale.coerceIn(0.1f, 5.0f) * boost).coerceAtLeast(1e-7f)
        return r to s
    }

    fun shadingScale(lensId: String = activeLensId): Float {
        val sp = cache[lensId]?.shading ?: return 1f
        return if (sp.enabled) sp.gainScale.coerceIn(0.5f, 1.5f) else 1f
    }

    /** Parse a .gawb or .txt AWB illuminant table file containing pairs of (rg, bg) floats. */
    fun parseGawbTable(file: File): List<Pair<Float, Float>> {
        if (!file.exists() || !file.canRead()) return emptyList()
        val pairs = ArrayList<Pair<Float, Float>>()
        val regex = Regex("""[-+]?\d*\.?\d+(?:[eE][-+]?\d+)?""")
        file.forEachLine { line ->
            val clean = line.substringBefore('#').substringBefore("//").trim()
            if (clean.isEmpty()) return@forEachLine
            val nums = regex.findAll(clean).mapNotNull { it.value.toFloatOrNull() }.toList()
            if (nums.size >= 2) {
                pairs.add(nums[0] to nums[1])
            }
        }
        return pairs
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

    private fun fromJson(lensId: String, raw: String): Profile = try {
        val o = JSONObject(raw)
        val n = o.optJSONObject("noise")
        val c = o.optJSONObject("color")
        val a = o.optJSONObject("awb")
        val s = o.optJSONObject("shading")
        val ccmArr = c?.optJSONArray("ccm")
        val ccm = if (ccmArr != null && ccmArr.length() == 9) {
            FloatArray(9) { i -> ccmArr.optDouble(i, if (i % 4 == 0) 1.0 else 0.0).toFloat() }
        } else {
            floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        }
        Profile(
            lensId = lensId,
            noise = NoiseProfile(
                enabled = n?.optBoolean("enabled", false) ?: false,
                readScale = n?.optDouble("readScale", 1.0)?.toFloat() ?: 1.0f,
                readOffset = n?.optDouble("readOffset", 0.0)?.toFloat() ?: 0.0f,
                shotScale = n?.optDouble("shotScale", 1.0)?.toFloat() ?: 1.0f,
                isoCoeff = n?.optDouble("isoCoeff", 0.5)?.toFloat() ?: 0.5f,
                manualIsoThreshold = n?.optInt("manualIsoThreshold", 6400) ?: 6400
            ),
            color = ColorProfile(
                enabled = c?.optBoolean("enabled", false) ?: false,
                ccm = ccm,
                ccmBlend = c?.optDouble("ccmBlend", 0.0)?.toFloat() ?: 0.0f,
                red = c?.optDouble("red", 1.0)?.toFloat() ?: 1.0f,
                green = c?.optDouble("green", 1.0)?.toFloat() ?: 1.0f,
                blue = c?.optDouble("blue", 1.0)?.toFloat() ?: 1.0f,
                yellow = c?.optDouble("yellow", 1.0)?.toFloat() ?: 1.0f,
                cyan = c?.optDouble("cyan", 1.0)?.toFloat() ?: 1.0f
            ),
            awb = AwbProfile(
                enabled = a?.optBoolean("enabled", false) ?: false,
                rgCoeff = a?.optDouble("rgCoeff", 1.0)?.toFloat() ?: 1.0f,
                bgCoeff = a?.optDouble("bgCoeff", 1.0)?.toFloat() ?: 1.0f,
                tablePath = a?.optString("tablePath", "") ?: ""
            ),
            shading = ShadingProfile(
                enabled = s?.optBoolean("enabled", false) ?: false,
                gainScale = s?.optDouble("gainScale", 1.0)?.toFloat() ?: 1.0f
            )
        )
    } catch (_: Throwable) {
        Profile(lensId)
    }
}
