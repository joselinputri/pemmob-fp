package id.its.lumi.screens

import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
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
import id.its.lumi.core.Motion
import id.its.lumi.core.T
import id.its.lumi.core.WRAP
import id.its.lumi.core.button
import id.its.lumi.core.card
import id.its.lumi.core.circle
import id.its.lumi.core.dp
import id.its.lumi.core.enter
import id.its.lumi.core.field
import id.its.lumi.core.flp
import id.its.lumi.core.hbox
import id.its.lumi.core.icon
import id.its.lumi.core.iconDot
import id.its.lumi.core.lp
import id.its.lumi.core.motionOn
import id.its.lumi.core.pressable
import id.its.lumi.core.scroll
import id.its.lumi.core.shape
import id.its.lumi.core.text
import id.its.lumi.core.toast
import id.its.lumi.core.vbox
import id.its.lumi.data.Hotline
import id.its.lumi.data.Place
import id.its.lumi.sensors.Launch
import id.its.lumi.state.AppState
import id.its.lumi.widgets.FirefliesView
import id.its.lumi.widgets.Mood
import java.time.Instant
import java.time.ZoneId

private val MOODS = listOf(
    Ic.SENTIMENT_VERY_DISSATISFIED to "Berat", Ic.SENTIMENT_DISSATISFIED to "Sedih", Ic.SENTIMENT_NEUTRAL to "Biasa",
    Ic.SENTIMENT_SATISFIED to "Lega", Ic.SENTIMENT_VERY_SATISFIED to "Senang",
)

class SafeSpaceTab(act: MainActivity) : Screen(act) {
    private var mood = 3
    private lateinit var moodRow: LinearLayout
    private lateinit var entries: LinearLayout

    override fun build(): View = act.run {
        moodRow = hbox()
        entries = vbox()
        val header = FrameLayout(this).apply {
            setBackgroundColor(C.BAND)
            addView(FirefliesView(context, 8, C.LILAC, seed = 3).flp(MATCH, MATCH))
            addView(vbox(24, 0) {
                setPadding(dp(24), act.topInset + dp(20), dp(24), dp(20))
                addView(hbox {
                    addView(text("Ruang Aman", T.H1).lp(0, WRAP, 1f))
                    addView(icon(Ic.LOCK, 24f, C.PRIMARY_STRONG))
                })
                addView(text("Tulisanmu hanya tersimpan di HP ini, terenkripsi.", T.BODY, C.MUTED).lp(top = 4))
                addView(text("Gimana perasaanmu sekarang?", T.SUB).lp(top = 20, bottom = 8))
                addView(moodRow)
            }.flp(MATCH, WRAP))
        }
        renderMood()
        scroll(vbox {
            addView(header)
            addView(vbox(24, 20) {
                addView(card {
                    addView(hbox {
                        addView(icon(Ic.EDIT_NOTE, 32f, C.PRIMARY_STRONG).lp(WRAP, WRAP, end = 12))
                        addView(vbox {
                            addView(text("Tulis hari ini", T.SUB))
                            addView(text("Unek-unek, kejadian, atau hal kecil yang bikin lega.", T.SMALL, C.MUTED))
                        }.lp(0, WRAP, 1f))
                    })
                    background = shape(C.BG, dp(24).toFloat(), C.LINE, dp(1))
                    contentDescription = "Tulis hari ini"
                    pressable { act.push(DiaryScreen(act, mood)) }
                }.enter(0))
                addView(hbox(Gravity.TOP) {
                    addView(card(C.SAFE_BG) {
                        addView(BreathDot(context).lp(dp(54), dp(54)))
                        addView(text("Napas 4-7-8", T.SUB).lp(top = 14))
                        addView(text("4 putaran, 1 menit", T.SMALL, C.MUTED))
                        contentDescription = "Latihan napas 4-7-8"
                        pressable { act.push(BreathingScreen(act)) }
                    }.lp(0, WRAP, 1f, end = 12).enter(1))
                    addView(card(C.BUTTER_BG) {
                        addView(icon(Ic.SELF_IMPROVEMENT, 30f).lp(dp(54), dp(54)))
                        addView(text("Grounding", T.SUB).lp(top = 14))
                        addView(text("5-4-3-2-1", T.SMALL, C.MUTED))
                        contentDescription = "Latihan grounding"
                        pressable { act.push(GroundingScreen(act)) }
                    }.lp(0, WRAP, 1f).enter(2))
                }.lp(top = 14))
                addView(card(C.LILAC_BG) {
                    addView(text("Kenapa tubuh bisa membeku?", T.SUB, C.LILAC_FG))
                    addView(text("Beku itu respons tubuh yang umum saat terancam, bukan salahmu. Karena itu Mode Tahan-Freeze bisa memanggil bantuan tanpa kamu harus bergerak atau bicara.", T.BODY).lp(top = 6))
                }.lp(top = 14).enter(3))
                addView(text("Catatanmu", T.TITLE).lp(top = 24, bottom = 10))
                addView(entries)
                addView(View(context).lp(MATCH, dp(24)))
            })
        })
    }

