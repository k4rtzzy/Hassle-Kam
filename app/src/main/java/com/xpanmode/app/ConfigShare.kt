package com.xpanmode.app

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.io.File

/**
 * Validated JSON preset export/import (adapted from AGC's ConfigShare).
 * Enforces format/version checks, explicit key allowlist (excludes secrets like gemini_api_key),
 * and finite numeric bounds.
 */
object ConfigShare {
    private const val PREFS_FILE = "xpan_mode"
    const val FORMAT_ID = "hassle_kam_config"
    const val FORMAT_VERSION = 1
    private const val MAX_JSON_BYTES = 256 * 1024

    /** Explicit allowlist of safe user preferences (deliberately excludes gemini_api_key & internal flags). */
    val ALLOWED_PREF_KEYS: Set<String> = setOf(
        "adjust", "app_isp", "auto_frame", "classic", "device_name", "dial_focus",
        "fast_mode", "filter", "filter_n", "filterStrength", "flash_mode", "focus_sound",
        "grid", "hdr_mode", "hq", "hq_logo", "hq_raw", "hq_up", "keep_original", "lang",
        "lens_fx", "light", "light_trail", "live_art", "long_exp", "night", "night_ext",
        "night_secs", "normal_algo", "palette", "raw", "respect_silent", "self_timer",
        "shutterSound", "sound", "up_device_isp", "volume_shutter", "watermark",
        "x2d", "x2d_169", "x2d_green", "x2d_star_stop", "xpan_pano", "quad_bayer_mode"
    )

    data class ImportResult(
        val prefsImported: Int,
        val prefsSkipped: Int,
        val lensProfilesImported: Int,
        val lensProfilesSkipped: Int
    )

    fun exportToJson(ctx: Context): JSONObject {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
        val prefsJson = JSONObject()
        for ((k, v) in sp.all) {
            if (k !in ALLOWED_PREF_KEYS) continue
            when (v) {
                is Boolean -> prefsJson.put(k, JSONObject().put("t", "b").put("v", v))
                is Int -> prefsJson.put(k, JSONObject().put("t", "i").put("v", v))
                is Long -> prefsJson.put(k, JSONObject().put("t", "l").put("v", v))
                is Float -> if (v.isFinite()) prefsJson.put(k, JSONObject().put("t", "f").put("v", v.toDouble()))
                is String -> prefsJson.put(k, JSONObject().put("t", "s").put("v", v.take(512)))
            }
        }
        return JSONObject().apply {
            put("format", FORMAT_ID)
            put("version", FORMAT_VERSION)
            put("appVersion", WhatsNew.VERSION)
            put("device", DeviceMarketName.resolve(ctx))
            put("model", Build.MODEL ?: "")
            put("prefs", prefsJson)
            put("lensCalibration", LensCalibration.exportAllJson(ctx))
        }
    }

    fun exportToFile(ctx: Context, fileName: String = "hassle_kam_${(Build.MODEL ?: "device").replace(Regex("[^A-Za-z0-9_-]"), "_")}.json"): File {
        val safeName = fileName.substringAfterLast('/').substringAfterLast('\\')
        val out = File(ctx.cacheDir, safeName)
        out.writeText(exportToJson(ctx).toString(2), Charsets.UTF_8)
        return out
    }

    /** Pure validation helper usable from unit tests (no Android Context required). */
    fun validateEnvelope(raw: String): JSONObject {
        if (raw.length > MAX_JSON_BYTES) {
            throw IllegalArgumentException("Config JSON exceeds ${MAX_JSON_BYTES / 1024} KB limit")
        }
        val root = JSONObject(raw)
        val fmt = root.optString("format", "")
        if (fmt != FORMAT_ID) {
            throw IllegalArgumentException("Invalid format '$fmt' (expected '$FORMAT_ID')")
        }
        val ver = root.optInt("version", -1)
        if (ver != FORMAT_VERSION) {
            throw IllegalArgumentException("Unsupported config version: $ver (expected $FORMAT_VERSION)")
        }
        return root
    }

    /** Pure validation helper for a single pref entry (returns validated value or null to skip). */
    fun validatePrefEntry(key: String, entry: JSONObject?): Any? {
        if (key !in ALLOWED_PREF_KEYS || entry == null) return null
        return when (entry.optString("t")) {
            "b" -> entry.opt("v") as? Boolean
            "i" -> {
                val v = entry.optDouble("v", Double.NaN)
                if (v.isFinite() && v in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) v.toInt() else null
            }
            "l" -> {
                val v = entry.opt("v")
                if (v is Number && v.toDouble().isFinite()) v.toLong() else null
            }
            "f" -> {
                val v = entry.optDouble("v", Double.NaN)
                if (v.isFinite() && kotlin.math.abs(v) <= 1e6) v.toFloat() else null
            }
            "s" -> (entry.opt("v") as? String)?.take(512)
            else -> null
        }
    }

    fun importFromJson(ctx: Context, raw: String): ImportResult {
        val root = validateEnvelope(raw)
        val prefsJson = root.optJSONObject("prefs")
        var prefOk = 0
        var prefSkipped = 0
        if (prefsJson != null) {
            val ed = ctx.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE).edit()
            val keys = prefsJson.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val validated = validatePrefEntry(k, prefsJson.optJSONObject(k))
                if (validated == null) {
                    prefSkipped++
                    continue
                }
                when (validated) {
                    is Boolean -> { ed.putBoolean(k, validated); prefOk++ }
                    is Int -> { ed.putInt(k, validated); prefOk++ }
                    is Long -> { ed.putLong(k, validated); prefOk++ }
                    is Float -> { ed.putFloat(k, validated); prefOk++ }
                    is String -> { ed.putString(k, validated); prefOk++ }
                    else -> prefSkipped++
                }
            }
            ed.apply()
        }
        val calJson = root.optJSONObject("lensCalibration")
        val (calOk, calSkipped) = if (calJson != null) {
            LensCalibration.importAllJsonValidated(ctx, calJson)
        } else {
            0 to 0
        }
        return ImportResult(prefOk, prefSkipped, calOk, calSkipped)
    }
}
