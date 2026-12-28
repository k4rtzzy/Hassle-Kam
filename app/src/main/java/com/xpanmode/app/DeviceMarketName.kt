package com.xpanmode.app

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.util.Locale

/**
 * Resolves internal device model codes (e.g. V2454A -> "vivo X200 Ultra") using assets/device_market_names.json
 * (adapted from AGC's DeviceMarketName).
 */
object DeviceMarketName {
    private const val ASSET = "device_market_names.json"

    @Volatile
    private var resolved: String? = null

    fun resolve(ctx: Context? = null): String {
        resolved?.let { return it }
        val model = Build.MODEL?.trim().orEmpty()
        val brand = (Build.MANUFACTURER ?: Build.BRAND ?: "").trim()
        val found = if (ctx != null && model.isNotEmpty()) lookup(ctx, brand, model) else null
        val display = when {
            !found.isNullOrBlank() -> {
                if (brand.isNotEmpty() && !found.lowercase(Locale.ROOT).startsWith(brand.lowercase(Locale.ROOT))) {
                    "${brand.replaceFirstChar { it.titlecase(Locale.ROOT) }} $found"
                } else found
            }
            brand.isNotEmpty() && model.isNotEmpty() -> "$brand $model"
            else -> model.ifEmpty { brand.ifEmpty { "Android" } }
        }
        resolved = display
        return display
    }

    private fun lookup(ctx: Context, brand: String, model: String): String? {
        return try {
            val raw = ctx.applicationContext.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(raw)
            val upperBrand = brand.uppercase(Locale.ROOT)
            // First try exact manufacturer bucket (e.g. "VIVO")
            val bucket = root.optJSONObject(upperBrand)
            if (bucket != null) {
                bucket.optString(model).takeIf { it.isNotBlank() }?.let { return it }
            }
            // Fallback: scan all manufacturer buckets for exact model code match
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val obj = root.optJSONObject(k) ?: continue
                val hit = obj.optString(model)
                if (hit.isNotBlank()) return hit
            }
            null
        } catch (_: Throwable) {
            null
        }
    }
}
