package id.its.lumi.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Penyimpanan kecil terenkripsi AES-GCM dengan kunci di Android Keystore
 * (tanpa library security-crypto). Dipakai untuk token, diary, dan daftar penelepon palsu.
 */
class SecureStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("lumi_secure", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun put(k: String, v: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = c.iv + c.doFinal(v.toByteArray())
        prefs.edit().putString(k, Base64.encodeToString(out, Base64.NO_WRAP)).apply()
    }

    fun get(k: String): String? {
        val raw = prefs.getString(k, null) ?: return null
        return try {
            val all = Base64.decode(raw, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12))
            String(c.doFinal(all, 12, all.size - 12))
        } catch (e: Exception) {
            null // kunci hilang (mis. restore ke HP lain): anggap kosong
        }
    }

    fun remove(k: String) = prefs.edit().remove(k).apply()
    fun clear() = prefs.edit().clear().apply()

    private companion object { const val ALIAS = "lumi_store_v1" }
}
