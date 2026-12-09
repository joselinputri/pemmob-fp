package id.its.lumi.screens

import android.view.Gravity
import android.view.View
import android.view.animation.OvershootInterpolator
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
import id.its.lumi.core.flp
import id.its.lumi.core.formatCountdown
import id.its.lumi.core.hbox
import id.its.lumi.core.hscroll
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
import id.its.lumi.state.AppState
import id.its.lumi.widgets.FirefliesView
import id.its.lumi.widgets.LumiMascotView
import id.its.lumi.widgets.Mood
import id.its.lumi.widgets.RingView
import id.its.lumi.widgets.SosHoldButton
import id.its.lumi.widgets.parseColorOr
import java.time.LocalDate

/** Lima tab dengan bilah navigasi bawah; indikator pil bergeser ke tab aktif. */
class ShellScreen(act: MainActivity) : Screen(act) {
    private val tabs: List<Screen> = listOf(HomeTab(act, this), MapTab(act), SafeSpaceTab(act), HelpTab(act), ProfileTab(act))
    private val labels = listOf("Beranda" to Ic.HOME, "Peta" to Ic.MAP, "Ruang Aman" to Ic.SPA, "Bantuan" to Ic.SUPPORT, "Profil" to Ic.PERSON)
    private lateinit var content: FrameLayout
    private val built = BooleanArray(5)
    private val items = ArrayList<LinearLayout>()
    private lateinit var pill: View
    private var current = 0

    override fun build(): View = act.run {
        content = FrameLayout(this)
        pill = View(this).apply { background = shape(C.BAND, dp(999).toFloat()) }
        val bar = FrameLayout(this).apply {
            setBackgroundColor(C.BG)
            elevation = dp(8).toFloat()
            setPadding(0, dp(6), 0, dp(6))
            addView(pill.flp(dp(60), dp(32), Gravity.TOP or Gravity.START, t = 2))
            addView(hbox {
                labels.forEachIndexed { i, (label, ic) ->
                    val item = vbox {
                        gravity = Gravity.CENTER_HORIZONTAL
                        addView(icon(ic, 24f, C.INK).lp(dp(60), dp(36)))
                        addView(text(label, T.LABEL, C.INK) { maxLines = 1 }.lp(WRAP, WRAP, top = 2))
                        contentDescription = label
                        pressable { select(i) }
                    }
                    items += item
                    addView(item.lp(0, WRAP, 1f))
                }
            }.flp(MATCH, WRAP))
        }
        vbox {
            addView(content.lp(MATCH, 0, 1f))
            addView(bar.lp(MATCH, WRAP))
            post { select(0, animate = false) }
        }
    }

    fun select(i: Int, animate: Boolean = true) {
        if (!built[i]) {
            tabs[i].view = tabs[i].build()
            content.addView(tabs[i].view.flp(MATCH, MATCH))
            built[i] = true
        }
        tabs.forEachIndexed { j, t -> if (built[j]) t.view.visibility = if (j == i) View.VISIBLE else View.GONE }
        if (current != i) tabs[current].onHide()
        current = i
        tabs[i].onShow()
        items.forEachIndexed { j, v -> v.isSelected = j == i }
        val item = items[i]
        val x = item.left + (item.width - pill.width) / 2f
        if (animate && motionOn()) pill.animate().translationX(x).setDuration(Motion.BASE).setInterpolator(OvershootInterpolator(1.2f)).start()
        else pill.translationX = x
    }

    override fun refresh() = tabs.forEachIndexed { i, t -> if (built[i]) t.refresh() }
    override fun onShow() { if (built[current]) tabs[current].onShow() }
    override fun onHide() { if (built[current]) tabs[current].onHide() }
    override fun onBack(): Boolean = if (current != 0) { select(0); true } else false
}

private val DAYS = listOf("Sen", "Sel", "Rab", "Kam", "Jum", "Sab", "Min")
private val MONTHS = listOf("Januari", "Februari", "Maret", "April", "Mei", "Juni", "Juli", "Agustus", "September", "Oktober", "November", "Desember")
private val LONG_DAYS = listOf("Senin", "Selasa", "Rabu", "Kamis", "Jumat", "Sabtu", "Minggu")

class HomeTab(act: MainActivity, private val shell: ShellScreen) : Screen(act) {
    private lateinit var heroHost: FrameLayout
    private lateinit var greeting: TextView
    private lateinit var weekHost: LinearLayout
    private lateinit var companionHost: LinearLayout
    private var ring: RingView? = null
    private var countdown: TextView? = null
    private var heroKind = ""
    private val tick = object : Runnable {
        override fun run() { updateRing(); Async.main.postDelayed(this, 1000) }
    }

