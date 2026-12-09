package id.its.lumi.screens

import android.app.AlertDialog
import android.app.Dialog
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import id.its.lumi.MainActivity
import id.its.lumi.Screen
import id.its.lumi.core.C
import id.its.lumi.core.Fonts
import id.its.lumi.core.Ic
import id.its.lumi.core.MATCH
import id.its.lumi.core.T
import id.its.lumi.core.WRAP
import id.its.lumi.core.dp
import id.its.lumi.core.field
import id.its.lumi.core.flp
import id.its.lumi.core.hbox
import id.its.lumi.core.icon
import id.its.lumi.core.lp
import id.its.lumi.core.motionOn
import id.its.lumi.core.pressable
import id.its.lumi.core.scroll
import id.its.lumi.core.shape
import id.its.lumi.core.text
import id.its.lumi.core.vbox
import id.its.lumi.widgets.FirefliesView
import id.its.lumi.widgets.LumiMascotView
import id.its.lumi.widgets.Mood
import id.its.lumi.widgets.parseColorOr
import id.its.lumi.state.AppState
import java.io.File

/** Karakter milik pengguna (bentuk, warna, aksesori, tahap evolusi dari profil). */
fun myLumi(ctx: android.content.Context, mood: Mood = Mood.CALM): LumiMascotView {
    val c = AppState.profile.character
    return LumiMascotView(ctx, parseColorOr(c.color), c.stage, mood, c.shape, c.accessories)
}

class SplashScreen(act: MainActivity) : Screen(act) {
    override fun build(): View = act.run {
        FrameLayout(this).apply {
            setBackgroundColor(C.BAND)
            addView(FirefliesView(context, 12).flp(MATCH, MATCH))
            addView(LumiMascotView(context, mood = Mood.HAPPY).flp(dp(150), dp(150), Gravity.CENTER))
        }
    }
}

/** Bar atas dengan tombol kembali. */
fun Screen.topBar(title: String, onBack: (() -> Unit)? = { act.pop() }, dark: Boolean = false): View = act.run {
    hbox {
        setPadding(dp(8), act.topInset + dp(4), dp(16), dp(4))
        if (onBack != null) {
            addView(icon(Ic.ARROW_BACK, 24f, if (dark) C.BG else C.INK).apply {
                contentDescription = "Kembali"
                pressable(onBack)
            }.lp(dp(48), dp(48)))
        } else addView(View(context).lp(dp(16), 1))
        addView(text(title, T.TITLE, if (dark) C.BG else C.INK).lp(0, WRAP, 1f, start = 4))
    }
}

/** Halaman biasa: bar atas + isi yang bisa digulir. */
fun Screen.page(title: String, bg: Int = C.BG, content: LinearLayout.() -> Unit): View = act.run {
    vbox {
        setBackgroundColor(bg)
        addView(topBar(title))
        addView(scroll(vbox(24, 8) {
            content()
            addView(View(context).lp(MATCH, dp(32)))
        }).lp(MATCH, 0, 1f))
    }
}

fun Screen.section(title: String): View = act.text(title, T.TITLE).lp(top = 24, bottom = 10)

/**
 * Empty state yang hidup: Lumi tidur/tenang dikelilingi kunang-kunang.
 * Dipakai di tempat yang biasanya cuma tulisan "kosong".
 */
fun Screen.emptyState(title: String, body: String, mood: Mood = Mood.SLEEPY): View = act.run {
    FrameLayout(this).apply {
        background = shape(C.TINT, dp(24).toFloat())
        addView(FirefliesView(context, 6, C.LILAC, seed = title.length).flp(MATCH, MATCH))
        addView(vbox(20, 18) {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(myLumi(context, mood).lp(dp(88), dp(88)))
            addView(text(title, T.SUB) { gravity = Gravity.CENTER }.lp(top = 6))
            addView(text(body, T.SMALL, C.MUTED) { gravity = Gravity.CENTER }.lp(top = 4))
        }.flp(MATCH, WRAP))
    }.lp()
}

