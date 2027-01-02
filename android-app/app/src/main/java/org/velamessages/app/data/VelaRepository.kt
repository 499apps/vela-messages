package org.velamessages.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.velamessages.app.BuildConfig
import org.velamessages.app.platform.notifications.VelaNotificationManager
import org.velamessages.app.platform.security.VelaVaultCrypto
import java.util.Calendar
import java.util.Collections
import java.util.UUID

private fun cleanMmsAddress(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty() || trimmed.equals("insert-address-token", ignoreCase = true)) return null
    return trimmed
}

private fun dedupeParticipantsByCanonicalKey(addresses: List<String>): List<String> {
    val seen = LinkedHashSet<String>()
    val result = ArrayList<String>(addresses.size)
    for (raw in addresses) {
        val clean = cleanMmsAddress(raw) ?: continue
        val key = canonicalPhoneMatchKey(clean).ifEmpty { clean.lowercase() }
        if (seen.add(key)) {
            result.add(clean)
        }
    }
    return result
}

/**
 * Resolves the true remote participants for an incoming MMS RetrieveConf PDU or Telephony MMS row.
 *
 * - Deduplicates formatting variants (e.g., `18016617769` vs `8016617769`) via [canonicalPhoneMatchKey].
 * - Strips known local device phone numbers ([ownPhoneNumbers]).
 * - **OMA 1-on-1 MMS fallback:** when `fromAddress` is present and there is at most one other
 *   recipient in `To:`/`Cc:`, that single recipient on an incoming MMS is the local device's own
 *   SIM number — even if the carrier/ROM hides it from `READ_PHONE_NUMBERS` — so collapse to
 *   `listOf(fromAddress)` instead of creating a bogus 2-participant group thread.
 */
fun resolveIncomingMmsParticipants(
    fromAddress: String?,
    recipients: List<String>,
    ownPhoneNumbers: Collection<String> = emptyList()
): List<String> {
    val ownKeys = ownPhoneNumbers
        .map { canonicalPhoneMatchKey(it) }
        .filter { it.isNotEmpty() }
        .toSet()
    val from = cleanMmsAddress(fromAddress)
    val dedupedRecipients = dedupeParticipantsByCanonicalKey(recipients)

    if (from != null) {
        val fromKey = canonicalPhoneMatchKey(from).ifEmpty { from.lowercase() }
        val otherRecipients = dedupedRecipients.filterNot {
            val k = canonicalPhoneMatchKey(it).ifEmpty { it.lowercase() }
            k == fromKey
        }
        // In an incoming 1-on-1 MMS, the single To: header is always the local device's own SIM number.
        if (otherRecipients.size <= 1) {
            return listOf(from)
        }
        val filteredOthers = otherRecipients.filterNot {
            val k = canonicalPhoneMatchKey(it)
            k.isNotEmpty() && k in ownKeys
        }
        return dedupeParticipantsByCanonicalKey(listOf(from) + filteredOthers)
    }

    val stripped = dedupedRecipients.filterNot {
        val k = canonicalPhoneMatchKey(it)
        k.isNotEmpty() && k in ownKeys
    }
    return stripped.ifEmpty { dedupedRecipients.ifEmpty { listOf("MMS") } }
}

/**
 * Infers the local device's own phone number from an incoming 1-on-1 MMS header when there is
 * a valid `fromAddress` and exactly one distinct `To:` recipient different from `fromAddress`.
 */
fun inferOwnPhoneNumberFromIncomingMms(
    fromAddress: String?,
    recipients: List<String>
): String? {
    val from = cleanMmsAddress(fromAddress) ?: return null
    val fromKey = canonicalPhoneMatchKey(from).ifEmpty { from.lowercase() }
    val others = dedupeParticipantsByCanonicalKey(recipients).filterNot {
        val k = canonicalPhoneMatchKey(it).ifEmpty { it.lowercase() }
        k == fromKey
    }
    val candidate = others.singleOrNull() ?: return null
    return candidate.takeIf { canonicalPhoneMatchKey(it).length >= 7 }
}

/**
 * Single source of truth for Vela Messages state.
 * Backed by reactive `StateFlow`s, SQLite WAL persistence ([VelaLocalDatabase]), and
 * `SharedPreferences` for settings, delegating intelligence, spam evaluation, dedup keys,
 * and exports through [VelaCoreBridge] ([RustEngineAdapter]).
 */
