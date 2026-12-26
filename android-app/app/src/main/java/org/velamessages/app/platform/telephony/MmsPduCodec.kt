package org.velamessages.app.platform.telephony

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * Represents a single binary part for MMS encoding or decoded output.
 */
data class MmsSendPart(
    val contentType: String,
    val fileName: String,
    val bytes: ByteArray,
    val contentId: String? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MmsSendPart) return false
        return contentType == other.contentType &&
            fileName == other.fileName &&
            bytes.contentEquals(other.bytes) &&
            contentId == other.contentId
    }

    override fun hashCode(): Int {
        var result = contentType.hashCode()
        result = 31 * result + fileName.hashCode()
        result = 31 * result + bytes.contentHashCode()
        result = 31 * result + (contentId?.hashCode() ?: 0)
        return result
    }
}

/**
 * Parsed summary of an OMA MMS 1.2 `m-notification-ind` WAP push PDU.
 */
data class MmsNotificationInd(
    val transactionId: String,
    val contentLocation: String,
    val fromAddress: String?,
    val messageSize: Long
)

/**
 * Parsed contents of an OMA MMS 1.2 `m-retrieve-conf` or `m-send-req` multipart PDU.
 */
data class DecodedMmsMessage(
    val fromAddress: String?,
    val recipients: List<String>,
    val subject: String?,
    val textBody: String,
    val parts: List<MmsSendPart>,
    val dateEpochMs: Long
)

/**
 * Pure-Kotlin OMA MMS 1.2 binary PDU encoder and decoder (zero Android imports).
 */
object MmsPduCodec {

    // MMS header field assignments (high bit set on the wire: field | 0x80)
    private const val HDR_BCC = 0x81
    private const val HDR_CC = 0x82
    private const val HDR_CONTENT_LOCATION = 0x83
    private const val HDR_CONTENT_TYPE = 0x84
    private const val HDR_DATE = 0x85
    private const val HDR_DELIVERY_REPORT = 0x86
    private const val HDR_DELIVERY_TIME = 0x87
    private const val HDR_EXPIRY = 0x88
    private const val HDR_FROM = 0x89
    private const val HDR_MESSAGE_CLASS = 0x8A
    private const val HDR_MESSAGE_ID = 0x8B
    private const val HDR_MESSAGE_TYPE = 0x8C
    private const val HDR_MMS_VERSION = 0x8D
    private const val HDR_MESSAGE_SIZE = 0x8E
    private const val HDR_PRIORITY = 0x8F
    private const val HDR_READ_REPORT = 0x90
    private const val HDR_REPORT_ALLOWED = 0x91
    private const val HDR_RESPONSE_STATUS = 0x92
    private const val HDR_RESPONSE_TEXT = 0x93
    private const val HDR_SENDER_VISIBILITY = 0x94
    private const val HDR_STATUS = 0x95
    private const val HDR_SUBJECT = 0x96
    private const val HDR_TO = 0x97
    private const val HDR_TRANSACTION_ID = 0x98
    private const val HDR_RETRIEVE_STATUS = 0x99
    private const val HDR_RETRIEVE_TEXT = 0x9A
    private const val HDR_READ_STATUS = 0x9B
    private const val HDR_REPLY_CHARGING = 0x9C
    private const val HDR_REPLY_CHARGING_DEADLINE = 0x9D
    private const val HDR_REPLY_CHARGING_ID = 0x9E
    private const val HDR_REPLY_CHARGING_SIZE = 0x9F

    // MMS Message-Type values
    private const val MSG_TYPE_SEND_REQ = 0x80
    private const val MSG_TYPE_NOTIFICATION_IND = 0x82
    private const val MSG_TYPE_RETRIEVE_CONF = 0x84

    // MMS Version 1.0 (0x90 = (1 << 4 | 0) | 0x80)
    private const val MMS_VERSION_1_0 = 0x90

    // From / Expiry tokens
    private const val TOKEN_ADDRESS_PRESENT = 0x80
    private const val TOKEN_INSERT_ADDRESS = 0x81

    // Message-Class personal
    private const val MSG_CLASS_PERSONAL = 0x80

    // WSP Content-Type parameter codes (high bit set)
    private const val PARAM_CHARSET = 0x81
    private const val PARAM_NAME = 0x85
    private const val PARAM_FILENAME = 0x86
    private const val PARAM_TYPE = 0x89
    private const val PARAM_START = 0x8A

    // WSP Part header codes (high bit set)
    private const val PART_HDR_CONTENT_LOCATION = 0x8E
    private const val PART_HDR_CONTENT_DISPOSITION = 0xAE
    private const val PART_HDR_CONTENT_ID = 0xC0

