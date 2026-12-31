package com.example.spectrum

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/**
 * Small UI kit shared by all screens (framework views only, the project has no AndroidX): one dark theme that
 * matches the wallpapers, cards, big touch targets, sliders with a live value and a plain-language hint.
 */
object Ui {
    val BG = Color.parseColor("#101015")
    val CARD = Color.parseColor("#1B1B24")
    val CARD2 = Color.parseColor("#2A2A36")
    val TEXT = Color.parseColor("#F1F1F5")
    val MUTED = Color.parseColor("#9A9AAC")
    val LINE = Color.parseColor("#3A3A48")
    val WARN = Color.parseColor("#FFC857")
    val ON_ACCENT = Color.parseColor("#101015")
    /** Accent colours: Spectrum is cool, Royal Mashup is warm, neutral screens use teal. */
    val ACCENT = Color.parseColor("#7FD6C2")
    val SPECTRUM = Color.parseColor("#6EC6FF")
    val ROYAL = Color.parseColor("#FFB04D")
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun Context.rounded(color: Int, radiusDp: Int, stroke: Int = 0): GradientDrawable = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radiusDp).toFloat()
    if (stroke != 0) setStroke(dp(1), stroke)
}

fun ripple(content: Drawable, color: Int = Color.parseColor("#33FFFFFF")): RippleDrawable =
    RippleDrawable(ColorStateList.valueOf(color), content, null)

fun Context.rippleRounded(fillColor: Int, radiusDp: Int, stroke: Int = 0, rippleColor: Int = Color.parseColor("#33FFFFFF")): Drawable =
    ripple(rounded(fillColor, radiusDp, stroke), rippleColor)

fun Context.label(text: String, sizeSp: Float = 14f, color: Int = Ui.TEXT, bold: Boolean = false): TextView =
    TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

/** Adds [child] with a top margin in dp. */
fun LinearLayout.add(child: View, topDp: Int = 0, context: Context = this.context): View {
    val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    lp.topMargin = context.dp(topDp)
    addView(child, lp)
    return child
}

/** Standard screen: dark background, header with a back arrow, scrolling column. [build] fills the column. */
fun Activity.screen(title: String, subtitle: String? = null, back: Boolean = true, build: LinearLayout.() -> Unit) {
    @Suppress("DEPRECATION")
    window.statusBarColor = Ui.BG
    @Suppress("DEPRECATION")
    window.navigationBarColor = Ui.BG
    val column = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(8), dp(16), dp(28))
    }
    val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    if (back) {
        header.addView(label("←", 22f).apply {
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            background = rippleRounded(Color.TRANSPARENT, 24)
            contentDescription = "Back"
            isClickable = true
            isFocusable = true
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(6) })
    }
    val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    titles.addView(label(title, 24f, bold = true))
    if (subtitle != null) titles.addView(label(subtitle, 13f, Ui.MUTED))
    header.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    column.add(header, 4)
    column.build()

    val scroll = ScrollView(this).apply { isFillViewport = true; addView(column) }
    val root = FrameLayout(this).apply {
        setBackgroundColor(Ui.BG)
        addView(scroll)
        setOnApplyWindowInsetsListener { v, ins ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val i = ins.getInsets(WindowInsets.Type.systemBars()); top = i.top; bottom = i.bottom
            } else {
                @Suppress("DEPRECATION") run { top = ins.systemWindowInsetTop; bottom = ins.systemWindowInsetBottom }
            }
            v.setPadding(0, top, 0, bottom)
            ins
        }
    }
    setContentView(root)
    // Must be called after setContentView() so DecorView is initialized before PhoneWindow.getInsetsController().
    if (Build.VERSION.SDK_INT >= 30) {
        window.insetsController?.setSystemBarsAppearance(
            0,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        )
    }
}

fun Context.card(strokeColor: Int = 0): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = rounded(Ui.CARD, 16, strokeColor)
    setPadding(dp(16), dp(14), dp(16), dp(14))
}

fun Context.primaryButton(text: String, accent: Int, onClick: () -> Unit): Button = Button(this).apply {
    this.text = text
    isAllCaps = false
    textSize = 15f
    setTypeface(typeface, Typeface.BOLD)
    setTextColor(Ui.ON_ACCENT)
    background = rippleRounded(accent, 14, rippleColor = Color.parseColor("#33000000"))
    stateListAnimator = null
    minHeight = dp(48)
    minimumHeight = dp(48)
    setOnClickListener { onClick() }
}

fun Context.secondaryButton(text: String, onClick: () -> Unit): Button = Button(this).apply {
    this.text = text
    isAllCaps = false
    textSize = 15f
    setTextColor(Ui.TEXT)
    background = rippleRounded(Color.TRANSPARENT, 14, Ui.LINE)
    stateListAnimator = null
    minHeight = dp(48)
    minimumHeight = dp(48)
    setOnClickListener { onClick() }
}

