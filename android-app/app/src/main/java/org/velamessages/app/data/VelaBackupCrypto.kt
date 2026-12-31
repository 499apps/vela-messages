package org.velamessages.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Authenticated encryption and JSON serialization for Vela `.velabak` backup archives.
 *
 * Wire format:
 *   - Magic header: `"VELABAK3"` (8 ASCII bytes, 600k PBKDF2) or legacy `"VELABAK2"` (100k PBKDF2)
 *   - Salt:         16 random bytes (PBKDF2WithHmacSHA256, 256-bit key)
 *   - IV:           12 random bytes (AES-256-GCM)
 *   - Ciphertext:   AES-256-GCM output (with 128-bit auth tag) over GZIP(UTF-8 JSON snapshot)
 *
 * The full 36-byte header (`magic + salt + iv`) is bound as GCM Additional Authenticated Data.
 */
object VelaBackupCrypto {

    const val MAGIC_HEADER = "VELABAK3"
    const val LEGACY_MAGIC_HEADER = "VELABAK2"
    const val PBKDF2_ITERATIONS = 600_000
    const val LEGACY_PBKDF2_ITERATIONS = 100_000
    const val MIN_PASSPHRASE_LENGTH = 8
    const val MAX_DECOMPRESSED_BYTES = 160 * 1024 * 1024

    private val MAGIC_BYTES = MAGIC_HEADER.toByteArray(Charsets.US_ASCII)
    private val LEGACY_MAGIC_BYTES = LEGACY_MAGIC_HEADER.toByteArray(Charsets.US_ASCII)
    private const val SALT_LENGTH_BYTES = 16
    private const val IV_LENGTH_BYTES = 12
    private const val HEADER_LENGTH_BYTES = 8 + SALT_LENGTH_BYTES + IV_LENGTH_BYTES
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val GCM_TAG_LENGTH_BYTES = GCM_TAG_LENGTH_BITS / 8
    private const val KEY_LENGTH_BITS = 256
    private const val FORMAT_VERSION = 5
    private const val JSON_FORMAT_TAG = "VELA_SNAPSHOT"

    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"

    private val secureRandom = SecureRandom()

    /** Returns true if [bytes] begins with a supported encrypted archive header (`VELABAK3` or `VELABAK2`). */
    fun isEncryptedArchive(bytes: ByteArray): Boolean {
        if (bytes.size < MAGIC_BYTES.size) return false
        val magic = bytes.copyOfRange(0, MAGIC_BYTES.size)
        return magic.contentEquals(MAGIC_BYTES) || magic.contentEquals(LEGACY_MAGIC_BYTES)
    }

    /** Encrypts [snapshot] into a `.velabak` archive authenticated with AES-256-GCM. */
    fun encryptSnapshot(snapshot: PersistedSnapshot, passphrase: String): ByteArray {
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) {
            "Backup passphrase must be at least $MIN_PASSPHRASE_LENGTH characters long."
        }

        val salt = ByteArray(SALT_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val header = ByteArray(HEADER_LENGTH_BYTES).apply {
            MAGIC_BYTES.copyInto(this, destinationOffset = 0)
            salt.copyInto(this, destinationOffset = MAGIC_BYTES.size)
            iv.copyInto(this, destinationOffset = MAGIC_BYTES.size + SALT_LENGTH_BYTES)
        }

        val compressedJson = gzip(snapshotToJson(snapshot).toByteArray(Charsets.UTF_8))
        val keyBytes = deriveKeyBytes(passphrase, salt)
        try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(keyBytes, "AES"),
                GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
            )
            cipher.updateAAD(header)
            val ciphertext = cipher.doFinal(compressedJson)

