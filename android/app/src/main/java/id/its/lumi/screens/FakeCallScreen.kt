package id.its.lumi.screens

import android.Manifest
import android.media.MediaPlayer
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import id.its.lumi.MainActivity
import id.its.lumi.Screen
import id.its.lumi.core.Async
import id.its.lumi.core.Btn
import id.its.lumi.core.C
import id.its.lumi.core.Ic
import id.its.lumi.core.T
import id.its.lumi.core.WRAP
import id.its.lumi.core.button
import id.its.lumi.core.card
import id.its.lumi.core.chip
import id.its.lumi.core.circle
import id.its.lumi.core.dp
import id.its.lumi.core.enter
import id.its.lumi.core.field
import id.its.lumi.core.hbox
import id.its.lumi.core.hscroll
import id.its.lumi.core.icon
import id.its.lumi.core.labeled
import id.its.lumi.core.lp
import id.its.lumi.core.pressable
import id.its.lumi.core.shape
import id.its.lumi.core.text
import id.its.lumi.core.toast
import id.its.lumi.core.vbox
import id.its.lumi.fakecall.Caller
import id.its.lumi.fakecall.FakeCallScheduler
import id.its.lumi.fakecall.FakeCallStore
import id.its.lumi.fakecall.VoiceClipRecorder
import id.its.lumi.sensors.Launch
import id.its.lumi.state.AppState
import java.util.UUID

/**
 * Telepon palsu (dokumen fitur #23): keluar dari situasi tidak nyaman sebelum jadi bahaya.
 * Rekam suara teman sekali (dengan izinnya), lalu jadwalkan panggilan masuk palsu.
 */
class FakeCallScreen(act: MainActivity) : Screen(act) {
    private val store = FakeCallStore(act)
    private val rec = VoiceClipRecorder(act)
    private var player: MediaPlayer? = null
    /** Id penelepon yang rekamannya sedang diputar (ikon jadi tombol stop). */
    private var playingId: String? = null
    private var selected: String? = null
    private var delaySec = 10
    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private val countdown = object : Runnable {
        override fun run() {
            val at = FakeCallScheduler.scheduledAt
            status.text = if (at == null) "" else "Telepon masuk dalam ${((at - System.currentTimeMillis()) / 1000).coerceAtLeast(0)} detik. Kunci HP kalau mau."
            if (at != null) Async.main.postDelayed(this, 500)
        }
    }

    override fun build(): View = page("Telepon palsu") {
        addView(act.text("Pura-pura ditelepon supaya punya alasan sopan untuk pergi. Rekam suara temanmu supaya terdengar sungguhan.", T.BODY, C.MUTED).lp(top = 4))
        addView(act.text("Siapa yang menelepon?", T.SUB).lp(top = 20, bottom = 8))
        list = act.vbox()
        addView(list)
        render()
        addView(act.text("Kapan?", T.SUB).lp(top = 20, bottom = 8))
        val delays = act.hbox()
        fun renderDelays() {
            delays.removeAllViews()
            listOf(0 to "Sekarang", 10 to "10 dtk", 30 to "30 dtk", 60 to "1 mnt").forEach { (s, label) ->
                delays.addView(act.chip(label, delaySec == s) { delaySec = s; renderDelays() }.lp(WRAP, WRAP, end = 8))
            }
        }
        renderDelays()
        addView(act.hscroll(delays))
        status = act.text("", T.SUB, C.LILAC_FG)
        addView(act.button("Jadwalkan panggilan", Btn.PRIMARY, Ic.PHONE_IN_TALK) { schedule() }.lp(top = 24))
        addView(status.lp(top = 10))
        addView(act.button("Batalkan jadwal", Btn.TEXT) { FakeCallScheduler.cancel(); status.text = "" }.lp(top = 2))
        addView(act.card(C.LILAC_BG) {
            addView(act.text("Saat telepon tersambung", T.SUB, C.LILAC_FG))
            addView(act.text("Rekaman diputar lewat speaker telinga. Tahan tombol merah 2 detik untuk membuka SOS tanpa terlihat mencurigakan.", T.SMALL).lp(top = 4))
        }.lp(top = 20))
        addView(act.text("Pesan alasan siap pakai", T.SUB).lp(top = 24, bottom = 8))
        listOf(
            "Aku dijemput sebentar lagi, sudah di depan.",
            "Maaf, ibuku minta aku pulang sekarang.",
            "Temanku nunggu di lobi, aku duluan ya.",
        ).forEachIndexed { i, msg ->
            addView(act.card(act.run { C.TINT }) {
                addView(act.hbox {
                    addView(act.text(msg, T.BODY).lp(0, WRAP, 1f, end = 8))
                    addView(act.icon(Ic.CHAT, 22f, C.PRIMARY_STRONG))
                })
                contentDescription = "Kirim pesan: $msg"
                pressable { if (AppState.contacts.isNotEmpty()) Launch.sms(act, AppState.contacts.take(1), msg) else act.toast("Belum ada kontak darurat.") }
            }.lp(bottom = 8).enter(i))
        }
        addView(act.text("Minta izin temanmu sebelum merekam suaranya. Rekaman hanya tersimpan di HP ini.", T.SMALL, C.MUTED).lp(top = 12))
    }

