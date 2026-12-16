package com.autoresponder.fb.data

import java.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Passphrase-based AES-256-GCM, used so API keys / stock files can sit in a PUBLIC GitHub repo
 * without being readable. Wire format: "ACF1." + base64(salt16 | iv12 | ciphertext+tag).
 * A wrong passphrase makes GCM authentication fail, which surfaces as [WrongPassphraseException].
 */
object AiCrypto {

    const val PREFIX = "ACF1."
    private const val ITERATIONS = 150_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12

    class WrongPassphraseException : Exception("Passphrase salah atau file rusak")

    fun isEncrypted(text: String): Boolean = text.trimStart().startsWith(PREFIX)

    fun encrypt(plain: String, passphrase: String): String {
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.getEncoder().encodeToString(salt + iv + encrypted)
    }

    fun decrypt(text: String, passphrase: String): String {
        val body = text.trim().removePrefix(PREFIX)
        val raw = runCatching { Base64.getMimeDecoder().decode(body) }.getOrNull()
        if (raw == null || raw.size <= SALT_BYTES + IV_BYTES) throw WrongPassphraseException()
        val salt = raw.copyOfRange(0, SALT_BYTES)
        val iv = raw.copyOfRange(SALT_BYTES, SALT_BYTES + IV_BYTES)
        val data = raw.copyOfRange(SALT_BYTES + IV_BYTES, raw.size)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (e: javax.crypto.AEADBadTagException) {
            throw WrongPassphraseException()
        }
    }

    // 150k PBKDF2 rounds cost noticeable CPU (and battery) on a phone. The stock file is
    // re-fetched with the same salt until it changes, so remember the last derived key.
    private class CachedKey(val passphrase: String, val salt: ByteArray, val key: SecretKeySpec)

    @Volatile
    private var lastKey: CachedKey? = null

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        lastKey?.let { if (it.passphrase == passphrase && it.salt.contentEquals(salt)) return it.key }
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES").also { lastKey = CachedKey(passphrase, salt.copyOf(), it) }
    }
}