/** Lembar bawah sederhana (Dialog) yang naik dari bawah. */
fun Screen.sheet(build: LinearLayout.(Dialog) -> Unit): Dialog {
    val d = Dialog(act)
    d.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val body = act.vbox(24, 12) {
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(C.BG)
            cornerRadii = floatArrayOf(dp(32).toFloat(), dp(32).toFloat(), dp(32).toFloat(), dp(32).toFloat(), 0f, 0f, 0f, 0f)
        }
        addView(View(context).apply { background = shape(C.LINE, dp(9).toFloat()) }.lp(dp(40), dp(5), gravity = Gravity.CENTER_HORIZONTAL, bottom = 16))
        build(d)
        setPadding(dp(24), dp(12), dp(24), dp(24))
    }
    d.setContentView(body)
    d.window?.apply {
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setGravity(Gravity.BOTTOM)
        setBackgroundDrawableResource(android.R.color.transparent)
        addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setDimAmount(0.32f)
        if (motionOn()) setWindowAnimations(android.R.style.Animation_InputMethod)
    }
    d.show()
    return d
}

fun Screen.askPin(done: (String) -> Unit) {
    val f = act.field("PIN pembatalan", number = true, secret = true, max = 12)
    AlertDialog.Builder(act)
        .setTitle("Masukkan PIN pembatalan")
        .setView(act.vbox(24, 8) { addView(f.lp()) })
        .setNegativeButton("Kembali", null)
        .setPositiveButton("Konfirmasi") { _, _ -> done(f.text.toString().trim()) }
        .show()
        .lumiStyle()
}

fun Screen.confirm(title: String, message: String, okLabel: String, danger: Boolean = false, onOk: () -> Unit) {
    AlertDialog.Builder(act).setTitle(title).setMessage(message)
        .setNegativeButton("Batal", null)
        .setPositiveButton(okLabel) { _, _ -> onOk() }
        .show()
        .lumiStyle(dangerPositive = danger)
}

/**
 * Samakan AlertDialog bawaan Android dengan tampilan Lumi: sudut membulat, font Nunito,
 * tombol tidak huruf besar semua. Panggil SETELAH show() (tombol baru ada setelah tampil).
 * Tombol netral (mis. "Hapus") diberi warna merah karena tindakannya merusak.
 */
fun AlertDialog.lumiStyle(dangerPositive: Boolean = false): AlertDialog {
    val ctx = context
    window?.setBackgroundDrawable(
        android.graphics.drawable.InsetDrawable(
            android.graphics.drawable.GradientDrawable().apply { setColor(C.BG); cornerRadius = ctx.dp(28).toFloat() },
            ctx.dp(16)
        )
    )
    listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).forEach { which ->
        getButton(which)?.apply {
            isAllCaps = false
            typeface = Fonts.bold
            textSize = 16f
            val red = which == AlertDialog.BUTTON_NEUTRAL || (dangerPositive && which == AlertDialog.BUTTON_POSITIVE)
            setTextColor(if (red) C.DANGER else C.PRIMARY)
        }
    }
    findViewById<TextView>(android.R.id.message)?.apply { typeface = Fonts.regular; setTextColor(C.MUTED); textSize = 16f }
    val titleId = ctx.resources.getIdentifier("alertTitle", "id", "android")
    if (titleId != 0) findViewById<TextView>(titleId)?.apply { typeface = Fonts.bold; setTextColor(C.INK) }
    return this
}

/**
 * Pengganti FileProvider (AndroidX) untuk satu kebutuhan: kamera menulis foto laporan
 * ke file privat app. Tidak diekspor; akses hanya lewat izin URI sementara.
 */
class PhotoProvider : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val f = File(context!!.cacheDir, "report_photo.jpg")
        if (uri.lastPathSegment != f.name) return null
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode).or(ParcelFileDescriptor.MODE_CREATE))
    }
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri) = "image/jpeg"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object {
        fun uri(): Uri = Uri.parse("content://id.its.lumi.photos/report_photo.jpg")
    }
}
