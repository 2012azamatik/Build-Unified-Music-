package com.anyclaw.unifiedmusic.data.spotify

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SpotifyTokenStore(context: Context) {
    private val prefs = context.getSharedPreferences("spotify_auth_secure", Context.MODE_PRIVATE)

    init {
        runCatching {
            context.deleteSharedPreferences("spotify_auth")
        }
    }

    private fun encrypt(value: String): Pair<String, String>? {
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val encrypted = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
            val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            val data = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            iv to data
        }.getOrNull()
    }

    private fun decrypt(iv: String?, data: String?): String? {
        if (iv.isNullOrBlank() || data.isNullOrBlank()) return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))
            )
            val bytes = cipher.doFinal(Base64.decode(data, Base64.NO_WRAP))
            String(bytes, StandardCharsets.UTF_8)
        }.getOrNull()
    }

    fun getSpDc(): String? {
        val iv = prefs.getString("sp_dc_iv", null)
        val data = prefs.getString("sp_dc_data", null)
        return decrypt(iv, data)?.takeIf { it.isNotBlank() }
    }

    fun putSpDc(spDc: String?) {
        val editor = prefs.edit()
        if (spDc.isNullOrBlank()) {
            editor.remove("sp_dc_iv").remove("sp_dc_data")
        } else {
            val pair = encrypt(spDc.trim())
            if (pair != null) {
                editor.putString("sp_dc_iv", pair.first).putString("sp_dc_data", pair.second)
            }
        }
        editor.apply()
    }

    fun getAccessToken(): String? {
        val iv = prefs.getString("access_token_iv", null)
        val data = prefs.getString("access_token_data", null)
        return decrypt(iv, data)?.takeIf { it.isNotBlank() }
    }

    fun putAccessToken(token: String?, expiresAtMs: Long, isGuest: Boolean) {
        val editor = prefs.edit()
        if (token.isNullOrBlank()) {
            editor.remove("access_token_iv").remove("access_token_data")
        } else {
            val pair = encrypt(token.trim())
            if (pair != null) {
                editor.putString("access_token_iv", pair.first).putString("access_token_data", pair.second)
            }
        }
        editor.putLong("expires_at_ms", expiresAtMs)
        editor.putBoolean("is_guest", isGuest)
        editor.apply()
    }

    fun getExpiresAtMs(): Long = prefs.getLong("expires_at_ms", 0L)
    fun isGuest(): Boolean = prefs.getBoolean("is_guest", true)

    fun clear() {
        prefs.edit().clear().apply()
        runCatching {
            // Удаляем старое незашифрованное хранилище на случай повторного вызова clear()
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existingKey = keyStore.getKey("unified_music_spotify_token", null) as? SecretKey
        if (existingKey != null) return existingKey

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                "unified_music_spotify_token",
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }
}
