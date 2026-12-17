package dev.chemtv

import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random

private const val MATCH = android.view.ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = android.view.ViewGroup.LayoutParams.WRAP_CONTENT

/**
 * Pads a single-line, all-caps label so the capital letters sit exactly centred:
 * the font's ascent/descent space is uneven around caps, so compensate per side.
 */
fun capCenteredPadding(tv: TextView, horizontal: Int, vertical: Int) {
    val fm = tv.paint.fontMetrics
    val bounds = android.graphics.Rect()
    tv.paint.getTextBounds("H", 0, 1, bounds)
    val capH = -bounds.top.toFloat()
    val above = -fm.ascent - capH      // space inside the line box above cap height
    val below = fm.descent             // space inside the line box below the baseline
    val top = (vertical - above).coerceAtLeast(0f)
    val bottom = (vertical - below).coerceAtLeast(0f)
    val extra = maxOf(above + top, below + bottom)
    tv.setPadding(horizontal, (extra - above).toInt(), horizontal, (extra - below).toInt())
}

/** The "Flow" layout from the Round 2 mockups, built at 1920×1080 design px. */
class Slide(private val ctx: Context, private val stage: FrameLayout) {
    val content = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(96, 56, 96, 56)
    }
    private var theme: Theme = Theme.NIGHT
    private var paper: Paper? = null

    private val title = FitTextView(ctx, 40f, 30f, 2).apply {
        typeface = Fonts.sans(ctx, 600)
        setLineSpacing(0f, 1.18f)
        includeFontPadding = false
        letterSpacing = -0.01f
    }
    private val badge = TextView(ctx).apply {
        px(19f); typeface = Fonts.sans(ctx, 600); letterSpacing = 0.06f
        includeFontPadding = false; isAllCaps = true
        capCenteredPadding(this, horizontal = 14, vertical = 8)
    }
    private val date = TextView(ctx).apply { px(20f); typeface = Fonts.sans(ctx, 400); includeFontPadding = false }
    private val tags = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val clock = TextClock(ctx).apply {
        format12Hour = "h:mm"; format24Hour = "H:mm"
        px(64f); typeface = Fonts.sans(ctx, 300); includeFontPadding = false; fontFeatureSettings = "tnum"
    }
    private val clockDate = TextClock(ctx).apply {
        format12Hour = "EEEE, MMMM d"; format24Hour = "EEEE, MMMM d"
        px(18f); typeface = Fonts.sans(ctx, 400)
    }
    private val body = FlowBody(ctx)
    private val authors = TextView(ctx).apply {
        px(21f); typeface = Fonts.sans(ctx, 400); setLineSpacing(0f, 1.35f)
        maxLines = 5; ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val qr = ImageView(ctx)
    private val scanLabel = TextView(ctx).apply {
        text = "Scan for paper"; px(19f); typeface = Fonts.sans(ctx, 400); includeFontPadding = false
    }
    private val qrBox = FrameLayout(ctx).apply { setPadding(10, 10, 10, 10) }
    private val track = FrameLayout(ctx)
    val progress = View(ctx).apply { pivotX = 0f; scaleX = 0f }
    private val empty = TextView(ctx).apply {
        px(30f); typeface = Fonts.sans(ctx, 400); gravity = Gravity.CENTER
        setLineSpacing(0f, 1.5f)
        text = "ChemTV\nWaiting for the first paper feed…"
        visibility = View.GONE
    }

    init {
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val left = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        left.addView(title, LinearLayout.LayoutParams(MATCH, WRAP))
        val meta = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        meta.addView(badge)
        meta.addView(date, LinearLayout.LayoutParams(WRAP, WRAP).margins(l = 20))
        meta.addView(tags, LinearLayout.LayoutParams(WRAP, WRAP).margins(l = 28))
        left.addView(meta, LinearLayout.LayoutParams(MATCH, WRAP).margins(t = 18))
        header.addView(left, LinearLayout.LayoutParams(0, WRAP, 1f))
        val clockCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        clockCol.addView(clock)
        clockCol.addView(clockDate, LinearLayout.LayoutParams(WRAP, WRAP).margins(t = 6))
        header.addView(clockCol, LinearLayout.LayoutParams(WRAP, WRAP).margins(l = 72))
        content.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))

        // Authors above, QR + "Scan for paper" below (bottom-right of the flow body).
        val block = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        block.addView(authors, LinearLayout.LayoutParams(MATCH, WRAP))
        val qrRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        qrBox.addView(qr, FrameLayout.LayoutParams(130, 130))
        qrRow.addView(qrBox, LinearLayout.LayoutParams(150, 150))
        qrRow.addView(scanLabel, LinearLayout.LayoutParams(WRAP, WRAP).margins(l = 20))
        block.addView(qrRow, LinearLayout.LayoutParams(MATCH, WRAP).margins(t = 18))
        body.block = block
        content.addView(body, LinearLayout.LayoutParams(MATCH, 0, 1f).margins(t = 28))

        track.addView(progress, FrameLayout.LayoutParams(MATCH, MATCH))
        content.addView(track, LinearLayout.LayoutParams(MATCH, 3).margins(t = 28))

        stage.addView(content, FrameLayout.LayoutParams(MATCH, MATCH))
        stage.addView(empty, FrameLayout.LayoutParams(MATCH, MATCH))
        applyTheme(theme)
    }

    fun applyTheme(t: Theme) {
        theme = t
        stage.background = t.grid?.let { GridDrawable(t.bg, it) } ?: android.graphics.drawable.ColorDrawable(t.bg)
        title.setTextColor(t.title)
        badge.setTextColor(t.text)
        badge.background = GradientDrawable().apply { cornerRadius = 6f; setStroke(2, t.text) }
        date.setTextColor(t.muted)
        clock.setTextColor(t.text)
        clockDate.setTextColor(t.muted)
        body.text.paint.color = t.body
        body.text.paint.typeface = Fonts.sans(ctx, 400)
        body.text.invalidate()
        body.image.colorFilter = t.graphicFilter()
        authors.setTextColor(t.text)
        scanLabel.setTextColor(t.muted)
        qrBox.background = rounded(t.qrBg, 10f)
        track.background = rounded(t.track, 2f)
        progress.background = rounded(t.accent, 2f)
        empty.setTextColor(t.muted)
        paper?.let { bindTags(it); authors.text = authorText(it); qr.setImageBitmap(qrBitmap(it.url, 290, t.qrFg, t.qrBg)) }
    }

    fun showEmpty(message: String? = null) {
        content.visibility = View.GONE
        empty.visibility = View.VISIBLE
        if (message != null) empty.text = message
    }

    fun bind(p: Paper, bitmap: Bitmap?) {
        paper = p
        empty.visibility = View.GONE
        content.visibility = View.VISIBLE
        title.text = clean(p.title)
        badge.text = p.abbrev
        date.text = formatDate(p.published)
        bindTags(p)
        if (bitmap != null) {
            body.image.setImageBitmap(bitmap)
            body.aspect = bitmap.width.toFloat() / bitmap.height
        } else {
            body.image.setImageDrawable(null)
            body.aspect = null
        }
        authors.text = authorText(p)
        body.text.text = clean(p.abstract).ifBlank { "Abstract not available in the feed. Scan the code to open the paper." }
        qr.setImageBitmap(qrBitmap(p.url, 290, theme.qrFg, theme.qrBg))
    }

    private fun bindTags(p: Paper) {
        tags.removeAllViews()
        p.topics.take(2).forEachIndexed { i, topic ->
            val dot = View(ctx).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(theme.topicColor(topic)) }
            }
            val label = TextView(ctx).apply {
                text = topic; px(20f); typeface = Fonts.sans(ctx, 400); setTextColor(theme.text); includeFontPadding = false
            }
            tags.addView(dot, LinearLayout.LayoutParams(12, 12).margins(l = if (i == 0) 0 else 28))
            tags.addView(label, LinearLayout.LayoutParams(WRAP, WRAP).margins(l = 10))
        }
    }

    private fun clean(s: String): String =
        android.text.Html.fromHtml(s, android.text.Html.FROM_HTML_MODE_LEGACY).toString()
            .replace(Regex("\\s+"), " ").trim()

    private fun authorText(p: Paper): CharSequence {
        val a = p.authors
        val names = when {
            a.isEmpty() -> ""
            a.size <= 5 -> a.joinToString(", ")
            else -> a.take(3).joinToString(", ") + ", … " + a.last()
        }
        val sb = SpannableStringBuilder(names)
        if (p.lab.isNotBlank()) {
            if (sb.isNotEmpty()) sb.append("\n")
            val start = sb.length
            sb.append(p.lab)
            sb.setSpan(ForegroundColorSpan(theme.muted), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    private fun formatDate(iso: String): String = try {
        LocalDate.parse(iso.take(10)).format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US))
    } catch (e: Exception) { "" }
}

