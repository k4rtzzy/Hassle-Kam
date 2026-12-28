package com.xpanmode.app

import android.hardware.camera2.CameraDevice
import android.hardware.camera2.params.OutputConfiguration
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Safe physical-camera output routing & failure blacklist (adapted from AGC's CameraRouting).
 * Tracks active OutputConfiguration bindings per CameraDevice so stale physical IDs are cleared
 * and failing physical lenses are blacklisted instead of causing repeated session crashes.
 */
object CameraRouting {
    data class Binding(val parentId: String, val physicalId: String)

    private val bindings = WeakHashMap<CameraDevice, Binding>()
    private val assigned = ArrayList<WeakReference<OutputConfiguration>>()
    private val failed = LinkedHashSet<String>()

    @Synchronized
    fun isBlacklisted(physicalId: String): Boolean = failed.contains(physicalId)

    @Synchronized
    fun markFailed(physicalId: String?) {
        if (!physicalId.isNullOrEmpty()) failed.add(physicalId)
    }

    @Synchronized
    fun clearFailed() {
        failed.clear()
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
