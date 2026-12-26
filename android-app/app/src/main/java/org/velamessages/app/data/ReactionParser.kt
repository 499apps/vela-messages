package org.velamessages.app.data

/**
 * Hint for attachment-only fallback reactions (e.g., "Loved an image", "🔥 to a video").
 */
enum class ReactionMediaHint {
    IMAGE,
    VIDEO,
    AUDIO,
    ANY_ATTACHMENT
}

/**
 * Parsed SMS/MMS/RCS fallback reaction string (iOS iMessage Tapbacks & Google Messages SMS reactions).
 */
data class ParsedFallbackReaction(
    val emoji: String,
    val targetQuote: String?,
    val targetMediaHint: ReactionMediaHint?,
    val isRemoval: Boolean,
    val source: ReactionSource
)

/**
 * Summary of a reaction message that was successfully folded onto an existing message.
 */
data class FoldedReactionEvent(
    val targetMessageId: String,
    val emoji: String,
    val sender: String,
    val isRemoval: Boolean,
    val receivedAtMs: Long,
    val targetPreview: String
)

/**
 * Result of reconciling fallback reactions across a conversation's messages.
 */
data class ReconciledConversationResult(
    val messages: List<Message>,
    val latestFoldedEvent: FoldedReactionEvent?
)

private const val INVISIBLE_MARKS_PATTERN = "[\\u200E\\u200F\\uFEFF\\u2060\\u202A-\\u202E]"
private val INVISIBLE_MARKS_REGEX = Regex(INVISIBLE_MARKS_PATTERN)
private val WHITESPACE_COLLAPSE_REGEX = Regex("\\s+")

private const val ATTACHMENT_NOUN_PATTERN =
    "(an image|a photo|a picture|a video|a movie|an audio message|a voice message|an attachment|a file|a link|a location|a sticker|a contact|a gif)"

private val IOS_CLASSIC_ADD_QUOTED_REGEX = Regex(
    "^(Liked|Loved|Disliked|Laughed at|Emphasized|Questioned)\\s+[\"“«](.*)[\"”»]$",
    RegexOption.DOT_MATCHES_ALL
)

private val IOS_CLASSIC_ADD_ATTACHMENT_REGEX = Regex(
    "^(Liked|Loved|Disliked|Laughed at|Emphasized|Questioned)\\s+$ATTACHMENT_NOUN_PATTERN\\.?$",
    setOf(RegexOption.IGNORE_CASE)
)

private val REACTED_ADD_QUOTED_REGEX = Regex(
    "^Reacted\\s+(.+?)\\s+to\\s+[\"“«](.*)[\"”»]$",
    RegexOption.DOT_MATCHES_ALL
)

private val REACTED_ADD_ATTACHMENT_REGEX = Regex(
    "^Reacted\\s+(.+?)\\s+to\\s+$ATTACHMENT_NOUN_PATTERN\\.?$",
    setOf(RegexOption.IGNORE_CASE)
)

private val GOOGLE_ADD_QUOTED_REGEX = Regex(
    "^(.+?)\\s+to\\s+[\"“«](.*)[\"”»]$",
    RegexOption.DOT_MATCHES_ALL
)

private val GOOGLE_ADD_ATTACHMENT_REGEX = Regex(
    "^(.+?)\\s+to\\s+$ATTACHMENT_NOUN_PATTERN\\.?$",
    setOf(RegexOption.IGNORE_CASE)
)

private val IOS_CLASSIC_REMOVE_QUOTED_REGEX = Regex(
    "^Removed\\s+(a like|a heart|a love|a dislike|a laugh|an emphasis|an exclamation|a question mark|a question)\\s+from\\s+[\"“«](.*)[\"”»]$",
    setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
)

private val IOS_CLASSIC_REMOVE_ATTACHMENT_REGEX = Regex(
    "^Removed\\s+(a like|a heart|a love|a dislike|a laugh|an emphasis|an exclamation|a question mark|a question)\\s+from\\s+$ATTACHMENT_NOUN_PATTERN\\.?$",
    setOf(RegexOption.IGNORE_CASE)
)