    // WSP Well-known MIBenum short-integers
    private const val CHARSET_US_ASCII = 3
    private const val CHARSET_ISO_8859_1 = 4
    private const val CHARSET_UTF_8 = 106
    private const val CHARSET_UTF_8_SHORT_INT = CHARSET_UTF_8 or 0x80 // 0xEA

    // WSP Well-known media types
    private const val CT_MULTIPART_RELATED = 0x33
    private const val LENGTH_QUOTE = 0x1F
    private const val QUOTE_CHAR = 0x7F
    private const val DOUBLE_QUOTE = 0x22
    private const val MAX_PARTS_GUARD = 128

    private val WELL_KNOWN_CONTENT_TYPES: Map<Int, String> = mapOf(
        0x00 to "*/*",
        0x01 to "text/*",
        0x02 to "text/html",
        0x03 to "text/plain",
        0x07 to "text/x-vCard",
        0x1D to "image/*",
        0x1E to "image/gif",
        0x1F to "image/jpeg",
        0x20 to "image/tiff",
        0x21 to "image/png",
        0x22 to "multipart/*",
        0x23 to "application/vnd.wap.multipart.mixed",
        0x26 to "multipart/alternative",
        0x2E to "application/vnd.wap.multipart.mixed",
        0x33 to "application/vnd.wap.multipart.related"
    )

    private val ADDRESS_TYPE_SUFFIX = Regex("/TYPE=[A-Za-z0-9-]+$", RegexOption.IGNORE_CASE)

    /**
     * Encodes an OMA MMS `m-send-req` binary PDU containing optional SMIL, text/plain, and binary media parts.
     */
    fun encodeSendReq(
        recipients: List<String>,
        subject: String?,
        textBody: String?,
        parts: List<MmsSendPart>,
        transactionId: String
    ): ByteArray {
        val out = ByteArrayOutputStream()

        // X-Mms-Message-Type: m-send-req
        out.write(HDR_MESSAGE_TYPE)
        out.write(MSG_TYPE_SEND_REQ)

        // X-Mms-Transaction-Id
        val safeTxnId = transactionId.trim().ifEmpty { "txn_${System.currentTimeMillis()}" }
        out.write(HDR_TRANSACTION_ID)
        writeTextString(out, safeTxnId)

        // X-Mms-MMS-Version: 1.0 (0x90)
        out.write(HDR_MMS_VERSION)
        out.write(MMS_VERSION_1_0)

        // From: insert-address-token (carrier populates sender MSISDN)
        out.write(HDR_FROM)
        out.write(0x01)
        out.write(TOKEN_INSERT_ADDRESS)

        // To: repeated for 1:1 or Group MMS
        for (rawRecipient in recipients) {
            val formatted = formatAddressForPdu(rawRecipient)
            if (formatted.isNotEmpty()) {
                out.write(HDR_TO)
                writeEncodedString(out, formatted)
            }
        }

        // Optional UTF-8 Subject
        if (!subject.isNullOrBlank()) {
            out.write(HDR_SUBJECT)
            writeEncodedString(out, subject, forceUtf8 = true)
        }

        // X-Mms-Message-Class: Personal
        out.write(HDR_MESSAGE_CLASS)
        out.write(MSG_CLASS_PERSONAL)

        // Content-Type: application/vnd.wap.multipart.related; type="application/smil"; start="<smil>"
        out.write(HDR_CONTENT_TYPE)
        val ctValue = ByteArrayOutputStream()
        ctValue.write(CT_MULTIPART_RELATED or 0x80)
        ctValue.write(PARAM_TYPE)
        writeTextString(ctValue, "application/smil")
        ctValue.write(PARAM_START)
        writeTextString(ctValue, "<smil>")
        writeValueLength(out, ctValue.size())
        out.write(ctValue.toByteArray())

        // Build multipart entries: SMIL + optional text/plain + media parts
        val resolvedText = textBody?.takeIf { it.isNotBlank() }
        val hasText = resolvedText != null
        val smilBytes = buildSmilDocument(hasText, parts).toByteArray(StandardCharsets.UTF_8)
        val allEntries = ArrayList<EncodedEntry>(parts.size + if (hasText) 2 else 1)

        allEntries.add(
            EncodedEntry(
                contentType = "application/smil",
                fileName = "smil.xml",
                contentId = "<smil>",
                charsetUtf8 = false,
                bytes = smilBytes
            )
        )

        if (resolvedText != null) {
            allEntries.add(
                EncodedEntry(
                    contentType = "text/plain",
                    fileName = "text_0.txt",
                    contentId = "<text_0>",
                    charsetUtf8 = true,
                    bytes = resolvedText.toByteArray(StandardCharsets.UTF_8)
                )
            )
        }

        parts.forEachIndexed { idx, part ->
            val cleanName = part.fileName.trim().ifEmpty { "part_${idx}.${extensionForMime(part.contentType)}" }
            val cid = normalizeContentId(part.contentId ?: "<part_$idx>")
            allEntries.add(
                EncodedEntry(
                    contentType = part.contentType.trim().lowercase().ifEmpty { "application/octet-stream" },
                    fileName = cleanName,
                    contentId = cid,
                    charsetUtf8 = part.contentType.startsWith("text/", ignoreCase = true),
                    bytes = part.bytes
                )
            )
        }

        // Write nEntries (uintvar)
        writeUintvar(out, allEntries.size)

        for (entry in allEntries) {
            val partHeaders = ByteArrayOutputStream()

            // Implicit Content-Type (no 0x84 prefix in WSP multipart entry headers)
            val ctBytes = ByteArrayOutputStream()
            val wellKnownCode = shortIntForContentType(entry.contentType)
            if (wellKnownCode != null) {
                ctBytes.write(wellKnownCode or 0x80)
            } else {
                writeTextString(ctBytes, entry.contentType)
            }
            if (entry.charsetUtf8) {
                ctBytes.write(PARAM_CHARSET)
                ctBytes.write(CHARSET_UTF_8_SHORT_INT)
            }
            ctBytes.write(PARAM_NAME)
            writeTextString(ctBytes, entry.fileName)

            val ctArray = ctBytes.toByteArray()
            writeValueLength(partHeaders, ctArray.size)
            partHeaders.write(ctArray)

            // Content-ID
            partHeaders.write(PART_HDR_CONTENT_ID)
            partHeaders.write(DOUBLE_QUOTE)
            partHeaders.write(entry.contentId.toByteArray(StandardCharsets.ISO_8859_1))
            partHeaders.write(0x00)

            // Content-Location
            partHeaders.write(PART_HDR_CONTENT_LOCATION)
            writeTextString(partHeaders, entry.fileName)

            val headerBytes = partHeaders.toByteArray()
            writeUintvar(out, headerBytes.size)
            writeUintvar(out, entry.bytes.size)
            out.write(headerBytes)
            out.write(entry.bytes)
        }

        return out.toByteArray()
    }

