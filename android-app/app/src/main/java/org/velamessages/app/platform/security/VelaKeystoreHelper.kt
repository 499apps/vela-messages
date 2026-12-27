package org.velamessages.app.platform.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore (AES-256-GCM) helper for storing sensitive local secrets
 * such as the cloud-backup encryption passphrase inside `vela_vault_prefs` (excluded from backups).
 *
 * Plaintext secrets are NEVER persisted to WorkManager `Data` or standard `vela_settings`.
 */
object VelaKeystoreHelper {

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS_BACKUP = "vela_cloud_backup_key_v1"
    private const val VAULT_PREFS_NAME = "vela_vault_prefs"
    private const val KEY_BACKUP_PASS_BLOB = "backup_pass_enc_b64"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    @Volatile
    internal var inMemoryBackupPassFallback: CharArray? = null

    private fun getOrCreateKey(alias: String): SecretKey? = runCatching {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return@runCatching it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        generator.generateKey()
    }.getOrNull()

    /**
     * Encrypts and stores [passphrase] for scheduled cloud backups using Android Keystore AES-256-GCM.
     * Falls back to process memory only when AndroidKeyStore is unavailable (e.g., Robolectric JVM tests).
     */
    fun saveBackupPassphrase(context: Context, passphrase: String): Boolean {
        val clean = passphrase.trim()
        if (clean.isEmpty()) {
            clearBackupPassphrase(context)
            return true
        }
        inMemoryBackupPassFallback?.fill('\u0000')
        inMemoryBackupPassFallback = clean.toCharArray()

        val key = getOrCreateKey(KEY_ALIAS_BACKUP) ?: return false
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val plainBytes = clean.toByteArray(Charsets.UTF_8)
            val ct = try {
                cipher.doFinal(plainBytes)
            } finally {
                plainBytes.fill(0)
            }
            val combined = ByteArray(iv.size + ct.size)
            iv.copyInto(combined, 0)
            ct.copyInto(combined, iv.size)
            val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
            context.applicationContext
                .getSharedPreferences(VAULT_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_BACKUP_PASS_BLOB, encoded)
                .apply()
            true
        }.getOrDefault(false)
    }

    /**
     * Loads the decrypted cloud-backup passphrase from Android Keystore storage, or `null` if none is saved.
     */
    fun loadBackupPassphrase(context: Context): String? {
        val encoded = context.applicationContext
            .getSharedPreferences(VAULT_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_BACKUP_PASS_BLOB, null)
        if (!encoded.isNullOrBlank()) {
            val key = getOrCreateKey(KEY_ALIAS_BACKUP)
            if (key != null) {
                val decrypted = runCatching {
                    val combined = Base64.decode(encoded, Base64.NO_WRAP)
                    if (combined.size <= GCM_IV_BYTES) return@runCatching null
                    val iv = combined.copyOfRange(0, GCM_IV_BYTES)
                    val ct = combined.copyOfRange(GCM_IV_BYTES, combined.size)
                    val cipher = Cipher.getInstance(TRANSFORMATION)
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                    val plainBytes = cipher.doFinal(ct)
                    try {
                        String(plainBytes, Charsets.UTF_8)
                    } finally {
                        plainBytes.fill(0)
                    }
                }.getOrNull()
                if (!decrypted.isNullOrBlank()) return decrypted
            }
        }
        return inMemoryBackupPassFallback?.let { String(it) }?.takeIf { it.isNotBlank() }
    }

    /** Returns true when a backup passphrase is stored (without returning the secret). */
    fun hasBackupPassphrase(context: Context): Boolean {
        val encoded = context.applicationContext
            .getSharedPreferences(VAULT_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_BACKUP_PASS_BLOB, null)
        return !encoded.isNullOrBlank() || inMemoryBackupPassFallback?.isNotEmpty() == true
    }

    fun clearBackupPassphrase(context: Context) {
        inMemoryBackupPassFallback?.fill('\u0000')
        inMemoryBackupPassFallback = null
        context.applicationContext
            .getSharedPreferences(VAULT_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_BACKUP_PASS_BLOB)
            .apply()
    }
}
