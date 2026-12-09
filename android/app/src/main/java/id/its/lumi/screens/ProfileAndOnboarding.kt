package id.its.lumi.screens

import android.Manifest
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import id.its.lumi.MainActivity
import id.its.lumi.Screen
import id.its.lumi.core.Btn
import id.its.lumi.core.C
import id.its.lumi.core.Ic
import id.its.lumi.core.MATCH
import id.its.lumi.core.Motion
import id.its.lumi.core.T
import id.its.lumi.core.WRAP
import id.its.lumi.core.button
import id.its.lumi.core.card
import id.its.lumi.core.chip
import id.its.lumi.core.circle
import id.its.lumi.core.dp
import id.its.lumi.core.enter
import id.its.lumi.core.field
import id.its.lumi.core.flp
import id.its.lumi.core.hbox
import id.its.lumi.core.icon
import id.its.lumi.core.labeled
import id.its.lumi.core.lp
import id.its.lumi.core.motionOn
import id.its.lumi.core.pressable
import id.its.lumi.core.scroll
import id.its.lumi.core.shape
import id.its.lumi.core.text
import id.its.lumi.core.toast
import id.its.lumi.core.toggleRow
import id.its.lumi.core.vbox
import id.its.lumi.data.Contact
import id.its.lumi.state.AppState
import id.its.lumi.widgets.FirefliesView
import id.its.lumi.widgets.LumiMascotView
import id.its.lumi.widgets.Mood
import id.its.lumi.widgets.parseColorOr
import id.its.lumi.widgets.CHARACTERS
import id.its.lumi.widgets.ACCESSORIES


/** Form 1-3 kontak darurat; dipakai di onboarding dan Profil. */
class ContactsForm(private val act: MainActivity, initial: List<Contact>, private val onChange: (List<Contact>) -> Unit) {
    private val rows = ArrayList<Pair<EditText, EditText>>()
    val view: LinearLayout = act.vbox()

    init {
        (initial.ifEmpty { listOf(Contact("", "")) }).forEach { addRow(it) }
        renderAdd()
    }

    private fun addRow(c: Contact): Unit = act.run {
        val n = field("Nama kontak ${rows.size + 1}", c.name, "Contoh: Ibu", max = 60)
        val p = field("Nomor HP", c.phone, "08xxxxxxxxxx", number = true, max = 20)
        val watcher = object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) = emit()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) = Unit
        }
        n.addTextChangedListener(watcher); p.addTextChangedListener(watcher)
        rows += n to p
        view.addView(card(C.TINT) {
            addView(n.lp())
            addView(p.lp(top = 8))
        }.lp(bottom = 12).enter(rows.size))
    }

    private var addBtn: View? = null
    private fun renderAdd(): Unit = act.run {
        addBtn?.let { view.removeView(it) }
        addBtn = null
        if (rows.size < 3) {
            addBtn = button("Tambah kontak", Btn.OUTLINE, Ic.ADD) { addRow(Contact("", "")); renderAdd() }
            view.addView(addBtn!!.lp())
        }
        emit()
    }

    fun contacts(): List<Contact> = rows.mapNotNull { (n, p) ->
        val name = n.text.toString().trim(); val phone = p.text.toString().trim()
        if (name.isNotEmpty() && Regex("^\\+?[0-9 \\-]{8,20}$").matches(phone)) Contact(name, phone) else null
    }

    private fun emit() = onChange(contacts())
}

/** Onboarding 1 menit: kenalan, kontak, kata sandi + persetujuan. */
class OnboardingScreen(act: MainActivity) : Screen(act) {
    private var page = 0
    private lateinit var host: FrameLayout
    private lateinit var progress: LinearLayout
    private val name by lazy { act.field("Panggilanmu", hint = "Panggilanmu (boleh kosong)", max = 40) }
    private val code by lazy { act.field("Kata sandi rahasia", hint = "Contoh: kopi susu", max = 30) }
    private var contacts: List<Contact> = emptyList()
    private val form by lazy { ContactsForm(act, emptyList()) { contacts = it; nextBtn?.alpha = if (it.isEmpty()) 0.4f else 1f } }
    private var nextBtn: View? = null
    private var audio = false
    private var aiDiary = false

