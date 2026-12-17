package dev.chemtv

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * "Flow" body: the graphic sits bottom-left at its natural shape, the authors/QR block sits
 * bottom-right, and the abstract fills the top and flows down the space beside them.
 * The abstract's type size is chosen per paper so the text fills the L-shaped area.
 */
class FlowBody(ctx: Context) : ViewGroup(ctx) {
    val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    val text = FlowText(ctx)
    var block: View? = null
        set(v) {
            field?.let { removeView(it) }
            field = v
            v?.let { addView(it) }
            requestLayout()
        }

    /** Graphic width/height ratio, or null when the paper has no graphic. */
    var aspect: Float? = null
        set(v) { field = v; requestLayout() }

    private val gapH = 72
    private val gapV = 36

    companion object {
        const val BLOCK_MIN = 440
        const val TEXT_BASE = 27f
        const val TEXT_MAX = 31f
    }

    init {
        addView(text)
        addView(image)
    }

    private var iw = 0
    private var ih = 0
    private var bw = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val a = aspect
        if (a == null || a <= 0f) {
            iw = 0; ih = 0
        } else {
            val maxW = w * 0.7f
            val maxH = h * (if (a < 1.2f) 0.85f else 0.62f)
            if (a >= maxW / maxH) { iw = maxW.roundToInt(); ih = (maxW / a).roundToInt() }
            else { ih = maxH.roundToInt(); iw = (maxH * a).roundToInt() }
        }
        bw = min(600, max(BLOCK_MIN, w - (if (iw > 0) iw + gapH else 0)))
        text.maxSize = TEXT_BASE
        block?.measure(MeasureSpec.makeMeasureSpec(bw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST))
        val bh = block?.measuredHeight ?: 0
        fun region() = FlowText.Region(w, h,
            leftW = if (iw > 0) iw + gapH else 0, leftFromY = h - ih - gapV,
            rightW = if (bh > 0) bw + gapH else 0, rightFromY = h - bh - gapV)

        var laid = text.prepare(region())
        // If the abstract ends well above the graphic, grow the graphic into the empty space.
        if (a != null && a > 0f && laid != null) {
            val free = (h - ih - gapV) - laid.height
            if (free > 24) {
                val maxIw = min(w * 0.82f, (w - BLOCK_MIN - gapH).toFloat())
                var nh = min(h * 0.85f, (ih + free - 8).toFloat())
                var nw = nh * a
                if (nw > maxIw) { nw = maxIw; nh = nw / a }
                if (nh > ih) {
                    iw = nw.roundToInt(); ih = nh.roundToInt()
                    bw = min(600, max(BLOCK_MIN, w - iw - gapH))
                    block?.measure(MeasureSpec.makeMeasureSpec(bw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST))
                    laid = text.prepare(region())
                }
            }
        }
        // Still a gap (a wide graphic that hit its width limit)? Let the abstract grow a little to close it.
        if (a != null && a > 0f) {
            while (laid != null && text.maxSize < TEXT_MAX) {
                val freeNow = (h - ih - gapV) - laid.height
                if (freeNow < text.paint.textSize * 1.6f) break
                text.maxSize += 1f
                val next = text.prepare(region())
                if (next == null || next.height > h - ih - gapV) { text.maxSize -= 1f; laid = text.prepare(region()); break }
                laid = next
            }
        }
        image.measure(MeasureSpec.makeMeasureSpec(iw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ih, MeasureSpec.EXACTLY))
        text.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        text.layout(0, 0, w, h)
        image.layout(0, h - ih, iw, h)
        block?.let { it.layout(w - it.measuredWidth, h - it.measuredHeight, w, h) }
    }
}

class FlowText(ctx: Context) : View(ctx) {
    data class Region(val w: Int, val h: Int, val leftW: Int, val leftFromY: Int, val rightW: Int, val rightFromY: Int)

    var region: Region? = null
        set(v) { if (v != field) { field = v; laid = null } }
    var text: CharSequence = ""
        set(v) { field = v; laid = null; invalidate() }
    val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG)
    var maxSize = 27f
        set(v) { if (v != field) { field = v; laid = null } }
    var minSize = 20f
    var lineMult = 1.5f
    private var laid: StaticLayout? = null

    private fun build(r: Region): StaticLayout? {
        if (text.isEmpty() || r.w <= 0 || r.h <= 0) return null
        var size = maxSize
        while (true) {
            paint.textSize = size
            val lh = paint.getFontMetricsInt(null) * lineMult
            val n = max(1, (r.h / lh).toInt())
            val left = IntArray(n + 1)
            val right = IntArray(n + 1)
            var usable = n
            for (i in 0..n) {
                val bottom = (i + 1) * lh
                left[i] = if (r.leftW > 0 && bottom > r.leftFromY) r.leftW else 0
                right[i] = if (r.rightW > 0 && bottom > r.rightFromY) r.rightW else 0
                if (i < usable && r.w - left[i] - right[i] < 240) usable = i
            }
            usable = min(usable, n)
            val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, r.w)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, lineMult)
                .setIncludePad(false)
                .setIndents(left, right)
            val l = builder.build()
            if ((l.lineCount <= usable && l.height <= r.h) || size <= minSize) {
                if (l.lineCount <= usable) return l
                return StaticLayout.Builder.obtain(text, 0, text.length, paint, r.w)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(0f, lineMult)
                    .setIncludePad(false)
                    .setIndents(left, right)
                    .setMaxLines(max(1, usable))
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .build()
            }
            size -= 1f
        }
    }

    /** Lay the text out for [r] now (used by FlowBody to size the graphic). */
    fun prepare(r: Region): StaticLayout? {
        region = r
        return laid ?: build(r).also { laid = it }
    }

    override fun onDraw(canvas: Canvas) {
        val r = region ?: return
        val l = laid ?: build(r).also { laid = it } ?: return
        l.draw(canvas)
    }
}

/** Graph-paper background for the Lab notebook theme. */
class GridDrawable(private val bg: Int, lineColor: Int, private val step: Int = 32) : Drawable() {
    private val p = Paint().apply { color = lineColor; strokeWidth = 1f }

    override fun draw(canvas: Canvas) {
        canvas.drawColor(bg)
        val b = bounds
        var x = b.left.toFloat()
        while (x < b.right) { canvas.drawLine(x, b.top.toFloat(), x, b.bottom.toFloat(), p); x += step }
        var y = b.top.toFloat()
        while (y < b.bottom) { canvas.drawLine(b.left.toFloat(), y, b.right.toFloat(), y, p); y += step }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
