package app.outgo.data

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private const val HEAD = "OUTGO-LOCKED-1"
private const val ROUNDS = 310_000

private fun cipher(mode: Int, password: String, salt: ByteArray, iv: ByteArray): Cipher {
    val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, ROUNDS, 256)).encoded
    return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)); updateAAD(HEAD.toByteArray()) }
}

actual fun seal(text: String, password: String): String {
    val random = SecureRandom()
    val salt = ByteArray(16).also(random::nextBytes)
    val iv = ByteArray(12).also(random::nextBytes)
    val locked = cipher(Cipher.ENCRYPT_MODE, password, salt, iv).doFinal(text.toByteArray())
    return listOf(HEAD, salt.text(), iv.text(), locked.text()).joinToString("\n")
}

actual fun unseal(sealed: String, password: String): String? = try {
    val (_, salt, iv, locked) = sealed.trim().lines()
    val from = Base64.getDecoder()
    String(cipher(Cipher.DECRYPT_MODE, password, from.decode(salt), from.decode(iv)).doFinal(from.decode(locked)))
} catch (e: GeneralSecurityException) {
    null
} catch (e: IllegalArgumentException) {
    null // not base64
} catch (e: IndexOutOfBoundsException) {
    null // cut short
}

private fun ByteArray.text(): String = Base64.getEncoder().encodeToString(this)
