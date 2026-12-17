package dev.chemtv

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Theme + seconds-per-paper panel, opened with OK (or Menu) on the remote from the ChemTV app. */
class SettingsPanel(
    private val ctx: Context,
    private val settings: Settings,
    private val onChange: () -> Unit,
    private val onRefresh: () -> Unit,
) : FrameLayout(ctx) {
    private val panelBg = Color.parseColor("#161B21")
    private val text = Color.parseColor("#E4DFD6")
    private val muted = Color.parseColor("#7E8790")
    private val line = Color.parseColor("#2A313A")
    private val accent = Color.parseColor("#C98A35")
    private val onAccent = Color.parseColor("#0A0D11")

    private val themeRows = mutableListOf<Pair<String, LinearLayout>>()
    private val secondChips = mutableListOf<Pair<Int, TextView>>()
    private val panel = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(panelBg, 22f).apply { setStroke(1, line) }
        setPadding(32, 32, 32, 32)
    }

    init {
        setBackgroundColor(Color.parseColor("#B805070A"))
        visibility = View.GONE
        isClickable = true

        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        head.addView(label("ChemTV settings", 28f, text, 600), LinearLayout.LayoutParams(0, WRAP, 1f))
        head.addView(label("Back to close", 15f, muted, 400))
        panel.addView(head)

        panel.addView(section("THEME"), LinearLayout.LayoutParams(MATCH, WRAP).margins(t = 24, b = 6))
        for ((id, name) in Settings.THEME_CHOICES) {
            val sub = when (id) {
                "auto" -> Sun.todayText(System.currentTimeMillis())
                "day" -> "paper gray, always"
                "night" -> "dark, graphics inverted"
                "notebook" -> "graph paper"
                else -> "chalk-line graphics"
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(22, 14, 22, 14)
                isFocusable = true
                isClickable = true
                addView(label(name, 22f, text, 500), LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(label(sub, 16f, muted, 400))
                setOnClickListener { settings.themeChoice = id; refreshStates(); onChange() }
                setOnFocusChangeListener { _, _ -> refreshStates() }
            }
            themeRows += id to row
            panel.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).margins(t = 4))
        }

        panel.addView(section("SECONDS PER PAPER"), LinearLayout.LayoutParams(MATCH, WRAP).margins(t = 24, b = 8))
        val chips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        for (s in Settings.SECONDS) {
            val chip = label("$s", 20f, text, 500).apply {
                setPadding(20, 10, 20, 10)
                isFocusable = true
                isClickable = true
                setOnClickListener { settings.secondsPerPaper = s; refreshStates(); onChange() }
                setOnFocusChangeListener { _, _ -> refreshStates() }
            }
            secondChips += s to chip
            chips.addView(chip, LinearLayout.LayoutParams(WRAP, WRAP).margins(r = 10))
        }
        panel.addView(chips)

        val refresh = label("Refresh papers now", 20f, text, 500).apply {
            setPadding(22, 14, 22, 14)
            isFocusable = true
            isClickable = true
            setOnClickListener { onRefresh() }
            setOnFocusChangeListener { v, f -> v.background = if (f) outline() else null }
        }
        panel.addView(refresh, LinearLayout.LayoutParams(MATCH, WRAP).margins(t = 24))

        addView(panel, LayoutParams(640, WRAP, Gravity.END or Gravity.TOP).margins(t = 96, r = 96))
        refreshStates()
    }

    val isOpen: Boolean get() = visibility == View.VISIBLE

    fun open() {
        visibility = View.VISIBLE
        refreshStates()
        (themeRows.firstOrNull { it.first == settings.themeChoice }?.second ?: themeRows.first().second).requestFocus()
    }

    fun close() {
        visibility = View.GONE
        findFocus()?.clearFocus()
    }

    private fun refreshStates() {
        for ((id, row) in themeRows) {
            val selected = id == settings.themeChoice
            row.background = when {
                selected -> rounded(accent, 12f).also { if (row.isFocused) it.setStroke(3, text) }
                row.isFocused -> outline()
                else -> null
            }
            for (i in 0 until row.childCount) (row.getChildAt(i) as? TextView)?.setTextColor(
                if (selected) onAccent else if (i == 0) text else muted)
        }
        for ((s, chip) in secondChips) {
            val selected = s == settings.secondsPerPaper
            chip.background = when {
                selected -> rounded(accent, 10f).also { if (chip.isFocused) it.setStroke(3, text) }
                chip.isFocused -> outline()
                else -> rounded(Color.TRANSPARENT, 10f).apply { setStroke(1, line) }
            }
            chip.setTextColor(if (selected) onAccent else text)
        }
    }

    private fun outline() = GradientDrawable().apply { cornerRadius = 12f; setStroke(3, text) }

    private fun section(t: String) = label(t, 14f, muted, 500).apply { letterSpacing = 0.08f }

    private fun label(t: String, size: Float, color: Int, weight: Int) = TextView(ctx).apply {
        text = t; px(size); setTextColor(color); typeface = Fonts.sans(ctx, weight); includeFontPadding = false
    }

    companion object {
        private const val MATCH = android.view.ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