private val EMOJI_REMOVE_QUOTED_REGEX = Regex(
    "^Removed\\s+(.+?)\\s+from\\s+[\"“«](.*)[\"”»]$",
    setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
)

private val EMOJI_REMOVE_ATTACHMENT_REGEX = Regex(
    "^Removed\\s+(.+?)\\s+from\\s+$ATTACHMENT_NOUN_PATTERN\\.?$",
    setOf(RegexOption.IGNORE_CASE)
)

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")
private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "mov", "webm", "3gp", "avi", "m4v")
private val AUDIO_EXTENSIONS = setOf("m4a", "mp3", "wav", "ogg", "opus", "aac", "amr", "flac")

private fun stripInvisibleMarks(input: String): String =
    INVISIBLE_MARKS_REGEX.replace(input, "").trim()

private fun normalizeForQuoteMatch(input: String): String =
    WHITESPACE_COLLAPSE_REGEX.replace(stripInvisibleMarks(input), " ").trim()

private fun iosClassicVerbToEmoji(verb: String): String? = when (verb.lowercase()) {
    "liked" -> "👍"
    "loved" -> "❤️"
    "disliked" -> "👎"
    "laughed at" -> "😂"
    "emphasized" -> "‼️"
    "questioned" -> "❓"
    else -> null
}

private fun iosClassicRemovalNounToEmoji(noun: String): String? = when (noun.lowercase()) {
    "a like" -> "👍"
    "a heart", "a love" -> "❤️"
    "a dislike" -> "👎"
    "a laugh" -> "😂"
    "an emphasis", "an exclamation" -> "‼️"
    "a question mark", "a question" -> "❓"
    else -> null
}

private fun attachmentNounToMediaHint(noun: String): ReactionMediaHint = when (noun.lowercase()) {
    "an image", "a photo", "a picture", "a sticker", "a gif" -> ReactionMediaHint.IMAGE
    "a video", "a movie" -> ReactionMediaHint.VIDEO
    "an audio message", "a voice message" -> ReactionMediaHint.AUDIO
    else -> ReactionMediaHint.ANY_ATTACHMENT
}

/**
 * Returns true if [raw] is a compact emoji token (supports ZWJ sequences, skin tones, variation
 * selectors, keycaps/symbols) with no whitespace and no ASCII letters or digits.
 */
fun isEmojiToken(raw: String): Boolean {
    val trimmed = stripInvisibleMarks(raw)
    if (trimmed.isEmpty() || trimmed.length > 20) return false
    var hasEmojiOrSymbol = false
    var i = 0
    while (i < trimmed.length) {
        val cp = trimmed.codePointAt(i)
        if (Character.isWhitespace(cp)) return false
        if ((cp in 'A'.code..'Z'.code) || (cp in 'a'.code..'z'.code) || (cp in '0'.code..'9'.code)) {
            return false
        }
        val type = Character.getType(cp).toByte()
        if (
            cp >= 0x1F000 ||
            cp in 0x203C..0x3299 ||
            type == Character.OTHER_SYMBOL ||
            type == Character.MODIFIER_SYMBOL
        ) {
            hasEmojiOrSymbol = true
        }
        i += Character.charCount(cp)
    }
    return hasEmojiOrSymbol
}

/**
 * Parses an iOS Tapback or Google Messages SMS fallback reaction string into a structured
 * [ParsedFallbackReaction], or returns `null` if [rawBody] is a normal message.
 */
