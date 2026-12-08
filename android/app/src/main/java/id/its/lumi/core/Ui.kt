package id.its.lumi.core

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

// Helper kecil untuk membangun UI lewat kode (tanpa XML, tanpa AndroidX).
// Satu gaya: kartu putih membulat, pil, teks Nunito.

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Number): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
fun View.dp(v: Number): Int = context.dp(v)

/** Animasi dimatikan kalau pengguna memilih "hapus animasi" di Aksesibilitas. */
fun motionOn(): Boolean = ValueAnimator.areAnimatorsEnabled()

fun shape(color: Int, radius: Float, strokeColor: Int? = null, strokeWidth: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
        if (strokeColor != null) setStroke(strokeWidth, strokeColor)
    }

fun circle(color: Int, strokeColor: Int? = null, strokeWidth: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        if (strokeColor != null) setStroke(strokeWidth, strokeColor)
    }

/** LayoutParams untuk anak LinearLayout. */
fun <T : View> T.lp(w: Int = MATCH, h: Int = WRAP, weight: Float = 0f, top: Int = 0, bottom: Int = 0, start: Int = 0, end: Int = 0, gravity: Int = -1): T {
    layoutParams = LinearLayout.LayoutParams(w, h, weight).apply {
        setMargins(dp(start), dp(top), dp(end), dp(bottom))
        if (gravity != -1) this.gravity = gravity
    }
    return this
}

/** LayoutParams untuk anak FrameLayout. */
fun <T : View> T.flp(w: Int = MATCH, h: Int = WRAP, gravity: Int = Gravity.TOP or Gravity.START, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0): T {
    layoutParams = FrameLayout.LayoutParams(w, h, gravity).apply { setMargins(dp(l), dp(t), dp(r), dp(b)) }
    return this
}

fun Context.vbox(padH: Int = 0, padV: Int = 0, block: LinearLayout.() -> Unit = {}): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(padH), dp(padV), dp(padH), dp(padV))
        block()
    }

fun Context.hbox(gravity: Int = Gravity.CENTER_VERTICAL, block: LinearLayout.() -> Unit = {}): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        this.gravity = gravity
        block()
    }

fun Context.frame(block: FrameLayout.() -> Unit = {}): FrameLayout = FrameLayout(this).apply(block)

fun Context.scroll(child: View): ScrollView = ScrollView(this).apply {
    isVerticalScrollBarEnabled = false
    isFillViewport = true
    overScrollMode = View.OVER_SCROLL_NEVER
    addView(child)
}

fun Context.hscroll(child: View): HorizontalScrollView = HorizontalScrollView(this).apply {
    isHorizontalScrollBarEnabled = false
    overScrollMode = View.OVER_SCROLL_NEVER
    clipToPadding = false
    addView(child)
}

enum class T(val sp: Float, val bold: Boolean) {
    DISPLAY(32f, true), H1(26f, true), TITLE(20f, true), SUB(16f, true), BODY(16f, false), SMALL(13f, false), LABEL(12f, true)
}

fun Context.text(s: CharSequence, t: T = T.BODY, color: Int = C.INK, block: TextView.() -> Unit = {}): TextView =
    TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, t.sp)
        typeface = if (t.bold) Fonts.bold else Fonts.regular
        setTextColor(color)
        setLineSpacing(0f, if (t == T.BODY || t == T.SMALL) 1.35f else 1.12f)
        includeFontPadding = false
        block()
    }

fun Context.icon(code: String, sizeDp: Float = 24f, color: Int = C.INK): TextView =
    TextView(this).apply {
        text = code
        typeface = Fonts.icons
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizeDp)
        setTextColor(color)
        gravity = Gravity.CENTER
        includeFontPadding = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

/** Ikon di dalam lingkaran berwarna. */
fun Context.iconDot(code: String, bg: Int, fg: Int = C.PRIMARY_STRONG, size: Int = 44): TextView =
    icon(code, size * 0.5f, fg).apply {
        background = circle(bg)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

/** Mengecil 3% saat ditekan, supaya ketukan terasa diterima. */
@SuppressLint("ClickableViewAccessibility")
fun View.pressable(onClick: () -> Unit): View {
    isClickable = true
    isFocusable = true
    setOnClickListener { onClick() }
    setOnTouchListener { v, e ->
        if (!motionOn()) return@setOnTouchListener false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(Motion.FAST).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(Motion.FAST).start()
        }
        false
    }
    return this
}

enum class Btn { PRIMARY, WHITE, OUTLINE, TEXT, DANGER, INK }

