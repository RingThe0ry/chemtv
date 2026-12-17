package dev.chemtv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlin.math.ceil
import kotlin.math.min

/** Design tokens from the "B · Gallery" mockup (all sizes are px on a 1920×1080 canvas). */
object Tok {
    val BG = Color.parseColor("#0D1014")
    val TITLE = Color.parseColor("#F3EEE6")
    val TEXT = Color.parseColor("#ECE7DF")
    val BODY = Color.parseColor("#D5D9DE")
    val SOFT = Color.parseColor("#C9CFD6")
    val MUTED = Color.parseColor("#9AA3AD")
    val LINE = Color.parseColor("#39424D")
    val TRACK = Color.parseColor("#232A32")
    val ACCENT = Color.parseColor("#E8A33D")
    const val W = 1920
    const val H = 1080
}

object Fonts {
    private val cache = HashMap<String, Typeface>()

    private fun load(ctx: Context, file: String, weight: Int, fallback: Typeface, italic: Boolean = false): Typeface {
        val key = "$file/$weight"
        cache[key]?.let { return it }
        val tf = try {
            val has = ctx.assets.list("fonts")?.contains(file) == true
            if (has) Typeface.Builder(ctx.assets, "fonts/$file")
                .setFontVariationSettings("'wght' $weight")
                .setWeight(weight)
                .build()
            else null
        } catch (e: Exception) { null } ?: if (android.os.Build.VERSION.SDK_INT >= 28) {
            Typeface.create(fallback, weight, italic)
        } else {
            Typeface.create(fallback, if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)
        }
        cache[key] = tf
        return tf
    }

    fun sans(ctx: Context, weight: Int = 400) = load(ctx, "Outfit.ttf", weight, Typeface.SANS_SERIF)
    fun serif(ctx: Context, weight: Int = 600) = load(ctx, "SourceSerif4.ttf", weight, Typeface.SERIF)
    fun mono(ctx: Context) = load(ctx, "JetBrainsMono.ttf", 400, Typeface.MONOSPACE)
}

fun TextView.px(size: Float) = setTextSize(TypedValue.COMPLEX_UNIT_PX, size)

fun pill(ctx: Context, label: String): TextView = TextView(ctx).apply {
    text = label
    px(16f)
    setTextColor(Tok.SOFT)
    typeface = Fonts.sans(ctx, 400)
    setPadding(14, 6, 14, 6)
    includeFontPadding = false
    background = GradientDrawable().apply {
        cornerRadius = 999f
        setStroke(1, Tok.LINE)
    }
}

fun rounded(color: Int, radius: Float) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius
}

fun qrBitmap(text: String, sizePx: Int, fg: Int = Tok.BG, bg: Int = Color.WHITE): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
    val small = Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888)
    for (y in 0 until m.height) for (x in 0 until m.width) {
        small.setPixel(x, y, if (m.get(x, y)) fg else bg)
    }
    return Bitmap.createScaledBitmap(small, sizePx, sizePx, false)
}

private fun buildLayout(text: CharSequence, paint: TextPaint, width: Int, mult: Float, maxLines: Int = Int.MAX_VALUE): StaticLayout =
    StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(1))
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(0f, mult)
        .setIncludePad(false)
        .setMaxLines(maxLines)
        .setEllipsize(if (maxLines == Int.MAX_VALUE) null else TextUtils.TruncateAt.END)
        .build()

/** TextView that shrinks from maxSize to minSize to fit in [targetLines], then ellipsizes. */
class FitTextView(ctx: Context, private val maxSize: Float, private val minSize: Float, private val targetLines: Int) : TextView(ctx) {
    init {
        px(maxSize)
        maxLines = targetLines
        ellipsize = TextUtils.TruncateAt.END
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        if (w > 0 && !text.isNullOrEmpty()) {
            var size = maxSize
            val p = TextPaint(paint)
            while (size > minSize) {
                p.textSize = size
                if (buildLayout(text, p, w, lineSpacingMultiplier).lineCount <= targetLines) break
                size -= 1f
            }
            if (textSize != size) setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/** Draws text flowed into two columns, shrinking (then truncating) to fit its box. */
class TwoColumnTextView(ctx: Context) : View(ctx) {
    var text: String = ""
        set(v) { field = v; layoutCache = null; invalidate() }
    val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { color = Tok.BODY }
    var maxSize = 19f
    var minSize = 15f
    var lineMult = 1.55f
    var gap = 48

    private var layoutCache: StaticLayout? = null
    private var perCol = 0
    private var cacheKey = ""

    private fun fit(w: Int, h: Int) {
        val key = "$w/$h/${text.hashCode()}"
        if (layoutCache != null && key == cacheKey) return
        cacheKey = key
        val colW = (w - gap) / 2
        var size = maxSize
        while (true) {
            paint.textSize = size
            val l = buildLayout(text, paint, colW, lineMult)
            val half = ceil(l.lineCount / 2.0).toInt().coerceAtLeast(1)
            if (l.getLineBottom(half - 1) <= h || size <= minSize) {
                if (l.getLineBottom(half - 1) <= h) {
                    layoutCache = l; perCol = half; return
                }
                // Still too long at the smallest size: keep what fits and end with an ellipsis.
                var fitLines = 0
                while (fitLines < l.lineCount && l.getLineBottom(fitLines) <= h) fitLines++
                val total = (fitLines * 2).coerceAtLeast(1)
                val truncated = buildLayout(text, paint, colW, lineMult, total)
                layoutCache = truncated
                perCol = fitLines.coerceAtLeast(1)
                return
            }
            size -= 0.5f
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (text.isEmpty() || width == 0 || height == 0) return
        fit(width, height)
        val l = layoutCache ?: return
        val colW = (width - gap) / 2
        val splitTop = if (perCol < l.lineCount) l.getLineTop(perCol) else l.height
        canvas.save()
        canvas.clipRect(0, 0, colW, splitTop)
        l.draw(canvas)
        canvas.restore()
        if (perCol < l.lineCount) {
            canvas.save()
            canvas.translate((colW + gap).toFloat(), -splitTop.toFloat())
            canvas.clipRect(0, splitTop, colW, splitTop + height)
            l.draw(canvas)
            canvas.restore()
        }
    }
}

/** Lays its single child out at 1920×1080 and scales it to fit the screen (letterboxed). */
class DesignFrame(ctx: Context) : FrameLayout(ctx) {
    val stage = FrameLayout(ctx).apply {
        setBackgroundColor(Tok.BG)
        pivotX = 0f
        pivotY = 0f
    }

    init {
        setBackgroundColor(Tok.BG)
        addView(stage, LayoutParams(Tok.W, Tok.H))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        stage.measure(
            MeasureSpec.makeMeasureSpec(Tok.W, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(Tok.H, MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        stage.layout(0, 0, Tok.W, Tok.H)
        val w = r - l
        val h = b - t
        val s = min(w / Tok.W.toFloat(), h / Tok.H.toFloat())
        stage.scaleX = s
        stage.scaleY = s
        stage.translationX = (w - Tok.W * s) / 2f
        stage.translationY = (h - Tok.H * s) / 2f
    }
}

fun <T : ViewGroup.MarginLayoutParams> T.margins(l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0): T = apply { setMargins(l, t, r, b) }