class VelaRepository(
    val bridge: VelaCoreBridge = RustEngineAdapter(),
    private val prefs: SharedPreferences? = null,
    seedSampleData: Boolean = true,
    private val localDb: VelaLocalDatabase? = null,
    asyncInit: Boolean = false,
    private val backgroundBootstrap: (() -> Unit)? = null,
    private val onDismissConversationNotification: ((String) -> Unit)? = null
) {
    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()

    private val _messagesByConversation = MutableStateFlow<Map<String, List<Message>>>(emptyMap())
    val messagesByConversation: StateFlow<Map<String, List<Message>>> = _messagesByConversation.asStateFlow()

    private val _folders = MutableStateFlow(SeedData.defaultFolders())
    val folders: StateFlow<List<CustomFolder>> = _folders.asStateFlow()

    private val _customizations = MutableStateFlow<Map<String, ThreadCustomization>>(emptyMap())
    val customizations: StateFlow<Map<String, ThreadCustomization>> = _customizations.asStateFlow()

    private val _otps = MutableStateFlow<List<OtpExtract>>(emptyList())
    val otps: StateFlow<List<OtpExtract>> = _otps.asStateFlow()

    private val _passbookCards = MutableStateFlow<List<PassbookCard>>(emptyList())
    val passbookCards: StateFlow<List<PassbookCard>> = _passbookCards.asStateFlow()

    private val _spamRules = MutableStateFlow(SeedData.presetSpamRules())
    val spamRules: StateFlow<List<SpamRule>> = _spamRules.asStateFlow()

    private val _quarantine = MutableStateFlow<List<QuarantinedItem>>(emptyList())
    val quarantine: StateFlow<List<QuarantinedItem>> = _quarantine.asStateFlow()

    private val _whitelist = MutableStateFlow<Set<String>>(setOf("MERCURY", "GITHUB", "UPSINFO"))
    val whitelist: StateFlow<Set<String>> = _whitelist.asStateFlow()

    private val _scheduledMessages = MutableStateFlow<List<ScheduledMessage>>(emptyList())
    val scheduledMessages: StateFlow<List<ScheduledMessage>> = _scheduledMessages.asStateFlow()

    private val _pendingUndo = MutableStateFlow<Map<String, PendingUndoMessage>>(emptyMap())
    val pendingUndo: StateFlow<Map<String, PendingUndoMessage>> = _pendingUndo.asStateFlow()

    private val _sims = MutableStateFlow(SeedData.defaultSims())
    val sims: StateFlow<List<SimInfo>> = _sims.asStateFlow()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _inboxFilter = MutableStateFlow(loadInboxFilter())
    val inboxFilter: StateFlow<InboxFilterState> = _inboxFilter.asStateFlow()

    private val _lanSyncState = MutableStateFlow(LanSyncState())
    val lanSyncState: StateFlow<LanSyncState> = _lanSyncState.asStateFlow()

    private val _syncProgress = MutableStateFlow(SyncProgress())
    val syncProgress: StateFlow<SyncProgress> = _syncProgress.asStateFlow()

    private val _rcsBridgeState = MutableStateFlow(
        RcsBridgeState(
            apiLevel = 0,
            isSingleRegistrationPermissionGranted = false,
            isSipDelegateSupported = false,
            isSipDelegateRegistered = false,
            statusSummary = "Checking device capability...",
            detailReason = "AndroidSipDelegateBridge has not probed the device yet."
        )
    )
    val rcsBridgeState: StateFlow<RcsBridgeState> = _rcsBridgeState.asStateFlow()

    private val _indexedEntities = MutableStateFlow<List<IndexedEntity>>(emptyList())
    val indexedEntities: StateFlow<List<IndexedEntity>> = _indexedEntities.asStateFlow()

    private val _entitiesByMessageId = MutableStateFlow<Map<String, List<IndexedEntity>>>(emptyMap())
    val entitiesByMessageId: StateFlow<Map<String, List<IndexedEntity>>> = _entitiesByMessageId.asStateFlow()

    private val _entitiesByConversationId = MutableStateFlow<Map<String, List<IndexedEntity>>>(emptyMap())
    val entitiesByConversationId: StateFlow<Map<String, List<IndexedEntity>>> = _entitiesByConversationId.asStateFlow()

    private val _isHydrating = MutableStateFlow(false)
    val isHydrating: StateFlow<Boolean> = _isHydrating.asStateFlow()

    private val _recentEmojis = MutableStateFlow(loadRecentEmojis())
    val recentEmojis: StateFlow<List<String>> = _recentEmojis.asStateFlow()

    private val _cloudBackupTargets = MutableStateFlow<List<CloudBackupTarget>>(emptyList())
    val cloudBackupTargets: StateFlow<List<CloudBackupTarget>> = _cloudBackupTargets.asStateFlow()

    private val _pinnedSnippets = MutableStateFlow<List<PinnedSnippet>>(emptyList())
    val pinnedSnippets: StateFlow<List<PinnedSnippet>> = _pinnedSnippets.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var persistJob: Job? = null

    private val _dedupKeys = mutableSetOf<String>()
    private val _knownOwnPhoneKeys: MutableSet<String> = Collections.synchronizedSet(
        prefs?.getStringSet("known_own_phone_keys", emptySet()).orEmpty().toMutableSet()
    )

    @Volatile
    private var vaultKeyBytes: ByteArray? = null

    private fun vaultPrefs(): SharedPreferences? =
        prefs // fallback sharedprefs only when vaultPrefs param omitted; dedicated helper below

    private val dedicatedVaultPrefs: SharedPreferences? = null

    // Optional vault prefs injected from create(context) so vault salt/verifier never live in vela_settings.xml
    private var externalVaultPrefs: SharedPreferences? = null

    fun attachVaultPrefs(vaultPrefs: SharedPreferences) {
        externalVaultPrefs = vaultPrefs
    }

    private fun activeVaultPrefs(): SharedPreferences? = externalVaultPrefs ?: prefs

    private fun prepareConversationForDisk(conv: Conversation): Conversation =
        if (conv.isVaultLocked) conv.copy(lastMessagePreview = "Locked conversation") else conv

    private fun prepareMessageForDisk(conv: Conversation?, msg: Message): Message {
        if (conv?.isVaultLocked != true) return msg
        if (VelaVaultCrypto.isEncryptedEnvelope(msg.body)) {
            return if (msg.isVaultEncrypted) msg else msg.copy(isVaultEncrypted = true)
        }
        val key = vaultKeyBytes ?: return msg
        return msg.copy(
            body = VelaVaultCrypto.encryptBody(key, msg.id, msg.body),
            isVaultEncrypted = true
        )
    }

    private fun exportDiskSnapshot(): PersistedSnapshot {
        val convs = _conversations.value
        val convMap = convs.associateBy { it.id }
        return PersistedSnapshot(
            conversations = convs.map { prepareConversationForDisk(it) },
            messagesByConversation = _messagesByConversation.value.mapValues { (convId, msgs) ->
                val conv = convMap[convId]
                msgs.map { prepareMessageForDisk(conv, it) }
            },
            folders = _folders.value,
            customizations = _customizations.value,
            spamRules = _spamRules.value,
            whitelist = _whitelist.value,
            scheduledMessages = _scheduledMessages.value,
            cloudTargets = _cloudBackupTargets.value,
            pinnedSnippets = _pinnedSnippets.value
        )
    }

    /**
     * Derives a 256-bit AES-GCM key via PBKDF2-HMAC-SHA256 (600,000 iterations),
     * stores ONLY the random salt + encrypted verifier blob (never the raw passphrase),
     * and unlocks the vault in memory.
     */
    fun configureVaultPassphrase(passphrase: String): Boolean {
        val clean = passphrase.trim()
        if (clean.length < VelaVaultCrypto.MIN_PASSPHRASE_LENGTH) return false
        val salt = VelaVaultCrypto.generateSalt()
        val key = VelaVaultCrypto.deriveKey(clean, salt)
        val verifier = VelaVaultCrypto.createVerifierB64(key)
        vaultKeyBytes?.fill(0)
        vaultKeyBytes = key
        activeVaultPrefs()?.edit()?.apply {
            putString("vault_salt_b64", VelaVaultCrypto.encodeSalt(salt))
            putString("vault_verifier_b64", verifier)
            apply()
        }
        updateSettings { it.copy(vaultPassphraseConfigured = true, vaultUnlocked = true) }
        val lockedIds = _conversations.value.filter { it.isVaultLocked }.map { it.id }.toSet()
        if (lockedIds.isNotEmpty()) {
            persistIncrementalConversations(lockedIds, includeMessages = true)
        }
        return true
    }

    /** Verifies [passphrase] against the stored salt + verifier and unlocks Vault in memory. */
    fun unlockVaultWithPassphrase(passphrase: String): Boolean {
        val clean = passphrase.trim()
        if (clean.isEmpty()) return false
        val vp = activeVaultPrefs() ?: return false
        val saltB64 = vp.getString("vault_salt_b64", null) ?: return false
        val verifierB64 = vp.getString("vault_verifier_b64", null) ?: return false
        val salt = runCatching { VelaVaultCrypto.decodeSalt(saltB64) }.getOrNull() ?: return false
        val derived = VelaVaultCrypto.deriveKey(clean, salt)
        return if (VelaVaultCrypto.verifyKey(derived, verifierB64)) {
            vaultKeyBytes?.fill(0)
            vaultKeyBytes = derived
            val lockedIds = _conversations.value.filter { it.isVaultLocked }.map { it.id }.toSet()
            if (lockedIds.isNotEmpty()) {
                _messagesByConversation.update { map ->
                    map.mapValues { (convId, msgs) ->
                        if (convId !in lockedIds) msgs
                        else msgs.map { m ->
                            if (VelaVaultCrypto.isEncryptedEnvelope(m.body)) {
                                runCatching {
                                    m.copy(
                                        body = VelaVaultCrypto.decryptBody(derived, m.id, m.body),
                                        isVaultEncrypted = false
                                    )
                                }.getOrDefault(m)
                            } else m
                        }
                    }
                }
                _conversations.update { list ->
                    list.map { c ->
                        if (c.id !in lockedIds) c
                        else {
                            val latest = _messagesByConversation.value[c.id]
                                ?.maxByOrNull { it.timestamps.receivedAtMs }
                            if (latest != null) {
                                c.copy(lastMessagePreview = latest.body.ifBlank { "[Attachment]" }.take(120))
                            } else c
                        }
                    }
                }
            }
            updateSettings { it.copy(vaultUnlocked = true) }
            true
        } else {
            derived.fill(0)
            false
        }
    }

    /** Zeroizes the in-memory Vault key immediately and re-locks the UI state. */
    fun lockVault() {
        val activeKey = vaultKeyBytes
        val lockedIds = _conversations.value.filter { it.isVaultLocked }.map { it.id }.toSet()
        if (activeKey != null && lockedIds.isNotEmpty()) {
            _messagesByConversation.update { map ->
                map.mapValues { (convId, msgs) ->
                    if (convId !in lockedIds) msgs
                    else msgs.map { m ->
                        if (VelaVaultCrypto.isEncryptedEnvelope(m.body)) {
                            if (m.isVaultEncrypted) m else m.copy(isVaultEncrypted = true)
                        } else {
                            m.copy(
                                body = VelaVaultCrypto.encryptBody(activeKey, m.id, m.body),
                                isVaultEncrypted = true
                            )
                        }
                    }
                }
            }
            _conversations.update { list ->
                list.map { c ->
                    if (c.id in lockedIds) c.copy(lastMessagePreview = "Locked conversation") else c
                }
            }
        }
        vaultKeyBytes?.fill(0)
        vaultKeyBytes = null
        if (_settings.value.vaultUnlocked) {
            _settings.update { it.copy(vaultUnlocked = false) }
        }
    }

    fun isVaultKeyLoaded(): Boolean = vaultKeyBytes != null

    /** Encrypts a message body for a vault-locked chat if a vault key is loaded in memory. */
    fun encryptVaultBodyIfLocked(messageId: String, body: String): String {
        val key = vaultKeyBytes ?: return body
        return VelaVaultCrypto.encryptBody(key, messageId, body)
    }

    /** Decrypts a vault-encrypted envelope body when the vault key is unlocked in memory. */
    fun decryptVaultBodyIfUnlocked(messageId: String, body: String): String {
        if (!VelaVaultCrypto.isEncryptedEnvelope(body)) return body
        val key = vaultKeyBytes ?: return "[Locked Vault Message]"
        return runCatching { VelaVaultCrypto.decryptBody(key, messageId, body) }
            .getOrDefault("[Unable to Decrypt]")
    }

    init {
        if (asyncInit && (localDb != null || backgroundBootstrap != null)) {
            _isHydrating.value = true
            persistScope.launch {
                try {
                    runCatching { backgroundBootstrap?.invoke() }
                    val loadedFromDb = localDb?.let { db ->
                        runCatching {
                            if (!db.isEmpty()) db.loadSnapshot() else null
                        }.getOrNull()
                    }
                    applyInitialSnapshotOrSeed(loadedFromDb, seedSampleData)
                } finally {
                    _isHydrating.value = false
                }
            }
        } else {
            runCatching { backgroundBootstrap?.invoke() }
            val loadedFromDb = localDb?.let { db ->
                runCatching {
                    if (!db.isEmpty()) db.loadSnapshot() else null
                }.getOrNull()
            }
            applyInitialSnapshotOrSeed(loadedFromDb, seedSampleData)
        }
    }

    private fun applyInitialSnapshotOrSeed(
        loadedFromDb: PersistedSnapshot?,
        seedSampleData: Boolean
    ) {
        if (loadedFromDb != null && (loadedFromDb.conversations.isNotEmpty() || loadedFromDb.cloudTargets.isNotEmpty())) {
            _conversations.value = loadedFromDb.conversations
            _messagesByConversation.value = loadedFromDb.messagesByConversation
            if (loadedFromDb.folders.isNotEmpty()) _folders.value = loadedFromDb.folders
            _customizations.value = loadedFromDb.customizations
            if (loadedFromDb.spamRules.isNotEmpty()) _spamRules.value = loadedFromDb.spamRules
            if (loadedFromDb.whitelist.isNotEmpty()) _whitelist.value = loadedFromDb.whitelist
            _scheduledMessages.value = loadedFromDb.scheduledMessages
            _cloudBackupTargets.value = loadedFromDb.cloudTargets
            _pinnedSnippets.value = loadedFromDb.pinnedSnippets
            loadedFromDb.messagesByConversation.values.flatten().forEach { m ->
                synchronized(_dedupKeys) {
                    _dedupKeys.add(
                        m.dedupKey.ifBlank {
                            bridge.computeDedupKey(
                                m.androidMsgId,
                                normalizeAddress(m.senderAddress),
                                m.timestamps.sentAtMs,
                                m.direction,
                                m.body
                            )
                        }
                    )
                }
            }
            rebuildEntityIndex()
            if (currentOwnPhoneKeys().isNotEmpty()) {
                mergeSelfNumberDuplicateConversations()
            }
            // Auto-migrate existing users who already have stored messages so they are never prompted/re-imported again
            if (loadedFromDb.messagesByConversation.values.any { it.isNotEmpty() } &&
                !_settings.value.initialHistoryImportCompleted
            ) {
                updateSettings {
                    it.copy(
                        initialHistoryImportCompleted = true,
                        initialImportPromptDismissed = true
                    )
                }
            }
        } else if (seedSampleData) {
            val now = System.currentTimeMillis()
            val (convs, msgs, cards) = SeedData.sampleData(now)
            _conversations.value = convs
            _messagesByConversation.value = msgs
            _passbookCards.value = cards
            _quarantine.value = SeedData.sampleQuarantine(now)
            _otps.value = listOf(
                OtpExtract(
                    id = "otp_seed_1",
                    messageId = "m_otp_1",
                    conversationId = "conv_otp",
                    code = "482917",
                    serviceName = "GitHub",
                    senderAddress = "GITHUB",
                    createdAtMs = now - 120_000L,
                    expiresAtMs = now + 8 * 60_000L
                )
            )
            msgs.values.flatten().forEach { m ->
                synchronized(_dedupKeys) {
                    _dedupKeys.add(
                        bridge.computeDedupKey(
                            m.androidMsgId,
                            normalizeAddress(m.senderAddress),
                            m.timestamps.sentAtMs,
                            m.direction,
                            m.body
                        )
                    )
                }
            }
            rebuildEntityIndex()
        }
    }

    // ------------------------------------------------------------------------
    // SIMs & Settings
    // ------------------------------------------------------------------------

    private fun currentOwnPhoneKeys(extra: Collection<String> = emptyList()): Set<String> {
        val keys = LinkedHashSet<String>()
        synchronized(_knownOwnPhoneKeys) {
            keys.addAll(_knownOwnPhoneKeys)
        }
        for (sim in _sims.value) {
            val k = sim.phoneNumber?.let { canonicalPhoneMatchKey(it) }.orEmpty()
            if (k.length >= 7) keys.add(k)
        }
        for (raw in extra) {
            val k = canonicalPhoneMatchKey(raw)
            if (k.length >= 7) keys.add(k)
        }
        return keys
    }

    /** Records a known local SIM phone number and heals any previously split self-number MMS threads. */
    fun recordOwnPhoneNumber(phoneNumber: String?) {
        val k = phoneNumber?.let { canonicalPhoneMatchKey(it) }.orEmpty()
        if (k.length < 7) return
        val added = _knownOwnPhoneKeys.add(k)
        if (added) {
            val snapshot = synchronized(_knownOwnPhoneKeys) { _knownOwnPhoneKeys.toSet() }
            prefs?.edit()?.putStringSet("known_own_phone_keys", snapshot)?.apply()
            if (!_isHydrating.value) {
                mergeSelfNumberDuplicateConversations()
            }
        }
    }

    fun updateSims(activeSims: List<SimInfo>) {
        if (activeSims.isNotEmpty()) {
            _sims.value = activeSims
            var changed = false
            for (sim in activeSims) {
                val k = sim.phoneNumber?.let { canonicalPhoneMatchKey(it) }.orEmpty()
                if (k.length >= 7 && _knownOwnPhoneKeys.add(k)) {
                    changed = true
                }
            }
            if (changed) {
                val snapshot = synchronized(_knownOwnPhoneKeys) { _knownOwnPhoneKeys.toSet() }
                prefs?.edit()?.putStringSet("known_own_phone_keys", snapshot)?.apply()
            }
            if (!_isHydrating.value && currentOwnPhoneKeys().isNotEmpty()) {
                mergeSelfNumberDuplicateConversations()
            }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        persistSettings(updated)
    }

    fun updateRcsBridgeState(state: RcsBridgeState) {
        _rcsBridgeState.value = state
    }

    fun updateLanSyncState(transform: (LanSyncState) -> LanSyncState) {
        _lanSyncState.update(transform)
    }

    fun updateSyncProgress(progress: SyncProgress) {
        _syncProgress.value = progress
    }

    // ------------------------------------------------------------------------
    // Conversations & Filtering
    // ------------------------------------------------------------------------

    fun getOrCreateConversation(
        address: String,
        displayName: String? = null,
        androidThreadId: Long? = null,
        participants: List<String>? = null,
        persist: Boolean = true
    ): Conversation {
        val dedupedParticipants = dedupeParticipantsByCanonicalKey(
            (participants ?: listOf(address))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .ifEmpty { listOf(address.ifBlank { "Unknown" }) }
        ).ifEmpty { listOf(address.trim().ifBlank { "Unknown" }) }
        val ownKeys = currentOwnPhoneKeys()
        val withoutOwn = if (ownKeys.isNotEmpty() && dedupedParticipants.size > 1) {
            dedupedParticipants.filterNot {
                val k = canonicalPhoneMatchKey(it)
                k.isNotEmpty() && k in ownKeys
            }.ifEmpty { dedupedParticipants }
        } else {
            dedupedParticipants
        }
        val rawParticipants = withoutOwn
        val isGroup = rawParticipants.size > 1
        val targetKeys = rawParticipants.map { canonicalPhoneMatchKey(it) }.toSet()

        val existing = _conversations.value.firstOrNull { conv ->
            if (androidThreadId != null && androidThreadId > 0L && conv.androidThreadId == androidThreadId) {
                true
            } else if (!isGroup && !conv.isGroup && conv.participants.any { canonicalPhoneMatchKey(it) in targetKeys }) {
                true
            } else if (isGroup && conv.isGroup && conv.participants.map { canonicalPhoneMatchKey(it) }.toSet() == targetKeys) {
                true
            } else {
                false
            }
        }
        val cleanDisplayName = displayName?.trim()?.takeIf { it.isNotEmpty() }
        if (existing != null) {
            val shouldUpdateName = cleanDisplayName != null && (
                existing.displayName.isNullOrBlank() ||
                    (isDisplayNamePhoneOnly(existing.displayName, existing.participants) &&
                        !isDisplayNamePhoneOnly(cleanDisplayName, existing.participants))
                )
            val shouldUpdateThread = androidThreadId != null && androidThreadId > 0L && existing.androidThreadId == null
            if (shouldUpdateName || shouldUpdateThread) {
                val updated = existing.copy(
                    displayName = if (shouldUpdateName) cleanDisplayName else existing.displayName,
                    androidThreadId = if (shouldUpdateThread) androidThreadId else existing.androidThreadId
                )
                _conversations.update { list -> list.map { if (it.id == existing.id) updated else it } }
                if (persist) persistIncrementalConversations(setOf(updated.id))
                return updated
            }
            return existing
        }

        val newConv = Conversation(
            id = "conv_${UUID.randomUUID().toString().take(8)}",
            androidThreadId = androidThreadId?.takeIf { it > 0L },
            participants = rawParticipants,
            displayName = cleanDisplayName,
            isGroup = isGroup,
            category = InboxCategory.PERSONAL,
            lastMessageAtMs = System.currentTimeMillis()
        )
        _conversations.update { listOf(newConv) + it }
        if (persist) persistIncrementalConversations(setOf(newConv.id))
        return newConv
    }

    private fun isDisplayNamePhoneOnly(displayName: String?, participants: List<String>): Boolean {
        val trimmed = displayName?.trim().orEmpty()
        if (trimmed.isEmpty()) return true
        val nameKey = canonicalPhoneMatchKey(trimmed)
        if (nameKey.isEmpty()) return true
        return trimmed.none { it.isLetter() } &&
            participants.any { canonicalPhoneMatchKey(it) == nameKey }
    }

    /**
     * Automatically heals duplicate conversations that were accidentally split into a
     * 2-participant "group" thread containing `[contact, ownPhoneNumber]` (or formatting duplicates
     * like `["18016617769", "8016617769"]`).
     *
     * Messages from the duplicate thread are merged safely into the matching 1-on-1 (or real group)
     * conversation, preserving contact display name, unread counts, and pinning state. On SQLite,
     * the updated target + reassigned messages are committed FIRST before deleting the duplicate.
     */
    fun mergeSelfNumberDuplicateConversations(extraOwnNumbers: Collection<String> = emptyList()): Int {
        val ownKeys = currentOwnPhoneKeys(extraOwnNumbers)
        if (ownKeys.isEmpty()) return 0

        val currentConvs = _conversations.value.toMutableList()
        val currentMsgs = _messagesByConversation.value.mapValues { it.value.toMutableList() }.toMutableMap()
        val removedConvIds = mutableSetOf<String>()
        val updatedConvIds = mutableSetOf<String>()
        var healedCount = 0

        val candidates = currentConvs.filter { it.deletedAtMs == null && (it.participants.size > 1 || it.isGroup) }
        for (conv in candidates) {
            if (conv.id in removedConvIds) continue
            val deduped = dedupeParticipantsByCanonicalKey(conv.participants)
            val remaining = deduped.filterNot {
                val k = canonicalPhoneMatchKey(it)
                k.isNotEmpty() && k in ownKeys
            }
            if (remaining.isEmpty()) continue
            val changed = remaining.size != conv.participants.size ||
                (remaining.size == 1 && conv.isGroup)
            if (!changed) continue

            val targetIsGroup = remaining.size > 1
            val remainingKeys = remaining.map { canonicalPhoneMatchKey(it) }.filter { it.isNotEmpty() }.toSet()
            if (remainingKeys.isEmpty()) continue

            val targetIdx = currentConvs.indexOfFirst { other ->
                other.id != conv.id &&
                    other.id !in removedConvIds &&
                    other.deletedAtMs == null &&
                    other.isGroup == targetIsGroup &&
                    if (!targetIsGroup) {
                        other.participants.any { canonicalPhoneMatchKey(it) in remainingKeys }
                    } else {
                        other.participants.map { canonicalPhoneMatchKey(it) }.filter { it.isNotEmpty() }.toSet() == remainingKeys
                    }
            }

            if (targetIdx >= 0) {
                val target = currentConvs[targetIdx]
                val targetMessages = currentMsgs[target.id].orEmpty()
                val dupMessages = currentMsgs.remove(conv.id).orEmpty().map { it.copy(conversationId = target.id) }
                val seenIds = HashSet<String>()
                val seenDedup = HashSet<String>()
                val mergedMessages = (targetMessages + dupMessages)
                    .filter { msg ->
                        if (!seenIds.add(msg.id)) return@filter false
                        if (msg.dedupKey.isNotBlank() && !seenDedup.add(msg.dedupKey)) return@filter false
                        true
                    }
                    .sortedWith(compareBy<Message> { it.timestamps.receivedAtMs }.thenBy { it.timestamps.sentAtMs })
                    .toMutableList()
                currentMsgs[target.id] = mergedMessages

                val latest = mergedMessages.lastOrNull()
                val preview = latest?.let { m ->
                    m.body.ifBlank {
                        when {
                            m.attachments.any { it.mimeType.equals("image/gif", ignoreCase = true) } -> "GIF"
                            m.attachments.any { it.mimeType.startsWith("image/") } -> "📷 Photo"
                            m.attachments.any { it.mimeType.startsWith("video/") } -> "🎬 Video"
                            m.attachments.any { it.mimeType.startsWith("audio/") } -> "🎤 Voice note"
                            m.attachments.isNotEmpty() -> "📎 ${m.attachments.first().fileName ?: "Attachment"}"
                            else -> m.transport.label
                        }
                    }
                } ?: target.lastMessagePreview

                val resolvedName = when {
                    !target.displayName.isNullOrBlank() && !isDisplayNamePhoneOnly(target.displayName, target.participants) ->
                        target.displayName
                    !conv.displayName.isNullOrBlank() && !isDisplayNamePhoneOnly(conv.displayName, conv.participants) ->
                        conv.displayName
                    else -> target.displayName ?: conv.displayName
                }
                val mergedNote = listOfNotNull(
                    target.note?.takeIf { it.isNotBlank() },
                    conv.note?.takeIf { it.isNotBlank() && it != target.note }
                ).joinToString("\n").takeIf { it.isNotBlank() }

                currentConvs[targetIdx] = target.copy(
                    displayName = resolvedName,
                    isPinned = target.isPinned || conv.isPinned,
                    unreadCount = target.unreadCount + conv.unreadCount,
                    lastMessageId = latest?.id ?: target.lastMessageId,
                    lastMessagePreview = preview,
                    lastMessageAtMs = maxOf(target.lastMessageAtMs, conv.lastMessageAtMs, latest?.timestamps?.receivedAtMs ?: 0L),
                    lastSimSlot = latest?.simSlot ?: target.lastSimSlot ?: conv.lastSimSlot,
                    lastTransport = latest?.transport ?: target.lastTransport,
                    note = mergedNote
                )
                removedConvIds.add(conv.id)
                updatedConvIds.add(target.id)
                healedCount++
            } else {
                val convIdx = currentConvs.indexOfFirst { it.id == conv.id }
                if (convIdx >= 0) {
                    currentConvs[convIdx] = conv.copy(
                        participants = remaining,
                        isGroup = targetIsGroup
                    )
                    updatedConvIds.add(conv.id)
                    healedCount++
                }
            }
        }

        if (healedCount == 0) return 0

        val finalConvs = currentConvs.filterNot { it.id in removedConvIds }
        _conversations.value = finalConvs
        _messagesByConversation.value = currentMsgs.mapValues { it.value.toList() }
        rebuildEntityIndex()

        val db = localDb
        if (db != null) {
            val diskConvs = finalConvs
                .filter { it.id in updatedConvIds }
                .map { prepareConversationForDisk(it) }
            val convMap = finalConvs.associateBy { it.id }
            val diskMsgs = currentMsgs
                .filterKeys { it in updatedConvIds }
                .mapValues { (convId, list) ->
                    val c = convMap[convId]
                    list.map { prepareMessageForDisk(c, it) }
                }
            val idsToDelete = removedConvIds.toList()
            persistScope.launch {
                runCatching {
                    // Upsert target conversations and reassigned messages FIRST before deleting duplicates
                    db.upsertConversationsAndMessages(diskConvs, diskMsgs)
                    if (idsToDelete.isNotEmpty()) {
                        db.deleteConversationsByIds(idsToDelete)
                    }
                }
            }
        }
        return healedCount
    }

    /**
     * Explicitly updates a conversation's saved display name and persists it to SQLite.
     */
    fun updateConversationDisplayName(conversationId: String, rawName: String?) {
        val cleaned = rawName?.trim()?.takeIf { it.isNotEmpty() }
        var changed = false
        _conversations.update { list ->
            list.map {
                if (it.id == conversationId && it.displayName != cleaned) {
                    changed = true
                    it.copy(displayName = cleaned)
                } else it
            }
        }
        if (changed) {
            persistIncrementalConversations(setOf(conversationId))
        }
    }

    /**
     * Refreshes unnamed or phone-number-only 1:1 conversations from a canonical-phone-key map
     * of device contact display names, persisting any changed conversations to SQLite.
     */
    fun syncContactNamesFromMap(nameByCanonicalKey: Map<String, String>): Int {
        if (nameByCanonicalKey.isEmpty()) return 0
        val updatedIds = mutableSetOf<String>()
        _conversations.update { list ->
            list.map { conv ->
                if (conv.isGroup) return@map conv
                val primary = conv.participants.firstOrNull().orEmpty()
                val key = canonicalPhoneMatchKey(primary)
                if (key.isEmpty()) return@map conv
                val resolved = nameByCanonicalKey[key]?.trim()?.takeIf { it.isNotEmpty() } ?: return@map conv
                val shouldUpdate = conv.displayName.isNullOrBlank() ||
                    (isDisplayNamePhoneOnly(conv.displayName, conv.participants) &&
                        !isDisplayNamePhoneOnly(resolved, conv.participants))
                if (shouldUpdate && conv.displayName != resolved) {
                    updatedIds.add(conv.id)
                    conv.copy(displayName = resolved)
                } else {
                    conv
                }
            }
        }
        if (updatedIds.isNotEmpty()) {
            persistIncrementalConversations(updatedIds)
        }
        return updatedIds.size
    }

    /** Returns true if [key] (e.g., `"sms:123"` or `"mms:456"`) was already imported. */
    fun hasDedupKey(key: String): Boolean = synchronized(_dedupKeys) { key in _dedupKeys }

    /**
     * Flushes conversations and messages to SQLite in a single incremental transaction
     * (without deleting untouched rows or triggering FK cascade wipes).
     */
    fun flushConversationsToDisk(conversationIds: Set<String>? = null) {
        val db = localDb ?: return
        val convs = if (conversationIds == null) {
            _conversations.value
        } else {
            _conversations.value.filter { it.id in conversationIds }
        }
        val convMap = convs.associateBy { it.id }
        val diskConvs = convs.map { prepareConversationForDisk(it) }
        val msgs = if (conversationIds == null) {
            _messagesByConversation.value
        } else {
            _messagesByConversation.value.filterKeys { it in conversationIds }
        }
        val diskMsgs = msgs.mapValues { (convId, list) ->
            val conv = convMap[convId]
            list.map { prepareMessageForDisk(conv, it) }
        }
        if (diskConvs.isEmpty() && diskMsgs.isEmpty()) return
        persistScope.launch {
            runCatching { db.upsertConversationsAndMessages(diskConvs, diskMsgs) }
        }
    }

    /**
     * Batch-imports historical SMS & MMS/RCS-mirrored messages from Android's Telephony provider.
     * - Preserves both INCOMING and OUTGOING directions.
     * - Never spam-quarantines historical messages already present on the device.
     * - Merges 1:1 SMS and MMS/RCS conversations using canonical phone keys and Android thread IDs.
     * - Rebuilds the offline entity index once at the end of the batch (avoids O(N^2) work).
     * - Set [persist] = false during chunked streaming imports and call [flushConversationsToDisk] once per pass.
     */
    fun importHistoricalBatch(
        items: List<HistoricalMessageInput>,
        rebuildIndex: Boolean = true,
        persist: Boolean = true
    ): Pair<Int, Int> {
        if (items.isEmpty()) return 0 to 0

        val convList = _conversations.value.toMutableList()
        val msgMap = _messagesByConversation.value.mapValues { it.value.toMutableList() }.toMutableMap()
        val newOtps = mutableListOf<OtpExtract>()
        val newCards = mutableListOf<PassbookCard>()
        var imported = 0
        var skipped = 0

        val threadIdToIdx = HashMap<Long, Int>(convList.size * 2)
        val singleKeyToIdx = HashMap<String, Int>(convList.size * 2)
        val groupKeysToIdx = HashMap<Set<String>, Int>()

        fun registerConvInMaps(idx: Int, conv: Conversation) {
            conv.androidThreadId?.takeIf { it > 0L }?.let { threadIdToIdx[it] = idx }
            if (conv.isGroup) {
                groupKeysToIdx[conv.participants.map { canonicalPhoneMatchKey(it) }.toSet()] = idx
            } else {
                conv.participants.forEach { p ->
                    val k = canonicalPhoneMatchKey(p)
                    if (k.isNotEmpty()) singleKeyToIdx.putIfAbsent(k, idx)
                }
            }
        }
        convList.forEachIndexed { idx, conv -> registerConvInMaps(idx, conv) }

        fun findOrCreateConv(item: HistoricalMessageInput): Conversation {
            val parts = item.participants.map { it.trim() }.filter { it.isNotEmpty() }
                .ifEmpty { listOf(item.senderAddress.ifBlank { "Unknown" }) }
            val isGroup = parts.size > 1
            val targetKeys = parts.map { canonicalPhoneMatchKey(it) }.toSet()

            val idx = run {
                val tid = item.androidThreadId?.takeIf { it > 0L }
                if (tid != null) {
                    threadIdToIdx[tid]?.let { return@run it }
                }
                if (!isGroup) {
                    for (k in targetKeys) {
                        singleKeyToIdx[k]?.let { return@run it }
                    }
                } else {
                    groupKeysToIdx[targetKeys]?.let { return@run it }
                }
                -1
            }
            if (idx >= 0) {
                val existing = convList[idx]
                val updated = existing.copy(
                    displayName = existing.displayName?.takeIf { it.isNotBlank() } ?: item.displayName,
                    androidThreadId = existing.androidThreadId ?: item.androidThreadId?.takeIf { it > 0L }
                )
                convList[idx] = updated
                registerConvInMaps(idx, updated)
                return updated
            }
            val created = Conversation(
                id = "conv_${UUID.randomUUID().toString().take(8)}",
                androidThreadId = item.androidThreadId?.takeIf { it > 0L },
                participants = parts,
                displayName = item.displayName,
                isGroup = isGroup,
                category = InboxCategory.PERSONAL,
                lastMessageAtMs = item.receivedAtMs
            )
            val newIdx = convList.size
            convList.add(created)
            registerConvInMaps(newIdx, created)
            return created
        }

        val touchedConvIds = mutableSetOf<String>()

        for (item in items) {
            val prefix = if (item.transport == MessageTransport.MMS) "mms" else "sms"
            val dedup = if (item.androidMsgId > 0L) {
                "$prefix:${item.androidMsgId}"
            } else {
                bridge.computeDedupKey(
                    null,
                    canonicalPhoneMatchKey(item.senderAddress),
                    item.sentAtMs,
                    item.direction,
                    item.body
                )
            }
            if (!synchronized(_dedupKeys) { _dedupKeys.add(dedup) }) {
                skipped++
                continue
            }

            val conv = findOrCreateConv(item)
            val msgId = "${prefix}_${item.androidMsgId}_${UUID.randomUUID().toString().take(6)}"
            val attachments = item.attachments.map { it.copy(messageId = msgId) }
            val msg = Message(
                id = msgId,
                conversationId = conv.id,
                androidMsgId = item.androidMsgId.takeIf { it > 0L },
                senderAddress = if (item.direction == MessageDirection.OUTGOING) "Me" else item.senderAddress,
                recipientAddresses = if (item.direction == MessageDirection.OUTGOING) conv.participants else emptyList(),
                body = item.body,
                direction = item.direction,
                status = if (item.direction == MessageDirection.OUTGOING) MessageStatus.SENT else MessageStatus.DELIVERED,
                transport = item.transport,
                timestamps = TimestampInfo(sentAtMs = item.sentAtMs, receivedAtMs = item.receivedAtMs),
                simSubscriptionId = item.simSubscriptionId,
                simSlot = item.simSlot,
                isRead = item.isRead,
                dedupKey = dedup,
                attachments = attachments
            )

            msgMap.getOrPut(conv.id) { mutableListOf() }.add(msg)
            touchedConvIds.add(conv.id)
            imported++

            if (item.direction == MessageDirection.INCOMING && item.body.isNotBlank() &&
                parseFallbackReaction(item.body) == null
            ) {
                bridge.extractOtp(item.senderAddress, item.body, msgId, conv.id)?.let { newOtps.add(it) }
                bridge.extractPassbookCard(item.senderAddress, item.body, msgId, conv.id, item.sentAtMs)?.let { newCards.add(it) }
            }
        }

        if (imported == 0) {
            return 0 to skipped
        }

        for (convId in touchedConvIds) {
            val reconciled = reconcileConversationReactions(msgMap[convId].orEmpty())
            val msgs = reconciled.messages
            msgMap[convId] = msgs.toMutableList()
            if (msgs.isEmpty()) continue
            val latest = msgs.last()
            val unread = msgs.count { !it.isRead && it.direction == MessageDirection.INCOMING }
            val cIdx = convList.indexOfFirst { it.id == convId }
            if (cIdx >= 0) {
                val conv = convList[cIdx]
                val latestPreview = latest.body.ifBlank {
                    when {
                        latest.attachments.any { it.mimeType.startsWith("image/") } -> "📷 Photo"
                        latest.attachments.any { it.mimeType.startsWith("video/") } -> "🎬 Video"
                        latest.attachments.isNotEmpty() -> "📎 ${latest.attachments.first().fileName ?: "Attachment"}"
                        else -> ""
                    }
                }
                val folded = reconciled.latestFoldedEvent
                val foldedIsNewest = folded != null && folded.receivedAtMs >= latest.timestamps.receivedAtMs
                val preview = if (foldedIsNewest && !folded!!.isRemoval) {
                    folded.targetPreview
                } else {
                    latestPreview
                }
                val lastAtMs = if (foldedIsNewest) {
                    maxOf(conv.lastMessageAtMs, folded!!.receivedAtMs)
                } else {
                    latest.timestamps.receivedAtMs
                }
                val category = if (conv.categoryManualOverride || conv.isGroup) {
                    conv.category
                } else {
                    val sampleIncoming = msgs.lastOrNull { it.direction == MessageDirection.INCOMING }
                    if (sampleIncoming != null) {
                        bridge.classifyCategory(sampleIncoming.senderAddress, sampleIncoming.body)
                    } else conv.category
                }
                convList[cIdx] = conv.copy(
                    category = category,
                    unreadCount = unread,
                    lastMessageId = latest.id,
                    lastMessagePreview = preview,
                    lastMessageAtMs = lastAtMs,
                    lastSimSlot = latest.simSlot ?: conv.lastSimSlot,
                    lastTransport = latest.transport,
                    deletedAtMs = null
                )
            }
        }

        _conversations.value = convList
        _messagesByConversation.value = msgMap.mapValues { it.value.toList() }
        if (newOtps.isNotEmpty()) _otps.update { (newOtps + it).distinctBy { o -> o.messageId } }
        if (newCards.isNotEmpty()) _passbookCards.update { (newCards + it).distinctBy { c -> passbookDedupKey(c) } }
        if (rebuildIndex) {
            rebuildEntityIndex()
        }
        if (persist) {
            persistIncrementalConversations(touchedConvIds, includeMessages = true)
        }
        return imported to skipped
    }

    fun filterConversations(
        category: InboxCategory? = null,
        folderId: String? = null,
        includeArchived: Boolean = false,
        unreadOnly: Boolean = false
    ): List<Conversation> {
        return _conversations.value
            .filter { it.deletedAtMs == null }
            .filter { if (includeArchived) true else !it.isArchived }
            .filter { it.category != InboxCategory.SPAM }
            .filter { if (unreadOnly) it.unreadCount > 0 else true }
            .filter { conv ->
                when {
                    folderId != null -> conv.folderIds.contains(folderId)
                    category != null -> conv.category == category
                    else -> true
                }
            }
            .sortedWith(
                compareByDescending<Conversation> { it.isPinned }
                    .thenBy { it.pinOrder ?: Long.MAX_VALUE }
                    .thenByDescending { it.lastMessageAtMs }
            )
    }

    fun applySwipeAction(conversationId: String, action: SwipeAction) {
        when (action) {
            SwipeAction.NONE -> Unit
            SwipeAction.ARCHIVE -> {
                var archivedNow = false
                _conversations.update { list ->
                    list.map {
                        if (it.id == conversationId) {
                            val next = !it.isArchived
                            archivedNow = next
                            it.copy(isArchived = next)
                        } else it
                    }
                }
                if (archivedNow) {
                    onDismissConversationNotification?.invoke(conversationId)
                }
                persistIncrementalConversations(setOf(conversationId))
            }
            SwipeAction.DELETE -> softDeleteConversation(conversationId)
            SwipeAction.MARK_READ_UNREAD -> {
                var markedReadNow = false
                _conversations.update { list ->
                    list.map {
                        if (it.id == conversationId) {
                            val nextUnread = if (it.unreadCount > 0) 0 else 1
                            markedReadNow = nextUnread == 0
                            it.copy(unreadCount = nextUnread)
                        } else it
                    }
                }
                if (markedReadNow) {
                    onDismissConversationNotification?.invoke(conversationId)
                }
                persistIncrementalConversations(setOf(conversationId))
            }
            SwipeAction.PIN_TOGGLE -> togglePin(conversationId)
            SwipeAction.MUTE_TOGGLE -> {
                _conversations.update { list ->
                    list.map { if (it.id == conversationId) it.copy(isMuted = !it.isMuted) else it }
                }
                persistIncrementalConversations(setOf(conversationId))
            }
            SwipeAction.MOVE_TO_VAULT -> {
                var nowLocked: Boolean? = null
                _conversations.update { list ->
                    list.map {
                        if (it.id == conversationId) {
                            val next = !it.isVaultLocked
                            nowLocked = next
                            it.copy(isVaultLocked = next)
                        } else it
                    }
                }
                if (nowLocked == true) {
                    removeEntitiesForConversations(setOf(conversationId))
                    persistIncrementalConversations(setOf(conversationId), includeMessages = true)
                } else if (nowLocked == false) {
                    val key = vaultKeyBytes
                    if (key != null) {
                        _messagesByConversation.update { map ->
                            val msgs = map[conversationId] ?: return@update map
                            map + (conversationId to msgs.map { m ->
                                if (VelaVaultCrypto.isEncryptedEnvelope(m.body)) {
                                    runCatching {
                                        m.copy(
                                            body = VelaVaultCrypto.decryptBody(key, m.id, m.body),
                                            isVaultEncrypted = false
                                        )
                                    }.getOrDefault(m)
                                } else m.copy(isVaultEncrypted = false)
                            })
                        }
                        val latest = _messagesByConversation.value[conversationId]
                            ?.maxByOrNull { it.timestamps.receivedAtMs }
                        if (latest != null) {
                            _conversations.update { list ->
                                list.map { c ->
                                    if (c.id == conversationId) {
                                        c.copy(lastMessagePreview = latest.body.ifBlank { "[Attachment]" }.take(120))
                                    } else c
                                }
                            }
                        }
                    }
                    persistIncrementalConversations(setOf(conversationId), includeMessages = true)
                    rebuildEntityIndex()
                }
            }
            SwipeAction.CALL -> Unit // Handled by UI layer launching ACTION_DIAL
        }
    }

    fun togglePin(conversationId: String) {
        _conversations.update { list ->
            val maxOrder = list.mapNotNull { it.pinOrder }.maxOrNull() ?: 0L
            list.map {
                if (it.id == conversationId) {
                    if (it.isPinned) it.copy(isPinned = false, pinOrder = null)
                    else it.copy(isPinned = true, pinOrder = maxOrder + 1L)
                } else it
            }
        }
        persistIncrementalConversations(setOf(conversationId))
    }

    fun markConversationRead(conversationId: String) {
        _conversations.update { list ->
            list.map { if (it.id == conversationId) it.copy(unreadCount = 0) else it }
        }
        _messagesByConversation.update { map ->
            val msgs = map[conversationId] ?: return@update map
            map + (conversationId to msgs.map { it.copy(isRead = true) })
        }
        onDismissConversationNotification?.invoke(conversationId)
        persistIncrementalConversations(setOf(conversationId), includeMessages = true)
    }

    fun setConversationNote(conversationId: String, rawNote: String?) {
        val cleaned = rawNote?.trim()?.takeIf { it.isNotEmpty() }
        _conversations.update { list ->
            list.map { if (it.id == conversationId) it.copy(note = cleaned) else it }
        }
        persistIncrementalConversations(setOf(conversationId))
    }

    fun setMessageNote(conversationId: String, messageId: String, rawNote: String?) {
        val cleaned = rawNote?.trim()?.takeIf { it.isNotEmpty() }
        _messagesByConversation.update { map ->
            val msgs = map[conversationId] ?: return@update map
            map + (conversationId to msgs.map { if (it.id == messageId) it.copy(note = cleaned) else it })
        }
        persistIncrementalConversations(setOf(conversationId), includeMessages = true)
    }

    fun softDeleteConversation(conversationId: String) {
        val now = System.currentTimeMillis()
        _conversations.update { list ->
            list.map { if (it.id == conversationId) it.copy(deletedAtMs = now, isPinned = false) else it }
        }
        removeEntitiesForConversations(setOf(conversationId))
        onDismissConversationNotification?.invoke(conversationId)
        persistIncrementalConversations(setOf(conversationId))
    }

    fun restoreConversation(conversationId: String) {
        _conversations.update { list ->
            list.map { if (it.id == conversationId) it.copy(deletedAtMs = null) else it }
        }
        rebuildEntityIndex()
        persistIncrementalConversations(setOf(conversationId))
    }

    fun emptyTrash() {
        val trashedIds = _conversations.value.filter { it.deletedAtMs != null }.map { it.id }.toSet()
        _conversations.update { list -> list.filter { it.deletedAtMs == null } }
        _messagesByConversation.update { map -> map.filterKeys { it !in trashedIds } }
        removeEntitiesForConversations(trashedIds)
        persistDeleteConversations(trashedIds)
    }

    fun purgeExpiredTrashAndOtps(nowMs: Long = System.currentTimeMillis()) {
        val thirtyDaysMs = 30L * 24L * 3600L * 1000L
        val expiredConvIds = _conversations.value
            .filter { it.deletedAtMs != null && nowMs - it.deletedAtMs > thirtyDaysMs }
            .map { it.id }
            .toSet()
        if (expiredConvIds.isNotEmpty()) {
            _conversations.update { list -> list.filter { it.id !in expiredConvIds } }
            _messagesByConversation.update { map -> map.filterKeys { it !in expiredConvIds } }
        }

        val otpTtlMs = _settings.value.otpAutoDeleteHours.toLong() * 3600L * 1000L
        if (otpTtlMs > 0L) {
            val expiredOtpMsgIds = _otps.value
                .filter { nowMs - it.createdAtMs > otpTtlMs }
                .map { it.messageId }
                .toSet()
            if (expiredOtpMsgIds.isNotEmpty()) {
                _otps.update { list -> list.filter { it.messageId !in expiredOtpMsgIds } }
                _messagesByConversation.update { map ->
                    map.mapValues { (_, msgs) -> msgs.filter { it.id !in expiredOtpMsgIds } }
                }
            }
        }
    }

    fun updateDraft(conversationId: String, draft: String) {
        val normalized = draft.ifEmpty { null }
        val existing = _conversations.value.firstOrNull { it.id == conversationId } ?: return
        if (existing.draftText == normalized) return
        _conversations.update { list ->
            list.map { if (it.id == conversationId) it.copy(draftText = normalized) else it }
        }
        persistIncrementalConversations(setOf(conversationId))
    }

    fun updateContactTag(conversationId: String, tag: String?) {
        _conversations.update { list ->
            list.map { if (it.id == conversationId) it.copy(contactTag = tag?.takeIf(String::isNotBlank)) else it }
        }
        persistIncrementalConversations(setOf(conversationId))
    }

    fun assignFolder(conversationId: String, folderId: String, assign: Boolean) {
        _conversations.update { list ->
            list.map { conv ->
                if (conv.id != conversationId) conv
                else {
                    val updated = if (assign) (conv.folderIds + folderId).distinct()
                    else conv.folderIds.filter { it != folderId }
                    conv.copy(folderIds = updated)
                }
            }
        }
        persistIncrementalConversations(setOf(conversationId))
    }

    fun createFolder(name: String, colorArgb: Long = 0xFF38BDF8L): CustomFolder {
        val folder = CustomFolder(
            name = name.trim(),
            colorArgb = colorArgb,
            sortOrder = _folders.value.size
        )
        _folders.update { it + folder }
        localDb?.let { db ->
            val snapshot = _folders.value
            persistScope.launch { runCatching { db.saveFolders(snapshot) } }
        }
        return folder
    }

    fun updateThreadCustomization(customization: ThreadCustomization) {
        _customizations.update { it + (customization.conversationId to customization) }
        localDb?.let { db ->
            persistScope.launch { runCatching { db.saveCustomization(customization) } }
        }
    }

    fun customizationFor(conversationId: String): ThreadCustomization =
        _customizations.value[conversationId] ?: ThreadCustomization(conversationId)

    // ------------------------------------------------------------------------
    // Incoming & Outgoing Messages
    // ------------------------------------------------------------------------

    /**
     * Inserts an incoming SMS/MMS/RCS message while preserving true origin `sentAtMs` separately
     * from device arrival `receivedAtMs`, deduplicating, evaluating spam rules, extracting OTPs,
     * and generating offline Passbook cards.
     *
     * @return Pair(savedMessage, optionalOtpExtract) or null if deduplicated or quarantined.
     */
    fun onIncomingSms(
        senderAddress: String,
        body: String,
        sentAtMs: Long,
        receivedAtMs: Long,
        simSubscriptionId: Int?,
        simSlot: Int?,
        androidMsgId: Long? = null,
        transport: MessageTransport = MessageTransport.SMS,
        isRead: Boolean = false,
        displayName: String? = null
    ): Pair<Message, OtpExtract?>? {
        val dedup = bridge.computeDedupKey(
            androidMsgId,
            normalizeAddress(senderAddress),
            sentAtMs,
            MessageDirection.INCOMING,
            body
        )
        if (!synchronized(_dedupKeys) { _dedupKeys.add(dedup) }) {
            return null
        }

        val conv = getOrCreateConversation(senderAddress, displayName = displayName, persist = false)
        val msg = Message(
            conversationId = conv.id,
            androidMsgId = androidMsgId,
            senderAddress = senderAddress,
            body = body,
            direction = MessageDirection.INCOMING,
            status = MessageStatus.DELIVERED,
            transport = transport,
            timestamps = TimestampInfo(sentAtMs = sentAtMs, receivedAtMs = receivedAtMs),
            simSubscriptionId = simSubscriptionId,
            simSlot = simSlot,
            isRead = isRead,
            dedupKey = dedup
        )

        val verdict = bridge.evaluateSpam(senderAddress, body, _spamRules.value, _whitelist.value)
        if (verdict.isSpam) {
            _quarantine.update { listOf(QuarantinedItem(msg, verdict)) + it }
            return null
        }

        val parsedReaction = parseFallbackReaction(body)
        if (parsedReaction != null) {
            val current = _messagesByConversation.value[conv.id].orEmpty()
                .sortedWith(compareBy<Message> { it.timestamps.receivedAtMs }.thenBy { it.timestamps.sentAtMs })
            val targetIdx = findReactionTargetIndex(current, parsedReaction)
            if (targetIdx >= 0) {
                val updatedTarget = applyParsedReactionToMessage(
                    target = current[targetIdx],
                    parsed = parsedReaction,
                    sender = senderAddress,
                    createdAtMs = sentAtMs
                )
                val updatedList = current.toMutableList().apply { set(targetIdx, updatedTarget) }
                _messagesByConversation.update { map -> map + (conv.id to updatedList) }
                _conversations.update { list ->
                    list.map {
                        if (it.id == conv.id) {
                            it.copy(
                                unreadCount = if (isRead || parsedReaction.isRemoval) it.unreadCount else it.unreadCount + 1,
                                lastMessagePreview = if (!parsedReaction.isRemoval) {
                                    formatReactionPreview(parsedReaction.emoji, updatedTarget)
                                } else {
                                    it.lastMessagePreview
                                },
                                lastMessageAtMs = maxOf(it.lastMessageAtMs, receivedAtMs),
                                lastSimSlot = simSlot ?: it.lastSimSlot,
                                lastTransport = transport,
                                deletedAtMs = null
                            )
                        } else it
                    }
                }
                return Pair(updatedTarget, null)
            }
        }

        val detectedCategory = if (conv.categoryManualOverride) {
            conv.category
        } else {
            bridge.classifyCategory(senderAddress, body)
        }

        _messagesByConversation.update { map ->
            val current = map[conv.id].orEmpty()
            map + (conv.id to (current + msg).sortedBy { it.timestamps.receivedAtMs })
        }

        _conversations.update { list ->
            list.map {
                if (it.id == conv.id) {
                    it.copy(
                        category = detectedCategory,
                        unreadCount = if (isRead) it.unreadCount else it.unreadCount + 1,
                        lastMessageId = msg.id,
                        lastMessagePreview = body,
                        lastMessageAtMs = maxOf(it.lastMessageAtMs, receivedAtMs),
                        lastSimSlot = simSlot ?: it.lastSimSlot,
                        lastTransport = transport,
                        deletedAtMs = null
                    )
                } else it
            }
        }

        val otp = bridge.extractOtp(senderAddress, body, msg.id, conv.id)
        if (otp != null) {
            _otps.update { listOf(otp) + it }
        }

        val card = bridge.extractPassbookCard(senderAddress, body, msg.id, conv.id, sentAtMs)
        if (card != null) {
            _passbookCards.update { (listOf(card) + it).distinctBy { c -> passbookDedupKey(c) } }
        }

        indexMessageIncremental(msg, conv.title)
        persistIncrementalSingleMessage(conv.id, msg)
        return Pair(msg, otp)
    }

    fun queueOutgoingMessage(
        conversationId: String,
        body: String,
        sim: SimInfo?,
        transport: MessageTransport,
        pendingUndo: Boolean,
        attachments: List<Attachment> = emptyList(),
        replyToMessageId: String? = null
    ): Message {
        val conv = _conversations.value.first { it.id == conversationId }
        val now = System.currentTimeMillis()
        val msg = Message(
            conversationId = conversationId,
            senderAddress = "Me",
            recipientAddresses = conv.participants,
            body = body,
            direction = MessageDirection.OUTGOING,
            status = if (pendingUndo) MessageStatus.PENDING_DELAY else MessageStatus.SENDING,
            transport = transport,
            timestamps = TimestampInfo(sentAtMs = now, receivedAtMs = now),
            simSubscriptionId = sim?.subscriptionId,
            simSlot = sim?.slotIndex,
            isRead = true,
            replyToMessageId = replyToMessageId,
            attachments = attachments
        )

        _messagesByConversation.update { map ->
            map + (conversationId to (map[conversationId].orEmpty() + msg))
        }
        _conversations.update { list ->
            list.map {
                if (it.id == conversationId) {
                    it.copy(
                        lastMessageId = msg.id,
                        lastMessagePreview = body,
                        lastMessageAtMs = now,
                        lastSimSlot = sim?.slotIndex ?: it.lastSimSlot,
                        lastTransport = transport,
                        draftText = null
                    )
                } else it
            }
        }
        indexMessageIncremental(msg, conv.title)
        persistIncrementalSingleMessage(conversationId, msg)
        return msg
    }

    fun updateMessageStatus(messageId: String, status: MessageStatus, error: String? = null) {
        _messagesByConversation.update { map ->
            map.mapValues { (_, list) ->
                list.map { m ->
                    if (m.id == messageId) m.copy(status = status, errorMessage = error) else m
                }
            }
        }
    }

    fun cancelPendingMessage(messageId: String) {
        _pendingUndo.update { it - messageId }
        _messagesByConversation.update { map ->
            map.mapValues { (_, list) -> list.filter { it.id != messageId } }
        }
        removeEntitiesForMessages(setOf(messageId))
        persistDeleteMessages(setOf(messageId))
    }

    fun setPendingUndo(info: PendingUndoMessage?) {
        if (info == null) return
        _pendingUndo.update { it + (info.messageId to info) }
    }

    fun clearPendingUndo(messageId: String) {
        _pendingUndo.update { it - messageId }
    }

    fun addReaction(conversationId: String, messageId: String, emoji: String, sender: String = "Me") {
        _messagesByConversation.update { map ->
            val msgs = map[conversationId] ?: return@update map
            val updated = msgs.map { m ->
                if (m.id != messageId) m
                else {
                    val existing = m.reactions.firstOrNull { it.sender == sender && it.emoji == emoji }
                    val newReactions = if (existing != null) {
                        m.reactions.filter { it.id != existing.id }
                    } else {
                        m.reactions + Reaction(
                            messageId = messageId,
                            emoji = emoji,
                            sender = sender,
                            source = ReactionSource.RCS_UP27
                        )
                    }
                    m.copy(reactions = newReactions)
                }
            }
            map + (conversationId to updated)
        }
        val added = _messagesByConversation.value[conversationId]
            ?.firstOrNull { it.id == messageId }
            ?.reactions
            ?.any { it.sender == sender && it.emoji == emoji } == true
        if (added && sender.equals("Me", ignoreCase = true)) {
            recordRecentEmoji(emoji)
        }
        _messagesByConversation.value[conversationId]
            ?.firstOrNull { it.id == messageId }
            ?.let { updatedMsg -> persistIncrementalSingleMessage(conversationId, updatedMsg, includeConv = false) }
    }

    fun recordRecentEmoji(emoji: String) {
        val clean = emoji.trim()
        if (clean.isEmpty()) return
        val updated = (listOf(clean) + _recentEmojis.value.filterNot { it == clean }).take(32)
        _recentEmojis.value = updated
        prefs?.edit()?.putString("recent_emojis", updated.joinToString("\u001F"))?.apply()
    }

    fun buildFallbackReactionText(emoji: String, target: Message, isRemoval: Boolean = false): String {
        val cleanBody = target.body.trim()
        val label = when {
            cleanBody.isNotEmpty() && !cleanBody.equals("[Attachment]", ignoreCase = true) ->
                "\"${cleanBody.take(60)}\""
            target.attachments.any { it.mimeType.startsWith("image/") } -> "an image"
            target.attachments.any { it.mimeType.startsWith("video/") } -> "a video"
            target.attachments.any { it.mimeType.startsWith("audio/") } -> "an audio message"
            else -> "an attachment"
        }
        return if (isRemoval) "Removed $emoji from $label" else "$emoji to $label"
    }

    fun toggleStarMessage(conversationId: String, messageId: String): Boolean {
        var nowStarred = false
        _messagesByConversation.update { map ->
            val msgs = map[conversationId] ?: return@update map
            val updated = msgs.map { m ->
                if (m.id == messageId) {
                    nowStarred = !m.isStarred
                    m.copy(isStarred = nowStarred)
                } else m
            }
            map + (conversationId to updated)
        }
        _messagesByConversation.value[conversationId]
            ?.firstOrNull { it.id == messageId }
            ?.let { updatedMsg -> persistIncrementalSingleMessage(conversationId, updatedMsg, includeConv = false) }
        return nowStarred
    }

    fun bulkStarMessages(conversationId: String, messageIds: Set<String>, starred: Boolean) {
        if (messageIds.isEmpty()) return
        _messagesByConversation.update { map ->
            val msgs = map[conversationId] ?: return@update map
            map + (conversationId to msgs.map { m -> if (m.id in messageIds) m.copy(isStarred = starred) else m })
        }
        val updatedMsgs = _messagesByConversation.value[conversationId]
            ?.filter { it.id in messageIds }
            .orEmpty()
        if (updatedMsgs.isNotEmpty()) {
            val conv = _conversations.value.firstOrNull { it.id == conversationId }
            val diskMsgs = updatedMsgs.map { prepareMessageForDisk(conv, it) }
            localDb?.let { db ->
                persistScope.launch { runCatching { db.upsertMessages(conversationId, diskMsgs) } }
            }
        }
    }

    fun bulkDeleteMessages(conversationId: String, messageIds: Set<String>) {
        if (messageIds.isEmpty()) return
        _messagesByConversation.update { map ->
            val msgs = map[conversationId].orEmpty().filterNot { it.id in messageIds }
            map + (conversationId to msgs)
        }
        removeEntitiesForMessages(messageIds)
        persistDeleteMessages(messageIds)
    }

    fun bulkApplyConversations(conversationIds: Set<String>, action: SwipeAction) {
        conversationIds.forEach { applySwipeAction(it, action) }
    }

    fun starredMessages(): List<Pair<Conversation, Message>> {
        val convMap = _conversations.value.associateBy { it.id }
        val results = mutableListOf<Pair<Conversation, Message>>()
        for ((convId, msgs) in _messagesByConversation.value) {
            val conv = convMap[convId] ?: continue
            if (conv.deletedAtMs != null) continue
            for (m in msgs) {
                if (m.isStarred) results.add(conv to m)
            }
        }
        return results.sortedByDescending { it.second.timestamps.receivedAtMs }
    }

    fun forwardMessage(sourceMessage: Message, targetConversationId: String, sim: SimInfo?): Message {
        val copiedAtts = sourceMessage.attachments.map { att ->
            att.copy(id = UUID.randomUUID().toString(), messageId = "pending")
        }
        return queueOutgoingMessage(
            conversationId = targetConversationId,
            body = sourceMessage.body,
            sim = sim,
            transport = if (copiedAtts.isNotEmpty()) MessageTransport.MMS else MessageTransport.SMS,
            pendingUndo = false,
            attachments = copiedAtts
        )
    }

    fun onIncomingMms(
        senderAddress: String,
        participants: List<String>,
        displayName: String?,
        body: String,
        attachments: List<Attachment>,
        sentAtMs: Long,
        receivedAtMs: Long,
        simSubscriptionId: Int?,
        simSlot: Int?,
        isRead: Boolean = false
    ): Message {
        val ownNums = currentOwnPhoneKeys()
        val cleanParts = resolveIncomingMmsParticipants(
            fromAddress = senderAddress,
            recipients = participants,
            ownPhoneNumbers = ownNums
        )
        val conv = getOrCreateConversation(
            address = senderAddress,
            displayName = displayName,
            participants = cleanParts,
            persist = false
        )
        val msgId = "mms_${UUID.randomUUID().toString().take(8)}"
        val boundAtts = attachments.map { it.copy(messageId = msgId) }
        val msg = Message(
            id = msgId,
            conversationId = conv.id,
            senderAddress = senderAddress,
            body = body,
            direction = MessageDirection.INCOMING,
            status = MessageStatus.DELIVERED,
            transport = MessageTransport.MMS,
            timestamps = TimestampInfo(sentAtMs = sentAtMs, receivedAtMs = receivedAtMs),
            simSubscriptionId = simSubscriptionId,
            simSlot = simSlot,
            isRead = isRead,
            attachments = boundAtts
        )
        _messagesByConversation.update { map ->
            val current = map[conv.id].orEmpty()
            map + (conv.id to (current + msg).sortedBy { it.timestamps.receivedAtMs })
        }
        val preview = body.ifBlank {
            when {
                boundAtts.any { it.mimeType.equals("image/gif", ignoreCase = true) } -> "GIF"
                boundAtts.any { it.mimeType.startsWith("image/") } -> "📷 Photo"
                boundAtts.any { it.mimeType.startsWith("video/") } -> "🎬 Video"
                boundAtts.any { it.mimeType.startsWith("audio/") } -> "🎤 Voice note"
                boundAtts.isNotEmpty() -> "📎 ${boundAtts.first().fileName ?: "Attachment"}"
                else -> "MMS"
            }
        }
        _conversations.update { list ->
            list.map {
                if (it.id == conv.id) {
                    it.copy(
                        unreadCount = if (isRead) it.unreadCount else it.unreadCount + 1,
                        lastMessageId = msg.id,
                        lastMessagePreview = preview,
                        lastMessageAtMs = maxOf(it.lastMessageAtMs, receivedAtMs),
                        lastSimSlot = simSlot ?: it.lastSimSlot,
                        lastTransport = MessageTransport.MMS,
                        deletedAtMs = null
                    )
                } else it
            }
        }
        indexMessageIncremental(msg, conv.title)
        persistIncrementalSingleMessage(conv.id, msg)
        return msg
    }

    fun upsertCloudBackupTarget(target: CloudBackupTarget) {
        _cloudBackupTargets.update { list ->
            list.filterNot { it.provider == target.provider } + target
        }
        localDb?.let { db ->
            persistScope.launch { runCatching { db.saveCloudTargets(_cloudBackupTargets.value) } }
        }
    }

    fun removeCloudBackupTarget(provider: CloudBackupProvider) {
        _cloudBackupTargets.update { list -> list.filterNot { it.provider == provider } }
        localDb?.let { db ->
            persistScope.launch { runCatching { db.saveCloudTargets(_cloudBackupTargets.value) } }
        }
    }

    /** Creates or updates a user-saved reusable pinned message snippet. */
    fun savePinnedSnippet(title: String, body: String, existingId: String? = null): PinnedSnippet {
        val now = System.currentTimeMillis()
        val cleanTitle = title.trim().ifBlank { body.trim().take(28) }.ifBlank { "Snippet" }
        val cleanBody = body.trim()
        val existing = existingId?.let { id -> _pinnedSnippets.value.firstOrNull { it.id == id } }
        val saved = if (existing != null) {
            existing.copy(title = cleanTitle, body = cleanBody, updatedAtMs = now)
        } else {
            PinnedSnippet(
                title = cleanTitle,
                body = cleanBody,
                createdAtMs = now,
                updatedAtMs = now,
                useCount = 0
            )
        }
        _pinnedSnippets.update { list ->
            val next = if (existing != null) {
                list.map { if (it.id == existing.id) saved else it }
            } else {
                listOf(saved) + list
            }
            next.sortedWith(compareByDescending<PinnedSnippet> { it.useCount }.thenByDescending { it.updatedAtMs })
        }
        localDb?.let { db ->
            val snapshot = _pinnedSnippets.value
            persistScope.launch { runCatching { db.savePinnedSnippets(snapshot) } }
        }
        return saved
    }

    /** Deletes a saved pinned snippet by [id]. */
    fun deletePinnedSnippet(id: String) {
        _pinnedSnippets.update { list -> list.filterNot { it.id == id } }
        localDb?.let { db ->
            val snapshot = _pinnedSnippets.value
            persistScope.launch { runCatching { db.savePinnedSnippets(snapshot) } }
        }
    }

    /** Increments usage counter for [id] so frequently reused snippets float to the top. */
    fun markPinnedSnippetUsed(id: String) {
        val now = System.currentTimeMillis()
        _pinnedSnippets.update { list ->
            list.map { if (it.id == id) it.copy(useCount = it.useCount + 1, updatedAtMs = now) else it }
                .sortedWith(compareByDescending<PinnedSnippet> { it.useCount }.thenByDescending { it.updatedAtMs })
        }
        localDb?.let { db ->
            val snapshot = _pinnedSnippets.value
            persistScope.launch { runCatching { db.savePinnedSnippets(snapshot) } }
        }
    }

    fun exportPersistedSnapshot(): PersistedSnapshot {
        val convs = _conversations.value
        val convMap = convs.associateBy { it.id }
        val vp = activeVaultPrefs()
        return PersistedSnapshot(
            conversations = convs.map { prepareConversationForDisk(it) },
            messagesByConversation = _messagesByConversation.value.mapValues { (convId, msgs) ->
                val conv = convMap[convId]
                msgs.map { prepareMessageForDisk(conv, it) }
            },
            folders = _folders.value,
            customizations = _customizations.value,
            spamRules = _spamRules.value,
            whitelist = _whitelist.value,
            scheduledMessages = _scheduledMessages.value,
            cloudTargets = _cloudBackupTargets.value,
            pinnedSnippets = _pinnedSnippets.value,
            settings = _settings.value.copy(vaultUnlocked = false),
            recentEmojis = _recentEmojis.value,
            inboxFilter = _inboxFilter.value,
            vaultSaltB64 = vp?.getString("vault_salt_b64", null),
            vaultVerifierB64 = vp?.getString("vault_verifier_b64", null)
        )
    }

    fun restorePersistedSnapshot(snapshot: PersistedSnapshot) {
        vaultKeyBytes?.fill(0)
        vaultKeyBytes = null
        if (!snapshot.vaultSaltB64.isNullOrBlank() && !snapshot.vaultVerifierB64.isNullOrBlank()) {
            activeVaultPrefs()?.edit()
                ?.putString("vault_salt_b64", snapshot.vaultSaltB64)
                ?.putString("vault_verifier_b64", snapshot.vaultVerifierB64)
                ?.apply()
        }
        _conversations.value = snapshot.conversations
        _messagesByConversation.value = snapshot.messagesByConversation
        if (snapshot.folders.isNotEmpty()) _folders.value = snapshot.folders
        _customizations.value = snapshot.customizations
        if (snapshot.spamRules.isNotEmpty()) _spamRules.value = snapshot.spamRules
        if (snapshot.whitelist.isNotEmpty()) _whitelist.value = snapshot.whitelist
        _scheduledMessages.value = snapshot.scheduledMessages
        if (snapshot.cloudTargets.isNotEmpty()) _cloudBackupTargets.value = snapshot.cloudTargets
        if (snapshot.pinnedSnippets.isNotEmpty()) _pinnedSnippets.value = snapshot.pinnedSnippets
        snapshot.settings?.let { restoredSettings ->
            val safe = restoredSettings.copy(vaultUnlocked = false)
            _settings.value = safe
            persistSettings(safe)
        }
        if (snapshot.recentEmojis.isNotEmpty()) {
            _recentEmojis.value = snapshot.recentEmojis
            prefs?.edit()?.putString("recent_emojis", snapshot.recentEmojis.joinToString("\u001F"))?.apply()
        }
        snapshot.inboxFilter?.let { restoredFilter ->
            _inboxFilter.value = restoredFilter
            persistInboxFilter(restoredFilter)
        }
        _dedupKeys.clear()
        snapshot.messagesByConversation.values.flatten().forEach { m ->
            _dedupKeys.add(
                m.dedupKey.ifBlank {
                    bridge.computeDedupKey(
                        m.androidMsgId,
                        normalizeAddress(m.senderAddress),
                        m.timestamps.sentAtMs,
                        m.direction,
                        m.body
                    )
                }
            )
        }
        rebuildEntityIndex()
        schedulePersist()
    }

    private fun persistIncrementalConversations(
        conversationIds: Set<String>,
        includeMessages: Boolean = false
    ) {
        val db = localDb ?: return
        if (conversationIds.isEmpty()) return
        val convs = _conversations.value.filter { it.id in conversationIds }
        val convMap = convs.associateBy { it.id }
        val diskConvs = convs.map { prepareConversationForDisk(it) }
        val msgs = if (includeMessages) {
            _messagesByConversation.value.filterKeys { it in conversationIds }
                .mapValues { (convId, list) ->
                    val conv = convMap[convId]
                    list.map { prepareMessageForDisk(conv, it) }
                }
        } else {
            emptyMap()
        }
        persistScope.launch {
            runCatching { db.upsertConversationsAndMessages(diskConvs, msgs) }
        }
    }

    private fun persistIncrementalSingleMessage(
        conversationId: String,
        message: Message,
        includeConv: Boolean = true
    ) {
        val db = localDb ?: return
        val conv = _conversations.value.firstOrNull { it.id == conversationId }
        val diskMessage = prepareMessageForDisk(conv, message)
        val diskConvs = if (includeConv && conv != null) {
            listOf(prepareConversationForDisk(conv))
        } else {
            emptyList()
        }
        persistScope.launch {
            runCatching {
                if (diskConvs.isNotEmpty()) {
                    db.upsertConversationsAndMessages(diskConvs, mapOf(conversationId to listOf(diskMessage)))
                } else {
                    db.upsertMessage(conversationId, diskMessage)
                }
            }
        }
    }

    private fun persistDeleteMessages(messageIds: Set<String>) {
        val db = localDb ?: return
        if (messageIds.isEmpty()) return
        persistScope.launch { runCatching { db.deleteMessagesByIds(messageIds) } }
    }

    private fun persistDeleteConversations(conversationIds: Set<String>) {
        val db = localDb ?: return
        if (conversationIds.isEmpty()) return
        persistScope.launch { runCatching { db.deleteConversationsByIds(conversationIds) } }
    }

    private fun publishIndexedEntities(list: List<IndexedEntity>) {
        _indexedEntities.value = list
        _entitiesByMessageId.value = list.groupBy { it.messageId }
        _entitiesByConversationId.value = list.groupBy { it.conversationId }
    }

    private fun indexMessageIncremental(msg: Message, convTitle: String) {
        val conv = _conversations.value.firstOrNull { it.id == msg.conversationId }
        val skip = conv != null && (conv.deletedAtMs != null || conv.isVaultLocked || conv.category == InboxCategory.SPAM)
        val extracted = if (skip) emptyList() else bridge.extractIndexedEntities(msg, convTitle)
        val current = _indexedEntities.value
        val filtered = if (current.any { it.messageId == msg.id }) {
            current.filterNot { it.messageId == msg.id }
        } else {
            current
        }
        if (extracted.isEmpty() && filtered === current) return
        publishIndexedEntities(if (extracted.isEmpty()) filtered else filtered + extracted)
    }

    private fun removeEntitiesForMessages(messageIds: Set<String>) {
        if (messageIds.isEmpty()) return
        val current = _indexedEntities.value
        val next = current.filterNot { it.messageId in messageIds }
        if (next.size != current.size) {
            publishIndexedEntities(next)
        }
    }

    private fun removeEntitiesForConversations(conversationIds: Set<String>) {
        if (conversationIds.isEmpty()) return
        val current = _indexedEntities.value
        val next = current.filterNot { it.conversationId in conversationIds }
        if (next.size != current.size) {
            publishIndexedEntities(next)
        }
    }

    private fun schedulePersist() {
        val db = localDb ?: return
        persistJob?.cancel()
        persistJob = persistScope.launch {
            delay(250L)
            runCatching { db.saveSnapshot(exportDiskSnapshot()) }
        }
    }

    internal fun persistNowSyncForTest() {
        val db = localDb ?: return
        persistJob?.cancel()
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        persistScope.launch {
            try {
                db.saveSnapshot(exportDiskSnapshot())
                done.complete(Unit)
            } catch (t: Throwable) {
                done.completeExceptionally(t)
            }
        }
        kotlinx.coroutines.runBlocking { done.await() }
    }

    private fun loadRecentEmojis(): List<String> {
        val raw = prefs?.getString("recent_emojis", null) ?: return EmojiCatalog.defaultRecentEmojis
        return raw.split("\u001F").filter { it.isNotBlank() }.ifEmpty { EmojiCatalog.defaultRecentEmojis }
    }

    // ------------------------------------------------------------------------
    // Search (Global & In-Thread)
    // ------------------------------------------------------------------------

    fun search(query: SearchQuery): List<SearchHit> {
        val needle = query.text.trim().lowercase()
        val ftsCandidateIds: Set<String>? = if (needle.isNotEmpty() && localDb != null) {
            localDb.searchMessageIdsFts(needle, query.conversationId)?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val convMap = _conversations.value.associateBy { it.id }
        val results = mutableListOf<SearchHit>()

        for ((convId, messages) in _messagesByConversation.value) {
            if (query.conversationId != null && convId != query.conversationId) continue
            val conv = convMap[convId] ?: continue
            if (conv.deletedAtMs != null) continue
            if (query.category != null && conv.category != query.category) continue
            if (query.folderId != null && query.folderId !in conv.folderIds) continue
            val titleMatches = needle.isNotEmpty() && conv.title.lowercase().contains(needle)
            val convNoteMatches = needle.isNotEmpty() && (conv.note?.lowercase()?.contains(needle) == true)

            for (msg in messages) {
                if (query.simSlot != null && msg.simSlot != query.simSlot) continue
                if (query.hasMedia && msg.attachments.isEmpty()) continue
                if (query.hasLink && !URL_REGEX.containsMatchIn(msg.body)) continue
                if (needle.isNotEmpty()) {
                    val msgNoteMatches = msg.note?.lowercase()?.contains(needle) == true
                    val matches = if (ftsCandidateIds != null) {
                        msg.id in ftsCandidateIds || titleMatches || convNoteMatches || msgNoteMatches
                    } else {
                        msg.body.lowercase().contains(needle) || titleMatches || convNoteMatches || msgNoteMatches
                    }
                    if (!matches) continue
                }
                results.add(
                    SearchHit(
                        messageId = msg.id,
                        conversationId = convId,
                        conversationTitle = conv.title,
                        senderAddress = msg.senderAddress,
                        snippet = msg.body.take(120),
                        sentAtMs = msg.timestamps.sentAtMs,
                        simSlot = msg.simSlot,
                        transport = msg.transport
                    )
                )
            }
        }
        return results.sortedByDescending { it.sentAtMs }
    }

    // ------------------------------------------------------------------------
    // Internal Entity Indexing (Folders, Files, Addresses, Links, Codes)
    // ------------------------------------------------------------------------

    fun rebuildEntityIndex() {
        val convMap = _conversations.value.associateBy { it.id }
        val collected = mutableListOf<IndexedEntity>()
        for ((convId, messages) in _messagesByConversation.value) {
            val conv = convMap[convId] ?: continue
            if (conv.deletedAtMs != null || conv.isVaultLocked || conv.category == InboxCategory.SPAM) continue
            for (msg in messages) {
                collected.addAll(bridge.extractIndexedEntities(msg, conv.title))
            }
        }
        publishIndexedEntities(collected)
    }

    fun searchIndexedBucket(bucket: IndexBucket, query: String): List<IndexedEntity> {
        if (bucket == IndexBucket.CHATS || bucket == IndexBucket.SETTINGS) return emptyList()
        if (bucket == IndexBucket.STARRED) {
            val q = query.trim().lowercase()
            return starredMessages()
                .filter { (conv, msg) ->
                    q.isEmpty() ||
                        msg.body.lowercase().contains(q) ||
                        conv.title.lowercase().contains(q) ||
                        (msg.note?.lowercase()?.contains(q) == true) ||
                        (conv.note?.lowercase()?.contains(q) == true)
                }
                .map { (conv, msg) ->
                    IndexedEntity(
                        id = "ent_star_${msg.id}",
                        messageId = msg.id,
                        conversationId = conv.id,
                        conversationTitle = conv.title,
                        bucket = IndexBucket.STARRED,
                        value = msg.body.ifBlank { "[Attachment]" },
                        displayLabel = "Starred · ${conv.title}",
                        contextSnippet = msg.note?.takeIf { it.isNotBlank() }?.let { "Note: $it" }
                            ?: msg.body.take(120),
                        timestampMs = msg.timestamps.receivedAtMs
                    )
                }
        }
        if (bucket == IndexBucket.NOTES) {
            val q = query.trim().lowercase()
            val results = mutableListOf<IndexedEntity>()
            for (conv in _conversations.value) {
                if (conv.deletedAtMs != null) continue
                val convNote = conv.note?.takeIf { it.isNotBlank() }
                if (convNote != null &&
                    (q.isEmpty() || convNote.lowercase().contains(q) || conv.title.lowercase().contains(q))
                ) {
                    results.add(
                        IndexedEntity(
                            id = "ent_conv_note_${conv.id}",
                            messageId = "",
                            conversationId = conv.id,
                            conversationTitle = conv.title,
                            bucket = IndexBucket.NOTES,
                            value = convNote,
                            displayLabel = "Contact Note · ${conv.title}",
                            contextSnippet = conv.lastMessagePreview.ifBlank { "Contact note" }.take(120),
                            timestampMs = conv.lastMessageAtMs
                        )
                    )
                }
                for (msg in _messagesByConversation.value[conv.id].orEmpty()) {
                    val msgNote = msg.note?.takeIf { it.isNotBlank() } ?: continue
                    if (q.isEmpty() ||
                        msgNote.lowercase().contains(q) ||
                        msg.body.lowercase().contains(q) ||
                        conv.title.lowercase().contains(q)
                    ) {
                        results.add(
                            IndexedEntity(
                                id = "ent_msg_note_${msg.id}",
                                messageId = msg.id,
                                conversationId = conv.id,
                                conversationTitle = conv.title,
                                bucket = IndexBucket.NOTES,
                                value = msgNote,
                                displayLabel = "Message Note · ${conv.title}",
                                contextSnippet = msg.body.ifBlank { "[Attachment]" }.take(120),
                                timestampMs = msg.timestamps.receivedAtMs
                            )
                        )
                    }
                }
            }
            return results.sortedByDescending { it.timestampMs }
        }
        if (bucket == IndexBucket.FOLDERS) {
            val q = query.trim().lowercase()
            return _folders.value
                .filter { q.isEmpty() || it.name.lowercase().contains(q) }
                .map { folder ->
                    val count = _conversations.value.count {
                        it.deletedAtMs == null && folder.id in it.folderIds
                    }
                    IndexedEntity(
                        id = "ent_folder_${folder.id}",
                        messageId = "",
                        conversationId = folder.id,
                        conversationTitle = folder.name,
                        bucket = IndexBucket.FOLDERS,
                        value = folder.name,
                        displayLabel = "$count conversation${if (count == 1) "" else "s"}",
                        contextSnippet = "Custom folder · tap to filter chats",
                        timestampMs = folder.createdAtMs,
                        score = count.toFloat() + 1f
                    )
                }
        }
        return bridge.rankIndexedEntities(_indexedEntities.value, bucket, query)
    }

    fun indexBucketCounts(): Map<IndexBucket, Int> {
        val ents = _indexedEntities.value
        val activeConvIds = HashSet<String>()
        var activeChats = 0
        for (c in _conversations.value) {
            if (c.deletedAtMs == null) {
                activeConvIds.add(c.id)
                if (!c.isArchived && c.category != InboxCategory.SPAM) {
                    activeChats++
                }
            }
        }
        var starredCount = 0
        var notesCount = 0
        for (c in _conversations.value) {
            if (c.deletedAtMs == null && !c.note.isNullOrBlank()) notesCount++
        }
        for ((convId, msgs) in _messagesByConversation.value) {
            if (convId !in activeConvIds) continue
            for (m in msgs) {
                if (m.isStarred) starredCount++
                if (!m.note.isNullOrBlank()) notesCount++
            }
        }
        var images = 0
        var videos = 0
        var files = 0
        var addresses = 0
        var links = 0
        var codes = 0
        var emails = 0
        var phones = 0
        for (e in ents) {
            when (e.bucket) {
                IndexBucket.IMAGES -> images++
                IndexBucket.VIDEOS -> videos++
                IndexBucket.FILES -> files++
                IndexBucket.ADDRESSES -> addresses++
                IndexBucket.LINKS -> links++
                IndexBucket.CODES -> codes++
                IndexBucket.EMAILS -> emails++
                IndexBucket.PHONES -> phones++
                else -> Unit
            }
        }
        return mapOf(
            IndexBucket.CHATS to activeChats,
            IndexBucket.STARRED to starredCount,
            IndexBucket.NOTES to notesCount,
            IndexBucket.FOLDERS to _folders.value.size,
            IndexBucket.IMAGES to images,
            IndexBucket.VIDEOS to videos,
            IndexBucket.FILES to files,
            IndexBucket.ADDRESSES to addresses,
            IndexBucket.LINKS to links,
            IndexBucket.CODES to codes,
            IndexBucket.EMAILS to emails,
            IndexBucket.PHONES to phones,
            IndexBucket.SETTINGS to 0
        )
    }

    fun conversationIndexBucketCounts(conversationId: String): Map<IndexBucket, Int> {
        val ents = _entitiesByConversationId.value[conversationId].orEmpty()
        val msgs = _messagesByConversation.value[conversationId].orEmpty()
        val conv = _conversations.value.firstOrNull { it.id == conversationId }
        var starredCount = 0
        var notesCount = if (!conv?.note.isNullOrBlank()) 1 else 0
        for (m in msgs) {
            if (m.isStarred) starredCount++
            if (!m.note.isNullOrBlank()) notesCount++
        }
        var images = 0
        var videos = 0
        var files = 0
        var addresses = 0
        var links = 0
        var codes = 0
        var emails = 0
        var phones = 0
        for (e in ents) {
            when (e.bucket) {
                IndexBucket.IMAGES -> images++
                IndexBucket.VIDEOS -> videos++
                IndexBucket.FILES -> files++
                IndexBucket.ADDRESSES -> addresses++
                IndexBucket.LINKS -> links++
                IndexBucket.CODES -> codes++
                IndexBucket.EMAILS -> emails++
                IndexBucket.PHONES -> phones++
                else -> Unit
            }
        }
        return mapOf(
            IndexBucket.CHATS to msgs.size,
            IndexBucket.STARRED to starredCount,
            IndexBucket.NOTES to notesCount,
            IndexBucket.IMAGES to images,
            IndexBucket.VIDEOS to videos,
            IndexBucket.FILES to files,
            IndexBucket.ADDRESSES to addresses,
            IndexBucket.LINKS to links,
            IndexBucket.CODES to codes,
            IndexBucket.EMAILS to emails,
            IndexBucket.PHONES to phones,
            IndexBucket.SETTINGS to 0
        )
    }

    fun searchConversationIndexedBucket(
        conversationId: String,
        bucket: IndexBucket,
        query: String = ""
    ): List<IndexedEntity> {
        if (bucket == IndexBucket.CHATS || bucket == IndexBucket.FOLDERS || bucket == IndexBucket.SETTINGS) {
            return emptyList()
        }
        if (bucket == IndexBucket.STARRED) {
            val convTitle = _conversations.value.firstOrNull { it.id == conversationId }?.title ?: "Conversation"
            val q = query.trim().lowercase()
            return _messagesByConversation.value[conversationId].orEmpty()
                .filter { it.isStarred }
                .filter { m ->
                    q.isEmpty() ||
                        m.body.lowercase().contains(q) ||
                        m.senderAddress.lowercase().contains(q) ||
                        (m.note?.lowercase()?.contains(q) == true)
                }
                .sortedByDescending { it.timestamps.receivedAtMs }
                .map { m ->
                    IndexedEntity(
                        id = "ent_star_${m.id}",
                        messageId = m.id,
                        conversationId = conversationId,
                        conversationTitle = convTitle,
                        bucket = IndexBucket.STARRED,
                        value = m.body.ifBlank { "[Attachment]" },
                        displayLabel = "Starred Message",
                        contextSnippet = m.note?.takeIf { it.isNotBlank() }?.let { "Note: $it" }
                            ?: m.body.take(120),
                        timestampMs = m.timestamps.receivedAtMs
                    )
                }
        }
        if (bucket == IndexBucket.NOTES) {
            val conv = _conversations.value.firstOrNull { it.id == conversationId }
            val convTitle = conv?.title ?: "Conversation"
            val q = query.trim().lowercase()
            val results = mutableListOf<IndexedEntity>()
            val convNote = conv?.note?.takeIf { it.isNotBlank() }
            if (convNote != null &&
                (q.isEmpty() || convNote.lowercase().contains(q) || convTitle.lowercase().contains(q))
            ) {
                results.add(
                    IndexedEntity(
                        id = "ent_conv_note_$conversationId",
                        messageId = "",
                        conversationId = conversationId,
                        conversationTitle = convTitle,
                        bucket = IndexBucket.NOTES,
                        value = convNote,
                        displayLabel = "Contact Note",
                        contextSnippet = conv.lastMessagePreview.ifBlank { "Contact note" }.take(120),
                        timestampMs = conv.lastMessageAtMs
                    )
                )
            }
            for (m in _messagesByConversation.value[conversationId].orEmpty()) {
                val msgNote = m.note?.takeIf { it.isNotBlank() } ?: continue
                if (q.isEmpty() ||
                    msgNote.lowercase().contains(q) ||
                    m.body.lowercase().contains(q) ||
                    m.senderAddress.lowercase().contains(q)
                ) {
                    results.add(
                        IndexedEntity(
                            id = "ent_msg_note_${m.id}",
                            messageId = m.id,
                            conversationId = conversationId,
                            conversationTitle = convTitle,
                            bucket = IndexBucket.NOTES,
                            value = msgNote,
                            displayLabel = "Message Note",
                            contextSnippet = m.body.ifBlank { "[Attachment]" }.take(120),
                            timestampMs = m.timestamps.receivedAtMs
                        )
                    )
                }
            }
            return results.sortedByDescending { it.timestampMs }
        }
        val scoped = _entitiesByConversationId.value[conversationId].orEmpty()
        return bridge.rankIndexedEntities(scoped, bucket, query)
    }

    fun indexedEntitiesForMessage(messageId: String): List<IndexedEntity> =
        _entitiesByMessageId.value[messageId].orEmpty()

    fun folderPreviewConversations(folderId: String, limit: Int = 3): List<Conversation> =
        _conversations.value
            .filter { it.deletedAtMs == null && it.category != InboxCategory.SPAM && folderId in it.folderIds }
            .sortedByDescending { it.lastMessageAtMs }
            .take(limit)

    fun softDeleteMessage(conversationId: String, messageId: String) {
        _messagesByConversation.update { map ->
            val updated = map[conversationId]?.filterNot { it.id == messageId }.orEmpty()
            map + (conversationId to updated)
        }
        removeEntitiesForMessages(setOf(messageId))
        persistDeleteMessages(setOf(messageId))
    }

    // ------------------------------------------------------------------------
    // Passbook, Spam, Quarantine & Scheduling
    // ------------------------------------------------------------------------

    fun dismissPassbookCard(cardId: String) {
        _passbookCards.update { list ->
            list.map { if (it.id == cardId) it.copy(isDismissed = true) else it }
        }
    }

    fun monthlySpendSummary(currency: String = "USD"): MonthlySpendSummary {
        val cal = Calendar.getInstance()
        val txns = _passbookCards.value
            .filter { !it.isDismissed }
            .mapNotNull { it.payload as? PassbookPayload.BankTransaction }
            .filter { it.currency.equals(currency, ignoreCase = true) }
        val debit = txns.filter { it.direction == TransactionDirection.DEBIT }.sumOf { it.amount }
        val credit = txns.filter { it.direction == TransactionDirection.CREDIT }.sumOf { it.amount }
        return MonthlySpendSummary(
            year = cal.get(Calendar.YEAR),
            month = cal.get(Calendar.MONTH) + 1,
            currency = currency,
            totalDebit = debit,
            totalCredit = credit,
            transactionCount = txns.size
        )
    }

    fun addSpamRule(rule: SpamRule) {
        _spamRules.update { listOf(rule) + it }
        localDb?.let { db ->
            val snapshot = _spamRules.value
            persistScope.launch { runCatching { db.saveSpamRules(snapshot) } }
        }
    }

    fun toggleSpamRule(ruleId: String) {
        _spamRules.update { list ->
            list.map { if (it.id == ruleId) it.copy(enabled = !it.enabled) else it }
        }
        localDb?.let { db ->
            val snapshot = _spamRules.value
            persistScope.launch { runCatching { db.saveSpamRules(snapshot) } }
        }
    }

    fun deleteSpamRule(ruleId: String) {
        _spamRules.update { list -> list.filter { it.id != ruleId } }
        localDb?.let { db ->
            val snapshot = _spamRules.value
            persistScope.launch { runCatching { db.saveSpamRules(snapshot) } }
        }
    }

    fun toggleSpamPresetPack(pack: SpamPresetPack, enabled: Boolean) {
        _spamRules.update { list ->
            list.map { if (it.presetPack == pack) it.copy(enabled = enabled) else it }
        }
        updateSettings { s ->
            val packs = if (enabled) s.enabledSpamPacks + pack else s.enabledSpamPacks - pack
            s.copy(enabledSpamPacks = packs)
        }
    }

    fun deleteQuarantinedItem(messageId: String) {
        _quarantine.update { list -> list.filter { it.message.id != messageId } }
    }

    fun notSpamAndWhitelist(item: QuarantinedItem) {
        val norm = normalizeAddress(item.message.senderAddress)
        _whitelist.update { it + norm }
        _quarantine.update { list -> list.filter { it.message.id != item.message.id } }

        val conv = getOrCreateConversation(item.message.senderAddress)
        _messagesByConversation.update { map ->
            map + (conv.id to (map[conv.id].orEmpty() + item.message).sortedBy { it.timestamps.receivedAtMs })
        }
        _conversations.update { list ->
            list.map {
                if (it.id == conv.id) {
                    it.copy(
                        category = InboxCategory.PERSONAL,
                        categoryManualOverride = true,
                        lastMessagePreview = item.message.body,
                        lastMessageAtMs = maxOf(it.lastMessageAtMs, item.message.timestamps.receivedAtMs),
                        unreadCount = it.unreadCount + 1
                    )
                } else it
            }
        }
    }

    fun markConversationAsSpam(conversationId: String) {
        val conv = _conversations.value.firstOrNull { it.id == conversationId } ?: return
        val sender = conv.participants.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: conv.title.takeIf { it.isNotBlank() }
            ?: return
        val normSender = normalizeAddress(sender)
        val alreadyBlocked = _spamRules.value.any { rule ->
            rule.kind == SpamRuleKind.EXACT_SENDER && if (normSender.isNotBlank()) {
                normalizeAddress(rule.pattern) == normSender
            } else {
                rule.pattern.equals(sender, ignoreCase = true)
            }
        }
        if (!alreadyBlocked) {
            addSpamRule(
                SpamRule(
                    name = "Blocked $sender",
                    kind = SpamRuleKind.EXACT_SENDER,
                    target = SpamTargetField.SENDER,
                    pattern = sender
                )
            )
        }
        _conversations.update { list ->
            list.map {
                if (it.id == conversationId) {
                    it.copy(category = InboxCategory.SPAM, isPinned = false, unreadCount = 0)
                } else it
            }
        }
        onDismissConversationNotification?.invoke(conversationId)
        persistIncrementalConversations(setOf(conversationId))
    }

    fun restoreConversationFromSpam(
        conversationId: String,
        targetCategory: InboxCategory = InboxCategory.PERSONAL
    ) {
        val conv = _conversations.value.firstOrNull { it.id == conversationId } ?: return
        val sender = conv.participants.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: conv.title.takeIf { it.isNotBlank() }
        if (sender != null) {
            val normSender = normalizeAddress(sender)
            val before = _spamRules.value
            val after = before.filterNot { rule ->
                rule.kind == SpamRuleKind.EXACT_SENDER && if (normSender.isNotBlank()) {
                    normalizeAddress(rule.pattern) == normSender
                } else {
                    rule.pattern.equals(sender, ignoreCase = true)
                }
            }
            if (after.size != before.size) {
                _spamRules.value = after
                localDb?.let { db ->
                    persistScope.launch { runCatching { db.saveSpamRules(after) } }
                }
            }
        }
        _conversations.update { list ->
            list.map {
                if (it.id == conversationId) it.copy(category = targetCategory) else it
            }
        }
        persistIncrementalConversations(setOf(conversationId))
    }

    fun addWhitelistEntry(address: String) {
        val norm = normalizeAddress(address)
        if (norm.isNotEmpty()) {
            _whitelist.update { it + norm }
            localDb?.let { db ->
                val snapshot = _whitelist.value
                persistScope.launch { runCatching { db.saveWhitelist(snapshot) } }
            }
        }
    }

    fun removeWhitelistEntry(address: String) {
        _whitelist.update { it - address }
        localDb?.let { db ->
            val snapshot = _whitelist.value
            persistScope.launch { runCatching { db.saveWhitelist(snapshot) } }
        }
    }

    fun scheduleMessage(scheduled: ScheduledMessage) {
        _scheduledMessages.update { listOf(scheduled) + it }
        localDb?.let { db ->
            val snapshot = _scheduledMessages.value
            persistScope.launch { runCatching { db.saveScheduledMessages(snapshot) } }
        }
    }

    fun getDueScheduledMessages(nowMs: Long = System.currentTimeMillis()): List<ScheduledMessage> {
        return _scheduledMessages.value.filter { it.isActive && it.scheduledForMs <= nowMs }
    }

    fun markScheduledDispatched(id: String, nowMs: Long = System.currentTimeMillis()) {
        _scheduledMessages.update { list ->
            list.map { s ->
                if (s.id != id) s
                else {
                    when (s.recurrence) {
                        Recurrence.ONCE -> s.copy(isActive = false, lastSentAtMs = nowMs)
                        Recurrence.DAILY -> s.copy(scheduledForMs = s.scheduledForMs + 86_400_000L, lastSentAtMs = nowMs)
                        Recurrence.WEEKLY -> s.copy(scheduledForMs = s.scheduledForMs + 7 * 86_400_000L, lastSentAtMs = nowMs)
                        Recurrence.MONTHLY -> s.copy(scheduledForMs = s.scheduledForMs + 30L * 86_400_000L, lastSentAtMs = nowMs)
                        Recurrence.YEARLY -> s.copy(scheduledForMs = s.scheduledForMs + 365L * 86_400_000L, lastSentAtMs = nowMs)
                    }
                }
            }
        }
        localDb?.let { db ->
            val snapshot = _scheduledMessages.value
            persistScope.launch { runCatching { db.saveScheduledMessages(snapshot) } }
        }
    }

    fun runExport(format: ExportFormat): ExportResult {
        return bridge.exportConversations(format, _conversations.value, _messagesByConversation.value)
    }

    fun markOtpCopied(otpCode: String) {
        _otps.update { list ->
            list.map { if (it.code == otpCode) it.copy(wasCopied = true) else it }
        }
    }

    // ------------------------------------------------------------------------
    // Settings Persistence (SharedPreferences)
    // ------------------------------------------------------------------------

    private fun loadInboxFilter(): InboxFilterState {
        val p = prefs ?: return InboxFilterState()
        val category = p.getString("inbox_filter_category", null)?.let { name ->
            runCatching { InboxCategory.valueOf(name) }.getOrNull()
        }
        val folderId = p.getString("inbox_filter_folder_id", null)?.takeIf { it.isNotBlank() }
        val unreadOnly = p.getBoolean("inbox_filter_unread_only", false)
        return InboxFilterState(
            category = category,
            folderId = folderId,
            unreadOnly = unreadOnly
        )
    }

    private fun persistInboxFilter(state: InboxFilterState) {
        prefs?.edit()?.apply {
            if (state.category != null) putString("inbox_filter_category", state.category.name)
            else remove("inbox_filter_category")
            if (!state.folderId.isNullOrBlank()) putString("inbox_filter_folder_id", state.folderId)
            else remove("inbox_filter_folder_id")
            putBoolean("inbox_filter_unread_only", state.unreadOnly)
            apply()
        }
    }

    fun updateInboxFilter(transform: (InboxFilterState) -> InboxFilterState) {
        val next = transform(_inboxFilter.value)
        _inboxFilter.value = next
        persistInboxFilter(next)
    }

    private fun loadSettings(): AppSettings {
        val p = prefs ?: return AppSettings()
        val richLinkPreviewsMigrated = p.getBoolean("rich_link_previews_default_on_v2", false)
        val richLinkPreviewsEnabled = if (!richLinkPreviewsMigrated) {
            p.edit()
                .putBoolean("rich_link_previews_enabled", true)
                .putBoolean("rich_link_previews_default_on_v2", true)
                .apply()
            true
        } else {
            p.getBoolean("rich_link_previews_enabled", true)
        }
        return AppSettings(
            themeMode = runCatching { ThemeMode.valueOf(p.getString("theme_mode", "DARK")!!) }.getOrDefault(ThemeMode.DARK),
            amoledBlack = p.getBoolean("amoled_black", true),
            dynamicColor = p.getBoolean("dynamic_color", false),
            fontChoice = runCatching { FontChoice.valueOf(p.getString("font_choice", "DEFAULT")!!) }.getOrDefault(FontChoice.DEFAULT),
            fontScale = p.getFloat("font_scale", 1.0f),
            swipeLeftAction = runCatching { SwipeAction.valueOf(p.getString("swipe_left", "ARCHIVE")!!) }.getOrDefault(SwipeAction.ARCHIVE),
            swipeRightAction = runCatching { SwipeAction.valueOf(p.getString("swipe_right", "MARK_READ_UNREAD")!!) }.getOrDefault(SwipeAction.MARK_READ_UNREAD),
            undoSendSeconds = p.getInt("undo_send_secs", 5),
            otpAutoDeleteHours = p.getInt("otp_auto_delete_hrs", 24),
            mmsCompressionCapKb = p.getInt("mms_cap_kb", 600),
            lockScreenRedaction = runCatching { LockScreenRedaction.valueOf(p.getString("redaction", "SENDER_ONLY")!!) }.getOrDefault(LockScreenRedaction.SENDER_ONLY),
            vaultPassphraseConfigured = p.getBoolean("vault_pass_set", false),
            rcsDirectImsServer = p.getString("rcs_ims_server", "").orEmpty(),
            rcsDirectImsUser = p.getString("rcs_ims_user", "").orEmpty(),
            rcsDirectImsEnabled = p.getBoolean("rcs_ims_enabled", false),
            rcsMlsE2eeEnabled = p.getBoolean("rcs_mls_enabled", true),
            webDavUrl = p.getString("webdav_url", "").orEmpty(),
            webDavUsername = p.getString("webdav_user", "").orEmpty(),
            webDavAutoSync = p.getBoolean("webdav_auto", false),
            threadNewestFirst = p.getBoolean("thread_newest_first", false),
            compactInbox = p.getBoolean("compact_inbox", false),
            otpCopyAutoMarkRead = p.getBoolean("otp_copy_auto_mark_read", true),
            sendFallbackReactions = p.getBoolean("send_fallback_reactions", true),
            screenEffectsEnabled = p.getBoolean("screen_effects_enabled", true),
            richLinkPreviewsEnabled = richLinkPreviewsEnabled,
            cloudBackupSchedule = runCatching {
                CloudBackupSchedule.valueOf(p.getString("cloud_backup_schedule", "OFF")!!)
            }.getOrDefault(CloudBackupSchedule.OFF),
            cloudBackupRetentionCount = p.getInt("cloud_backup_retention", 5),
            initialHistoryImportCompleted = p.getBoolean("initial_history_import_completed", false),
            initialImportPromptDismissed = p.getBoolean("initial_import_prompt_dismissed", false),
            blockScreenshots = p.getBoolean("block_screenshots", false),
            noAlertHoursEnabled = p.getBoolean("no_alert_hours_enabled", false),
            noAlertStartMinute = p.getInt("no_alert_start_minute", 22 * 60).coerceIn(0, 1439),
            noAlertEndMinute = p.getInt("no_alert_end_minute", 7 * 60).coerceIn(0, 1439),
            translateReceiveLang = p.getString("translate_receive_lang", "en").orEmpty().ifBlank { "en" },
            translateSourceLang = p.getString("translate_source_lang", "en").orEmpty().ifBlank { "en" },
            translateTargetLang = p.getString("translate_target_lang", "es").orEmpty().ifBlank { "es" },
            customLibreTranslateUrl = p.getString("custom_libre_translate_url", "").orEmpty(),
            activeSkinId = p.getString("active_skin_id", "default").orEmpty().ifBlank { "default" },
            wallpaperScrimAlpha = p.getFloat("wallpaper_scrim_alpha", 0.48f).coerceIn(0.15f, 0.80f),
            applySkinToInbox = p.getBoolean("apply_skin_to_inbox", true),
            customWallpaperPath = p.getString("custom_wallpaper_path", "").orEmpty()
        )
    }

    private fun persistSettings(s: AppSettings) {
        prefs?.edit()?.apply {
            putString("theme_mode", s.themeMode.name)
            putBoolean("amoled_black", s.amoledBlack)
            putBoolean("dynamic_color", s.dynamicColor)
            putString("font_choice", s.fontChoice.name)
            putFloat("font_scale", s.fontScale)
            putString("swipe_left", s.swipeLeftAction.name)
            putString("swipe_right", s.swipeRightAction.name)
            putInt("undo_send_secs", s.undoSendSeconds)
            putInt("otp_auto_delete_hrs", s.otpAutoDeleteHours)
            putInt("mms_cap_kb", s.mmsCompressionCapKb)
            putString("redaction", s.lockScreenRedaction.name)
            putBoolean("vault_pass_set", s.vaultPassphraseConfigured)
            putString("rcs_ims_server", s.rcsDirectImsServer)
            putString("rcs_ims_user", s.rcsDirectImsUser)
            putBoolean("rcs_ims_enabled", s.rcsDirectImsEnabled)
            putBoolean("rcs_mls_enabled", s.rcsMlsE2eeEnabled)
            putString("webdav_url", s.webDavUrl)
            putString("webdav_user", s.webDavUsername)
            putBoolean("webdav_auto", s.webDavAutoSync)
            putBoolean("thread_newest_first", s.threadNewestFirst)
            putBoolean("compact_inbox", s.compactInbox)
            putBoolean("otp_copy_auto_mark_read", s.otpCopyAutoMarkRead)
            putBoolean("send_fallback_reactions", s.sendFallbackReactions)
            putBoolean("screen_effects_enabled", s.screenEffectsEnabled)
            putBoolean("rich_link_previews_enabled", s.richLinkPreviewsEnabled)
            putString("cloud_backup_schedule", s.cloudBackupSchedule.name)
            putInt("cloud_backup_retention", s.cloudBackupRetentionCount)
            putBoolean("initial_history_import_completed", s.initialHistoryImportCompleted)
            putBoolean("initial_import_prompt_dismissed", s.initialImportPromptDismissed)
            putBoolean("block_screenshots", s.blockScreenshots)
            putBoolean("no_alert_hours_enabled", s.noAlertHoursEnabled)
            putInt("no_alert_start_minute", s.noAlertStartMinute.coerceIn(0, 1439))
            putInt("no_alert_end_minute", s.noAlertEndMinute.coerceIn(0, 1439))
            putString("translate_receive_lang", s.translateReceiveLang)
            putString("translate_source_lang", s.translateSourceLang)
            putString("translate_target_lang", s.translateTargetLang)
            putString("custom_libre_translate_url", s.customLibreTranslateUrl)
            putString("active_skin_id", s.activeSkinId)
            putFloat("wallpaper_scrim_alpha", s.wallpaperScrimAlpha.coerceIn(0.15f, 0.80f))
            putBoolean("apply_skin_to_inbox", s.applySkinToInbox)
            putString("custom_wallpaper_path", s.customWallpaperPath)
            apply()
        }
    }

    private fun passbookDedupKey(c: PassbookCard): String =
        "${c.kind.name}|${c.title.trim().lowercase()}|${c.subtitle.trim().take(36).lowercase()}|${c.occurredAtMs / 86_400_000L}"

    companion object {
        private val URL_REGEX = Regex("https?://\\S+|www\\.\\S+", RegexOption.IGNORE_CASE)

        fun create(context: Context): VelaRepository {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences("vela_settings", Context.MODE_PRIVATE)
            val vaultPrefs = appCtx.getSharedPreferences("vela_vault_prefs", Context.MODE_PRIVATE)
            val adapter = RustEngineAdapter()
            val dbPath = java.io.File(appCtx.filesDir, "vela_rust_engine.db").absolutePath
            val localDb = VelaLocalDatabase(appCtx)
            return VelaRepository(
                bridge = adapter,
                prefs = prefs,
                seedSampleData = BuildConfig.DEBUG,
                localDb = localDb,
                asyncInit = true,
                backgroundBootstrap = {
                    adapter.attachRustEngine(dbPath)
                },
                onDismissConversationNotification = { convId ->
                    VelaNotificationManager.cancelConversationNotifications(appCtx, convId)
                }
            ).also { it.attachVaultPrefs(vaultPrefs) }
        }
    }
}
