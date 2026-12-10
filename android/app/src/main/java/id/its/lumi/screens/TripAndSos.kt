package id.its.lumi.screens

import android.graphics.Color
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import id.its.lumi.MainActivity
import id.its.lumi.Screen
import id.its.lumi.core.Async
import id.its.lumi.core.Btn
import id.its.lumi.core.C
import id.its.lumi.core.Ic
import id.its.lumi.core.MATCH
import id.its.lumi.core.T
import id.its.lumi.core.WRAP
import id.its.lumi.core.button
import id.its.lumi.core.card
import id.its.lumi.core.chip
import id.its.lumi.core.dp
import id.its.lumi.core.enter
import id.its.lumi.core.field
import id.its.lumi.core.flp
import id.its.lumi.core.formatCountdown
import id.its.lumi.core.hbox
import id.its.lumi.core.hscroll
import id.its.lumi.core.icon
import id.its.lumi.core.labeled
import id.its.lumi.core.lp
import id.its.lumi.core.motionOn
import id.its.lumi.core.scroll
import id.its.lumi.core.shape
import id.its.lumi.core.text
import id.its.lumi.core.toast
import id.its.lumi.core.toggleRow
import id.its.lumi.core.vbox
import id.its.lumi.data.Mode
import id.its.lumi.sensors.Launch
import id.its.lumi.state.AppState
import id.its.lumi.widgets.LumiMascotView
import id.its.lumi.widgets.Mood
import id.its.lumi.widgets.RingView
import id.its.lumi.widgets.SosHoldButton
import id.its.lumi.widgets.parseColorOr

/** Siapkan Pulang Aman atau Mode Tahan-Freeze. */
class StartTripScreen(
    act: MainActivity,
    private val freeze: Boolean = false,
    private val presetDest: String = "",
    presetEta: Int = 30,
) : Screen(act) {
    // Dari Cek Rute: pilih chip terdekat di atas durasi rute.
    private var eta = listOf(15, 30, 45, 60).firstOrNull { it >= presetEta } ?: 60
    private var interval = 10
    private var useFreeze = freeze

    override fun build(): View = rebuild()

    private fun rebuild(): View = page(if (useFreeze) "Mode Tahan-Freeze" else "Pulang Aman") {
        val dest = act.field("Mau ke mana?", value = presetDest.take(120), hint = "Contoh: Kos Keputih", max = 120)
        val pin = act.field("PIN pembatalan", number = true, secret = true, max = 6)
        addView(act.labeled("Mau ke mana?", dest, "Kontakmu yang melihat ini.").lp(top = 8))
        addView(act.text("Perkiraan sampai", T.SUB).lp(top = 20, bottom = 8))
        val etaRow = act.hbox()
        fun renderEta() {
            etaRow.removeAllViews()
            listOf(15, 30, 45, 60).forEach { v -> etaRow.addView(act.chip("$v menit", v == eta) { eta = v; renderEta() }.lp(WRAP, WRAP, end = 8)) }
        }
        renderEta()
        // Digulir horizontal: 4 chip tidak muat di layar 360 dp.
        addView(act.hscroll(etaRow))
        val freezeBody = act.vbox()
        val intervalRow = act.hbox()
        fun renderInterval() {
            intervalRow.removeAllViews()
            listOf(5, 10, 15, 20).forEach { v -> intervalRow.addView(act.chip("$v mnt", v == interval) { interval = v; renderInterval() }.lp(WRAP, WRAP, end = 8)) }
        }
        renderInterval()
        freezeBody.addView(act.text("Tanya tiap", T.SUB).lp(top = 8, bottom = 8))
        freezeBody.addView(act.hscroll(intervalRow))
        freezeBody.addView(act.labeled("PIN pembatalan", pin, "4-6 angka untuk membatalkan SOS. Jangan beri tahu siapa pun.").lp(top = 16))
        freezeBody.visibility = if (useFreeze) View.VISIBLE else View.GONE
        addView(act.card(if (useFreeze) C.BUTTER_BG else C.TINT) {
            addView(act.toggleRow("Mode Tahan-Freeze", "Lumi bertanya \"Kamu aman?\" berkala. Tidak dijawab 60 detik, SOS terkirim sendiri.", useFreeze) { on ->
                useFreeze = on
                freezeBody.visibility = if (on) View.VISIBLE else View.GONE
                background = shape(if (on) C.BUTTER_BG else C.TINT, dp(24).toFloat())
            })
            addView(freezeBody)
        }.lp(top = 24))
        var busy = false
        addView(act.button("Mulai") {
            if (busy) return@button
            if (useFreeze && !Regex("^\\d{4,6}$").matches(pin.text)) { pin.error = "PIN 4 sampai 6 angka."; return@button }
            busy = true
            act.withLocation { ok ->
                if (!ok) { busy = false; act.toast("Izin lokasi dibutuhkan supaya kontakmu bisa memantau."); return@withLocation }
                AppState.startTrip(if (useFreeze) Mode.TAHAN_FREEZE else Mode.PULANG_AMAN, dest.text.toString().trim(), eta,
                    if (useFreeze) interval else 20, if (useFreeze) pin.text.toString() else null) { err ->
                    busy = false
                    if (err != null) act.toast(err) else act.replaceTop(SessionScreen(act))
                }
            }
        }.lp(top = 24))
        val names = AppState.contacts.joinToString(", ") { it.name }
        addView(act.text(if (names.isEmpty()) "Tambahkan kontak darurat di Profil supaya ada yang memantau." else "Lokasimu dibagikan ke $names selama perjalanan.", T.SMALL, C.MUTED).lp(top = 12))
    }
}