fun parseFallbackReaction(rawBody: String): ParsedFallbackReaction? {
    val text = stripInvisibleMarks(rawBody)
    if (text.isEmpty()) return null

    // 1. iOS classic Tapback removals
    IOS_CLASSIC_REMOVE_QUOTED_REGEX.matchEntire(text)?.let { m ->
        val emoji = iosClassicRemovalNounToEmoji(m.groupValues[1]) ?: return@let
        return ParsedFallbackReaction(
            emoji = emoji,
            targetQuote = m.groupValues[2],
            targetMediaHint = null,
            isRemoval = true,
            source = ReactionSource.IOS_TAPBACK
        )
    }
    IOS_CLASSIC_REMOVE_ATTACHMENT_REGEX.matchEntire(text)?.let { m ->
        val emoji = iosClassicRemovalNounToEmoji(m.groupValues[1]) ?: return@let
        return ParsedFallbackReaction(
            emoji = emoji,
            targetQuote = null,
            targetMediaHint = attachmentNounToMediaHint(m.groupValues[2]),
            isRemoval = true,
            source = ReactionSource.IOS_TAPBACK
        )
    }

    // 2. Emoji removals (iOS 18+ and Google Messages)
    EMOJI_REMOVE_QUOTED_REGEX.matchEntire(text)?.let { m ->
        val candidate = stripInvisibleMarks(m.groupValues[1])
        if (!isEmojiToken(candidate)) return@let
        return ParsedFallbackReaction(
            emoji = candidate,
            targetQuote = m.groupValues[2],
            targetMediaHint = null,
            isRemoval = true,
            source = ReactionSource.RCS_UP27
        )
    }
    EMOJI_REMOVE_ATTACHMENT_REGEX.matchEntire(text)?.let { m ->
        val candidate = stripInvisibleMarks(m.groupValues[1])
        if (!isEmojiToken(candidate)) return@let
        return ParsedFallbackReaction(
            emoji = candidate,
            targetQuote = null,
            targetMediaHint = attachmentNounToMediaHint(m.groupValues[2]),
            isRemoval = true,
            source = ReactionSource.RCS_UP27
        )
    }

    // 3. iOS classic Tapback additions
    IOS_CLASSIC_ADD_QUOTED_REGEX.matchEntire(text)?.let { m ->
        val emoji = iosClassicVerbToEmoji(m.groupValues[1]) ?: return@let
        return ParsedFallbackReaction(
            emoji = emoji,
            targetQuote = m.groupValues[2],
            targetMediaHint = null,
            isRemoval = false,
            source = ReactionSource.IOS_TAPBACK
        )
    }
    IOS_CLASSIC_ADD_ATTACHMENT_REGEX.matchEntire(text)?.let { m ->
        val emoji = iosClassicVerbToEmoji(m.groupValues[1]) ?: return@let
        return ParsedFallbackReaction(
            emoji = emoji,
            targetQuote = null,
            targetMediaHint = attachmentNounToMediaHint(m.groupValues[2]),
            isRemoval = false,
            source = ReactionSource.IOS_TAPBACK
        )
    }

    // 4. iOS 18+ / universal "Reacted <emoji> to ..."
    REACTED_ADD_QUOTED_REGEX.matchEntire(text)?.let { m ->
        val candidate = stripInvisibleMarks(m.groupValues[1])
        if (!isEmojiToken(candidate)) return@let
        return ParsedFallbackReaction(
            emoji = candidate,
            targetQuote = m.groupValues[2],
            targetMediaHint = null,
            isRemoval = false,
            source = ReactionSource.IOS_TAPBACK
        )
    }
    REACTED_ADD_ATTACHMENT_REGEX.matchEntire(text)?.let { m ->
        val candidate = stripInvisibleMarks(m.groupValues[1])
        if (!isEmojiToken(candidate)) return@let
        return ParsedFallbackReaction(
            emoji = candidate,
            targetQuote = null,
            targetMediaHint = attachmentNounToMediaHint(m.groupValues[2]),
            isRemoval = false,
            source = ReactionSource.IOS_TAPBACK
        )
    }

    // 5. Google Messages SMS fallback "<emoji> to ..."
    GOOGLE_ADD_QUOTED_REGEX.matchEntire(text)?.let { m ->
        val candidate = stripInvisibleMarks(m.groupValues[1])
        if (!isEmojiToken(candidate)) return@let
        return ParsedFallbackReaction(
            emoji = candidate,
            targetQuote = m.groupValues[2],
            targetMediaHint = null,
            isRemoval = false,
            source = ReactionSource.RCS_UP27
        )
    }
    GOOGLE_ADD_ATTACHMENT_REGEX.matchEntire(text)?.let { m ->
        val candidate = stripInvisibleMarks(m.groupValues[1])
        if (!isEmojiToken(candidate)) return@let
        return ParsedFallbackReaction(
            emoji = candidate,
            targetQuote = null,
            targetMediaHint = attachmentNounToMediaHint(m.groupValues[2]),
            isRemoval = false,
            source = ReactionSource.RCS_UP27
        )
    }

    return null
}