            return ByteArray(header.size + ciphertext.size).apply {
                header.copyInto(this, destinationOffset = 0)
                ciphertext.copyInto(this, destinationOffset = header.size)
            }
        } finally {
            keyBytes.fill(0)
        }
    }

    /**
     * Decrypts and authenticates a `.velabak` archive created by [encryptSnapshot].
     *
     * @throws IllegalArgumentException if the archive is truncated, has a bad magic header, or contains corrupt JSON/GZIP.
     * @throws GeneralSecurityException if the passphrase is wrong or any header/ciphertext byte was tampered with.
     */
    fun decryptSnapshot(archiveBytes: ByteArray, passphrase: String): PersistedSnapshot {
        require(passphrase.isNotEmpty()) {
            "Backup passphrase must not be empty."
        }
        if (archiveBytes.size < HEADER_LENGTH_BYTES + GCM_TAG_LENGTH_BYTES) {
            throw IllegalArgumentException("Backup archive is too short or corrupted.")
        }

        val magic = archiveBytes.copyOfRange(0, MAGIC_BYTES.size)
        val iterations = when {
            magic.contentEquals(MAGIC_BYTES) -> PBKDF2_ITERATIONS
            magic.contentEquals(LEGACY_MAGIC_BYTES) -> LEGACY_PBKDF2_ITERATIONS
            else -> throw IllegalArgumentException(
                "Invalid backup archive format (expected $MAGIC_HEADER or $LEGACY_MAGIC_HEADER header)."
            )
        }

        val header = archiveBytes.copyOfRange(0, HEADER_LENGTH_BYTES)
        val salt = archiveBytes.copyOfRange(MAGIC_BYTES.size, MAGIC_BYTES.size + SALT_LENGTH_BYTES)
        val iv = archiveBytes.copyOfRange(MAGIC_BYTES.size + SALT_LENGTH_BYTES, HEADER_LENGTH_BYTES)
        val ciphertext = archiveBytes.copyOfRange(HEADER_LENGTH_BYTES, archiveBytes.size)

        val keyBytes = deriveKeyBytes(passphrase, salt, iterations)
        val compressedJson = try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(keyBytes, "AES"),
                GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
            )
            cipher.updateAAD(header)
            cipher.doFinal(ciphertext)
        } catch (ex: GeneralSecurityException) {
            throw GeneralSecurityException(
                "Failed to decrypt backup archive: wrong passphrase or tampered data.",
                ex
            )
        } finally {
            keyBytes.fill(0)
        }

        val jsonText = try {
            gunzip(compressedJson).toString(Charsets.UTF_8)
        } catch (ex: IOException) {
            throw IllegalArgumentException("Backup archive payload is not valid GZIP data.", ex)
        }
        return snapshotFromJson(jsonText)
    }

    /** Serializes [snapshot] to an open, human-readable JSON string. */
    fun snapshotToJson(snapshot: PersistedSnapshot): String {
        val root = JSONObject()
        root.put("format", JSON_FORMAT_TAG)
        root.put("version", FORMAT_VERSION)
        root.put("exportedAtMs", System.currentTimeMillis())

        val convArray = JSONArray()
        for (conv in snapshot.conversations) {
            convArray.put(conversationToJsonObject(conv))
        }
        root.put("conversations", convArray)

        val messagesObj = JSONObject()
        for ((convId, messages) in snapshot.messagesByConversation) {
            val msgArray = JSONArray()
            for (msg in messages) {
                msgArray.put(messageToJsonObject(convId, msg))
            }
            messagesObj.put(convId, msgArray)
        }
        root.put("messagesByConversation", messagesObj)

        val foldersArray = JSONArray()
        for (folder in snapshot.folders) {
            foldersArray.put(
                JSONObject().apply {
                    put("id", folder.id)
                    put("name", folder.name)
                    put("colorArgb", folder.colorArgb)
                    putNullable("iconName", folder.iconName)
                    put("sortOrder", folder.sortOrder)
                    put("createdAtMs", folder.createdAtMs)
                }
            )
        }
        root.put("folders", foldersArray)

        val customizationsObj = JSONObject()
        for ((convId, c) in snapshot.customizations) {
            customizationsObj.put(
                convId,
                JSONObject().apply {
                    put("conversationId", convId)
                    putNullable("bubbleOutgoingArgb", c.bubbleOutgoingArgb)
                    putNullable("bubbleIncomingArgb", c.bubbleIncomingArgb)
                    putNullable("ringtoneUri", c.ringtoneUri)
                    putNullable("repeatReminderMinutes", c.repeatReminderMinutes)
                    put("isVip", c.isVip)
                    putNullable("defaultSimSubscriptionId", c.defaultSimSubscriptionId)
                    putNullable("preferredTransport", c.preferredTransport?.name)
                    putNullable("redactionOverride", c.redactionOverride?.name)
                    putNullable("skinId", c.skinId)
                    putNullable("wallpaperScrimAlpha", c.wallpaperScrimAlpha?.toDouble())
                    putNullable("customWallpaperPath", c.customWallpaperPath)
                }
            )
        }
        root.put("customizations", customizationsObj)

        val spamArray = JSONArray()
        for (rule in snapshot.spamRules) {
            spamArray.put(
                JSONObject().apply {
                    put("id", rule.id)
                    put("name", rule.name)
                    put("kind", rule.kind.name)
                    put("target", rule.target.name)
                    put("pattern", rule.pattern)
                    put("caseSensitive", rule.caseSensitive)
                    put("enabled", rule.enabled)
                    put("scoreWeight", rule.scoreWeight)
                    putNullable("presetPack", rule.presetPack?.name)
                    put("createdAtMs", rule.createdAtMs)
                }
            )
        }
        root.put("spamRules", spamArray)

        root.put("whitelist", VelaLocalDatabase.stringListToJsonArray(snapshot.whitelist.toList()))

        val scheduledArray = JSONArray()
        for (item in snapshot.scheduledMessages) {
            scheduledArray.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("conversationId", item.conversationId)
                    put("recipientAddresses", VelaLocalDatabase.stringListToJsonArray(item.recipientAddresses))
                    put("body", item.body)
                    putNullable("simSubscriptionId", item.simSubscriptionId)
                    put("transport", item.transport.name)
                    put("scheduledForMs", item.scheduledForMs)
                    put("recurrence", item.recurrence.name)
                    put("isActive", item.isActive)
                    putNullable("lastSentAtMs", item.lastSentAtMs)
                    put("createdAtMs", item.createdAtMs)
                }
            )
        }
        root.put("scheduledMessages", scheduledArray)

        val targetsArray = JSONArray()
        for (target in snapshot.cloudTargets) {
            targetsArray.put(
                JSONObject().apply {
                    put("provider", target.provider.name)
                    put("treeUri", target.treeUri)
                    put("folderDisplayName", target.folderDisplayName)
                    putNullable("lastBackupAtMs", target.lastBackupAtMs)
                    putNullable("lastBackupFileName", target.lastBackupFileName)
                    put("lastBackupByteSize", target.lastBackupByteSize)
                    putNullable("lastError", target.lastError)
                }
            )
        }
        root.put("cloudTargets", targetsArray)

        val snippetsArray = JSONArray()
        for (snippet in snapshot.pinnedSnippets) {
            snippetsArray.put(
                JSONObject().apply {
                    put("id", snippet.id)
                    put("title", snippet.title)
                    put("body", snippet.body)
                    put("createdAtMs", snippet.createdAtMs)
                    put("updatedAtMs", snippet.updatedAtMs)
                    put("useCount", snippet.useCount)
                }
            )
        }
        root.put("pinnedSnippets", snippetsArray)

        snapshot.settings?.let { s ->
            root.put("settings", settingsToJsonObject(s))
        }
        if (snapshot.recentEmojis.isNotEmpty()) {
            root.put("recentEmojis", VelaLocalDatabase.stringListToJsonArray(snapshot.recentEmojis))
        }
        snapshot.inboxFilter?.let { filter ->
            root.put(
                "inboxFilter",
                JSONObject().apply {
                    putNullable("category", filter.category?.name)
                    putNullable("folderId", filter.folderId)
                    put("unreadOnly", filter.unreadOnly)
                }
            )
        }
        if (snapshot.mediaBlobs.isNotEmpty()) {
            val blobsObj = JSONObject()
            for ((sha256, b64) in snapshot.mediaBlobs) {
                blobsObj.put(sha256, b64)
            }
            root.put("mediaBlobs", blobsObj)
        }
        if (snapshot.attachmentMediaMap.isNotEmpty()) {
            val mapObj = JSONObject()
            for ((attId, sha256) in snapshot.attachmentMediaMap) {
                mapObj.put(attId, sha256)
            }
            root.put("attachmentMediaMap", mapObj)
        }
        root.putNullable("vaultSaltB64", snapshot.vaultSaltB64)
        root.putNullable("vaultVerifierB64", snapshot.vaultVerifierB64)

        return root.toString()
    }

    /** Parses a JSON snapshot produced by [snapshotToJson] into a [PersistedSnapshot]. */
    fun snapshotFromJson(json: String): PersistedSnapshot {
        val root = try {
            JSONObject(json)
        } catch (ex: org.json.JSONException) {
            throw IllegalArgumentException("Backup JSON is malformed.", ex)
        }

        val conversations = ArrayList<Conversation>()
        root.optJSONArray("conversations")?.let { arr ->
            for (i in 0 until arr.length()) {
                conversations.add(jsonObjectToConversation(arr.getJSONObject(i)))
            }
        }

        val messagesByConversation = LinkedHashMap<String, List<Message>>()
        root.optJSONObject("messagesByConversation")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val convId = keys.next()
                val arr = obj.optJSONArray(convId) ?: continue
                val messages = ArrayList<Message>(arr.length())
                for (i in 0 until arr.length()) {
                    messages.add(jsonObjectToMessage(convId, arr.getJSONObject(i)))
                }
                messagesByConversation[convId] = messages
            }
        }

        val folders = ArrayList<CustomFolder>()
        root.optJSONArray("folders")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                folders.add(
                    CustomFolder(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        colorArgb = obj.getLong("colorArgb"),
                        iconName = obj.optStringOrNull("iconName"),
                        sortOrder = obj.optInt("sortOrder", 0),
                        createdAtMs = obj.optLong("createdAtMs", 0L)
                    )
                )
            }
        }

        val customizations = LinkedHashMap<String, ThreadCustomization>()
        root.optJSONObject("customizations")?.let { mapObj ->
            val keys = mapObj.keys()
            while (keys.hasNext()) {
                val convId = keys.next()
                val obj = mapObj.optJSONObject(convId) ?: continue
                customizations[convId] = ThreadCustomization(
                    conversationId = obj.optString("conversationId", convId),
                    bubbleOutgoingArgb = obj.optLongOrNull("bubbleOutgoingArgb"),
                    bubbleIncomingArgb = obj.optLongOrNull("bubbleIncomingArgb"),
                    ringtoneUri = obj.optStringOrNull("ringtoneUri"),
                    repeatReminderMinutes = obj.optIntOrNull("repeatReminderMinutes"),
                    isVip = obj.optBoolean("isVip", false),
                    defaultSimSubscriptionId = obj.optIntOrNull("defaultSimSubscriptionId"),
                    preferredTransport = obj.optStringOrNull("preferredTransport")
                        ?.let { VelaLocalDatabase.enumOrNull<MessageTransport>(it) },
                    redactionOverride = obj.optStringOrNull("redactionOverride")
                        ?.let { VelaLocalDatabase.enumOrNull<LockScreenRedaction>(it) },
                    skinId = obj.optStringOrNull("skinId"),
                    wallpaperScrimAlpha = obj.optFloatOrNull("wallpaperScrimAlpha"),
                    customWallpaperPath = obj.optStringOrNull("customWallpaperPath")
                )
            }
        }

        val spamRules = ArrayList<SpamRule>()
        root.optJSONArray("spamRules")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                spamRules.add(
                    SpamRule(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        kind = VelaLocalDatabase.enumOrDefault(obj.optString("kind", ""), SpamRuleKind.KEYWORD),
                        target = VelaLocalDatabase.enumOrDefault(obj.optString("target", ""), SpamTargetField.BODY),
                        pattern = obj.getString("pattern"),
                        caseSensitive = obj.optBoolean("caseSensitive", false),
                        enabled = obj.optBoolean("enabled", true),
                        scoreWeight = obj.optInt("scoreWeight", 100),
                        presetPack = obj.optStringOrNull("presetPack")
                            ?.let { VelaLocalDatabase.enumOrNull<SpamPresetPack>(it) },
                        createdAtMs = obj.optLong("createdAtMs", 0L)
                    )
                )
            }
        }

        val whitelist = root.optJSONArray("whitelist")
            ?.let { VelaLocalDatabase.jsonArrayToStringList(it).toCollection(LinkedHashSet()) }
            ?: emptySet()

        val scheduledMessages = ArrayList<ScheduledMessage>()
        root.optJSONArray("scheduledMessages")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                scheduledMessages.add(
                    ScheduledMessage(
                        id = obj.getString("id"),
                        conversationId = obj.getString("conversationId"),
                        recipientAddresses = obj.optJSONArray("recipientAddresses")
                            ?.let { VelaLocalDatabase.jsonArrayToStringList(it) }
                            ?: emptyList(),
                        body = obj.getString("body"),
                        simSubscriptionId = obj.optIntOrNull("simSubscriptionId"),
                        transport = VelaLocalDatabase.enumOrDefault(
                            obj.optString("transport", ""),
                            MessageTransport.SMS
                        ),
                        scheduledForMs = obj.getLong("scheduledForMs"),
                        recurrence = VelaLocalDatabase.enumOrDefault(
                            obj.optString("recurrence", ""),
                            Recurrence.ONCE
                        ),
                        isActive = obj.optBoolean("isActive", true),
                        lastSentAtMs = obj.optLongOrNull("lastSentAtMs"),
                        createdAtMs = obj.optLong("createdAtMs", 0L)
                    )
                )
            }
        }

        val cloudTargets = ArrayList<CloudBackupTarget>()
        root.optJSONArray("cloudTargets")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                cloudTargets.add(
                    CloudBackupTarget(
                        provider = VelaLocalDatabase.enumOrDefault(
                            obj.optString("provider", ""),
                            CloudBackupProvider.CUSTOM_FOLDER
                        ),
                        treeUri = obj.getString("treeUri"),
                        folderDisplayName = obj.getString("folderDisplayName"),
                        lastBackupAtMs = obj.optLongOrNull("lastBackupAtMs"),
                        lastBackupFileName = obj.optStringOrNull("lastBackupFileName"),
                        lastBackupByteSize = obj.optLong("lastBackupByteSize", 0L),
                        lastError = obj.optStringOrNull("lastError")
                    )
                )
            }
        }

        val pinnedSnippets = ArrayList<PinnedSnippet>()
        root.optJSONArray("pinnedSnippets")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                pinnedSnippets.add(
                    PinnedSnippet(
                        id = obj.getString("id"),
                        title = obj.getString("title"),
                        body = obj.getString("body"),
                        createdAtMs = obj.optLong("createdAtMs", 0L),
                        updatedAtMs = obj.optLong("updatedAtMs", 0L),
                        useCount = obj.optInt("useCount", 0)
                    )
                )
            }
        }

        val settings = root.optJSONObject("settings")?.let { jsonObjectToSettings(it) }
        val recentEmojis = root.optJSONArray("recentEmojis")
            ?.let { VelaLocalDatabase.jsonArrayToStringList(it) }
            ?: emptyList()
        val inboxFilter = root.optJSONObject("inboxFilter")?.let { obj ->
            InboxFilterState(
                category = obj.optStringOrNull("category")
                    ?.let { VelaLocalDatabase.enumOrNull<InboxCategory>(it) },
                folderId = obj.optStringOrNull("folderId"),
                unreadOnly = obj.optBoolean("unreadOnly", false)
            )
        }
        val mediaBlobs = LinkedHashMap<String, String>()
        root.optJSONObject("mediaBlobs")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val sha = keys.next()
                val b64 = obj.optString(sha, "")
                if (sha.isNotBlank() && b64.isNotEmpty()) {
                    mediaBlobs[sha] = b64
                }
            }
        }
        val attachmentMediaMap = LinkedHashMap<String, String>()
        root.optJSONObject("attachmentMediaMap")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val attId = keys.next()
                val sha = obj.optString(attId, "")
                if (attId.isNotBlank() && sha.isNotBlank()) {
                    attachmentMediaMap[attId] = sha
                }
            }
        }
        val vaultSaltB64 = root.optStringOrNull("vaultSaltB64")
        val vaultVerifierB64 = root.optStringOrNull("vaultVerifierB64")

        return PersistedSnapshot(
            conversations = conversations,
            messagesByConversation = messagesByConversation,
            folders = folders,
            customizations = customizations,
            spamRules = spamRules,
            whitelist = whitelist,
            scheduledMessages = scheduledMessages,
            cloudTargets = cloudTargets,
            pinnedSnippets = pinnedSnippets,
            settings = settings,
            recentEmojis = recentEmojis,
            inboxFilter = inboxFilter,
            mediaBlobs = mediaBlobs,
            attachmentMediaMap = attachmentMediaMap,
            vaultSaltB64 = vaultSaltB64,
            vaultVerifierB64 = vaultVerifierB64
        )
    }

    private fun settingsToJsonObject(s: AppSettings): JSONObject = JSONObject().apply {
        put("themeMode", s.themeMode.name)
        put("amoledBlack", s.amoledBlack)
        put("dynamicColor", s.dynamicColor)
        put("fontChoice", s.fontChoice.name)
        put("fontScale", s.fontScale.toDouble())
        put("swipeLeftAction", s.swipeLeftAction.name)
        put("swipeRightAction", s.swipeRightAction.name)
        put("undoSendSeconds", s.undoSendSeconds)
        put("otpAutoDeleteHours", s.otpAutoDeleteHours)
        put("mmsCompressionCapKb", s.mmsCompressionCapKb)
        put("lockScreenRedaction", s.lockScreenRedaction.name)
        put("vaultPassphraseConfigured", s.vaultPassphraseConfigured)
        // Security invariant: never allow a restored backup to unlock Vault automatically.
        put("vaultUnlocked", false)
        put("enabledSpamPacks", VelaLocalDatabase.stringListToJsonArray(s.enabledSpamPacks.map { it.name }))
        put("rcsDirectImsServer", s.rcsDirectImsServer)
        put("rcsDirectImsUser", s.rcsDirectImsUser)
        put("rcsDirectImsEnabled", s.rcsDirectImsEnabled)
        put("rcsMlsE2eeEnabled", s.rcsMlsE2eeEnabled)
        put("webDavUrl", s.webDavUrl)
        put("webDavUsername", s.webDavUsername)
        put("webDavAutoSync", s.webDavAutoSync)
        put("threadNewestFirst", s.threadNewestFirst)
        put("compactInbox", s.compactInbox)
        put("otpCopyAutoMarkRead", s.otpCopyAutoMarkRead)
        put("sendFallbackReactions", s.sendFallbackReactions)
        put("screenEffectsEnabled", s.screenEffectsEnabled)
        put("richLinkPreviewsEnabled", s.richLinkPreviewsEnabled)
        put("cloudBackupSchedule", s.cloudBackupSchedule.name)
        put("cloudBackupRetentionCount", s.cloudBackupRetentionCount)
        put("initialHistoryImportCompleted", s.initialHistoryImportCompleted)
        put("initialImportPromptDismissed", s.initialImportPromptDismissed)
        put("blockScreenshots", s.blockScreenshots)
        put("noAlertHoursEnabled", s.noAlertHoursEnabled)
        put("noAlertStartMinute", s.noAlertStartMinute)
        put("noAlertEndMinute", s.noAlertEndMinute)
        put("translateReceiveLang", s.translateReceiveLang)
        put("translateSourceLang", s.translateSourceLang)
        put("translateTargetLang", s.translateTargetLang)
        put("customLibreTranslateUrl", s.customLibreTranslateUrl)
        put("activeSkinId", s.activeSkinId)
        put("wallpaperScrimAlpha", s.wallpaperScrimAlpha.toDouble())
        put("applySkinToInbox", s.applySkinToInbox)
        put("customWallpaperPath", s.customWallpaperPath)
    }

    private fun jsonObjectToSettings(obj: JSONObject): AppSettings {
        val d = AppSettings()
        val spamPacks = obj.optJSONArray("enabledSpamPacks")
            ?.let { arr ->
                VelaLocalDatabase.jsonArrayToStringList(arr)
                    .mapNotNull { VelaLocalDatabase.enumOrNull<SpamPresetPack>(it) }
                    .toSet()
            } ?: d.enabledSpamPacks
        return AppSettings(
            themeMode = VelaLocalDatabase.enumOrDefault(obj.optString("themeMode", ""), d.themeMode),
            amoledBlack = obj.optBoolean("amoledBlack", d.amoledBlack),
            dynamicColor = obj.optBoolean("dynamicColor", d.dynamicColor),
            fontChoice = VelaLocalDatabase.enumOrDefault(obj.optString("fontChoice", ""), d.fontChoice),
            fontScale = if (obj.has("fontScale") && !obj.isNull("fontScale")) obj.optDouble("fontScale", d.fontScale.toDouble()).toFloat() else d.fontScale,
            swipeLeftAction = VelaLocalDatabase.enumOrDefault(obj.optString("swipeLeftAction", ""), d.swipeLeftAction),
            swipeRightAction = VelaLocalDatabase.enumOrDefault(obj.optString("swipeRightAction", ""), d.swipeRightAction),
            undoSendSeconds = obj.optInt("undoSendSeconds", d.undoSendSeconds),
            otpAutoDeleteHours = obj.optInt("otpAutoDeleteHours", d.otpAutoDeleteHours),
            mmsCompressionCapKb = obj.optInt("mmsCompressionCapKb", d.mmsCompressionCapKb),
            lockScreenRedaction = VelaLocalDatabase.enumOrDefault(obj.optString("lockScreenRedaction", ""), d.lockScreenRedaction),
            vaultPassphraseConfigured = obj.optBoolean("vaultPassphraseConfigured", d.vaultPassphraseConfigured),
            vaultUnlocked = false,
            enabledSpamPacks = spamPacks,
            rcsDirectImsServer = obj.optString("rcsDirectImsServer", d.rcsDirectImsServer),
            rcsDirectImsUser = obj.optString("rcsDirectImsUser", d.rcsDirectImsUser),
            rcsDirectImsEnabled = obj.optBoolean("rcsDirectImsEnabled", d.rcsDirectImsEnabled),
            rcsMlsE2eeEnabled = obj.optBoolean("rcsMlsE2eeEnabled", d.rcsMlsE2eeEnabled),
            webDavUrl = obj.optString("webDavUrl", d.webDavUrl),
            webDavUsername = obj.optString("webDavUsername", d.webDavUsername),
            webDavAutoSync = obj.optBoolean("webDavAutoSync", d.webDavAutoSync),
            threadNewestFirst = obj.optBoolean("threadNewestFirst", d.threadNewestFirst),
            compactInbox = obj.optBoolean("compactInbox", d.compactInbox),
            otpCopyAutoMarkRead = obj.optBoolean("otpCopyAutoMarkRead", d.otpCopyAutoMarkRead),
            sendFallbackReactions = obj.optBoolean("sendFallbackReactions", d.sendFallbackReactions),
            screenEffectsEnabled = obj.optBoolean("screenEffectsEnabled", d.screenEffectsEnabled),
            richLinkPreviewsEnabled = obj.optBoolean("richLinkPreviewsEnabled", d.richLinkPreviewsEnabled),
            cloudBackupSchedule = VelaLocalDatabase.enumOrDefault(obj.optString("cloudBackupSchedule", ""), d.cloudBackupSchedule),
            cloudBackupRetentionCount = obj.optInt("cloudBackupRetentionCount", d.cloudBackupRetentionCount),
            initialHistoryImportCompleted = obj.optBoolean("initialHistoryImportCompleted", d.initialHistoryImportCompleted),
            initialImportPromptDismissed = obj.optBoolean("initialImportPromptDismissed", d.initialImportPromptDismissed),
            blockScreenshots = obj.optBoolean("blockScreenshots", d.blockScreenshots),
            noAlertHoursEnabled = obj.optBoolean("noAlertHoursEnabled", d.noAlertHoursEnabled),
            noAlertStartMinute = obj.optInt("noAlertStartMinute", d.noAlertStartMinute),
            noAlertEndMinute = obj.optInt("noAlertEndMinute", d.noAlertEndMinute),
            translateReceiveLang = obj.optString("translateReceiveLang", d.translateReceiveLang),
            translateSourceLang = obj.optString("translateSourceLang", d.translateSourceLang),
            translateTargetLang = obj.optString("translateTargetLang", d.translateTargetLang),
            customLibreTranslateUrl = obj.optString("customLibreTranslateUrl", d.customLibreTranslateUrl),
            activeSkinId = obj.optString("activeSkinId", d.activeSkinId).ifBlank { d.activeSkinId },
            wallpaperScrimAlpha = if (obj.has("wallpaperScrimAlpha") && !obj.isNull("wallpaperScrimAlpha")) {
                obj.optDouble("wallpaperScrimAlpha", d.wallpaperScrimAlpha.toDouble()).toFloat().coerceIn(0.15f, 0.80f)
            } else d.wallpaperScrimAlpha,
            applySkinToInbox = obj.optBoolean("applySkinToInbox", d.applySkinToInbox),
            customWallpaperPath = obj.optString("customWallpaperPath", d.customWallpaperPath)
        )
    }

    private fun conversationToJsonObject(conv: Conversation): JSONObject = JSONObject().apply {
        put("id", conv.id)
        putNullable("androidThreadId", conv.androidThreadId)
        put("participants", VelaLocalDatabase.stringListToJsonArray(conv.participants))
        putNullable("displayName", conv.displayName)
        put("isGroup", conv.isGroup)
        put("category", conv.category.name)
        put("categoryManualOverride", conv.categoryManualOverride)
        put("folderIds", VelaLocalDatabase.stringListToJsonArray(conv.folderIds))
        putNullable("contactTag", conv.contactTag)
        put("isPinned", conv.isPinned)
        putNullable("pinOrder", conv.pinOrder)
        put("isArchived", conv.isArchived)
        put("isMuted", conv.isMuted)
        put("isVaultLocked", conv.isVaultLocked)
        put("unreadCount", conv.unreadCount)
        putNullable("lastMessageId", conv.lastMessageId)
        put("lastMessagePreview", conv.lastMessagePreview)
        put("lastMessageAtMs", conv.lastMessageAtMs)
        putNullable("lastSimSlot", conv.lastSimSlot)
        put("lastTransport", conv.lastTransport.name)
        put("rcsCapable", conv.rcsCapable)
        putNullable("draftText", conv.draftText)
        putNullable("deletedAtMs", conv.deletedAtMs)
        putNullable("note", conv.note)
    }

    private fun jsonObjectToConversation(obj: JSONObject): Conversation = Conversation(
        id = obj.getString("id"),
        androidThreadId = obj.optLongOrNull("androidThreadId"),
        participants = obj.optJSONArray("participants")
            ?.let { VelaLocalDatabase.jsonArrayToStringList(it) }
            ?: emptyList(),
        displayName = obj.optStringOrNull("displayName"),
        isGroup = obj.optBoolean("isGroup", false),
        category = VelaLocalDatabase.enumOrDefault(obj.optString("category", ""), InboxCategory.PERSONAL),
        categoryManualOverride = obj.optBoolean("categoryManualOverride", false),
        folderIds = obj.optJSONArray("folderIds")
            ?.let { VelaLocalDatabase.jsonArrayToStringList(it) }
            ?: emptyList(),
        contactTag = obj.optStringOrNull("contactTag"),
        isPinned = obj.optBoolean("isPinned", false),
        pinOrder = obj.optLongOrNull("pinOrder"),
        isArchived = obj.optBoolean("isArchived", false),
        isMuted = obj.optBoolean("isMuted", false),
        isVaultLocked = obj.optBoolean("isVaultLocked", false),
        unreadCount = obj.optInt("unreadCount", 0),
        lastMessageId = obj.optStringOrNull("lastMessageId"),
        lastMessagePreview = obj.optString("lastMessagePreview", ""),
        lastMessageAtMs = obj.optLong("lastMessageAtMs", 0L),
        lastSimSlot = obj.optIntOrNull("lastSimSlot"),
        lastTransport = VelaLocalDatabase.enumOrDefault(obj.optString("lastTransport", ""), MessageTransport.SMS),
        rcsCapable = obj.optBoolean("rcsCapable", false),
        draftText = obj.optStringOrNull("draftText"),
        deletedAtMs = obj.optLongOrNull("deletedAtMs"),
        note = obj.optStringOrNull("note")
    )

    private fun messageToJsonObject(conversationId: String, msg: Message): JSONObject = JSONObject().apply {
        put("id", msg.id)
        put("conversationId", conversationId)
        putNullable("androidMsgId", msg.androidMsgId)
        putNullable("rcsMessageId", msg.rcsMessageId)
        put("senderAddress", msg.senderAddress)
        put("recipientAddresses", VelaLocalDatabase.stringListToJsonArray(msg.recipientAddresses))
        put("body", msg.body)
        put("direction", msg.direction.name)
        put("status", msg.status.name)
        put("transport", msg.transport.name)
        put("sentAtMs", msg.timestamps.sentAtMs)
        put("receivedAtMs", msg.timestamps.receivedAtMs)
        putNullable("simSubscriptionId", msg.simSubscriptionId)
        putNullable("simSlot", msg.simSlot)
        put("isRead", msg.isRead)
        put("isStarred", msg.isStarred)
        put("isVaultEncrypted", msg.isVaultEncrypted)
        putNullable("editedAtMs", msg.editedAtMs)
        putNullable("replyToMessageId", msg.replyToMessageId)
        putNullable("deletedAtMs", msg.deletedAtMs)
        put("dedupKey", msg.dedupKey)
        put("attachments", VelaLocalDatabase.attachmentsToJsonArray(msg.attachments))
        put("reactions", VelaLocalDatabase.reactionsToJsonArray(msg.reactions))
        putNullable("errorMessage", msg.errorMessage)
        putNullable("note", msg.note)
    }

    private fun jsonObjectToMessage(conversationId: String, obj: JSONObject): Message = Message(
        id = obj.getString("id"),
        conversationId = conversationId,
        androidMsgId = obj.optLongOrNull("androidMsgId"),
        rcsMessageId = obj.optStringOrNull("rcsMessageId"),
        senderAddress = obj.getString("senderAddress"),
        recipientAddresses = obj.optJSONArray("recipientAddresses")
            ?.let { VelaLocalDatabase.jsonArrayToStringList(it) }
            ?: emptyList(),
        body = obj.optString("body", ""),
        direction = VelaLocalDatabase.enumOrDefault(obj.optString("direction", ""), MessageDirection.INCOMING),
        status = VelaLocalDatabase.enumOrDefault(obj.optString("status", ""), MessageStatus.DELIVERED),
        transport = VelaLocalDatabase.enumOrDefault(obj.optString("transport", ""), MessageTransport.SMS),
        timestamps = TimestampInfo(
            sentAtMs = obj.optLong("sentAtMs", 0L),
            receivedAtMs = obj.optLong("receivedAtMs", 0L)
        ),
        simSubscriptionId = obj.optIntOrNull("simSubscriptionId"),
        simSlot = obj.optIntOrNull("simSlot"),
        isRead = obj.optBoolean("isRead", true),
        isStarred = obj.optBoolean("isStarred", false),
        isVaultEncrypted = obj.optBoolean("isVaultEncrypted", false),
        editedAtMs = obj.optLongOrNull("editedAtMs"),
        replyToMessageId = obj.optStringOrNull("replyToMessageId"),
        deletedAtMs = obj.optLongOrNull("deletedAtMs"),
        dedupKey = obj.optString("dedupKey", ""),
        attachments = obj.optJSONArray("attachments")
            ?.let { VelaLocalDatabase.jsonArrayToAttachments(it) }
            ?: emptyList(),
        reactions = obj.optJSONArray("reactions")
            ?.let { VelaLocalDatabase.jsonArrayToReactions(it) }
            ?: emptyList(),
        errorMessage = obj.optStringOrNull("errorMessage"),
        note = obj.optStringOrNull("note")
    )

    private fun deriveKeyBytes(
        passphrase: String,
        salt: ByteArray,
        iterations: Int = PBKDF2_ITERATIONS
    ): ByteArray {
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    internal fun gzip(bytes: ByteArray): ByteArray {
        val output = ByteArrayOutputStream(bytes.size.coerceAtLeast(64))
        GZIPOutputStream(output).use { it.write(bytes) }
        return output.toByteArray()
    }

    internal fun gunzip(bytes: ByteArray, maxBytes: Int = MAX_DECOMPRESSED_BYTES): ByteArray {
        val out = ByteArrayOutputStream(minOf(bytes.size * 2, maxBytes).coerceAtLeast(64))
        val buffer = ByteArray(8192)
        var total = 0
        GZIPInputStream(ByteArrayInputStream(bytes)).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException(
                        "Backup archive exceeds maximum safe uncompressed size ($maxBytes bytes)."
                    )
                }
                out.write(buffer, 0, read)
            }
        }
        return out.toByteArray()
    }
}
