package com.droidlink.remote.security

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * PIN'den türetilen anahtarla AES-256-GCM şifreleme (v2.2.6).
 * - roomId: PIN'in SHA-256 özeti; MQTT konu adında PIN'in kendisi görünmez.
 * - Paket formatı: [12 bayt IV][şifreli veri + 16 bayt GCM etiketi]
 */
class CryptoBox(pin: String) {
    private val random = SecureRandom()
    private val key: SecretKeySpec
    val roomId: String

    init {
        val spec = PBEKeySpec(
            pin.toCharArray(),
            "droidlink-v217-key".toByteArray(Charsets.UTF_8),
            120_000,
            256
        )
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        key = SecretKeySpec(raw, "AES")
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("droidlink-v217-room:$pin".toByteArray(Charsets.UTF_8))
        roomId = digest.take(16).joinToString("") { "%02x".format(it) }
    }

    fun encrypt(plain: ByteArray): ByteArray {
        val iv = ByteArray(IV_SIZE)
        random.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        return iv + cipher.doFinal(plain)
    }

    fun decrypt(data: ByteArray): ByteArray {
        require(data.size > IV_SIZE + 16) { "Paket çok kısa" }
        val iv = data.copyOfRange(0, IV_SIZE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return cipher.doFinal(data, IV_SIZE, data.size - IV_SIZE)
    }

    private companion object {
        const val IV_SIZE = 12
    }
}
