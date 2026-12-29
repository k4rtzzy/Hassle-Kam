package com.xpanmode.app

import android.app.Application

/**
 * Custom Application class that splits initialization cleanly by process name:
 * - Both main and :luna_fr processes install ExitReasonLogger (separate log files, no race).
 * - Only the main process runs camera CrashLoopGuard & resets camera/RAW/HQ/calibration state.
 */
class HassleKamApp : Application() {
    companion object {
        @Volatile
        var crashLoopDetected: Boolean = false
            private set

        fun consumeCrashLoopFlag(): Boolean {
            val v = crashLoopDetected
            crashLoopDetected = false
            return v
        }
    }

    override fun onCreate() {
        super.onCreate()
        val procName = Application.getProcessName() ?: packageName
        val isMainProcess = procName == packageName
        val suffix = if (isMainProcess) "" else "_luna_fr"

        ExitReasonLogger.configureLogFile(suffix)
        ExitReasonLogger.installUncaughtHandler(this)

        if (isMainProcess) {
            CameraRouting.init(this)
            if (CrashLoopGuard.onProcessStart(this)) {
                crashLoopDetected = true
                CameraRouting.clearFailed()
                LensCalibration.disableTemporarilyForSession()
                try {
                    val p = Prefs(this)
                    p.entryKey = null
                    p.saveRaw = false
                    p.hq = false
                    p.hqRaw = false
                } catch (_: Throwable) {
                }
            }
            DeviceMarketName.warmupAsync(this)
        }
    }
}