    private fun render(): Unit = act.run {
        list.removeAllViews()
        val callers = store.callers()
        if (selected == null || callers.none { it.id == selected }) selected = callers.firstOrNull()?.id
        callers.forEach { c ->
            val on = c.id == selected
            list.addView(card(if (on) C.LILAC_BG else C.TINT) {
                addView(hbox {
                    addView(text(c.name.take(1).uppercase(), T.TITLE, C.BG) { gravity = Gravity.CENTER; background = circle(C.LILAC_FG) }.lp(dp(48), dp(48), end = 12))
                    addView(vbox {
                        addView(text(c.name, T.SUB))
                        addView(text(if (c.voiceFile != null) "Ada rekaman suara" else "Belum ada rekaman", T.SMALL, C.MUTED))
                    }.lp(0, WRAP, 1f))
                    if (c.voiceFile != null) {
                        val playing = playingId == c.id
                        addView(icon(if (playing) Ic.STOP else Ic.PLAY_ARROW, 26f, C.PRIMARY_STRONG).apply {
                            contentDescription = if (playing) "Hentikan rekaman ${c.name}" else "Putar rekaman ${c.name}"
                            pressable { if (playing) stopPlayback() else play(c) }
                        }.lp(dp(48), dp(48)))
                    }
                    addView(icon(Ic.DELETE_FOREVER, 24f, C.MUTED).apply {
                        contentDescription = "Hapus ${c.name}"
                        pressable { if (playingId == c.id) stopPlayback(); store.remove(c); render() }
                    }.lp(dp(48), dp(48)))
                })
                contentDescription = "Pilih ${c.name}"
                pressable { selected = c.id; render() }
            }.lp(bottom = 8))
        }
        if (callers.size < 3) list.addView(button("Tambah penelepon + rekam suara", Btn.OUTLINE, Ic.KEYBOARD_VOICE) { addCaller() })
    }

    private fun addCaller() {
        val name = act.field("Nama di layar", hint = "Contoh: Kak Nadia", max = 24)
        var file: java.io.File? = null
        lateinit var recBtn: TextView
        val hint = act.text("Minta temanmu bicara seperti menelepon: \"Halo, kamu di mana? Aku udah di depan, cepet ya.\" Maksimal 30 detik.", T.SMALL, C.MUTED)
        sheet { d ->
            addView(act.text("Penelepon baru", T.TITLE))
            addView(act.labeled("Nama di layar", name).lp(top = 12))
            addView(hint.lp(top = 10))
            recBtn = act.text("Mulai rekam", T.SUB, C.BG) {
                gravity = Gravity.CENTER
                minHeight = act.dp(52)
                background = shape(C.LILAC_FG, act.dp(999).toFloat())
                pressable {
                    if (rec.recording) {
                        file = rec.stop()
                        recBtn.text = if (file != null) "Rekam ulang" else "Mulai rekam"
                        hint.text = if (file != null) "Rekaman tersimpan." else "Rekaman gagal, coba lagi."
                    } else act.withPermissions(Manifest.permission.RECORD_AUDIO) { ok ->
                        if (!ok) return@withPermissions act.toast("Izin mikrofon dibutuhkan.")
                        file?.delete()
                        if (rec.start(store.newVoiceFile())) { recBtn.text = "Selesai merekam"; hint.text = "Merekam… ketuk lagi untuk selesai." }
                    }
                }
            }
            addView(recBtn.lp(top = 12))
            addView(act.button("Simpan penelepon") {
                if (rec.recording) file = rec.stop()
                val n = name.text.toString().trim().ifEmpty { "Ibu" }
                val c = Caller(UUID.randomUUID().toString(), n, file?.absolutePath)
                store.save(store.callers().filter { it.id != "default" || it.voiceFile != null } + c)
                selected = c.id
                d.dismiss()
                render()
            }.lp(top = 10))
            d.setOnDismissListener { if (rec.recording) rec.stop() }
        }
    }

    private fun play(c: Caller) {
        player?.release()
        playingId = c.id
        player = MediaPlayer().apply {
            setDataSource(c.voiceFile)
            setOnPreparedListener { it.start() }
            setOnCompletionListener { stopPlayback() } // selesai diputar: ikon kembali jadi play
            setOnErrorListener { _, _, _ -> stopPlayback(); act.toast("Rekaman tidak bisa diputar."); true }
            prepareAsync()
        }
        render()
    }

    private fun stopPlayback() {
        player?.release(); player = null
        playingId = null
        render()
    }

    private fun schedule() {
        val c = store.callers().firstOrNull { it.id == selected } ?: return act.toast("Pilih penelepon dulu.")
        val go = {
            FakeCallScheduler.schedule(act, c, delaySec * 1000L)
            Async.main.post(countdown)
            if (delaySec > 0) act.toast("Siap. Telepon masuk dalam $delaySec detik.")
        }
        // Notifikasi dibutuhkan untuk layar panggilan saat app di latar belakang (Android 13+).
        if (Build.VERSION.SDK_INT >= 33 && delaySec > 0) act.withPermissions(Manifest.permission.POST_NOTIFICATIONS) { go() } else go()
    }

    override fun onHide() {
        player?.release(); player = null; playingId = null
        if (rec.recording) rec.stop()
        Async.main.removeCallbacks(countdown)
    }
}