    private fun renderMood(): Unit = act.run {
        moodRow.removeAllViews()
        MOODS.forEachIndexed { i, (ic, label) ->
            val on = mood == i + 1
            moodRow.addView(vbox {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(10), 0, dp(10))
                background = if (on) shape(C.BG, dp(18).toFloat()) else null
                addView(icon(ic, 30f, if (on) C.PRIMARY else C.MUTED))
                addView(text(label, T.LABEL).lp(WRAP, WRAP, top = 4))
                contentDescription = label
                isSelected = on
                pressable { mood = i + 1; renderMood() }
            }.lp(0, WRAP, 1f))
        }
    }

    override fun onShow(): Unit = act.run {
        entries.removeAllViews()
        val list = AppState.diary()
        if (list.isEmpty()) entries.addView(emptyState("Belum ada catatan", "Tulisan pertamamu akan muncul di sini."))
        list.take(20).forEach { e ->
            val dt = Instant.ofEpochMilli(e.at).atZone(ZoneId.systemDefault())
            entries.addView(card(C.TINT) {
                addView(hbox(Gravity.TOP) {
                    addView(icon(MOODS[(e.mood - 1).coerceIn(0, 4)].first, 24f, C.PRIMARY).lp(WRAP, WRAP, end = 12))
                    addView(vbox {
                        addView(text("%d/%d · %02d:%02d".format(dt.dayOfMonth, dt.monthValue, dt.hour, dt.minute), T.LABEL, C.MUTED))
                        addView(text(e.text, T.BODY) { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END })
                    }.lp(0, WRAP, 1f))
                })
            }.lp(bottom = 8))
        }
    }
}

/** Titik napas kecil di kartu: mengembang-mengempis mengikuti ritme 4-7-8. */
class BreathDot(ctx: android.content.Context) : View(ctx) {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val born = android.os.SystemClock.uptimeMillis()
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onDraw(c: android.graphics.Canvas) {
        val t = ((android.os.SystemClock.uptimeMillis() - born) % 19_000) / 1000f
        val s = if (!motionOn()) 0.8f else when {
            t < 4 -> 0.55f + 0.45f * (t / 4)
            t < 11 -> 1f
            else -> 1f - 0.45f * ((t - 11) / 8)
        }
        val r = width / 2f * s
        p.style = android.graphics.Paint.Style.FILL; p.color = 0x332D6A4F
        c.drawCircle(width / 2f, height / 2f, r, p)
        p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = dp(3).toFloat(); p.color = C.SAFE_FG
        c.drawCircle(width / 2f, height / 2f, r - dp(1.5), p)
        if (motionOn()) postInvalidateOnAnimation()
    }
}

