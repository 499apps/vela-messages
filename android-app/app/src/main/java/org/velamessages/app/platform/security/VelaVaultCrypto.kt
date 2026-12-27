package org.velamessages.app.platform.security

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * At-rest authenticated encryption for locked Vela Vault message bodies.
 *
 * - KDF: PBKDF2WithHmacSHA256, 600,000 iterations (OWASP recommended minimum), 16-byte random salt
 * - AEAD: AES-256-GCM with 12-byte random IV, 128-bit auth tag, AAD-bound to `messageId`
 * - Wire format: `"velavault:v2:<base64(iv || ciphertext_with_tag)>"`
 * - Never stores the raw passphrase; only stores the random salt + encrypted verifier blob.
 */
object VelaVaultCrypto {

    const val ENVELOPE_PREFIX = "velavault:v2:"
    const val PBKDF2_ITERATIONS = 600_000
    const val MIN_PASSPHRASE_LENGTH = 8

    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private val VERIFIER_PLAINTEXT = "VELA_VAULT_VERIFIER_V2".toByteArray(Charsets.UTF_8)
    private val VERIFIER_AAD = "vault-verifier-v2".toByteArray(Charsets.UTF_8)
    private val random = SecureRandom()

    fun generateSalt(): ByteArray = ByteArray(SALT_BYTES).also { random.nextBytes(it) }

    fun deriveKey(
        passphrase: String,
        salt: ByteArray,
        iterations: Int = PBKDF2_ITERATIONS
    ): ByteArray {
        require(passphrase.isNotEmpty()) { "Vault passphrase must not be empty." }
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    fun createVerifierB64(keyBytes: ByteArray): String {
        val blob = encryptBytes(keyBytes, VERIFIER_PLAINTEXT, VERIFIER_AAD)
        return Base64.getEncoder().encodeToString(blob)
    }

    fun verifyKey(keyBytes: ByteArray, verifierB64: String): Boolean = runCatching {
        val blob = Base64.getDecoder().decode(verifierB64)
        val plain = decryptBytes(keyBytes, blob, VERIFIER_AAD)
        plain.contentEquals(VERIFIER_PLAINTEXT)
    }.getOrDefault(false)

    fun isEncryptedEnvelope(body: String): Boolean = body.startsWith(ENVELOPE_PREFIX)

    fun encryptBody(keyBytes: ByteArray, messageId: String, plaintext: String): String {
        if (plaintext.isEmpty() || isEncryptedEnvelope(plaintext)) return plaintext
        val aad = messageId.toByteArray(Charsets.UTF_8)
        val raw = encryptBytes(keyBytes, plaintext.toByteArray(Charsets.UTF_8), aad)
        return "$ENVELOPE_PREFIX${Base64.getEncoder().encodeToString(raw)}"
    }

    fun decryptBody(keyBytes: ByteArray, messageId: String, envelope: String): String {
        if (!isEncryptedEnvelope(envelope)) return envelope
        val b64 = envelope.removePrefix(ENVELOPE_PREFIX)
        val raw = Base64.getDecoder().decode(b64)
        val aad = messageId.toByteArray(Charsets.UTF_8)
        val plain = decryptBytes(keyBytes, raw, aad)
        return try {
            String(plain, Charsets.UTF_8)
        } finally {
            plain.fill(0)
        }
    }

    private fun encryptBytes(keyBytes: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray {
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        val ct = cipher.doFinal(plain)
        return ByteArray(iv.size + ct.size).apply {
            iv.copyInto(this, 0)
            ct.copyInto(this, iv.size)
        }
    }

    private fun decryptBytes(keyBytes: ByteArray, payload: ByteArray, aad: ByteArray): ByteArray {
        if (payload.size < IV_BYTES + GCM_TAG_BYTES) {
            throw GeneralSecurityException("Vault payload truncated or corrupt.")
        }
        val iv = payload.copyOfRange(0, IV_BYTES)
        val ct = payload.copyOfRange(IV_BYTES, payload.size)
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher.doFinal(ct)
    }

    fun encodeSalt(salt: ByteArray): String = Base64.getEncoder().encodeToString(salt)
    fun decodeSalt(saltB64: String): ByteArray = Base64.getDecoder().decode(saltB64)
}
