package id.its.lumi.core

/** Pengganti SecureStore untuk uji JVM (Keystore Android tidak ada di JVM). */
class SecureStore {
    private val m = HashMap<String, String>()
    fun put(k: String, v: String) { m[k] = v }
    fun get(k: String): String? = m[k]
    fun remove(k: String) { m.remove(k) }
    fun clear() = m.clear()
}
