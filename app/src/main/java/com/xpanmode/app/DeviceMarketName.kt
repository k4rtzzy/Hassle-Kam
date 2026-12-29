package com.xpanmode.app

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Resolves internal device model codes (e.g. V2454A -> "vivo X200 Ultra") using assets/device_market_names.json.
 * Caches result in SharedPreferences keyed by Build.MODEL + Build.FINGERPRINT and warms up off the UI thread.
 */
object DeviceMarketName {
    private const val ASSET = "device_market_names.json"
    private const val CACHE_PREFS = "xpan_device_cache"
    private const val KEY_SIG = "sig"
    private const val KEY_NAME = "name"

    private val bg = Executors.newSingleThreadExecutor()

    private val OVERRIDES = mapOf(
        "V2454A" to "vivo X200 Ultra",
        "V2454DA" to "vivo X200 Ultra"
    )

    /** Direct synchronous override for known flagship model codes (works before JSON cache warms up). */
    fun overrideFor(model: String?): String? {
        val key = model?.trim()?.uppercase(Locale.ROOT) ?: return null
        return OVERRIDES[key]
    }

    /** True on vivo X200 Ultra (V2454A / V2454DA). */
    fun isVivoX200Ultra(model: String? = Build.MODEL): Boolean {
        val key = model?.trim()?.uppercase(Locale.ROOT) ?: return false
        return key == "V2454A" || key == "V2454DA"
    }

    @Volatile
    private var resolved: String? = null

    /** Read-only diagnostic snapshot of in-memory and SharedPreferences cache state. */
    fun cacheStatus(ctx: Context): String {
        val mem = if (resolved != null) "HIT('$resolved')" else "MISS"
        val disk = try {
            val sp = ctx.applicationContext.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
            val sigMatch = sp.getString(KEY_SIG, null) == buildSig()
            val saved = sp.getString(KEY_NAME, null)
            if (sigMatch && !saved.isNullOrBlank()) "HIT('$saved')"
            else if (!saved.isNullOrBlank()) "STALE('$saved')"
            else "EMPTY"
        } catch (t: Throwable) {
            "ERR(${t.javaClass.simpleName})"
        }
        return "mem=$mem, disk=$disk"
    }

    private fun buildSig(): String = "${Build.MODEL.orEmpty()}|${Build.FINGERPRINT.orEmpty()}"

    private fun fallbackName(): String {
        val model = Build.MODEL?.trim().orEmpty()
        overrideFor(model)?.let { return it }
        val brand = (Build.MANUFACTURER ?: Build.BRAND ?: "").trim()
        return when {
            brand.isNotEmpty() && model.isNotEmpty() -> "$brand $model"
            else -> model.ifEmpty { brand.ifEmpty { "Android" } }
        }
    }

    /** Load cached name from SharedPreferences if present, otherwise parse JSON asynchronously. */
    fun warmupAsync(ctx: Context) {
        val app = ctx.applicationContext
        val sig = buildSig()
        try {
            val sp = app.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
            if (sp.getString(KEY_SIG, null) == sig) {
                sp.getString(KEY_NAME, null)?.takeIf { it.isNotBlank() }?.let {
                    resolved = it
                    return
                }
            }
        } catch (_: Throwable) {
        }
        bg.execute {
            val name = computeAndCache(app, sig)
            resolved = name
        }
    }

    /** Non-blocking getter: returns cached/resolved name immediately, or manufacturer+model fallback while warming up. */
    fun resolve(ctx: Context? = null): String {
        overrideFor(Build.MODEL)?.let { return it }
        resolved?.let { return it }
        if (ctx != null) {
            val app = ctx.applicationContext
            val sig = buildSig()
            try {
                val sp = app.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
                if (sp.getString(KEY_SIG, null) == sig) {
                    sp.getString(KEY_NAME, null)?.takeIf { it.isNotBlank() }?.let {
                        resolved = it
                        return it
                    }
                }
            } catch (_: Throwable) {
            }
            warmupAsync(app)
        }
        return fallbackName()
    }

    private fun computeAndCache(app: Context, sig: String): String {
        val model = Build.MODEL?.trim().orEmpty()
        overrideFor(model)?.let { fixed ->
            try {
                app.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_SIG, sig)
                    .putString(KEY_NAME, fixed)
                    .apply()
            } catch (_: Throwable) {
            }
            return fixed
        }
        val brand = (Build.MANUFACTURER ?: Build.BRAND ?: "").trim()
        val found = if (model.isNotEmpty()) lookup(app, brand, model) else null
        val display = if (!found.isNullOrBlank()) {
            if (brand.isNotEmpty() && !found.lowercase(Locale.ROOT).startsWith(brand.lowercase(Locale.ROOT))) {
                "${brand.replaceFirstChar { it.titlecase(Locale.ROOT) }} $found"
            } else {
                found
            }
        } else {
            fallbackName()
        }
        try {
            app.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SIG, sig)
                .putString(KEY_NAME, display)
                .apply()
        } catch (_: Throwable) {
        }
        return display
    }

    private fun lookup(ctx: Context, brand: String, model: String): String? {
        return try {
            val raw = ctx.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(raw)
            val upperBrand = brand.uppercase(Locale.ROOT)
            val bucket = root.optJSONObject(upperBrand)
            if (bucket != null) {
                bucket.optString(model).takeIf { it.isNotBlank() }?.let { return it }
            }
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