/** Perjalanan berjalan: hitung mundur, Sudah sampai, bagikan link, rekam bukti. */
class SessionScreen(act: MainActivity) : Screen(act) {
    private var ring: RingView? = null
    private var countdown: TextView? = null
    private var recLabel: TextView? = null
    private var shownFor: String? = null
    private lateinit var host: FrameLayout
    private val tick = object : Runnable { override fun run() { update(); Async.main.postDelayed(this, 1000) } }

    override fun build(): View { host = FrameLayout(act); render(); return host }

    override fun refresh() = render()
    override fun onShow() { Async.main.post(tick) }
    override fun onHide() { Async.main.removeCallbacks(tick) }

    private fun render(): Unit = act.run {
        val s = AppState.session
        val key = s?.id ?: "done"
        if (key == shownFor) { updateRec(); return@run }
        shownFor = key
        host.removeAllViews()
        if (s == null) {
            ring = null
            host.addView(vbox {
                setBackgroundColor(C.BG)
                addView(topBar("Pulang Aman"))
                addView(vbox(24, 0) {
                    gravity = Gravity.CENTER
                    addView(myLumi(context, Mood.HAPPY).lp(dp(160), dp(160)))
                    addView(text("Sudah sampai. Istirahat ya.", T.TITLE).lp(WRAP, WRAP, top = 12))
                    addView(button("Kembali ke beranda") { act.pop() }.lp(WRAP, WRAP, top = 20))
                }.lp(MATCH, 0, 1f))
            }.flp(MATCH, MATCH))
            return@run
        }
        val freeze = s.mode == Mode.TAHAN_FREEZE
        val size = (resources.displayMetrics.widthPixels * 0.66f).toInt().coerceIn(dp(220), dp(280))
        val r = RingView(this).apply { pulse = true }
        ring = r
        countdown = text("--:--", T.DISPLAY)
        host.addView(vbox {
            setBackgroundColor(C.BAND)
            addView(topBar(if (freeze) "Tahan-Freeze aktif" else "Pulang Aman"))
            addView(FrameLayout(context).apply {
                addView(r.flp(MATCH, MATCH))
                addView(vbox {
                    gravity = Gravity.CENTER
                    // Karakter boleh menemani Pulang Aman (bukan di layar SOS).
                    addView(myLumi(context).lp(size / 3, size / 3))
                    addView(countdown!!.apply { gravity = Gravity.CENTER })
                    addView(text(if (freeze) "sampai check-in" else "perkiraan sampai", T.BODY, C.MUTED) { gravity = Gravity.CENTER })
                }.flp(MATCH, MATCH, Gravity.CENTER))
            }.lp(size, size, gravity = Gravity.CENTER_HORIZONTAL, top = 4))
            addView(scroll(vbox(24, 24) {
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(C.BG)
                    cornerRadii = floatArrayOf(dp(32).toFloat(), dp(32).toFloat(), dp(32).toFloat(), dp(32).toFloat(), 0f, 0f, 0f, 0f)
                }
                addView(text(if (s.destinationName.isNullOrBlank()) "Perjalanan aktif" else "Menuju ${s.destinationName}", T.TITLE).enter(0))
                addView(text("Kontak bisa memantau lewat link tanpa memasang app. Lokasi dikirim tiap 30 detik.", T.BODY, C.MUTED).lp(top = 4).enter(1))
                if (freeze) addView(button("Aku aman, reset hitungan", Btn.OUTLINE) { AppState.answerSafe() }.lp(top = 20).enter(2))
                addView(button("Sudah sampai") { arrive(freeze) }.lp(top = 10).enter(3))
                addView(button("Kirim link pantau ke kontak", Btn.OUTLINE, Ic.LINK) {
                    if (AppState.contacts.isEmpty()) toast("Belum ada kontak darurat.")
                    else Launch.sms(act, AppState.contacts, Launch.sosMessage(AppState.lastFix?.readable ?: "-", AppState.shareUrl ?: "", null).replace("Aku butuh bantuan. ", "Aku sedang di jalan. "))
                }.lp(top = 10).enter(4))
                addView(card(C.TINT) {
                    val consent = AppState.profile.consentAudio
                    addView(toggleRow("Rekam bukti suara", if (consent) "Disimpan per 10 detik ke penyimpanan terenkripsi." else "Aktifkan persetujuan rekam di Profil dulu.", AppState.recorder.isRecording) { on ->
                        if (!consent) { toast("Aktifkan persetujuan rekam di Profil dulu."); return@toggleRow }
                        if (on) act.withPermissions(android.Manifest.permission.RECORD_AUDIO) { ok ->
                            if (!ok || !AppState.recorder.start(s.id)) toast("Izin mikrofon dibutuhkan.")
                        } else AppState.recorder.stop()
                    })
                    recLabel = text("", T.SMALL, C.MUTED)
                    addView(recLabel)
                }.lp(top = 20).enter(5))
                addView(SosHoldButton(context, "Tahan untuk SOS", { act.push(SosCountdownScreen(act, "manual")) }) { toast("Tahan tombol SOS sebentar untuk mengirim.") }
                    .lp(MATCH, dp(64), top = 20).enter(6))
                addView(View(context).lp(MATCH, dp(24)))
            }).lp(MATCH, 0, 1f, top = 20))
        }.flp(MATCH, MATCH))
        update(); updateRec()
    }

    private fun update() {
        val r = ring ?: return
        val due = AppState.nextPromptAt ?: return
        val left = due - System.currentTimeMillis()
        countdown?.text = formatCountdown(left)
        r.setProgress(1f - left.toFloat() / AppState.promptWindowMs.coerceAtLeast(1))
    }

    private fun updateRec() {
        val rec = AppState.recorder
        recLabel?.text = if (rec.isRecording) "${rec.uploaded} potongan tersimpan aman" + (if (rec.pending > 0) ", ${rec.pending} mengunggah." else ".") else ""
    }

    private fun arrive(freeze: Boolean) {
        val go = { pin: String? -> AppState.finish(pin, false) { err -> if (err != null) act.toast(err) } }
        if (freeze) askPin { go(it) } else go(null)
    }
}

