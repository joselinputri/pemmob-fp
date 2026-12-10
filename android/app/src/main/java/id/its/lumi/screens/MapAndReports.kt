package id.its.lumi.screens

import android.content.Intent
import android.graphics.BitmapFactory
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import id.its.lumi.MainActivity
import id.its.lumi.Screen
import id.its.lumi.core.Async
import id.its.lumi.core.Btn
import id.its.lumi.core.C
import id.its.lumi.core.Ic
import id.its.lumi.core.MATCH
import id.its.lumi.core.T
import id.its.lumi.core.WRAP
import id.its.lumi.core.badge
import id.its.lumi.core.button
import id.its.lumi.core.card
import id.its.lumi.core.chip
import id.its.lumi.core.dp
import id.its.lumi.core.enter
import id.its.lumi.core.field
import id.its.lumi.core.flp
import id.its.lumi.core.hbox
import id.its.lumi.core.hscroll
import id.its.lumi.core.icon
import id.its.lumi.core.iconDot
import id.its.lumi.core.labeled
import id.its.lumi.core.lp
import id.its.lumi.core.pressable
import id.its.lumi.core.scroll
import id.its.lumi.core.shape
import id.its.lumi.core.text
import id.its.lumi.core.toast
import id.its.lumi.core.userMessage
import id.its.lumi.core.vbox
import id.its.lumi.data.Report
import id.its.lumi.data.RouteOption
import id.its.lumi.data.categoryLabel
import id.its.lumi.sensors.GeoPlace
import id.its.lumi.sensors.LightMeter
import id.its.lumi.sensors.LocationService
import id.its.lumi.state.AppState
import id.its.lumi.widgets.Mood
import id.its.lumi.widgets.TileMapView
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalTime

val categoryIcon = mapOf(
    "begal" to Ic.REPORT, "pelecehan" to Ic.FRONT_HAND, "jalan_gelap" to Ic.LIGHTBULB,
    "kecelakaan" to Ic.CAR_CRASH, "banjir" to Ic.WATER, "lainnya" to Ic.INFO,
)

fun timeAgo(t: Long?): String {
    if (t == null) return ""
    val m = (System.currentTimeMillis() - t) / 60_000
    return when {
        m < 60 -> "${m.coerceIn(1, 59)} menit lalu"
        m < 1440 -> "${m / 60} jam lalu"
        else -> "${m / 1440} hari lalu"
    }
}

class MapTab(act: MainActivity) : Screen(act) {
    private lateinit var map: TileMapView
    private lateinit var list: LinearLayout
    private lateinit var filters: LinearLayout
    private var time = "all"
    private var category: String? = null
    private var center = LocationService.FALLBACK
    private var loaded = false

