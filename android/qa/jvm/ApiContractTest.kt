package id.its.lumi.qa

import id.its.lumi.core.ApiException
import id.its.lumi.core.SecureStore
import id.its.lumi.core.formatCountdown
import id.its.lumi.data.Api
import id.its.lumi.data.Contact
import id.its.lumi.data.Mode
import id.its.lumi.data.Profile
import id.its.lumi.sensors.Launch
import java.net.URI

/**
 * Uji integrasi: memanggil Api.kt (kode app sungguhan) ke backend Hono yang berjalan lokal.
 * Jalankan lewat qa/run_jvm_tests.sh.
 */
private var pass = 0
private val fails = mutableListOf<String>()
private fun check(name: String, ok: Boolean, detail: Any? = "") { if (ok) pass++ else fails += "$name -> $detail"; println("${if (ok) "PASS" else "FAIL"}  $name") }
private inline fun <T> expectError(status: Int, block: () -> T): Boolean = try { block(); false } catch (e: ApiException) { e.status == status }

fun main() {
    // ---- logika murni ----
    check("intlPhone 08xx", Launch.intlPhone("0812-3456-7890") == "6281234567890")
    check("intlPhone +62", Launch.intlPhone("+62 812 3456 7890") == "6281234567890")
    val msg = Launch.sosMessage("Jl. Keputih", "https://x/?token=a", "kopi")
    check("pesan SOS: kata sandi, lokasi, link, 112", msg.startsWith("[kopi] ") && "Jl. Keputih" in msg && "https://x/?token=a" in msg && "112" in msg)
    check("countdown 07:05", formatCountdown(425_000) == "07:05")
    check("countdown tidak negatif", formatCountdown(-3_000) == "00:00")

    // ---- kontrak backend ----
    val api = Api(SecureStore())
    val (p0, c0) = api.saveProfile(Profile(displayName = "Syifa", secretCodeWord = "kopi susu", consentAudio = true, consentAiDiary = true), listOf(Contact("Ibu", "081234567890")))
    check("onboarding: profil + 1 kontak", p0.displayName == "Syifa" && c0.size == 1 && c0[0].name == "Ibu", p0)
    val (p1, c1) = api.profile()
    check("profil terbaca, karakter default", p1.consentAudio && c1.size == 1 && p1.character.name == "Lumi", p1)
    // Upsert: field yang dikirim ulang tetap; disguise dipertahankan saat kontak diubah
    api.saveProfile(p1.copy(disguiseMode = true), null)
    val (p2, _) = api.saveProfile(api.profile().first, listOf(Contact("Ibu", "081234567890"), Contact("Nadia", "0811111111")))
    check("ubah kontak tidak mereset mode penyamaran", p2.disguiseMode, p2)

    val (trip, share) = api.startSession(Mode.PULANG_AMAN, -7.2819, 112.7952, "Jl. Keputih", "Kos Keputih", 30, 20)
    check("Pulang Aman dimulai", trip.mode == Mode.PULANG_AMAN && trip.status == "active" && trip.expectedArrivalAt != null, trip)
    val q = URI(share).query
    check("link pantau berisi token + api", Regex("token=[0-9a-f]{32}&api=").containsMatchIn(q ?: ""), share)
    api.sendLocation(trip.id, -7.2825, 112.7949, 12f)
    check("check-in mengembalikan waktu berikutnya", api.checkIn(trip.id) != null)
    api.complete(trip.id, null, false)
    check("Sudah sampai", true)

    val (fz, _) = api.startSession(Mode.TAHAN_FREEZE, -7.2819, 112.7952, "Jl. Keputih", "Kos", 30, 5, "2468")
    check("Tahan-Freeze interval 5", fz.mode == Mode.TAHAN_FREEZE && fz.intervalMinutes == 5 && fz.nextCheckInAt != null, fz)
    val sosUrl = api.triggerSos(fz.id, "dead_man_switch")
    check("dead-man switch -> SOS", sosUrl.contains("token="))
    check("URL upload bukti (null di mode memori)", api.evidenceUploadUrl(fz.id, 0, 10) == null)
    check("PIN salah ditolak 403", expectError(403) { api.complete(fz.id, "9999", true) })
    api.complete(fz.id, "2468", true)
    check("PIN benar membatalkan", true)

    val (sos, _) = api.startSession(Mode.SOS, -7.28, 112.79, "Jl. X", trigger = "shake")
    check("SOS langsung", sos.isSos, sos)

    val (photoPath, photoUrl) = api.reportPhotoUploadUrl()
    check("path foto milik pelapor", photoPath.isNotEmpty() && photoUrl == null, photoPath)
    val created = api.createReport("jalan_gelap", "Lampu jalan mati sepanjang gang, sepi setelah jam 9 malam.", -7.2819, 112.7952, "Gang Keputih", photoPath, 21)
    check("laporan + skor AI", created.score in 0..100 && created.status.isNotEmpty() && created.reason.isNotEmpty(), created)
    check("ditolak kalau sebut pelaku", expectError(400) { api.createReport(null, "Pelakunya adalah si Budi", -7.28, 112.79, null, null, 21) })
    val night = api.reportsNearby(-7.2819, 112.7952, null, "night")
    check("laporan muncul di peta malam", night.any { it.id == created.report.id }, night.size)
    check("filter kategori", api.reportsNearby(-7.2819, 112.7952, "banjir", "all").isEmpty())
    api.react(created.report.id, "saya_juga_lihat")
    val h = api.habit("konfirmasi_laporan")
    check("kebiasaan aman: poin + streak", h.points >= 15 && h.streak >= 1, h)

    val routes = api.checkRoute(-7.2819, 112.7952, -7.2905, 112.7798)
    check("Cek Rute mengembalikan rute + titik", routes.isNotEmpty() && routes[0].points.size >= 2 && routes[0].points[0][0] < 0, routes.firstOrNull())
    val saved = api.updateCharacter("Awan", "cloud_buddy", "#EEEBFB", listOf("bow_ribbon"))
    check("karakter Awan + pita tersimpan", saved.shape == "cloud_buddy" && saved.accessories == listOf("bow_ribbon"), saved)
    check("profil membaca aksesori", api.profile().first.character.let { it.name == "Awan" && it.accessories == listOf("bow_ribbon") })
    check("aksesori terkunci ditolak server", expectError(400) { api.updateCharacter("Awan", "cloud_buddy", "#EEEBFB", listOf("aura_firefly")) })
    check("dua aksesori kepala ditolak", expectError(400) { api.updateCharacter("Awan", "cloud_buddy", "#EEEBFB", listOf("bow_ribbon", "leaf_sprout")) })
    check("hotline lengkap", api.hotlines().let { l -> l.size >= 5 && l.all { it.phone.isNotEmpty() } })
    check("tempat terdekat (boleh kosong tanpa internet)", runCatching { api.nearbyPlaces(-7.2819, 112.7952) }.isSuccess)
    val d = api.diarySupport("Hari ini capek, tapi lega sudah cerita.")
    check("balasan diary", !d.isCrisis && d.reply.isNotEmpty())
    val crisis = api.diarySupport("aku tidak kuat lagi")
    check("deteksi krisis + kontak", crisis.isCrisis && crisis.contacts.isNotEmpty() && crisis.contacts[0].phone.isNotEmpty(), crisis)
    check("grounding 5 langkah", api.grounding().size == 5)
    api.deleteAccount()
    check("hapus akun", api.profile().second.isEmpty())

    println("\n$pass/${pass + fails.size} passed")
    fails.forEach { println("  FAIL $it") }
    if (fails.isNotEmpty()) kotlin.system.exitProcess(1)
}
