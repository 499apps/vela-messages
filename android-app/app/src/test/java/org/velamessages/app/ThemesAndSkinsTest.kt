package org.velamessages.app

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.AppSettings
import org.velamessages.app.data.ThreadCustomization
import org.velamessages.app.data.VelaBackupCrypto
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.data.VelaSkinCatalog
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.platform.media.ThemeWallpaperRepository
import org.velamessages.app.ui.components.resolveSkinBubbleColors
import org.velamessages.app.ui.screens.SettingsScreen
import org.velamessages.app.ui.screens.ThreadScreen
import org.velamessages.app.ui.theme.VelaTheme
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class ThemesAndSkinsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        ThemeWallpaperRepository.clearAllDownloadedSkins(ctx)
        ThemeWallpaperRepository.resetForTest()
    }

    @After
    fun tearDown() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        ThemeWallpaperRepository.clearAllDownloadedSkins(ctx)
        ThemeWallpaperRepository.resetForTest()
    }

    private fun startLoopbackServer(
        handler: (path: String) -> Triple<Int, String, ByteArray>
    ): Pair<ServerSocket, String> {
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val running = AtomicBoolean(true)
        val exec = Executors.newSingleThreadExecutor()
        exec.execute {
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
                        val (status, contentType, body) = handler(path)
                        val reason = if (status == 200) "OK" else "Error"
                        val header = (
                            "HTTP/1.1 $status $reason\r\n" +
                                "Content-Type: $contentType\r\n" +
                                "Content-Length: ${body.size}\r\n" +
                                "Connection: close\r\n\r\n"
                            ).toByteArray(Charsets.ISO_8859_1)
                        s.getOutputStream().apply {
                            write(header)
                            write(body)
                            flush()
                        }
                    }
                }
            }
        }
        return server to "http://127.0.0.1:${server.localPort}"
    }

    private fun generateGradientPng(width: Int, height: Int): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                Color.rgb(12, 34, 72),
                Color.rgb(165, 118, 52),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        val out = ByteArrayOutputStream()
        // Use JPEG at quality 90 so test payloads stay realistic under Robolectric too
        bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun skinCatalog_everySkinMeetsWcagContrastAndUsesHttpsOnly() {
        val white = 0xFFFFFFFFL
        val darkText = 0xFF0F172AL
        val lightText = 0xFFF1F5F9L

        val catalog = VelaSkinCatalog.allSkins + VelaSkinCatalog.customPhotoSkin
        assertTrue(catalog.size >= 13)

        for (skin in catalog) {
            val outDarkRatio = VelaSkinCatalog.contrastRatio(white, skin.outgoingBubbleDarkArgb)
            val outLightRatio = VelaSkinCatalog.contrastRatio(white, skin.outgoingBubbleLightArgb)
            val inDarkRatio = VelaSkinCatalog.contrastRatio(lightText, skin.incomingBubbleDarkArgb)
            val inLightRatio = VelaSkinCatalog.contrastRatio(darkText, skin.incomingBubbleLightArgb)

            assertTrue(
                "${skin.id} outgoingDark contrast too low: $outDarkRatio",
                outDarkRatio >= 4.5
            )
            assertTrue(
                "${skin.id} outgoingLight contrast too low: $outLightRatio",
                outLightRatio >= 4.5
            )
            assertTrue(
                "${skin.id} incomingDark contrast too low: $inDarkRatio",
                inDarkRatio >= 7.0
            )
            assertTrue(
                "${skin.id} incomingLight contrast too low: $inLightRatio",
                inLightRatio >= 7.0
            )

            skin.imageUrl?.let { url ->
                assertTrue("${skin.id} URL must use HTTPS: $url", url.startsWith("https://"))
            }
        }
    }

    @Test
    fun wallpaperRepository_realHttpDownload_downscalesCachesWebpAndReloadsOffline() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val pngBytes = generateGradientPng(1400, 1050)
        val (server, baseUrl) = startLoopbackServer {
            Triple(200, "image/jpeg", pngBytes)
        }
        val skin = VelaSkinCatalog.nasaSkins.first()
        ThemeWallpaperRepository.urlResolverForTest = { "$baseUrl/pillars.jpg" }

        try {
            val result = ThemeWallpaperRepository.downloadAndCacheSkin(ctx, skin)
            assertTrue("Expected download success: ${result.exceptionOrNull()}", result.isSuccess)
            val file = result.getOrThrow()
            assertTrue(file.exists())
            assertTrue(file.name.endsWith(".webp"))
            assertTrue("Expected compact WebP < 150 KB, got ${file.length()} bytes", file.length() < 150_000L)

            val decoded = BitmapFactory.decodeFile(file.absolutePath)
            assertNotNull(decoded)
            assertTrue("Expected max dimension <= 1080px, got ${decoded!!.width}x${decoded.height}", maxOf(decoded.width, decoded.height) <= 1080)
            decoded.recycle()

            // Close server and confirm offline reload works from cache
            server.close()
            assertTrue(ThemeWallpaperRepository.isSkinDownloaded(ctx, skin.id))
            assertNotNull(ThemeWallpaperRepository.loadCachedBitmapSync(ctx, skin.id))

            val (count, bytes) = ThemeWallpaperRepository.getCachedStats(ctx)
            assertEquals(1, count)
            assertTrue(bytes > 0L)

            val removed = ThemeWallpaperRepository.clearAllDownloadedSkins(ctx)
            assertEquals(1, removed)
            assertFalse(ThemeWallpaperRepository.isSkinDownloaded(ctx, skin.id))
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun wallpaperRepository_rejectsCorruptPayloadAndHttp500WithoutLeavingCacheFile() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val skin = VelaSkinCatalog.fineArtSkins.first()
        val (server, baseUrl) = startLoopbackServer { path ->
            if (path.contains("corrupt")) {
                Triple(200, "image/jpeg", "not-an-image-at-all".toByteArray())
            } else {
                Triple(500, "text/plain", "Internal Server Error".toByteArray())
            }
        }
        try {
            ThemeWallpaperRepository.urlResolverForTest = { "$baseUrl/corrupt.jpg" }
            assertTrue(ThemeWallpaperRepository.downloadAndCacheSkin(ctx, skin).isFailure)
            assertFalse(ThemeWallpaperRepository.isSkinDownloaded(ctx, skin.id))

            ThemeWallpaperRepository.urlResolverForTest = { "$baseUrl/fail.jpg" }
            assertTrue(ThemeWallpaperRepository.downloadAndCacheSkin(ctx, skin).isFailure)
            assertFalse(ThemeWallpaperRepository.isSkinDownloaded(ctx, skin.id))
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun settingsScreen_switchesToThemesTab_filtersAppliesSkinAndTogglesInboxOption() {
        val repo = VelaRepository(seedSampleData = false)
        composeRule.setContent {
            VelaTheme(settings = AppSettings()) {
                SettingsScreen(
                    repository = repo,
                    onOpenRcs = {},
                    onOpenBackup = {},
                    onOpenTrash = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_tab_general").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_tab_themes").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("themes_live_preview_card").assertIsDisplayed()
        composeRule.onNodeWithTag("themes_scrim_slider").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("themes_apply_inbox_toggle").performScrollTo()
        composeRule.onNodeWithContentDescription("Apply subtly to Inbox list").performClick()
        composeRule.waitForIdle()
        assertTrue(repo.settings.value.applySkinToInbox)

        composeRule.onNodeWithTag("themes_filter_minimal").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skin_card_builtin_aurora").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("builtin_aurora", repo.settings.value.activeSkinId)

        composeRule.onNodeWithTag("themes_filter_nasa").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skin_card_nasa_pillars").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("themes_filter_fine_art").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skin_card_art_starry_night").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("themes_storage_card").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun threadScreen_withActiveSkin_rendersBackdropAndRespectsPerContactBubbleOverride() {
        val repo = VelaRepository(seedSampleData = false)
        repo.updateSettings {
            it.copy(activeSkinId = "builtin_starfield", wallpaperScrimAlpha = 0.55f)
        }
        val msg = repo.onIncomingSms(
            senderAddress = "+14155550166",
            body = "Testing starfield backdrop",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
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

        composeRule.onNodeWithTag("chat_skin_backdrop").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_skin_procedural_backdrop").assertIsDisplayed()

        // Verify per-contact override takes precedence over active skin bubble color
        val skin = VelaSkinCatalog.resolveSkinById("builtin_starfield")
        val overrideArgb = 0xFFBE185DL
        val (outColor, _) = resolveSkinBubbleColors(
            skin = skin,
            isDark = true,
            customization = ThreadCustomization(
                conversationId = msg.conversationId,
                bubbleOutgoingArgb = overrideArgb
            ),
            defaultSurfaceVariant = androidx.compose.ui.graphics.Color.DarkGray
        )
        assertEquals(androidx.compose.ui.graphics.Color(overrideArgb), outColor)
    }

    @Test
    fun settingsAndVelabakBackup_persistsAndRestoresSkinScrimAndInboxToggle() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val prefs = ctx.getSharedPreferences("vela_skin_settings_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val repo = VelaRepository(prefs = prefs, seedSampleData = false)
            repo.updateSettings {
                it.copy(
                    activeSkinId = "art_starry_night",
                    wallpaperScrimAlpha = 0.62f,
                    applySkinToInbox = true,
                    customWallpaperPath = "/data/user/0/org.velamessages.app/files/vela_themes/custom_photo.webp"
                )
            }

            // Reload from SharedPreferences
            val reloaded = VelaRepository(prefs = prefs, seedSampleData = false)
            assertEquals("art_starry_night", reloaded.settings.value.activeSkinId)
            assertEquals(0.62f, reloaded.settings.value.wallpaperScrimAlpha, 0.001f)
            assertTrue(reloaded.settings.value.applySkinToInbox)
            assertTrue(reloaded.settings.value.customWallpaperPath.endsWith("custom_photo.webp"))

            // Round-trip through encrypted .velabak archive
            val archive = VelaBackupCrypto.encryptSnapshot(reloaded.exportPersistedSnapshot(), "SkinPass#2026")
            val restoredSnap = VelaBackupCrypto.decryptSnapshot(archive, "SkinPass#2026")
            assertEquals("art_starry_night", restoredSnap.settings!!.activeSkinId)
            assertEquals(0.62f, restoredSnap.settings!!.wallpaperScrimAlpha, 0.001f)
            assertTrue(restoredSnap.settings!!.applySkinToInbox)
            assertTrue(restoredSnap.settings!!.customWallpaperPath.endsWith("custom_photo.webp"))
        } finally {
            prefs.edit().clear().commit()
        }
    }

    @Test
    fun resDirectory_containsZeroBundledWallpaperRasterBloat() {
        val resDir = File("src/main/res")
        assertTrue("Expected res dir to exist at ${resDir.absolutePath}", resDir.exists())
        val rasterFiles = resDir.walkTopDown()
            .filter { file ->
                file.isFile &&
                    file.parentFile?.name?.startsWith("mipmap") != true &&
                    file.extension.lowercase() in setOf("png", "jpg", "jpeg", "webp")
            }
            .toList()
        assertTrue(
            "Expected 0 bundled wallpaper raster images in res/, found: ${rasterFiles.map { it.name }}",
            rasterFiles.isEmpty()
        )
    }
}