    override fun build(): View = act.run {
        map = TileMapView(this).apply { moveTo(center.lat, center.lng, 14.0) }
        list = vbox()
        filters = vbox()
        val sheet = vbox(20, 10) {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(C.BG)
                cornerRadii = floatArrayOf(dp(32).toFloat(), dp(32).toFloat(), dp(32).toFloat(), dp(32).toFloat(), 0f, 0f, 0f, 0f)
            }
            elevation = dp(10).toFloat()
            addView(View(context).apply { background = shape(C.LINE, dp(9).toFloat()) }.lp(dp(40), dp(5), gravity = Gravity.CENTER_HORIZONTAL, bottom = 12))
            addView(hbox {
                addView(text("Laporan sekitar", T.TITLE).lp(0, WRAP, 1f))
                addView(button("Lapor", Btn.PRIMARY, Ic.ADD_LOCATION_ALT, height = 44) { act.push(ReportFormScreen(act)) }.lp(WRAP, WRAP))
            })
            addView(text("Dari laporan warga dan berita, bukan data resmi kepolisian.", T.SMALL, C.MUTED).lp(top = 2, bottom = 10))
            addView(scroll(list).lp(MATCH, dp(220)))
        }
        FrameLayout(this).apply {
            addView(map.flp(MATCH, MATCH))
            addView(filters.flp(MATCH, WRAP, l = 16, r = 16, t = 0).apply { setPadding(0, act.topInset + dp(8), 0, 0) })
            addView(sheet.flp(MATCH, WRAP, android.view.Gravity.BOTTOM))
            renderFilters()
        }
    }

    private fun renderFilters(): Unit = act.run {
        filters.removeAllViews()
        filters.addView(hbox {
            addView(hbox {
                background = shape(C.BG, dp(999).toFloat())
                elevation = dp(4).toFloat()
                setPadding(dp(4), dp(4), dp(4), dp(4))
                listOf("all" to "Semua", "day" to "Siang", "night" to "Malam").forEach { (k, v) ->
                    addView(text(v, T.SUB, if (k == time) C.INK else C.MUTED) {
                        gravity = Gravity.CENTER
                        background = if (k == time) shape(C.BAND, dp(999).toFloat()) else null
                        contentDescription = "Filter $v"
                        pressable { time = k; renderFilters(); load() }
                    }.lp(0, dp(40), 1f))
                }
            }.lp(0, WRAP, 1f, end = 8))
            addView(icon(Ic.ALT_ROUTE, 24f, C.PRIMARY_STRONG).apply {
                background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(C.BG) }
                elevation = dp(4).toFloat()
                contentDescription = "Cek Rute"
                pressable { act.push(RouteScreen(act)) }
            }.lp(dp(48), dp(48)))
        })
        filters.addView(hscroll(hbox {
            categoryLabel.forEach { (k, v) ->
                addView(chip(v, category == k, categoryIcon[k]) { category = if (category == k) null else k; renderFilters(); load() }.apply { elevation = dp(2).toFloat() }.lp(WRAP, WRAP, end = 8))
            }
        }).lp(top = 8))
    }

    override fun onShow() {
        if (loaded) return
        loaded = true
        list.removeAllViews()
        list.addView(act.text("Mencari lokasimu\u2026", T.BODY, C.MUTED))
        act.withLocation {
            AppState.location.current(withAddress = false) { f ->
                if (f != null) { center = f; map.me = doubleArrayOf(f.lat, f.lng); map.moveTo(f.lat, f.lng, 15.0) }
                else act.toast("Lokasi belum diizinkan atau GPS mati. Peta menampilkan pusat Surabaya.")
                load()
            }
        }
    }

    private fun load(): Unit = act.run {
        list.removeAllViews()
        list.addView(text("Memuat…", T.BODY, C.MUTED))
        Async.run({ AppState.api.reportsNearby(center.lat, center.lng, category, time) }) { r ->
            list.removeAllViews()
            r.onFailure { e ->
                list.addView(card(C.WARN_BG) {
                    addView(text(e.userMessage(), T.SUB, C.WARN_FG))
                    addView(button("Coba lagi", Btn.TEXT) { load() }.lp(WRAP, WRAP))
                })
            }.onSuccess { reports ->
                map.markers = reports.map { rep -> TileMapView.Marker(rep.lat, rep.lng, categoryIcon[rep.category] ?: Ic.INFO, rep.verified, categoryLabel[rep.category] ?: "") { detail(rep) } }
                if (reports.isEmpty()) list.addView(emptyState("Belum ada laporan di sekitar", "Radius 3 km. Kalau kamu melihat sesuatu, ketuk Lapor."))
                reports.forEachIndexed { i, rep -> list.addView(reportTile(rep).lp(bottom = 8).enter(i)) }
            }
        }
    }

    private fun reportTile(r: Report): View = act.run {
        card(C.TINT) {
            addView(hbox {
                addView(iconDot(categoryIcon[r.category] ?: Ic.INFO, C.BG))
                addView(vbox {
                    addView(text(categoryLabel[r.category] ?: r.category, T.SUB))
                    addView(text(listOfNotNull(r.address, timeAgo(r.createdAt).ifEmpty { null }, if (r.fromNews) "dari berita" else null).joinToString(" · "), T.SMALL, C.MUTED) {
                        maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }.lp(0, WRAP, 1f, start = 12, end = 8))
                addView(badge(r.verified, if (r.verified) "Terverifikasi" else "Perlu dicek"))
            })
            contentDescription = "${categoryLabel[r.category]}, ${if (r.verified) "terverifikasi" else "perlu dicek"}"
            pressable { detail(r) }
        }
    }

    private fun detail(r: Report) {
        map.moveTo(r.lat, r.lng, 16.0)
        var picked: String? = null
        sheet { d ->
            addView(act.hbox {
                addView(act.text(categoryLabel[r.category] ?: r.category, T.H1).lp(0, WRAP, 1f))
                addView(act.badge(r.verified, (if (r.verified) "Terverifikasi" else "Perlu dicek") + " · ${r.trustScore}"))
            })
            addView(act.text(listOfNotNull(r.address, timeAgo(r.createdAt)).joinToString(" · "), T.SMALL, C.MUTED).lp(top = 4))
            addView(act.text(r.description, T.BODY).lp(top = 12))
            addView(act.card(C.TINT) { addView(act.text(r.reason ?: "Skor kepercayaan dihitung AI dari jarak pelapor, keaslian foto, reputasi pelapor, dan isi laporan.", T.SMALL)) }.lp(top = 12))
            addView(act.text("Kamu di sekitar sini?", T.SUB).lp(top = 16, bottom = 8))
            val row = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val thanks = act.text("", T.SUB, C.SAFE_FG)
            fun render() {
                row.removeAllViews()
                listOf("saya_juga_lihat" to "Saya juga lihat", "sudah_aman" to "Sudah aman", "hati_hati_ya" to "Hati-hati ya", "info_keliru" to "Info keliru").chunked(2).forEach { pair ->
                    row.addView(act.hbox {
                        pair.forEach { (k, v) ->
                            addView(act.chip(v, picked == k) {
                                if (picked != null) return@chip
                                picked = k; render()
                                Async.run({ AppState.api.react(r.id, k) }) { res ->
                                    if (res.isSuccess) { thanks.text = "Terima kasih. Konfirmasimu membantu warga lain."; AppState.habit("konfirmasi_laporan") }
                                    else { picked = null; render(); act.toast(res.exceptionOrNull()!!.userMessage()) }
                                }
                            }.lp(0, WRAP, 1f, end = 8))
                        }
                    }.lp(bottom = 8))
                }
            }
            render()
            addView(row)
            addView(thanks)
        }
    }
}

/** Form lapor kejadian. Nada netral dan tenang. */
class ReportFormScreen(act: MainActivity) : Screen(act) {
    private var category: String? = null
    private var photo: ByteArray? = null
    private var light: LightMeter? = null

    override fun onShow() { light?.start() }
    override fun onHide() { light?.stop() }

    override fun build(): View = page("Lapor kejadian") {
        val chips = act.vbox()
        val photoHost = act.vbox()
        fun renderChips() {
            chips.removeAllViews()
            categoryLabel.entries.chunked(2).forEach { row ->
                chips.addView(act.hbox { row.forEach { (k, v) -> addView(act.chip(v, category == k, categoryIcon[k]) { category = if (category == k) null else k; renderChips(); renderPhoto(photoHost) }.lp(WRAP, WRAP, end = 8)) } }.lp(bottom = 8))
            }
        }
        renderChips()
        addView(act.text("Jenis kejadian", T.SUB).lp(top = 8, bottom = 8))
        addView(chips)
        addView(act.text("Boleh dikosongkan, AI akan memilihkan.", T.SMALL, C.MUTED))
        // Sensor cahaya: baca lux di lokasi pelapor sebagai bukti tambahan.
        val luxView = act.text("Sensor cahaya: membaca\u2026", T.SMALL, C.MUTED)
        addView(act.card(C.TINT) { addView(luxView) }.lp(top = 12))
        val meter = LightMeter(act) { lux ->
            val dark = lux < LightMeter.DARK_LUX
            luxView.text = "Sensor cahaya: ${lux.toInt()} lux (${LightMeter.label(lux)})" +
                    if (dark && category != "jalan_gelap") ". Cocok dilaporkan sebagai Jalan gelap." else ""
        }
        if (!meter.available) luxView.text = "Sensor cahaya tidak tersedia di HP ini."
        light = meter
        val desc = act.field("Apa yang terjadi?", lines = 5, max = 500)
        addView(act.labeled("Apa yang terjadi?", desc, "Tulis pola lokasi dan waktu. Jangan tulis nama, ciri fisik pelaku, atau nomor HP.").lp(top = 20))
        addView(photoHost.lp(top = 16))
        renderPhoto(photoHost)
        addView(act.text("Titik laporan memakai lokasimu sekarang.", T.SMALL, C.MUTED).lp(top = 8))
        var busy = false
        val submit = act.button("Kirim laporan") {
            if (busy) return@button
            val text = desc.text.toString().trim()
            if (text.length < 5) { desc.error = "Ceritakan singkat apa yang terjadi (minimal 5 huruf)."; return@button }
            busy = true
            act.toast("AI sedang memeriksa…")
            act.withLocation { send(text) { busy = false } }
        }
        addView(submit.lp(top = 20))
    }

    private fun renderPhoto(host: LinearLayout): Unit = act.run {
        host.removeAllViews()
        if (category == "pelecehan") {
            host.addView(card(C.LILAC_BG) { addView(text("Laporan pelecehan tidak menampilkan foto ke publik. Kalau kamu butuh dukungan, buka tab Bantuan.", T.BODY, C.LILAC_FG)) })
            return@run
        }
        host.addView(button(if (photo == null) "Ambil foto dari kamera" else "Foto siap, ambil ulang", Btn.OUTLINE, if (photo == null) Ic.PHOTO_CAMERA else Ic.CHECK_CIRCLE) {
            act.withPermissions(android.Manifest.permission.CAMERA) { ok ->
                if (!ok) return@withPermissions act.toast("Izin kamera dibutuhkan. Aktifkan di Pengaturan > Aplikasi > Lumi > Izin.")
                val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                    .putExtra(MediaStore.EXTRA_OUTPUT, PhotoProvider.uri())
                    .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                act.launchForResult(i) { okResult ->
                    if (!okResult) return@launchForResult
                    Async.run({ compress(File(cacheDir, "report_photo.jpg")) }) { r -> photo = r.getOrNull(); renderPhoto(host) }
                }
            }
        })
    }

    /** Perkecil ke sisi terpanjang 1600 px, JPEG 70%: hemat kuota saat upload. */
    private fun compress(f: File): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
        val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
        val out = ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, out)
        f.delete()
        return out.toByteArray()
    }

    private fun send(raw: String, done: () -> Unit) {
        // Data sensor cahaya ikut dikirim untuk laporan gelap supaya bisa dinilai AI.
        val lux = light?.lux
        val note = if (lux != null && (category == "jalan_gelap" || lux < LightMeter.DARK_LUX)) " [Sensor cahaya: ${lux.toInt()} lux]" else ""
        val description = if (raw.length + note.length <= 500) raw + note else raw
        AppState.location.current { fix ->
            if (fix == null) { done(); act.toast("Izin lokasi dibutuhkan untuk menandai titik laporan."); return@current }
            val bytes = photo.takeIf { category != "pelecehan" }
            Async.run({
                val path = bytes?.let { b -> AppState.api.reportPhotoUploadUrl().also { (_, url) -> if (url != null) AppState.api.uploadSigned(url, b, "image/jpeg") }.first }
                AppState.api.createReport(category, description, fix.lat, fix.lng, fix.address, path, LocalTime.now().hour)
            }) { r ->
                done()
                r.onFailure { act.toast(it.userMessage()) }.onSuccess { res ->
                    sheet { d ->
                        addView(act.text("Laporan diterima", T.TITLE))
                        addView(act.badge(res.status == "terverifikasi", "${if (res.status == "terverifikasi") "Terverifikasi" else if (res.status == "diragukan") "Diragukan" else "Perlu dicek"} · ${res.score}").lp(WRAP, WRAP, top = 10))
                        addView(act.text(res.reason, T.BODY).lp(top = 10))
                        addView(act.text(if (res.status == "diragukan") "Belum tampil di peta sampai ada konfirmasi warga lain." else "Tampil di peta selama 72 jam.", T.SMALL, C.MUTED).lp(top = 8))
                        addView(act.button("Selesai") { d.dismiss(); act.pop() }.lp(top = 16))
                    }
                }
            }
        }
    }
}

