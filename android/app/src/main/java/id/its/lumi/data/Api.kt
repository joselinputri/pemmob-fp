package id.its.lumi.data

import id.its.lumi.core.ApiException
import id.its.lumi.core.Env
import id.its.lumi.core.Http
import id.its.lumi.core.SecureStore
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Satu pintu ke backend Hono. Setiap method = satu route di backend/src/routes.
 * Semua method blocking: panggil lewat Async.run dari layar.
 */
class Api(private val store: SecureStore) {

    // ---------- Auth Supabase anonim (REST langsung, tanpa SDK) ----------
    private var accessToken: String? = store.get("sb_access")

    /** Masuk anonim kalau belum punya sesi. Perlu "Anonymous sign-ins" aktif di Supabase. */
    @Synchronized
    fun ensureSession() {
        if (!Env.hasSupabase || accessToken != null) return
        val res = Http.request(
            "POST", "${Env.supabaseUrl}/auth/v1/signup",
            mapOf("apikey" to Env.supabaseAnonKey, "Content-Type" to "application/json"), "{}".toByteArray(),
        )
        if (res.status >= 300) throw ApiException(res.status, "Gagal masuk ke Lumi. Pastikan anonymous sign-in aktif.")
        saveTokens(JSONObject(res.body))
    }

    @Synchronized
    private fun refresh(): Boolean {
        val rt = store.get("sb_refresh") ?: return false
        val res = Http.request(
            "POST", "${Env.supabaseUrl}/auth/v1/token?grant_type=refresh_token",
            mapOf("apikey" to Env.supabaseAnonKey, "Content-Type" to "application/json"),
            JSONObject().put("refresh_token", rt).toString().toByteArray(),
        )
        if (res.status >= 300) return false
        saveTokens(JSONObject(res.body))
        return true
    }

    private fun saveTokens(j: JSONObject) {
        accessToken = j.getString("access_token")
        store.put("sb_access", accessToken!!)
        store.put("sb_refresh", j.optString("refresh_token"))
    }

    fun signOut() {
        accessToken = null
        store.remove("sb_access")
        store.remove("sb_refresh")
    }

    // ---------- Inti HTTP ----------
    private fun send(method: String, path: String, body: JSONObject? = null, query: Map<String, String> = emptyMap(), retried: Boolean = false): JSONObject {
        ensureSession()
        val q = if (query.isEmpty()) "" else "?" + query.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        val headers = mutableMapOf("Content-Type" to "application/json", "Accept" to "application/json")
        if (Env.hasSupabase) accessToken?.let { headers["Authorization"] = "Bearer $it" }
        // Mode memori lokal saja. Backend produksi menolak header ini (503).
        else headers["x-demo-user-id"] = Env.DEMO_USER_ID
        val res = Http.request(method, "${Env.apiBaseUrl}$path$q", headers, body?.toString()?.toByteArray())
        if (res.status == 401 && Env.hasSupabase && !retried && refresh()) return send(method, path, body, query, true)
        val json = runCatching { JSONObject(res.body) }.getOrElse { JSONObject() }
        if (res.status >= 400) {
            val fallback = when (res.status) {
                429 -> "Terlalu banyak percobaan. SOS tetap aktif. Coba lagi beberapa menit lagi."
                403 -> "Ditolak. Periksa lagi isianmu."
                else -> "Permintaan gagal (${res.status})."
            }
            throw ApiException(res.status, json.optString("error").ifEmpty { fallback }, json.optString("reason").ifEmpty { null })
        }
        return json
    }

    // ---------- Profil & onboarding (routes/auth.ts) ----------
    fun profile(): Pair<Profile, List<Contact>> {
        val j = send("GET", "/api/profile")
        return Profile.from(j.optJSONObject("profile")) to j.optJSONArray("contacts").objects().map(Contact::from)
    }

