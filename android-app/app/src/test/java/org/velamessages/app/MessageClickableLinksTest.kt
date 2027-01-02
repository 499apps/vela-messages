package org.velamessages.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.velamessages.app.data.LinkMetadataFetcher
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.data.extractGoogleMapsUrlDetails
import org.velamessages.app.data.parseOpenGraphMeta
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.ui.components.MESSAGE_LINK_TAG
import org.velamessages.app.ui.components.buildLinkifiedMessageText
import org.velamessages.app.ui.components.extractMessageLinks
import org.velamessages.app.ui.screens.ThreadScreen
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class MessageClickableLinksTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        LinkMetadataFetcher.resetForTest()
    }

    @After
    fun tearDown() {
        LinkMetadataFetcher.resetForTest()
    }

    private fun generatePlacePng(): ByteArray {
        val bmp = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(AndroidColor.rgb(18, 92, 114))
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun startLoopbackMapsServer(
        handler: (path: String, baseUrl: String) -> Triple<Int, Map<String, String>, ByteArray>
    ): Pair<ServerSocket, String> {
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val baseUrl = "http://127.0.0.1:${server.localPort}"
        val running = AtomicBoolean(true)
        Executors.newSingleThreadExecutor().execute {
            while (running.get() && !server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    socket.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
                        val requestLine = reader.readLine().orEmpty()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val path = requestLine.split(' ').getOrNull(1).orEmpty()
                        val (status, headers, body) = handler(path, baseUrl)
                        val reason = when (status) {
                            200 -> "OK"
                            302 -> "Found"
                            else -> "Error"
                        }
                        val sb = StringBuilder()
                        sb.append("HTTP/1.1 $status $reason\r\n")
                        for ((k, v) in headers) {
                            sb.append("$k: $v\r\n")
                        }
                        sb.append("Content-Length: ${body.size}\r\n")
                        sb.append("Connection: close\r\n\r\n")
                        s.getOutputStream().apply {
                            write(sb.toString().toByteArray(Charsets.ISO_8859_1))
                            write(body)
                            flush()
                        }
                    }
                }
            }
        }
        return server to "http://127.0.0.1:${server.localPort}"
    }

    private val threeMapsBody = """
        https://maps.app.goo.gl/noxqvqR4cLLtRrF4A?g_st=ac
        https://maps.app.goo.gl/Nks59ScEsWjporQK6?g_st=ac

        https://maps.app.goo.gl/ASa8d6VMuwoXoZeX7?g_st=ac
    """.trimIndent()

    @Test
    fun extractMessageLinks_extractsMultipleMapsLinks_www_bareDomains_andSkipsEmailsAndVersions() {
        val sample = """
            $threeMapsBody
            Also visit www.nasa.gov/image-of-the-day/, check 499apps.com/vela!
            Wiki: https://en.wikipedia.org/wiki/Moon_(disambiguation).
            Contact support@499apps.com about v1.2.28.
        """.trimIndent()

        val links = extractMessageLinks(sample)
        val urls = links.map { it.normalizedUrl }
        assertEquals(
            listOf(
                "https://maps.app.goo.gl/noxqvqR4cLLtRrF4A?g_st=ac",
                "https://maps.app.goo.gl/Nks59ScEsWjporQK6?g_st=ac",
                "https://maps.app.goo.gl/ASa8d6VMuwoXoZeX7?g_st=ac",
                "https://www.nasa.gov/image-of-the-day/",
                "https://499apps.com/vela",
                "https://en.wikipedia.org/wiki/Moon_(disambiguation)"
            ),
            urls
        )
    }

    @Test
    fun buildLinkifiedMessageText_appliesUnderlineAndUrlAnnotationToEveryLink() {
        val annotated = buildLinkifiedMessageText(threeMapsBody, Color(0xFFE0F2FE))
        val urlAnnotations = annotated.getStringAnnotations(MESSAGE_LINK_TAG, 0, annotated.length)
        assertEquals(3, urlAnnotations.size)
        assertEquals("https://maps.app.goo.gl/noxqvqR4cLLtRrF4A?g_st=ac", urlAnnotations[0].item)
        assertEquals("https://maps.app.goo.gl/Nks59ScEsWjporQK6?g_st=ac", urlAnnotations[1].item)
        assertEquals("https://maps.app.goo.gl/ASa8d6VMuwoXoZeX7?g_st=ac", urlAnnotations[2].item)

        val underlinedSpans = annotated.spanStyles.filter { it.item.textDecoration == TextDecoration.Underline }
        assertEquals(3, underlinedSpans.size)
    }

    @Test
    fun threadScreen_multipleLinksInBubble_eachLinkOpensExactUrlViaActionView() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)
        val repo = VelaRepository(seedSampleData = false)
        val msg = repo.onIncomingSms(
            senderAddress = "+14155550155",
            body = threeMapsBody,
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = msg.conversationId,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        val textNode = composeRule.onNodeWithTag("message_text_${msg.id}", useUnmergedTree = true)
            .fetchSemanticsNode()
        val actions = textNode.config[SemanticsActions.CustomActions]
        assertEquals(3, actions.size)

        val expected = listOf(
            "https://maps.app.goo.gl/noxqvqR4cLLtRrF4A?g_st=ac",
            "https://maps.app.goo.gl/Nks59ScEsWjporQK6?g_st=ac",
            "https://maps.app.goo.gl/ASa8d6VMuwoXoZeX7?g_st=ac"
        )
        for ((idx, url) in expected.withIndex()) {
            assertTrue("Action $idx should invoke link", actions[idx].action())
            val started = shadowApp.nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, started.action)
            assertEquals(url, started.dataString)
        }
        assertNull(shadowApp.nextStartedActivity)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun threadScreen_linkOnlyBubble_longPressOpensReactionsAndDoubleTapEnablesSelection() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)
        val repo = VelaRepository(seedSampleData = false)
        val conv = repo.getOrCreateConversation("+14155550166", displayName = "Travel Buddy")
        val msg = repo.queueOutgoingMessage(
            conversationId = conv.id,
            body = threeMapsBody,
            sim = null,
            transport = org.velamessages.app.data.MessageTransport.SMS,
            pendingUndo = false
        )
        assertEquals(MessageDirection.OUTGOING, msg.direction)

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = conv.id,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Long-press on link bubble opens reactions menu, NOT a browser Intent
        composeRule.onNodeWithTag("message_text_${msg.id}", useUnmergedTree = true)
            .performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reaction_more_emojis_button").assertIsDisplayed()
        assertNull(shadowApp.nextStartedActivity)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun threadScreen_linkOnlyBubble_doubleTapEnablesTextSelectionWithoutOpeningBrowser() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)
        val repo = VelaRepository(seedSampleData = false)
        val conv = repo.getOrCreateConversation("+14155550177", displayName = "Alex")
        val msg = repo.queueOutgoingMessage(
            conversationId = conv.id,
            body = threeMapsBody,
            sim = null,
            transport = org.velamessages.app.data.MessageTransport.SMS,
            pendingUndo = false
        )

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = conv.id,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("message_text_${msg.id}", useUnmergedTree = true)
            .performTouchInput { doubleClick(delayMillis = 120L) }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()
        assertTrue(
            composeRule.onAllNodesWithTag("text_selection_active_hint", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        assertNull(shadowApp.nextStartedActivity)
    }

    @Test
    fun parseOpenGraphMeta_extractsHttpsOgImageAndSkipsSvgOrHttpImages() {
        val htmlHttps = """
            <html><head>
              <meta property="og:title" content="Pillars of Creation" />
              <meta property="og:image" content="/media/pillars.jpg" />
            </head></html>
        """.trimIndent()
        val parsed = parseOpenGraphMeta("https://www.nasa.gov/pillars", htmlHttps)
        assertEquals("https://www.nasa.gov/media/pillars.jpg", parsed?.imageUrl)

        val htmlSvg = """
            <html><head>
              <meta property="og:title" content="Vector Only" />
              <meta property="og:image" content="https://example.com/logo.svg" />
            </head></html>
        """.trimIndent()
        assertNull(parseOpenGraphMeta("https://example.com/page", htmlSvg)?.imageUrl)

        val htmlHttp = """
            <html><head>
              <meta property="og:title" content="Insecure Image" />
              <meta property="og:image" content="http://example.com/pic.jpg" />
            </head></html>
        """.trimIndent()
        assertNull(parseOpenGraphMeta("https://example.com/page", htmlHttp)?.imageUrl)
    }

    @Test
    fun threadScreen_multipleLinksInMessage_rendersHorizontalCarouselUnderBubbleAndOpensEachCard() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)
        val repo = VelaRepository(seedSampleData = false)
        repo.updateSettings { it.copy(richLinkPreviewsEnabled = false) }
        val conv = repo.getOrCreateConversation("+14155550188", displayName = "Road Trip")
        val msg = repo.queueOutgoingMessage(
            conversationId = conv.id,
            body = threeMapsBody,
            sim = null,
            transport = org.velamessages.app.data.MessageTransport.SMS,
            pendingUndo = false
        )

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = conv.id,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        val bubbleBounds = composeRule.onNodeWithTag("message_bubble_${msg.id}", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val carouselBounds = composeRule.onNodeWithTag("link_preview_carousel_${msg.id}", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected carousel (top=${carouselBounds.top}) directly under bubble (bottom=${bubbleBounds.bottom})",
            carouselBounds.top >= bubbleBounds.bottom - 2.dp
        )

        val card0 = composeRule.onNodeWithTag("link_preview_card_${msg.id}_0", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val card1 = composeRule.onNodeWithTag("link_preview_card_${msg.id}_1", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Expected horizontal cards: card0.left=${card0.left} < card1.left=${card1.left}", card0.left < card1.left)
        assertTrue(
            "Expected cards on same horizontal row: card0.top=${card0.top}, card1.top=${card1.top}",
            kotlin.math.abs((card0.top - card1.top).value) < 4f
        )

        val expected = listOf(
            "https://maps.app.goo.gl/noxqvqR4cLLtRrF4A?g_st=ac",
            "https://maps.app.goo.gl/Nks59ScEsWjporQK6?g_st=ac",
            "https://maps.app.goo.gl/ASa8d6VMuwoXoZeX7?g_st=ac"
        )
        for ((idx, url) in expected.withIndex()) {
            composeRule.onNodeWithTag("link_preview_carousel_${msg.id}", useUnmergedTree = true)
                .performScrollToIndex(idx)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("link_preview_card_${msg.id}_$idx", useUnmergedTree = true)
                .performClick()
            val started = shadowApp.nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, started.action)
            assertEquals(url, started.dataString)
        }
    }

    @Test
    fun threadScreen_singleLinkMessage_rendersSinglePreviewCardUnderBubbleAndOpensUrl() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)
        val repo = VelaRepository(seedSampleData = false)
        repo.updateSettings { it.copy(richLinkPreviewsEnabled = false) }
        val msg = repo.onIncomingSms(
            senderAddress = "+14155550191",
            body = "Check out https://499apps.com/vela",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = msg.conversationId,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("link_preview_carousel_${msg.id}", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("link_preview_card_${msg.id}_0", useUnmergedTree = true)
            .assertIsDisplayed()
            .performClick()
        val started = shadowApp.nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals("https://499apps.com/vela", started.dataString)
    }

    @Test
    fun extractGoogleMapsUrlDetails_andParseOpenGraphMeta_extractsPlaceNameAddressAndRealPhoto() {
        val fullUrl = "https://www.google.com/maps/place/Poppi's+Frozen+Yogurt,+3412+Bengal+Blvd,+Cottonwood+Heights,+UT+84121/data=!4m2!3m1!1s0x8752"
        val details = extractGoogleMapsUrlDetails(fullUrl)
        assertEquals("Poppi's Frozen Yogurt", details.placeName)
        assertEquals("3412 Bengal Blvd, Cottonwood Heights, UT 84121", details.address)

        val htmlWithPhoto = """
            <html><head>
              <meta content="Poppi's Frozen Yogurt · Cottonwood Heights, Utah" property="og:title">
              <meta content="https://dimg-pa.googleapis.com/ic/sample_place_photo" property="og:image">
            </head></html>
        """.trimIndent()
        val parsed = parseOpenGraphMeta(fullUrl, htmlWithPhoto)
        assertNotNull(parsed)
        assertEquals("Poppi's Frozen Yogurt", parsed!!.title)
        assertEquals("3412 Bengal Blvd, Cottonwood Heights, UT 84121", parsed.description)
        assertEquals("Google Maps", parsed.siteName)
        assertEquals("https://dimg-pa.googleapis.com/ic/sample_place_photo", parsed.imageUrl)

        // Generic Maps icon should be ignored, and area from og:title used when URL has no street address
        val menchiesUrl = "https://www.google.com/maps/place/Menchie's+Frozen+Yogurt/data=!4m2"
        val htmlWithIcon = """
            <html><head>
              <meta content="Menchie's Frozen Yogurt · South Jordan, Utah" property="og:title">
              <meta content="https://www.google.com/maps/about/images/icons/maps_512dp.png" property="og:image">
            </head></html>
        """.trimIndent()
        val parsedMenchies = parseOpenGraphMeta(menchiesUrl, htmlWithIcon)
        assertNotNull(parsedMenchies)
        assertEquals("Menchie's Frozen Yogurt", parsedMenchies!!.title)
        assertEquals("South Jordan, Utah", parsedMenchies.description)
        assertNull(parsedMenchies.imageUrl)
    }

    @Test
    fun linkMetadataFetcher_googleMapsShortLinkRedirect_fetchesPlaceNameAddressAndHeroPhoto() = runBlocking {
        val pngBytes = generatePlacePng()
        val (server, baseUrl) = startLoopbackMapsServer { path, serverBase ->
            when {
                path == "/short1" -> Triple(
                    302,
                    mapOf("Location" to "$serverBase/maps/place/Poppi's+Frozen+Yogurt,+3412+Bengal+Blvd,+Cottonwood+Heights,+UT+84121/data=!4m2"),
                    ByteArray(0)
                )
                path.startsWith("/maps/place/") -> {
                    val html = """
                        <html><head>
                          <meta content="Poppi's Frozen Yogurt · Cottonwood Heights, Utah" property="og:title">
                          <meta content="$serverBase/place_photo.png" property="og:image">
                        </head></html>
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                    Triple(200, mapOf("Content-Type" to "text/html; charset=UTF-8"), html)
                }
                path == "/place_photo.png" -> Triple(200, mapOf("Content-Type" to "image/png"), pngBytes)
                else -> Triple(404, mapOf("Content-Type" to "text/plain"), ByteArray(0))
            }
        }
        LinkMetadataFetcher.allowLoopbackForTest = true
        LinkMetadataFetcher.urlOverrideForTest = { url ->
            if (url.contains("maps.app.goo.gl/noxqvqR4cLLtRrF4A")) "$baseUrl/short1" else url
        }
        try {
            val preview = LinkMetadataFetcher.fetchIfEnabled("https://maps.app.goo.gl/noxqvqR4cLLtRrF4A?g_st=ac", true)
            assertNotNull(preview)
            assertEquals("Poppi's Frozen Yogurt", preview!!.title)
            assertEquals("3412 Bengal Blvd, Cottonwood Heights, UT 84121", preview.description)
            assertEquals("Google Maps", preview.siteName)
            assertEquals("$baseUrl/place_photo.png", preview.imageUrl)

            val bitmap = LinkMetadataFetcher.fetchPreviewImageBitmap(preview.imageUrl!!)
            assertNotNull(bitmap)
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun threadScreen_googleMapsLinkCarousel_displaysResolvedLocationNameAddressAndPhoto() {
        val pngBytes = generatePlacePng()
        val (server, baseUrl) = startLoopbackMapsServer { path, serverBase ->
            when {
                path == "/short1" -> Triple(
                    302,
                    mapOf("Location" to "$serverBase/maps/place/Poppi's+Frozen+Yogurt,+3412+Bengal+Blvd,+Cottonwood+Heights,+UT+84121/data=!4m2"),
                    ByteArray(0)
                )
                path.startsWith("/maps/place/") -> {
                    val html = """
                        <html><head>
                          <meta content="Poppi's Frozen Yogurt · Cottonwood Heights, Utah" property="og:title">
                          <meta content="$serverBase/place_photo.png" property="og:image">
                        </head></html>
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                    Triple(200, mapOf("Content-Type" to "text/html; charset=UTF-8"), html)
                }
                path == "/place_photo.png" -> Triple(200, mapOf("Content-Type" to "image/png"), pngBytes)
                else -> Triple(404, mapOf("Content-Type" to "text/plain"), ByteArray(0))
            }
        }
        LinkMetadataFetcher.allowLoopbackForTest = true
        LinkMetadataFetcher.urlOverrideForTest = { url ->
            if (url.contains("maps.app.goo.gl/noxqvqR4cLLtRrF4A")) "$baseUrl/short1" else url
        }
        try {
            val repo = VelaRepository(seedSampleData = false)
            val conv = repo.getOrCreateConversation("+14155550199", displayName = "Dessert Crew")
            val msg = repo.queueOutgoingMessage(
                conversationId = conv.id,
                body = "Meet here: https://maps.app.goo.gl/noxqvqR4cLLtRrF4A?g_st=ac",
                sim = null,
                transport = org.velamessages.app.data.MessageTransport.SMS,
                pendingUndo = false
            )

            composeRule.setContent {
                MaterialTheme {
                    ThreadScreen(
                        activity = null,
                        repository = repo,
                        undoSendController = UndoSendController(repo),
                        conversationId = conv.id,
                        onBack = {}
                    )
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    composeRule.onNodeWithTag("link_preview_hero_image_${msg.id}_0", useUnmergedTree = true)
                        .fetchSemanticsNode()
                    true
                }.getOrDefault(false)
            }

            composeRule.onNodeWithTag("link_preview_hero_image_${msg.id}_0", useUnmergedTree = true)
                .assertIsDisplayed()
            val heroBounds = composeRule.onNodeWithTag("link_preview_hero_image_${msg.id}_0", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            val heroHeight = heroBounds.bottom - heroBounds.top
            assertTrue("Expected larger hero image >= 150.dp, got $heroHeight", heroHeight >= 150.dp)
            composeRule.onNodeWithTag("link_preview_title_${msg.id}_0", useUnmergedTree = true)
                .assertTextContains("Poppi's Frozen Yogurt")
            composeRule.onNodeWithTag("link_preview_subtitle_${msg.id}_0", useUnmergedTree = true)
                .assertTextContains("3412 Bengal Blvd, Cottonwood Heights, UT 84121")
            composeRule.onNodeWithTag("link_preview_action_${msg.id}_0", useUnmergedTree = true)
                .assertIsDisplayed()
            composeRule.onNodeWithText("Open in Maps", useUnmergedTree = true)
                .assertIsDisplayed()
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun loadSettings_migratesLegacyRichLinkPreviewsFalseToTrueOnce_andRespectsManualOptOut() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val prefs = ctx.getSharedPreferences("vela_rich_link_mig_${System.nanoTime()}", Context.MODE_PRIVATE)
        // Simulate an upgrader coming from v1.2.29 or earlier where false was persisted without migration flag
        prefs.edit()
            .putBoolean("rich_link_previews_enabled", false)
            .commit()

        val upgradedRepo = VelaRepository(prefs = prefs, seedSampleData = false)
        assertTrue(upgradedRepo.settings.value.richLinkPreviewsEnabled)
        assertTrue(prefs.getBoolean("rich_link_previews_default_on_v2", false))

        // User explicitly turns Rich Link Previews OFF after migration — must stay OFF on next launch
        upgradedRepo.updateSettings { it.copy(richLinkPreviewsEnabled = false) }
        val relaunchedRepo = VelaRepository(prefs = prefs, seedSampleData = false)
        assertFalse(relaunchedRepo.settings.value.richLinkPreviewsEnabled)
    }
}
