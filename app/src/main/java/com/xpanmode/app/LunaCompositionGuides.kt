package com.xpanmode.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Trạng thái các khung bố cục đang bật đồng thời trên kính ngắm Camera mặc định.
 * Cho phép bật cùng lúc nhiều khung (vd: Cơ bản 1/3 + Đóng khung + Tỷ lệ vàng).
 */
internal data class CompGuideState(
    var showBasicGrid: Boolean = false,
    var showSquare: Boolean = false,
    var showFraming: Boolean = false,
    var framingScale: Float = 0.78f, // 0.45f .. 0.92f
    var showGolden: Boolean = false,
    var goldenVariant: Int = 0       // 0..7 (4 góc × ngang/dọc)
) {
    fun anyActive(): Boolean = showBasicGrid || showSquare || showFraming || showGolden
    fun activeCount(): Int =
        (if (showBasicGrid) 1 else 0) +
        (if (showSquare) 1 else 0) +
        (if (showFraming) 1 else 0) +
        (if (showGolden) 1 else 0)
    fun copyState(): CompGuideState = copy()
}

/**
 * Bộ vẽ các khung bố cục chuẩn xác 100% theo tọa độ kính ngắm hiện hành (4:3, 1:1, 9:16, Full, Khung phim).
 * Dùng 2 lớp nét (bóng tối mảnh + lõi trắng trong suốt dịu) để rõ nét trên cả nền sáng lẫn nền tối.
 */