/** Shared by the DreamService and the preview activity. */
class ScreensaverController(private val ctx: Context) {
    init { Diag.init(ctx) }
    val view = DesignFrame(ctx)
    private val slide = Slide(ctx, view.stage)
    private val repo = FeedRepository(ctx)
    private val prefs = ctx.getSharedPreferences("chemtv", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())
    private var papers: List<Paper> = emptyList()
    private var index = prefs.getInt("index", 0)
    private var refreshJob: Job? = null
    private var graphicsJob: Job? = null
    private var web: WebGraphics? = null
    private var progressAnim: ObjectAnimator? = null
    private val advanceRunnable = Runnable { advance() }
    val settings = Settings(ctx)
    private var shownTheme: Theme? = null

    /** Re-read settings now (after the panel changes them). */
    fun applySettings() {
        val t = settings.currentTheme()
        if (t != shownTheme) { shownTheme = t; slide.applyTheme(t) }
        if (papers.isNotEmpty()) showCurrent(animate = false)
    }

    fun start() {
        shownTheme = settings.currentTheme().also { slide.applyTheme(it) }
        papers = repo.cached()
        if (papers.isEmpty()) slide.showEmpty() else { showCurrent(animate = false); backfillGraphics() }
        refreshJob?.cancel()
        refreshJob = scope.launch {
            while (isActive) {
                val stale = System.currentTimeMillis() - repo.lastFetch > REFRESH_MS
                if (stale || papers.isEmpty()) refreshNow()
                delay(CHECK_MS)
            }
        }
    }