class RouteScreen(act: MainActivity) : Screen(act) {
    private lateinit var map: TileMapView
    private lateinit var cards: LinearLayout
    private var routes: List<RouteOption> = emptyList()
    private var selected: String? = null
    private lateinit var dest: android.widget.EditText
    private lateinit var sugg: LinearLayout
    private lateinit var suggBox: View
    private var muteWatcher = false
    private var pendingQuery = ""
    private var suggestSeq = 0
    private val suggestTask = Runnable { loadSuggestions(pendingQuery) }
    // Mode navigasi
    private lateinit var searchRow: View
    private lateinit var cardsScroll: View
    private lateinit var note: View
    private lateinit var navBox: LinearLayout
    private lateinit var navMain: android.widget.TextView
    private lateinit var navSub: android.widget.TextView
    private var stopWatch: (() -> Unit)? = null
    private var navRoute: RouteOption? = null
    private var navRemain = DoubleArray(0) // jarak (m) dari titik i ke ujung rute
    private var place: GeoPlace? = null

    override fun build(): View = act.run {
        dest = field("Tujuan", hint = "Tujuan, misalnya Jl. Keputih Tegal")
        // Saran alamat muncul sambil mengetik (jeda 0,45 detik setelah berhenti mengetik).
        dest.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (muteWatcher) return
                val q = s?.toString()?.trim().orEmpty()
                Async.main.removeCallbacks(suggestTask)
                if (q.length < 3) { hideSuggestions(); return }
                pendingQuery = q
                Async.main.postDelayed(suggestTask, 450)
            }
        })
        sugg = vbox()
        suggBox = scroll(sugg).apply { visibility = View.GONE; setBackgroundColor(C.BG) }
        map = TileMapView(this)
        cards = hbox(Gravity.TOP)
        navMain = text("", T.H1)
        navSub = text("", T.SMALL, C.MUTED)
        navBox = card(C.BAND) {
            addView(text("Navigasi", T.LABEL, C.MUTED))
            addView(navMain.lp(top = 4))
            addView(navSub.lp(top = 2))
            addView(hbox {
                addView(button("Pulang Aman", Btn.PRIMARY, height = 44) { startTripFromNav() }.lp(0, WRAP, 1f, end = 8))
                addView(button("Selesai", Btn.OUTLINE, height = 44) { stopNav() }.lp(0, WRAP, 1f))
            }.lp(top = 12))
        }.apply { visibility = View.GONE }
        vbox {
            addView(topBar("Cek Rute"))
            searchRow = hbox {
                addView(dest.lp(0, WRAP, 1f, end = 8))
                addView(icon(Ic.SEARCH, 24f, C.BG).apply {
                    background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(C.PRIMARY) }
                    contentDescription = "Cari rute"
                    pressable { hideSuggestions(); search(dest.text.toString().trim()) }
                }.lp(dp(52), dp(52)))
            }.lp(start = 24, end = 24, bottom = 12)
            addView(searchRow)
            addView(navBox.lp(start = 16, end = 16, bottom = 12))
            addView(suggBox.lp(MATCH, dp(280)))
            addView(map.lp(MATCH, 0, 1f))
            cardsScroll = hscroll(cards.apply { setPadding(dp(16), dp(16), dp(16), dp(8)) }).lp(MATCH, WRAP)
            addView(cardsScroll)
            note = text("Skor berdasarkan laporan warga dan data terbuka, bukan jaminan keamanan.", T.SMALL, C.MUTED).lp(start = 24, end = 24, bottom = 16)
            addView(note)
            post { cards.addView(emptyState("Mau lewat mana?", "Lumi membandingkan rute tercepat dengan rute yang paling sedikit titik laporannya.", Mood.CALM).lp(resources.displayMetrics.widthPixels - dp(32), WRAP)) }
        }
    }

    private fun loadSuggestions(q: String) {
        val seq = ++suggestSeq
        Async.run({ AppState.location.suggest(q) }) { r ->
            if (seq != suggestSeq) return@run // sudah ada ketikan yang lebih baru
            showSuggestions(r.getOrDefault(emptyList()))
        }
    }

    private fun showSuggestions(places: List<GeoPlace>) {
        sugg.removeAllViews()
        if (places.isEmpty()) { hideSuggestions(); return }
        places.forEachIndexed { i, p ->
            if (i > 0) sugg.addView(View(act).apply { setBackgroundColor(C.LINE) }.lp(MATCH, 1, start = 24, end = 24))
            sugg.addView(act.hbox {
                addView(act.icon(Ic.PLACE, 20f, C.PRIMARY).lp(WRAP, WRAP, end = 12))
                addView(act.text(p.label, T.BODY).lp(0, WRAP, 1f))
                setPadding(act.dp(24), act.dp(14), act.dp(24), act.dp(14))
                contentDescription = "Pilih ${p.label}"
                pressable { choose(p) }
            })
        }
        suggBox.visibility = View.VISIBLE
    }

    private fun hideSuggestions() {
        Async.main.removeCallbacks(suggestTask)
        suggestSeq++
        if (::suggBox.isInitialized) suggBox.visibility = View.GONE
    }

    private fun choose(place: GeoPlace) {
        muteWatcher = true
        dest.setText(place.label)
        dest.setSelection(dest.text.length)
        muteWatcher = false
        hideSuggestions()
        (act.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
            .hideSoftInputFromWindow(dest.windowToken, 0)
        route(place)
    }

    /** Tombol cari: cari lebih lengkap (Photon + Nominatim), hasilnya tampil di daftar saran yang sama. */
    private fun search(q: String) {
        if (q.isEmpty()) return
        val seq = ++suggestSeq
        Async.run({ AppState.location.searchPlaces(q) }) { r ->
            if (seq != suggestSeq) return@run
            val places = r.getOrDefault(emptyList())
            if (places.isEmpty()) act.toast("Tujuan tidak ketemu. Coba nama jalan lain.")
            showSuggestions(places)
        }
    }

    private fun route(place: GeoPlace) {
        this.place = place
        act.toast("Mencari rute…")
        act.withLocation {
            AppState.location.current(withAddress = false) { from ->
                if (from == null) { act.toast("Izin lokasi dibutuhkan untuk titik awal rute."); return@current }
                val dest = doubleArrayOf(place.lat, place.lng)
                val straight = FloatArray(1)
                android.location.Location.distanceBetween(from.lat, from.lng, dest[0], dest[1], straight)
                if (straight[0] < 100f) { act.toast("Kamu sudah berada di dekat tujuan."); return@current }
                Async.run({ AppState.api.checkRoute(from.lat, from.lng, dest[0], dest[1]) }) { r ->
                    r.onFailure { act.toast(it.userMessage()) }
                    r.onSuccess { all ->
                        // Buang rute cadangan buatan backend (garis lurus 1,2 km / 6 menit) untuk tujuan tak terjangkau.
                        // Rute jalan asli tidak lebih pendek dari garis lurus; toleransi 300 m karena titik awal/tujuan
                        // ditempelkan ke jalan terdekat.
                        val list = all.filter { o ->
                            val fake = o.points.size <= 3 && o.distanceMeters == 1200 && o.durationSeconds == 360
                            !fake && o.distanceMeters + 300 >= straight[0] * 0.9f
                        }
                        if (list.isEmpty()) {
                            act.toast("Rute tidak ditemukan. Tujuan terlalu jauh atau tidak terhubung jalan darat.")
                            return@onSuccess
                        }
                        routes = list
                        selected = list.firstOrNull { it.label == "teraman" }?.id ?: list.firstOrNull()?.id
                        map.me = doubleArrayOf(from.lat, from.lng)
                        // Penanda tujuan supaya ujung rute jelas.
                        map.markers = listOf(TileMapView.Marker(dest[0], dest[1], Ic.PLACE, true, "Tujuan") { act.toast("Tujuan: ${place.label}") })
                        render()
                        map.post { map.fit(list.flatMap { it.points } + listOf(dest)) }
                        AppState.habit("cek_rute")
                    }
                }
            }
        }
    }

    private fun meters(a: DoubleArray, b: DoubleArray): Double {
        val out = FloatArray(1)
        android.location.Location.distanceBetween(a[0], a[1], b[0], b[1], out)
        return out[0].toDouble()
    }

    /** Mode navigasi: peta mengikuti posisi, sisa jarak/waktu/jam tiba diperbarui terus. */
    private fun startNav(r: RouteOption) {
        if (r.points.size < 2) return
        if (!AppState.location.hasPermission()) { act.toast("Izin lokasi dibutuhkan untuk navigasi."); return }
        navRoute = r
        val remain = DoubleArray(r.points.size)
        for (i in r.points.size - 2 downTo 0) remain[i] = remain[i + 1] + meters(r.points[i], r.points[i + 1])
        navRemain = remain
        hideSuggestions()
        searchRow.visibility = View.GONE
        cardsScroll.visibility = View.GONE
        note.visibility = View.GONE
        navBox.visibility = View.VISIBLE
        navMain.text = "Mencari posisimu…"
        navSub.text = ""
        map.lines = listOf(TileMapView.Line(r.points, C.PRIMARY, 7f))
        act.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        stopWatch?.invoke()
        stopWatch = AppState.location.watch { loc -> onNavFix(loc.latitude, loc.longitude) }
    }

    private fun onNavFix(lat: Double, lng: Double) {
        val r = navRoute ?: return
        val me = doubleArrayOf(lat, lng)
        map.me = me
        map.moveTo(lat, lng, maxOf(map.zoom, 16.0))
        if (meters(me, r.points.last()) < 50) {
            act.toast("Kamu sudah sampai di tujuan.")
            stopNav()
            return
        }
        var best = 0
        var bestD = Double.MAX_VALUE
        r.points.forEachIndexed { i, p -> val d = meters(me, p); if (d < bestD) { bestD = d; best = i } }
        val remaining = bestD + navRemain[best]
        val secs = (r.durationSeconds * (remaining / navRemain[0].coerceAtLeast(1.0))).toLong()
        val eta = LocalTime.now().plusSeconds(secs).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        navMain.text = "${"%.1f".format(remaining / 1000.0)} km · ${(secs / 60).coerceAtLeast(1)} menit"
        navSub.text = if (bestD > 100) "Tiba ±$eta · Kamu keluar dari rute, kembali ke garis biru." else "Tiba ±$eta"
    }

    private fun stopNav() {
        stopWatch?.invoke()
        stopWatch = null
        if (navRoute == null) return
        navRoute = null
        act.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        navBox.visibility = View.GONE
        searchRow.visibility = View.VISIBLE
        cardsScroll.visibility = View.VISIBLE
        note.visibility = View.VISIBLE
        render()
        map.post { map.fit(routes.flatMap { it.points }) }
    }

    /** Lanjut ke Pulang Aman dengan tujuan dan perkiraan waktu dari rute ini. */
    private fun startTripFromNav() {
        val r = navRoute ?: return
        val label = place?.label.orEmpty()
        stopNav()
        act.push(StartTripScreen(act, presetDest = label, presetEta = (r.durationSeconds + 59) / 60))
    }

    override fun onHide() { stopNav() }

    override fun onBack(): Boolean {
        if (navRoute == null) return false
        stopNav()
        return true
    }

    private fun render(): Unit = act.run {
        map.lines = routes.sortedBy { it.id == selected }.map { TileMapView.Line(it.points, if (it.id == selected) C.PRIMARY else 0x8856676A.toInt(), if (it.id == selected) 7f else 4f) }
        cards.removeAllViews()
        routes.forEachIndexed { i, r ->
            val label = when (r.label) { "teraman" -> "Teraman"; "tercepat" -> "Tercepat"; else -> "Alternatif" }
            cards.addView(card(if (r.id == selected) C.BAND else C.TINT) {
                addView(hbox {
                    addView(text(label, T.SUB).lp(0, WRAP, 1f))
                    addView(text("${r.safetyScore}/100", T.SUB, C.PRIMARY_STRONG))
                })
                val eta = LocalTime.now().plusSeconds(r.durationSeconds.toLong()).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                addView(text("${(r.durationSeconds / 60.0).toInt()} menit · ${"%.1f".format(r.distanceMeters / 1000.0)} km · tiba ±$eta", T.SMALL, C.MUTED).lp(top = 2))
                addView(text(r.explanation, T.SMALL).lp(top = 8))
                if (r.id == selected) addView(button("Mulai", Btn.PRIMARY, Ic.ALT_ROUTE, height = 44) { startNav(r) }.lp(top = 12))
                contentDescription = "Rute $label"
                pressable { selected = r.id; render() }
            }.lp(dp(230), WRAP, end = 12).enter(i))
        }
    }
}