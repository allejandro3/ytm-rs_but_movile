package com.ytmrs.mobile.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The YouTube cookies a signed-in session is made of *are* a full login: anyone holding them
 * can act as the user until they expire. They are therefore encrypted with a key that lives
 * in the AndroidKeyStore (hardware-backed when the device has the hardware), so the plain
 * header never touches storage — the same role the OS keychain plays in the desktop app.
 */
object CryptoBox {
    private const val TAG = "CryptoBox"
    private const val KEY_ALIAS = "ytm_session_cookies"
    private const val GCM_TAG_BITS = 128
    private const val IV_BYTES = 12

    private val keyStore: KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    /** Encrypts [plain] and returns `base64(iv || ciphertext)`. */
    fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    /**
     * Reverses [encrypt], or returns null when the key is gone (e.g. the user deleted the
     * lock screen the key was bound to) and the session has to be entered again.
     */
    fun decrypt(encoded: String): String? {
        val bytes = try {
            Base64.decode(encoded, Base64.NO_WRAP)
        } catch (error: IllegalArgumentException) {
            return null
        }
        if (bytes.size <= IV_BYTES) return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(),
                GCMParameterSpec(GCM_TAG_BITS, bytes, 0, IV_BYTES),
            )
            String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8)
        } catch (error: Exception) {
            Log.w(TAG, "Las cookies guardadas ya no se pueden descifrar: ${error.message}")
            null
        }
    }

    private fun secretKey(): SecretKey {
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .run {
                init(spec)
                generateKey()
            }
        return key as SecretKey
    }

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
}