class DiaryScreen(act: MainActivity, private val mood: Int) : Screen(act) {
    override fun build(): View = page("Tulis hari ini") {
        val f = act.field("Tulisanmu", hint = "Tulis apa saja. Tidak ada yang membaca selain kamu.", lines = 8, max = 3000)
        addView(f.lp(top = 8))
        val result = act.vbox()
        addView(result)
        var saved = false
        addView(act.button("Simpan") {
            val text = f.text.toString().trim()
            if (text.isEmpty() || saved) return@button
            saved = true
            AppState.addDiary(AppState.Entry(System.currentTimeMillis(), mood, text))
            // Pendamping AI hanya kalau pengguna setuju; teks tidak disimpan server.
            if (!AppState.profile.consentAiDiary) { act.toast("Catatan tersimpan."); act.pop(); return@button }
            // Balasan AI butuh beberapa detik: beri tanda supaya pengguna tidak mengira tombolnya tidak bekerja.
            act.toast("Tersimpan. Lumi sedang membaca tulisanmu\u2026")
            Async.run({ AppState.api.diarySupport(text) }) { r ->
                val s = r.getOrNull()
                if (s == null) { act.toast("Catatan tersimpan, tapi balasan Lumi belum bisa dimuat. Cek koneksi."); act.pop(); return@run }
                f.visibility = View.GONE
                result.addView(act.card(if (s.isCrisis) C.LILAC_BG else C.SAFE_BG) { addView(act.text(s.reply, T.BODY)) }.lp(top = 8).enter(0))
                s.contacts.forEachIndexed { i, h -> result.addView(hotlineCard(h).lp(top = 8).enter(i + 1)) }
                result.addView(act.text("Lumi pendamping, bukan pengganti psikolog.", T.SMALL, C.MUTED).lp(top = 12))
                result.addView(act.button("Selesai", Btn.OUTLINE) { act.pop() }.lp(top = 12))
            }
        }.lp(top = 16))
    }
}

/** Napas 4-7-8, 4 putaran lalu berhenti. Lingkaran membesar saat tarik napas: gerak ini menuntun ritme. */
class BreathingScreen(act: MainActivity) : Screen(act) {
    private val phases = listOf(Triple("Tarik napas", 4, 1f), Triple("Tahan", 7, 1f), Triple("Buang pelan", 8, 0.55f))
    private var round = 0
    private var phase = -1
    private var left = 0
    private lateinit var circleView: View
    private lateinit var label: TextView
    private lateinit var sub: TextView
    private lateinit var start: View
    private val tick = object : Runnable {
        override fun run() {
            when {
                left > 1 -> left--
                phase < 2 -> next(phase + 1)
                round < 4 -> { round++; next(0) }
                else -> { phase = 3; render(); return }
            }
            render()
            Async.main.postDelayed(this, 1000)
        }
    }

    override fun build(): View = act.run {
        circleView = View(this).apply { background = circle(0x332D6A4F, C.SAFE_FG, dp(3)); scaleX = 0.55f; scaleY = 0.55f }
        label = text("Siap?", T.H1, C.SAFE_FG) { gravity = Gravity.CENTER }
        sub = text("", T.BODY, C.SAFE_FG) { gravity = Gravity.CENTER }
        start = button("Mulai", Btn.PRIMARY) { begin() }
        vbox {
            setBackgroundColor(C.SAFE_BG)
            addView(topBar("Napas 4-7-8"))
            addView(vbox(24, 24) {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(View(context).lp(MATCH, 0, 1f))
                addView(circleView.lp(dp(260), dp(260)))
                addView(label.lp(top = 24))
                addView(sub.lp(top = 4))
                addView(View(context).lp(MATCH, 0, 1f))
                addView(start.lp(bottom = 12))
            }.lp(MATCH, 0, 1f))
        }
    }

    private fun begin() {
        round = 1
        next(0)
        render()
        start.visibility = View.INVISIBLE
        Async.main.removeCallbacks(tick)
        Async.main.postDelayed(tick, 1000)
    }

    private fun next(p: Int) {
        phase = p
        left = phases[p].second
        val target = phases[p].third
        if (motionOn()) circleView.animate().scaleX(target).scaleY(target).setDuration(left * 1000L).setInterpolator(AccelerateDecelerateInterpolator()).start()
        else { circleView.scaleX = target; circleView.scaleY = target }
    }

    private fun render() {
        if (phase == 3) {
            label.text = "Selesai. Bagus."
            sub.text = ""
            start.visibility = View.VISIBLE
            return
        }
        label.text = "${phases[phase].first} · $left"
        label.announceForAccessibility(label.text)
        sub.text = "Putaran $round dari 4"
    }

    override fun onHide() = Async.main.removeCallbacks(tick)
}

class GroundingScreen(act: MainActivity) : Screen(act) {
    private var steps = listOf(
        "5 hal yang bisa kamu lihat di sekitarmu", "4 hal yang bisa kamu sentuh", "3 suara yang bisa kamu dengar",
        "2 aroma yang bisa kamu cium", "1 hal baik tentang dirimu saat ini",
    )
    private var i = 0

