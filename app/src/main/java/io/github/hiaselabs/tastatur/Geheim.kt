package io.github.hiaselabs.tastatur

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Zugangsschlüssel (Groq, GIPHY) verschlüsselt ablegen. Der Schlüssel dafür liegt im Android Keystore
 * und verlässt das Handy nie. Bisher im Klartext gespeicherte Werte werden beim ersten Lesen übernommen.
 */
object Geheim {
    interface Box {
        fun encrypt(plain: String): String?
        fun decrypt(sealed: String): String?
    }

    @Volatile internal var box: Box = KeystoreBox
    private val cache = ConcurrentHashMap<String, String>()   // Entschlüsseln dauert, die Tastatur fragt oft

    fun get(sp: SharedPreferences, name: String): String {
        val sealed = sp.getString(name + SUFFIX, null)
        if (sealed != null) {
            cache[sealed]?.let { return it }
            // Lässt es sich nicht öffnen (z. B. nach einem Handywechsel), gilt der Schlüssel als nicht eingetragen
            val plain = box.decrypt(sealed) ?: return ""
            cache[sealed] = plain
            return plain
        }
        val old = sp.getString(name, "") ?: ""
        if (old.isNotBlank()) put(sp, name, old)
        return old
    }

    fun put(sp: SharedPreferences, name: String, value: String) {
        val v = value.trim()
        val e = sp.edit()
        if (v.isEmpty()) {
            cache.clear()
            e.remove(name).remove(name + SUFFIX).apply()
            return
        }
        // Erst prüfen, ob sich das Ergebnis wieder öffnen lässt. Sonst bleibt es wie bisher, damit nichts verloren geht.
        val sealed = box.encrypt(v)
        if (sealed != null && box.decrypt(sealed) == v) {
            cache[sealed] = v
            e.putString(name + SUFFIX, sealed).remove(name).apply()
        } else {
            e.putString(name, v).remove(name + SUFFIX).apply()
        }
    }

    const val SUFFIX = "_enc"

    private object KeystoreBox : Box {
        private const val ALIAS = "klartastatur_geheim"

        private fun key(): SecretKey {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            g.init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            return g.generateKey()
        }

        @Synchronized
        override fun encrypt(plain: String): String? = try {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
            val ct = c.doFinal(plain.toByteArray())
            Base64.encodeToString(c.iv + ct, Base64.NO_WRAP)
        } catch (_: Exception) { null }

        @Synchronized
        override fun decrypt(sealed: String): String? = try {
            val b = Base64.decode(sealed, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
            String(c.doFinal(b, 12, b.size - 12))
        } catch (_: Exception) { null }
    }
}