    override fun build(): View = act.run {
        host = FrameLayout(this)
        progress = hbox()
        FrameLayout(this).apply {
            setBackgroundColor(C.BAND)
            addView(FirefliesView(context, 12, seed = 11).flp(MATCH, MATCH))
            addView(vbox {
                setPadding(0, act.topInset + dp(12), 0, 0)
                addView(progress.lp(start = 24, end = 24))
                addView(host.lp(MATCH, 0, 1f))
            }.flp(MATCH, MATCH))
            show(0)
        }
    }

    private fun show(p: Int): Unit = act.run {
        val forward = p >= page
        page = p
        progress.removeAllViews()
        for (i in 0 until 3) progress.addView(View(this).apply { background = shape(if (i <= p) C.PRIMARY else C.BG, dp(9).toFloat()) }.lp(0, dp(6), 1f, start = 3, end = 3))
        val content = scroll(vbox(24, 24) { pageContent(p) })
        host.removeAllViews()
        host.addView(content.flp(MATCH, MATCH))
        if (motionOn()) {
            content.alpha = 0f
            content.translationX = dp(if (forward) 32 else -32).toFloat()
            content.animate().alpha(1f).translationX(0f).setDuration(Motion.SLOW).start()
        }
    }

    private fun LinearLayout.pageContent(p: Int): Unit = act.run {
        when (p) {
            0 -> {
                addView(LumiMascotView(context, mood = Mood.HAPPY).lp(dp(190), dp(190), gravity = Gravity.CENTER_HORIZONTAL, top = 16))
                addView(text("Hai, aku Lumi.", T.DISPLAY).lp(top = 16).enter(1))
                addView(text("Aku membantumu memanggil bantuan dan menyimpan bukti, bahkan saat kamu tidak bisa bergerak atau bicara. Aku bukan pengganti 112.", T.BODY).lp(top = 8).enter(2))
                addView(labeled("Panggilanmu (boleh kosong)", name.also { (it.parent as? android.view.ViewGroup)?.removeView(it) }).lp(top = 24).enter(3))
                addView(button("Lanjut") { show(1) }.lp(top = 24).enter(4))
            }
            1 -> {
                addView(text("Siapa yang perlu tahu saat kamu butuh bantuan?", T.H1))
                addView(text("1 sampai 3 orang. Mereka cukup membuka link, tidak perlu memasang Lumi.", T.BODY, C.MUTED).lp(top = 6, bottom = 20))
                addView(form.view.also { (it.parent as? android.view.ViewGroup)?.removeView(it) })
                nextBtn = button("Lanjut") { if (contacts.isEmpty()) toast("Isi minimal satu kontak dengan nomor yang benar.") else show(2) }
                    .apply { alpha = if (contacts.isEmpty()) 0.4f else 1f }
                addView(nextBtn!!.lp(top = 20))
                addView(button("Kembali", Btn.TEXT) { show(0) }.lp(top = 4))
            }
            else -> {
                addView(text("Satu langkah lagi", T.H1))
                addView(labeled("Kata sandi rahasia", code.also { (it.parent as? android.view.ViewGroup)?.removeView(it) },
                    "Kata biasa, misalnya \"kopi susu\". Ikut terkirim di pesan SOS supaya kontakmu tahu ini serius.").lp(top = 20))
                addView(card {
                    addView(toggleRow("Rekam suara saat SOS", "Potongan 10 detik, langsung diunggah terenkripsi. Ikon mikrofon Android tetap muncul.", audio) { audio = it })
                    addView(toggleRow("Balasan AI di Ruang Aman", "Opsional. Diary tetap tersimpan di HP saja.", aiDiary) { aiDiary = it })
                }.lp(top = 16))
                addView(text("Lokasimu hanya dibagikan saat perjalanan atau SOS aktif, tidak dipakai untuk iklan, dan bisa kamu hapus kapan saja dari Profil.", T.SMALL, C.MUTED).lp(top = 16))
                var busy = false
                addView(button("Mulai pakai Lumi") {
                    if (busy) return@button
                    busy = true
                    val profile = AppState.profile.copy(displayName = name.text.toString().trim(), secretCodeWord = code.text.toString().trim(), consentAudio = audio, consentAiDiary = aiDiary)
                    AppState.saveProfile(profile, contacts) { err ->
                        busy = false
                        if (err != null) toast(err) else askStartupPermissions(act, audio)
                    }
                }.lp(top = 20))
                addView(button("Kembali", Btn.TEXT) { show(1) }.lp(top = 4))
            }
        }
    }
}

