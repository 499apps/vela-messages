package org.velamessages.app.platform.translation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class VelaLanguage(
    val code: String,
    val name: String,
    val nativeName: String
)

data class TranslationResult(
    val translatedText: String,
    val detectedSourceLang: String? = null,
    val provider: String = "",
    val errorMessage: String? = null
)

fun interface VelaTranslator {
    suspend fun translate(
        text: String,
        sourceLang: String,
        targetLang: String,
        customEndpoint: String
    ): TranslationResult
}

/**
 * Privacy-first, on-demand translation service.
 * - Zero background or automatic message scanning — translates ONLY text the user explicitly taps or types.
 * - Zero cookies, zero redirects, strict 5s/7s timeouts, and an in-memory LRU cache (max 200 entries).
 * - Supports optional user-supplied self-hosted LibreTranslate HTTPS endpoint, keyless Google GTX,
 *   and keyless MyMemory fallback.
 */
object VelaTranslationService {

    val SUPPORTED_LANGUAGES: List<VelaLanguage> = listOf(
        VelaLanguage("en", "English", "English"),
        VelaLanguage("es", "Spanish", "Español"),
        VelaLanguage("fr", "French", "Français"),
        VelaLanguage("de", "German", "Deutsch"),
        VelaLanguage("hi", "Hindi", "हिन्दी"),
        VelaLanguage("te", "Telugu", "తెలుగు"),
        VelaLanguage("ta", "Tamil", "தமிழ்"),
        VelaLanguage("kn", "Kannada", "ಕನ್ನಡ"),
        VelaLanguage("ml", "Malayalam", "മലയാളം"),
        VelaLanguage("mr", "Marathi", "मराठी"),
        VelaLanguage("gu", "Gujarati", "ગુજરાતી"),
        VelaLanguage("bn", "Bengali", "বাংলা"),
        VelaLanguage("pa", "Punjabi", "ਪੰਜਾਬੀ"),
        VelaLanguage("ur", "Urdu", "اردو"),
        VelaLanguage("ar", "Arabic", "العربية"),
        VelaLanguage("zh-CN", "Chinese (Simplified)", "简体中文"),
        VelaLanguage("zh-TW", "Chinese (Traditional)", "繁體中文"),
        VelaLanguage("ja", "Japanese", "日本語"),
        VelaLanguage("ko", "Korean", "한국어"),
        VelaLanguage("pt", "Portuguese", "Português"),
        VelaLanguage("it", "Italian", "Italiano"),
        VelaLanguage("ru", "Russian", "Русский"),
        VelaLanguage("tr", "Turkish", "Türkçe"),
        VelaLanguage("vi", "Vietnamese", "Tiếng Việt"),
        VelaLanguage("th", "Thai", "ไทย"),
        VelaLanguage("id", "Indonesian", "Bahasa Indonesia"),
        VelaLanguage("pl", "Polish", "Polski"),
        VelaLanguage("nl", "Dutch", "Nederlands"),
        VelaLanguage("sv", "Swedish", "Svenska"),
        VelaLanguage("el", "Greek", "Ελληνικά"),
        VelaLanguage("he", "Hebrew", "עברית"),
        VelaLanguage("uk", "Ukrainian", "Українська"),
        VelaLanguage("tl", "Filipino", "Tagalog"),
        VelaLanguage("sw", "Swahili", "Kiswahili")
    )

    private const val MAX_CACHE_ENTRIES = 200
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 7_000
    internal const val DEFAULT_GTX_BASE_URL = "https://translate.googleapis.com/translate_a/single"
    internal const val DEFAULT_MYMEMORY_BASE_URL = "https://api.mymemory.translated.net/get"
    internal const val HTTP_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val cache = object : LinkedHashMap<String, TranslationResult>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TranslationResult>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    @Volatile
    var overrideTranslatorForTest: VelaTranslator? = null

    @Volatile
    internal var gtxBaseUrl: String = DEFAULT_GTX_BASE_URL

    @Volatile
    internal var myMemoryBaseUrl: String = DEFAULT_MYMEMORY_BASE_URL

