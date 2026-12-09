package id.its.lumi.fakecall

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import id.its.lumi.MainActivity
import id.its.lumi.core.Async
import id.its.lumi.core.Fonts
import id.its.lumi.core.Ic
import id.its.lumi.core.MATCH
import id.its.lumi.core.T
import id.its.lumi.core.WRAP
import id.its.lumi.sensors.ProximityWatcher
import id.its.lumi.core.circle
import id.its.lumi.core.dp
import id.its.lumi.core.flp
import id.its.lumi.core.hbox
import id.its.lumi.core.icon
import id.its.lumi.core.lp
import id.its.lumi.core.motionOn
import id.its.lumi.core.text
import id.its.lumi.core.vbox
import id.its.lumi.state.AppState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Penelepon palsu: nama + rekaman suara teman (opsional). */
data class Caller(val id: String, val name: String, val voiceFile: String?)

/**
 * Daftar penelepon disimpan terenkripsi; rekaman suara di penyimpanan privat app
 * (tidak bisa dibaca app lain). Maksimal 3 penelepon, 30 detik per rekaman.
 */
class FakeCallStore(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "fakecall").apply { mkdirs() }

    fun callers(): List<Caller> {
        val raw = AppState.store.get(KEY) ?: return listOf(Caller("default", "Ibu", null))
        val a = JSONArray(raw)
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            Caller(it.getString("id"), it.getString("name"), it.optString("file").ifEmpty { null }?.takeIf { f -> File(f).exists() })
        }
    }

    fun save(list: List<Caller>) = AppState.store.put(
        KEY, JSONArray(list.map { JSONObject().put("id", it.id).put("name", it.name).put("file", it.voiceFile ?: "") }).toString(),
    )

    fun newVoiceFile(): File = File(dir, "voice_${UUID.randomUUID()}.m4a")

    fun remove(c: Caller) {
        c.voiceFile?.let { File(it).delete() }
        save(callers().filter { it.id != c.id })
    }

    fun wipe() {
        dir.listFiles()?.forEach { it.delete() }
        AppState.store.remove(KEY)
    }

    private companion object { const val KEY = "fakecall_callers_v1" }
}

/** Rekam suara teman untuk panggilan palsu. Minta izin temanmu dulu. */
class VoiceClipRecorder(private val ctx: Context) {
    private var rec: MediaRecorder? = null
    var file: File? = null; private set
    val recording get() = rec != null

    fun start(target: File): Boolean {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
        file = target
        @Suppress("DEPRECATION")
        rec = (if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()).apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioEncodingBitRate(96_000)
            setAudioChannels(1)
            setMaxDuration(30_000)
            setOutputFile(target.absolutePath)
            prepare()
            start()
        }
        return true
    }

    fun stop(): File? {
        runCatching { rec?.stop() }
        rec?.release()
        rec = null
        return file?.takeIf { it.exists() && it.length() > 0 }
    }
}

/**
 * Menjadwalkan panggilan masuk palsu. Untuk jeda pendek (maks 1 menit) app masih hidup,
 * jadi cukup Handler. Saat app di latar belakang, notifikasi layar penuh membuka layar panggilan.
 * shortcut: jeda > 1 menit atau HP restart tidak didukung; pakai AlarmManager kalau perlu.
 */
object FakeCallScheduler {
    private const val CHANNEL = "fake_call"
    private var pending: Runnable? = null
    var scheduledAt: Long? = null; private set

    fun schedule(ctx: Context, caller: Caller, delayMs: Long) {
        cancel()
        val app = ctx.applicationContext
        val r = Runnable {
            scheduledAt = null
            ring(app, caller)
        }
        pending = r
        scheduledAt = System.currentTimeMillis() + delayMs
        Async.main.postDelayed(r, delayMs)
    }

    fun cancel() {
        pending?.let { Async.main.removeCallbacks(it) }
        pending = null
        scheduledAt = null
    }

    private fun ring(ctx: Context, caller: Caller) {
        val intent = IncomingCallActivity.intent(ctx, caller)
        if (MainActivity.isResumed) {
            ctx.startActivity(intent)
            return
        }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Panggilan", NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(ctx, 7, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = android.app.Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(caller.name)
            .setContentText("Panggilan masuk")
            .setCategory(android.app.Notification.CATEGORY_CALL)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_ID, n)
    }

    const val NOTIF_ID = 4107
}

