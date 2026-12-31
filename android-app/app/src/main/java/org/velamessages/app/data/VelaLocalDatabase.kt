package org.velamessages.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteStatement
import org.json.JSONArray
import org.json.JSONObject

/**
 * Full persistent state snapshot stored in SQLite WAL and exported/imported via
 * [VelaBackupCrypto] (`.velabak` encrypted archives or open JSON).
 */
data class PersistedSnapshot(
    val conversations: List<Conversation> = emptyList(),
    val messagesByConversation: Map<String, List<Message>> = emptyMap(),
    val folders: List<CustomFolder> = emptyList(),
    val customizations: Map<String, ThreadCustomization> = emptyMap(),
    val spamRules: List<SpamRule> = emptyList(),
    val whitelist: Set<String> = emptySet(),
    val scheduledMessages: List<ScheduledMessage> = emptyList(),
    val cloudTargets: List<CloudBackupTarget> = emptyList(),
    val pinnedSnippets: List<PinnedSnippet> = emptyList(),
    val settings: AppSettings? = null,
    val recentEmojis: List<String> = emptyList(),
    val inboxFilter: InboxFilterState? = null,
    val mediaBlobs: Map<String, String> = emptyMap(),
    val attachmentMediaMap: Map<String, String> = emptyMap(),
    val vaultSaltB64: String? = null,
    val vaultVerifierB64: String? = null
)

/**
 * Local SQLite database configured with Write-Ahead Logging (WAL),
 * `PRAGMA synchronous = NORMAL`, and enforced foreign keys.
 */
