package dev.chemtv

import android.content.Context
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** How a paper's graphic (black lines on white) is blended into the page. */
enum class GraphicMode { MULTIPLY, INVERT_SCREEN, INVERT_SCREEN_GRAY }

data class Theme(
    val id: String,
    val name: String,
    val bg: Int,
    val text: Int,
    val title: Int,
    val body: Int,
    val muted: Int,
    val line: Int,
    val track: Int,
    val accent: Int,
    val qrBg: Int,
    val qrFg: Int,
    val graphic: GraphicMode,
    val grid: Int? = null,
    val dark: Boolean,
) {
    /** Dot colour for a topic tag. */
    fun topicColor(topic: String): Int {
        val t = topic.lowercase()
        val (light, darkC) = when {
            "cross" in t || "c–n" in t || "c-n" in t -> "#2F6FB0" to "#6FA8E6"
            "bioisost" in t || "sp3" in t -> "#2E8B57" to "#5CC08A"
            "late" in t -> "#7A4DB3" to "#B08AE6"
            else -> "#8A8F96" to "#9AA3AD"
        }
        return Color.parseColor(if (dark) darkC else light)
    }

    /**
     * Colour filter that makes the graphic's white background vanish into the page:
     * light themes multiply (white -> page colour); dark themes invert, keep hues
     * (180° hue rotation), dim, then "screen" onto the page colour.
     */
    fun graphicFilter(): ColorMatrixColorFilter {
        val r = Color.red(bg) / 255f
        val g = Color.green(bg) / 255f
        val b = Color.blue(bg) / 255f
        val m = ColorMatrix()
        when (graphic) {
            GraphicMode.MULTIPLY -> m.setScale(r, g, b, 1f)
            GraphicMode.INVERT_SCREEN, GraphicMode.INVERT_SCREEN_GRAY -> {
                m.set(floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f,
                ))
                if (graphic == GraphicMode.INVERT_SCREEN_GRAY) {
                    m.postConcat(ColorMatrix().apply { setSaturation(0f) })
                    m.postConcat(ColorMatrix().apply { setScale(1.1f, 1.1f, 1.1f, 1f) })
                } else {
                    m.postConcat(hueRotate180())
                    m.postConcat(ColorMatrix().apply { setScale(0.86f, 0.86f, 0.86f, 1f) })
                }
                // screen onto the page: out = x * (1 - page) + page
                m.postConcat(ColorMatrix(floatArrayOf(
                    1f - r, 0f, 0f, 0f, 255f * r,
                    0f, 1f - g, 0f, 0f, 255f * g,
                    0f, 0f, 1f - b, 0f, 255f * b,
                    0f, 0f, 0f, 1f, 0f,
                )))
            }
        }
        return ColorMatrixColorFilter(m)
    }

    private fun hueRotate180(): ColorMatrix {
        // feColorMatrix hueRotate(180°): cos = -1, sin = 0
        val c = -1f
        return ColorMatrix(floatArrayOf(
            0.213f + c * 0.787f, 0.715f - c * 0.715f, 0.072f - c * 0.072f, 0f, 0f,
            0.213f - c * 0.213f, 0.715f + c * 0.285f, 0.072f - c * 0.072f, 0f, 0f,
            0.213f - c * 0.213f, 0.715f - c * 0.715f, 0.072f + c * 0.928f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ))
    }

    companion object {
        private fun c(hex: String) = Color.parseColor(hex)

        val DAY = Theme("day", "Day", c("#EEF0F2"), c("#1A1D21"), c("#111418"), c("#2B3036"), c("#5B636C"),
            c("#BFC5CC"), c("#D5D9DE"), c("#B0650A"), c("#FFFFFF"), c("#0D1014"), GraphicMode.MULTIPLY, dark = false)
        val NIGHT = Theme("night", "Night", c("#0A0D11"), c("#D9D4CB"), c("#E4DFD6"), c("#B9BDC2"), c("#7E8790"),
            c("#2A313A"), c("#1A2028"), c("#C98A35"), c("#D9D4CB"), c("#0A0D11"), GraphicMode.INVERT_SCREEN, dark = true)
        val NOTEBOOK = Theme("notebook", "Lab notebook", c("#F3EEDC"), c("#1E2A4A"), c("#18223F"), c("#2C3756"),
            c("#5D6782"), c("#AFC0DA"), c("#DCD5BD"), c("#C2362F"), c("#FFFDF6"), c("#1E2A4A"),
            GraphicMode.MULTIPLY, grid = c("#D6E0EE"), dark = false)
        val CHALK = Theme("chalk", "Chalkboard", c("#22302A"), c("#ECEDE4"), c("#F3F3EA"), c("#D7DBD2"), c("#9DAA9F"),
            c("#4B5D54"), c("#33443C"), c("#F2CF63"), c("#ECEDE4"), c("#22302A"), GraphicMode.INVERT_SCREEN_GRAY,
            dark = true)

        val ALL = listOf(DAY, NIGHT, NOTEBOOK, CHALK)
    }
}

