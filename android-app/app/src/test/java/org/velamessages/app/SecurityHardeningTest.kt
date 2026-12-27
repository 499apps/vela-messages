package org.velamessages.app

import android.app.Application
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.Conversation
import org.velamessages.app.data.LinkMetadataFetcher
import org.velamessages.app.data.Message
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageStatus
import org.velamessages.app.data.PersistedSnapshot
import org.velamessages.app.data.TimestampInfo
import org.velamessages.app.data.VelaBackupCrypto
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.notifications.OtpCopyReceiver
import org.velamessages.app.platform.notifications.VelaNotificationManager
import org.velamessages.app.platform.security.VelaVaultCrypto
import java.net.InetAddress
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SecurityHardeningTest {

    @Test
    fun backupCrypto_usesVelabak3_decryptsLegacyVelabak2_andBlocksGzipBombs() {
        val conv = Conversation(id = "c_sec", participants = listOf("+15550009999"))
        val msg = Message(
            id = "m_sec",
            conversationId = conv.id,
            senderAddress = "+15550009999",
            body = "Secret backup content",
            direction = MessageDirection.INCOMING,
            status = MessageStatus.DELIVERED,
            timestamps = TimestampInfo(1000L, 1000L)
        )
        val snapshot = PersistedSnapshot(conversations = listOf(conv), messagesByConversation = mapOf(conv.id to listOf(msg)))
        val pass = "strong-backup-passphrase"

        // 1. Default format is VELABAK3
        val v3 = VelaBackupCrypto.encryptSnapshot(snapshot, pass)
        assertTrue(VelaBackupCrypto.isEncryptedArchive(v3))
        assertEquals("VELABAK3", String(v3, 0, 8, Charsets.US_ASCII))
        assertEquals(snapshot, VelaBackupCrypto.decryptSnapshot(v3, pass))

        // 2. Backwards compatible decryption of legacy VELABAK2 (100k PBKDF2)
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val header = "VELABAK2".toByteArray(Charsets.US_ASCII) + salt + iv
        val spec = PBEKeySpec(pass.toCharArray(), salt, 100_000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(header)
        val ct = cipher.doFinal(VelaBackupCrypto.gzip(VelaBackupCrypto.snapshotToJson(snapshot).toByteArray(Charsets.UTF_8)))
        val v2 = header + ct
        assertTrue(VelaBackupCrypto.isEncryptedArchive(v2))
        assertEquals(snapshot, VelaBackupCrypto.decryptSnapshot(v2, pass))

        // 3. GZIP bomb protection throws when decompressed output exceeds cap
        val bomb = VelaBackupCrypto.gzip(ByteArray(2048) { 'A'.code.toByte() })
        try {
            VelaBackupCrypto.gunzip(bomb, maxBytes = 512)
            fail("Expected IllegalArgumentException for oversized GZIP payload")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }

    @Test
    fun vaultCrypto_verifiesPassphrase_encryptsWithAad_andAutoLocks() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val prefs = context.getSharedPreferences("sec_vault_test_settings", Context.MODE_PRIVATE)
        val vaultPrefs = context.getSharedPreferences("sec_vault_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        vaultPrefs.edit().clear().commit()

        val repo = VelaRepository(prefs = prefs, seedSampleData = false)
        repo.attachVaultPrefs(vaultPrefs)

        assertFalse(repo.configureVaultPassphrase("short"))
        assertTrue(repo.configureVaultPassphrase("my-strong-vault-key"))
        assertTrue(repo.settings.value.vaultPassphraseConfigured)
        assertTrue(repo.settings.value.vaultUnlocked)
        assertTrue(repo.isVaultKeyLoaded())

        // Raw passphrase must NEVER be persisted in prefs
        assertFalse(vaultPrefs.all.values.any { it.toString().contains("my-strong-vault-key") })
        assertFalse(prefs.all.values.any { it.toString().contains("my-strong-vault-key") })

        val encrypted = repo.encryptVaultBodyIfLocked("msg_42", "Top secret note")
        assertTrue(VelaVaultCrypto.isEncryptedEnvelope(encrypted))
        assertNotEquals("Top secret note", encrypted)
        assertEquals("Top secret note", repo.decryptVaultBodyIfUnlocked("msg_42", encrypted))

        // Tampered AAD (different messageId) must NOT decrypt
        assertEquals("[Unable to Decrypt]", repo.decryptVaultBodyIfUnlocked("msg_99", encrypted))

        // Locking zeroizes in-memory key
        repo.lockVault()
        assertFalse(repo.settings.value.vaultUnlocked)
        assertFalse(repo.isVaultKeyLoaded())
        assertEquals("[Locked Vault Message]", repo.decryptVaultBodyIfUnlocked("msg_42", encrypted))

        // Wrong passphrase rejected, correct passphrase unlocks
        assertFalse(repo.unlockVaultWithPassphrase("wrong-vault-key"))
        assertTrue(repo.unlockVaultWithPassphrase("my-strong-vault-key"))
        assertEquals("Top secret note", repo.decryptVaultBodyIfUnlocked("msg_42", encrypted))

        prefs.edit().clear().commit()
        vaultPrefs.edit().clear().commit()
    }

    @Test
    fun linkMetadataFetcher_blocksPrivateLoopbackLinkLocalCgnatAndHttp() {
        val blockedIps = listOf(
            "127.0.0.1",
            "10.0.0.5",
            "172.16.0.10",
            "192.168.1.1",
            "169.254.169.254",
            "100.64.0.1",
            "0.0.0.0",
            "::1",
            "fc00::1",
            "fd12:3456::1",
            "fe80::1"
        )
        for (ip in blockedIps) {
            val safe = LinkMetadataFetcher.isSafePublicHttpsUrl("https://evil.example/page") {
                arrayOf(InetAddress.getByName(ip))
            }
            assertFalse("Expected $ip to be blocked for SSRF", safe)
        }

        // Plain HTTP rejected even for public IP
        assertFalse(
            LinkMetadataFetcher.isSafePublicHttpsUrl("http://example.com/") {
                arrayOf(InetAddress.getByName("93.184.216.34"))
            }
        )

        // Public IPv4 over HTTPS allowed
        assertTrue(
            LinkMetadataFetcher.isSafePublicHttpsUrl("https://example.com/") {
                arrayOf(InetAddress.getByName("93.184.216.34"))
            }
        )
    }

    @Test
    fun otpCopyReceiver_marksClipboardSensitiveOnApi33Plus() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val receiver = OtpCopyReceiver()
        val intent = Intent(context, OtpCopyReceiver::class.java)
            .putExtra(VelaNotificationManager.EXTRA_OTP_CODE, "928374")
        receiver.onReceive(context, intent)

        val cm = context.getSystemService(ClipboardManager::class.java)
        val clip = cm?.primaryClip
        assertTrue(clip != null && clip.itemCount == 1)
        assertEquals("928374", clip!!.getItemAt(0).text.toString())
        assertTrue(
            "Expected EXTRA_IS_SENSITIVE = true on OTP clipboard",
            clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        )
    }

    @Test
    fun vaultCrypto_rejectsTamperedCiphertext() {
        val salt = VelaVaultCrypto.generateSalt()
        val key = VelaVaultCrypto.deriveKey("another-strong-pass", salt, iterations = 10_000)
        val enc = VelaVaultCrypto.encryptBody(key, "m1", "Sensitive")
        val prefix = VelaVaultCrypto.ENVELOPE_PREFIX
        val raw = java.util.Base64.getDecoder().decode(enc.removePrefix(prefix))
        raw[raw.lastIndex] = (raw[raw.lastIndex].toInt() xor 0xFF).toByte()
        val tampered = prefix + java.util.Base64.getEncoder().encodeToString(raw)
        try {
            VelaVaultCrypto.decryptBody(key, "m1", tampered)
            fail("Expected GeneralSecurityException for tampered vault ciphertext")
        } catch (_: GeneralSecurityException) {
            // Expected
        }
    }
}