    /**
     * Parses an OMA MMS `m-notification-ind` (`0x8C 0x82`) WAP push PDU.
     * Returns `null` safely on empty, truncated, wrong-type, or malformed input.
     */
    fun parseNotificationInd(pdu: ByteArray): MmsNotificationInd? {
        if (pdu.size < 4) return null
        return try {
            val r = PduReader(pdu)
            val typeTag = r.readUnsignedByte()
            val msgType = r.readUnsignedByte()
            if (typeTag != HDR_MESSAGE_TYPE || msgType != MSG_TYPE_NOTIFICATION_IND) {
                return null
            }

            var transactionId: String? = null
            var contentLocation: String? = null
            var fromAddress: String? = null
            var messageSize = 0L

            while (r.hasRemaining()) {
                val field = r.readUnsignedByte()
                when (field) {
                    HDR_TRANSACTION_ID -> {
                        transactionId = r.readTextString() ?: return null
                    }
                    HDR_CONTENT_LOCATION -> {
                        contentLocation = r.readTextString() ?: return null
                    }
                    HDR_FROM -> {
                        val parsed = r.readFromHeader() ?: return null
                        if (parsed.isNotBlank()) {
                            fromAddress = stripAddressType(parsed)
                        }
                    }
                    HDR_MESSAGE_SIZE -> {
                        messageSize = r.readLongInteger() ?: return null
                    }
                    HDR_MMS_VERSION,
                    HDR_MESSAGE_CLASS,
                    HDR_DELIVERY_REPORT,
                    HDR_PRIORITY,
                    HDR_READ_REPORT,
                    HDR_REPORT_ALLOWED,
                    HDR_SENDER_VISIBILITY,
                    HDR_STATUS,
                    HDR_RESPONSE_STATUS,
                    HDR_RETRIEVE_STATUS,
                    HDR_READ_STATUS,
                    HDR_REPLY_CHARGING -> {
                        if (!r.skipShortOrTextValue(field)) return null
                    }
                    HDR_EXPIRY,
                    HDR_DELIVERY_TIME -> {
                        if (!r.skipValueLengthBlock()) return null
                    }
                    HDR_DATE,
                    HDR_REPLY_CHARGING_SIZE -> {
                        r.readLongInteger() ?: return null
                    }
                    HDR_SUBJECT,
                    HDR_TO,
                    HDR_CC,
                    HDR_BCC,
                    HDR_RESPONSE_TEXT,
                    HDR_RETRIEVE_TEXT -> {
                        r.readEncodedString() ?: return null
                    }
                    HDR_MESSAGE_ID,
                    HDR_REPLY_CHARGING_ID -> {
                        r.readTextString() ?: return null
                    }
                    HDR_CONTENT_TYPE -> {
                        // Content-Type isn't expected in m-notification-ind, stop safely.
                        break
                    }
                    else -> {
                        // Unknown header: bail safely to prevent misaligned reads.
                        break
                    }
                }
            }

            val txn = transactionId?.takeIf { it.isNotBlank() } ?: return null
            val loc = contentLocation?.takeIf { it.isNotBlank() } ?: return null
            MmsNotificationInd(
                transactionId = txn,
                contentLocation = loc,
                fromAddress = fromAddress,
                messageSize = messageSize.coerceAtLeast(0L)
            )
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Parses an OMA MMS `m-retrieve-conf` (`0x8C 0x84`) or `m-send-req` (`0x8C 0x80`) PDU.
     * Returns `null` safely on empty, truncated, wrong-type, or malformed input.
     */
    fun decodeRetrieveConf(pdu: ByteArray): DecodedMmsMessage? {
        if (pdu.size < 4) return null
        return try {
            val r = PduReader(pdu)
            val typeTag = r.readUnsignedByte()
            val msgType = r.readUnsignedByte()
            if (typeTag != HDR_MESSAGE_TYPE ||
                (msgType != MSG_TYPE_RETRIEVE_CONF && msgType != MSG_TYPE_SEND_REQ)
            ) {
                return null
            }

            var fromAddress: String? = null
            val recipients = ArrayList<String>()
            var subject: String? = null
            var dateEpochMs = 0L
            var topLevelContentType: ParsedContentType? = null

            while (r.hasRemaining()) {
                val field = r.readUnsignedByte()
                when (field) {
                    HDR_CONTENT_TYPE -> {
                        topLevelContentType = r.readContentType() ?: return null
                        break
                    }
                    HDR_TRANSACTION_ID,
                    HDR_MESSAGE_ID,
                    HDR_CONTENT_LOCATION,
                    HDR_REPLY_CHARGING_ID -> {
                        r.readTextString() ?: return null
                    }
                    HDR_FROM -> {
                        val parsed = r.readFromHeader() ?: return null
                        if (parsed.isNotBlank()) {
                            fromAddress = stripAddressType(parsed)
                        }
                    }
                    HDR_TO, HDR_CC -> {
                        val raw = r.readEncodedString() ?: return null
                        val cleaned = stripAddressType(raw)
                        if (cleaned.isNotEmpty()) recipients.add(cleaned)
                    }
                    HDR_BCC -> {
                        r.readEncodedString() ?: return null
                    }
                    HDR_SUBJECT -> {
                        subject = r.readEncodedString() ?: return null
                    }
                    HDR_DATE -> {
                        val rawDate = r.readLongInteger() ?: return null
                        dateEpochMs = if (rawDate in 1L..9_999_999_999L) rawDate * 1000L else rawDate
                    }
                    HDR_MESSAGE_SIZE,
                    HDR_REPLY_CHARGING_SIZE -> {
                        r.readLongInteger() ?: return null
                    }
                    HDR_EXPIRY,
                    HDR_DELIVERY_TIME -> {
                        if (!r.skipValueLengthBlock()) return null
                    }
                    HDR_MMS_VERSION,
                    HDR_MESSAGE_CLASS,
                    HDR_DELIVERY_REPORT,
                    HDR_PRIORITY,
                    HDR_READ_REPORT,
                    HDR_REPORT_ALLOWED,
                    HDR_RESPONSE_STATUS,
                    HDR_SENDER_VISIBILITY,
                    HDR_STATUS,
                    HDR_RETRIEVE_STATUS,
                    HDR_READ_STATUS,
                    HDR_REPLY_CHARGING -> {
                        if (!r.skipShortOrTextValue(field)) return null
                    }
                    HDR_RESPONSE_TEXT,
                    HDR_RETRIEVE_TEXT -> {
                        r.readEncodedString() ?: return null
                    }
                    else -> {
                        // Text-named extension header
                        if (field in 0x20..0x7E) {
                            r.readUntilNull() ?: return null // finish name
                            r.readUntilNull() ?: return null // skip value
                        } else {
                            return null
                        }
                    }
                }
            }

            if (topLevelContentType == null) return null

            val textParts = ArrayList<String>()
            val mediaParts = ArrayList<MmsSendPart>()

            val isMultipart = topLevelContentType.mimeType.contains("multipart", ignoreCase = true)
            if (isMultipart) {
                val partCount = r.readUintvar()
                if (partCount < 0 || partCount > MAX_PARTS_GUARD) return null

                for (i in 0 until partCount) {
                    val headersLen = r.readUintvar()
                    val dataLen = r.readUintvar()
                    if (headersLen < 0 || dataLen < 0) return null
                    if (!r.canRead(headersLen) || r.remaining() < headersLen + dataLen) return null

                    val headersEnd = r.position + headersLen
                    val partCt = r.readContentType(headersEnd) ?: return null
                    var contentId: String? = null
                    var contentLocation: String? = null
                    var dispositionFileName: String? = null

                    while (r.position < headersEnd) {
                        val hField = r.readUnsignedByte()
                        when (hField) {
                            PART_HDR_CONTENT_ID -> {
                                contentId = r.readQuotedOrTextString(headersEnd)
                            }
                            PART_HDR_CONTENT_LOCATION -> {
                                contentLocation = r.readTextString(headersEnd)
                            }
                            PART_HDR_CONTENT_DISPOSITION -> {
                                dispositionFileName = r.readContentDispositionFileName(headersEnd)
                            }
                            else -> {
                                if (hField in 0x20..0x7E) {
                                    // Custom text header name + value inside header block
                                    r.readUntilNull(headersEnd)
                                    val value = r.readUntilNull(headersEnd)
                                    if (value == null) r.position = headersEnd
                                } else {
                                    // Unknown binary part header: stop parsing part headers cleanly
                                    r.position = headersEnd
                                }
                            }
                        }
                    }
                    // Ensure alignment before payload data
                    r.position = headersEnd

                    val partBytes = r.readBytes(dataLen) ?: return null
                    val mime = partCt.mimeType.lowercase()

                    if (mime == "application/smil" || mime == "text/smil") {
                        continue
                    }

                    if (mime == "text/plain") {
                        val charset = charsetForMib(partCt.charsetMib)
                        val decodedText = String(partBytes, charset)
                        if (decodedText.isNotEmpty()) {
                            textParts.add(decodedText)
                        }
                    } else {
                        val fileName = partCt.name
                            ?.takeIf { it.isNotBlank() }
                            ?: dispositionFileName?.takeIf { it.isNotBlank() }
                            ?: contentLocation?.takeIf { it.isNotBlank() }
                            ?: "part_${i}.${extensionForMime(mime)}"
                        mediaParts.add(
                            MmsSendPart(
                                contentType = mime,
                                fileName = fileName,
                                bytes = partBytes,
                                contentId = contentId
                            )
                        )
                    }
                }
            } else if (r.hasRemaining()) {
                val payload = r.readBytes(r.remaining()) ?: return null
                val mime = topLevelContentType.mimeType.lowercase()
                if (mime == "text/plain") {
                    textParts.add(String(payload, charsetForMib(topLevelContentType.charsetMib)))
                } else if (mime != "application/smil" && mime != "text/smil") {
                    val fileName = topLevelContentType.name?.takeIf { it.isNotBlank() }
                        ?: "part_0.${extensionForMime(mime)}"
                    mediaParts.add(MmsSendPart(contentType = mime, fileName = fileName, bytes = payload))
                }
            }

            DecodedMmsMessage(
                fromAddress = fromAddress,
                recipients = recipients,
                subject = subject,
                textBody = textParts.joinToString("\n"),
                parts = mediaParts,
                dateEpochMs = if (dateEpochMs > 0L) dateEpochMs else System.currentTimeMillis()
            )
        } catch (_: Throwable) {
            null
        }
    }

    // ========================================================================
    // Encoding Helpers
    // ========================================================================

    private data class EncodedEntry(
        val contentType: String,
        val fileName: String,
        val contentId: String,
        val charsetUtf8: Boolean,
        val bytes: ByteArray
    )

    private data class ParsedContentType(
        val mimeType: String,
        val name: String? = null,
        val charsetMib: Int = CHARSET_UTF_8
    )

    private fun buildSmilDocument(hasText: Boolean, parts: List<MmsSendPart>): String {
        val sb = StringBuilder()
        sb.append("<smil><head><layout><root-layout/></layout></head><body><par dur=\"5000ms\">")
        if (hasText) {
            sb.append("<text src=\"text_0.txt\"/>")
        }
        parts.forEachIndexed { idx, part ->
            val name = xmlEscape(part.fileName.trim().ifEmpty { "part_${idx}.${extensionForMime(part.contentType)}" })
            val mime = part.contentType.lowercase()
            when {
                mime.startsWith("image/") -> sb.append("<img src=\"").append(name).append("\"/>")
                mime.startsWith("video/") -> sb.append("<video src=\"").append(name).append("\"/>")
                mime.startsWith("audio/") -> sb.append("<audio src=\"").append(name).append("\"/>")
                mime.startsWith("text/") -> sb.append("<text src=\"").append(name).append("\"/>")
                else -> sb.append("<ref src=\"").append(name).append("\"/>")
            }
        }
        sb.append("</par></body></smil>")
        return sb.toString()
    }

    private fun xmlEscape(value: String): String =
        value.replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

    private fun formatAddressForPdu(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.contains("@") || ADDRESS_TYPE_SUFFIX.containsMatchIn(trimmed)) {
            return trimmed
        }
        return "$trimmed/TYPE=PLMN"
    }

    private fun stripAddressType(raw: String): String =
        raw.trim().replace(ADDRESS_TYPE_SUFFIX, "").trim()

    private fun normalizeContentId(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return "<part>"
        return if (t.startsWith("<") && t.endsWith(">")) t else "<$t>"
    }

    private fun shortIntForContentType(mime: String): Int? = when (mime.lowercase()) {
        "text/plain" -> 0x03
        "text/html" -> 0x02
        "image/gif" -> 0x1E
        "image/jpeg" -> 0x1F
        "image/tiff" -> 0x20
        "image/png" -> 0x21
        "application/vnd.wap.multipart.related" -> 0x33
        "application/vnd.wap.multipart.mixed" -> 0x2E
        else -> null
    }

    private fun extensionForMime(mime: String): String = when {
        mime.contains("jpeg", ignoreCase = true) || mime.contains("jpg", ignoreCase = true) -> "jpg"
        mime.contains("png", ignoreCase = true) -> "png"
        mime.contains("gif", ignoreCase = true) -> "gif"
        mime.contains("webp", ignoreCase = true) -> "webp"
        mime.contains("mp4", ignoreCase = true) -> "mp4"
        mime.contains("3gpp", ignoreCase = true) -> "3gp"
        mime.contains("webm", ignoreCase = true) -> "webm"
        mime.contains("quicktime", ignoreCase = true) -> "mov"
        mime.contains("pdf", ignoreCase = true) -> "pdf"
        mime.contains("vcard", ignoreCase = true) -> "vcf"
        mime.startsWith("audio/", ignoreCase = true) -> "m4a"
        mime.startsWith("text/", ignoreCase = true) -> "txt"
        else -> "bin"
    }

    private fun writeTextString(out: ByteArrayOutputStream, text: String) {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        if (bytes.isNotEmpty() && (bytes[0].toInt() and 0xFF) >= 0x80) {
            out.write(QUOTE_CHAR)
        }
        out.write(bytes)
        out.write(0x00)
    }

    private fun writeEncodedString(
        out: ByteArrayOutputStream,
        text: String,
        forceUtf8: Boolean = false
    ) {
        val isAscii = !forceUtf8 && text.all { it.code in 0x20..0x7E }
        if (isAscii) {
            writeTextString(out, text)
            return
        }
        val payload = ByteArrayOutputStream()
        payload.write(CHARSET_UTF_8_SHORT_INT)
        payload.write(text.toByteArray(StandardCharsets.UTF_8))
        payload.write(0x00)
        writeValueLength(out, payload.size())
        out.write(payload.toByteArray())
    }

    private fun writeValueLength(out: ByteArrayOutputStream, length: Int) {
        if (length <= 30) {
            out.write(length)
        } else {
            out.write(LENGTH_QUOTE)
            writeUintvar(out, length)
        }
    }

    private fun writeUintvar(out: ByteArrayOutputStream, value: Int) {
        require(value >= 0) { "uintvar must be non-negative: $value" }
        var v = value
        val buf = ByteArray(5)
        var pos = 4
        buf[pos] = (v and 0x7F).toByte()
        v = v ushr 7
        while (v > 0 && pos > 0) {
            pos--
            buf[pos] = ((v and 0x7F) or 0x80).toByte()
            v = v ushr 7
        }
        out.write(buf, pos, 5 - pos)
    }

    private fun charsetForMib(mib: Int): Charset = when (mib) {
        CHARSET_US_ASCII -> StandardCharsets.US_ASCII
        CHARSET_ISO_8859_1 -> StandardCharsets.ISO_8859_1
        else -> StandardCharsets.UTF_8
    }

    // ========================================================================
    // Decoding Reader
    // ========================================================================

    private class PduReader(private val data: ByteArray) {
        var position: Int = 0

        fun hasRemaining(limit: Int = data.size): Boolean = position < limit

        fun remaining(limit: Int = data.size): Int = (limit - position).coerceAtLeast(0)

        fun canRead(count: Int, limit: Int = data.size): Boolean =
            count >= 0 && position <= limit - count

        fun peekUnsignedByte(limit: Int = data.size): Int =
            if (position < limit) data[position].toInt() and 0xFF else -1

        fun readUnsignedByte(limit: Int = data.size): Int {
            if (position >= limit) throw IndexOutOfBoundsException("Unexpected EOF at $position")
            return data[position++].toInt() and 0xFF
        }

        fun readBytes(count: Int, limit: Int = data.size): ByteArray? {
            if (!canRead(count, limit)) return null
            val copy = data.copyOfRange(position, position + count)
            position += count
            return copy
        }

        fun readUintvar(limit: Int = data.size): Int {
            var value = 0
            for (i in 0 until 5) {
                if (position >= limit) return -1
                val b = data[position++].toInt() and 0xFF
                if (i == 4 && (b and 0x80) != 0) return -1
                // Guard against 32-bit overflow before shift
                if (value > (Int.MAX_VALUE ushr 7)) return -1
                value = (value shl 7) or (b and 0x7F)
                if ((b and 0x80) == 0) {
                    return value
                }
            }
            return -1
        }

        fun readValueLength(limit: Int = data.size): Int {
            if (position >= limit) return -1
            val first = data[position++].toInt() and 0xFF
            return when {
                first <= 30 -> first
                first == LENGTH_QUOTE -> readUintvar(limit)
                else -> -1
            }
        }

        fun readLongInteger(limit: Int = data.size): Long? {
            if (position >= limit) return null
            val len = data[position++].toInt() and 0xFF
            if (len > 8 || !canRead(len, limit)) return null
            var result = 0L
            for (i in 0 until len) {
                result = (result shl 8) or (data[position++].toInt() and 0xFF).toLong()
            }
            return result
        }

        fun readIntegerValue(limit: Int = data.size): Int? {
            val next = peekUnsignedByte(limit)
            if (next < 0) return null
            return if (next >= 0x80) {
                position++
                next and 0x7F
            } else {
                readLongInteger(limit)?.toInt()
            }
        }

        fun readUntilNull(limit: Int = data.size): ByteArray? {
            val start = position
            while (position < limit) {
                if (data[position] == 0.toByte()) {
                    val slice = data.copyOfRange(start, position)
                    position++ // consume NUL
                    return slice
                }
                position++
            }
            return null
        }

        fun readTextString(limit: Int = data.size): String? {
            if (position >= limit) return null
            if ((data[position].toInt() and 0xFF) == QUOTE_CHAR) {
                position++
            }
            val bytes = readUntilNull(limit) ?: return null
            return String(bytes, StandardCharsets.UTF_8)
        }

        fun readQuotedOrTextString(limit: Int = data.size): String? {
            if (position >= limit) return null
            val first = data[position].toInt() and 0xFF
            if (first == DOUBLE_QUOTE || first == QUOTE_CHAR) {
                position++
            }
            val bytes = readUntilNull(limit) ?: return null
            return String(bytes, StandardCharsets.ISO_8859_1)
        }

        fun readEncodedString(limit: Int = data.size): String? {
            val next = peekUnsignedByte(limit)
            if (next < 0) return null
            if (next <= 30 || next == LENGTH_QUOTE) {
                val len = readValueLength(limit)
                if (len < 0 || !canRead(len, limit)) return null
                val blockEnd = position + len
                val charsetMib = readIntegerValue(blockEnd) ?: return null
                val rawBytes = if (position < blockEnd) {
                    val textStart = position
                    val bytes = readUntilNull(blockEnd) ?: data.copyOfRange(textStart, blockEnd)
                    position = blockEnd
                    bytes
                } else {
                    ByteArray(0)
                }
                return String(rawBytes, charsetForMib(charsetMib))
            }
            return readTextString(limit)
        }

        /**
         * Reads the value of a `From` header (returns empty string for insert-address-token, `null` on corruption).
         */
        fun readFromHeader(limit: Int = data.size): String? {
            val len = readValueLength(limit)
            if (len <= 0 || !canRead(len, limit)) return null
            val blockEnd = position + len
            val token = readUnsignedByte(blockEnd)
            val result = when (token) {
                TOKEN_INSERT_ADDRESS -> ""
                TOKEN_ADDRESS_PRESENT -> readEncodedString(blockEnd)
                else -> return null
            }
            position = blockEnd
            return result
        }

        fun skipValueLengthBlock(limit: Int = data.size): Boolean {
            val len = readValueLength(limit)
            if (len < 0 || !canRead(len, limit)) return false
            position += len
            return true
        }

        fun skipShortOrTextValue(field: Int, limit: Int = data.size): Boolean {
            val next = peekUnsignedByte(limit)
            if (next < 0) return false
            return if (field == HDR_MESSAGE_CLASS && next < 0x80) {
                readTextString(limit) != null
            } else {
                position++
                true
            }
        }

        fun readContentType(limit: Int = data.size): ParsedContentType? {
            val first = peekUnsignedByte(limit)
            if (first < 0) return null

            if (first <= 30 || first == LENGTH_QUOTE) {
                val len = readValueLength(limit)
                if (len < 0 || !canRead(len, limit)) return null
                val blockEnd = position + len
                val mime = readMediaType(blockEnd) ?: return null
                var name: String? = null
                var charsetMib = CHARSET_UTF_8

                while (position < blockEnd) {
                    val pFirst = peekUnsignedByte(blockEnd)
                    if (pFirst < 0) break
                    if (pFirst >= 0x80) {
                        val param = readUnsignedByte(blockEnd)
                        when (param) {
                            PARAM_CHARSET -> {
                                charsetMib = readIntegerValue(blockEnd) ?: CHARSET_UTF_8
                            }
                            PARAM_NAME, PARAM_FILENAME -> {
                                name = readTextString(blockEnd)
                            }
                            PARAM_TYPE -> {
                                readTextString(blockEnd) ?: break
                            }
                            PARAM_START -> {
                                readTextString(blockEnd) ?: break
                            }
                            else -> {
                                // Skip unknown parameter safely
                                val vNext = peekUnsignedByte(blockEnd)
                                if (vNext >= 0x80) {
                                    position++
                                } else {
                                    position = blockEnd
                                }
                            }
                        }
                    } else {
                        // Untyped parameter name=value
                        val paramName = readUntilNull(blockEnd)?.let { String(it, StandardCharsets.ISO_8859_1) } ?: break
                        val paramVal = readTextString(blockEnd) ?: break
                        if (paramName.equals("name", ignoreCase = true) || paramName.equals("filename", ignoreCase = true)) {
                            name = paramVal
                        }
                    }
                }
                position = blockEnd
                return ParsedContentType(mimeType = mime, name = name, charsetMib = charsetMib)
            }

            val mime = readMediaType(limit) ?: return null
            return ParsedContentType(mimeType = mime)
        }

        private fun readMediaType(limit: Int): String? {
            val next = peekUnsignedByte(limit)
            if (next < 0) return null
            return if (next >= 0x80) {
                position++
                val code = next and 0x7F
                WELL_KNOWN_CONTENT_TYPES[code] ?: "application/octet-stream"
            } else {
                readTextString(limit)
            }
        }

        fun readContentDispositionFileName(limit: Int): String? {
            val first = peekUnsignedByte(limit)
            if (first < 0) return null
            var fileName: String? = null
            if (first <= 30 || first == LENGTH_QUOTE) {
                val len = readValueLength(limit)
                if (len < 0 || !canRead(len, limit)) return null
                val blockEnd = position + len
                // First byte is disposition token (e.g. 0x80 form-data, 0x81 attachment, 0x82 inline)
                if (position < blockEnd) position++
                while (position < blockEnd) {
                    val pFirst = peekUnsignedByte(blockEnd)
                    if (pFirst < 0) break
                    if (pFirst == PARAM_FILENAME || pFirst == PARAM_NAME) {
                        position++
                        fileName = readTextString(blockEnd)
                    } else if (pFirst >= 0x80) {
                        position++
                        val vNext = peekUnsignedByte(blockEnd)
                        if (vNext >= 0x80) position++ else position = blockEnd
                    } else {
                        val pName = readUntilNull(blockEnd)?.let { String(it, StandardCharsets.ISO_8859_1) } ?: break
                        val pVal = readTextString(blockEnd) ?: break
                        if (pName.equals("filename", ignoreCase = true) || pName.equals("name", ignoreCase = true)) {
                            fileName = pVal
                        }
                    }
                }
                position = blockEnd
            } else if (first >= 0x80) {
                position++
            } else {
                readTextString(limit)
            }
            return fileName
        }
    }
}