fun Context.badge(text: String, color: Int): TextView = label(text, 11f, Ui.ON_ACCENT, bold = true).apply {
    background = rounded(color, 20)
    setPadding(dp(10), dp(3), dp(10), dp(3))
}

/** A message strip with an action button, for things the user has to fix (e.g. audio permission). */
fun Context.banner(message: String, action: String, onAction: () -> Unit): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = rounded(Color.parseColor("#2B2412"), 14, Ui.WARN)
    setPadding(dp(14), dp(12), dp(14), dp(12))
    addView(label(message, 14f, Ui.TEXT))
    add(primaryButton(action, Ui.WARN, onAction), 10)
}

fun Context.sectionTitle(text: String): TextView = label(text.uppercase(), 12f, Ui.MUTED, bold = true).apply {
    setPadding(dp(4), dp(20), 0, dp(6))
    letterSpacing = 0.08f
}

/** Slider with the name on the left, the live value on the right and a hint line underneath. */
fun Context.sliderRow(
    title: String, hint: String, min: Int, max: Int, value: Int, unit: String, accent: Int,
    step: Int = 1, defaultValue: Int? = null, format: ((Int) -> String)? = null, onChange: (Int) -> Unit
): LinearLayout {
    fun show(v: Int): String {
        val base = format?.invoke(v) ?: "$v$unit"
        return if (defaultValue != null && v == defaultValue) "$base  default" else base
    }
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(10), 0, dp(6))
    }
    val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val valueView = label(show(min + Math.round((value - min).toFloat() / step) * step), 15f, accent, bold = true)
    top.addView(label(title, 15f).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
    top.addView(valueView)
    val bar = SeekBar(this).apply {
        this.max = (max - min) / step
        progress = Math.round((value - min).toFloat() / step).coerceIn(0, (max - min) / step)
        progressTintList = ColorStateList.valueOf(accent)
        thumbTintList = ColorStateList.valueOf(accent)
        progressBackgroundTintList = ColorStateList.valueOf(Ui.LINE)
        setPadding(dp(4), dp(8), dp(4), dp(8))
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                val v = min + p * step
                valueView.text = show(v)
                if (fromUser) onChange(v)
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
    }
    col.addView(top)
    col.addView(bar)
    col.addView(label(hint, 12f, Ui.MUTED))
    return col
}

/** Row of equal buttons where exactly one is selected (tabs, 60/30 fps, quality, Auto/Classic). */
fun Context.segmented(labels: List<String>, selected: Int, accent: Int, onSelect: (Int) -> Unit): LinearLayout {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        background = rounded(Ui.CARD2, 14)
        setPadding(dp(3), dp(3), dp(3), dp(3))
    }
    val items = ArrayList<TextView>()
    fun paint(sel: Int) {
        for ((i, t) in items.withIndex()) {
            val on = i == sel
            t.isSelected = on
            t.background = if (on) rippleRounded(accent, 11, rippleColor = Color.parseColor("#33000000"))
            else rippleRounded(Color.TRANSPARENT, 11)
            t.setTextColor(if (on) Ui.ON_ACCENT else Ui.TEXT)
            t.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
        }
    }
    for ((i, text) in labels.withIndex()) {
        val t = label(text, 13.5f).apply {
            gravity = Gravity.CENTER
            minHeight = dp(44)
            isClickable = true
            isFocusable = true
            setPadding(dp(6), dp(10), dp(6), dp(10))
            setOnClickListener { paint(i); onSelect(i) }
        }
        items.add(t)
        row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
    paint(selected)
    return row
}

/** Scrolling row of pill chips; [selected] = -1 shows none selected ("custom"). Returns the view and a setter. */
class ChipRow(val view: HorizontalScrollView, private val chips: List<TextView>, private val accent: Int, private val ctx: Context) {
    fun select(index: Int) {
        for ((i, c) in chips.withIndex()) {
            val on = i == index
            c.isSelected = on
            c.background = ctx.rippleRounded(
                if (on) accent else Ui.CARD2,
                20,
                rippleColor = if (on) Color.parseColor("#33000000") else Color.parseColor("#33FFFFFF")
            )
            c.setTextColor(if (on) Ui.ON_ACCENT else Ui.TEXT)
            c.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
        }
    }
}

fun Context.chipRow(labels: List<String>, accent: Int, onPick: (Int) -> Unit): ChipRow {
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val chips = ArrayList<TextView>()
    lateinit var holder: ChipRow
    for ((i, text) in labels.withIndex()) {
        val c = label(text, 14f).apply {
            setPadding(dp(16), dp(9), dp(16), dp(9))
            minHeight = dp(40)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { holder.select(i); onPick(i) }
        }
        chips.add(c)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.rightMargin = dp(8)
        row.addView(c, lp)
    }
    val scroller = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    holder = ChipRow(scroller, chips, accent, this)
    holder.select(-1)
    return holder
}