fun Context.button(label: String, style: Btn = Btn.PRIMARY, iconCode: String? = null, height: Int = 52, onClick: () -> Unit): View {
    val (bg, fg) = when (style) {
        Btn.PRIMARY -> C.PRIMARY to C.BG
        Btn.WHITE -> C.BG to C.PRIMARY_STRONG
        Btn.OUTLINE -> C.BG to C.INK
        Btn.TEXT -> 0 to C.PRIMARY_STRONG
        Btn.DANGER -> C.DANGER to C.BG
        Btn.INK -> C.INK to C.BG
    }
    return hbox(Gravity.CENTER) {
        minimumHeight = dp(height)
        setPadding(dp(24), 0, dp(24), 0)
        background = when (style) {
            Btn.TEXT -> null
            Btn.OUTLINE -> shape(bg, dp(999).toFloat(), C.LINE, dp(1.5))
            else -> shape(bg, dp(999).toFloat())
        }
        if (iconCode != null) addView(icon(iconCode, 22f, fg).lp(WRAP, WRAP, end = 8))
        addView(text(label, T.SUB, fg))
        contentDescription = label
        pressable(onClick)
    }
}

/** Kartu putih membulat (radius 24). */
fun Context.card(bg: Int = C.BG, pad: Int = 16, stroke: Boolean = false, block: LinearLayout.() -> Unit): LinearLayout =
    vbox(pad, pad) {
        background = shape(bg, dp(24).toFloat(), if (stroke) C.LINE else null, dp(1))
        block()
    }

fun Context.chip(label: String, selected: Boolean, iconCode: String? = null, onClick: () -> Unit): View =
    hbox(Gravity.CENTER) {
        minimumHeight = dp(44)
        setPadding(dp(14), 0, dp(14), 0)
        background = shape(if (selected) C.BAND else C.BG, dp(999).toFloat(), if (selected) C.PRIMARY else C.LINE, dp(1))
        if (iconCode != null) addView(icon(iconCode, 18f, C.PRIMARY_STRONG).lp(WRAP, WRAP, end = 6))
        addView(text(label, T.SUB, C.INK) { setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f) })
        isSelected = selected
        contentDescription = label
        pressable(onClick)
    }

fun Context.badge(verified: Boolean, label: String): View {
    val fg = if (verified) C.SAFE_FG else C.WARN_FG
    return hbox(Gravity.CENTER) {
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = shape(if (verified) C.SAFE_BG else C.WARN_BG, dp(999).toFloat())
        addView(icon(if (verified) Ic.VERIFIED else Ic.HELP_OUTLINE, 16f, fg).lp(WRAP, WRAP, end = 4))
        addView(text(label, T.LABEL, fg) { setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f) })
    }
}

fun Context.field(label: String, value: String = "", hint: String = "", number: Boolean = false, secret: Boolean = false, lines: Int = 1, max: Int = 120): EditText =
    EditText(this).apply {
        setText(value)
        this.hint = if (hint.isNotEmpty()) hint else label
        contentDescription = label
        typeface = Fonts.regular
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(C.INK)
        setHintTextColor(C.MUTED)
        background = shape(C.BG, dp(16).toFloat(), C.LINE, dp(1))
        setPadding(dp(18), dp(14), dp(18), dp(14))
        filters = arrayOf(android.text.InputFilter.LengthFilter(max))
        inputType = when {
            number && secret -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            number -> InputType.TYPE_CLASS_PHONE
            lines > 1 -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        if (lines > 1) {
            minLines = lines
            gravity = Gravity.TOP or Gravity.START
        } else {
            maxLines = 1
        }
    }

/** Label kecil di atas field. */
fun Context.labeled(label: String, field: View, helper: String? = null): LinearLayout = vbox {
    addView(text(label, T.LABEL, C.MUTED).lp(bottom = 6, start = 4))
    addView(field.lp())
    if (helper != null) addView(text(helper, T.SMALL, C.MUTED).lp(top = 6, start = 4))
}

fun Context.toggleRow(title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit): View {
    val sw = android.widget.Switch(this).apply {
        isChecked = on
        contentDescription = title
        setOnCheckedChangeListener { _, v -> onChange(v) }
    }
    return hbox {
        setPadding(0, dp(10), 0, dp(10))
        addView(vbox {
            addView(text(title, T.SUB))
            addView(text(sub, T.SMALL, C.MUTED).lp(top = 2))
        }.lp(0, WRAP, 1f, end = 12))
        addView(sw.lp(WRAP, WRAP))
    }
}

/** Muncul naik + memudar sekali saat layar dibuka, berurutan per index. */
fun <V : View> V.enter(index: Int = 0): V {
    if (!motionOn()) return this
    alpha = 0f
    translationY = dp(16).toFloat()
    animate().alpha(1f).translationY(0f).setStartDelay(120L + Motion.STAGGER * index.coerceAtMost(8))
        .setDuration(Motion.SLOW).setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
    return this
}

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

fun Context.space(h: Int): View = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }

fun formatCountdown(ms: Long): String {
    if (ms <= 0) return "00:00"
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}