// ---------------- Layar darurat: polos, tanpa karakter, tanpa animasi dekoratif ----------------

private fun MainActivity.bigButton(label: String, ic: String, bg: Int, fg: Int, outline: Boolean = false, onClick: () -> Unit): View =
    hbox(Gravity.CENTER) {
        minimumHeight = dp(72)
        background = shape(bg, dp(20).toFloat(), if (outline) C.INK else null, dp(2))
        addView(icon(ic, 28f, fg).lp(WRAP, WRAP, end = 12))
        addView(text(label, T.TITLE, fg))
        contentDescription = label
        isClickable = true
        setOnClickListener { onClick() }
    }

/** Hitung mundur 5 detik sebelum SOS terkirim; tombol Batalkan mengisi sepertiga layar. */
class SosCountdownScreen(act: MainActivity, private val source: String) : Screen(act) {
    private var left = 5
    private var sending = false
    private lateinit var titleView: TextView
    private lateinit var number: TextView
    private lateinit var errorBox: LinearLayout
    private lateinit var cancel: View
    private val tick = object : Runnable {
        override fun run() {
            if (left <= 1) { send(); return }
            left--
            number.text = "$left"
            number.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            if (motionOn()) { number.scaleX = 1.25f; number.scaleY = 1.25f; number.animate().scaleX(1f).scaleY(1f).setDuration(260).start() }
            Async.main.postDelayed(this, 1000)
        }
    }