    /** Backend meng-upsert: field yang tidak dikirim kembali ke default, jadi kirim semua nilai sekarang. */
    fun saveProfile(p: Profile, contacts: List<Contact>?): Pair<Profile, List<Contact>> {
        val b = JSONObject()
            .put("consent_audio_recording", p.consentAudio)
            .put("consent_ai_diary", p.consentAiDiary)
            .put("disguise_mode", p.disguiseMode)
        if (!p.displayName.isNullOrBlank()) b.put("display_name", p.displayName)
        if (!p.secretCodeWord.isNullOrBlank()) b.put("secret_code_word", p.secretCodeWord)
        if (contacts != null) b.put("contacts", org.json.JSONArray(contacts.map { it.toJson() }))
        val j = send("POST", "/api/onboarding", b)
        return Profile.from(j.optJSONObject("profile")) to j.optJSONArray("contacts").objects().map(Contact::from)
    }

    fun deleteAccount() { send("DELETE", "/api/account") }

    // ---------- Sesi (routes/sessions.ts) ----------
    fun startSession(
        mode: Mode, lat: Double, lng: Double, address: String?, destination: String? = null,
        etaMinutes: Int? = null, intervalMinutes: Int = 20, pin: String? = null, trigger: String = "manual",
    ): Pair<Session, String> {
        val b = JSONObject().put("mode", mode.api).put("lat", lat).put("lng", lng)
            .put("check_in_interval_minutes", intervalMinutes).put("trigger_source", trigger)
        address?.let { b.put("address", it) }
        if (!destination.isNullOrBlank()) b.put("destination_name", destination)
        etaMinutes?.let { b.put("expected_arrival_minutes", it) }
        pin?.let { b.put("cancel_pin", it) }
        val j = send("POST", "/api/sessions/start", b)
        return Session.from(j.getJSONObject("session")) to j.getString("share_url")
    }

    fun sendLocation(id: String, lat: Double, lng: Double, accuracy: Float?, address: String? = null) {
        val b = JSONObject().put("lat", lat).put("lng", lng)
        accuracy?.let { b.put("accuracy", it.toDouble()) }
        address?.take(250)?.let { b.put("address", it) } // halaman pantau ikut menampilkan alamat terbaru
        send("POST", "/api/sessions/$id/location", b)
    }

    fun checkIn(id: String): String? = send("POST", "/api/sessions/$id/checkin").optString("next_check_in_at").ifEmpty { null }

    fun triggerSos(id: String, source: String): String =
        send("POST", "/api/sessions/$id/trigger-sos", JSONObject().put("trigger_source", source)).getString("share_url")

    fun complete(id: String, pin: String?, falseAlarm: Boolean) {
        val b = JSONObject().put("is_false_alarm", falseAlarm)
        pin?.let { b.put("pin", it) }
        send("POST", "/api/sessions/$id/complete", b)
    }

    // ---------- Bukti (routes/evidence.ts) ----------
    /** URL upload bertanda tangan, atau null di mode memori (URL mock). */
    fun evidenceUploadUrl(sessionId: String, chunk: Int, durationSec: Int): String? {
        val j = send(
            "POST", "/api/evidence/upload-url",
            JSONObject().put("session_id", sessionId).put("media_type", "audio").put("chunk_index", chunk)
                .put("duration_sec", durationSec).put("file_ext", "m4a"),
        )
        return j.optString("signed_upload_url").takeIf { it.isNotEmpty() && !it.contains("mock-storage.local") }
    }

    fun uploadSigned(url: String, bytes: ByteArray, contentType: String) {
        val h = mutableMapOf("Content-Type" to contentType, "x-upsert" to "false")
        if (Env.hasSupabase) h["apikey"] = Env.supabaseAnonKey
        val res = Http.request("PUT", url, h, bytes, 30_000)
        if (res.status >= 300) throw ApiException(res.status, "Upload gagal.")
    }

