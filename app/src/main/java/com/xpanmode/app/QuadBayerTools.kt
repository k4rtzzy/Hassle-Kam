package com.xpanmode.app

import android.content.Context
import android.graphics.ImageFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * Quad-Bayer 4x4 detector and remosaicer (adapted from AGC's QuadBayerDetector, QuadBayerRemosaic, QuadBayerProcessor).
 * Useful on modern high-MP Quad/Tetra/Nona-Bayer sensors (e.g. Vivo X200 Ultra).
 */
object QuadBayerTools {
    const val MODE_AUTO = -1
    const val MODE_OFF = 0
    const val MODE_FORCE = 1

    const val RESULT_INCONCLUSIVE = -1
    const val RESULT_BAYER = 0
    const val RESULT_QUAD = 1

    private const val PREFS_FILE = "xpan_mode"
    private const val KEY_MODE = "quad_bayer_mode"
    private const val MIN_RATIO = 3.0f
    private const val MAX_REMOSAIC_BYTES_HARD = 128L * 1024L * 1024L
    private const val MIN_FREE_RAM_HEADROOM = 192L * 1024L * 1024L

    @Volatile private var cachedVerdict = RESULT_INCONCLUSIVE
    @Volatile private var lastW = 0
    @Volatile private var lastH = 0
    @Volatile private var mode: Int = MODE_AUTO
    @Volatile var lastSkipReason: String = ""
        private set

    // Thread-local direct buffer so parallel DspPool workers never overwrite each other's frame.
    private class LocalBuf(var buf: ByteBuffer? = null, var cap: Int = 0)
    private val threadBuf = ThreadLocal.withInitial { LocalBuf() }

    @Volatile private var cachedSysAvailBytes: Long = -1L
    @Volatile private var cachedSysLowMem: Boolean = false

    /** Update cached system memory snapshot from ActivityManager (no GC, zero allocation pressure). */
    fun updateSystemMemoryHint(availBytes: Long, lowMemory: Boolean) {
        cachedSysAvailBytes = availBytes
        cachedSysLowMem = lowMemory
    }

    /**
     * Compute a safe remosaic buffer limit without choking on lazy ART GC under largeHeap.
     * When system RAM headroom is healthy (>= 1 GB free and !lowMemory), allows up to 96-128 MB
     * even if the Java heap hasn't been GC'd yet after a previous shot.
     */
    fun safeMaxBytes(ctx: Context? = null): Long {
        if (ctx != null) {
            try {
                val am = ctx.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
                if (am != null) {
                    val mi = android.app.ActivityManager.MemoryInfo()
                    am.getMemoryInfo(mi)
                    updateSystemMemoryHint(mi.availMem, mi.lowMemory)
                }
            } catch (_: Throwable) {
            }
        }
        val rt = Runtime.getRuntime()
        val maxMem = rt.maxMemory()
        val freeHeadroom = maxMem - (rt.totalMemory() - rt.freeMemory())
        if (freeHeadroom > MIN_FREE_RAM_HEADROOM) {
            return MAX_REMOSAIC_BYTES_HARD
        }
        val sysAvail = cachedSysAvailBytes
        if (sysAvail >= 1024L * 1024L * 1024L && !cachedSysLowMem) {
            return (maxMem / 4L).coerceIn(64L * 1024L * 1024L, MAX_REMOSAIC_BYTES_HARD)
        }
        // Conservative cap when system RAM is genuinely tight or unknown.
        return (freeHeadroom / 3L).coerceIn(16L * 1024L * 1024L, 64L * 1024L * 1024L)
    }

    private fun acquireBuffer(neededBytes: Int): ByteBuffer? {
        val limit = safeMaxBytes()
        if (neededBytes <= 0 || neededBytes.toLong() > limit) {
            lastSkipReason = "Skipped remosaic: ${neededBytes / (1024 * 1024)}MB > safe limit ${limit / (1024 * 1024)}MB"
            return null
        }
        val holder = threadBuf.get() ?: LocalBuf().also { threadBuf.set(it) }
        val cur = holder.buf
        if (cur != null && holder.cap >= neededBytes) {
            cur.clear()
            cur.limit(neededBytes)
            return cur
        }
        return try {
            val fresh = ByteBuffer.allocateDirect(neededBytes).order(ByteOrder.nativeOrder())
            holder.buf = fresh
            holder.cap = neededBytes
            fresh
        } catch (_: OutOfMemoryError) {
            holder.buf = null
            holder.cap = 0
            lastSkipReason = "Skipped remosaic: OutOfMemoryError (${neededBytes / (1024 * 1024)}MB)"
            null
        }
    }

    fun releaseBuffer() {
        threadBuf.get()?.let {
            it.buf = null
            it.cap = 0
        }
        threadBuf.remove()
    }

    fun init(ctx: Context) {
        mode = ctx.applicationContext
            .getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            .getInt(KEY_MODE, MODE_AUTO)
    }

    fun getMode(ctx: Context? = null): Int {
        if (ctx != null) init(ctx)
        return mode
    }

    fun setMode(ctx: Context, newMode: Int) {
        mode = newMode.coerceIn(MODE_AUTO, MODE_FORCE)
        ctx.applicationContext
            .getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_MODE, mode)
            .apply()
    }

    fun modeLabel(m: Int = mode): String = when (m) {
        MODE_OFF -> "Off"
        MODE_FORCE -> "Force"
        else -> "Auto"
    }

    fun resetCache() {
        cachedVerdict = RESULT_INCONCLUSIVE
        lastW = 0
        lastH = 0
    }

    fun resolveActive(detected: Int): Boolean = when (mode) {
        MODE_OFF -> false
        MODE_FORCE -> true
        else -> detected == RESULT_QUAD
    }

    /** Detect 4x4 Quad-Bayer vs 2x2 Bayer without touching cached verdict, lastSkipReason, or ThreadLocal buffers. */
    fun detectIsolated(buf: ByteBuffer?, w: Int, h: Int, imageFormat: Int, rowStride: Int): Int {
        if (buf == null || w < 16 || h < 16) return RESULT_INCONCLUSIVE
        return try {
            if (imageFormat == ImageFormat.RAW_SENSOR) {
                detectRaw16(buf.duplicate().order(buf.order()), w, h, rowStride / 2)
            } else {
                detectRaw10(buf.duplicate(), w, h, rowStride)
            }
        } catch (_: Throwable) {
            RESULT_INCONCLUSIVE
        }
    }

    /** Detect whether a RAW16 / RAW10 buffer uses 4x4 Quad-Bayer or 2x2 Bayer layout. */
    fun detect(buf: ByteBuffer?, w: Int, h: Int, imageFormat: Int, rowStride: Int): Int {
        if (buf == null || w < 16 || h < 16) return RESULT_INCONCLUSIVE
        if (lastW == w && lastH == h && cachedVerdict != RESULT_INCONCLUSIVE) return cachedVerdict
        val verdict = try {
            if (imageFormat == ImageFormat.RAW_SENSOR) {
                detectRaw16(buf.duplicate().order(buf.order()), w, h, rowStride / 2)
            } else {
                detectRaw10(buf.duplicate(), w, h, rowStride)
            }
        } catch (_: Throwable) {
            RESULT_INCONCLUSIVE
        }
        if (verdict != RESULT_INCONCLUSIVE) {
            cachedVerdict = verdict
            lastW = w
            lastH = h
        }
        return verdict
    }

    /** Process a RAW buffer: auto-detects Quad-Bayer (or uses forced mode) and remosaics to 2x2 Bayer. */
    fun processIfNeeded(buf: ByteBuffer, w: Int, h: Int, imageFormat: Int, rowStride: Int): ByteBuffer {
        if (mode == MODE_OFF || w < 16 || h < 16) return buf
        val detected = detect(buf, w, h, imageFormat, rowStride)
        if (!resolveActive(detected)) return buf
        return try {
            remosaic(buf, w, h, imageFormat, rowStride)
        } catch (_: Throwable) {
            buf
        }
    }

    fun remosaic(buf: ByteBuffer, w: Int, h: Int, imageFormat: Int, rowStride: Int): ByteBuffer {
        val needed = rowStride.toLong() * h.toLong()
        if (needed <= 0L || needed > Int.MAX_VALUE.toLong()) {
            lastSkipReason = "Skipped remosaic: invalid buffer size"
            return buf
        }
        val order = buf.order()
        val out = acquireBuffer(needed.toInt()) ?: return buf
        return try {
            out.order(order)
            val src = buf.duplicate().order(order)
            if (imageFormat == ImageFormat.RAW_SENSOR) {
                remosaicRaw16(src, out, w, h, rowStride / 2)
            } else {
                remosaicRaw10(src, out, w, h, rowStride)
            }
            out.rewind()
            lastSkipReason = ""
            out
        } catch (t: Throwable) {
            lastSkipReason = "Skipped remosaic: ${t.message ?: t.javaClass.simpleName}"
            buf
        }
    }

    private fun detectRaw16(buf: ByteBuffer, w: Int, h: Int, shortStride: Int): Int {
        val sb = buf.asShortBuffer()
        val bw = w / 4
        val bh = h / 4
        val total = bw.toLong() * bh.toLong()
        val step = max(1L, total / 8192L)
        val sum = DoubleArray(16)
        val cnt = LongArray(16)
        var idx = 0L
        while (idx < total) {
            val bx = (idx % bw).toInt() * 4
            val by = (idx / bw).toInt() * 4
            for (y in 0..3) {
                val ro = (by + y) * shortStride + bx
                for (x in 0..3) {
                    val p = y * 4 + x
                    sum[p] += (sb.get(ro + x).toInt() and 0xFFFF).toDouble()
                    cnt[p]++
                }
            }
            idx += step
        }
        return evaluateStats(sum, cnt)
    }

    private fun detectRaw10(buf: ByteBuffer, w: Int, h: Int, byteStride: Int): Int {
        val bw = w / 4
        val bh = h / 4
        val total = bw.toLong() * bh.toLong()
        val step = max(1L, total / 8192L)
        val sum = DoubleArray(16)
        val cnt = LongArray(16)
        var idx = 0L
        while (idx < total) {
            val bx = (idx % bw).toInt() * 4
            val by = (idx / bw).toInt() * 4
            val xOff = (bx / 4) * 5
            for (y in 0..3) {
                val ro = (by + y) * byteStride + xOff
                for (x in 0..3) {
                    val p = y * 4 + x
                    sum[p] += (buf.get(ro + x).toInt() and 0xFF).toDouble()
                    cnt[p]++
                }
            }
            idx += step
        }
        return evaluateStats(sum, cnt)
    }

    private fun evaluateStats(sum: DoubleArray, cnt: LongArray): Int {
        val avg = DoubleArray(16)
        var total = 0.0
        for (i in 0 until 16) {
            if (cnt[i] == 0L) return RESULT_INCONCLUSIVE
            avg[i] = sum[i] / cnt[i]
            total += avg[i]
        }
        val mean = total / 16.0
        if (mean <= 1.0) return RESULT_INCONCLUSIVE
        val bayerSpread = groupSpread(avg, quad = false) / mean
        val quadSpread = groupSpread(avg, quad = true) / mean
        val hi = max(bayerSpread, quadSpread)
        val lo = minOf(bayerSpread, quadSpread)
        return if (hi >= lo * MIN_RATIO) {
            if (quadSpread > bayerSpread) RESULT_QUAD else RESULT_BAYER
        } else {
            RESULT_INCONCLUSIVE
        }
    }

    private fun groupSpread(avg: DoubleArray, quad: Boolean): Double {
        val grp = DoubleArray(4)
        for (y in 0..3) {
            for (x in 0..3) {
                val g = (if (quad) y / 2 else y % 2) * 2 + (if (quad) x / 2 else x % 2)
                grp[g] += avg[y * 4 + x]
            }
        }
        var minV = Double.MAX_VALUE
        var maxV = -Double.MAX_VALUE
        for (i in 0..3) {
            val v = grp[i] / 4.0
            if (v < minV) minV = v
            if (v > maxV) maxV = v
        }
        return maxV - minV
    }

    private fun remosaicRaw16(srcBuf: ByteBuffer, dstBuf: ByteBuffer, w: Int, h: Int, shortStride: Int) {
        val src = srcBuf.asShortBuffer()
        val dst = dstBuf.asShortBuffer()
        val bw = w / 4
        val bh = h / 4
        for (by in 0 until bh) {
            val y0 = by * 4
            val r0 = y0 * shortStride
            val r1 = (y0 + 1) * shortStride
            val r2 = (y0 + 2) * shortStride
            val r3 = (y0 + 3) * shortStride
            for (bx in 0 until bw) {
                val x0 = bx * 4
                val p00 = src.get(r0 + x0).toInt() and 0xFFFF
                val p01 = src.get(r0 + x0 + 1).toInt() and 0xFFFF
                val p02 = src.get(r0 + x0 + 2).toInt() and 0xFFFF
                val p03 = src.get(r0 + x0 + 3).toInt() and 0xFFFF
                val p10 = src.get(r1 + x0).toInt() and 0xFFFF
                val p11 = src.get(r1 + x0 + 1).toInt() and 0xFFFF
                val p12 = src.get(r1 + x0 + 2).toInt() and 0xFFFF
                val p20 = src.get(r2 + x0).toInt() and 0xFFFF
                val p21 = src.get(r2 + x0 + 1).toInt() and 0xFFFF
                val p22 = src.get(r2 + x0 + 2).toInt() and 0xFFFF
                val p23 = src.get(r2 + x0 + 3).toInt() and 0xFFFF
                val p30 = src.get(r3 + x0).toInt() and 0xFFFF
                val p32 = src.get(r3 + x0 + 2).toInt() and 0xFFFF
                val p33 = src.get(r3 + x0 + 3).toInt() and 0xFFFF

                val gA = ((p02 + p20 + 1) ushr 1).toShort()
                dst.put(r0 + x0, p00.toShort())
                dst.put(r0 + x0 + 1, gA)
                dst.put(r0 + x0 + 2, p01.toShort())
                dst.put(r0 + x0 + 3, p03.toShort())

                dst.put(r1 + x0, gA)
                dst.put(r1 + x0 + 1, p22.toShort())
                dst.put(r1 + x0 + 2, p12.toShort())
                dst.put(r1 + x0 + 3, p23.toShort())

                dst.put(r2 + x0, p10.toShort())
                dst.put(r2 + x0 + 1, p21.toShort())
                dst.put(r2 + x0 + 2, p11.toShort())
                dst.put(r2 + x0 + 3, ((p12 + p30 + 1) ushr 1).toShort())

                dst.put(r3 + x0, p30.toShort())
                dst.put(r3 + x0 + 1, p32.toShort())
                dst.put(r3 + x0 + 2, ((p21 + p03 + 1) ushr 1).toShort())
                dst.put(r3 + x0 + 3, p33.toShort())
            }
        }
    }

    private fun remosaicRaw10(src: ByteBuffer, dst: ByteBuffer, w: Int, h: Int, stride: Int) {
        val bw = w / 4
        val bh = h / 4
        val p = IntArray(16)
        for (by in 0 until bh) {
            val y0 = by * 4
            val r0 = y0 * stride
            val r1 = (y0 + 1) * stride
            val r2 = (y0 + 2) * stride
            val r3 = (y0 + 3) * stride
            for (bx in 0 until bw) {
                val xOff = bx * 5
                unpack4(src, r0 + xOff, p, 0)
                unpack4(src, r1 + xOff, p, 4)
                unpack4(src, r2 + xOff, p, 8)
                unpack4(src, r3 + xOff, p, 12)

                val gA = (p[2] + p[8] + 1) ushr 1
                pack4(dst, r0 + xOff, p[0], gA, p[1], p[3])
                pack4(dst, r1 + xOff, gA, p[10], p[6], p[11])
                pack4(dst, r2 + xOff, p[4], p[9], p[5], (p[6] + p[12] + 1) ushr 1)
                pack4(dst, r3 + xOff, p[12], p[14], (p[9] + p[3] + 1) ushr 1, p[15])
            }
        }
    }

    private fun unpack4(buf: ByteBuffer, off: Int, out: IntArray, dstIdx: Int) {
        val b0 = buf.get(off).toInt() and 0xFF
        val b1 = buf.get(off + 1).toInt() and 0xFF
        val b2 = buf.get(off + 2).toInt() and 0xFF
        val b3 = buf.get(off + 3).toInt() and 0xFF
        val lsb = buf.get(off + 4).toInt() and 0xFF
        out[dstIdx] = (b0 shl 2) or (lsb and 3)
        out[dstIdx + 1] = (b1 shl 2) or ((lsb ushr 2) and 3)
        out[dstIdx + 2] = (b2 shl 2) or ((lsb ushr 4) and 3)
        out[dstIdx + 3] = (b3 shl 2) or ((lsb ushr 6) and 3)
    }

    private fun pack4(buf: ByteBuffer, off: Int, v0: Int, v1: Int, v2: Int, v3: Int) {
        buf.put(off, (v0 ushr 2).toByte())
        buf.put(off + 1, (v1 ushr 2).toByte())
        buf.put(off + 2, (v2 ushr 2).toByte())
        buf.put(off + 3, (v3 ushr 2).toByte())
        buf.put(
            off + 4,
            ((v0 and 3) or ((v1 and 3) shl 2) or ((v2 and 3) shl 4) or ((v3 and 3) shl 6)).toByte()
        )
    }
}
