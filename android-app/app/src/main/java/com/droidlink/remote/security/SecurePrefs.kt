package com.droidlink.remote.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object SecurePrefs {
    private const val PREFS = "droidlink"
    private const val ALIAS = "droidlink_prefs_aes_v1"
    private const val ENC_PREFIX = "enc1:"

    private fun getOrCreateKey(): SecretKey? = try {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(ALIAS, null) as? SecretKey
        if (existing != null) existing else {
            val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            kg.init(
                KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            kg.generateKey()
        }
    } catch (_: Exception) {
        null
    }

    fun getString(ctx: Context, key: String): String? {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(key, null) ?: return null
        if (!raw.startsWith(ENC_PREFIX)) {
            // Eski düz metin değeri otomatik olarak şifreli formata geçir
            putString(ctx, key, raw)
            return raw
        }
        return try {
            val data = Base64.decode(raw.removePrefix(ENC_PREFIX), Base64.NO_WRAP)
            if (data.size <= 12) return null
            val iv = data.copyOfRange(0, 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val secretKey = getOrCreateKey() ?: return null
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
            String(cipher.doFinal(data, 12, data.size - 12), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun putString(ctx: Context, key: String, value: String?) {
        val editor = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (value == null) {
            editor.remove(key).apply()
            return
        }
        val secretKey = getOrCreateKey()
        if (secretKey == null) {
            editor.putString(key, value).apply()
            return
        }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val enc = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val combined = iv + enc
            editor.putString(key, ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)).apply()
        } catch (_: Exception) {
            editor.putString(key, value).apply()
        }
    }
}