    override fun build(): View = act.run {
        titleView = text("SOS terkirim dalam", T.H1) { gravity = Gravity.CENTER }
        number = text("5", T.DISPLAY, C.DANGER) { gravity = Gravity.CENTER; textSize = 120f }
        errorBox = vbox()
        cancel = hbox(Gravity.CENTER) {
            background = shape(C.INK, dp(28).toFloat())
            addView(text("Batalkan", T.H1, Color.WHITE))
            contentDescription = "Batalkan SOS"
            isClickable = true
            setOnClickListener { if (!sending) act.pop() }
        }
        vbox(24, 0) {
            setBackgroundColor(Color.WHITE)
            setPadding(dp(24), act.topInset + dp(24), dp(24), dp(24))
            addView(View(context).lp(MATCH, 0, 1f))
            addView(titleView)
            addView(number.lp(top = 8))
            addView(errorBox)
            addView(View(context).lp(MATCH, 0, 1f))
            addView(cancel.lp(MATCH, (resources.displayMetrics.heightPixels * 0.3f).toInt()))
        }
    }

    override fun onShow() {
        number.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        Async.main.postDelayed(tick, 1000)
    }

    override fun onHide() = Async.main.removeCallbacks(tick)

    private fun send() {
        sending = true
        titleView.text = "Mengirim SOS…"
        number.visibility = View.GONE
        act.withLocation {
            AppState.sos(source) { err ->
                if (err == null) return@sos // root berpindah ke SosActiveScreen
                titleView.text = "SOS belum terkirim"
                cancel.visibility = View.GONE
                act.run {
                    errorBox.addView(text(err, T.BODY) { gravity = Gravity.CENTER }.lp(top = 12, bottom = 20))
                    errorBox.addView(bigButton("Telepon 112", Ic.CALL, C.DANGER, Color.WHITE) { Launch.dial(act, "112") }.lp())
                    errorBox.addView(bigButton("Kirim lokasi lewat SMS", Ic.CHAT, Color.WHITE, C.INK, outline = true) {
                        Launch.sms(act, AppState.contacts, Launch.sosMessage(AppState.lastFix?.readable ?: "-", AppState.locationFallbackLink(), AppState.profile.secretCodeWord))
                    }.lp(top = 12))
                    errorBox.addView(button("Tutup", Btn.TEXT) { act.pop() }.lp(top = 8))
                }
            }
        }
    }

    override fun onBack(): Boolean = sending
}

/** Layar "Butuh bantuan sekarang": tiga tombol besar, alamat siap dibacakan. */
class SosActiveScreen(act: MainActivity) : Screen(act) {
    private lateinit var body: LinearLayout

    override fun build(): View = act.run {
        body = vbox(24, 0)
        scroll(body.apply { setBackgroundColor(Color.WHITE) }).also { render() }
    }

    override fun refresh() = render()

