package id.its.lumi.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Looper
import id.its.lumi.core.Async
import id.its.lumi.core.Http
import id.its.lumi.data.Api
import id.its.lumi.data.Contact
import java.io.File
import java.util.Locale
import kotlin.math.sqrt

data class Fix(val lat: Double, val lng: Double, val accuracy: Float?, val address: String?) {
    /** Teks yang bisa dibacakan ke operator 112. */
    val readable: String get() = address ?: "%.5f, %.5f".format(Locale.US, lat, lng)
}

/** Lokasi lewat LocationManager bawaan (tanpa Google Play Services). */
class LocationService(private val ctx: Context) {
    private val lm = ctx.getSystemService(LocationManager::class.java)

    fun hasPermission() = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Posisi sekarang, maksimal 8 detik; saat darurat posisi terakhir lebih baik daripada menunggu. */
    @SuppressLint("MissingPermission")
    fun current(withAddress: Boolean = true, done: (Fix?) -> Unit) {
        if (!hasPermission()) return done(null)
        val provider = when {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> return done(lastKnown()?.let { Fix(it.latitude, it.longitude, it.accuracy, null) })
        }
        var finished = false
        fun finish(l: Location?) {
            if (finished) return
            finished = true
            val loc = l ?: lastKnown()
            if (loc == null) return done(null)
            if (!withAddress) return done(Fix(loc.latitude, loc.longitude, loc.accuracy, null))
            Async.run({ address(loc.latitude, loc.longitude) }) { r -> done(Fix(loc.latitude, loc.longitude, loc.accuracy, r.getOrNull())) }
        }
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                lm.removeUpdates(this)
                finish(location)
            }
            // Android 8-10: method ini masih abstrak; tanpa implementasi app crash saat GPS dimatikan.
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
            @Deprecated("API lama")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
        }
        lm.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
        Async.ui(8_000) {
            lm.removeUpdates(listener)
            finish(null)
        }
    }

    /**
     * Pembaruan posisi terus-menerus untuk mode navigasi (tiap ±2 detik / 3 m).
     * Fix jaringan diabaikan selama ada fix GPS dalam 10 detik terakhir supaya titik tidak loncat.
     * Mengembalikan fungsi untuk menghentikan pembaruan.
     */
    @SuppressLint("MissingPermission")
    fun watch(onFix: (Location) -> Unit): () -> Unit {
        if (!hasPermission()) return {}
        var lastGps = 0L
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val now = System.currentTimeMillis()
                if (location.provider == LocationManager.GPS_PROVIDER) lastGps = now
                else if (now - lastGps < 10_000) return
                onFix(location)
            }
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
            @Deprecated("API lama")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
        }
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
            .forEach { lm.requestLocationUpdates(it, 2_000L, 3f, listener, Looper.getMainLooper()) }
        lastKnown()?.let(onFix)
        return { lm.removeUpdates(listener) }
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(): Location? = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
        .maxByOrNull { it.time }

    @Suppress("DEPRECATION")
    private fun address(lat: Double, lng: Double): String? = runCatching {
        if (!Geocoder.isPresent()) return null
        val a = Geocoder(ctx, Locale("id", "ID")).getFromLocation(lat, lng, 1)?.firstOrNull() ?: return null
        listOfNotNull(a.thoroughfare, a.subLocality, a.locality).filter { it.isNotBlank() }.joinToString(", ").ifEmpty { null }
    }.getOrNull()

    /**
     * Beberapa kandidat alamat untuk satu kata kunci, supaya pengguna bisa memilih tujuan yang benar.
     * Utama: OpenStreetMap Nominatim (bisa beberapa hasil, dibatasi area Surabaya dan sekitarnya).
     * Cadangan: Geocoder bawaan Android (biasanya hanya satu hasil). Dipanggil di thread latar.
     */
    fun searchPlaces(query: String, max: Int = 6): List<GeoPlace> {
        val photon = suggest(query)
        if (photon.size > 1) return photon
        val osm = runCatching { searchNominatim(query, max) }.getOrDefault(emptyList())
        val merged = (photon + osm).distinctBy { "%.3f,%.3f".format(Locale.US, it.lat, it.lng) }
        return merged.ifEmpty { searchGeocoder(query, max) }
    }

    /**
     * Saran saat mengetik (Photon). Dipanggil di thread latar.
     * Cari dulu dalam ±50 km dari posisi pengguna, urut dari yang terdekat;
     * kalau hasilnya sedikit (mis. kota di luar negeri), tambahkan hasil dari seluruh dunia di bawahnya.
     */
    fun suggest(query: String): List<GeoPlace> {
        val here = runCatching { lastKnown() }.getOrNull()
        val lat = here?.latitude ?: -7.2756
        val lng = here?.longitude ?: 112.7426
        fun dist(p: GeoPlace): Float { val out = FloatArray(1); Location.distanceBetween(lat, lng, p.lat, p.lng, out); return out[0] }
        val near = runCatching { searchPhoton(query, 8, lat, lng, nearby = true) }.getOrDefault(emptyList()).sortedBy { dist(it) }
        if (near.size >= 4) return near.take(6)
        val far = runCatching { searchPhoton(query, 6, lat, lng, nearby = false) }.getOrDefault(emptyList())
        return (near + far).distinctBy { "%.3f,%.3f".format(Locale.US, it.lat, it.lng) }.take(6)
    }

    /** Photon (Komoot, data OSM): pencarian gaya autocomplete ke seluruh dunia; lat/lon hanya memprioritaskan yang dekat Surabaya.
     *  lang=en: nama luar negeri tampil dalam huruf latin (nama Indonesia tetap seperti aslinya). */
    private fun searchPhoton(query: String, max: Int, lat: Double, lng: Double, nearby: Boolean): List<GeoPlace> {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        val bias = String.format(Locale.US, "&lat=%.5f&lon=%.5f", lat, lng)
        // bbox: minLon,minLat,maxLon,maxLat (±0,45° ≈ 50 km)
        val box = if (nearby) String.format(Locale.US, "&bbox=%.4f,%.4f,%.4f,%.4f", lng - 0.45, lat - 0.45, lng + 0.45, lat + 0.45) else ""
        val url = "https://photon.komoot.io/api/?q=$q&limit=$max&lang=en$bias$box"
        val res = Http.request("GET", url, mapOf("User-Agent" to "Lumi/0.1 (Android; ITS student project)"), timeoutMs = 8_000)
        if (res.status != 200) return emptyList()
        val features = org.json.JSONObject(res.body).optJSONArray("features") ?: return emptyList()
        return (0 until features.length()).mapNotNull { i ->
            val f = features.optJSONObject(i) ?: return@mapNotNull null
            val c = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return@mapNotNull null
            val p = f.optJSONObject("properties") ?: org.json.JSONObject()
            val parts = listOf("name", "street", "district", "locality", "city")
                .map { p.optString(it).trim() }.filter { it.isNotEmpty() }.distinct()
            GeoPlace(parts.joinToString(", ").ifBlank { query }, c.optDouble(1), c.optDouble(0))
        }.filter { !it.lat.isNaN() && !it.lng.isNaN() }.distinctBy { it.label }
    }

    private fun searchNominatim(query: String, max: Int): List<GeoPlace> {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        // viewbox: Gresik–Surabaya–Sidoarjo; bounded=1 supaya hasil tidak lari ke kota lain.
        val url = "https://nominatim.openstreetmap.org/search?q=$q&format=jsonv2&limit=$max" +
            "&countrycodes=id&accept-language=id&viewbox=112.55,-7.10,112.85,-7.45&bounded=1"
        val res = Http.request("GET", url, mapOf("User-Agent" to "Lumi/0.1 (Android; ITS student project)"), timeoutMs = 8_000)
        if (res.status != 200) return emptyList()
        val arr = org.json.JSONArray(res.body)
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val lat = o.optString("lat").toDoubleOrNull() ?: return@mapNotNull null
            val lng = o.optString("lon").toDoubleOrNull() ?: return@mapNotNull null
            // display_name panjang ("Jalan X, Kel, Kec, Surabaya, Jawa Timur, 60xxx, Indonesia"): ambil 4 bagian awal.
            val label = o.optString("display_name").split(",").map { it.trim() }.filter { it.isNotEmpty() }.take(4).joinToString(", ")
            GeoPlace(label.ifBlank { query }, lat, lng)
        }.distinctBy { it.label }
    }

    @Suppress("DEPRECATION")
    private fun searchGeocoder(query: String, max: Int): List<GeoPlace> = runCatching {
        if (!Geocoder.isPresent()) return emptyList()
        val found = Geocoder(ctx, Locale("id", "ID")).getFromLocationName("$query, Surabaya", max) ?: emptyList()
        found.map { a ->
            val line = if (a.maxAddressLineIndex >= 0) a.getAddressLine(0) else null
            val label = line ?: listOfNotNull(a.featureName, a.thoroughfare, a.subLocality, a.locality)
                .filter { it.isNotBlank() }.distinct().joinToString(", ")
            GeoPlace(label.ifBlank { query }, a.latitude, a.longitude)
        }.distinctBy { "%.4f,%.4f".format(Locale.US, it.lat, it.lng) }
    }.getOrDefault(emptyList())

    @Suppress("DEPRECATION")
    fun geocode(query: String): DoubleArray? = runCatching {
        Geocoder(ctx, Locale("id", "ID")).getFromLocationName("$query, Surabaya", 1)?.firstOrNull()?.let { doubleArrayOf(it.latitude, it.longitude) }
    }.getOrNull()

    companion object {
        /** Surabaya, hanya untuk memusatkan peta saat izin lokasi ditolak. */
        val FALLBACK = Fix(-7.2575, 112.7521, null, null)
    }
}