fun askStartupPermissions(act: MainActivity, audio: Boolean) {
    val list = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    if (audio) list += Manifest.permission.RECORD_AUDIO
    if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.POST_NOTIFICATIONS
    act.withPermissions(*list.toTypedArray()) { }
}

class ProfileTab(act: MainActivity) : Screen(act) {
    private lateinit var body: LinearLayout

    override fun build(): View = act.run { body = vbox(24, 0); scroll(body).also { render() } }
    override fun refresh() = render()

    private fun render(): Unit = act.run {
        body.removeAllViews()
        body.setPadding(dp(24), act.topInset + dp(20), dp(24), dp(32))
        val p = AppState.profile
        body.addView(text("Profil", T.H1))
        body.addView(card(C.BAND) {
            addView(hbox {
                addView(myLumi(context).lp(dp(80), dp(80)))
                addView(vbox {
                    addView(text(p.character.name, T.SUB))
                    addView(text("Ubah nama dan warna", T.SMALL, C.MUTED))
                }.lp(0, WRAP, 1f, start = 12))
                addView(icon(Ic.CHEVRON_RIGHT, 24f))
            })
            contentDescription = "Ubah karakter"
            pressable { act.push(CharacterScreen(act)) }
        }.lp(top = 20))
        body.addView(hbox {
            addView(text("Kontak darurat", T.TITLE).lp(0, WRAP, 1f))
            addView(button("Ubah", Btn.TEXT, height = 44) { act.push(ContactsScreen(act)) })
        }.lp(top = 20, bottom = 4))
        AppState.contacts.forEach { c ->
            body.addView(hbox {
                addView(icon(Ic.PERSON, 22f, C.PRIMARY_STRONG).apply { background = circle(C.BAND) }.lp(dp(44), dp(44), end = 12))
                addView(vbox { addView(text(c.name, T.SUB)); addView(text(c.phone, T.SMALL, C.MUTED)) }.lp(0, WRAP, 1f))
            }.lp(top = 8))
        }
        body.addView(text("Privasi & persetujuan", T.TITLE).lp(top = 24, bottom = 4))
        body.addView(card(C.TINT) {
            addView(toggleRow("Rekam bukti suara saat SOS", "Android tetap menampilkan ikon mikrofon saat merekam.", p.consentAudio) { save(p.copy(consentAudio = it)) })
            addView(toggleRow("Balasan AI di Ruang Aman", "Teks dikirim sekali untuk dibalas, tidak disimpan server.", p.consentAiDiary) { save(p.copy(consentAiDiary = it)) })
            addView(toggleRow("Mode penyamaran", "Notifikasi memakai nama netral \"Catatan\".", p.disguiseMode) { save(p.copy(disguiseMode = it)) })
        })
        body.addView(button("Hapus semua data", Btn.OUTLINE, Ic.DELETE_FOREVER) {
            confirm("Hapus semua data?", "Profil, kontak, riwayat perjalanan, rekaman, diary, dan suara telepon palsu dihapus permanen.", "Hapus") {
                AppState.wipeEverything(act) { err -> if (err != null) toast(err) }
            }
        }.lp(top = 24))
        body.addView(text("Data lokasi tidak dipakai untuk iklan. Lumi bukan pengganti 112.", T.SMALL, C.MUTED).lp(top = 12))
    }

    private fun save(p: id.its.lumi.data.Profile) = AppState.saveProfile(p) { err -> if (err != null) act.toast(err) }
}

class ContactsScreen(act: MainActivity) : Screen(act) {
    override fun build(): View = page("Kontak darurat") {
        var list = AppState.contacts
        val form = ContactsForm(act, AppState.contacts) { list = it }
        addView(form.view.lp(top = 8))
        addView(act.button("Simpan") {
            if (list.isEmpty()) return@button act.toast("Isi minimal satu kontak dengan nomor yang benar.")
            AppState.saveProfile(AppState.profile, list) { err -> if (err != null) act.toast(err) else act.pop() }
        }.lp(top = 12))
    }
}