/** User settings, shared by the screensaver and the settings panel. */
class Settings(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("chemtv", Context.MODE_PRIVATE)

    var themeChoice: String
        get() = prefs.getString("theme", "auto") ?: "auto"
        set(v) = prefs.edit().putString("theme", v).apply()

    var secondsPerPaper: Int
        get() = prefs.getInt("seconds", 45)
        set(v) = prefs.edit().putInt("seconds", v).apply()

    /** The theme to show right now (Auto follows sunrise/sunset). */
    fun currentTheme(now: Long = System.currentTimeMillis()): Theme = when (themeChoice) {
        "day" -> Theme.DAY
        "night" -> Theme.NIGHT
        "notebook" -> Theme.NOTEBOOK
        "chalk" -> Theme.CHALK
        else -> if (Sun.isDaytime(now)) Theme.DAY else Theme.NIGHT
    }

    companion object {
        val THEME_CHOICES = listOf("auto" to "Auto: day ↔ night", "day" to "Day", "night" to "Night",
            "notebook" to "Lab notebook", "chalk" to "Chalkboard")
        val SECONDS = listOf(30, 45, 60, 90, 120)
    }
}

/** Sunrise/sunset for the TV's location (San Francisco), via the standard sunrise equation. */
object Sun {
    var latitude = 37.7749
    var longitude = -122.4194

    private fun rad(d: Double) = d * PI / 180
    private fun deg(r: Double) = r * 180 / PI

    /** Sunrise and sunset (epoch ms) for the UTC calendar day containing [now]. */
    fun riseSet(now: Long): Pair<Long, Long>? {
        val jdNow = now / 86_400_000.0 + 2440587.5
        val n = floor(jdNow - 2451545.0 + 0.0008 + 0.5)
        val jStar = n - longitude / 360.0
        val m = (357.5291 + 0.98560028 * jStar) % 360
        val c = 1.9148 * sin(rad(m)) + 0.02 * sin(rad(2 * m)) + 0.0003 * sin(rad(3 * m))
        val lambda = (m + c + 180 + 102.9372) % 360
        val jTransit = 2451545.0 + jStar + 0.0053 * sin(rad(m)) - 0.0069 * sin(rad(2 * lambda))
        val decl = asin(sin(rad(lambda)) * sin(rad(23.4397)))
        val cosW = (sin(rad(-0.833)) - sin(rad(latitude)) * sin(decl)) / (cos(rad(latitude)) * cos(decl))
        if (cosW < -1 || cosW > 1) return null
        val w = deg(acos(cosW))
        val toMs = { j: Double -> ((j - 2440587.5) * 86_400_000.0).toLong() }
        return toMs(jTransit - w / 360) to toMs(jTransit + w / 360)
    }

    fun isDaytime(now: Long): Boolean {
        // Check today's and neighbouring days' windows (the UTC day boundary falls in the Pacific afternoon).
        for (offset in longArrayOf(-86_400_000L, 0L, 86_400_000L)) {
            val rs = riseSet(now + offset) ?: continue
            if (now in rs.first..rs.second) return true
        }
        return false
    }

    fun todayText(now: Long): String {
        val fmt = java.text.SimpleDateFormat("h:mm a", java.util.Locale.US)
        for (offset in longArrayOf(0L, 86_400_000L, -86_400_000L)) {
            val rs = riseSet(now + offset) ?: continue
            val local = java.util.Calendar.getInstance()
            local.timeInMillis = rs.first
            val today = java.util.Calendar.getInstance()
            if (local.get(java.util.Calendar.DAY_OF_YEAR) == today.get(java.util.Calendar.DAY_OF_YEAR)) {
                return "sunrise ${fmt.format(rs.first)} · sunset ${fmt.format(rs.second)}"
            }
        }
        return ""
    }
}
