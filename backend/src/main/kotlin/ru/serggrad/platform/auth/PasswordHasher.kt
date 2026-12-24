package ru.serggrad.platform.auth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class PasswordHasher {
    private val random = SecureRandom()
    private val encoder = Base64.getEncoder()
    private val decoder = Base64.getDecoder()

    fun hash(password: String): String {
        val salt = ByteArray(16).also(random::nextBytes)
        val key = derive(password, salt)
        return listOf("pbkdf2_sha256", "600000", encoder.encodeToString(salt), encoder.encodeToString(key)).joinToString("$")
    }

    fun matches(password: String, encoded: String): Boolean {
        val parts = encoded.split('$')
        if (parts.size != 4 || parts[0] != "pbkdf2_sha256" || parts[1] != "600000") return false
        return try {
            val salt = decoder.decode(parts[2])
            val expected = decoder.decode(parts[3])
            salt.size == 16 && expected.size == 32 && MessageDigest.isEqual(expected, derive(password, salt))
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun derive(password: String, salt: ByteArray): ByteArray {
        val characters = password.toCharArray()
        val spec = PBEKeySpec(characters, salt, 600_000, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            characters.fill('\u0000')
        }
    }
}
