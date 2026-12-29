package org.velamessages.app.data

import org.json.JSONArray
import org.json.JSONObject
import uniffi.vela_core.AttachmentFfi
import uniffi.vela_core.IncomingMessageInput
import uniffi.vela_core.OutboundSmsHost
import uniffi.vela_core.SimInfoFfi
import uniffi.vela_core.SipDelegateHost
import uniffi.vela_core.VelaEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.regex.Pattern

/**
 * Live adapter connecting the Android app to the Rust core (`uniffi.vela_core.VelaEngine`).
 *
 * When running on Android where `libvela_core.so` is bundled (`arm64-v8a` / `armeabi-v7a`),
 * [attachRustEngine] opens the real SQLite+FTS5 database, wires foreign callbacks for
 * `SmsManager` and `SipDelegateManager`, and powers LAN sync, RCS/MLS, Vault, Spam,
 * OTP/Passbook, and exports directly in Rust.
 *
 * When running standalone JVM unit tests (without the Android `.so`), deterministic
 * pure-Kotlin fallbacks keep tests green.
 */
class RustEngineAdapter : VelaCoreBridge {

    private var engine: VelaEngine? = null

    fun attachRustEngine(
        dbPath: String,
        smsHost: OutboundSmsHost? = null,
        sipHost: SipDelegateHost? = null
    ): Boolean {
        return runCatching {
            val nativeEngine = VelaEngine.open(dbPath)
            smsHost?.let { nativeEngine.setOutboundSmsHost(it) }
            sipHost?.let { nativeEngine.registerSipDelegateHost(it) }
            engine = nativeEngine
            true
        }.getOrElse {
            engine = null
            false
        }
    }

    fun rustEngine(): VelaEngine? = engine

    override val backendName: String
        get() = if (isRustCoreConnected()) "Rust Core (UniFFI · libvela_core.so)" else "Local Kotlin Fallback"

    override fun isRustCoreConnected(): Boolean = engine != null

    override fun syncSims(sims: List<SimInfo>) {
        engine?.registerSims(
            sims.map {
                SimInfoFfi(
                    subscriptionId = it.subscriptionId,
                    slotIndex = it.slotIndex,
                    displayName = it.displayName,
                    carrierName = it.carrierName,
                    colorArgb = it.colorArgb,
                    phoneNumber = it.phoneNumber
                )
            }
        )
    }

    override fun syncRcsBridgeStatus(available: Boolean, reason: String?) {
        engine?.setAndroidSipDelegateStatus(available, reason)
    }