/**
 * Goyang HP 3 kali dalam 1,2 detik memicu [onShake].
 * shortcut: hanya aktif saat app terbuka; deteksi latar belakang butuh foreground service.
 */
class ShakeDetector(ctx: Context, private val onShake: () -> Unit) : SensorEventListener {
    private val sm = ctx.getSystemService(SensorManager::class.java)
    private val peaks = ArrayDeque<Long>()
    private var lastFire = 0L

    fun start() {
        val s = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) ?: return
        sm.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() = sm.unregisterListener(this)

    override fun onSensorChanged(e: SensorEvent) {
        val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
        if (g < THRESHOLD) return
        val now = System.currentTimeMillis()
        peaks.addLast(now)
        while (peaks.isNotEmpty() && now - peaks.first() > WINDOW) peaks.removeFirst()
        if (peaks.size >= 3 && now - lastFire > COOLDOWN) {
            lastFire = now
            peaks.clear()
            onShake()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        const val THRESHOLD = 18f // m/s^2 tanpa gravitasi; jalan kaki biasa < 8
        const val WINDOW = 1200L
        const val COOLDOWN = 4000L
    }
}

/**
 * Sensor cahaya (lux). Dipakai di form laporan: kondisi gelap di lokasi pelapor
 * jadi bukti tambahan untuk laporan "Jalan gelap" dan ikut dinilai AI.
 */
class LightMeter(ctx: Context, private val onLux: (Float) -> Unit) : SensorEventListener {
    private val sm = ctx.getSystemService(SensorManager::class.java)
    val available: Boolean get() = sm.getDefaultSensor(Sensor.TYPE_LIGHT) != null
    var lux: Float? = null
        private set