internal object LunaCompGuideRenderer {

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = 0x10000000
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = 0x5CFFFFFF
    }
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = 0x70FFFFFF
    }

    fun drawGuides(
        c: Canvas,
        w: Float,
        h: Float,
        state: CompGuideState,
        aspect: XiaomiPhotoAspect,
        density: Float
    ) {
        if (!state.anyActive() || w <= 8f || h <= 8f) return
        c.save()
        c.clipRect(0f, 0f, w, h)

        // Nét siêu mảnh, trong suốt dịu mắt cho toàn bộ các khung bố cục (1/3, Vuông, Đóng khung, Tỷ lệ vàng)
        val baseStroke = (0.45f * density).coerceAtLeast(0.85f)
        shadowPaint.strokeWidth = baseStroke * 1.40f
        linePaint.strokeWidth = baseStroke
        accentPaint.strokeWidth = (0.72f * density).coerceAtLeast(1.0f)

        // 1. Khung cơ bản (1/3 — lưới 3×3)
        if (state.showBasicGrid) {
            val x1 = w / 3f; val x2 = w * 2f / 3f
            val y1 = h / 3f; val y2 = h * 2f / 3f
            drawStrokedLine(c, x1, 0f, x1, h)
            drawStrokedLine(c, x2, 0f, x2, h)
            drawStrokedLine(c, 0f, y1, w, y1)
            drawStrokedLine(c, 0f, y2, w, y2)
        }

        // 2. Khung vuông (1:1 chính giữa kính ngắm)
        if (state.showSquare) {
            val side = min(w, h) * 0.96f
            val l = (w - side) * 0.5f
            val t = (h - side) * 0.5f
            drawStrokedRect(c, l, t, l + side, t + side)
        }

        // 3. Đóng khung (tự thích ứng hình dạng theo từng tỷ lệ: 4:3, 1:1, 9:16, Full, Khung phim + chỉnh độ to nhỏ)
        if (state.showFraming) {
            val sc = state.framingScale.coerceIn(0.45f, 0.92f)
            val fw: Float
            val fh: Float
            if (aspect == XiaomiPhotoAspect.RATIO_1_1) {
                val side = min(w, h) * sc
                fw = side; fh = side
            } else {
                fw = w * sc
                fh = h * sc
            }
            val l = (w - fw) * 0.5f
            val t = (h - fh) * 0.5f
            val r = l + fw
            val b = t + fh
            // 4 cạnh thanh mảnh phong cách Leica khung trong khung (giống mẫu 27507.jpg)
            val gap = (min(fw, fh) * 0.04f).coerceIn(4f * density, 14f * density)
            drawStrokedLine(c, l + gap, t, r - gap, t, bold = true)
            drawStrokedLine(c, l + gap, b, r - gap, b, bold = true)
            drawStrokedLine(c, l, t + gap, l, b - gap, bold = true)
            drawStrokedLine(c, r, t + gap, r, b - gap, bold = true)
        }

        // 4. Tỷ lệ vàng (Xoắn ốc Fibonacci + các ô vuông chia tỷ lệ vàng, 8 hướng xoay/lật)
        if (state.showGolden) {
            val inset = 2f * density
            drawGoldenSpiral(
                c = c,
                bounds = RectF(inset, inset, w - inset, h - inset),
                variant = state.goldenVariant,
                strokePx = baseStroke,
                drawSubdivisions = true
            )
        }

        c.restore()
    }

    private fun drawStrokedLine(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, bold: Boolean = false) {
        c.drawLine(x0, y0, x1, y1, shadowPaint)
        c.drawLine(x0, y0, x1, y1, if (bold) accentPaint else linePaint)
    }

    private fun drawStrokedRect(c: Canvas, l: Float, t: Float, r: Float, b: Float) {
        c.drawRect(l, t, r, b, shadowPaint)
        c.drawRect(l, t, r, b, linePaint)
    }

    /**
     * Vẽ đường xoắn ốc tỷ lệ vàng Fibonacci chuẩn toán học (8 hướng: 0..3 ngang/chuẩn 4 góc, 4..7 xoay dọc 4 góc).
     * Dùng chung cho cả kính ngắm chính và icon xem trước trong pop-up.
     */
    fun drawGoldenSpiral(
        c: Canvas,
        bounds: RectF,
        variant: Int,
        strokePx: Float,
        drawSubdivisions: Boolean = true,
        colorOverride: Int? = null
    ) {
        val bw = bounds.width()
        val bh = bounds.height()
        if (bw <= 4f || bh <= 4f) return

        val phi = 1.6180339887f
        val v = ((variant % 8) + 8) % 8
        // 0..3: 4 góc theo chiều DÀI khung ngắm; 4..7: 4 góc xoay 90° theo chiều NGANG/NGẮN khung ngắm.
        // Luôn dựng hình chữ nhật vàng chuẩn toán học (tỉ lệ đúng φ = 1.618 : 1) căn giữa trong `bounds`
        // để mọi cung xoắn ốc đều là cung tròn 1/4 hoàn hảo, KHÔNG BAO GIỜ bị kéo dẹt hay méo ở mọi tỷ lệ!
        val isPortraitBounds = (bh > bw)
        val swapOrientation = if (isPortraitBounds) (v < 4) else (v >= 4)
        val flipH = (v % 4 == 1 || v % 4 == 2)
        val flipV = (v % 4 == 2 || v % 4 == 3)

        c.save()
        c.clipRect(bounds)
        c.translate(bounds.centerX(), bounds.centerY())
        if (flipH) c.scale(-1f, 1f)
        if (flipV) c.scale(1f, -1f)

        val availW: Float
        val availH: Float
        if (swapOrientation) {
            c.rotate(90f)
            availW = bh
            availH = bw
        } else {
            availW = bw
            availH = bh
        }

        // Khóa đúng tỉ lệ vàng φ = 1.618 : 1 vừa khít bên trong vùng khả dụng (availW × availH)
        val workW: Float
        val workH: Float
        if (availW / availH > phi) {
            workH = availH
            workW = availH * phi
        } else {
            workW = availW
            workH = availW / phi
        }

        var left = -workW * 0.5f
        var top = -workH * 0.5f
        var right = workW * 0.5f
        var bottom = workH * 0.5f

        val spiralPath = Path()
        val gridPath = Path()
        val arcRect = RectF()

        // 4 hướng xoay vòng cắt ô vuông: 0=Trái, 1=Trên, 2=Phải, 3=Dưới
        for (step in 0 until 7) {
            val rw = right - left
            val rh = bottom - top
            if (rw < 2f || rh < 2f) break
            val dir = step % 4
            when (dir) {
                0 -> { // Cắt phần bên TRÁI (rộng = rw / phi) -> cung từ (left, bottom) lên (left+sqW, top)
                    val sqW = rw / phi
                    val splitX = left + sqW
                    if (drawSubdivisions) {
                        gridPath.moveTo(splitX, top); gridPath.lineTo(splitX, bottom)
                    }
                    arcRect.set(left, top, left + sqW * 2f, top + rh * 2f)
                    if (step == 0) spiralPath.moveTo(left, bottom)
                    spiralPath.arcTo(arcRect, 180f, 90f, false)
                    left = splitX
                }
                1 -> { // Cắt phần bên TRÊN (cao = rh / phi) -> cung từ (left, top) sang (right, top+sqH)
                    val sqH = rh / phi
                    val splitY = top + sqH
                    if (drawSubdivisions) {
                        gridPath.moveTo(left, splitY); gridPath.lineTo(right, splitY)
                    }
                    arcRect.set(left - rw, top, right, top + sqH * 2f)
                    spiralPath.arcTo(arcRect, 270f, 90f, false)
                    top = splitY
                }
                2 -> { // Cắt phần bên PHẢI (rộng = rw / phi) -> cung từ (right, top) xuống (right-sqW, bottom)
                    val sqW = rw / phi
                    val splitX = right - sqW
                    if (drawSubdivisions) {
                        gridPath.moveTo(splitX, top); gridPath.lineTo(splitX, bottom)
                    }
                    arcRect.set(right - sqW * 2f, top - rh, right, bottom)
                    spiralPath.arcTo(arcRect, 0f, 90f, false)
                    right = splitX
                }
                else -> { // Cắt phần bên DƯỚI (cao = rh / phi) -> cung từ (right, bottom) lên (left, bottom-sqH)
                    val sqH = rh / phi
                    val splitY = bottom - sqH
                    if (drawSubdivisions) {
                        gridPath.moveTo(left, splitY); gridPath.lineTo(right, splitY)
                    }
                    arcRect.set(left, bottom - sqH * 2f, left + rw * 2f, bottom)
                    spiralPath.arcTo(arcRect, 90f, 90f, false)
                    bottom = splitY
                }
            }
        }

        val shP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = strokePx * 1.40f
            color = 0x10000000
        }
        val mainP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = strokePx * 1.05f
            color = colorOverride ?: 0x66FFFFFF
        }
        val subP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (strokePx * 0.75f).coerceAtLeast(0.75f)
            color = colorOverride?.let { (it and 0x00FFFFFF) or 0x36000000 } ?: 0x32FFFFFF
        }

        if (drawSubdivisions) {
            // Viền mảnh bao hình chữ nhật vàng + các đường chia ô vuông
            c.drawRect(-workW * 0.5f, -workH * 0.5f, workW * 0.5f, workH * 0.5f, subP)
            c.drawPath(gridPath, subP)
        }
        if (colorOverride == null) c.drawPath(spiralPath, shP)
        c.drawPath(spiralPath, mainP)
        c.restore()
    }
}

