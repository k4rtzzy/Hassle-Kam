package com.xpanmode.app

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.io.File

/**
 * Portable JSON preset export/import (adapted from AGC's ConfigShare).
 * Bundles app preferences (xpan_mode) and per-lens calibration profiles (xpan_lens_calib)
 * so users can share device-tuned configs (e.g. Vivo X200 Ultra).
 */
object ConfigShare {
    private const val PREFS_FILE = "xpan_mode"
    private const val FORMAT_VERSION = 1

    fun exportToJson(ctx: Context): JSONObject {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
        val prefsJson = JSONObject()
        for ((k, v) in sp.all) {
            when (v) {
                is Boolean -> prefsJson.put(k, JSONObject().put("t", "b").put("v", v))
                is Int -> prefsJson.put(k, JSONObject().put("t", "i").put("v", v))
                is Long -> prefsJson.put(k, JSONObject().put("t", "l").put("v", v))
                is Float -> prefsJson.put(k, JSONObject().put("t", "f").put("v", v.toDouble()))
                is String -> prefsJson.put(k, JSONObject().put("t", "s").put("v", v))
            }
        }
        return JSONObject().apply {
            put("format", "hassle_kam_config")
            put("version", FORMAT_VERSION)
            put("appVersion", WhatsNew.VERSION)
            put("device", DeviceMarketName.resolve(ctx))
            put("model", Build.MODEL)
            put("prefs", prefsJson)
            put("lensCalibration", LensCalibration.exportAllJson(ctx))
        }
    }

    fun exportToFile(ctx: Context, fileName: String = "hassle_kam_${Build.MODEL.replace(' ', '_')}.json"): File {
        val out = File(ctx.cacheDir, fileName)
        out.writeText(exportToJson(ctx).toString(2))
        return out
    }

    /** Returns pair(importedPrefKeys, importedLensProfiles). */
    fun importFromJson(ctx: Context, raw: String): Pair<Int, Int> {
        val root = JSONObject(raw)
        val prefsJson = root.optJSONObject("prefs")
        var prefCount = 0
        if (prefsJson != null) {
            val ed = ctx.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE).edit()
            val keys = prefsJson.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val entry = prefsJson.optJSONObject(k) ?: continue
                when (entry.optString("t")) {
                    "b" -> { ed.putBoolean(k, entry.optBoolean("v")); prefCount++ }
                    "i" -> { ed.putInt(k, entry.optInt("v")); prefCount++ }
                    "l" -> { ed.putLong(k, entry.optLong("v")); prefCount++ }
                    "f" -> { ed.putFloat(k, entry.optDouble("v").toFloat()); prefCount++ }
                    "s" -> { ed.putString(k, entry.optString("v")); prefCount++ }
                }
            }
            ed.apply()
        }
        val calJson = root.optJSONObject("lensCalibration")
        val calCount = if (calJson != null) LensCalibration.importAllJson(ctx, calJson) else 0
        return prefCount to calCount
    }

    fun importFromFile(ctx: Context, file: File): Pair<Int, Int> =
        importFromJson(ctx, file.readText())
}
