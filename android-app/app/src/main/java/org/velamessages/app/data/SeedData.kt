package org.velamessages.app.data

object SeedData {

    fun defaultSims(): List<SimInfo> = listOf(
        SimInfo(
            subscriptionId = 1,
            slotIndex = 0,
            displayName = "Personal",
            carrierName = "T-Mobile",
            colorArgb = 0xFF38BDF8L,
            phoneNumber = "+1 415 555 0101"
        ),
        SimInfo(
            subscriptionId = 2,
            slotIndex = 1,
            displayName = "Work",
            carrierName = "Verizon",
            colorArgb = 0xFFF59E0BL,
            phoneNumber = "+1 415 555 0199"
        )
    )

    fun defaultFolders(): List<CustomFolder> = listOf(
        CustomFolder(id = "folder_family", name = "Family", colorArgb = 0xFF34D399L, sortOrder = 0),
        CustomFolder(id = "folder_work", name = "Work", colorArgb = 0xFFF59E0BL, sortOrder = 1)
    )

    fun presetSpamRules(): List<SpamRule> = listOf(
        SpamRule(
            id = "preset_phish_1",
            name = "Suspicious Bitly / TinyURL Parcel Link",
            kind = SpamRuleKind.REGEX,
            target = SpamTargetField.BODY,
            pattern = "(bit\\.ly|tinyurl\\.com|rb\\.gy)/[A-Za-z0-9]+",
            presetPack = SpamPresetPack.PHISHING_URLS,
            scoreWeight = 95
        ),
        SpamRule(
            id = "preset_phish_2",
            name = "Urgent Account Suspended Phish",
            kind = SpamRuleKind.REGEX,
            target = SpamTargetField.BODY,
            pattern = "(account|card).{0,24}(suspended|locked|verify immediately)",
            presetPack = SpamPresetPack.PHISHING_URLS,
            scoreWeight = 100
        ),
        SpamRule(
            id = "preset_promo_1",
            name = "Bulk Discount / Unsubscribe",
            kind = SpamRuleKind.KEYWORD,
            target = SpamTargetField.BODY,
            pattern = "REPLY STOP",
            enabled = false,
            presetPack = SpamPresetPack.PROMOTIONAL_BULK,
            scoreWeight = 70
        ),
        SpamRule(
            id = "preset_pol_1",
            name = "Political Donation Solicitation",
            kind = SpamRuleKind.REGEX,
            target = SpamTargetField.BODY,
            pattern = "(chip in|match your gift|rush \\$\\d+|end-of-month deadline)",
            enabled = false,
            presetPack = SpamPresetPack.POLITICAL_SPAM,
            scoreWeight = 85
        ),
        SpamRule(
            id = "custom_rule_1",
            name = "Crypto Giveaway Blocker",
            kind = SpamRuleKind.KEYWORD,
            target = SpamTargetField.BODY,
            pattern = "claim free usdt",
            presetPack = null,
            scoreWeight = 100
        )
    )