    fun start() {
        val s = sm.getDefaultSensor(Sensor.TYPE_LIGHT) ?: return
        sm.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL)
    }

    fun stop() = sm.unregisterListener(this)

    override fun onSensorChanged(e: SensorEvent) {
        val v = e.values[0]
        lux = v
        onLux(v)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        /** Di bawah ini dianggap gelap (jalan tanpa lampu biasanya < 10 lux). */
        const val DARK_LUX = 10f
        fun label(lux: Float) = when {
            lux < DARK_LUX -> "gelap"
            lux < 50f -> "redup"
            else -> "terang"
        }
    }
}

/**
 * Sensor proximity: [onNear] true saat HP ditempel ke telinga.
 * Dipakai di telepon palsu supaya layar gelap seperti telepon sungguhan.
 */
class ProximityWatcher(ctx: Context, private val onNear: (Boolean) -> Unit) : SensorEventListener {
    private val sm = ctx.getSystemService(SensorManager::class.java)
    private var near: Boolean? = null

    fun start() {
        val s = sm.getDefaultSensor(Sensor.TYPE_PROXIMITY) ?: return
        sm.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL)
    }

    fun stop() = sm.unregisterListener(this)

    override fun onSensorChanged(e: SensorEvent) {
        // Banyak sensor hanya biner: 0 = dekat, maximumRange = jauh.
        val now = e.values[0] < minOf(e.sensor.maximumRange, 5f)
        if (now != near) {
            near = now
            onNear(now)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

/**
 * Rekam bukti suara per potongan 10 detik; tiap potongan langsung diunggah
 * supaya bukti tetap ada walau HP direbut. Android menampilkan indikator
 * mikrofon saat merekam; app ini tidak mencoba menyembunyikannya.
 */
class EvidenceRecorder(private val ctx: Context, private val api: Api, private val onChange: () -> Unit) {
    private var recorder: MediaRecorder? = null
    private var sessionId: String? = null
    private var chunk = 0
    private var file: File? = null
    var uploaded = 0; private set
    var pending = 0; private set
    val isRecording get() = sessionId != null

    fun hasPermission() = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun start(id: String): Boolean {
        if (isRecording) return true
        if (!hasPermission()) return false
        sessionId = id
        chunk = 0
        startChunk()
        onChange()
        return true
    }

    fun stop() {
        Async.main.removeCallbacks(rotate)
        val sid = sessionId ?: return
        sessionId = null
        finishChunk(sid, chunk)
        onChange()
    }

    private val rotate = Runnable {
        val sid = sessionId ?: return@Runnable
        val index = chunk++
        finishChunk(sid, index)
        startChunk()
    }

    private fun startChunk() {
        val f = File(ctx.cacheDir, "lumi_${sessionId}_$chunk.m4a")
        file = f
        recorder = newRecorder().apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioEncodingBitRate(64_000)
            setAudioChannels(1)
            setOutputFile(f.absolutePath)
            prepare()
            start()
        }
        Async.main.postDelayed(rotate, CHUNK_MS)
    }

    private fun finishChunk(sid: String, index: Int) {
        val f = file ?: return
        runCatching { recorder?.stop() }
        recorder?.release()
        recorder = null
        pending++
        onChange()
        Async.run({
            val url = api.evidenceUploadUrl(sid, index, (CHUNK_MS / 1000).toInt())
            if (url != null) api.uploadSigned(url, f.readBytes(), "audio/mp4")
            f.delete() // aman di server; jangan tinggalkan salinan di HP
        }) { r ->
            pending--
            if (r.isSuccess) uploaded++
            // shortcut: potongan yang gagal diunggah tetap di cache, belum ada antrean ulang.
            onChange()
        }
    }

    @Suppress("DEPRECATION")
    private fun newRecorder() = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()

    private companion object { const val CHUNK_MS = 10_000L }
}

object Launch {
    /** 08xx / +62xx -> 62xx (format wa.me). */
    fun intlPhone(raw: String): String {
        val d = raw.filter { it.isDigit() }
        return if (d.startsWith("0")) "62" + d.substring(1) else d
    }

    /** Membuka dialer dengan nomor terisi. 112 tidak bisa ditelepon langsung oleh app pihak ketiga. */
    fun dial(ctx: Context, number: String) {
        val first = Regex("[0-9()\\- ]{3,}").find(number)?.value ?: number
        ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + first.filter { it.isDigit() })))
    }

    fun sosMessage(location: String, shareUrl: String, codeWord: String?): String {
        val code = if (codeWord.isNullOrBlank()) "" else "[$codeWord] "
        return "${code}Aku butuh bantuan. Lokasiku: $location. Pantau langsung: $shareUrl . Kalau darurat, hubungi 112."
    }

    /** SMS ke semua kontak sekaligus; jalan walau data internet lemah. */
    fun sms(ctx: Context, contacts: List<Contact>, body: String) {
        val to = contacts.joinToString(",") { it.phone.replace(" ", "") }
        ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$to")).putExtra("sms_body", body))
    }

    /** Buka lokasi di aplikasi peta (Intent implisit geo:). Tanpa app peta: buka OpenStreetMap di browser. */
    fun mapsTo(ctx: Context, lat: Double, lng: Double, label: String) {
        val geo = Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lng?q=$lat,$lng(${Uri.encode(label)})"))
        try {
            ctx.startActivity(geo)
        } catch (_: android.content.ActivityNotFoundException) {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/?mlat=$lat&mlon=$lng#map=17/$lat/$lng")))
        }
    }

    fun whatsapp(ctx: Context, c: Contact, body: String) {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${intlPhone(c.phone)}?text=${Uri.encode(body)}")))
    }
}

/** Satu kandidat alamat hasil pencarian tujuan. */
data class GeoPlace(val label: String, val lat: Double, val lng: Double)