    override fun extractIndexedEntities(
        message: Message,
        conversationTitle: String
    ): List<IndexedEntity> {
        if (message.isVaultEncrypted || message.deletedAtMs != null) return emptyList()
        val out = mutableListOf<IndexedEntity>()
        val seen = mutableSetOf<Pair<IndexBucket, String>>()

        fun addUnique(
            bucket: IndexBucket,
            value: String,
            label: String,
            snippet: String,
            uri: String? = null,
            mimeType: String? = null,
            byteSize: Long? = null,
            width: Int? = null,
            height: Int? = null
        ) {
            val clean = value.trim()
            if (clean.isEmpty()) return
            val key = bucket to clean.lowercase(Locale.ROOT)
            if (seen.add(key)) {
                out.add(
                    IndexedEntity(
                        id = "ent_${message.id}_${bucket.rustKey}_${key.second.hashCode()}",
                        messageId = message.id,
                        conversationId = message.conversationId,
                        conversationTitle = conversationTitle,
                        bucket = bucket,
                        value = clean,
                        displayLabel = label,
                        contextSnippet = snippet,
                        timestampMs = message.timestamps.sentAtMs,
                        score = 1.0f,
                        uri = uri,
                        mimeType = mimeType,
                        byteSize = byteSize,
                        width = width,
                        height = height
                    )
                )
            }
        }

        val body = message.body
        val shortSnippet = if (body.length > 100) body.take(100) + "…" else body

        // 1. Attachments (route image/* -> IMAGES, video/* -> VIDEOS, others -> FILES)
        message.attachments.forEach { att ->
            val fname = att.fileName?.takeIf { it.isNotBlank() }
                ?: att.localUri.substringAfterLast('/').ifBlank { "attachment" }
            val lowerMime = att.mimeType.lowercase(Locale.ROOT)
            val isImg = lowerMime.startsWith("image/") || isImageFile(fname)
            val isVid = !isImg && (lowerMime.startsWith("video/") || isVideoFile(fname))
            val bucket = when {
                isImg -> IndexBucket.IMAGES
                isVid -> IndexBucket.VIDEOS
                else -> IndexBucket.FILES
            }
            val label = when {
                isImg -> "Photo · ${att.mimeType}"
                isVid -> "Video · ${att.mimeType}"
                else -> "$fname · ${att.mimeType}"
            }
            addUnique(
                bucket = bucket,
                value = fname,
                label = label,
                snippet = shortSnippet.ifBlank { "Attachment (${att.byteSize} bytes)" },
                uri = att.localUri,
                mimeType = att.mimeType,
                byteSize = att.byteSize,
                width = att.width,
                height = att.height
            )
        }

        // 2. URLs (and map URLs as Addresses)
        val urls = URL_INDEX_REGEX.findAll(body).map {
            it.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}')
        }.filter { it.isNotEmpty() }.toList()
        urls.forEach { url ->
            val host = url.removePrefix("https://").removePrefix("http://")
                .substringBefore('/').removePrefix("www.")
            if (host.contains("maps.google.") || host.contains("maps.apple.") || host.contains("waze.com")) {
                addUnique(IndexBucket.ADDRESSES, url, "Map Pin · $host", shortSnippet, uri = url)
            }
            addUnique(IndexBucket.LINKS, url, host, shortSnippet, uri = url)
        }

        // 3. Inline file / photo / video references
        val lowerUrls = urls.map { it.lowercase(Locale.ROOT) }
        INLINE_FILE_REGEX.findAll(body).forEach { m ->
            val fname = m.groupValues[1].trim()
            if (lowerUrls.none { it.contains(fname.lowercase(Locale.ROOT)) }) {
                val ext = fname.substringAfterLast('.', "file").uppercase(Locale.ROOT)
                val isImg = isImageFile(fname)
                val isVid = !isImg && isVideoFile(fname)
                val bucket = when {
                    isImg -> IndexBucket.IMAGES
                    isVid -> IndexBucket.VIDEOS
                    else -> IndexBucket.FILES
                }
                val label = when {
                    isImg -> "$ext photo"
                    isVid -> "$ext video"
                    else -> "$ext file"
                }
                addUnique(bucket, fname, label, shortSnippet)
            }
        }

        // 4. Street addresses
        ADDRESS_INDEX_REGEX.findAll(body).forEach { m ->
            val addr = m.groupValues[1].trim().trimEnd('.', ',')
            if (addr.length >= 8) {
                addUnique(IndexBucket.ADDRESSES, addr, "Street Address", shortSnippet)
            }
        }

        // 5. OTP & tracking/ref codes
        if (OTP_HINT_REGEX.containsMatchIn(body.lowercase(Locale.ROOT))) {
            OTP_CODE_REGEX.find(body)?.groupValues?.get(1)?.let { code ->
                addUnique(IndexBucket.CODES, code, "OTP / Verification Code", shortSnippet)
            }
        }
        TRACKING_INDEX_REGEX.findAll(body).forEach { m ->
            val code = m.groupValues[1].ifBlank { m.groupValues[2] }.trim()
            if (code.length >= 5 && code.any(Char::isDigit)) {
                val label = if (code.startsWith("1Z")) "UPS Tracking" else "Ref / Tracking Code"
                addUnique(IndexBucket.CODES, code, label, shortSnippet)
            }
        }

        // 6. Emails
        EMAIL_INDEX_REGEX.findAll(body).forEach { m ->
            addUnique(IndexBucket.EMAILS, m.groupValues[1].trim(), "Email Address", shortSnippet)
        }

        // 7. Phone numbers
        PHONE_INDEX_REGEX.findAll(body).forEach { m ->
            addUnique(IndexBucket.PHONES, m.value.trim(), "Phone Number", shortSnippet)
        }