    @Volatile
    internal var allowLoopbackHttpForTest: Boolean = false

    internal fun resetTestOverrides() {
        overrideTranslatorForTest = null
        gtxBaseUrl = DEFAULT_GTX_BASE_URL
        myMemoryBaseUrl = DEFAULT_MYMEMORY_BASE_URL
        allowLoopbackHttpForTest = false
        clearCache()
    }

    fun languageByCode(code: String): VelaLanguage =
        SUPPORTED_LANGUAGES.firstOrNull { it.code.equals(code, ignoreCase = true) }
            ?: VelaLanguage(code, code.uppercase(), code.uppercase())

    fun clearCache() {
        synchronized(cache) { cache.clear() }
    }

    suspend fun translate(
        text: String,
        sourceLang: String = "auto",
        targetLang: String,
        customEndpoint: String = ""
    ): TranslationResult {
        val clean = text.trim()
        if (clean.isEmpty()) return TranslationResult(translatedText = "")
        if (!sourceLang.equals("auto", ignoreCase = true) &&
            sourceLang.equals(targetLang, ignoreCase = true)
        ) {
            return TranslationResult(
                translatedText = clean,
                detectedSourceLang = sourceLang,
                provider = "same-language"
            )
        }

        val trimmedEndpoint = customEndpoint.trim()
        val cacheKey = "${sourceLang.lowercase()}|${targetLang.lowercase()}|$trimmedEndpoint|$clean"
        synchronized(cache) {
            cache[cacheKey]?.let { return it }
        }

        val override = overrideTranslatorForTest
        if (override != null) {
            val result = override.translate(clean, sourceLang, targetLang, trimmedEndpoint)
            if (result.errorMessage == null && result.translatedText.isNotEmpty()) {
                synchronized(cache) { cache[cacheKey] = result }
            }
            return result
        }

        return withContext(Dispatchers.IO) {
            // 1. Optional user-supplied self-hosted LibreTranslate HTTPS endpoint
            val isAllowedEndpoint = trimmedEndpoint.startsWith("https://", ignoreCase = true) ||
                (allowLoopbackHttpForTest && (
                    trimmedEndpoint.startsWith("http://127.0.0.1:", ignoreCase = true) ||
                        trimmedEndpoint.startsWith("http://127.0.0.1/", ignoreCase = true) ||
                        trimmedEndpoint.startsWith("http://localhost:", ignoreCase = true) ||
                        trimmedEndpoint.startsWith("http://localhost/", ignoreCase = true)
                    ))
            if (isAllowedEndpoint) {
                tryLibreTranslate(clean, sourceLang, targetLang, trimmedEndpoint)?.let { res ->
                    synchronized(cache) { cache[cacheKey] = res }
                    return@withContext res
                }
            }

            // 2. Primary free keyless endpoint
            tryGtx(clean, sourceLang, targetLang)?.let { res ->
                synchronized(cache) { cache[cacheKey] = res }
                return@withContext res
            }

            // 3. Fallback free keyless endpoint (supports "autodetect" for incoming messages)
            tryMyMemory(clean, sourceLang, targetLang)?.let { res ->
                synchronized(cache) { cache[cacheKey] = res }
                return@withContext res
            }

            TranslationResult(
                translatedText = "",
                errorMessage = "Translation unavailable. Check your internet connection and try again."
            )
        }
    }

    internal fun parseGtxResponse(json: String): Pair<String, String?>? = runCatching {
        val root = JSONArray(json)
        val segments = root.optJSONArray(0) ?: return null
        val sb = StringBuilder()
        for (i in 0 until segments.length()) {
            val seg = segments.optJSONArray(i) ?: continue
            val translatedPart = seg.optString(0, "")
            if (translatedPart.isNotEmpty()) sb.append(translatedPart)
        }
        val detected = root.optString(2, "").takeIf { it.isNotBlank() && it != "null" }
        val result = sb.toString().trim()
        if (result.isEmpty()) null else result to detected
    }.getOrNull()

    internal fun resolveMyMemoryLangPair(sourceLang: String, targetLang: String): String {
        val src = if (sourceLang.equals("auto", ignoreCase = true)) "autodetect" else sourceLang
        return "$src|$targetLang"
    }