    override fun build(): View = act.run {
        val label = text(steps[0], T.H1, C.WARN_FG) { gravity = Gravity.CENTER }
        lateinit var btn: TextView
        btn = text("Sudah, lanjut", T.SUB, C.BG) {
            gravity = Gravity.CENTER
            background = shape(C.WARN_FG, dp(999).toFloat())
            minHeight = dp(56)
            pressable {
                if (i >= steps.size) { act.pop(); return@pressable }
                i++
                val next = if (i >= steps.size) "Kamu ada di sini, sekarang. Pelan-pelan saja." else steps[i]
                if (motionOn()) label.animate().alpha(0f).translationY(-dp(12).toFloat()).setDuration(Motion.FAST).withEndAction {
                    label.text = next; label.translationY = dp(12).toFloat()
                    label.animate().alpha(1f).translationY(0f).setDuration(Motion.BASE).start()
                }.start() else label.text = next
                if (i >= steps.size) btn.text = "Selesai"
            }
        }
        Async.run({ AppState.api.grounding() }) { r -> r.getOrNull()?.takeIf { it.size == 5 }?.let { steps = it; if (i == 0) label.text = it[0] } }
        vbox {
            setBackgroundColor(C.BUTTER_BG)
            addView(topBar("Grounding"))
            addView(vbox(24, 24) {
                addView(View(context).lp(MATCH, 0, 1f))
                addView(label)
                addView(View(context).lp(MATCH, 0, 1f))
                addView(btn.lp(bottom = 8))
            }.lp(MATCH, 0, 1f))
        }
    }
}

fun Screen.hotlineCard(h: Hotline): View = act.run {
    card(C.TINT) {
        addView(hbox {
            addView(text(h.phone, T.SUB, C.PRIMARY_STRONG) {
                gravity = Gravity.CENTER
                background = shape(C.BG, dp(14).toFloat())
                minWidth = dp(56)
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }.lp(WRAP, WRAP, end = 12))
            addView(vbox {
                addView(text(h.name, T.SUB))
                addView(text(h.description, T.SMALL, C.MUTED))
            }.lp(0, WRAP, 1f))
            addView(icon(Ic.CALL, 22f, C.PRIMARY_STRONG).lp(WRAP, WRAP, start = 8))
        })
        contentDescription = "Telepon ${h.name}"
        pressable { Launch.dial(act, h.phone) }
    }
}

class HelpTab(act: MainActivity) : Screen(act) {
    private lateinit var body: LinearLayout
    private var loaded = false

    override fun build(): View = act.run {
        body = vbox(24, 0)
        scroll(vbox {
            addView(vbox(24, 0) {
                setPadding(dp(24), act.topInset + dp(20), dp(24), 0)
                addView(text("Bantuan", T.H1))
                addView(text("Nomor resmi dan layanan terdekat. Ketuk untuk menelepon.", T.BODY, C.MUTED).lp(top = 4))
                // 112 selalu ada walau backend tidak bisa dihubungi.
                addView(card(C.DANGER) {
                    addView(hbox {
                        addView(icon(Ic.CALL, 32f, C.BG).lp(WRAP, WRAP, end = 14))
                        addView(vbox {
                            addView(text("112", T.DISPLAY, C.BG))
                            addView(text("Darurat terpadu: polisi, damkar, ambulans. Gratis.", T.BODY, C.BG))
                        }.lp(0, WRAP, 1f))
                    })
                    contentDescription = "Telepon 112, layanan darurat terpadu"
                    pressable { Launch.dial(act, "112") }
                }.lp(top = 20).enter(0))
            })
            addView(body)
        })
    }