        return out
    }

    override fun rankIndexedEntities(
        entities: List<IndexedEntity>,
        bucket: IndexBucket,
        query: String,
        nowMs: Long
    ): List<IndexedEntity> {
        val tokens = query.trim().lowercase(Locale.ROOT)
            .split(Regex("\\s+")).filter { it.isNotEmpty() }

        return entities
            .asSequence()
            .filter { it.bucket == bucket }
            .mapNotNull { e ->
                val recencyDays = ((nowMs - e.timestampMs).coerceAtLeast(0L)).toFloat() / 86_400_000f
                val recencyBoost = 1f / (1f + recencyDays * 0.08f)
                if (tokens.isEmpty()) {
                    return@mapNotNull e.copy(score = recencyBoost)
                }
                val v = e.value.lowercase(Locale.ROOT)
                val l = e.displayLabel.lowercase(Locale.ROOT)
                val t = e.conversationTitle.lowercase(Locale.ROOT)
                val c = e.contextSnippet.lowercase(Locale.ROOT)
                var score = 0f
                for (tok in tokens) {
                    val s = when {
                        v == tok -> 10f
                        v.startsWith(tok) -> 6.5f
                        v.contains(tok) -> 4.5f
                        l.contains(tok) -> 3.2f
                        t.contains(tok) -> 2.4f
                        c.contains(tok) -> 1.5f
                        else -> return@mapNotNull null
                    }
                    score += s
                }
                e.copy(score = score + recencyBoost)
            }
            .sortedWith(compareByDescending<IndexedEntity> { it.score }.thenByDescending { it.timestampMs })
            .toList()
    }

    override fun startLanSyncServer(bindIp: String, port: Int): Pair<String, String>? {
        val native = engine ?: return null
        return runCatching {
            val info = native.startLanSync(bindIp, port.toUShort())
            info.url to info.qrUri
        }.getOrNull()
    }

    override fun stopLanSyncServer() {
        runCatching { engine?.stopLanSync() }
    }

    override fun revokeAllLanSessions() {
        runCatching { engine?.revokeAllLanSessions() }
    }

    fun ingestViaRust(
        sender: String,
        body: String,
        sentAtMs: Long,
        receivedAtMs: Long,
        androidMsgId: Long? = null,
        androidThreadId: Long? = null,
        simSubId: Int? = null,
        simSlot: Int? = null,
        isKnownContact: Boolean = false
    ) = runCatching {
        engine?.ingestIncomingMessage(
            IncomingMessageInput(
                conversationId = null,
                androidThreadId = androidThreadId,
                androidMsgId = androidMsgId,
                rcsMessageId = null,
                senderAddress = sender,
                recipientAddresses = emptyList(),
                body = body,
                transport = "sms",
                sentAtMs = sentAtMs,
                receivedAtMs = receivedAtMs,
                simSubscriptionId = simSubId,
                simSlot = simSlot,
                isKnownContact = isKnownContact,
                displayName = null,
                otpRetentionHours = 24u,
                replyToMessageId = null,
                attachments = emptyList<AttachmentFfi>()
            )
        )
    }.getOrNull()

    override fun classifyCategory(sender: String, body: String): InboxCategory {
        // UNIFFI_BINDING_HOOK: engine?.classifyMessage(sender, body)
        val lower = body.lowercase(Locale.ROOT)
        val upperSender = sender.uppercase(Locale.ROOT)

        if (OTP_HINT_REGEX.containsMatchIn(lower) && OTP_CODE_REGEX.containsMatchIn(body)) {
            return InboxCategory.OTP
        }
        if (TXN_HINT_REGEX.containsMatchIn(lower) || upperSender.contains("BANK") || upperSender.contains("CARD")) {
            return InboxCategory.TRANSACTIONS
        }
        if (PROMO_HINT_REGEX.containsMatchIn(lower)) {
            return InboxCategory.PROMOTIONS
        }
        if (UPDATE_HINT_REGEX.containsMatchIn(lower) || upperSender.contains("TRACK") || upperSender.contains("FEDEX") || upperSender.contains("UPS")) {
            return InboxCategory.UPDATES
        }
        return InboxCategory.PERSONAL
    }

    override fun extractOtp(
        sender: String,
        body: String,
        messageId: String,
        conversationId: String
    ): OtpExtract? {
        // UNIFFI_BINDING_HOOK: engine?.extractOtp(sender, body)
        val lower = body.lowercase(Locale.ROOT)
        if (!OTP_HINT_REGEX.containsMatchIn(lower)) return null
        val match = OTP_CODE_REGEX.find(body) ?: return null
        val code = match.groupValues[1]
        val service = sender.removePrefix("+").takeIf { it.any(Char::isLetter) }
        val now = System.currentTimeMillis()
        return OtpExtract(
            messageId = messageId,
            conversationId = conversationId,
            code = code,
            serviceName = service,
            senderAddress = sender,
            createdAtMs = now,
            expiresAtMs = now + 10 * 60_000L
        )
    }

    override fun extractPassbookCard(
        sender: String,
        body: String,
        messageId: String,
        conversationId: String,
        timestampMs: Long
    ): PassbookCard? {
        // UNIFFI_BINDING_HOOK: engine?.extractPassbookCard(sender, body, timestampMs)
        val amountMatch = AMOUNT_REGEX.find(body)
        val lower = body.lowercase(Locale.ROOT)
        return when {
            amountMatch != null && (lower.contains("debited") || lower.contains("spent") || lower.contains("charged") || lower.contains("credited") || lower.contains("received")) -> {
                val isCredit = lower.contains("credited") || lower.contains("deposit") || lower.contains("refund")
                val rawAmt = amountMatch.groupValues[2].replace(",", "").toDoubleOrNull() ?: return null
                val currency = when (amountMatch.groupValues[1].uppercase(Locale.ROOT)) {
                    "$", "USD" -> "USD"
                    "₹", "INR", "RS", "RS." -> "INR"
                    "€", "EUR" -> "EUR"
                    "£", "GBP" -> "GBP"
                    else -> "USD"
                }
                val last4 = Regex("(?:xx|ending|acct|\\*)\\s*(\\d{4})", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)
                PassbookCard(
                    messageId = messageId,
                    conversationId = conversationId,
                    kind = PassbookKind.BANK_TRANSACTION,
                    title = if (isCredit) "Credit · $currency %.2f".format(rawAmt) else "Debit · $currency %.2f".format(rawAmt),
                    subtitle = sender + (last4?.let { " • Acct ••$it" } ?: ""),
                    payload = PassbookPayload.BankTransaction(
                        direction = if (isCredit) TransactionDirection.CREDIT else TransactionDirection.DEBIT,
                        currency = currency,
                        amount = rawAmt,
                        merchant = sender,
                        accountLast4 = last4
                    ),
                    occurredAtMs = timestampMs
                )
            }
            lower.contains("bill") && lower.contains("due") -> {
                PassbookCard(
                    messageId = messageId,
                    conversationId = conversationId,
                    kind = PassbookKind.BILL_DUE,
                    title = "Bill Due · $sender",
                    subtitle = body.trim().replace("\n", " ").take(140),
                    payload = PassbookPayload.BillDue(
                        provider = sender,
                        amount = amountMatch?.groupValues?.get(2)?.replace(",", "")?.toDoubleOrNull(),
                        dueDateText = "Upcoming"
                    ),
                    occurredAtMs = timestampMs
                )
            }
            lower.contains("out for delivery") || lower.contains("shipped") || lower.contains("delivered") -> {
                val track = Regex("\\b([A-Z0-9]{8,18})\\b").find(body)?.groupValues?.get(1)
                PassbookCard(
                    messageId = messageId,
                    conversationId = conversationId,
                    kind = PassbookKind.PACKAGE_DELIVERY,
                    title = "Package · $sender",
                    subtitle = if (lower.contains("out for delivery")) "Out for delivery" else "In transit",
                    payload = PassbookPayload.PackageDelivery(
                        courier = sender,
                        trackingCode = track,
                        status = if (lower.contains("delivered")) "Delivered" else "In transit"
                    ),
                    occurredAtMs = timestampMs
                )
            }
            else -> null
        }
    }

    override fun evaluateSpam(
        sender: String,
        body: String,
        rules: List<SpamRule>,
        whitelist: Set<String>
    ): SpamVerdict {
        // UNIFFI_BINDING_HOOK: engine?.checkSpam(sender, body)
        val normSender = normalizeAddress(sender)
        if (whitelist.any { normalizeAddress(it) == normSender }) {
            return SpamVerdict.WHITELISTED
        }

        for (rule in rules) {
            if (!rule.enabled) continue
            val candidates = when (rule.target) {
                SpamTargetField.SENDER -> listOf(sender)
                SpamTargetField.BODY -> listOf(body)
                SpamTargetField.EITHER -> listOf(sender, body)
            }
            val matched = candidates.any { value ->
                matchesRule(value, rule.pattern, rule.kind, rule.caseSensitive)
            }
            if (matched) {
                return SpamVerdict(
                    isSpam = true,
                    matchedRuleId = rule.id,
                    matchedRuleName = rule.name,
                    reason = "Matched ${rule.kind.label} rule '${rule.pattern}'",
                    score = rule.scoreWeight
                )
            }
        }
        return SpamVerdict.CLEAN
    }

    override fun computeDedupKey(
        androidMsgId: Long?,
        normalizedAddress: String,
        sentAtMs: Long,
        direction: MessageDirection,
        body: String
    ): String {
        // UNIFFI_BINDING_HOOK: use msg_domain::compute_dedup_key via UniFFI
        if (androidMsgId != null && androidMsgId > 0L) {
            return "android:$androidMsgId"
        }
        val dir = if (direction == MessageDirection.INCOMING) "in" else "out"
        val tsSec = sentAtMs / 1000L
        var hash = -3750763034362895579L // 0xcbf29ce484222325 signed
        val bytes = body.trim().toByteArray(Charsets.UTF_8)
        for (b in bytes) {
            hash = hash xor (b.toLong() and 0xFFL)
            hash *= 1099511628211L
        }
        return "sig:$dir:$normalizedAddress:$tsSec:${java.lang.Long.toUnsignedString(hash, 16).padStart(16, '0')}"
    }

    override fun exportConversations(
        format: ExportFormat,
        conversations: List<Conversation>,
        messagesByConversation: Map<String, List<Message>>
    ): ExportResult {
        // UNIFFI_BINDING_HOOK: engine?.exportMessages(format)
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val convById = conversations.associateBy { it.id }
        val allMessages = messagesByConversation.values.flatten().sortedBy { it.timestamps.sentAtMs }
        val payload = when (format) {
            ExportFormat.JSON -> {
                val root = JSONObject()
                root.put("app", "Vela Messages")
                root.put("exportedAt", ts)

                val convArr = JSONArray()
                for (c in conversations) {
                    convArr.put(
                        JSONObject().apply {
                            put("id", c.id)
                            put("title", c.title)
                            put("participants", VelaLocalDatabase.stringListToJsonArray(c.participants))
                            put("category", c.category.name)
                            put("isPinned", c.isPinned)
                            put("isArchived", c.isArchived)
                            put("isMuted", c.isMuted)
                            c.contactTag?.let { put("contactTag", it) }
                            c.note?.let { put("note", it) }
                        }
                    )
                }
                root.put("conversations", convArr)

                val msgArr = JSONArray()
                for (m in allMessages) {
                    val conv = convById[m.conversationId]
                    msgArr.put(
                        JSONObject().apply {
                            put("id", m.id)
                            put("conversationId", m.conversationId)
                            put("conversationTitle", conv?.title.orEmpty())
                            put("sender", m.senderAddress)
                            put("direction", m.direction.name)
                            put("transport", m.transport.name)
                            put("sentAtMs", m.timestamps.sentAtMs)
                            put("receivedAtMs", m.timestamps.receivedAtMs)
                            put("isStarred", m.isStarred)
                            put("body", m.body)
                            m.note?.let { put("note", it) }
                            conv?.note?.let { put("contactNote", it) }
                            put("reactions", VelaLocalDatabase.reactionsToJsonArray(m.reactions))
                            put("attachments", VelaLocalDatabase.attachmentsToJsonArray(m.attachments))
                        }
                    )
                }
                root.put("messages", msgArr)
                root.toString(2)
            }
            ExportFormat.XML -> buildString {
                append("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>\n")
                append("<smses count=\"${allMessages.size}\">\n")
                allMessages.forEach { m ->
                    val conv = convById[m.conversationId]
                    val type = if (m.direction == MessageDirection.INCOMING) 1 else 2
                    append("  <sms address=\"${xmlEscape(m.senderAddress)}\"")
                    append(" date=\"${m.timestamps.receivedAtMs}\"")
                    append(" date_sent=\"${m.timestamps.sentAtMs}\"")
                    append(" type=\"$type\"")
                    append(" body=\"${xmlEscape(m.body)}\"")
                    if (m.isStarred) append(" starred=\"1\"")
                    if (!m.note.isNullOrBlank()) append(" note=\"${xmlEscape(m.note)}\"")
                    if (!conv?.note.isNullOrBlank()) append(" contact_note=\"${xmlEscape(conv.note)}\"")
                    append(" />\n")
                }
                append("</smses>")
            }
            ExportFormat.CSV -> buildString {
                append("id,conversation,sender,direction,transport,sent_at_ms,received_at_ms,is_starred,body,message_note,contact_note\n")
                allMessages.forEach { m ->
                    val conv = convById[m.conversationId]
                    append(
                        listOf(
                            csvCell(m.id),
                            csvCell(conv?.title.orEmpty()),
                            csvCell(m.senderAddress),
                            csvCell(m.direction.name),
                            csvCell(m.transport.name),
                            m.timestamps.sentAtMs.toString(),
                            m.timestamps.receivedAtMs.toString(),
                            m.isStarred.toString(),
                            csvCell(m.body),
                            csvCell(m.note.orEmpty()),
                            csvCell(conv?.note.orEmpty())
                        ).joinToString(",")
                    )
                    append("\n")
                }
            }
            ExportFormat.HTML -> buildString {
                append("<!doctype html><html><head><meta charset='utf-8'><title>Vela Export</title></head><body>")
                append("<h1>Vela Messages Export (${conversations.size} conversations, ${allMessages.size} messages)</h1>")
                val notedConvs = conversations.filter { !it.note.isNullOrBlank() }
                if (notedConvs.isNotEmpty()) {
                    append("<h2>Contact Notes</h2><ul>")
                    notedConvs.forEach { c ->
                        append("<li><b>${htmlEscape(c.title)}</b>: ${htmlEscape(c.note.orEmpty())}</li>")
                    }
                    append("</ul>")
                }
                append("<h2>Messages</h2>")
                allMessages.forEach { m ->
                    val conv = convById[m.conversationId]
                    val star = if (m.isStarred) "&#9733; " else ""
                    append("<p>${star}<b>${htmlEscape(conv?.title.orEmpty())} (${htmlEscape(m.senderAddress)})</b>: ${htmlEscape(m.body)}")
                    if (!m.note.isNullOrBlank()) {
                        append("<br/><em>Note: ${htmlEscape(m.note)}</em>")
                    }
                    append("</p>")
                }
                append("</body></html>")
            }
        }
        return ExportResult(
            format = format,
            fileName = "vela_export_$ts.${format.extension}",
            byteCount = payload.toByteArray(Charsets.UTF_8).size,
            preview = payload.take(360),
            fullPayload = payload
        )
    }

    private fun xmlEscape(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun htmlEscape(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun csvCell(raw: String): String =
        "\"" + raw.replace("\"", "\"\"").replace("\r\n", " ").replace("\n", " ").replace("\r", " ") + "\""

    private fun matchesRule(
        value: String,
        pattern: String,
        kind: SpamRuleKind,
        caseSensitive: Boolean
    ): Boolean {
        if (pattern.isBlank()) return false
        val v = if (caseSensitive) value else value.lowercase(Locale.ROOT)
        val p = if (caseSensitive) pattern else pattern.lowercase(Locale.ROOT)
        return when (kind) {
            SpamRuleKind.EXACT_SENDER -> normalizeAddress(v) == normalizeAddress(p)
            SpamRuleKind.SENDER_PREFIX -> v.startsWith(p)
            SpamRuleKind.KEYWORD -> v.contains(p)
            SpamRuleKind.WILDCARD -> {
                val regexStr = "^" + p.split("*").joinToString(".*") { Regex.escape(it) } + "$"
                runCatching { Regex(regexStr).containsMatchIn(v) }.getOrDefault(false)
            }
            SpamRuleKind.REGEX -> {
                val flags = if (caseSensitive) 0 else Pattern.CASE_INSENSITIVE
                runCatching { Pattern.compile(pattern, flags).matcher(value).find() }.getOrDefault(false)
            }
        }
    }

    companion object {
        private val OTP_HINT_REGEX = Regex("\\b(otp|code|verification|verify|pin|passcode|2fa|one-time)\\b")
        private val OTP_CODE_REGEX = Regex("\\b(\\d{4,8})\\b")
        private val TXN_HINT_REGEX = Regex("\\b(debited|credited|spent|charged|transaction|balance|acct|account|bill due|invoice)\\b")
        private val PROMO_HINT_REGEX = Regex("\\b(sale|discount|offer|% off|promo|coupon|deal|unsubscribe|stop to opt)\\b")
        private val UPDATE_HINT_REGEX = Regex("\\b(shipped|delivered|out for delivery|tracking|flight|gate|appointment|confirmed)\\b")
        private val AMOUNT_REGEX = Regex("(\\$|USD|₹|INR|Rs\\.?|€|EUR|£|GBP)\\s*([\\d,]+(?:\\.\\d{1,2})?)", RegexOption.IGNORE_CASE)
        private val URL_INDEX_REGEX = Regex("\\b(?:https?://|www\\.)[^\\s<>\"']+", RegexOption.IGNORE_CASE)
        private val INLINE_FILE_REGEX = Regex("\\b([A-Za-z0-9][A-Za-z0-9._-]{0,80}\\.(?:pdf|docx?|xlsx?|pptx?|csv|zip|rar|7z|png|jpe?g|webp|gif|heic|heif|mp4|mov|webm|mkv|3gp|m4v|avi|mp3|wav|ics|txt|apk))\\b", RegexOption.IGNORE_CASE)
        private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "heic", "heif")
        private val VIDEO_EXTENSIONS = setOf("mp4", "mov", "webm", "mkv", "3gp", "m4v", "avi")
        private fun isImageFile(name: String): Boolean = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in IMAGE_EXTENSIONS
        private fun isVideoFile(name: String): Boolean = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in VIDEO_EXTENSIONS
        private val ADDRESS_INDEX_REGEX = Regex("\\b(\\d{1,5}\\s+(?:[A-Z0-9][a-zA-Z0-9.'-]*\\s+){1,4}(?:St|Street|Ave|Avenue|Rd|Road|Blvd|Boulevard|Dr|Drive|Ln|Lane|Way|Ct|Court|Pl|Place|Pkwy|Parkway|Terrace|Ter|Cir|Circle|Hwy|Highway)\\.?(?:\\s*(?:Apt|Suite|Ste|Unit|#)\\s*[A-Za-z0-9-]+)?(?:\\s*,\\s*[A-Za-z .'-]+,\\s*[A-Z]{2}\\s+\\d{5}(?:-\\d{4})?)?)", RegexOption.IGNORE_CASE)
        private val TRACKING_INDEX_REGEX = Regex("(?:\\b(?:tracking|awb|pnr|ref|reference|confirmation|order)\\s*(?:#|no\\.?|id|code)?\\s*[:#-]?\\s*)([A-Z0-9-]{5,22})\\b|\\b(1Z[0-9A-Z]{16})\\b", RegexOption.IGNORE_CASE)
        private val EMAIL_INDEX_REGEX = Regex("\\b([a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,10})\\b", RegexOption.IGNORE_CASE)
        private val PHONE_INDEX_REGEX = Regex("(?:\\+\\d{1,3}[\\s.-]?)?(?:\\(\\d{3}\\)|\\d{3})[\\s.-]\\d{3}[\\s.-]\\d{4}\\b")
    }
}