    // ---------- Laporan (routes/reports.ts) ----------
    fun reportsNearby(lat: Double, lng: Double, category: String?, time: String): List<Report> {
        val q = mutableMapOf("lat" to "$lat", "lng" to "$lng", "radius" to "3000", "time" to time)
        category?.let { q["category"] = it }
        return send("GET", "/api/reports/nearby", query = q).optJSONArray("reports").objects().map(Report::from)
    }

    /** (path di bucket privat, url upload atau null di mode memori) */
    fun reportPhotoUploadUrl(): Pair<String, String?> {
        val j = send("POST", "/api/reports/photo-upload-url", JSONObject().put("file_ext", "jpg"))
        val url = j.optString("signed_upload_url").takeIf { it.isNotEmpty() && !it.contains("mock-storage.local") }
        return j.getString("storage_path") to url
    }

    data class Created(val report: Report, val score: Int, val status: String, val reason: String)

    fun createReport(category: String?, description: String, lat: Double, lng: Double, address: String?, photoPath: String?, hour: Int): Created {
        val b = JSONObject().put("description", description).put("lat", lat).put("lng", lng)
            .put("reporter_lat", lat).put("reporter_lng", lng).put("incident_hour", hour)
        category?.let { b.put("category", it) }
        address?.let { b.put("address_text", it) }
        photoPath?.let { b.put("photo_storage_path", it) }
        val j = send("POST", "/api/reports", b)
        val ai = j.getJSONObject("ai_validation")
        return Created(Report.from(j.getJSONObject("report")), ai.optInt("trustScore"), ai.optString("status"), ai.optString("reason"))
    }

    fun react(reportId: String, reaction: String) { send("POST", "/api/reports/$reportId/react", JSONObject().put("reaction", reaction)) }

    // ---------- Cek Rute ----------
    fun checkRoute(sLat: Double, sLng: Double, eLat: Double, eLng: Double): List<RouteOption> =
        send("POST", "/api/routes/check", JSONObject().put("start_lat", sLat).put("start_lng", sLng).put("end_lat", eLat).put("end_lng", eLng))
            .optJSONArray("routes").objects().map(RouteOption::from)

    // ---------- Kebiasaan aman & karakter ----------
    data class Habit(val streak: Int, val points: Int, val stage: Int)

    fun habit(action: String): Habit {
        val j = send("POST", "/api/gamification/habit", JSONObject().put("action", action))
        return Habit(j.optInt("streak_count"), j.optInt("points"), j.optInt("evolution_stage", 1))
    }

    /** Backend memvalidasi bentuk, warna, dan aksesori (satu per slot, sesuai streak). */
    fun updateCharacter(name: String, shape: String, color: String, accessories: List<String>): Character {
        val j = send(
            "PUT", "/api/gamification/character",
            JSONObject().put("name", name).put("shape", shape).put("color", color).put("accessories", org.json.JSONArray(accessories)),
        )
        return Character.from(j.optJSONObject("character_config"))
    }

    // ---------- Direktori & Ruang Aman ----------
    fun hotlines(): List<Hotline> = send("GET", "/api/directory/hotlines").optJSONArray("hotlines").objects().map(Hotline::from)

    fun nearbyPlaces(lat: Double, lng: Double): List<Place> =
        send("GET", "/api/directory/nearby", query = mapOf("lat" to "$lat", "lng" to "$lng", "radius" to "5000"))
            .optJSONArray("places").objects().map(Place::from)

    fun diarySupport(text: String): DiarySupport {
        val j = send("POST", "/api/wellness/diary-support", JSONObject().put("entry_text", text))
        val contacts = j.optJSONArray("recommendedContacts").objects().map { Hotline(it.optString("name"), "hotline", it.optString("number"), it.optString("note")) }
        return DiarySupport(j.optBoolean("isCrisis"), j.optString("supportiveReply"), contacts)
    }

    fun grounding(): List<String> {
        val a = send("GET", "/api/wellness/freeze-education").optJSONArray("grounding_54321") ?: return emptyList()
        return (0 until a.length()).map { a.getString(it) }
    }
}