/**
 * Layar panggilan masuk palsu: desain generik (bukan tiruan merek HP tertentu).
 * Terima = memutar rekaman suara teman lewat speaker telinga, seperti telepon sungguhan.
 * Tahan tombol tutup 2 detik = buka hitung mundur SOS diam-diam.
 */
class IncomingCallActivity : Activity() {
    private var ringtone: Ringtone? = null
    private var player: MediaPlayer? = null
    private var connectedAt = 0L
    private lateinit var root: FrameLayout
    private lateinit var caller: Caller
    private var speaker = false
    private var muted = false
    private var proximity: ProximityWatcher? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true) // tampil di atas layar kunci tanpa meminta buka kunci
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        Fonts.load(this)
        getSystemService(NotificationManager::class.java).cancel(FakeCallScheduler.NOTIF_ID)
        caller = Caller(intent.getStringExtra("id") ?: "", intent.getStringExtra("name") ?: "Ibu", intent.getStringExtra("file"))
        root = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF1E3347.toInt(), 0xFF121C27.toInt()))
        }
        setContentView(root)
        showIncoming()
        startRinging()
    }

    private fun avatar(sizeDp: Int): View = FrameLayout(this).apply {
        addView(PulseRings(context).flp(MATCH, MATCH))
        addView(text(caller.name.take(1).uppercase(), T.DISPLAY, Color.WHITE) {
            gravity = Gravity.CENTER
            background = circle(0xFF3D6A91.toInt())
        }.flp(dp(sizeDp), dp(sizeDp), Gravity.CENTER))
    }

    private fun showIncoming() {
        root.removeAllViews()
        root.addView(vbox {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(96), dp(24), dp(64))
            addView(text("Panggilan masuk", T.SUB, 0xFFB8C9D9.toInt()).lp(WRAP, WRAP))
            addView(text(caller.name, T.DISPLAY, Color.WHITE).lp(WRAP, WRAP, top = 8))
            addView(text("Seluler", T.BODY, 0xFFB8C9D9.toInt()).lp(WRAP, WRAP, top = 4))
            addView(avatar(112).lp(dp(260), dp(260), top = 40))
            addView(View(context).lp(MATCH, 0, 1f))
            addView(hbox(Gravity.CENTER) {
                addView(roundAction(Ic.CALL_END, 0xFFD93A2E.toInt(), "Tolak") { finish() })
                addView(View(context).lp(dp(96), 1))
                addView(roundAction(Ic.CALL, 0xFF2E9E62.toInt(), "Terima") { answer() })
            })
        }.flp(MATCH, MATCH))
    }

    private fun roundAction(code: String, color: Int, label: String, onClick: () -> Unit): View = vbox {
        gravity = Gravity.CENTER_HORIZONTAL
        addView(icon(code, 34f, Color.WHITE).apply {
            background = circle(color)
            contentDescription = label
            setOnClickListener { onClick() }
        }.lp(dp(76), dp(76)))
        addView(text(label, T.SMALL, Color.WHITE).lp(WRAP, WRAP, top = 8))
    }

    private fun answer() {
        stopRinging()
        connectedAt = SystemClock.elapsedRealtime()
        val am = getSystemService(AudioManager::class.java)
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        @Suppress("DEPRECATION")
        am.isSpeakerphoneOn = false
        caller.voiceFile?.let { path ->
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                setDataSource(path)
                setOnPreparedListener { it.start() }
                prepareAsync()
            }
        }
        showConnected()
    }

    private fun showConnected() {
        root.removeAllViews()
        val timer = text("00:00", T.SUB, 0xFFB8C9D9.toInt())
        val tick = object : Runnable {
            override fun run() {
                val s = (SystemClock.elapsedRealtime() - connectedAt) / 1000
                timer.text = "%02d:%02d".format(s / 60, s % 60)
                if (!isFinishing) Async.main.postDelayed(this, 1000)
            }
        }
        Async.main.post(tick)
        root.addView(vbox {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(96), dp(24), dp(64))
            addView(text(caller.name, T.DISPLAY, Color.WHITE).lp(WRAP, WRAP))
            addView(timer.lp(WRAP, WRAP, top = 8))
            addView(text(caller.name.take(1).uppercase(), T.DISPLAY, Color.WHITE) {
                gravity = Gravity.CENTER
                background = circle(0xFF3D6A91.toInt())
            }.lp(dp(112), dp(112), top = 48))
            if (caller.voiceFile == null) {
                addView(text("Belum ada rekaman suara. Pura-pura mengobrol saja, misalnya \"Iya, aku udah di jalan.\"", T.SMALL, 0xFFB8C9D9.toInt()) {
                    gravity = Gravity.CENTER
                }.lp(top = 24))
            }
            addView(View(context).lp(MATCH, 0, 1f))
            addView(hbox(Gravity.CENTER) {
                addView(toggle(Ic.VOLUME_UP, "Speaker") { on ->
                    speaker = on
                    @Suppress("DEPRECATION")
                    getSystemService(AudioManager::class.java).isSpeakerphoneOn = on
                })
                addView(View(context).lp(dp(28), 1))
                addView(toggle(Ic.MIC_OFF, "Bisukan") { on -> muted = on; player?.setVolume(if (on) 0f else 1f, if (on) 0f else 1f) })
                addView(View(context).lp(dp(28), 1))
                addView(toggle(Ic.DIALPAD, "Keypad") { })
            })
            addView(endButton().lp(dp(76), dp(76), top = 40))
            addView(text("Tahan tombol merah 2 detik untuk SOS", T.SMALL, 0xFF8FA3B6.toInt()).lp(WRAP, WRAP, top = 10))
        }.flp(MATCH, MATCH))
        // Sensor proximity: layar jadi hitam dan tidak bisa disentuh saat HP di telinga, seperti telepon sungguhan.
        val blackout = View(this).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
            visibility = View.GONE
        }
        root.addView(blackout.flp(MATCH, MATCH))
        proximity?.stop()
        proximity = ProximityWatcher(this) { near -> blackout.visibility = if (near) View.VISIBLE else View.GONE }.also { it.start() }
    }

    private fun toggle(code: String, label: String, onToggle: (Boolean) -> Unit): View {
        var on = false
        return vbox {
            gravity = Gravity.CENTER_HORIZONTAL
            val ic = icon(code, 28f, Color.WHITE).apply { background = circle(0x33FFFFFF) }
            addView(ic.lp(dp(64), dp(64)))
            addView(text(label, T.SMALL, Color.WHITE).lp(WRAP, WRAP, top = 6))
            contentDescription = label
            setOnClickListener {
                on = !on
                ic.background = circle(if (on) Color.WHITE else 0x33FFFFFF)
                ic.setTextColor(if (on) 0xFF1E3347.toInt() else Color.WHITE)
                onToggle(on)
            }
        }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun endButton(): View = icon(Ic.CALL_END, 34f, Color.WHITE).apply {
        background = circle(0xFFD93A2E.toInt())
        contentDescription = "Tutup telepon. Tahan 2 detik untuk SOS"
        val sos = Runnable {
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            startActivity(Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_SOS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            finish()
        }
        setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> Async.main.postDelayed(sos, 2_000)
                MotionEvent.ACTION_UP -> { Async.main.removeCallbacks(sos); finish() }
                MotionEvent.ACTION_CANCEL -> Async.main.removeCallbacks(sos)
            }
            true
        }
    }

    private fun startRinging() {
        ringtone = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))?.apply {
            audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build()
            play()
        }
        val pattern = longArrayOf(0, 900, 700, 900, 700, 900, 700)
        vibrator().vibrate(VibrationEffect.createWaveform(pattern, 0))
        Async.main.postDelayed({ if (connectedAt == 0L) finish() }, 30_000) // tidak diangkat: berhenti sendiri
    }

    private fun stopRinging() {
        ringtone?.stop()
        vibrator().cancel()
    }

    private fun vibrator(): Vibrator =
        if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)

    override fun onDestroy() {
        proximity?.stop()
        stopRinging()
        player?.release()
        getSystemService(AudioManager::class.java).mode = AudioManager.MODE_NORMAL
        super.onDestroy()
    }

    companion object {
        fun intent(ctx: Context, c: Caller) = Intent(ctx, IncomingCallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("id", c.id).putExtra("name", c.name).putExtra("file", c.voiceFile)
    }
}

/** Lingkaran berdenyut keluar dari avatar, seperti panggilan yang sedang berdering. */
class PulseRings(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
    private val start = SystemClock.uptimeMillis()

    override fun onDraw(c: Canvas) {
        val t = (SystemClock.uptimeMillis() - start) % 2400 / 2400f
        val cx = width / 2f
        val cy = height / 2f
        val base = dp(56).toFloat()
        for (i in 0 until 3) {
            val p = ((t + i / 3f) % 1f)
            paint.alpha = ((1 - p) * 90).toInt()
            paint.strokeWidth = dp(2).toFloat()
            c.drawCircle(cx, cy, base + p * (width / 2f - base), paint)
        }
        if (motionOn()) postInvalidateOnAnimation()
    }
}
