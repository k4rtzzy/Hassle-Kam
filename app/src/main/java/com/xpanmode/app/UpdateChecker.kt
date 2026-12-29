package com.xpanmode.app

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Check latest official GitHub release from k4rtzzy/Hassle-Kam (not upstream XPAN-MODE).
 * - Uses pure HttpURLConnection + JSONObject (R8 Full Mode compatible).
 */
object UpdateChecker {
    private const val REPO = "k4rtzzy/Hassle-Kam"
    private const val API_URL = "https://api.github.com/repos/$REPO/releases/latest"
    private val checkedThisSession = AtomicBoolean(false)

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val inFlight = AtomicBoolean(false)
    @Volatile private var dialogShowing = false

    private data class ReleaseInfo(
        val key: String,
        val versionCode: Long?,
        val versionName: String,
        val changelog: String,
        val downloadUrl: String
    )

    fun checkAuto(activity: Activity) = check(activity, manual = false)

    fun checkManual(activity: Activity) {
        Toast.makeText(activity, tr("Đang kiểm tra cập nhật…"), Toast.LENGTH_SHORT).show()
        check(activity, manual = true)
    }

    private fun check(activity: Activity, manual: Boolean) {
        if (dialogShowing) return
        if (!manual && hasActiveIntro(activity)) return
        if (!manual && !checkedThisSession.compareAndSet(false, true)) return
        val sp = activity.getSharedPreferences("xpan_update", Activity.MODE_PRIVATE)
        if (!inFlight.compareAndSet(false, true)) return

        val pkgInfo = try {
            activity.packageManager.getPackageInfo(activity.packageName, 0)
        } catch (_: Throwable) {
            inFlight.set(false)
            return
        }
        val currentCode = pkgInfo.longVersionCode
        val currentName = (pkgInfo.versionName ?: "").trim()

        io.execute {
            val info = try {
                fetchLatestRelease()
            } finally {
                inFlight.set(false)
            }
            if (info == null) {
                if (!manual) checkedThisSession.set(false)
                if (manual) {
                    main.post {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            Toast.makeText(activity, tr("Không thể kiểm tra cập nhật lúc này"), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                return@execute
            }


            val isNewer = isRemoteNewer(info, currentCode, currentName)
            val skippedKey = sp.getString("skipped_key", null)

            main.postDelayed({
                if (activity.isFinishing || activity.isDestroyed) return@postDelayed
                if (!manual && hasActiveIntro(activity)) return@postDelayed
                if (isNewer && (manual || info.key != skippedKey)) {
                    showUpdateDialog(activity, currentName, info) {
                        sp.edit().putString("skipped_key", info.key).apply()
                    }
                } else if (manual) {
                    Toast.makeText(activity, tr("Bạn đang dùng phiên bản mới nhất"), Toast.LENGTH_SHORT).show()
                }
            }, if (manual) 0L else 900L)
        }
    }

    private fun hasActiveIntro(activity: Activity): Boolean {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false
        for (i in 0 until content.childCount) {
            val child = content.getChildAt(i)
            if (child is LaunchIntroView || child is LaunchIntroNoelView || child is NewYearLaunchView) return true
            if (child is ViewGroup) {
                for (j in 0 until child.childCount) {
                    val sub = child.getChildAt(j)
                    if (sub is LaunchIntroView || sub is LaunchIntroNoelView || sub is NewYearLaunchView) return true
                }
            }
        }
        return false
    }

    private fun isRemoteNewer(info: ReleaseInfo, currentCode: Long, currentName: String): Boolean {
        val rc = info.versionCode
        if (rc != null) return rc > currentCode
        val remoteNums = extractVersionTuple(info.key).ifEmpty { extractVersionTuple(info.versionName) }
        val localNums = extractVersionTuple(currentName)
        if (remoteNums.isEmpty() || localNums.isEmpty()) return false
        val len = maxOf(remoteNums.size, localNums.size)
        for (i in 0 until len) {
            val r = remoteNums.getOrElse(i) { 0 }
            val l = localNums.getOrElse(i) { 0 }
            if (r != l) return r > l
        }
        return false
    }

    private fun extractVersionTuple(text: String): List<Int> =
        Regex("""\d+""").findAll(text).mapNotNull { it.value.toIntOrNull() }.toList()

    private fun fetchLatestRelease(): ReleaseInfo? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(API_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "HassleKam-Android")
            }
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            if (json.optBoolean("draft", false) || json.optBoolean("prerelease", false)) return null

            val tag = json.optString("tag_name", "").trim()
            if (tag.isEmpty()) return null
            val remoteCode = parseVersionCode(tag)
            val title = json.optString("name", tag).trim().ifEmpty { tag }
            val notes = json.optString("body", "").trim()
            val htmlUrl = json.optString("html_url", "https://github.com/$REPO/releases/latest")

            var apkUrl = htmlUrl
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val name = a.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        val dl = a.optString("browser_download_url", "")
                        if (dl.isNotEmpty()) {
                            apkUrl = dl
                            break
                        }
                    }
                }
            }
            ReleaseInfo(tag, remoteCode, title, notes, apkUrl)
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    // Nhận diện versionCode ở cuối tag dạng "v7.0-beta5-66", "r66", "v66" (số >= 10)
    private fun parseVersionCode(tag: String): Long? {
        val m = Regex("""(?:^|[-_vVrR])(\d{2,})$""").find(tag.trim()) ?: return null
        return m.groupValues[1].toLongOrNull()
    }

    private fun renderMarkdown(raw: String): CharSequence {
        val text = raw.trim()
        if (text.isEmpty()) return ""
        val sb = SpannableStringBuilder()
        val lines = text.lines()
        val inlineBold = Regex("""\*\*(.+?)\*\*|__(.+?)__""")
        val inlineCode = Regex("""`([^`]+)`""")
        val inlineLink = Regex("""\[([^\]]+)]\(([^)]+)\)""")

        fun appendInline(target: SpannableStringBuilder, src: String, baseColor: Int) {
            var i = 0
            while (i < src.length) {
                val mBold = inlineBold.find(src, i)
                val mCode = inlineCode.find(src, i)
                val mLink = inlineLink.find(src, i)
                val next = listOfNotNull(mBold, mCode, mLink).minByOrNull { it.range.first }
                if (next == null) {
                    val s = target.length
                    target.append(src.substring(i))
                    if (baseColor != 0) target.setSpan(ForegroundColorSpan(baseColor), s, target.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    break
                }
                if (next.range.first > i) {
                    val s = target.length
                    target.append(src.substring(i, next.range.first))
                    if (baseColor != 0) target.setSpan(ForegroundColorSpan(baseColor), s, target.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                when (next) {
                    mBold -> {
                        val content = next.groupValues[1].ifEmpty { next.groupValues[2] }
                        val s = target.length
                        target.append(content)
                        target.setSpan(StyleSpan(Typeface.BOLD), s, target.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        target.setSpan(ForegroundColorSpan(Color.WHITE), s, target.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    mCode -> {
                        val content = next.groupValues[1]
                        val s = target.length
                        target.append(content)
                        target.setSpan(TypefaceSpan("monospace"), s, target.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        target.setSpan(RelativeSizeSpan(0.90f), s, target.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        target.setSpan(BackgroundColorSpan(0xFF282C34.toInt()), s, target.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        target.setSpan(ForegroundColorSpan(0xFFFFB86C.toInt()), s, target.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    mLink -> {
                        val label = next.groupValues[1]
                        val s = target.length
                        target.append(label)
                        target.setSpan(ForegroundColorSpan(0xFFF47B20.toInt()), s, target.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                i = next.range.last + 1
            }
        }

        for ((idx, rawLine) in lines.withIndex()) {
            val line = rawLine.trimEnd()
            if (idx > 0) sb.append('\n')
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> continue
                trimmed.matches(Regex("^[-*_]{3,}$")) -> {
                    val s = sb.length
                    sb.append("────────────────")
                    sb.setSpan(ForegroundColorSpan(0xFF343842.toInt()), s, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                trimmed.startsWith("# ") || trimmed.startsWith("## ") || trimmed.startsWith("### ") -> {
                    val level = when {
                        trimmed.startsWith("### ") -> 3
                        trimmed.startsWith("## ") -> 2
                        else -> 1
                    }
                    val content = trimmed.substring(level + 1).trim()
                    val s = sb.length
                    sb.append(content)
                    sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(RelativeSizeSpan(if (level == 3) 1.02f else 1.08f), s, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(if (level == 3) Color.WHITE else 0xFFF47B20.toInt()), s, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") -> {
                    val leadSpaces = line.indexOfFirst { it != ' ' && it != '\t' }.coerceAtLeast(0)
                    val indent = if (leadSpaces >= 2) "    ◦ " else "• "
                    val bs = sb.length
                    sb.append(indent)
                    sb.setSpan(ForegroundColorSpan(0xFFF47B20.toInt()), bs, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    appendInline(sb, trimmed.substring(2).trim(), 0xFFD8DCE2.toInt())
                }
                else -> appendInline(sb, trimmed, 0xFFD8DCE2.toInt())
            }
        }
        return sb
    }

    private fun openWithRedirects(initialUrl: String): HttpURLConnection {
        var current = initialUrl
        repeat(6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 12000
                readTimeout = 20000
                setRequestProperty("User-Agent", "HassleKam-Android")
                setRequestProperty("Accept", "application/octet-stream,*/*")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("Empty redirect")
                current = URL(URL(current), loc).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects")
    }

    private fun installApk(activity: Activity, apkFile: File) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
    }

    private fun showUpdateDialog(
        activity: Activity,
        currentName: String,
        info: ReleaseInfo,
        onSkip: () -> Unit
    ) {
        if (dialogShowing) return
        dialogShowing = true
        val d = activity.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val cancelled = AtomicBoolean(false)
        val downloading = AtomicBoolean(false)

        val dlg = Dialog(activity)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dlg.setOnDismissListener {
            cancelled.set(true)
            dialogShowing = false
        }

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(20f), dp(22f), dp(18f))
            background = GradientDrawable().apply {
                setColor(0xFF141518.toInt())
                cornerRadius = 22f * d
                setStroke(dp(1f), 0xFF2E3036.toInt())
            }
        }

        val badge = TextView(activity).apply {
            text = tr("Có bản cập nhật mới").uppercase()
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.12f
            setTextColor(0xFFF47B20.toInt())
        }
        card.addView(badge)

        val title = TextView(activity).apply {
            text = info.versionName
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, dp(4f), 0, dp(2f))
        }
        card.addView(title)

        if (currentName.isNotEmpty()) {
            val verRow = TextView(activity).apply {
                text = "$currentName  →  ${info.versionName}"
                textSize = 12f
                setTextColor(0xFF9AA0A6.toInt())
                setPadding(0, 0, 0, dp(12f))
            }
            card.addView(verRow)
        }

        // Того же размера, что и раньше, с вертикальной прокруткой внутри
        val notesBox = ScrollView(activity).apply {
            background = GradientDrawable().apply {
                setColor(0xFF1B1D22.toInt())
                cornerRadius = 14f * d
                setStroke(dp(1f), 0xFF282B32.toInt())
            }
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            isVerticalScrollBarEnabled = true
        }
        val formatted = renderMarkdown(info.changelog)
        val notesTv = TextView(activity).apply {
            text = if (formatted.isNotEmpty()) formatted else tr("Đã có bản phát hành mới trên GitHub.")
            textSize = 13f
            setLineSpacing(dp(2.5f).toFloat(), 1.18f)
            setTextColor(0xFFD8DCE2.toInt())
        }
        notesBox.addView(notesTv)
        val maxNotesH = (activity.resources.displayMetrics.heightPixels * 0.36f).toInt().coerceAtLeast(dp(80f))
        card.addView(notesBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxNotesH))

        // Прогресс скачивания (скрыт до нажатия «Обновить»)
        val progWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(10f), 0, 0)
        }
        val progText = TextView(activity).apply {
            textSize = 11.5f
            setTextColor(0xFFB5BAC2.toInt())
            setPadding(0, 0, 0, dp(5f))
        }
        val progBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(0xFFF47B20.toInt())
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFF2E3036.toInt())
        }
        progWrap.addView(progText)
        progWrap.addView(progBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6f)))
        card.addView(progWrap)

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(16f), 0, 0)
        }

        val laterBtn = TextView(activity).apply {
            text = tr("Để sau")
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFB5BAC2.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(18f), dp(10f), dp(18f), dp(10f))
            background = GradientDrawable().apply {
                setColor(0xFF22252B.toInt())
                cornerRadius = 20f * d
            }
            setOnClickListener {
                if (downloading.get()) {
                    cancelled.set(true)
                } else {
                    onSkip()
                }
                dlg.dismiss()
            }
        }
        btnRow.addView(laterBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(10f)
        })

        val updateBtn = TextView(activity).apply {
            text = tr("Cập nhật ngay")
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(20f), dp(10f), dp(20f), dp(10f))
            background = GradientDrawable().apply {
                setColor(0xFFF47B20.toInt())
                cornerRadius = 20f * d
            }
        }
        updateBtn.setOnClickListener {
            if (downloading.get()) return@setOnClickListener
            val isDirectApk = info.downloadUrl.endsWith(".apk", ignoreCase = true) ||
                info.downloadUrl.contains("/releases/download/", ignoreCase = true)
            if (!isDirectApk) {
                dlg.dismiss()
                runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.downloadUrl))) }
                return@setOnClickListener
            }
            if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
                Toast.makeText(activity, "Разрешите установку из этого источника, затем нажмите «Обновить»", Toast.LENGTH_LONG).show()
                runCatching {
                    activity.startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
                    )
                }
                return@setOnClickListener
            }

            downloading.set(true)
            cancelled.set(false)
            dlg.setCancelable(false)
            updateBtn.isEnabled = false
            updateBtn.alpha = 0.55f
            updateBtn.text = "Загрузка…"
            laterBtn.text = "Отмена"
            progWrap.visibility = View.VISIBLE
            progBar.isIndeterminate = true
            progText.text = "Подключение…"

            io.execute {
                var conn: HttpURLConnection? = null
                val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
                val outFile = File(dir, "update.apk")
                try {
                    if (outFile.exists()) outFile.delete()
                    conn = openWithRedirects(info.downloadUrl)
                    val code = conn.responseCode
                    if (code !in 200..299) throw IllegalStateException("HTTP $code")
                    val total = conn.contentLengthLong
                    var done = 0L
                    var lastPct = -1
                    var lastUiMs = 0L
                    conn.inputStream.use { inp ->
                        FileOutputStream(outFile).use { out ->
                            val buf = ByteArray(16 * 1024)
                            while (!cancelled.get()) {
                                val n = inp.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                val now = System.currentTimeMillis()
                                val pct = if (total > 0) ((done * 100L) / total).toInt().coerceIn(0, 100) else -1
                                if (pct != lastPct || now - lastUiMs > 180L) {
                                    lastPct = pct
                                    lastUiMs = now
                                    val doneMb = String.format(Locale.US, "%.1f", done / (1024.0 * 1024.0))
                                    val totalMb = if (total > 0) String.format(Locale.US, "%.1f", total / (1024.0 * 1024.0)) else "?"
                                    main.post {
                                        if (activity.isFinishing || activity.isDestroyed || cancelled.get()) return@post
                                        progBar.isIndeterminate = total <= 0
                                        if (total > 0) progBar.progress = pct
                                        progText.text = if (total > 0) "Скачивание: $pct% ($doneMb / $totalMb МБ)" else "Скачивание: $doneMb МБ"
                                    }
                                }
                            }
                        }
                    }
                    if (cancelled.get()) {
                        outFile.delete()
                        return@execute
                    }
                    main.post {
                        downloading.set(false)
                        if (activity.isFinishing || activity.isDestroyed) return@post
                        dlg.dismiss()
                        try {
                            installApk(activity, outFile)
                        } catch (t: Throwable) {
                            Toast.makeText(activity, "Не удалось запустить установщик: ${t.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                } catch (t: Throwable) {
                    runCatching { outFile.delete() }
                    main.post {
                        downloading.set(false)
                        if (activity.isFinishing || activity.isDestroyed || cancelled.get()) return@post
                        dlg.setCancelable(true)
                        updateBtn.isEnabled = true
                        updateBtn.alpha = 1f
                        updateBtn.text = "Повторить"
                        laterBtn.text = tr("Để sau")
                        progBar.isIndeterminate = false
                        progBar.progress = 0
                        progText.text = "Ошибка загрузки: ${t.message ?: "нет соединения"}"
                    }
                } finally {
                    conn?.disconnect()
                }
            }
        }
        btnRow.addView(updateBtn)
        card.addView(btnRow)

        val dlgW = (activity.resources.displayMetrics.widthPixels * 0.84f).toInt()
            .coerceIn(dp(300f), dp(460f))
        dlg.setContentView(card, ViewGroup.LayoutParams(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT))
        dlg.show()
    }
}