    fun sampleData(now: Long): Triple<List<Conversation>, Map<String, List<Message>>, List<PassbookCard>> {
        val min = 60_000L
        val hr = 60 * min

        val cMaya = Conversation(
            id = "conv_maya",
            participants = listOf("+14155550142"),
            displayName = "Maya Lin",
            category = InboxCategory.PERSONAL,
            folderIds = listOf("folder_family"),
            contactTag = "Architect · SF",
            isPinned = true,
            pinOrder = 1L,
            unreadCount = 1,
            lastMessagePreview = "Are we still on for ramen at 7? I can grab a table.",
            lastMessageAtMs = now - 8 * min,
            lastSimSlot = 0,
            lastTransport = MessageTransport.RCS_MLS_PEER,
            rcsCapable = true
        )

        val cDavid = Conversation(
            id = "conv_david",
            participants = listOf("+14155550177"),
            displayName = "David Morales",
            category = InboxCategory.PERSONAL,
            folderIds = listOf("folder_work"),
            isPinned = true,
            pinOrder = 2L,
            unreadCount = 0,
            lastMessagePreview = "Reviewed the hardware BOM — looks super clean!",
            lastMessageAtMs = now - 45 * min,
            lastSimSlot = 1,
            lastTransport = MessageTransport.RCS_IMS,
            rcsCapable = true
        )

        val cBank = Conversation(
            id = "conv_bank",
            participants = listOf("MERCURY"),
            displayName = "Mercury Bank",
            category = InboxCategory.TRANSACTIONS,
            unreadCount = 0,
            lastMessagePreview = "USD 84.50 debited from acct XX4912 at Blue Bottle & Market.",
            lastMessageAtMs = now - 3 * hr,
            lastSimSlot = 1,
            lastTransport = MessageTransport.SMS
        )

        val cOtp = Conversation(
            id = "conv_otp",
            participants = listOf("GITHUB"),
            displayName = "GitHub",
            category = InboxCategory.OTP,
            unreadCount = 1,
            lastMessagePreview = "482917 is your GitHub authentication code. Do not share.",
            lastMessageAtMs = now - 2 * min,
            lastSimSlot = 0,
            lastTransport = MessageTransport.SMS
        )

        val cUps = Conversation(
            id = "conv_ups",
            participants = listOf("UPSINFO"),
            displayName = "UPS",
            category = InboxCategory.UPDATES,
            unreadCount = 0,
            lastMessagePreview = "Out for delivery today: 1Z999AA10123456784",
            lastMessageAtMs = now - 5 * hr,
            lastSimSlot = 0,
            lastTransport = MessageTransport.SMS
        )

        val cVault = Conversation(
            id = "conv_vault",
            participants = listOf("+14155550188"),
            displayName = "Private Legal",
            category = InboxCategory.PERSONAL,
            isVaultLocked = true,
            unreadCount = 0,
            lastMessagePreview = "Locked conversation — authenticate to view",
            lastMessageAtMs = now - 12 * hr,
            lastSimSlot = 1,
            lastTransport = MessageTransport.SMS
        )

        val messages = mapOf(
            "conv_maya" to listOf(
                Message(
                    id = "m_maya_1",
                    conversationId = "conv_maya",
                    senderAddress = "+14155550142",
                    body = "Just wrapped up the studio walkthrough! Heading downtown now.",
                    direction = MessageDirection.INCOMING,
                    status = MessageStatus.DELIVERED,
                    transport = MessageTransport.RCS_MLS_PEER,
                    timestamps = TimestampInfo(sentAtMs = now - 24 * min, receivedAtMs = now - 16 * min),
                    simSubscriptionId = 1,
                    simSlot = 0,
                    reactions = listOf(
                        Reaction(messageId = "m_maya_1", emoji = "❤️", sender = "Me", source = ReactionSource.RCS_UP27)
                    )
                ),
                Message(
                    id = "m_maya_2",
                    conversationId = "conv_maya",
                    senderAddress = "Me",
                    recipientAddresses = listOf("+14155550142"),
                    body = "Awesome! I'll bike over in 20 minutes. Meet at 672 Geary St, San Francisco, CA 94102 — https://maps.google.com/?q=672+Geary+St+SF",
                    direction = MessageDirection.OUTGOING,
                    status = MessageStatus.DISPLAYED,
                    transport = MessageTransport.RCS_MLS_PEER,
                    timestamps = TimestampInfo(sentAtMs = now - 14 * min, receivedAtMs = now - 14 * min),
                    simSubscriptionId = 1,
                    simSlot = 0,
                    reactions = listOf(
                        Reaction(messageId = "m_maya_2", emoji = "👍", sender = "Maya Lin", source = ReactionSource.IOS_TAPBACK)
                    ),
                    attachments = listOf(
                        Attachment(
                            id = "att_ramen_1",
                            messageId = "m_maya_2",
                            mimeType = "image/jpeg",
                            fileName = "ramen_spot_photo.jpg",
                            localUri = "content://media/vela/ramen_spot_photo.jpg",
                            byteSize = 482304L,
                            width = 1440,
                            height = 1080
                        )
                    )
                ),
                Message(
                    id = "m_maya_3",
                    conversationId = "conv_maya",
                    senderAddress = "+14155550142",
                    body = "Are we still on for ramen at 7? I can grab a table.",
                    direction = MessageDirection.INCOMING,
                    status = MessageStatus.DELIVERED,
                    transport = MessageTransport.RCS_MLS_PEER,
                    timestamps = TimestampInfo(sentAtMs = now - 8 * min, receivedAtMs = now - 8 * min),
                    simSubscriptionId = 1,
                    simSlot = 0,
                    isRead = false,
                    replyToMessageId = "m_maya_2",
                    attachments = listOf(
                        Attachment(
                            id = "att_audio_1",
                            messageId = "m_maya_3",
                            mimeType = "audio/mp4",
                            fileName = "voice_note_ramen.m4a",
                            localUri = "content://media/vela/voice_note_ramen.m4a",
                            byteSize = 68_400L,
                            durationMs = 18_000L
                        )
                    )
                )
            ),
            "conv_david" to listOf(
                Message(
                    id = "m_david_1",
                    conversationId = "conv_david",
                    senderAddress = "+14155550177",
                    body = "Reviewed the hardware BOM (bom_rev3.xlsx & schematic_v2.pdf) — looks super clean! Drop prototypes at 742 Evergreen Terrace, Austin, TX 78701. Ref: https://vela.local/docs/rev3 · ops@vela.org · (512) 555-0199",
                    direction = MessageDirection.INCOMING,
                    status = MessageStatus.DELIVERED,
                    transport = MessageTransport.RCS_IMS,
                    timestamps = TimestampInfo(sentAtMs = now - 45 * min, receivedAtMs = now - 45 * min),
                    simSubscriptionId = 2,
                    simSlot = 1,
                    attachments = listOf(
                        Attachment(
                            id = "att_bom_1",
                            messageId = "m_david_1",
                            mimeType = "application/pdf",
                            fileName = "lease_agreement_2026.pdf",
                            localUri = "content://media/vela/lease_agreement_2026.pdf",
                            byteSize = 245760L
                        ),
                        Attachment(
                            id = "att_pcb_1",
                            messageId = "m_david_1",
                            mimeType = "image/png",
                            fileName = "pcb_prototype_v3.png",
                            localUri = "content://media/vela/pcb_prototype_v3.png",
                            byteSize = 712400L,
                            width = 1920,
                            height = 1080
                        ),
                        Attachment(
                            id = "att_vid_1",
                            messageId = "m_david_1",
                            mimeType = "video/mp4",
                            fileName = "prototype_demo.mp4",
                            localUri = "content://media/vela/prototype_demo.mp4",
                            byteSize = 1_842_000L,
                            durationMs = 14_000L
                        )
                    )
                )
            ),
            "conv_bank" to listOf(
                Message(
                    id = "m_bank_1",
                    conversationId = "conv_bank",
                    senderAddress = "MERCURY",
                    body = "USD 84.50 debited from acct XX4912 at Blue Bottle & Market. Bal: USD 4,218.20.",
                    direction = MessageDirection.INCOMING,
                    status = MessageStatus.DELIVERED,
                    transport = MessageTransport.SMS,
                    timestamps = TimestampInfo(sentAtMs = now - 3 * hr, receivedAtMs = now - 3 * hr),
                    simSubscriptionId = 2,
                    simSlot = 1
                )
            ),
            "conv_otp" to listOf(
                Message(
                    id = "m_otp_1",
                    conversationId = "conv_otp",
                    senderAddress = "GITHUB",
                    body = "482917 is your GitHub authentication code. Do not share.",
                    direction = MessageDirection.INCOMING,
                    status = MessageStatus.DELIVERED,
                    transport = MessageTransport.SMS,
                    timestamps = TimestampInfo(sentAtMs = now - 2 * min, receivedAtMs = now - 2 * min),
                    simSubscriptionId = 1,
                    simSlot = 0,
                    isRead = false
                )
            ),
            "conv_ups" to listOf(
                Message(
                    id = "m_ups_1",
                    conversationId = "conv_ups",
                    senderAddress = "UPSINFO",
                    body = "Out for delivery today: 1Z999AA10123456784",
                    direction = MessageDirection.INCOMING,
                    status = MessageStatus.DELIVERED,
                    transport = MessageTransport.SMS,
                    timestamps = TimestampInfo(sentAtMs = now - 5 * hr, receivedAtMs = now - 5 * hr),
                    simSubscriptionId = 1,
                    simSlot = 0
                )
            ),
            "conv_vault" to listOf(
                Message(
                    id = "m_vault_1",
                    conversationId = "conv_vault",
                    senderAddress = "+14155550188",
                    body = "NDA countersigned and archived under case #2049.",
                    direction = MessageDirection.INCOMING,
                    status = MessageStatus.DELIVERED,
                    transport = MessageTransport.SMS,
                    timestamps = TimestampInfo(sentAtMs = now - 12 * hr, receivedAtMs = now - 12 * hr),
                    simSubscriptionId = 2,
                    simSlot = 1,
                    isVaultEncrypted = true
                )
            )
        )

        val cards = listOf(
            PassbookCard(
                id = "pb_1",
                messageId = "m_bank_1",
                conversationId = "conv_bank",
                kind = PassbookKind.BANK_TRANSACTION,
                title = "Debit · USD 84.50",
                subtitle = "Blue Bottle & Market • Acct ••4912",
                payload = PassbookPayload.BankTransaction(
                    direction = TransactionDirection.DEBIT,
                    currency = "USD",
                    amount = 84.50,
                    merchant = "Blue Bottle & Market",
                    accountLast4 = "4912",
                    balanceAfter = 4218.20
                ),
                occurredAtMs = now - 3 * hr
            ),
            PassbookCard(
                id = "pb_2",
                messageId = "m_bank_seed_credit",
                conversationId = "conv_bank",
                kind = PassbookKind.BANK_TRANSACTION,
                title = "Credit · USD 2,400.00",
                subtitle = "Payroll Direct Deposit • Acct ••4912",
                payload = PassbookPayload.BankTransaction(
                    direction = TransactionDirection.CREDIT,
                    currency = "USD",
                    amount = 2400.00,
                    merchant = "Payroll Direct Deposit",
                    accountLast4 = "4912"
                ),
                occurredAtMs = now - 48 * hr
            ),
            PassbookCard(
                id = "pb_3",
                messageId = "m_bill_1",
                conversationId = "conv_bank",
                kind = PassbookKind.BILL_DUE,
                title = "PG&E Electric Bill · USD 112.40",
                subtitle = "Due in 4 days · Auto-pay off",
                payload = PassbookPayload.BillDue(
                    provider = "PG&E",
                    currency = "USD",
                    amount = 112.40,
                    dueDateText = "In 4 days"
                ),
                occurredAtMs = now - 24 * hr
            ),
            PassbookCard(
                id = "pb_4",
                messageId = "m_ups_1",
                conversationId = "conv_ups",
                kind = PassbookKind.PACKAGE_DELIVERY,
                title = "UPS · Out for delivery",
                subtitle = "1Z999AA10123456784",
                payload = PassbookPayload.PackageDelivery(
                    courier = "UPS",
                    trackingCode = "1Z999AA10123456784",
                    status = "Out for delivery",
                    etaText = "Today by 6:00 PM"
                ),
                occurredAtMs = now - 5 * hr
            ),
            PassbookCard(
                id = "pb_5",
                messageId = "m_travel_1",
                conversationId = "conv_ups",
                kind = PassbookKind.TRAVEL_BOOKING,
                title = "Flight AS 412 · SFO → SEA",
                subtitle = "PNR K7X92M • Tomorrow 9:15 AM",
                payload = PassbookPayload.TravelBooking(
                    mode = "Flight",
                    pnrOrRef = "K7X92M",
                    origin = "SFO",
                    destination = "SEA",
                    departureText = "Tomorrow 9:15 AM"
                ),
                occurredAtMs = now - 10 * hr
            )
        )

        return Triple(listOf(cMaya, cDavid, cBank, cOtp, cUps, cVault), messages, cards)
    }

    fun sampleQuarantine(now: Long): List<QuarantinedItem> = listOf(
        QuarantinedItem(
            message = Message(
                id = "spam_1",
                conversationId = "conv_spam_1",
                senderAddress = "+18005559911",
                body = "Your parcel is on hold! Confirm address at bit.ly/3xFakePkg immediately.",
                direction = MessageDirection.INCOMING,
                status = MessageStatus.DELIVERED,
                transport = MessageTransport.SMS,
                timestamps = TimestampInfo(sentAtMs = now - 18 * 60_000L, receivedAtMs = now - 18 * 60_000L),
                simSlot = 0
            ),
            verdict = SpamVerdict(
                isSpam = true,
                matchedRuleId = "preset_phish_1",
                matchedRuleName = "Suspicious Bitly / TinyURL Parcel Link",
                reason = "Matched Regex rule '(bit\\.ly|tinyurl\\.com|rb\\.gy)/[A-Za-z0-9]+'",
                score = 95
            )
        )
    )
}
