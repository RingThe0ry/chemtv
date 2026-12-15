package dev.chemtv

import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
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

/** The "B · Gallery" layout, built at 1920×1080 design px. */
class Slide(private val ctx: Context, stage: FrameLayout) {
    val content = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(96, 56, 96, 56)
    }
    private val title = FitTextView(ctx, 40f, 32f, 3).apply {
        typeface = Fonts.serif(ctx, 600)
        setTextColor(Tok.TITLE)
        setLineSpacing(0f, 1.2f)
        includeFontPadding = false
    }
    private val journal = TextView(ctx).apply {
        px(18f); setTextColor(Tok.ACCENT); typeface = Fonts.sans(ctx, 600); letterSpacing = 0.04f
    }
    private val date = TextView(ctx).apply {
        px(18f); setTextColor(Tok.MUTED); typeface = Fonts.sans(ctx, 400)
    }
    private val pills = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private val card = FrameLayout(ctx).apply {
        background = rounded(Color.WHITE, 18f)
        setPadding(120, 34, 120, 34)
    }
    private val graphic = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val authors = TextView(ctx).apply {
        px(18f); setTextColor(Tok.SOFT); typeface = Fonts.sans(ctx, 400); setLineSpacing(0f, 1.5f)
        maxLines = 9; ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val abstract = TwoColumnTextView(ctx).apply { paint.typeface = Fonts.sans(ctx, 400) }
    private val qr = ImageView(ctx)
    val progress = View(ctx).apply {
        background = rounded(Tok.ACCENT, 2f)
        pivotX = 0f
        scaleX = 0f
    }
    private val empty = TextView(ctx).apply {
        px(30f); setTextColor(Tok.MUTED); typeface = Fonts.sans(ctx, 400); gravity = Gravity.CENTER
        setLineSpacing(0f, 1.5f)
        text = "ChemTV\nWaiting for the first paper feed…"
        visibility = View.GONE
    }

    init {
        // Header: title + meta on the left, clock on the right.
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val left = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        left.addView(title, LinearLayout.LayoutParams(MATCH, WRAP))
        val meta = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        meta.addView(journal)
        meta.addView(date, LinearLayout.LayoutParams(WRAP, WRAP).margins(l = 16))
        meta.addView(pills, LinearLayout.LayoutParams(WRAP, WRAP).margins(l = 28))
        left.addView(meta, LinearLayout.LayoutParams(MATCH, WRAP).margins(t = 16))
        header.addView(left, LinearLayout.LayoutParams(0, WRAP, 1f))

        val clockCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        clockCol.addView(TextClock(ctx).apply {
            format12Hour = "h:mm"; format24Hour = "H:mm"
            px(64f); setTextColor(Tok.TEXT); typeface = Fonts.sans(ctx, 300); includeFontPadding = false
            fontFeatureSettings = "tnum"
        })
        clockCol.addView(TextClock(ctx).apply {
            format12Hour = "EEEE, MMMM d"; format24Hour = "EEEE, MMMM d"
            px(18f); setTextColor(Tok.MUTED); typeface = Fonts.sans(ctx, 400)
        }, LinearLayout.LayoutParams(WRAP, WRAP).margins(t = 6))
        header.addView(clockCol, LinearLayout.LayoutParams(WRAP, WRAP).margins(l = 72))
        content.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))

        // Graphic card.
        card.addView(graphic, FrameLayout.LayoutParams(MATCH, MATCH))
        content.addView(card, LinearLayout.LayoutParams(MATCH, 420).margins(t = 30))

        // Authors | two-column abstract | QR.
        val bottom = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        bottom.addView(authors, LinearLayout.LayoutParams(380, MATCH))
        bottom.addView(abstract, LinearLayout.LayoutParams(0, MATCH, 1f).margins(l = 56))
        val qrCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val qrBox = FrameLayout(ctx).apply { background = rounded(Color.WHITE, 10f); setPadding(10, 10, 10, 10) }
        qrBox.addView(qr, FrameLayout.LayoutParams(MATCH, MATCH))
        qrCol.addView(qrBox, LinearLayout.LayoutParams(160, 160))
        qrCol.addView(TextView(ctx).apply {
            text = "Scan for paper"; px(14f); setTextColor(Tok.MUTED); typeface = Fonts.sans(ctx, 400)
        }, LinearLayout.LayoutParams(WRAP, WRAP).margins(t = 10))
        bottom.addView(qrCol, LinearLayout.LayoutParams(160, WRAP).margins(l = 56))
        content.addView(bottom, LinearLayout.LayoutParams(MATCH, 0, 1f).margins(t = 30))

        // Progress line: fills over each paper's dwell time.
        val track = FrameLayout(ctx).apply { background = rounded(Tok.TRACK, 2f) }
        track.addView(progress, FrameLayout.LayoutParams(MATCH, MATCH))
        content.addView(track, LinearLayout.LayoutParams(MATCH, 3).margins(t = 30))

        stage.addView(content, FrameLayout.LayoutParams(MATCH, MATCH))
        stage.addView(empty, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    fun showEmpty(message: String? = null) {
        content.visibility = View.GONE
        empty.visibility = View.VISIBLE
        if (message != null) empty.text = message
    }

    fun bind(p: Paper, bitmap: Bitmap?) {
        empty.visibility = View.GONE
        content.visibility = View.VISIBLE
        title.text = p.title
        journal.text = p.abbrev
        date.text = formatDate(p.published)
        pills.removeAllViews()
        p.topics.take(2).forEachIndexed { i, t ->
            pills.addView(pill(ctx, t), LinearLayout.LayoutParams(WRAP, WRAP).margins(l = if (i == 0) 0 else 10))
        }
        if (bitmap != null) {
            graphic.setImageBitmap(bitmap)
            card.visibility = View.VISIBLE
        } else {
            graphic.setImageDrawable(null)
            card.visibility = View.GONE
        }
        authors.text = authorText(p)
        // Without a graphic the abstract gets the whole lower area, so let it run larger.
        abstract.maxSize = if (bitmap != null) 19f else 26f
        abstract.minSize = if (bitmap != null) 15f else 18f
        authors.px(if (bitmap != null) 18f else 20f)
        abstract.text = p.abstract.ifBlank { "Abstract not available in the feed. Scan the code to open the paper." }
        qr.setImageBitmap(qrBitmap(p.url, 280))
    }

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
            sb.setSpan(ForegroundColorSpan(Tok.MUTED), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    private fun formatDate(iso: String): String = try {
        "Published " + LocalDate.parse(iso.take(10)).format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US))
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

    fun start() {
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
            val bind = {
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
                duration = DWELL_MS
                interpolator = LinearInterpolator()
                start()
            }
            handler.postDelayed(advanceRunnable, DWELL_MS)
        }
    }

    companion object {
        const val WEB_GRAPHICS = false
        const val DWELL_MS = 45_000L
        const val FADE_MS = 600L
        const val REFRESH_MS = 3 * 60 * 60 * 1000L
        const val CHECK_MS = 30 * 60 * 1000L
    }
}
