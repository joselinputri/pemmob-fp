package id.its.lumi.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

// Bentuk JSON mengikuti backend Hono (backend/src/routes/*.ts). Nama field sama.

private fun JSONObject.str(k: String): String? = if (isNull(k) || !has(k)) null else optString(k)
private fun JSONObject.time(k: String): Long? = str(k)?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

/** [id] = id baris di SQLite lokal (0 kalau belum disimpan di HP); tidak dikirim ke server. */
data class Contact(val name: String, val phone: String, val isGuardian: Boolean = true, val allowLiveAudio: Boolean = false, val id: Long = 0) {
    fun toJson() = JSONObject().put("name", name).put("phone", phone).put("is_guardian", isGuardian).put("allow_live_audio", allowLiveAudio)
    companion object {
        fun from(j: JSONObject) = Contact(j.optString("name"), j.optString("phone"), j.optBoolean("is_guardian"), j.optBoolean("allow_live_audio"))
    }
}

data class Character(
    val name: String = "Lumi",
    val shape: String = "round_lantern",
    val color: String = "#FFE08A",
    val stage: Int = 1,
    val accessories: List<String> = emptyList(),
) {
    companion object {
        fun from(j: JSONObject?) = if (j == null) Character() else Character(
            j.optString("name", "Lumi"), j.optString("shape", "round_lantern"), j.optString("color", "#FFE08A"), j.optInt("evolution_stage", 1),
            j.optJSONArray("accessories")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
        )
    }
}

data class Profile(
    val displayName: String? = null,
    val secretCodeWord: String? = null,
    val consentAudio: Boolean = false,
    val consentAiDiary: Boolean = false,
    val disguiseMode: Boolean = false,
    val points: Int = 0,
    val streak: Int = 0,
    val streakLastDate: String? = null, // yyyy-MM-dd
    val character: Character = Character(),
) {
    companion object {
        fun from(j: JSONObject?) = if (j == null) Profile() else Profile(
            j.str("display_name"), j.str("secret_code_word"),
            j.optBoolean("consent_audio_recording"), j.optBoolean("consent_ai_diary"), j.optBoolean("disguise_mode"),
            j.optInt("points"), j.optInt("streak_count"), j.str("streak_last_date"),
            Character.from(j.optJSONObject("character_config")),
        )
    }
}

enum class Mode(val api: String) {
    PULANG_AMAN("pulang_aman"), TAHAN_FREEZE("tahan_freeze"), SOS("sos");
    companion object { fun parse(v: String?) = entries.firstOrNull { it.api == v } ?: PULANG_AMAN }
}

data class Session(
    val id: String,
    val mode: Mode,
    val status: String, // active | sos_triggered | completed | false_alarm
    val destinationName: String?,
    val expectedArrivalAt: Long?,
    val nextCheckInAt: Long?,
    val intervalMinutes: Int,
) {
    val isSos get() = status == "sos_triggered"
    companion object {
        fun from(j: JSONObject) = Session(
            j.getString("id"), Mode.parse(j.str("mode")), j.optString("status", "active"), j.str("destination_name"),
            j.time("expected_arrival_at"), j.time("next_check_in_at"), j.optInt("check_in_interval_minutes", 20),
        )
    }
}

data class Report(
    val id: String, val category: String, val description: String, val lat: Double, val lng: Double,
    val address: String?, val trustScore: Int, val status: String, val urgency: String, val reason: String?,
    val sourceType: String, val createdAt: Long?,
) {
    val verified get() = status == "terverifikasi"
    val fromNews get() = sourceType == "news_extracted"
    companion object {
        fun from(j: JSONObject) = Report(
            j.getString("id"), j.optString("category", "lainnya"), j.optString("description"), j.optDouble("lat"), j.optDouble("lng"),
            j.str("address_text"), j.optInt("ai_trust_score"), j.optString("ai_status", "perlu_dicek"), j.optString("ai_urgency", "sedang"),
            j.str("ai_reason"), j.optString("source_type", "user_report"), j.time("created_at"),
        )
    }
}

data class RouteOption(
    val id: String, val label: String, val distanceMeters: Int, val durationSeconds: Int,
    val points: List<DoubleArray>, // [lat, lng]
    val hazardCount: Int, val safetyScore: Int, val explanation: String,
) {
    companion object {
        fun from(j: JSONObject): RouteOption {
            val coords = j.optJSONArray("coordinates")
            val pts = (0 until (coords?.length() ?: 0)).map { i -> coords!!.getJSONArray(i).let { doubleArrayOf(it.getDouble(1), it.getDouble(0)) } }
            return RouteOption(
                j.getString("id"), j.optString("label", "alternatif"), j.optInt("distanceMeters"), j.optInt("durationSeconds"),
                pts, j.optInt("hazardCount"), j.optInt("safetyScore"), j.optString("explanation"),
            )
        }
    }
}

data class Hotline(val name: String, val category: String, val phone: String, val description: String) {
    companion object {
        fun from(j: JSONObject) = Hotline(j.optString("name"), j.optString("category", "hotline"), j.optString("phone"), j.optString("description"))
    }
}

data class Place(val name: String, val category: String, val lat: Double, val lng: Double, val phone: String?, val address: String?) {
    companion object {
        fun from(j: JSONObject) = Place(j.optString("name"), j.optString("category", "rs_igd"), j.optDouble("lat"), j.optDouble("lng"), j.str("phone"), j.str("address"))
    }
}

data class DiarySupport(val isCrisis: Boolean, val reply: String, val contacts: List<Hotline>)

val categoryLabel = linkedMapOf(
    "begal" to "Begal", "pelecehan" to "Pelecehan", "jalan_gelap" to "Jalan gelap",
    "kecelakaan" to "Kecelakaan", "banjir" to "Banjir", "lainnya" to "Lainnya",
)