    internal fun parseMyMemoryResponse(json: String): String? = parseMyMemoryDetailed(json)?.first

    internal fun parseMyMemoryDetailed(json: String): Pair<String, String?>? = runCatching {
        val root = JSONObject(json)
        val status = root.optInt("responseStatus", 200)
        val responseData = root.optJSONObject("responseData") ?: return null
        val translated = responseData.optString("translatedText", "").trim()
        val detected = responseData.optString("detectedLanguage", "").takeIf { it.isNotBlank() && it != "null" }
        if (translated.isEmpty()) return null
        val upper = translated.uppercase()
        if (status != 200 ||
            upper.contains("PLEASE SELECT TWO DISTINCT LANGUAGES") ||
            upper.contains("INVALID TARGET LANGUAGE")
        ) {
            return null
        }
        translated to detected
    }.getOrNull()

    private fun tryLibreTranslate(
        text: String,
        sourceLang: String,
        targetLang: String,
        baseUrl: String
    ): TranslationResult? = runCatching {
        val endpoint = baseUrl.trimEnd('/') + "/translate"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            doOutput = true
            setRequestProperty("User-Agent", HTTP_USER_AGENT)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        try {
            val payload = JSONObject().apply {
                put("q", text)
                put("source", sourceLang)
                put("target", targetLang)
                put("format", "text")
            }.toString()
            conn.outputStream.use { it.write(payload.toByteArray(StandardCharsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            val obj = JSONObject(body)
            val translated = obj.optString("translatedText", "").trim()
            if (translated.isEmpty()) null
            else TranslationResult(
                translatedText = translated,
                detectedSourceLang = obj.optJSONObject("detectedLanguage")?.optString("language"),
                provider = "LibreTranslate"
            )
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun tryGtx(text: String, sourceLang: String, targetLang: String): TranslationResult? = runCatching {
        val q = URLEncoder.encode(text, "UTF-8")
        val sl = URLEncoder.encode(sourceLang, "UTF-8")
        val tl = URLEncoder.encode(targetLang, "UTF-8")
        val usePost = text.length > 1200
        val url = if (usePost) {
            "$gtxBaseUrl?client=gtx&sl=$sl&tl=$tl&dt=t"
        } else {
            "$gtxBaseUrl?client=gtx&sl=$sl&tl=$tl&dt=t&q=$q"
        }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = if (usePost) "POST" else "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", HTTP_USER_AGENT)
            setRequestProperty("Accept", "application/json,text/plain,*/*")
            if (usePost) {
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            }
        }
        try {
            if (usePost) {
                conn.outputStream.use { it.write("q=$q".toByteArray(StandardCharsets.UTF_8)) }
            }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            val (translated, detected) = parseGtxResponse(body) ?: return null
            TranslationResult(
                translatedText = translated,
                detectedSourceLang = detected,
                provider = "Translate"
            )
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun tryMyMemory(text: String, sourceLang: String, targetLang: String): TranslationResult? = runCatching {
        val q = URLEncoder.encode(text, "UTF-8")
        val langPairRaw = resolveMyMemoryLangPair(sourceLang, targetLang)
        val langPair = URLEncoder.encode(langPairRaw, "UTF-8")
        val url = "$myMemoryBaseUrl?q=$q&langpair=$langPair"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", HTTP_USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            val root = JSONObject(body)
            val status = root.optInt("responseStatus", 200)
            val rawText = root.optJSONObject("responseData")?.optString("translatedText", "").orEmpty()
            if (status == 403 && rawText.uppercase().contains("PLEASE SELECT TWO DISTINCT LANGUAGES")) {
                return TranslationResult(
                    translatedText = text,
                    detectedSourceLang = targetLang,
                    provider = "same-language"
                )
            }
            val (translated, detected) = parseMyMemoryDetailed(body) ?: return null
            TranslationResult(
                translatedText = translated,
                detectedSourceLang = detected ?: sourceLang.takeIf { !it.equals("auto", ignoreCase = true) },
                provider = "MyMemory"
            )
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}
