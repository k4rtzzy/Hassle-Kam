package com.xpanmode.app

import android.content.Context
import android.os.Handler
import android.os.Looper

/**
 * Protection against consecutive startup crashes (adapted from AGC's CrashLoopGuard).
 * If the process fails before staying alive for [STABLE_DELAY_MS] twice in a row,
 * [onProcessStart] returns true so the app can safely reset lens / HQ / RAW selections.
 */
object CrashLoopGuard {
    private const val PREFS_FILE = "xpan_crash_loop_guard"
    private const val KEY_PENDING = "pending"
    private const val KEY_COUNT = "count"
    const val LOOP_THRESHOLD = 2
    const val STABLE_DELAY_MS = 8_000L

    @Volatile
    private var started = false

    fun nextFailedCount(wasPending: Boolean, currentCount: Int): Int =
        if (wasPending) currentCount + 1 else 0

    fun onIntentionalRestart(ctx: Context?) {
        val app = ctx?.applicationContext ?: return
        try {
            app.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_PENDING, false)
                .putInt(KEY_COUNT, 0)
                .commit()
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    fun onProcessStart(ctx: Context?): Boolean {
        if (started || ctx == null) return false
        started = true
        return try {
            val sp = ctx.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            var count = nextFailedCount(sp.getBoolean(KEY_PENDING, false), sp.getInt(KEY_COUNT, 0))
            val triggered = count >= LOOP_THRESHOLD
            if (triggered) {
                ExitReasonLogger.recordEvent(
                    ctx,
                    "CrashLoopGuard: $count consecutive failed starts, resetting camera selection"
                )
                count = 0
            }
            sp.edit().putBoolean(KEY_PENDING, true).putInt(KEY_COUNT, count).commit()
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    sp.edit().putBoolean(KEY_PENDING, false).putInt(KEY_COUNT, 0).commit()
                } catch (_: Throwable) {
                }
            }, STABLE_DELAY_MS)
            triggered
        } catch (_: Throwable) {
            false
        }
    }
}