    override fun build(): View = act.run {
        val band = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(C.BAND)
                cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, dp(40).toFloat(), dp(40).toFloat(), dp(40).toFloat(), dp(40).toFloat())
            }
            // Kunang-kunang mengisi ruang kosong di pita atas.
            addView(FirefliesView(context, 10).flp(MATCH, MATCH))
            addView(vbox(24, 0) {
                setPadding(dp(24), act.topInset + dp(16), dp(24), dp(24))
                addView(hbox(Gravity.TOP) {
                    addView(vbox {
                        greeting = text("", T.H1)
                        addView(greeting)
                        val d = LocalDate.now()
                        addView(text("${LONG_DAYS[d.dayOfWeek.value - 1]}, ${d.dayOfMonth} ${MONTHS[d.monthValue - 1]}", T.BODY, C.MUTED).lp(top = 2))
                    }.lp(0, WRAP, 1f))
                    addView(SosHoldButton(context, "Tahan", { act.push(SosCountdownScreen(act, "manual")) }) {
                        toast("Tahan tombol SOS sebentar untuk mengirim.")
                    }.lp(dp(112), dp(48)))
                })
                weekHost = hbox()
                addView(weekHost.lp(top = 16))
                heroHost = FrameLayout(context)
                addView(heroHost.lp(top = 20))
            }.flp(MATCH, WRAP))
        }
        companionHost = vbox()
        scroll(vbox {
            addView(band)
            addView(text("Mau ngapain sekarang?", T.TITLE).lp(start = 24, top = 24, bottom = 12))
            addView(hscroll(hbox(Gravity.TOP) {
                setPadding(dp(24), 0, dp(12), 0)
                addView(action(0, C.BAND, Ic.ALT_ROUTE, "Cek Rute", "Bandingkan rute tercepat dan teraman.") { act.push(RouteScreen(act)) })
                addView(action(1, C.BUTTER_BG, Ic.TIMER, "Mode Tahan-Freeze", "SOS otomatis kalau kamu tidak menjawab.") { act.push(StartTripScreen(act, freeze = true)) })
                addView(action(2, C.LILAC_BG, Ic.PHONE_IN_TALK, "Telepon palsu", "Alasan sopan untuk pergi, pakai suara temanmu.") { act.push(FakeCallScreen(act)) })
                addView(action(3, C.PEACH_BG, Ic.ADD_LOCATION_ALT, "Lapor kejadian", "Bantu warga sekitar tahu titik rawan.") { act.push(ReportFormScreen(act)) })
                addView(action(4, C.SAFE_BG, Ic.AIR, "Latihan napas", "Satu menit untuk menenangkan badan.") { act.push(BreathingScreen(act)) })
            }).lp(MATCH, WRAP))
            addView(text("Lumi kamu", T.TITLE).lp(start = 24, top = 24, bottom = 12))
            addView(companionHost.lp(start = 24, end = 24))
            addView(text("Lumi membantu memanggil bantuan dan menyimpan bukti. Lumi bukan pengganti 112.", T.SMALL, C.MUTED).lp(start = 24, end = 24, top = 20, bottom = 32))
        })
    }

    private fun action(i: Int, bg: Int, ic: String, title: String, body: String, go: () -> Unit): View = act.run {
        card(bg) {
            addView(iconDot(ic, C.BG))
            addView(View(context).lp(MATCH, 0, 1f))
            addView(text(title, T.SUB).lp(top = 12))
            addView(text(body, T.SMALL, C.MUTED).lp(top = 4))
            contentDescription = title
            pressable(go)
            // Tinggi minimal 196dp, tapi boleh memanjang kalau teks butuh lebih (font HP besar).
            // Semua kartu MATCH: LinearLayout menyamakan tingginya dengan kartu tertinggi.
            minimumHeight = dp(196)
        }.lp(dp(156), MATCH, end = 12).enter(i)
    }

    override fun refresh() {
        val p = AppState.profile
        greeting.text = if (p.displayName.isNullOrBlank()) "Halo!" else "Halo, ${p.displayName}"
        renderWeek()
        renderHero()
        renderCompanion()
    }

    override fun onShow() {
        refresh()
        Async.main.removeCallbacks(tick)
        Async.main.post(tick)
    }

    override fun onHide() = Async.main.removeCallbacks(tick)

    /** Strip minggu ala mockup; titik = hari dengan kebiasaan aman (streak). */
    private fun renderWeek(): Unit = act.run {
        weekHost.removeAllViews()
        val today = LocalDate.now()
        val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
        val last = AppState.profile.streakLastDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val streak = AppState.profile.streak
        weekHost.contentDescription = "Streak kebiasaan aman $streak hari"
        for (i in 0 until 7) {
            val d = monday.plusDays(i.toLong())
            val diff = if (last == null) -1 else (last.toEpochDay() - d.toEpochDay()).toInt()
            val done = streak > 0 && diff in 0 until streak
            val isToday = d == today
            weekHost.addView(vbox {
                gravity = Gravity.CENTER_HORIZONTAL
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                addView(text(DAYS[i], T.LABEL, C.MUTED) { gravity = Gravity.CENTER }.lp(MATCH, WRAP))
                addView(text("${d.dayOfMonth}", T.SUB) {
                    gravity = Gravity.CENTER
                    if (isToday) background = circle(C.BG, C.PRIMARY, dp(2))
                }.lp(dp(38), dp(38), top = 6))
                addView(View(context).apply { background = circle(if (done) C.PRIMARY else 0) }.lp(dp(6), dp(6), top = 4, gravity = Gravity.CENTER_HORIZONTAL))
            }.lp(0, WRAP, 1f))
        }
    }

    private fun renderHero(): Unit = act.run {
        val s = AppState.session
        // Karakter ikut jadi kunci supaya maskot di Beranda langsung berganti setelah disimpan di Profil.
        val kind = (if (s == null) "idle" else "active") + "|" + AppState.profile.character
        if (kind == heroKind) return@run
        heroKind = kind
        heroHost.removeAllViews()
        val size = (resources.displayMetrics.widthPixels * 0.6f).toInt().coerceIn(dp(200), dp(250))
        heroHost.addView(vbox {
            gravity = Gravity.CENTER_HORIZONTAL
            if (s == null) {
                ring = null; countdown = null
                addView(vbox {
                    gravity = Gravity.CENTER
                    background = circle(C.BG)
                    elevation = dp(6).toFloat()
                    addView(myLumi(context).lp(size * 2 / 5, size * 2 / 5))
                    addView(text("Mau pulang?", T.TITLE) { gravity = Gravity.CENTER }.lp(size - dp(56), WRAP))
                    addView(text("Lumi temani sampai kamu tiba.", T.BODY, C.MUTED) { gravity = Gravity.CENTER; setLineSpacing(0f, 1.1f) }.lp(size - dp(56), WRAP, top = 2))
                }.lp(size, size).enter(0))
                addView(button("Mulai Pulang Aman", Btn.WHITE) { act.push(StartTripScreen(act)) }.lp(WRAP, WRAP, top = 16).enter(1))
            } else {
                val r = RingView(context).apply { pulse = true }
                ring = r
                val cd = text("--:--", T.DISPLAY)
                countdown = cd
                addView(FrameLayout(context).apply {
                    addView(r.flp(MATCH, MATCH))
                    addView(vbox {
                        gravity = Gravity.CENTER
                        addView(text(s.destinationName ?: "Perjalanan aktif", T.SUB, C.MUTED) { gravity = Gravity.CENTER })
                        addView(cd.lp(WRAP, WRAP, top = 2))
                        addView(text("sampai \"Kamu aman?\"", T.SMALL, C.MUTED) { gravity = Gravity.CENTER })
                    }.flp(MATCH, MATCH, Gravity.CENTER))
                }.lp(size, size))
                addView(button("Lihat perjalanan", Btn.WHITE) { act.push(SessionScreen(act)) }.lp(WRAP, WRAP, top = 16))
                updateRing()
            }
        }.flp(MATCH, WRAP))
    }

    private fun updateRing() {
        val r = ring ?: return
        val due = AppState.nextPromptAt ?: return
        val left = due - System.currentTimeMillis()
        val total = AppState.promptWindowMs.coerceAtLeast(1)
        countdown?.text = formatCountdown(left)
        r.setProgress(1f - left.toFloat() / total)
    }

    private fun renderCompanion(): Unit = act.run {
        companionHost.removeAllViews()
        val p = AppState.profile
        val stage = p.character.stage.coerceIn(1, 4)
        val next = listOf(0, 3, 14, 30).getOrNull(stage)
        companionHost.addView(card {
            addView(hbox {
                addView(myLumi(context).lp(dp(80), dp(80)))
                addView(vbox {
                    addView(text(p.character.name, T.SUB))
                    addView(text("Streak ${p.streak} hari · ${p.points} poin", T.BODY, C.MUTED).lp(top = 2))
                    if (next != null) {
                        addView(FrameLayout(context).apply {
                            background = shape(C.TINT, dp(999).toFloat())
                            val frac = (p.streak.toFloat() / next).coerceIn(0f, 1f)
                            addView(View(context).apply { background = shape(C.PRIMARY, dp(999).toFloat()); pivotX = 0f; scaleX = if (motionOn()) 0f else 1f; if (motionOn()) animate().scaleX(1f).setDuration(Motion.SLOW).start() }
                                .flp((dp(180) * frac).toInt().coerceAtLeast(dp(8)), MATCH))
                        }.lp(dp(180), dp(8), top = 10))
                        addView(text("${next - p.streak} hari lagi sampai ${p.character.name} tumbuh", T.SMALL, C.MUTED).lp(top = 6))
                    } else addView(text("Lentera Penjaga. Cahaya penuh.", T.SMALL, C.MUTED).lp(top = 6))
                }.lp(0, WRAP, 1f, start = 16))
            }.lp())
            contentDescription = "Karakter ${p.character.name}, streak ${p.streak} hari"
            pressable { shell.select(4) }
        }.lp())
        AppState.bootError?.let { err ->
            companionHost.addView(card(C.WARN_BG) { addView(text(err, T.SUB, C.WARN_FG)) }.lp(top = 12))
        }
    }
}