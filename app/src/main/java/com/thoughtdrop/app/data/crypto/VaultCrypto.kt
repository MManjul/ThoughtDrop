package com.thoughtdrop.app.data.crypto

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object VaultCrypto {
    private const val VERIFIER_TEXT = "THOUGHTDROP_VAULT_OK"
    private const val PBKDF2_ITERATIONS = 100_000
    private const val KEY_LENGTH_BITS = 256
    private const val GCM_TAG_BITS = 128

    fun generateSaltBase64(): String {
        val salt = ByteArray(16)
        SecureRandom().nextBytes(salt)
        return Base64.encodeToString(salt, Base64.NO_WRAP)
    }

    fun deriveVaultKey(pin: String, saltBase64: String): SecretKey {
        val salt = Base64.decode(saltBase64, Base64.DEFAULT)
        val spec = PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val bytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    fun encryptVaultText(plainText: String, key: SecretKey): String {
        val iv = ByteArray(12)
        SecureRandom().nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val cipherB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
        return "$ivB64:$cipherB64"
    }

    fun decryptVaultText(payload: String, key: SecretKey): String {
        val parts = payload.split(":")
        if (parts.size != 2) throw IllegalArgumentException("Invalid encrypted payload")
        val iv = Base64.decode(parts[0], Base64.DEFAULT)
        val cipherBytes = Base64.decode(parts[1], Base64.DEFAULT)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(cipherBytes)
        return String(plainBytes, Charsets.UTF_8)
    }

    fun createPinVerifier(key: SecretKey): String {
        return encryptVaultText(VERIFIER_TEXT, key)
    }

    fun verifyPinWithVerifier(pin: String, saltBase64: String, pinVerifier: String): SecretKey {
        val key = deriveVaultKey(pin, saltBase64)
        val decrypted = decryptVaultText(pinVerifier, key)
        if (decrypted != VERIFIER_TEXT) {
            throw SecurityException("Incorrect PIN")
        }
        return key
    }

    fun generateStrongPassword(length: Int = 16): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*-_"
        val rnd = SecureRandom()
        return (0 until length).map { chars[rnd.nextInt(chars.length)] }.joinToString("")
    }

    fun generateRecoveryCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val rnd = SecureRandom()
        val raw = (0 until 12).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
        return "TD-${raw.substring(0, 4)}-${raw.substring(4, 8)}-${raw.substring(8, 12)}"
    }

    fun createRecoveryBlob(pin: String, recoveryCode: String, saltBase64: String): String {
        val normalized = recoveryCode.trim().uppercase()
        val recoveryKey = deriveVaultKey(normalized, saltBase64)
        return encryptVaultText(pin, recoveryKey)
    }

    fun recoverPinFromBlob(recoveryCode: String, saltBase64: String, recoveryBlob: String): String {
        val normalized = recoveryCode.trim().uppercase()
        val recoveryKey = deriveVaultKey(normalized, saltBase64)
        return decryptVaultText(recoveryBlob, recoveryKey)
    }
}