class VelaLocalDatabase(
    context: Context,
    databaseName: String = DATABASE_NAME
) : SQLiteOpenHelper(context.applicationContext, databaseName, null, DATABASE_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        if (!db.isReadOnly) {
            db.enableWriteAheadLogging()
            db.rawQuery("PRAGMA synchronous = NORMAL", null).use { it.moveToFirst() }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_CONVERSATIONS (
                id TEXT PRIMARY KEY,
                android_thread_id INTEGER,
                participants_json TEXT NOT NULL,
                display_name TEXT,
                is_group INTEGER NOT NULL DEFAULT 0,
                category TEXT NOT NULL,
                category_manual_override INTEGER NOT NULL DEFAULT 0,
                folder_ids_json TEXT NOT NULL,
                contact_tag TEXT,
                is_pinned INTEGER NOT NULL DEFAULT 0,
                pin_order INTEGER,
                is_archived INTEGER NOT NULL DEFAULT 0,
                is_muted INTEGER NOT NULL DEFAULT 0,
                is_vault_locked INTEGER NOT NULL DEFAULT 0,
                unread_count INTEGER NOT NULL DEFAULT 0,
                last_message_id TEXT,
                last_message_preview TEXT NOT NULL DEFAULT '',
                last_message_at_ms INTEGER NOT NULL DEFAULT 0,
                last_sim_slot INTEGER,
                last_transport TEXT NOT NULL,
                rcs_capable INTEGER NOT NULL DEFAULT 0,
                draft_text TEXT,
                deleted_at_ms INTEGER,
                note TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_conversations_last_msg ON $TABLE_CONVERSATIONS (last_message_at_ms DESC)"
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_MESSAGES (
                id TEXT PRIMARY KEY,
                conversation_id TEXT NOT NULL,
                android_msg_id INTEGER,
                rcs_message_id TEXT,
                sender_address TEXT NOT NULL,
                recipient_addresses_json TEXT NOT NULL,
                body TEXT NOT NULL,
                direction TEXT NOT NULL,
                status TEXT NOT NULL,
                transport TEXT NOT NULL,
                sent_at_ms INTEGER NOT NULL,
                received_at_ms INTEGER NOT NULL,
                sim_subscription_id INTEGER,
                sim_slot INTEGER,
                is_read INTEGER NOT NULL DEFAULT 1,
                is_starred INTEGER NOT NULL DEFAULT 0,
                is_vault_encrypted INTEGER NOT NULL DEFAULT 0,
                edited_at_ms INTEGER,
                reply_to_message_id TEXT,
                deleted_at_ms INTEGER,
                dedup_key TEXT NOT NULL DEFAULT '',
                attachments_json TEXT NOT NULL,
                reactions_json TEXT NOT NULL,
                error_message TEXT,
                note TEXT,
                FOREIGN KEY (conversation_id) REFERENCES $TABLE_CONVERSATIONS(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_messages_conv_received ON $TABLE_MESSAGES (conversation_id, received_at_ms)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_messages_starred ON $TABLE_MESSAGES (is_starred)"
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_FOLDERS (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                color_argb INTEGER NOT NULL,
                icon_name TEXT,
                sort_order INTEGER NOT NULL DEFAULT 0,
                created_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_CUSTOMIZATIONS (
                conversation_id TEXT PRIMARY KEY,
                bubble_outgoing_argb INTEGER,
                bubble_incoming_argb INTEGER,
                ringtone_uri TEXT,
                repeat_reminder_minutes INTEGER,
                is_vip INTEGER NOT NULL DEFAULT 0,
                default_sim_subscription_id INTEGER,
                preferred_transport TEXT,
                redaction_override TEXT,
                skin_id TEXT,
                wallpaper_scrim_alpha REAL,
                custom_wallpaper_path TEXT
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_SPAM_RULES (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                kind TEXT NOT NULL,
                target TEXT NOT NULL,
                pattern TEXT NOT NULL,
                case_sensitive INTEGER NOT NULL DEFAULT 0,
                enabled INTEGER NOT NULL DEFAULT 1,
                score_weight INTEGER NOT NULL DEFAULT 100,
                preset_pack TEXT,
                created_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_WHITELIST (
                address TEXT PRIMARY KEY
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_SCHEDULED_MESSAGES (
                id TEXT PRIMARY KEY,
                conversation_id TEXT NOT NULL,
                recipient_addresses_json TEXT NOT NULL,
                body TEXT NOT NULL,
                sim_subscription_id INTEGER,
                transport TEXT NOT NULL,
                scheduled_for_ms INTEGER NOT NULL,
                recurrence TEXT NOT NULL,
                is_active INTEGER NOT NULL DEFAULT 1,
                last_sent_at_ms INTEGER,
                created_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_scheduled_due ON $TABLE_SCHEDULED_MESSAGES (is_active, scheduled_for_ms)"
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_CLOUD_TARGETS (
                tree_uri TEXT PRIMARY KEY,
                provider TEXT NOT NULL,
                folder_display_name TEXT NOT NULL,
                last_backup_at_ms INTEGER,
                last_backup_file_name TEXT,
                last_backup_byte_size INTEGER NOT NULL DEFAULT 0,
                last_error TEXT
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_PINNED_SNIPPETS (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                body TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL,
                use_count INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_KV_META (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )
            """.trimIndent()
        )
        ensureFtsTable(db)
    }

    private fun ensureFtsTable(db: SQLiteDatabase) {
        runCatching {
            db.execSQL(
                "CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_MESSAGES_FTS USING fts4(message_id, conversation_id, body, notindexed=message_id, notindexed=conversation_id, tokenize=unicode61)"
            )
        }
    }

    private fun rebuildFtsFromMessages(db: SQLiteDatabase) {
        runCatching {
            db.execSQL("DELETE FROM $TABLE_MESSAGES_FTS")
            db.execSQL(
                """
                INSERT INTO $TABLE_MESSAGES_FTS(message_id, conversation_id, body)
                SELECT id, conversation_id, body FROM $TABLE_MESSAGES
                WHERE is_vault_encrypted = 0 AND deleted_at_ms IS NULL AND body NOT LIKE 'velavault:v2:%' AND body != ''
                """.trimIndent()
            )
        }
    }

    private fun syncMessageFts(db: SQLiteDatabase, conversationId: String, msg: Message) {
        runCatching {
            db.delete(TABLE_MESSAGES_FTS, "message_id = ?", arrayOf(msg.id))
            if (!msg.isVaultEncrypted &&
                msg.deletedAtMs == null &&
                !msg.body.startsWith("velavault:v2:") &&
                msg.body.isNotBlank()
            ) {
                val values = ContentValues(3).apply {
                    put("message_id", msg.id)
                    put("conversation_id", conversationId)
                    put("body", msg.body)
                }
                db.insert(TABLE_MESSAGES_FTS, null, values)
            }
        }
    }

    private fun deleteMessagesFts(db: SQLiteDatabase, messageIds: Collection<String>) {
        if (messageIds.isEmpty()) return
        runCatching {
            db.compileStatement("DELETE FROM $TABLE_MESSAGES_FTS WHERE message_id = ?").use { stmt ->
                for (id in messageIds) {
                    stmt.clearBindings()
                    stmt.bindString(1, id)
                    stmt.executeUpdateDelete()
                }
            }
        }
    }

    private fun deleteConversationsFts(db: SQLiteDatabase, conversationIds: Collection<String>) {
        if (conversationIds.isEmpty()) return
        runCatching {
            db.compileStatement("DELETE FROM $TABLE_MESSAGES_FTS WHERE conversation_id = ?").use { stmt ->
                for (id in conversationIds) {
                    stmt.clearBindings()
                    stmt.bindString(1, id)
                    stmt.executeUpdateDelete()
                }
            }
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < newVersion) {
            onCreate(db)
            if (oldVersion < 2) {
                rebuildFtsFromMessages(db)
            }
            if (oldVersion < 4) {
                runCatching { db.execSQL("ALTER TABLE $TABLE_CONVERSATIONS ADD COLUMN note TEXT") }
                runCatching { db.execSQL("ALTER TABLE $TABLE_MESSAGES ADD COLUMN note TEXT") }
            }
            if (oldVersion < 5) {
                runCatching { db.execSQL("ALTER TABLE $TABLE_CUSTOMIZATIONS ADD COLUMN skin_id TEXT") }
                runCatching { db.execSQL("ALTER TABLE $TABLE_CUSTOMIZATIONS ADD COLUMN wallpaper_scrim_alpha REAL") }
                runCatching { db.execSQL("ALTER TABLE $TABLE_CUSTOMIZATIONS ADD COLUMN custom_wallpaper_path TEXT") }
            }
        }
    }

    /** Returns true when no conversations, folders, spam rules, scheduled messages, or cloud targets exist. */
    fun isEmpty(): Boolean {
        val db = readableDatabase
        return tableRowCount(db, TABLE_CONVERSATIONS) == 0L &&
            tableRowCount(db, TABLE_MESSAGES) == 0L &&
            tableRowCount(db, TABLE_FOLDERS) == 0L &&
            tableRowCount(db, TABLE_CUSTOMIZATIONS) == 0L &&
            tableRowCount(db, TABLE_SPAM_RULES) == 0L &&
            tableRowCount(db, TABLE_WHITELIST) == 0L &&
            tableRowCount(db, TABLE_SCHEDULED_MESSAGES) == 0L &&
            tableRowCount(db, TABLE_CLOUD_TARGETS) == 0L &&
            tableRowCount(db, TABLE_PINNED_SNIPPETS) == 0L
    }

    /** Loads the entire persisted state into memory. */
    fun loadSnapshot(): PersistedSnapshot {
        val db = readableDatabase
        val conversations = loadConversations(db)
        val messagesByConversation = loadMessagesByConversation(db)
        val folders = loadFolders(db)
        val customizations = loadCustomizations(db)
        val spamRules = loadSpamRules(db)
        val whitelist = loadWhitelist(db)
        val scheduledMessages = loadScheduledMessages(db)
        val cloudTargets = loadCloudTargets(db)
        val pinnedSnippets = loadPinnedSnippets(db)
        return PersistedSnapshot(
            conversations = conversations,
            messagesByConversation = messagesByConversation,
            folders = folders,
            customizations = customizations,
            spamRules = spamRules,
            whitelist = whitelist,
            scheduledMessages = scheduledMessages,
            cloudTargets = cloudTargets,
            pinnedSnippets = pinnedSnippets
        )
    }

    /** Replaces the persisted snapshot atomically inside a single transaction. */
    fun saveSnapshot(snapshot: PersistedSnapshot) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_MESSAGES, null, null)
            db.delete(TABLE_CONVERSATIONS, null, null)
            db.delete(TABLE_FOLDERS, null, null)
            db.delete(TABLE_CUSTOMIZATIONS, null, null)
            db.delete(TABLE_SPAM_RULES, null, null)
            db.delete(TABLE_WHITELIST, null, null)
            db.delete(TABLE_SCHEDULED_MESSAGES, null, null)
            db.delete(TABLE_CLOUD_TARGETS, null, null)
            db.delete(TABLE_PINNED_SNIPPETS, null, null)

            db.compileStatement(INSERT_CONVERSATION_SQL).use { stmt ->
                for (conv in snapshot.conversations) {
                    bindConversation(stmt, conv)
                    stmt.executeInsert()
                }
            }

            db.compileStatement(INSERT_MESSAGE_SQL).use { stmt ->
                for ((conversationId, messages) in snapshot.messagesByConversation) {
                    for (msg in messages) {
                        bindMessage(stmt, conversationId, msg)
                        stmt.executeInsert()
                    }
                }
            }
            rebuildFtsFromMessages(db)

            for (folder in snapshot.folders) {
                db.insertWithOnConflict(
                    TABLE_FOLDERS,
                    null,
                    folderToContentValues(folder),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }

            for ((convId, customization) in snapshot.customizations) {
                db.insertWithOnConflict(
                    TABLE_CUSTOMIZATIONS,
                    null,
                    customizationToContentValues(convId, customization),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }

            for (rule in snapshot.spamRules) {
                db.insertWithOnConflict(
                    TABLE_SPAM_RULES,
                    null,
                    spamRuleToContentValues(rule),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }

            db.compileStatement("INSERT OR REPLACE INTO $TABLE_WHITELIST (address) VALUES (?)").use { stmt ->
                for (address in snapshot.whitelist) {
                    stmt.clearBindings()
                    stmt.bindString(1, address)
                    stmt.executeInsert()
                }
            }

            for (scheduled in snapshot.scheduledMessages) {
                db.insertWithOnConflict(
                    TABLE_SCHEDULED_MESSAGES,
                    null,
                    scheduledMessageToContentValues(scheduled),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }

            insertCloudTargets(db, snapshot.cloudTargets)
            insertPinnedSnippets(db, snapshot.pinnedSnippets)

            putMeta(db, META_SCHEMA_VERSION, DATABASE_VERSION.toString())
            putMeta(db, META_LAST_SAVED_AT_MS, System.currentTimeMillis().toString())

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Inserts or updates a single conversation row without triggering FK DELETE CASCADE. */
    fun upsertConversation(conv: Conversation) {
        val db = writableDatabase
        upsertConversationInternal(db, conv)
    }

    private fun upsertConversationInternal(db: SQLiteDatabase, conv: Conversation) {
        val values = conversationToContentValues(conv)
        val updated = db.update(TABLE_CONVERSATIONS, values, "id = ?", arrayOf(conv.id))
        if (updated == 0) {
            db.insert(TABLE_CONVERSATIONS, null, values)
        }
    }

    /** Inserts or updates a single message row. */
    fun upsertMessage(conversationId: String, message: Message) {
        upsertMessages(conversationId, listOf(message))
    }

    /** Deletes specific messages by ID inside a single transaction. */
    fun deleteMessagesByIds(messageIds: Collection<String>) {
        if (messageIds.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.compileStatement("DELETE FROM $TABLE_MESSAGES WHERE id = ?").use { stmt ->
                for (id in messageIds) {
                    stmt.clearBindings()
                    stmt.bindString(1, id)
                    stmt.executeUpdateDelete()
                }
            }
            deleteMessagesFts(db, messageIds)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Deletes specific conversations (and cascaded messages) by ID inside a single transaction. */
    fun deleteConversationsByIds(conversationIds: Collection<String>) {
        if (conversationIds.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.compileStatement("DELETE FROM $TABLE_CONVERSATIONS WHERE id = ?").use { stmt ->
                for (id in conversationIds) {
                    stmt.clearBindings()
                    stmt.bindString(1, id)
                    stmt.executeUpdateDelete()
                }
            }
            deleteConversationsFts(db, conversationIds)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Incrementally upserts only touched conversations and messages in a single transaction.
     * Conversations use UPDATE -> INSERT to avoid SQLite FK ON DELETE CASCADE wiping child messages.
     */
    fun upsertConversationsAndMessages(
        conversations: List<Conversation>,
        messagesByConversation: Map<String, List<Message>> = emptyMap()
    ) {
        if (conversations.isEmpty() && messagesByConversation.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (conv in conversations) {
                upsertConversationInternal(db, conv)
            }
            if (messagesByConversation.isNotEmpty()) {
                db.compileStatement(INSERT_MESSAGE_SQL).use { stmt ->
                    for ((convId, msgs) in messagesByConversation) {
                        for (msg in msgs) {
                            bindMessage(stmt, convId, msg)
                            stmt.executeInsert()
                            syncMessageFts(db, convId, msg)
                        }
                    }
                }
            }
            putMeta(db, META_LAST_SAVED_AT_MS, System.currentTimeMillis().toString())
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Replaces custom folders atomically without touching conversations/messages. */
    fun saveFolders(folders: List<CustomFolder>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_FOLDERS, null, null)
            for (folder in folders) {
                db.insertWithOnConflict(
                    TABLE_FOLDERS,
                    null,
                    folderToContentValues(folder),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Upserts a single thread customization row. */
    fun saveCustomization(customization: ThreadCustomization) {
        writableDatabase.insertWithOnConflict(
            TABLE_CUSTOMIZATIONS,
            null,
            customizationToContentValues(customization.conversationId, customization),
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    /** Replaces spam rules atomically without touching conversations/messages. */
    fun saveSpamRules(rules: List<SpamRule>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_SPAM_RULES, null, null)
            for (rule in rules) {
                db.insertWithOnConflict(
                    TABLE_SPAM_RULES,
                    null,
                    spamRuleToContentValues(rule),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Replaces whitelist entries atomically without touching conversations/messages. */
    fun saveWhitelist(whitelist: Set<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_WHITELIST, null, null)
            db.compileStatement("INSERT OR REPLACE INTO $TABLE_WHITELIST (address) VALUES (?)").use { stmt ->
                for (address in whitelist) {
                    stmt.clearBindings()
                    stmt.bindString(1, address)
                    stmt.executeInsert()
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Replaces scheduled messages atomically without touching conversations/messages. */
    fun saveScheduledMessages(scheduled: List<ScheduledMessage>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_SCHEDULED_MESSAGES, null, null)
            for (item in scheduled) {
                db.insertWithOnConflict(
                    TABLE_SCHEDULED_MESSAGES,
                    null,
                    scheduledMessageToContentValues(item),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun conversationToContentValues(conv: Conversation): ContentValues = ContentValues(24).apply {
        put("id", conv.id)
        putNullableLong("android_thread_id", conv.androidThreadId)
        put("participants_json", stringListToJson(conv.participants))
        putNullableString("display_name", conv.displayName)
        put("is_group", if (conv.isGroup) 1 else 0)
        put("category", conv.category.name)
        put("category_manual_override", if (conv.categoryManualOverride) 1 else 0)
        put("folder_ids_json", stringListToJson(conv.folderIds))
        putNullableString("contact_tag", conv.contactTag)
        put("is_pinned", if (conv.isPinned) 1 else 0)
        putNullableLong("pin_order", conv.pinOrder)
        put("is_archived", if (conv.isArchived) 1 else 0)
        put("is_muted", if (conv.isMuted) 1 else 0)
        put("is_vault_locked", if (conv.isVaultLocked) 1 else 0)
        put("unread_count", conv.unreadCount)
        putNullableString("last_message_id", conv.lastMessageId)
        put("last_message_preview", conv.lastMessagePreview)
        put("last_message_at_ms", conv.lastMessageAtMs)
        putNullableInt("last_sim_slot", conv.lastSimSlot)
        put("last_transport", conv.lastTransport.name)
        put("rcs_capable", if (conv.rcsCapable) 1 else 0)
        putNullableString("draft_text", conv.draftText)
        putNullableLong("deleted_at_ms", conv.deletedAtMs)
        putNullableString("note", conv.note)
    }

    /** Inserts or replaces a batch of messages for [conversationId] inside a transaction. */
    fun upsertMessages(conversationId: String, messages: List<Message>) {
        if (messages.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.compileStatement(INSERT_MESSAGE_SQL).use { stmt ->
                for (msg in messages) {
                    bindMessage(stmt, conversationId, msg)
                    stmt.executeInsert()
                    syncMessageFts(db, conversationId, msg)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Replaces all configured cloud backup targets atomically. */
    fun saveCloudTargets(targets: List<CloudBackupTarget>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_CLOUD_TARGETS, null, null)
            insertCloudTargets(db, targets)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun insertCloudTargets(db: SQLiteDatabase, targets: List<CloudBackupTarget>) {
        for (target in targets) {
            db.insertWithOnConflict(
                TABLE_CLOUD_TARGETS,
                null,
                cloudTargetToContentValues(target),
                SQLiteDatabase.CONFLICT_REPLACE
            )
        }
    }

    /** Replaces all saved reusable pinned snippets atomically. */
    fun savePinnedSnippets(snippets: List<PinnedSnippet>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_PINNED_SNIPPETS, null, null)
            insertPinnedSnippets(db, snippets)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun insertPinnedSnippets(db: SQLiteDatabase, snippets: List<PinnedSnippet>) {
        for (snippet in snippets) {
            db.insertWithOnConflict(
                TABLE_PINNED_SNIPPETS,
                null,
                pinnedSnippetToContentValues(snippet),
                SQLiteDatabase.CONFLICT_REPLACE
            )
        }
    }

    private fun loadPinnedSnippets(db: SQLiteDatabase): List<PinnedSnippet> {
        val result = ArrayList<PinnedSnippet>()
        db.rawQuery(
            "SELECT * FROM $TABLE_PINNED_SNIPPETS ORDER BY use_count DESC, updated_at_ms DESC",
            null
        ).use { c ->
            val iId = c.getColumnIndexOrThrow("id")
            val iTitle = c.getColumnIndexOrThrow("title")
            val iBody = c.getColumnIndexOrThrow("body")
            val iCreated = c.getColumnIndexOrThrow("created_at_ms")
            val iUpdated = c.getColumnIndexOrThrow("updated_at_ms")
            val iUseCount = c.getColumnIndexOrThrow("use_count")
            while (c.moveToNext()) {
                result.add(
                    PinnedSnippet(
                        id = c.getString(iId),
                        title = c.getString(iTitle),
                        body = c.getString(iBody),
                        createdAtMs = c.getLong(iCreated),
                        updatedAtMs = c.getLong(iUpdated),
                        useCount = c.getInt(iUseCount)
                    )
                )
            }
        }
        return result
    }

    private fun pinnedSnippetToContentValues(snippet: PinnedSnippet): ContentValues = ContentValues(6).apply {
        put("id", snippet.id)
        put("title", snippet.title)
        put("body", snippet.body)
        put("created_at_ms", snippet.createdAtMs)
        put("updated_at_ms", snippet.updatedAtMs)
        put("use_count", snippet.useCount)
    }

    private fun putMeta(db: SQLiteDatabase, key: String, value: String) {
        val values = ContentValues(2).apply {
            put("key", key)
            put("value", value)
        }
        db.insertWithOnConflict(TABLE_KV_META, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun tableRowCount(db: SQLiteDatabase, table: String): Long {
        return db.rawQuery("SELECT COUNT(*) FROM $table", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        }
    }

    private fun loadConversations(db: SQLiteDatabase): List<Conversation> {
        val result = ArrayList<Conversation>()
        db.rawQuery(
            "SELECT * FROM $TABLE_CONVERSATIONS ORDER BY is_pinned DESC, last_message_at_ms DESC",
            null
        ).use { c ->
            val iId = c.getColumnIndexOrThrow("id")
            val iThreadId = c.getColumnIndexOrThrow("android_thread_id")
            val iParticipants = c.getColumnIndexOrThrow("participants_json")
            val iDisplayName = c.getColumnIndexOrThrow("display_name")
            val iIsGroup = c.getColumnIndexOrThrow("is_group")
            val iCategory = c.getColumnIndexOrThrow("category")
            val iCatOverride = c.getColumnIndexOrThrow("category_manual_override")
            val iFolderIds = c.getColumnIndexOrThrow("folder_ids_json")
            val iContactTag = c.getColumnIndexOrThrow("contact_tag")
            val iIsPinned = c.getColumnIndexOrThrow("is_pinned")
            val iPinOrder = c.getColumnIndexOrThrow("pin_order")
            val iIsArchived = c.getColumnIndexOrThrow("is_archived")
            val iIsMuted = c.getColumnIndexOrThrow("is_muted")
            val iIsVaultLocked = c.getColumnIndexOrThrow("is_vault_locked")
            val iUnreadCount = c.getColumnIndexOrThrow("unread_count")
            val iLastMsgId = c.getColumnIndexOrThrow("last_message_id")
            val iLastMsgPreview = c.getColumnIndexOrThrow("last_message_preview")
            val iLastMsgAt = c.getColumnIndexOrThrow("last_message_at_ms")
            val iLastSimSlot = c.getColumnIndexOrThrow("last_sim_slot")
            val iLastTransport = c.getColumnIndexOrThrow("last_transport")
            val iRcsCapable = c.getColumnIndexOrThrow("rcs_capable")
            val iDraftText = c.getColumnIndexOrThrow("draft_text")
            val iDeletedAt = c.getColumnIndexOrThrow("deleted_at_ms")
            val iNote = c.getColumnIndex("note")

            while (c.moveToNext()) {
                result.add(
                    Conversation(
                        id = c.getString(iId),
                        androidThreadId = c.getLongOrNull(iThreadId),
                        participants = jsonToStringList(c.getString(iParticipants)),
                        displayName = c.getStringOrNull(iDisplayName),
                        isGroup = c.getInt(iIsGroup) != 0,
                        category = enumOrDefault(c.getString(iCategory), InboxCategory.PERSONAL),
                        categoryManualOverride = c.getInt(iCatOverride) != 0,
                        folderIds = jsonToStringList(c.getString(iFolderIds)),
                        contactTag = c.getStringOrNull(iContactTag),
                        isPinned = c.getInt(iIsPinned) != 0,
                        pinOrder = c.getLongOrNull(iPinOrder),
                        isArchived = c.getInt(iIsArchived) != 0,
                        isMuted = c.getInt(iIsMuted) != 0,
                        isVaultLocked = c.getInt(iIsVaultLocked) != 0,
                        unreadCount = c.getInt(iUnreadCount),
                        lastMessageId = c.getStringOrNull(iLastMsgId),
                        lastMessagePreview = c.getString(iLastMsgPreview),
                        lastMessageAtMs = c.getLong(iLastMsgAt),
                        lastSimSlot = c.getIntOrNull(iLastSimSlot),
                        lastTransport = enumOrDefault(c.getString(iLastTransport), MessageTransport.SMS),
                        rcsCapable = c.getInt(iRcsCapable) != 0,
                        draftText = c.getStringOrNull(iDraftText),
                        deletedAtMs = c.getLongOrNull(iDeletedAt),
                        note = if (iNote >= 0) c.getStringOrNull(iNote) else null
                    )
                )
            }
        }
        return result
    }

    /**
     * Searches non-vault message bodies using Android-native SQLite FTS4 prefix matching.
     * Lowercases alphanumeric tokens so uppercase `AND`/`OR`/`NOT`/`NEAR` cannot act as operators.
     * Returns `null` when FTS4 is unavailable, the query has no alphanumeric tokens,
     * or a query error occurs, allowing callers to fall back gracefully.
     */
    fun searchMessageIdsFts(
        query: String,
        conversationId: String? = null,
        limit: Int = 250
    ): Set<String>? {
        val tokens = FTS_TOKEN_REGEX.findAll(query).map { it.value.lowercase() }.toList()
        if (tokens.isEmpty() || limit <= 0) return null
        val matchExpr = tokens.joinToString(" ") { "$it*" }
        return runCatching {
            val ids = LinkedHashSet<String>()
            val sql = if (conversationId != null) {
                "SELECT message_id FROM $TABLE_MESSAGES_FTS WHERE body MATCH ? AND conversation_id = ? LIMIT ?"
            } else {
                "SELECT message_id FROM $TABLE_MESSAGES_FTS WHERE body MATCH ? LIMIT ?"
            }
            val args = if (conversationId != null) {
                arrayOf(matchExpr, conversationId, limit.toString())
            } else {
                arrayOf(matchExpr, limit.toString())
            }
            readableDatabase.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) {
                    ids.add(c.getString(0))
                }
            }
            ids
        }.getOrNull()
    }

    /**
     * Loads a chronological page of messages for [conversationId], fetching the latest [limit]
     * rows strictly older than [beforeReceivedAtMs] when supplied.
     */
    fun loadMessagesForConversationPaged(
        conversationId: String,
        limit: Int = 80,
        beforeReceivedAtMs: Long? = null
    ): List<Message> {
        if (limit <= 0) return emptyList()
        val sql = if (beforeReceivedAtMs != null) {
            "SELECT * FROM $TABLE_MESSAGES WHERE conversation_id = ? AND received_at_ms < ? ORDER BY received_at_ms DESC, sent_at_ms DESC LIMIT ?"
        } else {
            "SELECT * FROM $TABLE_MESSAGES WHERE conversation_id = ? ORDER BY received_at_ms DESC, sent_at_ms DESC LIMIT ?"
        }
        val args = if (beforeReceivedAtMs != null) {
            arrayOf(conversationId, beforeReceivedAtMs.toString(), limit.toString())
        } else {
            arrayOf(conversationId, limit.toString())
        }
        val pageDesc = ArrayList<Message>()
        readableDatabase.rawQuery(sql, args).use { c ->
            val cols = MessageColumnIndices(c)
            while (c.moveToNext()) {
                pageDesc.add(cursorToMessage(c, cols))
            }
        }
        return pageDesc.asReversed()
    }

    private class MessageColumnIndices(c: Cursor) {
        val iId = c.getColumnIndexOrThrow("id")
        val iConvId = c.getColumnIndexOrThrow("conversation_id")
        val iAndroidMsgId = c.getColumnIndexOrThrow("android_msg_id")
        val iRcsMsgId = c.getColumnIndexOrThrow("rcs_message_id")
        val iSender = c.getColumnIndexOrThrow("sender_address")
        val iRecipients = c.getColumnIndexOrThrow("recipient_addresses_json")
        val iBody = c.getColumnIndexOrThrow("body")
        val iDirection = c.getColumnIndexOrThrow("direction")
        val iStatus = c.getColumnIndexOrThrow("status")
        val iTransport = c.getColumnIndexOrThrow("transport")
        val iSentAt = c.getColumnIndexOrThrow("sent_at_ms")
        val iReceivedAt = c.getColumnIndexOrThrow("received_at_ms")
        val iSimSubId = c.getColumnIndexOrThrow("sim_subscription_id")
        val iSimSlot = c.getColumnIndexOrThrow("sim_slot")
        val iIsRead = c.getColumnIndexOrThrow("is_read")
        val iIsStarred = c.getColumnIndexOrThrow("is_starred")
        val iIsVaultEnc = c.getColumnIndexOrThrow("is_vault_encrypted")
        val iEditedAt = c.getColumnIndexOrThrow("edited_at_ms")
        val iReplyTo = c.getColumnIndexOrThrow("reply_to_message_id")
        val iDeletedAt = c.getColumnIndexOrThrow("deleted_at_ms")
        val iDedupKey = c.getColumnIndexOrThrow("dedup_key")
        val iAttachments = c.getColumnIndexOrThrow("attachments_json")
        val iReactions = c.getColumnIndexOrThrow("reactions_json")
        val iErrorMsg = c.getColumnIndexOrThrow("error_message")
        val iNote = c.getColumnIndex("note")
    }

    private fun cursorToMessage(c: Cursor, cols: MessageColumnIndices): Message = Message(
        id = c.getString(cols.iId),
        conversationId = c.getString(cols.iConvId),
        androidMsgId = c.getLongOrNull(cols.iAndroidMsgId),
        rcsMessageId = c.getStringOrNull(cols.iRcsMsgId),
        senderAddress = c.getString(cols.iSender),
        recipientAddresses = jsonToStringList(c.getString(cols.iRecipients)),
        body = c.getString(cols.iBody),
        direction = enumOrDefault(c.getString(cols.iDirection), MessageDirection.INCOMING),
        status = enumOrDefault(c.getString(cols.iStatus), MessageStatus.DELIVERED),
        transport = enumOrDefault(c.getString(cols.iTransport), MessageTransport.SMS),
        timestamps = TimestampInfo(
            sentAtMs = c.getLong(cols.iSentAt),
            receivedAtMs = c.getLong(cols.iReceivedAt)
        ),
        simSubscriptionId = c.getIntOrNull(cols.iSimSubId),
        simSlot = c.getIntOrNull(cols.iSimSlot),
        isRead = c.getInt(cols.iIsRead) != 0,
        isStarred = c.getInt(cols.iIsStarred) != 0,
        isVaultEncrypted = c.getInt(cols.iIsVaultEnc) != 0,
        editedAtMs = c.getLongOrNull(cols.iEditedAt),
        replyToMessageId = c.getStringOrNull(cols.iReplyTo),
        deletedAtMs = c.getLongOrNull(cols.iDeletedAt),
        dedupKey = c.getString(cols.iDedupKey),
        attachments = jsonToAttachments(c.getString(cols.iAttachments)),
        reactions = jsonToReactions(c.getString(cols.iReactions)),
        errorMessage = c.getStringOrNull(cols.iErrorMsg),
        note = if (cols.iNote >= 0) c.getStringOrNull(cols.iNote) else null
    )

    private fun loadMessagesByConversation(db: SQLiteDatabase): Map<String, List<Message>> {
        val grouped = LinkedHashMap<String, MutableList<Message>>()
        db.rawQuery(
            "SELECT * FROM $TABLE_MESSAGES ORDER BY conversation_id ASC, received_at_ms ASC, sent_at_ms ASC",
            null
        ).use { c ->
            val cols = MessageColumnIndices(c)
            while (c.moveToNext()) {
                val msg = cursorToMessage(c, cols)
                grouped.getOrPut(msg.conversationId) { ArrayList() }.add(msg)
            }
        }
        return grouped
    }

    private fun loadFolders(db: SQLiteDatabase): List<CustomFolder> {
        val result = ArrayList<CustomFolder>()
        db.rawQuery("SELECT * FROM $TABLE_FOLDERS ORDER BY sort_order ASC, created_at_ms ASC", null).use { c ->
            val iId = c.getColumnIndexOrThrow("id")
            val iName = c.getColumnIndexOrThrow("name")
            val iColor = c.getColumnIndexOrThrow("color_argb")
            val iIcon = c.getColumnIndexOrThrow("icon_name")
            val iSort = c.getColumnIndexOrThrow("sort_order")
            val iCreated = c.getColumnIndexOrThrow("created_at_ms")

            while (c.moveToNext()) {
                result.add(
                    CustomFolder(
                        id = c.getString(iId),
                        name = c.getString(iName),
                        colorArgb = c.getLong(iColor),
                        iconName = c.getStringOrNull(iIcon),
                        sortOrder = c.getInt(iSort),
                        createdAtMs = c.getLong(iCreated)
                    )
                )
            }
        }
        return result
    }

    private fun loadCustomizations(db: SQLiteDatabase): Map<String, ThreadCustomization> {
        val result = LinkedHashMap<String, ThreadCustomization>()
        db.rawQuery("SELECT * FROM $TABLE_CUSTOMIZATIONS", null).use { c ->
            val iConvId = c.getColumnIndexOrThrow("conversation_id")
            val iOutArgb = c.getColumnIndexOrThrow("bubble_outgoing_argb")
            val iInArgb = c.getColumnIndexOrThrow("bubble_incoming_argb")
            val iRingtone = c.getColumnIndexOrThrow("ringtone_uri")
            val iReminder = c.getColumnIndexOrThrow("repeat_reminder_minutes")
            val iVip = c.getColumnIndexOrThrow("is_vip")
            val iDefaultSim = c.getColumnIndexOrThrow("default_sim_subscription_id")
            val iTransport = c.getColumnIndexOrThrow("preferred_transport")
            val iRedaction = c.getColumnIndexOrThrow("redaction_override")
            val iSkinId = c.getColumnIndex("skin_id")
            val iScrimAlpha = c.getColumnIndex("wallpaper_scrim_alpha")
            val iCustomPath = c.getColumnIndex("custom_wallpaper_path")

            while (c.moveToNext()) {
                val convId = c.getString(iConvId)
                result[convId] = ThreadCustomization(
                    conversationId = convId,
                    bubbleOutgoingArgb = c.getLongOrNull(iOutArgb),
                    bubbleIncomingArgb = c.getLongOrNull(iInArgb),
                    ringtoneUri = c.getStringOrNull(iRingtone),
                    repeatReminderMinutes = c.getIntOrNull(iReminder),
                    isVip = c.getInt(iVip) != 0,
                    defaultSimSubscriptionId = c.getIntOrNull(iDefaultSim),
                    preferredTransport = c.getStringOrNull(iTransport)?.let { enumOrNull<MessageTransport>(it) },
                    redactionOverride = c.getStringOrNull(iRedaction)?.let { enumOrNull<LockScreenRedaction>(it) },
                    skinId = if (iSkinId >= 0) c.getStringOrNull(iSkinId) else null,
                    wallpaperScrimAlpha = if (iScrimAlpha >= 0) c.getFloatOrNull(iScrimAlpha) else null,
                    customWallpaperPath = if (iCustomPath >= 0) c.getStringOrNull(iCustomPath) else null
                )
            }
        }
        return result
    }

    private fun loadSpamRules(db: SQLiteDatabase): List<SpamRule> {
        val result = ArrayList<SpamRule>()
        db.rawQuery("SELECT * FROM $TABLE_SPAM_RULES ORDER BY created_at_ms ASC", null).use { c ->
            val iId = c.getColumnIndexOrThrow("id")
            val iName = c.getColumnIndexOrThrow("name")
            val iKind = c.getColumnIndexOrThrow("kind")
            val iTarget = c.getColumnIndexOrThrow("target")
            val iPattern = c.getColumnIndexOrThrow("pattern")
            val iCase = c.getColumnIndexOrThrow("case_sensitive")
            val iEnabled = c.getColumnIndexOrThrow("enabled")
            val iWeight = c.getColumnIndexOrThrow("score_weight")
            val iPack = c.getColumnIndexOrThrow("preset_pack")
            val iCreated = c.getColumnIndexOrThrow("created_at_ms")

            while (c.moveToNext()) {
                result.add(
                    SpamRule(
                        id = c.getString(iId),
                        name = c.getString(iName),
                        kind = enumOrDefault(c.getString(iKind), SpamRuleKind.KEYWORD),
                        target = enumOrDefault(c.getString(iTarget), SpamTargetField.BODY),
                        pattern = c.getString(iPattern),
                        caseSensitive = c.getInt(iCase) != 0,
                        enabled = c.getInt(iEnabled) != 0,
                        scoreWeight = c.getInt(iWeight),
                        presetPack = c.getStringOrNull(iPack)?.let { enumOrNull<SpamPresetPack>(it) },
                        createdAtMs = c.getLong(iCreated)
                    )
                )
            }
        }
        return result
    }

    private fun loadWhitelist(db: SQLiteDatabase): Set<String> {
        val result = LinkedHashSet<String>()
        db.rawQuery("SELECT address FROM $TABLE_WHITELIST ORDER BY address ASC", null).use { c ->
            while (c.moveToNext()) {
                result.add(c.getString(0))
            }
        }
        return result
    }

    private fun loadScheduledMessages(db: SQLiteDatabase): List<ScheduledMessage> {
        val result = ArrayList<ScheduledMessage>()
        db.rawQuery("SELECT * FROM $TABLE_SCHEDULED_MESSAGES ORDER BY scheduled_for_ms ASC", null).use { c ->
            val iId = c.getColumnIndexOrThrow("id")
            val iConvId = c.getColumnIndexOrThrow("conversation_id")
            val iRecipients = c.getColumnIndexOrThrow("recipient_addresses_json")
            val iBody = c.getColumnIndexOrThrow("body")
            val iSimSubId = c.getColumnIndexOrThrow("sim_subscription_id")
            val iTransport = c.getColumnIndexOrThrow("transport")
            val iScheduledFor = c.getColumnIndexOrThrow("scheduled_for_ms")
            val iRecurrence = c.getColumnIndexOrThrow("recurrence")
            val iIsActive = c.getColumnIndexOrThrow("is_active")
            val iLastSent = c.getColumnIndexOrThrow("last_sent_at_ms")
            val iCreated = c.getColumnIndexOrThrow("created_at_ms")

            while (c.moveToNext()) {
                result.add(
                    ScheduledMessage(
                        id = c.getString(iId),
                        conversationId = c.getString(iConvId),
                        recipientAddresses = jsonToStringList(c.getString(iRecipients)),
                        body = c.getString(iBody),
                        simSubscriptionId = c.getIntOrNull(iSimSubId),
                        transport = enumOrDefault(c.getString(iTransport), MessageTransport.SMS),
                        scheduledForMs = c.getLong(iScheduledFor),
                        recurrence = enumOrDefault(c.getString(iRecurrence), Recurrence.ONCE),
                        isActive = c.getInt(iIsActive) != 0,
                        lastSentAtMs = c.getLongOrNull(iLastSent),
                        createdAtMs = c.getLong(iCreated)
                    )
                )
            }
        }
        return result
    }

    private fun loadCloudTargets(db: SQLiteDatabase): List<CloudBackupTarget> {
        val result = ArrayList<CloudBackupTarget>()
        db.rawQuery("SELECT * FROM $TABLE_CLOUD_TARGETS ORDER BY provider ASC, folder_display_name ASC", null).use { c ->
            val iTreeUri = c.getColumnIndexOrThrow("tree_uri")
            val iProvider = c.getColumnIndexOrThrow("provider")
            val iDisplayName = c.getColumnIndexOrThrow("folder_display_name")
            val iLastAt = c.getColumnIndexOrThrow("last_backup_at_ms")
            val iLastFile = c.getColumnIndexOrThrow("last_backup_file_name")
            val iLastSize = c.getColumnIndexOrThrow("last_backup_byte_size")
            val iLastError = c.getColumnIndexOrThrow("last_error")

            while (c.moveToNext()) {
                result.add(
                    CloudBackupTarget(
                        provider = enumOrDefault(c.getString(iProvider), CloudBackupProvider.CUSTOM_FOLDER),
                        treeUri = c.getString(iTreeUri),
                        folderDisplayName = c.getString(iDisplayName),
                        lastBackupAtMs = c.getLongOrNull(iLastAt),
                        lastBackupFileName = c.getStringOrNull(iLastFile),
                        lastBackupByteSize = c.getLong(iLastSize),
                        lastError = c.getStringOrNull(iLastError)
                    )
                )
            }
        }
        return result
    }

    private fun bindConversation(stmt: SQLiteStatement, conv: Conversation) {
        stmt.clearBindings()
        stmt.bindString(1, conv.id)
        stmt.bindNullableLong(2, conv.androidThreadId)
        stmt.bindString(3, stringListToJson(conv.participants))
        stmt.bindNullableString(4, conv.displayName)
        stmt.bindLong(5, if (conv.isGroup) 1L else 0L)
        stmt.bindString(6, conv.category.name)
        stmt.bindLong(7, if (conv.categoryManualOverride) 1L else 0L)
        stmt.bindString(8, stringListToJson(conv.folderIds))
        stmt.bindNullableString(9, conv.contactTag)
        stmt.bindLong(10, if (conv.isPinned) 1L else 0L)
        stmt.bindNullableLong(11, conv.pinOrder)
        stmt.bindLong(12, if (conv.isArchived) 1L else 0L)
        stmt.bindLong(13, if (conv.isMuted) 1L else 0L)
        stmt.bindLong(14, if (conv.isVaultLocked) 1L else 0L)
        stmt.bindLong(15, conv.unreadCount.toLong())
        stmt.bindNullableString(16, conv.lastMessageId)
        stmt.bindString(17, conv.lastMessagePreview)
        stmt.bindLong(18, conv.lastMessageAtMs)
        stmt.bindNullableInt(19, conv.lastSimSlot)
        stmt.bindString(20, conv.lastTransport.name)
        stmt.bindLong(21, if (conv.rcsCapable) 1L else 0L)
        stmt.bindNullableString(22, conv.draftText)
        stmt.bindNullableLong(23, conv.deletedAtMs)
        stmt.bindNullableString(24, conv.note)
    }

    private fun bindMessage(stmt: SQLiteStatement, conversationId: String, msg: Message) {
        stmt.clearBindings()
        stmt.bindString(1, msg.id)
        stmt.bindString(2, conversationId)
        stmt.bindNullableLong(3, msg.androidMsgId)
        stmt.bindNullableString(4, msg.rcsMessageId)
        stmt.bindString(5, msg.senderAddress)
        stmt.bindString(6, stringListToJson(msg.recipientAddresses))
        stmt.bindString(7, msg.body)
        stmt.bindString(8, msg.direction.name)
        stmt.bindString(9, msg.status.name)
        stmt.bindString(10, msg.transport.name)
        stmt.bindLong(11, msg.timestamps.sentAtMs)
        stmt.bindLong(12, msg.timestamps.receivedAtMs)
        stmt.bindNullableInt(13, msg.simSubscriptionId)
        stmt.bindNullableInt(14, msg.simSlot)
        stmt.bindLong(15, if (msg.isRead) 1L else 0L)
        stmt.bindLong(16, if (msg.isStarred) 1L else 0L)
        stmt.bindLong(17, if (msg.isVaultEncrypted) 1L else 0L)
        stmt.bindNullableLong(18, msg.editedAtMs)
        stmt.bindNullableString(19, msg.replyToMessageId)
        stmt.bindNullableLong(20, msg.deletedAtMs)
        stmt.bindString(21, msg.dedupKey)
        stmt.bindString(22, attachmentsToJson(msg.attachments))
        stmt.bindString(23, reactionsToJson(msg.reactions))
        stmt.bindNullableString(24, msg.errorMessage)
        stmt.bindNullableString(25, msg.note)
    }

    private fun folderToContentValues(folder: CustomFolder): ContentValues = ContentValues(6).apply {
        put("id", folder.id)
        put("name", folder.name)
        put("color_argb", folder.colorArgb)
        putNullableString("icon_name", folder.iconName)
        put("sort_order", folder.sortOrder)
        put("created_at_ms", folder.createdAtMs)
    }

    private fun customizationToContentValues(
        conversationId: String,
        c: ThreadCustomization
    ): ContentValues = ContentValues(12).apply {
        put("conversation_id", conversationId)
        putNullableLong("bubble_outgoing_argb", c.bubbleOutgoingArgb)
        putNullableLong("bubble_incoming_argb", c.bubbleIncomingArgb)
        putNullableString("ringtone_uri", c.ringtoneUri)
        putNullableInt("repeat_reminder_minutes", c.repeatReminderMinutes)
        put("is_vip", if (c.isVip) 1 else 0)
        putNullableInt("default_sim_subscription_id", c.defaultSimSubscriptionId)
        putNullableString("preferred_transport", c.preferredTransport?.name)
        putNullableString("redaction_override", c.redactionOverride?.name)
        putNullableString("skin_id", c.skinId)
        putNullableFloat("wallpaper_scrim_alpha", c.wallpaperScrimAlpha)
        putNullableString("custom_wallpaper_path", c.customWallpaperPath)
    }

    private fun spamRuleToContentValues(rule: SpamRule): ContentValues = ContentValues(10).apply {
        put("id", rule.id)
        put("name", rule.name)
        put("kind", rule.kind.name)
        put("target", rule.target.name)
        put("pattern", rule.pattern)
        put("case_sensitive", if (rule.caseSensitive) 1 else 0)
        put("enabled", if (rule.enabled) 1 else 0)
        put("score_weight", rule.scoreWeight)
        putNullableString("preset_pack", rule.presetPack?.name)
        put("created_at_ms", rule.createdAtMs)
    }

    private fun scheduledMessageToContentValues(msg: ScheduledMessage): ContentValues = ContentValues(11).apply {
        put("id", msg.id)
        put("conversation_id", msg.conversationId)
        put("recipient_addresses_json", stringListToJson(msg.recipientAddresses))
        put("body", msg.body)
        putNullableInt("sim_subscription_id", msg.simSubscriptionId)
        put("transport", msg.transport.name)
        put("scheduled_for_ms", msg.scheduledForMs)
        put("recurrence", msg.recurrence.name)
        put("is_active", if (msg.isActive) 1 else 0)
        putNullableLong("last_sent_at_ms", msg.lastSentAtMs)
        put("created_at_ms", msg.createdAtMs)
    }

    private fun cloudTargetToContentValues(target: CloudBackupTarget): ContentValues = ContentValues(7).apply {
        put("tree_uri", target.treeUri)
        put("provider", target.provider.name)
        put("folder_display_name", target.folderDisplayName)
        putNullableLong("last_backup_at_ms", target.lastBackupAtMs)
        putNullableString("last_backup_file_name", target.lastBackupFileName)
        put("last_backup_byte_size", target.lastBackupByteSize)
        putNullableString("last_error", target.lastError)
    }

    companion object {
        const val DATABASE_NAME = "vela_messages.db"
        const val DATABASE_VERSION = 5

        private const val TABLE_CONVERSATIONS = "conversations"
        private const val TABLE_MESSAGES = "messages"
        private const val TABLE_MESSAGES_FTS = "messages_fts"
        private val FTS_TOKEN_REGEX = Regex("[\\p{L}\\p{N}]+")
        private const val TABLE_FOLDERS = "folders"
        private const val TABLE_CUSTOMIZATIONS = "customizations"
        private const val TABLE_SPAM_RULES = "spam_rules"
        private const val TABLE_WHITELIST = "whitelist"
        private const val TABLE_SCHEDULED_MESSAGES = "scheduled_messages"
        private const val TABLE_CLOUD_TARGETS = "cloud_backup_targets"
        private const val TABLE_PINNED_SNIPPETS = "pinned_snippets"
        private const val TABLE_KV_META = "kv_meta"

        private const val META_SCHEMA_VERSION = "schema_version"
        private const val META_LAST_SAVED_AT_MS = "last_saved_at_ms"

        private val INSERT_CONVERSATION_SQL = """
            INSERT OR REPLACE INTO $TABLE_CONVERSATIONS (
                id, android_thread_id, participants_json, display_name, is_group,
                category, category_manual_override, folder_ids_json, contact_tag,
                is_pinned, pin_order, is_archived, is_muted, is_vault_locked,
                unread_count, last_message_id, last_message_preview, last_message_at_ms,
                last_sim_slot, last_transport, rcs_capable, draft_text, deleted_at_ms, note
            ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
        """.trimIndent()

        private val INSERT_MESSAGE_SQL = """
            INSERT OR REPLACE INTO $TABLE_MESSAGES (
                id, conversation_id, android_msg_id, rcs_message_id, sender_address,
                recipient_addresses_json, body, direction, status, transport,
                sent_at_ms, received_at_ms, sim_subscription_id, sim_slot,
                is_read, is_starred, is_vault_encrypted, edited_at_ms, reply_to_message_id,
                deleted_at_ms, dedup_key, attachments_json, reactions_json, error_message, note
            ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
        """.trimIndent()

        internal fun stringListToJson(items: List<String>): String =
            stringListToJsonArray(items).toString()

        internal fun stringListToJsonArray(items: List<String>): JSONArray {
            val array = JSONArray()
            for (item in items) {
                array.put(item)
            }
            return array
        }

        internal fun jsonToStringList(json: String): List<String> =
            jsonArrayToStringList(JSONArray(json))

        internal fun jsonArrayToStringList(array: JSONArray): List<String> {
            val list = ArrayList<String>(array.length())
            for (i in 0 until array.length()) {
                list.add(array.getString(i))
            }
            return list
        }

        internal fun attachmentsToJson(items: List<Attachment>): String =
            attachmentsToJsonArray(items).toString()

        internal fun attachmentsToJsonArray(items: List<Attachment>): JSONArray {
            val array = JSONArray()
            for (att in items) {
                array.put(
                    JSONObject().apply {
                        put("id", att.id)
                        put("messageId", att.messageId)
                        put("mimeType", att.mimeType)
                        putNullable("fileName", att.fileName)
                        put("localUri", att.localUri)
                        put("byteSize", att.byteSize)
                        putNullable("thumbnailUri", att.thumbnailUri)
                        putNullable("width", att.width)
                        putNullable("height", att.height)
                        putNullable("durationMs", att.durationMs)
                        put("isEncrypted", att.isEncrypted)
                    }
                )
            }
            return array
        }

        internal fun jsonToAttachments(json: String): List<Attachment> =
            jsonArrayToAttachments(JSONArray(json))

        internal fun jsonArrayToAttachments(array: JSONArray): List<Attachment> {
            val list = ArrayList<Attachment>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                list.add(
                    Attachment(
                        id = obj.getString("id"),
                        messageId = obj.getString("messageId"),
                        mimeType = obj.getString("mimeType"),
                        fileName = obj.optStringOrNull("fileName"),
                        localUri = obj.getString("localUri"),
                        byteSize = obj.optLong("byteSize", 0L),
                        thumbnailUri = obj.optStringOrNull("thumbnailUri"),
                        width = obj.optIntOrNull("width"),
                        height = obj.optIntOrNull("height"),
                        durationMs = obj.optLongOrNull("durationMs"),
                        isEncrypted = obj.optBoolean("isEncrypted", false)
                    )
                )
            }
            return list
        }

        internal fun reactionsToJson(items: List<Reaction>): String =
            reactionsToJsonArray(items).toString()

        internal fun reactionsToJsonArray(items: List<Reaction>): JSONArray {
            val array = JSONArray()
            for (reaction in items) {
                array.put(
                    JSONObject().apply {
                        put("id", reaction.id)
                        put("messageId", reaction.messageId)
                        put("emoji", reaction.emoji)
                        put("sender", reaction.sender)
                        put("source", reaction.source.name)
                        put("createdAtMs", reaction.createdAtMs)
                    }
                )
            }
            return array
        }

        internal fun jsonToReactions(json: String): List<Reaction> =
            jsonArrayToReactions(JSONArray(json))

        internal fun jsonArrayToReactions(array: JSONArray): List<Reaction> {
            val list = ArrayList<Reaction>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                list.add(
                    Reaction(
                        id = obj.getString("id"),
                        messageId = obj.getString("messageId"),
                        emoji = obj.getString("emoji"),
                        sender = obj.getString("sender"),
                        source = enumOrDefault(obj.optString("source", ""), ReactionSource.LOCAL),
                        createdAtMs = obj.optLong("createdAtMs", 0L)
                    )
                )
            }
            return list
        }

        internal inline fun <reified T : Enum<T>> enumOrDefault(name: String, default: T): T =
            enumValues<T>().firstOrNull { it.name == name } ?: default

        internal inline fun <reified T : Enum<T>> enumOrNull(name: String): T? =
            enumValues<T>().firstOrNull { it.name == name }
    }
}

private fun Cursor.getStringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)
private fun Cursor.getLongOrNull(index: Int): Long? = if (isNull(index)) null else getLong(index)
private fun Cursor.getIntOrNull(index: Int): Int? = if (isNull(index)) null else getInt(index)
private fun Cursor.getFloatOrNull(index: Int): Float? = if (isNull(index)) null else getFloat(index)

private fun SQLiteStatement.bindNullableString(index: Int, value: String?) {
    if (value != null) bindString(index, value) else bindNull(index)
}

private fun SQLiteStatement.bindNullableLong(index: Int, value: Long?) {
    if (value != null) bindLong(index, value) else bindNull(index)
}

private fun SQLiteStatement.bindNullableInt(index: Int, value: Int?) {
    if (value != null) bindLong(index, value.toLong()) else bindNull(index)
}

private fun ContentValues.putNullableString(key: String, value: String?) {
    if (value != null) put(key, value) else putNull(key)
}

private fun ContentValues.putNullableLong(key: String, value: Long?) {
    if (value != null) put(key, value) else putNull(key)
}

private fun ContentValues.putNullableInt(key: String, value: Int?) {
    if (value != null) put(key, value) else putNull(key)
}

private fun ContentValues.putNullableFloat(key: String, value: Float?) {
    if (value != null) put(key, value) else putNull(key)
}

internal fun JSONObject.putNullable(key: String, value: Any?) {
    if (value != null) put(key, value) else put(key, JSONObject.NULL)
}

internal fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) getString(key) else null

internal fun JSONObject.optLongOrNull(key: String): Long? =
    if (has(key) && !isNull(key)) getLong(key) else null

internal fun JSONObject.optIntOrNull(key: String): Int? =
    if (has(key) && !isNull(key)) getInt(key) else null

internal fun JSONObject.optFloatOrNull(key: String): Float? =
    if (has(key) && !isNull(key)) getDouble(key).toFloat() else null
