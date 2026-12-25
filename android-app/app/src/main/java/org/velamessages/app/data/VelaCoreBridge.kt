package org.velamessages.app.data

/**
 * Clean abstraction boundary between the Android app and the Rust core engine (`rust-core/`).
 *
 * Right now [VelaRepository] runs against an in-memory reactive `StateFlow` store + `SharedPreferences`
 * settings persistence so the app compiles and runs standalone with zero stubs.
 *
 * In Phase 3, once `msg-ffi` generates UniFFI 0.28 Kotlin bindings into `uniffi.vela_core`,
 * swap the active bridge to [RustEngineAdapter] (or wire its `UNIFFI_BINDING_HOOK` methods directly).
 */
interface VelaCoreBridge {
    val backendName: String

    fun isRustCoreConnected(): Boolean

    fun classifyCategory(sender: String, body: String): InboxCategory

    fun extractOtp(sender: String, body: String, messageId: String, conversationId: String): OtpExtract?

    fun extractPassbookCard(
        sender: String,
        body: String,
        messageId: String,
        conversationId: String,
        timestampMs: Long
    ): PassbookCard?

    fun evaluateSpam(
        sender: String,
        body: String,
        rules: List<SpamRule>,
        whitelist: Set<String>
    ): SpamVerdict

    fun computeDedupKey(
        androidMsgId: Long?,
        normalizedAddress: String,
        sentAtMs: Long,
        direction: MessageDirection,
        body: String
    ): String

    fun exportConversations(
        format: ExportFormat,
        conversations: List<Conversation>,
        messagesByConversation: Map<String, List<Message>>
    ): ExportResult

    fun startLanSyncServer(bindIp: String, port: Int): Pair<String, String>? = null

    fun stopLanSyncServer() {}

    fun revokeAllLanSessions() {}

    fun syncSims(sims: List<SimInfo>) {}

    fun syncRcsBridgeStatus(available: Boolean, reason: String?) {}

    fun extractIndexedEntities(
        message: Message,
        conversationTitle: String
    ): List<IndexedEntity> = emptyList()

    fun rankIndexedEntities(
        entities: List<IndexedEntity>,
        bucket: IndexBucket,
        query: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<IndexedEntity> = entities.filter { it.bucket == bucket }
}