fun normalizeEmojiForCompare(emoji: String): String = emoji.replace("\uFE0F", "").trim()

fun sameReactionSender(a: String, b: String): Boolean {
    val left = a.trim()
    val right = b.trim()
    if (left.equals("Me", ignoreCase = true) || right.equals("Me", ignoreCase = true)) {
        return left.equals(right, ignoreCase = true)
    }
    return canonicalPhoneMatchKey(left) == canonicalPhoneMatchKey(right)
}

private fun attachmentMatchesHint(att: Attachment, hint: ReactionMediaHint): Boolean {
    val mime = att.mimeType.lowercase()
    val name = att.fileName?.takeIf { it.isNotBlank() } ?: att.localUri.substringAfterLast('/')
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (hint) {
        ReactionMediaHint.IMAGE -> mime.startsWith("image/") || ext in IMAGE_EXTENSIONS
        ReactionMediaHint.VIDEO -> mime.startsWith("video/") || ext in VIDEO_EXTENSIONS
        ReactionMediaHint.AUDIO -> mime.startsWith("audio/") || ext in AUDIO_EXTENSIONS
        ReactionMediaHint.ANY_ATTACHMENT -> true
    }
}

/**
 * Searches [candidates] from newest to oldest to find the target message matching [parsed].
 * Skips messages whose own body parses as a fallback reaction so stacked unmatched reactions
 * never accidentally attach to each other.
 */
fun findReactionTargetIndex(
    candidates: List<Message>,
    parsed: ParsedFallbackReaction
): Int {
    if (candidates.isEmpty()) return -1

    fun isEligible(msg: Message): Boolean =
        msg.attachments.isNotEmpty() || parseFallbackReaction(msg.body) == null

    val quote = parsed.targetQuote
    if (quote != null) {
        val normQuote = normalizeForQuoteMatch(quote)
        if (normQuote.isEmpty() || normQuote.equals("[Attachment]", ignoreCase = true)) {
            for (i in candidates.lastIndex downTo 0) {
                if (candidates[i].attachments.isNotEmpty()) return i
            }
            return -1
        }

        // Pass 1a: Exact case-sensitive match
        for (i in candidates.lastIndex downTo 0) {
            val cand = candidates[i]
            if (!isEligible(cand)) continue
            if (normalizeForQuoteMatch(cand.body) == normQuote) return i
        }
        // Pass 1b: Exact case-insensitive match
        for (i in candidates.lastIndex downTo 0) {
            val cand = candidates[i]
            if (!isEligible(cand)) continue
            if (normalizeForQuoteMatch(cand.body).equals(normQuote, ignoreCase = true)) return i
        }

        // Pass 2: Carrier truncation prefix match (trailing ellipsis or long prefix)
        val ellipsisPrefix = when {
            normQuote.endsWith("…") -> normQuote.removeSuffix("…").trimEnd()
            normQuote.endsWith("...") -> normQuote.removeSuffix("...").trimEnd()
            else -> null
        }
        if (ellipsisPrefix != null && ellipsisPrefix.length >= 4) {
            for (i in candidates.lastIndex downTo 0) {
                val cand = candidates[i]
                if (!isEligible(cand)) continue
                if (normalizeForQuoteMatch(cand.body).startsWith(ellipsisPrefix, ignoreCase = true)) return i
            }
        }
        if (normQuote.length >= 12) {
            for (i in candidates.lastIndex downTo 0) {
                val cand = candidates[i]
                if (!isEligible(cand)) continue
                if (normalizeForQuoteMatch(cand.body).startsWith(normQuote, ignoreCase = true)) return i
            }
        }

        // Pass 3: Substring match
        if (normQuote.length >= 6) {
            for (i in candidates.lastIndex downTo 0) {
                val cand = candidates[i]
                if (!isEligible(cand)) continue
                if (normalizeForQuoteMatch(cand.body).contains(normQuote, ignoreCase = true)) return i
            }
        }
        return -1
    }

    val hint = parsed.targetMediaHint ?: return -1
    // Pass 1: Specific MIME/extension match
    for (i in candidates.lastIndex downTo 0) {
        if (candidates[i].attachments.any { attachmentMatchesHint(it, hint) }) {
            return i
        }
    }
    // Pass 2: Fallback to most recent message with any attachment
    for (i in candidates.lastIndex downTo 0) {
        if (candidates[i].attachments.isNotEmpty()) {
            return i
        }
    }
    return -1
}

