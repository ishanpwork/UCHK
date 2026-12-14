package com.uch.android.core

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class E2eeEnvelope(
    val ivB64: String,
    val ciphertextB64: String,
    val aad: String,
)

/**
 * Client-side E2EE AES-256-GCM envelope & Recovery Key management (SY-02, SY-08).
 */
object E2eeCrypto {
    private val random = SecureRandom()

    fun generateMasterKey(): ByteArray {
        val key = ByteArray(32)
        random.nextBytes(key)
        return key
    }

    fun formatRecoveryKey(keyBytes: ByteArray): String {
        val hex = keyBytes.take(16).joinToString("") { "%02X".format(it) }
        return hex.chunked(4).joinToString("-")
    }

    fun deriveKeyFromRecoveryPassphrase(recoveryCode: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(recoveryCode.toCharArray(), salt, 100_000, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    fun encrypt(key32: ByteArray, plaintext: ByteArray, aadContext: String): E2eeEnvelope {
        val iv = ByteArray(12)
        random.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key32, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aadContext.toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(plaintext)
        return E2eeEnvelope(
            ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP),
            ciphertextB64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP),
            aad = aadContext,
        )
    }

    fun decrypt(key32: ByteArray, envelope: E2eeEnvelope): ByteArray {
        val iv = Base64.decode(envelope.ivB64, Base64.NO_WRAP)
        val ciphertext = Base64.decode(envelope.ciphertextB64, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key32, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(envelope.aad.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(ciphertext)
    }
}