    private fun render(): Unit = act.run {
        body.removeAllViews()
        body.setPadding(dp(24), act.topInset + dp(20), dp(24), dp(32))
        val loc = AppState.lastFix?.readable ?: "Lokasi belum didapat"
        val msg = Launch.sosMessage(loc, AppState.shareUrl ?: AppState.locationFallbackLink(), AppState.profile.secretCodeWord)
        val names = AppState.contacts.joinToString(", ") { it.name }
        body.addView(text("SOS aktif", T.H1, C.DANGER))
        body.addView(text(if (names.isEmpty()) "Belum ada kontak darurat. Telepon 112." else "Lokasimu dibagikan ke $names.", T.BODY).lp(top = 6))
        body.addView(vbox(16, 16) {
            background = shape(Color.WHITE, dp(16).toFloat(), C.INK, dp(2))
            addView(text("Bacakan alamat ini:", T.SUB))
            addView(text(loc, T.H1) { setTextIsSelectable(true) }.lp(top = 6))
        }.lp(top = 20))
        body.addView(bigButton("Telepon 112", Ic.CALL, C.DANGER, Color.WHITE) { Launch.dial(act, "112") }.lp(top = 20))
        body.addView(bigButton("Kirim lokasi ke kontak", Ic.SHARE_LOCATION, C.INK, Color.WHITE) {
            if (AppState.contacts.isEmpty()) toast("Belum ada kontak darurat.") else Launch.sms(act, AppState.contacts, msg)
        }.lp(top = 12))
        AppState.contacts.forEach { c ->
            body.addView(button("WhatsApp ${c.name}", Btn.OUTLINE, Ic.CHAT) { Launch.whatsapp(act, c, msg) }.lp(top = 8))
        }
        body.addView(bigButton("Batalkan, aku aman", Ic.CLOSE, Color.WHITE, C.INK, outline = true) {
            val go = { pin: String? -> AppState.finish(pin, true) { err -> if (err != null) toast(err) } }
            // Backend mengirim "Tadi salah pencet" ke kontak lewat notifikasi.
            if (AppState.session?.mode == Mode.TAHAN_FREEZE) askPin { go(it) } else go(null)
        }.lp(top = 12))
        val rec = AppState.recorder
        body.addView(hbox {
            addView(icon(if (rec.isRecording) Ic.MIC else Ic.MIC_OFF, 22f).lp(WRAP, WRAP, end = 8))
            addView(text(when {
                rec.isRecording -> "Merekam bukti suara. ${rec.uploaded} potongan tersimpan."
                !AppState.profile.consentAudio -> "Rekaman bukti mati (belum ada persetujuan rekam)."
                else -> "Rekaman bukti belum berjalan."
            }, T.BODY).lp(0, WRAP, 1f))
        }.lp(top = 20))
        body.addView(text("Lumi membantu memanggil bantuan, bukan pengganti 112.", T.SMALL, C.MUTED).lp(top = 12))
    }

    override fun onBack(): Boolean = true // jangan tutup layar SOS dengan tombol kembali
}

/** "Kamu aman?" di atas layar apa pun. Tidak dijawab 60 detik = SOS otomatis. */
class CheckInOverlay(private val act: MainActivity, private val host: FrameLayout) {
    private var shown = false
    private var label: TextView? = null
    private val tick = object : Runnable {
        override fun run() {
            val d = AppState.checkInDeadline ?: return
            val s = ((d - System.currentTimeMillis()) / 1000).coerceIn(0, 60)
            label?.text = "Kalau tidak dijawab, SOS terkirim dalam $s detik."
            Async.main.postDelayed(this, 1000)
        }
    }

    fun refresh(): Unit = act.run {
        val due = AppState.checkInDeadline != null
        if (due == shown) return@run
        shown = due
        host.removeAllViews()
        Async.main.removeCallbacks(tick)
        if (!due) return@run
        label = text("", T.BODY) { gravity = Gravity.CENTER }
        host.addView(vbox(24, 0) {
            setBackgroundColor(Color.WHITE)
            isClickable = true
            setPadding(dp(24), act.topInset + dp(24), dp(24), dp(24))
            addView(View(context).lp(MATCH, 0, 1f))
            addView(text("Kamu aman?", T.DISPLAY) { gravity = Gravity.CENTER; textSize = 40f })
            addView(label!!.lp(top = 12))
            addView(View(context).lp(MATCH, 0, 1f))
            addView(hbox(Gravity.CENTER) {
                background = shape(C.SAFE_FG, dp(28).toFloat())
                addView(text("Aku aman", T.H1, Color.WHITE))
                contentDescription = "Aku aman"
                isClickable = true
                setOnClickListener { AppState.answerSafe() }
            }.lp(MATCH, dp(120)))
            addView(bigButton("Butuh bantuan", Ic.SOS, C.DANGER, Color.WHITE) { AppState.sos("check_in_help") {} }.lp(top = 12))
        }.flp(MATCH, MATCH))
        Async.main.post(tick)
    }
}