/**
 * Nút gọn "Cài đặt nhanh" nằm cố định ngay dưới nút chụp ảnh.
 * Không di chuyển hay xoay khi cầm ngang/dọc.
 */
internal class CompGuideButtonView(ctx: Context) : LinearLayout(ctx) {

    var onClick: (() -> Unit)? = null

    private val dn = resources.displayMetrics.density
    private fun dp(v: Float) = (v * dn).toInt()
    private fun dpf(v: Float) = v * dn

    private val iconView: View
    private val labelTv: TextView
    private val activeDot: View

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(11f), dp(5.5f), dp(12f), dp(5.5f))
        background = GradientDrawable().apply {
            cornerRadius = dpf(999f)
            setColor(0x66161619)
            setStroke(dp(1f).coerceAtLeast(1), 0x26FFFFFF)
        }

        // Biểu tượng 2 thanh trượt cài đặt nhanh tối giản sắc nét
        iconView = object : View(ctx) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeWidth = dpf(1.35f)
                color = 0xE8FFFFFF.toInt()
            }
            private val dotP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.WHITE
            }
            override fun onDraw(c: Canvas) {
                val w = width.toFloat(); val h = height.toFloat()
                val pad = dpf(1.5f)
                val y1 = h * 0.30f
                val y2 = h * 0.70f
                c.drawLine(pad, y1, w - pad, y1, p)
                c.drawLine(pad, y2, w - pad, y2, p)
                c.drawCircle(w * 0.36f, y1, dpf(2.1f), dotP)
                c.drawCircle(w * 0.66f, y2, dpf(2.1f), dotP)
            }
        }
        labelTv = TextView(ctx).apply {
            text = tr("Cài đặt nhanh")
            textSize = 11.2f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(0xE8FFFFFF.toInt())
        }
        activeDot = View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(XiaomiCamStyle.LEICA_RED)
            }
            visibility = GONE
        }

        addView(iconView, LayoutParams(dp(14f), dp(14f)).apply { marginEnd = dp(6f) })
        addView(labelTv)
        addView(activeDot, LayoutParams(dp(5.5f), dp(5.5f)).apply { marginStart = dp(6f) })

        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onClick?.invoke()
        }
    }

    fun updateVisualState(popupOpen: Boolean, activeCount: Int) {
        activeDot.visibility = if (activeCount > 0) VISIBLE else GONE
        val bg = background as? GradientDrawable ?: return
        when {
            popupOpen -> {
                bg.setColor(0xCC1E1E22.toInt())
                bg.setStroke(dp(1.2f).coerceAtLeast(1), XiaomiCamStyle.LEICA_RED_SOFT)
                labelTv.setTextColor(Color.WHITE)
            }
            activeCount > 0 -> {
                bg.setColor(0x991A1A1E.toInt())
                bg.setStroke(dp(1.1f).coerceAtLeast(1), 0x55FFFFFF)
                labelTv.setTextColor(Color.WHITE)
            }
            else -> {
                bg.setColor(0x66161619)
                bg.setStroke(dp(1f).coerceAtLeast(1), 0x26FFFFFF)
                labelTv.setTextColor(0xE8FFFFFF.toInt())
            }
        }
    }
}