/**
 * Applies [parsed] (add or remove) onto [target] without creating duplicates for the same
 * sender and normalized emoji.
 */
fun applyParsedReactionToMessage(
    target: Message,
    parsed: ParsedFallbackReaction,
    sender: String,
    createdAtMs: Long
): Message {
    val normEmoji = normalizeEmojiForCompare(parsed.emoji)
    return if (parsed.isRemoval) {
        val filtered = target.reactions.filterNot { r ->
            sameReactionSender(r.sender, sender) && normalizeEmojiForCompare(r.emoji) == normEmoji
        }
        if (filtered.size == target.reactions.size) target else target.copy(reactions = filtered)
    } else {
        val alreadyExists = target.reactions.any { r ->
            sameReactionSender(r.sender, sender) && normalizeEmojiForCompare(r.emoji) == normEmoji
        }
        if (alreadyExists) {
            target
        } else {
            target.copy(
                reactions = target.reactions + Reaction(
                    messageId = target.id,
                    emoji = parsed.emoji,
                    sender = sender,
                    source = parsed.source,
                    createdAtMs = createdAtMs
                )
            )
        }
    }
}

/**
 * Formats a concise conversation preview string for an attached reaction event.
 */
fun formatReactionPreview(emoji: String, target: Message): String {
    val body = target.body.trim()
    return if (body.isNotEmpty() && !body.equals("[Attachment]", ignoreCase = true)) {
        "$emoji Reacted to \"${body.take(48)}\""
    } else {
        "$emoji Reacted to an attachment"
    }
}

/**
 * Sorts [messages] chronologically and folds any fallback reaction message whose target appears
 * earlier in the conversation directly onto that target's [Message.reactions].
 *
 * Unmatched reactions remain in the returned list so zero data is lost and so later chunks from
 * `DATE DESC` imports can still fold them once their older target message arrives.
 */
fun reconcileConversationReactions(messages: List<Message>): ReconciledConversationResult {
    if (messages.isEmpty()) return ReconciledConversationResult(emptyList(), null)
    val sorted = messages.sortedWith(
        compareBy<Message> { it.timestamps.receivedAtMs }.thenBy { it.timestamps.sentAtMs }
    )
    val resolved = mutableListOf<Message>()
    var latestEvent: FoldedReactionEvent? = null

    for (msg in sorted) {
        if (msg.attachments.isEmpty()) {
            val parsed = parseFallbackReaction(msg.body)
            if (parsed != null) {
                val targetIdx = findReactionTargetIndex(resolved, parsed)
                if (targetIdx >= 0) {
                    val updatedTarget = applyParsedReactionToMessage(
                        target = resolved[targetIdx],
                        parsed = parsed,
                        sender = msg.senderAddress,
                        createdAtMs = msg.timestamps.sentAtMs
                    )
                    resolved[targetIdx] = updatedTarget
                    if (latestEvent == null || msg.timestamps.receivedAtMs >= latestEvent.receivedAtMs) {
                        latestEvent = FoldedReactionEvent(
                            targetMessageId = updatedTarget.id,
                            emoji = parsed.emoji,
                            sender = msg.senderAddress,
                            isRemoval = parsed.isRemoval,
                            receivedAtMs = msg.timestamps.receivedAtMs,
                            targetPreview = formatReactionPreview(parsed.emoji, updatedTarget)
                        )
                    }
                    continue
                }
            }
        }
        resolved.add(msg)
    }
    return ReconciledConversationResult(resolved, latestEvent)
}
