package id.its.lumi.core

import android.os.Handler
import android.os.Looper
import id.its.lumi.BuildConfig
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.Executors

/**
 * Nilai publik dari build (lihat app/build.gradle.kts dan README).
 * Jangan isi service role key / Gemini / ORS / Firebase admin di sini: semuanya ikut ke APK.
 */
object Env {
    val apiBaseUrl: String get() = BuildConfig.API_BASE_URL.trimEnd('/')
    val supabaseUrl: String get() = BuildConfig.SUPABASE_URL.trimEnd('/')
    val supabaseAnonKey: String get() = BuildConfig.SUPABASE_ANON_KEY
    val tileUrl: String get() = BuildConfig.TILE_URL
    val hasSupabase: Boolean get() = supabaseUrl.isNotEmpty() && supabaseAnonKey.isNotEmpty()
    const val DEMO_USER_ID = "demo-user-lumi"
}

/** Kerja di thread latar, hasil kembali di main thread. */
object Async {
    private val io = Executors.newFixedThreadPool(4)
    val main = Handler(Looper.getMainLooper())

    fun <T> run(work: () -> T, done: (Result<T>) -> Unit) {
        io.execute {
            val r = runCatching(work)
            main.post { done(r) }
        }
    }

    fun bg(work: () -> Unit) = io.execute { runCatching(work) }
    fun ui(delayMs: Long = 0, block: () -> Unit) = main.postDelayed(block, delayMs)
}

class ApiException(val status: Int, override val message: String, val reason: String? = null) : Exception(message) {
    /** Teks yang aman ditampilkan ke pengguna. */
    val userMessage: String get() = reason ?: if (status >= 500) "Server sedang bermasalah. Coba lagi sebentar." else message
}

fun Throwable.userMessage(): String = (this as? ApiException)?.userMessage ?: "Terjadi kesalahan. Coba lagi."

object Http {
    data class Res(val status: Int, val body: String)

    fun request(method: String, url: String, headers: Map<String, String> = emptyMap(), body: ByteArray? = null, timeoutMs: Int = 15_000): Res {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = false
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body != null) {
                doOutput = true
                setFixedLengthStreamingMode(body.size)
            }
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            // Status sudah diterima: kalau isi balasan gagal dibaca, tetap kembalikan statusnya
            // (mis. 429 "PIN terkunci") supaya app tidak salah bilang "Koneksi terputus".
            val text = try {
                val stream = if (code >= 400) conn.errorStream else conn.inputStream
                stream?.bufferedReader()?.use { it.readText() } ?: ""
            } catch (e: IOException) { "" }
            return Res(code, text)
        } catch (e: java.net.HttpRetryException) {
            // POST dengan body (mode streaming) + balasan 401 (token login kedaluwarsa, ~1 jam):
            // HttpURLConnection melempar ini, bukan mengembalikan 401. Teruskan sebagai 401 supaya
            // Api.send memperbarui token lalu mengulang permintaan, bukan "Koneksi terputus".
            return Res(e.responseCode(), "")
        } catch (e: UnknownHostException) {
            throw ApiException(0, "Tidak ada koneksi internet.")
        } catch (e: SocketTimeoutException) {
            throw ApiException(0, "Koneksi lambat atau terputus.")
        } catch (e: IOException) {
            throw ApiException(0, "Koneksi terputus.")
        } finally {
            conn.disconnect()
        }
    }
}