/**
 * Khung cuộn ngang có hiệu ứng làm mờ nhẹ 2 mép trái/phải (edge blur fade)
 * để các icon khi cuộn chạm viền pop-up không bao giờ bị cắt cụt thô.
 */
private class EdgeFadeScrollBox(ctx: Context, private val fadeBgColor: Int) : FrameLayout(ctx) {
    val scrollView = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
    }
    private val dn = resources.displayMetrics.density
    private val fadeW = 24f * dn
    private val leftFadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rightFadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastW = 0

    init {
        addView(scrollView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setWillNotDraw(false)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val w = width
        val h = height.toFloat()
        if (w <= 0 || h <= 0f) return
        if (w != lastW) {
            lastW = w
            val trans = fadeBgColor and 0x00FFFFFF
            leftFadePaint.shader = LinearGradient(0f, 0f, fadeW, 0f, fadeBgColor, trans, Shader.TileMode.CLAMP)
            rightFadePaint.shader = LinearGradient(w - fadeW, 0f, w.toFloat(), 0f, trans, fadeBgColor, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, fadeW, h, leftFadePaint)
        canvas.drawRect(w - fadeW, 0f, w.toFloat(), h, rightFadePaint)
    }
}

/**
 * Pop-up "Cài đặt nhanh" cố định ngay phía trên nút dưới nút chụp, gồm 3 tab chuyển mượt:
 * - Tab 0 (`Khung`): Cơ bản 1/3, Khung vuông, Đóng khung (+ thanh cỡ khung), Tỷ lệ vàng (+ 8 hướng).
 * - Tab 1 (`Cạnh ảo`): Bật/tắt chỉ báo Camera Control giả lập + chỉnh nhanh thời gian giữ yên (0.5s / 1s / 2s).
 * - Tab 2 (`Nút chụp`): Xem trước trực tiếp 6 kiểu nút chụp (Mặc định, Đỏ, Bạc, Xám, Trắng, Đen) và đổi tức thì.
 */
internal class CompGuidePopupView(
    ctx: Context,
    initialState: CompGuideState,
    initialEdgeEnabled: Boolean,
    initialEdgeHoldMs: Int,
    initialShutterStyle: Int
) : LinearLayout(ctx) {

    var onStateChanged: ((CompGuideState) -> Unit)? = null
    var onEdgeShutterChanged: ((Boolean) -> Unit)? = null
    var onEdgeHoldMsChanged: ((Int) -> Unit)? = null
    var onShutterStyleChanged: ((Int) -> Unit)? = null
    var onClose: (() -> Unit)? = null

    private val dn = resources.displayMetrics.density
    private fun dp(v: Float) = (v * dn).toInt()
    private fun dpf(v: Float) = v * dn
    private val ease = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val panelBgColor = 0xEE161619.toInt()

    private val state = initialState.copyState()
    private var edgeEnabled = initialEdgeEnabled
    private var edgeHoldMs = initialEdgeHoldMs
    private var shutterStyle = initialShutterStyle
    private var activeTab = 0 // 0=Khung, 1=Cạnh ảo, 2=Nút chụp

    private var expandedSubPanel = when {
        state.showGolden -> 2
        state.showFraming -> 1
        else -> 0
    }

    private val tabViews = ArrayList<Pair<Int, TextView>>()
    private lateinit var resetBtn: TextView
    private lateinit var pagesHost: FrameLayout
    private lateinit var pageFrames: LinearLayout
    private lateinit var pageEdge: LinearLayout
    private lateinit var pageShutter: LinearLayout

    // Tab 0 (Khung)
    private lateinit var basicCard: LinearLayout
    private lateinit var squareCard: LinearLayout
    private lateinit var framingCard: LinearLayout
    private lateinit var goldenCard: LinearLayout
    private lateinit var framingSubRow: LinearLayout
    private lateinit var framingScaleTv: TextView
    private lateinit var goldenSubBox: EdgeFadeScrollBox
    private val goldenChips = ArrayList<Pair<Int, FrameLayout>>()

    // Tab 1 (Cạnh ảo)
    private lateinit var edgeSwitchPill: FrameLayout
    private lateinit var edgeSwitchKnob: View
    private val edgeHoldChips = ArrayList<Pair<Int, TextView>>()

    // Tab 2 (Nút chụp)
    private val shutterCards = ArrayList<Pair<Int, Pair<FrameLayout, TextView>>>()

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dpf(22f)
            setColor(panelBgColor)
            setStroke(dp(1f).coerceAtLeast(1), 0x24FFFFFF)
        }
        setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        elevation = dpf(12f)

        buildHeaderTabs()
        pagesHost = FrameLayout(context)
        buildFramesPage()
        buildEdgePage()
        buildShutterPage()
        pagesHost.addView(pageFrames, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        pagesHost.addView(pageEdge, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        pagesHost.addView(pageShutter, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(pagesHost, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        syncFramesUi(animateSub = false)
        syncEdgeUi(animate = false)
        syncShutterUi()
        switchTab(0, animate = false)
    }

    private fun emitState() {
        onStateChanged?.invoke(state.copyState())
    }

    private fun buildHeaderTabs() {
        val hdr = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(9f))
        }

        val tabWrap = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dpf(999f)
                setColor(0x18FFFFFF)
            }
            setPadding(dp(2.5f), dp(2.5f), dp(2.5f), dp(2.5f))
        }
        val tabs = listOf(0 to tr("Khung"), 1 to tr("Cạnh ảo"), 2 to tr("Nút chụp"))
        for ((idx, label) in tabs) {
            val tv = TextView(context).apply {
                text = label
                textSize = 11.2f
                gravity = Gravity.CENTER
                setPadding(dp(11f), dp(5f), dp(11f), dp(5f))
                setOnClickListener {
                    if (activeTab != idx) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        switchTab(idx, animate = true)
                    }
                }
            }
            tabViews.add(idx to tv)
            tabWrap.addView(tv)
        }

        resetBtn = TextView(context).apply {
            text = tr("Tắt hết")
            textSize = 10.5f
            setTextColor(0xCCFFFFFF.toInt())
            setPadding(dp(8.5f), dp(4f), dp(8.5f), dp(4f))
            background = GradientDrawable().apply {
                cornerRadius = dpf(999f)
                setColor(0x1EFFFFFF)
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                state.showBasicGrid = false
                state.showSquare = false
                state.showFraming = false
                state.showGolden = false
                expandedSubPanel = 0
                syncFramesUi(animateSub = true)
                emitState()
            }
        }

        val closeTv = TextView(context).apply {
            text = "✕"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xE0FFFFFF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x1EFFFFFF)
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClose?.invoke()
            }
        }

        hdr.addView(tabWrap, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        hdr.addView(View(context), LayoutParams(0, 1, 1f))
        hdr.addView(resetBtn, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(6f)
        })
        hdr.addView(closeTv, LayoutParams(dp(26f), dp(26f)))
        addView(hdr, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun switchTab(newTab: Int, animate: Boolean) {
        val dir = if (newTab >= activeTab) 1f else -1f
        activeTab = newTab
        for ((idx, tv) in tabViews) {
            val sel = (idx == activeTab)
            tv.background = GradientDrawable().apply {
                cornerRadius = dpf(999f)
                setColor(if (sel) 0x38FFFFFF else Color.TRANSPARENT)
            }
            tv.setTextColor(if (sel) Color.WHITE else 0x99FFFFFF.toInt())
            tv.typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        resetBtn.visibility = if (activeTab == 0 && state.anyActive()) VISIBLE else GONE

        val pages = arrayOf<View>(pageFrames, pageEdge, pageShutter)
        for ((idx, page) in pages.withIndex()) {
            page.animate().cancel()
            if (idx == activeTab) {
                page.visibility = VISIBLE
                if (animate) {
                    page.alpha = 0f
                    page.translationX = dir * dpf(14f)
                    page.animate()
                        .withLayer()
                        .alpha(1f)
                        .translationX(0f)
                        .setDuration(200L)
                        .setInterpolator(ease)
                        .start()
                } else {
                    page.alpha = 1f
                    page.translationX = 0f
                }
            } else {
                page.visibility = GONE
            }
        }
    }

    // ==================== TAB 0: KHUNG BỐ CỤC ====================

    private fun buildFramesPage() {
        pageFrames = LinearLayout(context).apply { orientation = VERTICAL }
        val scrollBox = EdgeFadeScrollBox(context, panelBgColor)
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), dp(2f), dp(8f), dp(2f))
        }

        basicCard = createGuideCard(tr("Cơ bản 1/3"), iconKind = 0) {
            state.showBasicGrid = !state.showBasicGrid
            syncFramesUi(animateSub = true)
            emitState()
        }
        squareCard = createGuideCard(tr("Khung vuông"), iconKind = 1) {
            state.showSquare = !state.showSquare
            syncFramesUi(animateSub = true)
            emitState()
        }
        framingCard = createGuideCard(tr("Đóng khung"), iconKind = 2) {
            if (!state.showFraming) {
                state.showFraming = true
                expandedSubPanel = 1
            } else if (expandedSubPanel != 1) {
                expandedSubPanel = 1
            } else {
                state.showFraming = false
                expandedSubPanel = if (state.showGolden) 2 else 0
            }
            syncFramesUi(animateSub = true)
            emitState()
        }
        goldenCard = createGuideCard(tr("Tỷ lệ vàng"), iconKind = 3) {
            if (!state.showGolden) {
                state.showGolden = true
                expandedSubPanel = 2
            } else if (expandedSubPanel != 2) {
                expandedSubPanel = 2
            } else {
                state.showGolden = false
                expandedSubPanel = if (state.showFraming) 1 else 0
            }
            syncFramesUi(animateSub = true)
            emitState()
        }

        val cardW = dp(76f)
        val cardH = dp(64f)
        for ((idx, card) in listOf(basicCard, squareCard, framingCard, goldenCard).withIndex()) {
            row.addView(card, LayoutParams(cardW, cardH).apply { if (idx < 3) marginEnd = dp(8f) })
        }
        scrollBox.scrollView.addView(row)
        pageFrames.addView(scrollBox, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Sub-row 1: Thanh trượt Cỡ khung
        framingSubRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6f), dp(8f), dp(6f), dp(2f))
            visibility = GONE
        }
        val lbl = TextView(context).apply {
            text = tr("Cỡ khung")
            textSize = 11f
            setTextColor(0xBBFFFFFF.toInt())
        }
        val seek = SeekBar(context).apply {
            max = 47
            progress = ((state.framingScale * 100f).roundToInt() - 45).coerceIn(0, 47)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                    val pct = (45 + prog).coerceIn(45, 92)
                    state.framingScale = pct / 100f
                    framingScaleTv.text = "$pct%"
                    if (fromUser) emitState()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        framingScaleTv = TextView(context).apply {
            text = "${(state.framingScale * 100f).roundToInt()}%"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.END
        }
        framingSubRow.addView(lbl, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8f) })
        framingSubRow.addView(seek, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        framingSubRow.addView(framingScaleTv, LayoutParams(dp(36f), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6f) })
        pageFrames.addView(framingSubRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Sub-row 2: 8 hướng Tỷ lệ vàng (có làm mờ 2 mép)
        goldenSubBox = EdgeFadeScrollBox(context, panelBgColor).apply { visibility = GONE }
        val gRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), dp(8f), dp(8f), dp(2f))
        }
        for (v in 0 until 8) {
            val box = FrameLayout(context).apply {
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    state.goldenVariant = v
                    state.showGolden = true
                    refreshGoldenChips()
                    emitState()
                }
            }
            val preview = object : View(context) {
                private val r = RectF()
                override fun onDraw(c: Canvas) {
                    val pad = dpf(5f)
                    r.set(pad, pad, width - pad, height - pad)
                    LunaCompGuideRenderer.drawGoldenSpiral(c, r, v, dpf(1.25f), drawSubdivisions = true, colorOverride = Color.WHITE)
                }
            }
            box.addView(preview, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            goldenChips.add(v to box)
            gRow.addView(box, LayoutParams(dp(46f), dp(38f)).apply { if (v < 7) marginEnd = dp(7f) })
        }
        goldenSubBox.scrollView.addView(gRow)
        pageFrames.addView(goldenSubBox, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun createGuideCard(label: String, iconKind: Int, onTap: () -> Unit): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(4f), dp(6f), dp(4f), dp(5f))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onTap()
            }
        }
        val icon = object : View(context) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = dpf(1.35f)
                color = Color.WHITE
            }
            private val r = RectF()
            override fun onDraw(c: Canvas) {
                val w = width.toFloat(); val h = height.toFloat()
                val pad = dpf(2f)
                when (iconKind) {
                    0 -> {
                        c.drawRoundRect(pad, pad, w - pad, h - pad, dpf(3f), dpf(3f), p)
                        c.drawLine(w / 3f, pad, w / 3f, h - pad, p)
                        c.drawLine(w * 2f / 3f, pad, w * 2f / 3f, h - pad, p)
                        c.drawLine(pad, h / 3f, w - pad, h / 3f, p)
                        c.drawLine(pad, h * 2f / 3f, w - pad, h * 2f / 3f, p)
                    }
                    1 -> {
                        val s = min(w, h) - pad * 2f
                        val l = (w - s) * 0.5f; val t = (h - s) * 0.5f
                        c.drawRoundRect(l, t, l + s, t + s, dpf(3f), dpf(3f), p)
                    }
                    2 -> {
                        c.drawRoundRect(pad, pad, w - pad, h - pad, dpf(3f), dpf(3f), p)
                        val ins = dpf(5.5f)
                        c.drawRect(pad + ins, pad + ins, w - pad - ins, h - pad - ins, p)
                    }
                    else -> {
                        r.set(pad, pad, w - pad, h - pad)
                        c.drawRoundRect(r, dpf(3f), dpf(3f), p)
                        LunaCompGuideRenderer.drawGoldenSpiral(c, r, 0, dpf(1.2f), drawSubdivisions = false, colorOverride = Color.WHITE)
                    }
                }
            }
        }
        val tv = TextView(context).apply {
            text = label
            textSize = 9.8f
            maxLines = 1
            gravity = Gravity.CENTER
            setTextColor(0xE6FFFFFF.toInt())
            setPadding(0, dp(5f), 0, 0)
        }
        card.addView(icon, LayoutParams(dp(26f), dp(22f)))
        card.addView(tv)
        return card
    }

    private fun styleCard(card: LinearLayout, active: Boolean, focusedSub: Boolean) {
        card.background = GradientDrawable().apply {
            cornerRadius = dpf(14f)
            setColor(if (active) 0x36FFFFFF else 0x1AFFFFFF)
            val strokeCol = when {
                focusedSub -> XiaomiCamStyle.LEICA_RED
                active -> 0xDDFFFFFF.toInt()
                else -> 0x1EFFFFFF
            }
            setStroke(dp(if (active) 1.6f else 1f).coerceAtLeast(1), strokeCol)
        }
    }

    private fun refreshGoldenChips() {
        for ((v, box) in goldenChips) {
            val sel = (v == state.goldenVariant)
            box.background = GradientDrawable().apply {
                cornerRadius = dpf(10f)
                setColor(if (sel) 0x36FFFFFF else 0x1AFFFFFF)
                setStroke(dp(if (sel) 1.6f else 1f).coerceAtLeast(1), if (sel) XiaomiCamStyle.LEICA_RED else 0x20FFFFFF)
            }
        }
    }

    private fun syncFramesUi(animateSub: Boolean) {
        styleCard(basicCard, state.showBasicGrid, false)
        styleCard(squareCard, state.showSquare, false)
        styleCard(framingCard, state.showFraming, state.showFraming && expandedSubPanel == 1)
        styleCard(goldenCard, state.showGolden, state.showGolden && expandedSubPanel == 2)
        if (activeTab == 0) resetBtn.visibility = if (state.anyActive()) VISIBLE else GONE
        refreshGoldenChips()

        val wantFraming = (expandedSubPanel == 1 && state.showFraming)
        val wantGolden = (expandedSubPanel == 2 && state.showGolden)
        fun setSubVis(v: View, show: Boolean) {
            if (show) {
                if (v.visibility != VISIBLE) {
                    v.visibility = VISIBLE
                    if (animateSub) {
                        v.alpha = 0f; v.translationY = dpf(8f)
                        v.animate().alpha(1f).translationY(0f).setDuration(190L).setInterpolator(ease).start()
                    } else {
                        v.alpha = 1f; v.translationY = 0f
                    }
                }
            } else {
                v.animate().cancel()
                v.visibility = GONE
            }
        }
        setSubVis(framingSubRow, wantFraming)
        setSubVis(goldenSubBox, wantGolden)
    }

    // ==================== TAB 1: CHỈ BÁO CAMERA CONTROL GIẢ LẬP ====================

    private fun buildEdgePage() {
        pageEdge = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
        }

        val toggleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(4f), dp(4f), dp(10f))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                edgeEnabled = !edgeEnabled
                syncEdgeUi(animate = true)
                onEdgeShutterChanged?.invoke(edgeEnabled)
            }
        }
        val textCol = LinearLayout(context).apply { orientation = VERTICAL }
        val t1 = TextView(context).apply {
            text = tr("Chỉ báo Camera Control ảo")
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        val t2 = TextView(context).apply {
            text = tr("Hiện thanh dọc cạnh phải và bật chụp nhấn cạnh")
            textSize = 10.5f
            setTextColor(0x99FFFFFF.toInt())
        }
        textCol.addView(t1)
        textCol.addView(t2)

        edgeSwitchPill = FrameLayout(context).apply {
            setPadding(dp(2.5f), dp(2.5f), dp(2.5f), dp(2.5f))
        }
        edgeSwitchKnob = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
        }
        edgeSwitchPill.addView(edgeSwitchKnob, FrameLayout.LayoutParams(dp(19f), dp(19f), Gravity.CENTER_VERTICAL or Gravity.START))

        toggleRow.addView(textCol, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10f) })
        toggleRow.addView(edgeSwitchPill, LayoutParams(dp(42f), dp(24f)))
        pageEdge.addView(toggleRow)

        val holdRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
        }
        val hLbl = TextView(context).apply {
            text = tr("Thời gian giữ yên")
            textSize = 11.2f
            setTextColor(0xBBFFFFFF.toInt())
        }
        holdRow.addView(hLbl, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        for ((ms, lbl) in listOf(500 to "0.5s", 1000 to "1s", 2000 to "2s")) {
            val chip = TextView(context).apply {
                text = lbl
                textSize = 11.5f
                gravity = Gravity.CENTER
                setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    edgeHoldMs = ms
                    syncEdgeUi(animate = false)
                    onEdgeHoldMsChanged?.invoke(ms)
                }
            }
            edgeHoldChips.add(ms to chip)
            holdRow.addView(chip, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(6f)
            })
        }
        pageEdge.addView(holdRow)
    }

    private fun syncEdgeUi(animate: Boolean) {
        edgeSwitchPill.background = GradientDrawable().apply {
            cornerRadius = dpf(999f)
            setColor(if (edgeEnabled) XiaomiCamStyle.LEICA_RED else 0x33FFFFFF)
        }
        val targetTx = if (edgeEnabled) dpf(18f) else 0f
        edgeSwitchKnob.animate().cancel()
        if (animate) {
            edgeSwitchKnob.animate().translationX(targetTx).setDuration(180L).setInterpolator(ease).start()
        } else {
            edgeSwitchKnob.translationX = targetTx
        }
        for ((ms, tv) in edgeHoldChips) {
            val sel = (ms == edgeHoldMs)
            tv.alpha = if (edgeEnabled) 1f else 0.45f
            tv.background = GradientDrawable().apply {
                cornerRadius = dpf(999f)
                setColor(if (sel) 0x38FFFFFF else 0x18FFFFFF)
                setStroke(dp(1.2f).coerceAtLeast(1), if (sel) XiaomiCamStyle.LEICA_RED else 0x1EFFFFFF)
            }
            tv.setTextColor(if (sel) Color.WHITE else 0xBBFFFFFF.toInt())
            tv.typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    // ==================== TAB 2: ĐỔI NÚT BẤM CHỤP ====================

    private fun buildShutterPage() {
        pageShutter = LinearLayout(context).apply { orientation = VERTICAL }
        val scrollBox = EdgeFadeScrollBox(context, panelBgColor)
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), dp(2f), dp(8f), dp(2f))
        }
        val styles = listOf(
            LeicaRedShutterOverlayView.STYLE_DEFAULT to tr("Mặc định"),
            LeicaRedShutterOverlayView.STYLE_RED to tr("Đỏ"),
            LeicaRedShutterOverlayView.STYLE_SILVER to tr("Bạc"),
            LeicaRedShutterOverlayView.STYLE_GRAY to tr("Xám"),
            LeicaRedShutterOverlayView.STYLE_WHITE to tr("Trắng"),
            LeicaRedShutterOverlayView.STYLE_BLACK to tr("Đen")
        )
        for ((idx, pair) in styles.withIndex()) {
            val (stId, lbl) = pair
            val item = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(3f), dp(2f), dp(3f), dp(2f))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    shutterStyle = stId
                    syncShutterUi()
                    onShutterStyleChanged?.invoke(stId)
                }
            }
            val ring = FrameLayout(context).apply {
                setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
            }
            val preview = LeicaRedShutterOverlayView(context, stId)
            ring.addView(preview, FrameLayout.LayoutParams(dp(42f), dp(42f), Gravity.CENTER))
            val nameTv = TextView(context).apply {
                text = lbl
                textSize = 10f
                gravity = Gravity.CENTER
                setPadding(0, dp(4f), 0, 0)
            }
            item.addView(ring, LayoutParams(dp(50f), dp(50f)))
            item.addView(nameTv)
            shutterCards.add(stId to (ring to nameTv))
            row.addView(item, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (idx < styles.size - 1) marginEnd = dp(8f)
            })
        }
        scrollBox.scrollView.addView(row)
        pageShutter.addView(scrollBox, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun syncShutterUi() {
        for ((stId, views) in shutterCards) {
            val sel = (stId == shutterStyle)
            views.first.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (sel) 0x26FFFFFF else Color.TRANSPARENT)
                setStroke(dp(if (sel) 2.0f else 1f).coerceAtLeast(1), if (sel) XiaomiCamStyle.LEICA_RED else 0x24FFFFFF)
            }
            views.second.setTextColor(if (sel) Color.WHITE else 0xAAFFFFFF.toInt())
            views.second.typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }
}
