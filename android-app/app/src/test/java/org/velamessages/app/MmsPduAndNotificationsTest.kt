package org.velamessages.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.velamessages.app.platform.telephony.MmsPduCodec
import org.velamessages.app.platform.telephony.MmsSendPart
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

class MmsPduAndNotificationsTest {

    @Test
    fun oneToOnePhotoMmsRoundTripMatchesTextAndJpegBytes() {
        val jpegBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
            0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01,
            0x12, 0x34, 0x56, 0x78, 0xFF.toByte(), 0xD9.toByte()
        )
        val photo = MmsSendPart(
            contentType = "image/jpeg",
            fileName = "sunset.jpg",
            bytes = jpegBytes
        )

        val pdu = MmsPduCodec.encodeSendReq(
            recipients = listOf("+14155551234"),
            subject = "Golden hour!",
            textBody = "Look at this sky from the roof.",
            parts = listOf(photo),
            transactionId = "txn_photo_001"
        )

        assertEquals(0x8C, pdu[0].toInt() and 0xFF)
        assertEquals(0x80, pdu[1].toInt() and 0xFF)

        val decoded = MmsPduCodec.decodeRetrieveConf(pdu)
        assertNotNull(decoded)
        decoded!!
        assertEquals(listOf("+14155551234"), decoded.recipients)
        assertEquals("Golden hour!", decoded.subject)
        assertEquals("Look at this sky from the roof.", decoded.textBody)
        assertEquals(1, decoded.parts.size)
        assertEquals("image/jpeg", decoded.parts[0].contentType)
        assertEquals("sunset.jpg", decoded.parts[0].fileName)
        assertArrayEquals(jpegBytes, decoded.parts[0].bytes)
    }

    @Test
    fun animatedGifMmsRoundTripPreservesMimeAndBinaryBytes() {
        val gifBytes = "GIF89a".toByteArray(StandardCharsets.US_ASCII) + byteArrayOf(
            0x01, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00,
            0x21, 0xF9.toByte(), 0x04, 0x04, 0x0A, 0x00, 0x00, 0x00,
            0x2C, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
            0x02, 0x02, 0x44, 0x01, 0x00, 0x3B
        )
        val gifPart = MmsSendPart(
            contentType = "image/gif",
            fileName = "party_time.gif",
            bytes = gifBytes,
            contentId = "<gif_0>"
        )

        val pdu = MmsPduCodec.encodeSendReq(
            recipients = listOf("+15550199"),
            subject = null,
            textBody = null,
            parts = listOf(gifPart),
            transactionId = "txn_gif_002"
        )

        val decoded = MmsPduCodec.decodeRetrieveConf(pdu)
        assertNotNull(decoded)
        decoded!!
        assertEquals("", decoded.textBody)
        assertNull(decoded.subject)
        assertEquals(1, decoded.parts.size)
        assertEquals("image/gif", decoded.parts[0].contentType)
        assertEquals("party_time.gif", decoded.parts[0].fileName)
        assertArrayEquals(gifBytes, decoded.parts[0].bytes)
    }

    @Test
    fun multiPartTextPhotoAndVideoMmsRoundTrip() {
        val photoBytes = ByteArray(512) { (it * 7 and 0xFF).toByte() }
        val videoBytes = ByteArray(2048) { ((it * 13 + 5) and 0xFF).toByte() }

        val pdu = MmsPduCodec.encodeSendReq(
            recipients = listOf("+14085550101"),
            subject = "Weekend highlights",
            textBody = "Here are the photo and video clip!",
            parts = listOf(
                MmsSendPart(contentType = "image/png", fileName = "trail.png", bytes = photoBytes),
                MmsSendPart(contentType = "video/mp4", fileName = "summit.mp4", bytes = videoBytes)
            ),
            transactionId = "txn_multi_003"
        )

        val decoded = MmsPduCodec.decodeRetrieveConf(pdu)
        assertNotNull(decoded)
        decoded!!
        assertEquals("Weekend highlights", decoded.subject)
        assertEquals("Here are the photo and video clip!", decoded.textBody)
        assertEquals(2, decoded.parts.size)

        assertEquals("image/png", decoded.parts[0].contentType)
        assertEquals("trail.png", decoded.parts[0].fileName)
        assertArrayEquals(photoBytes, decoded.parts[0].bytes)

        assertEquals("video/mp4", decoded.parts[1].contentType)
        assertEquals("summit.mp4", decoded.parts[1].fileName)
        assertArrayEquals(videoBytes, decoded.parts[1].bytes)
    }

    @Test
    fun groupMmsWithThreeRecipientsRoundTrip() {
        val recipients = listOf("+14155550111", "+14155550222", "+14155550333")
        val pdu = MmsPduCodec.encodeSendReq(
            recipients = recipients,
            subject = "Dinner tonight",
            textBody = "Meet at 7pm near the pier?",
            parts = emptyList(),
            transactionId = "txn_group_004"
        )

        val decoded = MmsPduCodec.decodeRetrieveConf(pdu)
        assertNotNull(decoded)
        decoded!!
        assertEquals(recipients, decoded.recipients)
        assertEquals("Dinner tonight", decoded.subject)
        assertEquals("Meet at 7pm near the pier?", decoded.textBody)
        assertTrue(decoded.parts.isEmpty())
    }

    @Test
    fun decodeRetrieveConfParsesRetrieveConfHeaderAndPayload() {
        val imageBytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val out = ByteArrayOutputStream()
        // X-Mms-Message-Type: m-retrieve-conf (0x84)
        out.write(0x8C)
        out.write(0x84)
        // X-Mms-Transaction-Id
        out.write(0x98)
        out.write("ret_99".toByteArray(StandardCharsets.US_ASCII))
        out.write(0x00)
        // X-Mms-MMS-Version: 1.2 (0x92)
        out.write(0x8D)
        out.write(0x92)
        // Date (long-integer: 4 bytes, 1_700_000_000s)
        out.write(0x85)
        out.write(0x04)
        out.write(0x65)
        out.write(0x53)
        out.write(0xF1)
        out.write(0x00)
        // From: +14155559876/TYPE=PLMN
        val fromStr = "+14155559876/TYPE=PLMN".toByteArray(StandardCharsets.US_ASCII)
        out.write(0x89)
        out.write(fromStr.size + 2) // token + bytes + NUL
        out.write(0x80)
        out.write(fromStr)
        out.write(0x00)
        // Subject: Hello UTF-8
        val subjBytes = "Hello 🌍".toByteArray(StandardCharsets.UTF_8)
        out.write(0x96)
        out.write(subjBytes.size + 2)
        out.write(0xEA)
        out.write(subjBytes)
        out.write(0x00)
        // Content-Type: application/vnd.wap.multipart.related
        out.write(0x84)
        out.write(0xB3)
        // Multipart: 1 part (image/jpeg)
        out.write(0x01)
        val partHeader = ByteArrayOutputStream().apply {
            write(0x9F) // short-int image/jpeg (0x1F | 0x80)
            write(0x8E) // Content-Location
            write("pic.jpg".toByteArray(StandardCharsets.US_ASCII))
            write(0x00)
        }.toByteArray()
        out.write(partHeader.size)
        out.write(imageBytes.size)
        out.write(partHeader)
        out.write(imageBytes)

        val decoded = MmsPduCodec.decodeRetrieveConf(out.toByteArray())
        assertNotNull(decoded)
        decoded!!
        assertEquals("+14155559876", decoded.fromAddress)
        assertEquals("Hello 🌍", decoded.subject)
        assertEquals(1_700_000_000_000L, decoded.dateEpochMs)
        assertEquals(1, decoded.parts.size)
        assertEquals("image/jpeg", decoded.parts[0].contentType)
        assertEquals("pic.jpg", decoded.parts[0].fileName)
        assertArrayEquals(imageBytes, decoded.parts[0].bytes)
    }

    @Test
    fun parseNotificationIndExtractsAllFields() {
        val out = ByteArrayOutputStream()
        // X-Mms-Message-Type: m-notification-ind (0x82)
        out.write(0x8C)
        out.write(0x82)
        // X-Mms-Transaction-Id
        out.write(0x98)
        out.write("notif_tx_42".toByteArray(StandardCharsets.US_ASCII))
        out.write(0x00)
        // X-Mms-MMS-Version: 1.0
        out.write(0x8D)
        out.write(0x90)
        // From: +13105550199/TYPE=PLMN
        val fromAddr = "+13105550199/TYPE=PLMN".toByteArray(StandardCharsets.US_ASCII)
        out.write(0x89)
        out.write(fromAddr.size + 2)
        out.write(0x80)
        out.write(fromAddr)
        out.write(0x00)
        // X-Mms-Message-Class: Personal
        out.write(0x8A)
        out.write(0x80)
        // X-Mms-Message-Size: 65536 (0x010000)
        out.write(0x8E)
        out.write(0x03)
        out.write(0x01)
        out.write(0x00)
        out.write(0x00)
        // X-Mms-Content-Location
        out.write(0x83)
        out.write("http://mmsc.carrier.test/mms/42".toByteArray(StandardCharsets.US_ASCII))
        out.write(0x00)

        val parsed = MmsPduCodec.parseNotificationInd(out.toByteArray())
        assertNotNull(parsed)
        parsed!!
        assertEquals("notif_tx_42", parsed.transactionId)
        assertEquals("http://mmsc.carrier.test/mms/42", parsed.contentLocation)
        assertEquals("+13105550199", parsed.fromAddress)
        assertEquals(65536L, parsed.messageSize)
    }

    @Test
    fun malformedEmptyAndTruncatedPdusReturnNullSafely() {
        assertNull(MmsPduCodec.parseNotificationInd(ByteArray(0)))
        assertNull(MmsPduCodec.decodeRetrieveConf(ByteArray(0)))

        assertNull(MmsPduCodec.parseNotificationInd(byteArrayOf(0x8C.toByte(), 0x82.toByte())))
        assertNull(MmsPduCodec.decodeRetrieveConf(byteArrayOf(0x8C.toByte(), 0x84.toByte())))

        // Wrong message type
        assertNull(MmsPduCodec.parseNotificationInd(byteArrayOf(0x8C.toByte(), 0x80.toByte(), 0x98.toByte(), 0x41, 0x00)))
        assertNull(MmsPduCodec.decodeRetrieveConf(byteArrayOf(0x8C.toByte(), 0x82.toByte(), 0x98.toByte(), 0x41, 0x00)))

        // Truncated valid send-req
        val validPdu = MmsPduCodec.encodeSendReq(
            recipients = listOf("+14155551234"),
            subject = "Truncate me",
            textBody = "Some body text",
            parts = listOf(MmsSendPart("image/jpeg", "a.jpg", byteArrayOf(1, 2, 3, 4, 5))),
            transactionId = "txn_trunc"
        )
        for (len in 0 until validPdu.size) {
            assertNull("Expected null for truncated PDU of length $len", MmsPduCodec.decodeRetrieveConf(validPdu.copyOf(len)))
        }

        // Notification missing Content-Location
        val missingLoc = byteArrayOf(
            0x8C.toByte(), 0x82.toByte(),
            0x98.toByte(), 0x61, 0x62, 0x00
        )
        assertNull(MmsPduCodec.parseNotificationInd(missingLoc))
    }
}
