package com.xpanmode.app

import android.content.Context
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.params.OutputConfiguration
import android.os.Build
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Safe physical-camera output routing & failure blacklist (adapted from AGC's CameraRouting).
 * Tracks active OutputConfiguration bindings per CameraDevice so stale physical IDs are cleared
 * and failing physical lenses are blacklisted (persisted per model+fingerprint) instead of causing
 * repeated session crashes.
 */
object CameraRouting {
    private const val PREFS_FILE = "xpan_camera_routing"
    private const val KEY_SIG = "sig"
    private const val KEY_FAILED = "failed_ids"

    data class Binding(val parentId: String, val physicalId: String)

    private val bindings = WeakHashMap<CameraDevice, Binding>()
    private val assigned = ArrayList<WeakReference<OutputConfiguration>>()
    private val failed = LinkedHashSet<String>()
    @Volatile private var appCtx: Context? = null

    private fun currentSig(): String = "${Build.MODEL.orEmpty()}|${Build.FINGERPRINT.orEmpty()}"

    /** Pure helper: returns true only when persisted blacklist matches the current firmware signature. */
    fun shouldLoadBlacklist(savedSig: String?, currentSig: String): Boolean =
        !savedSig.isNullOrBlank() && savedSig == currentSig

    @Synchronized
    fun init(ctx: Context) {
        val app = ctx.applicationContext
        appCtx = app
        try {
            val sp = app.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            val savedSig = sp.getString(KEY_SIG, null)
            val sig = currentSig()
            failed.clear()
            if (shouldLoadBlacklist(savedSig, sig)) {
                sp.getStringSet(KEY_FAILED, null)?.let { failed.addAll(it) }
            } else if (savedSig != null) {
                // Firmware/fingerprint changed — auto-reset stale blacklist
                sp.edit().putString(KEY_SIG, sig).remove(KEY_FAILED).apply()
            }
        } catch (_: Throwable) {
        }
    }

    private fun persistLocked() {
        val app = appCtx ?: return
        try {
            app.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SIG, currentSig())
                .putStringSet(KEY_FAILED, HashSet(failed))
                .apply()
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    fun isBlacklisted(physicalId: String): Boolean = failed.contains(physicalId)

    @Synchronized
    fun markFailed(physicalId: String?) {
        if (!physicalId.isNullOrEmpty() && failed.add(physicalId)) {
            persistLocked()
        }
    }

    @Synchronized
    fun clearFailed() {
        failed.clear()
        persistLocked()
    }

    @Synchronized
    fun failedLensIds(): List<String> = failed.toList()

    @Synchronized
    fun register(device: CameraDevice?, parentId: String, physicalId: String?) {
        if (device == null) return
        if (physicalId.isNullOrEmpty()) bindings.remove(device)
        else bindings[device] = Binding(parentId, physicalId)
    }

    @Synchronized
    fun unregister(device: CameraDevice?) {
        if (device != null) bindings.remove(device)
    }

    @Synchronized
    fun applyPhysicalId(cfg: OutputConfiguration, physicalId: String?) {
        // Prune dead references and detect whether this OutputConfiguration was previously bound.
        var wasAssigned = false
        val it = assigned.iterator()
        while (it.hasNext()) {
            val ref = it.next().get()
            if (ref == null) {
                it.remove()
            } else if (ref === cfg) {
                it.remove()
                wasAssigned = true
            }
        }
        if (!physicalId.isNullOrEmpty()) {
            cfg.setPhysicalCameraId(physicalId)
            assigned.add(WeakReference(cfg))
        } else if (wasAssigned) {
            cfg.setPhysicalCameraId(null)
        }
    }

    @Synchronized
    fun bindOutputs(device: CameraDevice?, outputs: List<OutputConfiguration>) {
        if (device == null) return
        val binding = bindings[device]
        try {
            for (cfg in outputs) {
                applyPhysicalId(cfg, binding?.physicalId)
            }
        } catch (e: RuntimeException) {
            markFailed(binding?.physicalId)
            throw e
        }
    }
}