    suspend fun refreshNow(): Boolean {
        Diag.log("refresh: start")
        val fresh = repo.refresh() ?: run {
            Diag.log("refresh: failed")
            if (papers.isEmpty()) slide.showEmpty("ChemTV\nCouldn't reach the paper feed. Retrying soon.")
            return false
        }
        Diag.log("refresh: ${fresh.size} papers")
        val wasEmpty = papers.isEmpty()
        papers = fresh
        if (wasEmpty && papers.isNotEmpty()) { index = 0; showCurrent(animate = true) }
        backfillGraphics()
        return true
    }

    fun refreshAsync() { scope.launch { refreshNow() } }

    /** Fetch missing graphics one at a time through a hidden browser view. */
    private fun backfillGraphics() {
        // Publishers' bot checks never clear in the TV's WebView; graphics now come from the Mac helper.
        if (!WEB_GRAPHICS) return
        if (graphicsJob?.isActive == true) return
        graphicsJob = scope.launch {
            delay(5_000)
            val todo = papers.filter { repo.needsGraphic(it) }
            Diag.log("graphic: ${papers.count { repo.imageFile(it) != null }}/${papers.size} have graphics, ${todo.size} to try")
            if (todo.isEmpty()) return@launch
            val w = web ?: WebGraphics(ctx, view.stage).also { web = it }
            for (p in todo) {
                if (!isActive) break
                Diag.log("graphic: trying ${p.doi}")
                val bytes = w.fetch(p)
                repo.markTried(p)
                if (bytes == null) {
                    Diag.log("graphic: none for ${p.doi}")
                    continue
                }
                val saved = withContext(Dispatchers.IO) { repo.saveGraphic(p, bytes) }
                Diag.log("graphic: ${if (saved) "saved" else "invalid"} ${bytes.size} bytes for ${p.doi}")
            }
        }
    }

    fun stop() {
        handler.removeCallbacks(advanceRunnable)
        progressAnim?.cancel()
        refreshJob?.cancel()
        graphicsJob?.cancel()
    }

    fun destroy() {
        stop()
        web?.destroy()
        web = null
        scope.cancel()
    }

    fun advance() {
        if (papers.isEmpty()) return
        index = (index + 1) % papers.size
        prefs.edit().putInt("index", index).apply()
        showCurrent(animate = true)
    }

    private fun showCurrent(animate: Boolean) {
        handler.removeCallbacks(advanceRunnable)
        if (papers.isEmpty()) return
        val p = papers[index % papers.size]
        scope.launch {
            val bmp = withContext(Dispatchers.IO) { repo.loadBitmap(p) }
            val content = slide.content
            val dwell = settings.secondsPerPaper * 1000L
            val bind = {
                val t = settings.currentTheme()
                if (t != shownTheme) { shownTheme = t; slide.applyTheme(t) }
                slide.bind(p, bmp)
                // Small random drift each slide to spread static pixels (burn-in care).
                content.translationX = Random.nextInt(-10, 11).toFloat()
                content.translationY = Random.nextInt(-8, 9).toFloat()
            }
            if (animate && content.visibility == View.VISIBLE) {
                content.animate().alpha(0f).setDuration(FADE_MS).withEndAction {
                    bind()
                    content.animate().alpha(1f).setDuration(FADE_MS).start()
                }.start()
            } else {
                bind()
                content.alpha = 1f
            }
            progressAnim?.cancel()
            slide.progress.scaleX = 0f
            progressAnim = ObjectAnimator.ofFloat(slide.progress, "scaleX", 0f, 1f).apply {
                duration = dwell
                interpolator = LinearInterpolator()
                start()
            }
            handler.postDelayed(advanceRunnable, dwell)
        }
    }

    companion object {
        const val WEB_GRAPHICS = false
        const val FADE_MS = 600L
        const val REFRESH_MS = 3 * 60 * 60 * 1000L
        const val CHECK_MS = 30 * 60 * 1000L
    }
}