    override fun onShow() {
        if (loaded) return
        loaded = true
        act.run {
            body.addView(text("Memuat…", T.BODY, C.MUTED).lp(top = 16))
            Async.run({ AppState.api.hotlines() }) { r ->
                body.removeAllViews()
                r.onFailure { body.addView(card(C.WARN_BG) { addView(text("Daftar nomor belum termuat. Tombol 112 tetap bisa dipakai.", T.SUB, C.WARN_FG)) }.lp(top = 16)); loaded = false }
                r.onSuccess { list ->
                    val victim = list.filter { h -> listOf("SAPA", "Komnas", "UPTD").any { h.name.contains(it) } }
                    body.addView(section("Layanan darurat"))
                    list.filter { it !in victim && it.phone != "112" }.forEachIndexed { i, h -> body.addView(hotlineCard(h).lp(bottom = 8).enter(i)) }
                    val placesHost = vbox()
                    body.addView(section("Terdekat darimu"))
                    body.addView(placesHost)
                    body.addView(section("Jalur lapor kekerasan"))
                    body.addView(text("Lumi menyiapkan catatan kejadian dan menunjukkan jalurnya. Kamu yang memutuskan kapan dan ke mana mengirim. Komnas Perempuan memberi panduan dan rujukan, bukan pertolongan darurat.", T.BODY).lp(bottom = 10))
                    victim.forEach { body.addView(hotlineCard(it).lp(bottom = 8)) }
                    body.addView(text("Lumi bukan pengganti 112.", T.SMALL, C.MUTED).lp(top = 8, bottom = 32))
                    loadPlaces(placesHost)
                }
            }
        }
    }

    private fun loadPlaces(host: LinearLayout): Unit = act.withLocation {
        AppState.location.current(withAddress = false) { f ->
            if (f == null) { host.addView(emptyState("Lokasi belum diizinkan", "Izinkan lokasi untuk melihat polisi, damkar, dan RS terdekat.", Mood.CALM)); return@current }
            Async.run({
                // Jarak dihitung di HP (Location.distanceBetween, materi P7), lalu diurutkan dari yang terdekat.
                AppState.api.nearbyPlaces(f.lat, f.lng)
                    .map { it to distanceM(f.lat, f.lng, it.lat, it.lng) }
                    .sortedBy { it.second }
                    .take(8)
            }) { r ->
                val places = r.getOrNull().orEmpty()
                if (places.isEmpty()) host.addView(emptyState("Belum bisa memuat", "Tempat terdekat belum termuat. Coba lagi nanti.", Mood.CALM))
                places.forEach { (p, d) -> host.addView(placeCard(p, d).lp(bottom = 8)) }
            }
        }
    }

    private fun distanceM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Float {
        val out = FloatArray(1)
        android.location.Location.distanceBetween(lat1, lng1, lat2, lng2, out)
        return out[0]
    }

    private fun formatDistance(m: Float): String =
        if (m < 1000) "${(m / 10).toInt() * 10} m" else String.format(java.util.Locale("id", "ID"), "%.1f km", m / 1000)

    /** Kartu tempat: nama, jenis + jarak, alamat satu baris. Ketuk = buka arah; ikon telepon kalau ada nomor. */
    private fun placeCard(p: Place, distance: Float): View = act.run {
        val ic = mapOf("polsek" to Ic.LOCAL_POLICE, "damkar" to Ic.FIRE_TRUCK, "rs_igd" to Ic.LOCAL_HOSPITAL)[p.category] ?: Ic.PLACE
        val label = mapOf("polsek" to "Polisi", "damkar" to "Damkar", "rs_igd" to "RS / IGD")[p.category] ?: "Tempat"
        card(C.TINT) {
            addView(hbox {
                addView(iconDot(ic, C.BG).lp(WRAP, WRAP, end = 12))
                addView(vbox {
                    addView(text(p.name, T.SUB) { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
                    addView(text("$label · ${formatDistance(distance)}", T.SMALL, C.PRIMARY_STRONG).lp(top = 2))
                    if (!p.address.isNullOrBlank()) addView(text(p.address, T.SMALL, C.MUTED) {
                        maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }.lp(0, WRAP, 1f))
                // Ada nomor: tombol telepon terpisah. Kartunya sendiri membuka arah di aplikasi peta.
                if (p.phone != null) addView(icon(Ic.CALL, 24f, C.PRIMARY).apply {
                    contentDescription = "Telepon ${p.name}"
                    pressable { Launch.dial(act, p.phone) }
                }.lp(dp(48), dp(48)))
                addView(icon(Ic.CHEVRON_RIGHT, 24f, C.MUTED).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }.lp(dp(28), dp(48)))
            })
            contentDescription = "${p.name}, $label, ${formatDistance(distance)}. Ketuk untuk membuka arah."
            pressable { Launch.mapsTo(act, p.lat, p.lng, p.name) }
        }
    }
}