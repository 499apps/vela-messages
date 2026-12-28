package org.velamessages.app

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
import org.robolectric.annotation.Config
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.platform.translation.VelaTranslationService
import org.velamessages.app.ui.screens.ThreadScreen
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Real-HTTP loopback tests for [VelaTranslationService] and [ThreadScreen] translation flows.
 *
 * Uses a self-contained pure `java.net.ServerSocket` HTTP/1.1 loopback server so these tests
 * compile cleanly against Android's bootclasspath (without `com.sun.net.httpserver.*`).
 * Intentionally NEVER sets `overrideTranslatorForTest`: every assertion exercises actual
 * `HttpURLConnection` calls, request headers, query/POST encoding, redirect handling,
 * HTTPS enforcement, provider fallback order, LRU caching, and UI retry behavior.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class TranslationTransportTest {

    @get:Rule
    val composeRule = createComposeRule()

    private data class LoopbackRequest(
        val method: String,
        val path: String,
        val rawQuery: String,
        val headers: Map<String, String>,
        val body: String
    )

    private data class LoopbackResponse(
        val statusCode: Int,
        val body: String = "",
        val contentType: String = "text/plain; charset=UTF-8",
        val headers: Map<String, String> = emptyMap()
    )

    private class LoopbackHttpServer(
        private val routes: Map<String, (LoopbackRequest) -> LoopbackResponse>
    ) {
        private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val running = AtomicBoolean(true)
        private val executor = Executors.newCachedThreadPool()

        val port: Int get() = serverSocket.localPort
        val baseUrl: String get() = "http://127.0.0.1:$port"

        fun start() {
            val acceptThread = Thread({
                while (running.get()) {
                    try {
                        val socket = serverSocket.accept()
                        executor.submit { handleClient(socket) }
                    } catch (_: SocketException) {
                        break
                    } catch (_: Throwable) {
                        if (!running.get()) break
                    }
                }
            }, "LoopbackHttpServer-$port")
            acceptThread.isDaemon = true
            acceptThread.start()
        }

        fun stop() {
            running.set(false)
            runCatching { serverSocket.close() }
            executor.shutdownNow()
        }

        private fun handleClient(socket: Socket) {
            socket.use { sock ->
                sock.soTimeout = 5_000
                val input = sock.getInputStream()
                val requestLine = readLineAscii(input) ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].trim()
                val target = parts[1].trim()
                val qIdx = target.indexOf('?')
                val path = if (qIdx >= 0) target.substring(0, qIdx) else target
                val rawQuery = if (qIdx >= 0) target.substring(qIdx + 1) else ""

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readLineAscii(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val key = line.substring(0, colon).trim().lowercase()
                        val value = line.substring(colon + 1).trim()
                        headers[key] = value
                    }
                }

                val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                val body = if (contentLength > 0) {
                    val buf = ByteArray(contentLength)
                    var readTotal = 0
                    while (readTotal < contentLength) {
                        val n = input.read(buf, readTotal, contentLength - readTotal)
                        if (n <= 0) break
                        readTotal += n
                    }
                    String(buf, 0, readTotal, StandardCharsets.UTF_8)
                } else {
                    ""
                }

                val handler = routes[path]
                val resp = if (handler != null) {
                    runCatching {
                        handler(LoopbackRequest(method, path, rawQuery, headers, body))
                    }.getOrElse { err ->
                        LoopbackResponse(500, "handler error: ${err.message}")
                    }
                } else {
                    LoopbackResponse(404, "not found")
                }

                val bodyBytes = resp.body.toByteArray(StandardCharsets.UTF_8)
                val sb = StringBuilder()
                sb.append("HTTP/1.1 ").append(resp.statusCode).append(" ").append(reasonPhrase(resp.statusCode)).append("\r\n")
                sb.append("Content-Type: ").append(resp.contentType).append("\r\n")
                sb.append("Content-Length: ").append(bodyBytes.size).append("\r\n")
                sb.append("Connection: close\r\n")
                resp.headers.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
                sb.append("\r\n")

                val out = sock.getOutputStream()
                out.write(sb.toString().toByteArray(StandardCharsets.ISO_8859_1))
                out.write(bodyBytes)
                out.flush()
            }
        }

        private fun readLineAscii(input: InputStream): String? {
            val baos = ByteArrayOutputStream()
            var sawAny = false
            while (true) {
                val b = input.read()
                if (b == -1) break
                sawAny = true
                if (b == '\n'.code) break
                if (b != '\r'.code) baos.write(b)
            }
            return if (!sawAny && baos.size() == 0) null
            else String(baos.toByteArray(), StandardCharsets.ISO_8859_1)
        }

        private fun reasonPhrase(code: Int): String = when (code) {
            200 -> "OK"
            302 -> "Found"
            403 -> "Forbidden"
            404 -> "Not Found"
            500 -> "Internal Server Error"
            503 -> "Service Unavailable"
            else -> "Status"
        }
    }

    private var server: LoopbackHttpServer? = null
    private var baseUrl: String = ""

    @Volatile
    private var gtxHandler: (LoopbackRequest) -> LoopbackResponse = { LoopbackResponse(500, "unconfigured") }

    @Volatile
    private var myMemoryHandler: (LoopbackRequest) -> LoopbackResponse = { LoopbackResponse(500, "unconfigured") }

    @Volatile
    private var libreHandler: (LoopbackRequest) -> LoopbackResponse = { LoopbackResponse(500, "unconfigured") }

    private val evilRedirectHits = AtomicInteger(0)
    private val gtxHits = AtomicInteger(0)
    private val myMemoryHits = AtomicInteger(0)
    private val libreHits = AtomicInteger(0)

    @Before
    fun setUp() {
        VelaTranslationService.resetTestOverrides()
        evilRedirectHits.set(0)
        gtxHits.set(0)
        myMemoryHits.set(0)
        libreHits.set(0)

        val srv = LoopbackHttpServer(
            mapOf(
                "/translate_a/single" to { req ->
                    gtxHits.incrementAndGet()
                    gtxHandler(req)
                },
                "/get" to { req ->
                    myMemoryHits.incrementAndGet()
                    myMemoryHandler(req)
                },
                "/translate" to { req ->
                    libreHits.incrementAndGet()
                    libreHandler(req)
                },
                "/evil" to {
                    evilRedirectHits.incrementAndGet()
                    LoopbackResponse(200, """[[["PWNED","bad",null,null,10]],null,"en"]""", "application/json; charset=UTF-8")
                }
            )
        )
        srv.start()
        server = srv
        baseUrl = srv.baseUrl
        VelaTranslationService.gtxBaseUrl = "$baseUrl/translate_a/single"
        VelaTranslationService.myMemoryBaseUrl = "$baseUrl/get"
    }

    @After
    fun tearDown() {
        VelaTranslationService.resetTestOverrides()
        server?.stop()
        server = null
    }

    @Test
    fun gtx_rejectsDalvikUserAgent_andSucceedsWithMobileBrowserUserAgent() = runBlocking {
        val seenUa = AtomicReference<String?>(null)
        val seenAccept = AtomicReference<String?>(null)
        gtxHandler = { req ->
            val ua = req.headers["user-agent"]
            val accept = req.headers["accept"]
            seenUa.set(ua)
            seenAccept.set(accept)
            if (ua.isNullOrBlank() || ua.contains("Dalvik", ignoreCase = true) || accept.isNullOrBlank()) {
                LoopbackResponse(302, "redirect", headers = mapOf("Location" to "$baseUrl/sorry"))
            } else {
                jsonResponse(200, gtxPayload("Hi, friend", "es"))
            }
        }

        val res = VelaTranslationService.translate(
            text = "Hola amigo",
            sourceLang = "auto",
            targetLang = "en"
        )

        assertNull(res.errorMessage)
        assertEquals("Hi, friend", res.translatedText)
        assertEquals("es", res.detectedSourceLang)
        assertEquals("Translate", res.provider)
        assertEquals(1, gtxHits.get())
        assertEquals(0, myMemoryHits.get())
        val ua = seenUa.get().orEmpty()
        assertTrue("Expected Mozilla/5.0 User-Agent, got: $ua", ua.contains("Mozilla/5.0"))
        assertFalse("User-Agent must never contain Dalvik, got: $ua", ua.contains("Dalvik", ignoreCase = true))
        assertFalse("Accept header must be present", seenAccept.get().isNullOrBlank())
    }

    @Test
    fun gtx_http302_fallsBackToMyMemoryWithAutodetectForIncomingMessages() = runBlocking {
        gtxHandler = {
            LoopbackResponse(302, "Moved", headers = mapOf("Location" to "$baseUrl/sorry"))
        }
        val capturedQuery = AtomicReference<Map<String, String>>(emptyMap())
        myMemoryHandler = { req ->
            capturedQuery.set(parseFormParams(req.rawQuery))
            jsonResponse(200, myMemoryPayload(translatedText = "Hello friend", detectedLanguage = "es"))
        }

        val res = VelaTranslationService.translate(
            text = "Hola amigo",
            sourceLang = "auto",
            targetLang = "en"
        )

        assertNull(res.errorMessage)
        assertEquals("Hello friend", res.translatedText)
        assertEquals("es", res.detectedSourceLang)
        assertEquals("MyMemory", res.provider)
        assertEquals(1, gtxHits.get())
        assertEquals(1, myMemoryHits.get())
        assertEquals("autodetect|en", capturedQuery.get()["langpair"])
        assertEquals("Hola amigo", capturedQuery.get()["q"])
    }

    @Test
    fun myMemory_sameLanguage403_returnsOriginalTextCleanly() = runBlocking {
        gtxHandler = { LoopbackResponse(503, "Service Unavailable") }
        myMemoryHandler = {
            val obj = JSONObject()
                .put("responseStatus", 403)
                .put("responseData", JSONObject().put("translatedText", "PLEASE SELECT TWO DISTINCT LANGUAGES"))
            jsonResponse(200, obj.toString())
        }

        val res = VelaTranslationService.translate(
            text = "Hello world",
            sourceLang = "auto",
            targetLang = "en"
        )

        assertNull(res.errorMessage)
        assertEquals("Hello world", res.translatedText)
        assertEquals("same-language", res.provider)
        assertEquals("en", res.detectedSourceLang)
    }

    @Test
    fun gtx_longMessageOver1200Chars_usesPostAndFormUrlEncodedBody() = runBlocking {
        val longText = "Sentence block with details. ".repeat(55).trim()
        assertTrue("Expected >1200 chars, got ${longText.length}", longText.length > 1200)

        val seenMethod = AtomicReference<String?>(null)
        val seenContentType = AtomicReference<String?>(null)
        val seenRawQuery = AtomicReference<String?>(null)
        val seenBodyQ = AtomicReference<String?>(null)
        gtxHandler = { req ->
            seenMethod.set(req.method)
            seenContentType.set(req.headers["content-type"])
            seenRawQuery.set(req.rawQuery)
            seenBodyQ.set(parseFormParams(req.body)["q"])
            jsonResponse(200, gtxPayload("Translated long body", "en"))
        }

        val res = VelaTranslationService.translate(
            text = longText,
            sourceLang = "auto",
            targetLang = "es"
        )

        assertNull(res.errorMessage)
        assertEquals("Translated long body", res.translatedText)
        assertEquals("POST", seenMethod.get())
        assertTrue(
            "Expected form-urlencoded Content-Type, got: ${seenContentType.get()}",
            seenContentType.get().orEmpty().startsWith("application/x-www-form-urlencoded", ignoreCase = true)
        )
        assertFalse("Query string should not carry q= on POST", seenRawQuery.get().orEmpty().contains("&q="))
        assertEquals(longText, seenBodyQ.get())
    }

    @Test
    fun redirect_isNeverFollowedSilently() = runBlocking {
        gtxHandler = {
            LoopbackResponse(302, "Redirecting", headers = mapOf("Location" to "$baseUrl/evil"))
        }
        myMemoryHandler = {
            jsonResponse(200, myMemoryPayload("Safe fallback", "es"))
        }

        val res = VelaTranslationService.translate(
            text = "Hola",
            sourceLang = "auto",
            targetLang = "en"
        )

        assertEquals(0, evilRedirectHits.get())
        assertNull(res.errorMessage)
        assertEquals("Safe fallback", res.translatedText)
        assertEquals("MyMemory", res.provider)
    }

    @Test
    fun customLibreTranslate_sendsJsonPost_andFallsBackToGtxOnError() = runBlocking {
        VelaTranslationService.allowLoopbackHttpForTest = true
        val seenMethod = AtomicReference<String?>(null)
        val seenPayload = AtomicReference<JSONObject?>(null)
        libreHandler = { req ->
            seenMethod.set(req.method)
            seenPayload.set(JSONObject(req.body))
            val resp = JSONObject()
                .put("translatedText", "Bonjour")
                .put("detectedLanguage", JSONObject().put("language", "en"))
            jsonResponse(200, resp.toString())
        }
        gtxHandler = {
            jsonResponse(200, gtxPayload("GTX fallback", "en"))
        }

        val ok = VelaTranslationService.translate(
            text = "Hello",
            sourceLang = "en",
            targetLang = "fr",
            customEndpoint = baseUrl
        )
        assertNull(ok.errorMessage)
        assertEquals("Bonjour", ok.translatedText)
        assertEquals("LibreTranslate", ok.provider)
        assertEquals("en", ok.detectedSourceLang)
        assertEquals("POST", seenMethod.get())
        val payload = seenPayload.get()
        assertNotNull(payload)
        assertEquals("Hello", payload!!.getString("q"))
        assertEquals("en", payload.getString("source"))
        assertEquals("fr", payload.getString("target"))
        assertEquals("text", payload.getString("format"))
        assertEquals(0, gtxHits.get())

        // Now fail LibreTranslate -> must fall back cleanly to GTX
        VelaTranslationService.clearCache()
        libreHandler = { LoopbackResponse(500, "boom") }
        val fallback = VelaTranslationService.translate(
            text = "Hello",
            sourceLang = "en",
            targetLang = "fr",
            customEndpoint = baseUrl
        )
        assertNull(fallback.errorMessage)
        assertEquals("GTX fallback", fallback.translatedText)
        assertEquals("Translate", fallback.provider)
        assertEquals(2, libreHits.get())
        assertEquals(1, gtxHits.get())
    }

    @Test
    fun customLibreTranslate_enforcesHttpsInProduction_andRejectsNonLoopbackHttp() = runBlocking {
        gtxHandler = { jsonResponse(200, gtxPayload("From GTX", "en")) }
        libreHandler = {
            jsonResponse(200, JSONObject().put("translatedText", "Should not hit").toString())
        }

        // Production mode (allowLoopbackHttpForTest = false): http://127.0.0.1 must be ignored
        VelaTranslationService.allowLoopbackHttpForTest = false
        val r1 = VelaTranslationService.translate(
            text = "Good day",
            sourceLang = "en",
            targetLang = "de",
            customEndpoint = baseUrl
        )
        assertEquals(0, libreHits.get())
        assertEquals("From GTX", r1.translatedText)
        assertEquals("Translate", r1.provider)

        // Even with allowLoopbackHttpForTest = true, non-loopback http:// must still be rejected
        VelaTranslationService.allowLoopbackHttpForTest = true
        VelaTranslationService.clearCache()
        val r2 = VelaTranslationService.translate(
            text = "Good day",
            sourceLang = "en",
            targetLang = "de",
            customEndpoint = "http://example.com"
        )
        assertEquals(0, libreHits.get())
        assertEquals("From GTX", r2.translatedText)
        assertEquals("Translate", r2.provider)
    }

    @Test
    fun unicodeEmojiIndicAndMultiline_roundTripOverRealHttp() = runBlocking {
        val samples = listOf(
            "నమస్కారం, ఎలా ఉన్నారు?" to "Hello, how are you?",
            "नमस्ते दोस्त" to "Hello friend",
            "¿Cómo estás?" to "How are you?",
            "See you at 5 🎉" to "Nos vemos a las 5 🎉",
            "Line 1\nLine 2" to "Línea 1\nLínea 2"
        )
        val received = AtomicReference<String?>(null)
        gtxHandler = { req ->
            val q = parseFormParams(req.rawQuery)["q"]
            received.set(q)
            val reply = samples.firstOrNull { it.first == q }?.second ?: "unknown"
            jsonResponse(200, gtxPayload(reply, "auto"))
        }

        for ((input, expected) in samples) {
            val res = VelaTranslationService.translate(
                text = input,
                sourceLang = "auto",
                targetLang = "en"
            )
            assertNull("Unexpected error for '$input'", res.errorMessage)
            assertEquals("Server decoded query mismatch for '$input'", input, received.get())
            assertEquals("Translated output mismatch for '$input'", expected, res.translatedText)
        }
    }

    @Test
    fun emptyAndSameLanguageInputs_makeZeroHttpRequests() = runBlocking {
        val emptyRes = VelaTranslationService.translate("", sourceLang = "auto", targetLang = "en")
        val blankRes = VelaTranslationService.translate("   \n\t  ", sourceLang = "auto", targetLang = "en")
        val sameRes = VelaTranslationService.translate("Hello", sourceLang = "en", targetLang = "en")

        assertEquals("", emptyRes.translatedText)
        assertEquals("", blankRes.translatedText)
        assertEquals("Hello", sameRes.translatedText)
        assertEquals("same-language", sameRes.provider)
        assertEquals(0, gtxHits.get())
        assertEquals(0, myMemoryHits.get())
    }

    @Test
    fun cache_deduplicatesSuccess_isolatesCustomEndpoint_andNeverPoisonsOnFailure() = runBlocking {
        // 1. All providers fail -> returns friendly error, must NOT poison cache
        gtxHandler = { LoopbackResponse(500, "err") }
        myMemoryHandler = { LoopbackResponse(500, "err") }
        val fail = VelaTranslationService.translate("Hola", sourceLang = "auto", targetLang = "en")
        assertNotNull(fail.errorMessage)
        assertTrue(fail.errorMessage!!.contains("Translation unavailable"))
        assertEquals(1, gtxHits.get())
        assertEquals(1, myMemoryHits.get())

        // 2. Restore GTX -> retry with identical text succeeds (failure was not cached)
        gtxHandler = { jsonResponse(200, gtxPayload("Hello from GTX", "es")) }
        val recovered = VelaTranslationService.translate("Hola", sourceLang = "auto", targetLang = "en")
        assertNull(recovered.errorMessage)
        assertEquals("Hello from GTX", recovered.translatedText)
        assertEquals(2, gtxHits.get())

        // 3. Third identical call hits LRU cache (0 additional HTTP hits)
        val cached = VelaTranslationService.translate("Hola", sourceLang = "auto", targetLang = "en")
        assertEquals("Hello from GTX", cached.translatedText)
        assertEquals(2, gtxHits.get())

        // 4. Same text with a custom endpoint uses its own cache key (no collision)
        VelaTranslationService.allowLoopbackHttpForTest = true
        libreHandler = {
            jsonResponse(200, JSONObject().put("translatedText", "Hello from Libre").toString())
        }
        val fromLibre = VelaTranslationService.translate(
            text = "Hola",
            sourceLang = "auto",
            targetLang = "en",
            customEndpoint = baseUrl
        )
        assertEquals("Hello from Libre", fromLibre.translatedText)
        assertEquals("LibreTranslate", fromLibre.provider)
        assertEquals(1, libreHits.get())
    }

    @Test
    fun threadScreen_endToEndRealHttp_fallbackRetryAndTwoColumnTranslator() {
        // Phase A start: both providers return 500
        gtxHandler = { LoopbackResponse(500, "down") }
        myMemoryHandler = { LoopbackResponse(500, "down") }

        val repo = VelaRepository(seedSampleData = false)
        val incoming = repo.onIncomingSms(
            senderAddress = "+14155550199",
            body = "Hola amigo",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first
        val undoController = UndoSendController(repo)

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = undoController,
                    conversationId = incoming.conversationId,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Enable Translate Mode and tap T -> surfaces friendly error
        composeRule.onNodeWithTag("thread_translate_toggle_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("translate_msg_btn_${incoming.id}").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithText("Translation unavailable", substring = true, useUnmergedTree = true)
                    .assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Now GTX returns 302 and MyMemory returns 200 -> ONE tap on T retries and succeeds
        gtxHandler = {
            LoopbackResponse(302, "blocked", headers = mapOf("Location" to "$baseUrl/sorry"))
        }
        myMemoryHandler = {
            jsonResponse(200, myMemoryPayload("Hello from MyMemory", "es"))
        }
        composeRule.onNodeWithTag("translate_msg_btn_${incoming.id}").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithText("Hello from MyMemory", useUnmergedTree = true)
                    .assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Phase B: 2-column live translator over real HTTP via GTX
        gtxHandler = {
            jsonResponse(200, gtxPayload("Buenos días", "en"))
        }
        composeRule.onNodeWithTag("translate_left_input").performTextInput("Good morning")
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithText("Buenos días", useUnmergedTree = true)
                    .assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
    }

    private fun gtxPayload(translated: String, detectedLang: String): String {
        val segment = JSONArray().put(translated).put("src").put(JSONObject.NULL).put(JSONObject.NULL).put(10)
        val segments = JSONArray().put(segment)
        return JSONArray().put(segments).put(JSONObject.NULL).put(detectedLang).toString()
    }

    private fun myMemoryPayload(translatedText: String, detectedLanguage: String): String =
        JSONObject()
            .put("responseStatus", 200)
            .put(
                "responseData",
                JSONObject()
                    .put("translatedText", translatedText)
                    .put("detectedLanguage", detectedLanguage)
            )
            .toString()

    private fun parseFormParams(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return raw.split("&")
            .mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val key = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val value = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                key to value
            }
            .toMap()
    }

    private fun jsonResponse(code: Int, json: String): LoopbackResponse =
        LoopbackResponse(code, json, "application/json; charset=UTF-8")
}