/**
 * Kustomisasi karakter (gaya pembuat avatar): pratinjau besar di atas, tab Karakter / Warna / Aksesori,
 * grid pilihan. Aksesori terbuka sesuai streak kebiasaan aman, bukan dari melapor kejadian.
 */
class CharacterScreen(act: MainActivity) : Screen(act) {
    private val start = AppState.profile.character
    private var shape = CHARACTERS.firstOrNull { it.id == start.shape }?.id ?: CHARACTERS.first().id
    private var color = start.color
    private val equipped = start.accessories.toMutableList()
    private var tab = 0
    private lateinit var preview: LumiMascotView
    private lateinit var grid: LinearLayout
    private lateinit var tabs: LinearLayout
    private lateinit var caption: android.widget.TextView

    override fun build(): View = act.run {
        preview = LumiMascotView(this, parseColorOr(color), start.stage, Mood.HAPPY, shape, equipped.toList())
        caption = text("", T.SMALL, C.MUTED) { gravity = Gravity.CENTER }
        val name = field("Nama karakter", start.name, max = 20)
        grid = vbox()
        tabs = hbox()
        val content = vbox(24, 0) {
            addView(FrameLayout(context).apply {
                background = shape(C.BAND, dp(28).toFloat())
                addView(FirefliesView(context, 10, seed = 5).flp(MATCH, MATCH))
                addView(preview.flp(dp(196), dp(196), Gravity.CENTER))
            }.lp(MATCH, dp(236), top = 4))
            addView(caption.lp(top = 8))
            addView(labeled("Nama karakter", name).lp(top = 14))
            addView(tabs.apply { background = shape(C.TINT, dp(999).toFloat()); setPadding(dp(4), dp(4), dp(4), dp(4)) }.lp(top = 18))
            addView(grid.lp(top = 14))
            addView(button("Simpan karakter") {
                val n = name.text.toString().trim().ifEmpty { CHARACTERS.first { it.id == shape }.name }
                AppState.updateCharacter(n, shape, color, equipped.toList()) { err -> if (err != null) toast(err) else { toast("Karakter tersimpan."); act.pop() } }
            }.lp(top = 20, bottom = 32))
        }
        renderTabs(); renderGrid(); updatePreview(false)
        vbox {
            setBackgroundColor(C.BG)
            addView(topBar("Karaktermu"))
            addView(scroll(content).lp(MATCH, 0, 1f))
        }
    }

    private fun renderTabs(): Unit = act.run {
        tabs.removeAllViews()
        listOf("Karakter" to Ic.PERSON, "Warna" to Ic.FAVORITE, "Aksesori" to Ic.CHECK_CIRCLE).forEachIndexed { i, (label, ic) ->
            val on = i == tab
            tabs.addView(hbox(Gravity.CENTER) {
                minimumHeight = dp(44)
                background = if (on) shape(C.BG, dp(999).toFloat()) else null
                elevation = if (on) dp(2).toFloat() else 0f
                addView(icon(ic, 18f, if (on) C.PRIMARY else C.MUTED).lp(WRAP, WRAP, end = 6))
                addView(text(label, T.SUB, if (on) C.INK else C.MUTED) { textSize = 14f })
                contentDescription = "Tab $label"
                isSelected = on
                pressable { tab = i; renderTabs(); renderGrid() }
            }.lp(0, WRAP, 1f))
        }
    }

