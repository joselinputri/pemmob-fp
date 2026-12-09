package id.its.lumi.state

import android.content.Context
import id.its.lumi.core.ApiException
import id.its.lumi.core.Async
import id.its.lumi.core.Env
import id.its.lumi.core.SecureStore
import id.its.lumi.core.userMessage
import id.its.lumi.data.Api
import id.its.lumi.data.Contact
import id.its.lumi.data.ContactsDb
import id.its.lumi.data.Mode
import id.its.lumi.data.Profile
import id.its.lumi.data.Session
import id.its.lumi.fakecall.FakeCallStore
import id.its.lumi.sensors.EvidenceRecorder
import id.its.lumi.sensors.Fix
import id.its.lumi.sensors.LocationService
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Status pusat app. Layar mendaftar lewat [listen] dan menggambar ulang saat [notifyChanged]. */
object AppState {
    lateinit var api: Api; private set
    lateinit var store: SecureStore; private set
    lateinit var location: LocationService; private set
    lateinit var recorder: EvidenceRecorder; private set
    lateinit var contactsDb: ContactsDb; private set

    private val listeners = linkedSetOf<() -> Unit>()
    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }
    fun notifyChanged() = listeners.toList().forEach { it() }

    var ready = false; private set
    var bootError: String? = null; private set
    var profile = Profile(); private set
    var contacts: List<Contact> = emptyList(); private set
    val onboarded get() = contacts.isNotEmpty()

    var session: Session? = null; private set
    var shareUrl: String? = null; private set
    var lastFix: Fix? = null

    /** Batas waktu menjawab "Kamu aman?". Null = tidak ada pertanyaan aktif. */
    var checkInDeadline: Long? = null; private set
    const val CHECK_IN_GRACE_MS = 60_000L
    private var etaWindowMs = 30 * 60_000L

    fun init(ctx: Context) {
        store = SecureStore(ctx)
        api = Api(store)
        location = LocationService(ctx)
        recorder = EvidenceRecorder(ctx, api) { notifyChanged() }
        contactsDb = ContactsDb(ctx)
        // Kontak dari SQLite dulu: tetap tersedia walau server tidak bisa dihubungi.
        contacts = runCatching { contactsDb.all() }.getOrDefault(emptyList())
    }

    fun bootstrap() {
        // Profil + perjalanan aktif sekaligus: kalau app sempat dimatikan di tengah perjalanan
        // atau SOS, layar dan hitung mundurnya dipulihkan dari server (BUG-24).
        Async.run({ api.profile() to runCatching { api.activeSession() }.getOrNull() }) { r ->
            r.onSuccess { (pc, active) ->
                val (p, c) = pc
                profile = p; contacts = syncLocal(c); bootError = null
                if (active != null && session == null) restoreSession(active.first, active.second)
            }.onFailure { bootError = if (it is ApiException) it.userMessage else "Lumi belum tersambung. Tombol 112 tetap bisa dipakai." }
            ready = true
            notifyChanged()
        }
    }

    private fun restoreSession(s: Session, url: String) {
        session = s; shareUrl = url; checkInDeadline = null
        s.expectedArrivalAt?.let { etaWindowMs = maxOf(15 * 60_000L, it - System.currentTimeMillis()) }
        startTimers(locateNow = true)
        if (s.isSos && profile.consentAudio && !recorder.isRecording) recorder.start(s.id)
    }

    fun saveProfile(p: Profile, newContacts: List<Contact>? = null, done: (String?) -> Unit) {
        Async.run({ api.saveProfile(p, newContacts) }) { r ->
            r.onSuccess { (np, nc) -> profile = np; if (newContacts != null) contacts = syncLocal(nc); notifyChanged() }
            done(r.exceptionOrNull()?.userMessage())
        }
    }

    /** Cerminkan daftar kontak dari server ke SQLite, lalu baca ulang (dengan id lokal). */
    private fun syncLocal(fromServer: List<Contact>): List<Contact> = runCatching {
        contactsDb.replaceAll(fromServer)
        contactsDb.all()
    }.getOrDefault(fromServer)

    // ---------------- Kontak darurat: CRUD SQLite + sinkron ke server ----------------
    const val MAX_CONTACTS = 3

    /**
     * Server dulu (supaya notifikasi SOS ke kontak tetap benar), baru operasi SQLite yang sesuai.
     * Kalau server gagal, tidak ada yang berubah di HP.
     */
    private fun changeContacts(newList: List<Contact>, local: () -> Unit, done: (String?) -> Unit) {
        Async.run({ api.saveProfile(profile, newList) }) { r ->
            r.onSuccess { (np, _) ->
                profile = np
                runCatching { local() }
                contacts = runCatching { contactsDb.all() }.getOrDefault(newList)
                notifyChanged()
            }
            done(r.exceptionOrNull()?.userMessage())
        }
    }

    fun addContact(c: Contact, done: (String?) -> Unit) {
        if (contacts.size >= MAX_CONTACTS) return done("Maksimal $MAX_CONTACTS kontak darurat.")
        changeContacts(contacts + c, { contactsDb.insert(c) }, done)
    }

    fun updateContact(c: Contact, done: (String?) -> Unit) =
        changeContacts(contacts.map { if (it.id == c.id) c else it }, { contactsDb.update(c) }, done)

    fun deleteContact(c: Contact, done: (String?) -> Unit) {
        if (contacts.size <= 1) return done("Minimal 1 kontak darurat. Tambah kontak lain dulu sebelum menghapus yang ini.")
        changeContacts(contacts.filter { it.id != c.id }, { contactsDb.delete(c.id) }, done)
    }

    // ---------------- Pulang Aman / Tahan-Freeze ----------------
    fun startTrip(mode: Mode, destination: String?, etaMinutes: Int, intervalMinutes: Int, pin: String?, done: (String?) -> Unit) {
        location.current { fix ->
            val f = fix ?: lastFix ?: return@current done("Izin lokasi dibutuhkan supaya kontakmu bisa memantau perjalanan.")
            lastFix = f
            Async.run({ api.startSession(mode, f.lat, f.lng, f.address, destination, etaMinutes, intervalMinutes, pin) }) { r ->
                r.onSuccess { (s, url) ->
                    session = s; shareUrl = url; etaWindowMs = etaMinutes * 60_000L
                    startTimers(); notifyChanged()
                }
                done(r.exceptionOrNull()?.userMessage())
            }
        }
    }

    /** Tahan-Freeze: tiap interval check-in. Pulang Aman: saat batas waktu tiba. */
    val nextPromptAt: Long?
        get() {
            val s = session ?: return null
            if (s.isSos) return null
            return if (s.mode == Mode.TAHAN_FREEZE) s.nextCheckInAt else s.expectedArrivalAt
        }

    /** Panjang jendela hitung mundur yang sedang berjalan (untuk cincin progres). */
    val promptWindowMs: Long
        get() = session?.let { if (it.mode == Mode.TAHAN_FREEZE) it.intervalMinutes * 60_000L else etaWindowMs } ?: 0L

    private val heartbeat = object : Runnable {
        override fun run() {
            val s = session ?: return
            location.current(withAddress = false) { f ->
                if (f != null) {
                    val first = lastFix == null
                    lastFix = f
                    Async.bg { api.sendLocation(s.id, f.lat, f.lng, f.accuracy) }
                    if (first) notifyChanged() // layar SOS menampilkan alamat begitu lokasi pertama didapat
                }
            }
            Async.main.postDelayed(this, 30_000)
        }
    }

    // shortcut: dead-man switch berjalan di HP. Kalau app dimatikan paksa, tidak ada
    // yang memicu SOS. Backend perlu cron yang mengecek next_check_in_at.
    private val watchdog = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val due = nextPromptAt
            val deadline = checkInDeadline
            if (deadline == null && due != null && now > due) {
                checkInDeadline = now + CHECK_IN_GRACE_MS
                notifyChanged()
            } else if (deadline != null && now > deadline) {
                checkInDeadline = null
                sos("dead_man_switch") {}
            }
            if (session != null) Async.main.postDelayed(this, 2_000)
        }
    }

    /** [locateNow]: ambil lokasi segera (dipakai saat sesi dipulihkan, supaya alamat SOS tidak kosong). */
    private fun startTimers(locateNow: Boolean = false) {
        stopTimers()
        if (locateNow) Async.main.post(heartbeat) else Async.main.postDelayed(heartbeat, 30_000)
        Async.main.post(watchdog)
    }

    private fun stopTimers() {
        Async.main.removeCallbacks(heartbeat)
        Async.main.removeCallbacks(watchdog)
    }

    fun answerSafe() {
        val s = session
        checkInDeadline = null
        if (s == null) return notifyChanged()
        val now = System.currentTimeMillis()
        session = if (s.mode == Mode.PULANG_AMAN) {
            etaWindowMs = 15 * 60_000L // belum sampai tapi aman: perpanjang 15 menit
            s.copy(expectedArrivalAt = now + etaWindowMs)
        } else {
            s.copy(nextCheckInAt = now + s.intervalMinutes * 60_000L)
        }
        notifyChanged()
        Async.bg { api.checkIn(s.id) }
    }

    /**
     * Selesai / batalkan. Tahan-Freeze butuh PIN; backend yang memverifikasi dan mengunci
     * sementara setelah 5x salah (10, 30, lalu 60 menit). Selama terkunci SOS tetap aktif.
     */
    fun finish(pin: String?, falseAlarm: Boolean, done: (String?) -> Unit) {
        val s = session ?: return done(null)
        Async.run({ api.complete(s.id, pin, falseAlarm) }) { r ->
            val e = r.exceptionOrNull()
            if (e != null) return@run done(e.userMessage())
            if (recorder.isRecording) recorder.stop()
            stopTimers()
            session = null; shareUrl = null; checkInDeadline = null
            notifyChanged()
            if (!falseAlarm && s.mode != Mode.SOS) habit("pulang_aman_selesai")
            done(null)
        }
    }

    // ---------------- SOS ----------------
    /** Kirim SOS. [done] menerima pesan error, atau null kalau terkirim. */
    fun sos(source: String, done: (String?) -> Unit) {
        location.current { fix ->
            val f = fix ?: lastFix
            if (f == null) {
                notifyChanged()
                return@current done("Lokasi belum didapat. Telepon 112 dan sebutkan alamatmu.")
            }
            lastFix = f
            val current = session
            Async.run({
                if (current != null) current.copy(status = "sos_triggered") to api.triggerSos(current.id, source)
                else api.startSession(Mode.SOS, f.lat, f.lng, f.address, trigger = source)
            }) { r ->
                r.onSuccess { (s, url) ->
                    session = s; shareUrl = url; checkInDeadline = null
                    if (current == null) startTimers()
                    if (profile.consentAudio) recorder.start(s.id)
                    notifyChanged()
                    done(null)
                }.onFailure {
                    notifyChanged()
                    done(it.userMessage() + " Kirim lokasi lewat SMS atau telepon 112.")
                }
            }
        }
    }

    fun locationFallbackLink(): String = lastFix?.let { "https://maps.google.com/?q=${it.lat},${it.lng}" } ?: ""

    // ---------------- Kebiasaan aman & karakter ----------------
    fun habit(action: String) {
        Async.run({ api.habit(action) }) { r ->
            r.onSuccess {
                profile = profile.copy(points = it.points, streak = it.streak, streakLastDate = LocalDate.now().toString(),
                    character = profile.character.copy(stage = it.stage))
                notifyChanged()
            } // poin bukan hal kritis; abaikan kalau gagal
        }
    }

    fun updateCharacter(name: String, shape: String, color: String, accessories: List<String>, done: (String?) -> Unit) {
        val stage = profile.character.stage
        Async.run({ api.updateCharacter(name, shape, color, accessories) }) { r ->
            r.onSuccess { saved -> profile = profile.copy(character = saved.copy(stage = stage)); notifyChanged() }
            done(r.exceptionOrNull()?.userMessage())
        }
    }

    // ---------------- Diary (hanya di HP, terenkripsi) ----------------
    data class Entry(val at: Long, val mood: Int, val text: String)

    fun diary(): List<Entry> {
        val raw = store.get("diary_v1") ?: return emptyList()
        val a = JSONArray(raw)
        return (0 until a.length()).map { a.getJSONObject(it) }.map { Entry(it.getLong("at"), it.getInt("mood"), it.getString("text")) }
            .sortedByDescending { it.at }
    }

    fun addDiary(e: Entry) {
        val list = listOf(e) + diary()
        store.put("diary_v1", JSONArray(list.map { JSONObject().put("at", it.at).put("mood", it.mood).put("text", it.text) }).toString())
    }

    // ---------------- Hapus semua data (UU PDP) ----------------
    fun wipeEverything(ctx: Context, done: (String?) -> Unit) {
        Async.run({ api.deleteAccount() }) { r ->
            if (r.isFailure) return@run done(r.exceptionOrNull()?.userMessage())
            stopTimers()
            store.clear()
            runCatching { contactsDb.clear() }
            api.signOut()
            FakeCallStore(ctx).wipe()
            profile = Profile(); contacts = emptyList(); session = null; shareUrl = null
            notifyChanged()
            if (Env.hasSupabase) Async.bg { api.ensureSession() }
            done(null)
        }
    }
}