    private fun renderGrid() {
        grid.removeAllViews()
        when (tab) {
            0 -> rows(CHARACTERS.map { k ->
                tile(k.id == shape, k.name) {
                    LumiMascotView(act, parseColorOr(k.defaultColor), 1, Mood.CALM, k.id).lp(act.dp(64), act.dp(64))
                } .also { v -> v.pressable { shape = k.id; color = k.defaultColor; renderGrid(); updatePreview() } }
            }, 3)
            1 -> rows(COLORS.map { (hex, label) ->
                tile(hex.equals(color, true), label) {
                    View(act).apply { background = circle(parseColorOr(hex), C.LINE, act.dp(1)) }.lp(act.dp(48), act.dp(48))
                }.also { v -> v.pressable { color = hex; renderGrid(); updatePreview() } }
            }, 4)
            else -> {
                val streak = AppState.profile.streak
                val none = tile(equipped.isEmpty(), "Tanpa") {
                    LumiMascotView(act, parseColorOr(color), 1, Mood.CALM, shape).lp(act.dp(64), act.dp(64))
                }.also { v -> v.pressable { equipped.clear(); renderGrid(); updatePreview() } }
                rows(listOf(none) + ACCESSORIES.map { a ->
                    val locked = streak < a.minStreak
                    tile(a.id in equipped, if (locked) "Streak ${a.minStreak}" else a.name, locked) {
                        LumiMascotView(act, parseColorOr(color), 1, Mood.CALM, shape, listOf(a.id)).lp(act.dp(64), act.dp(64))
                    }.also { v ->
                        v.contentDescription = if (locked) "${a.name}, terkunci sampai streak ${a.minStreak} hari" else a.name
                        v.pressable {
                            if (locked) { act.toast("${a.name} terbuka setelah streak kebiasaan aman ${a.minStreak} hari."); return@pressable }
                            if (a.id in equipped) equipped.remove(a.id)
                            else { equipped.removeAll { id -> ACCESSORIES.firstOrNull { it.id == id }?.slot == a.slot }; equipped += a.id }
                            renderGrid(); updatePreview()
                        }
                    }
                }, 3)
            }
        }
    }

    /** Satu kotak pilihan: gambar + label, garis tepi biru saat dipilih, ikon gembok saat terkunci. */
    private fun tile(selected: Boolean, label: String, locked: Boolean = false, art: () -> View): View = act.run {
        FrameLayout(this).apply {
            background = shape(if (selected) C.BAND else C.BG, dp(20).toFloat(), if (selected) C.PRIMARY else C.LINE, dp(if (selected) 2 else 1))
            addView(vbox(6, 10) {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(art().also { it.isClickable = false; it.isLongClickable = false })
                addView(text(label, T.LABEL, if (locked) C.MUTED else C.INK) { gravity = Gravity.CENTER; maxLines = 1 }.lp(WRAP, WRAP, top = 6))
                alpha = if (locked) 0.55f else 1f
            }.flp(MATCH, WRAP))
            if (locked) addView(icon(Ic.LOCK, 16f, C.MUTED).flp(WRAP, WRAP, Gravity.TOP or Gravity.END, t = 6, r = 8))
            if (selected) addView(icon(Ic.CHECK_CIRCLE, 18f, C.PRIMARY).flp(WRAP, WRAP, Gravity.TOP or Gravity.END, t = 6, r = 8))
            isSelected = selected
            if (contentDescription == null) contentDescription = label
        }
    }

    private fun rows(items: List<View>, cols: Int): Unit = act.run {
        items.chunked(cols).forEachIndexed { r, row ->
            grid.addView(hbox(Gravity.TOP) {
                row.forEachIndexed { i, v -> addView(v.lp(0, WRAP, 1f, end = if (i < cols - 1) 10 else 0).enter(r * cols + i)) }
                repeat(cols - row.size) { addView(View(context).lp(0, 1, 1f, start = 10)) }
            }.lp(bottom = 10))
        }
    }

    private fun updatePreview(animate: Boolean = true) {
        preview.shape = shape
        preview.bodyColor = parseColorOr(color)
        preview.accessories = equipped.toList()
        preview.contentDescription = "Pratinjau karakter " + CHARACTERS.first { it.id == shape }.name
        caption.text = CHARACTERS.first { it.id == shape }.blurb
        if (animate) preview.hop() else preview.invalidate()
    }

    private companion object {
        /** Warna tubuh: semuanya lembut dan netral gender. */
        val COLORS = listOf(
            "#FFE08A" to "Madu", "#FFE9A8" to "Lemon", "#FFD3BA" to "Peach", "#F6C9D0" to "Mawar",
            "#BFD9F2" to "Langit", "#BFE3D2" to "Mint", "#C9C3F2" to "Lavender", "#EEEBFB" to "Kabut",
        )
    }
}
