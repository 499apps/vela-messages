package org.velamessages.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.webkit.MimeTypeMap
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure-Kotlin spec-compliant animated GIF89a encoder with a fixed 256-color Global Color Table
 * (6x6x6 RGB cube + 40-step grayscale ramp) and variable-width LZW compression.
 */
object Gif89aEncoder {

    private const val MIN_CODE_SIZE = 8
    private const val CLEAR_CODE = 1 shl MIN_CODE_SIZE // 256
    private const val END_CODE = CLEAR_CODE + 1        // 257
    private const val MAX_TABLE_SIZE = 4096
    private const val HASH_SIZE = 8192                 // power of 2, > 2 * MAX_TABLE_SIZE
    private const val HASH_MASK = HASH_SIZE - 1

    private val gctBytes = ByteArray(256 * 3)
    private val gctR = IntArray(256)
    private val gctG = IntArray(256)
    private val gctB = IntArray(256)

    init {
        var idx = 0
        for (r in 0..5) {
            for (g in 0..5) {
                for (b in 0..5) {
                    val rr = r * 51
                    val gg = g * 51
                    val bb = b * 51
                    gctR[idx] = rr
                    gctG[idx] = gg
                    gctB[idx] = bb
                    gctBytes[idx * 3] = rr.toByte()
                    gctBytes[idx * 3 + 1] = gg.toByte()
                    gctBytes[idx * 3 + 2] = bb.toByte()
                    idx++
                }
            }
        }
        // 40-step grayscale ramp for indices 216..255
        for (i in 0 until 40) {
            val v = ((i * 255) + 19) / 39
            gctR[idx] = v
            gctG[idx] = v
            gctB[idx] = v
            gctBytes[idx * 3] = v.toByte()
            gctBytes[idx * 3 + 1] = v.toByte()
            gctBytes[idx * 3 + 2] = v.toByte()
            idx++
        }
    }

    /**
     * Encodes ARGB [frames] (each of length `width * height`) into a looping GIF89a byte array.
     * [delayCs] is per-frame delay in hundredths of a second (centiseconds).
     */
    fun encode(
        width: Int,
        height: Int,
        frames: List<IntArray>,
        delayCs: Int = 11
    ): ByteArray {
        require(width in 1..65535) { "GIF width must be in 1..65535, got $width" }
        require(height in 1..65535) { "GIF height must be in 1..65535, got $height" }
        require(frames.isNotEmpty()) { "At least one frame is required" }

        val clampedDelay = delayCs.coerceIn(2, 65535)
        val expectedPixels = width * height
        val out = ByteArrayOutputStream(expectedPixels * frames.size / 3 + 1024)

        // 1. Header
        out.write('G'.code)
        out.write('I'.code)
        out.write('F'.code)
        out.write('8'.code)
        out.write('9'.code)
        out.write('a'.code)

        // 2. Logical Screen Descriptor (packed 0xF7: GCT=1, CR=7, Sort=0, Size=7 => 256 colors)
        writeShortLE(out, width)
        writeShortLE(out, height)
        out.write(0xF7)
        out.write(0x00) // Background color index
        out.write(0x00) // Pixel aspect ratio

        // 3. Global Color Table (768 bytes)
        out.write(gctBytes)

        // 4. NETSCAPE2.0 infinite loop application extension
        out.write(0x21)
        out.write(0xFF)
        out.write(0x0B)
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(0x03)
        out.write(0x01)
        out.write(0x00)
        out.write(0x00)
        out.write(0x00)

        val indexed = ByteArray(expectedPixels)
        val lzwEncoder = LzwBitEncoder(out)

        // 5. Image frames
        for (frame in frames) {
            require(frame.size >= expectedPixels) {
                "Frame size ${frame.size} is smaller than ${width}x${height} ($expectedPixels)"
            }
            for (i in 0 until expectedPixels) {
                indexed[i] = quantizeArgb(frame[i]).toByte()
            }

            // Graphic Control Extension
            out.write(0x21)
            out.write(0xF9)
            out.write(0x04)
            out.write(0x04) // Disposal method 1 (do not dispose), no transparency
            writeShortLE(out, clampedDelay)
            out.write(0x00) // Transparent color index (unused)
            out.write(0x00) // Block terminator

            // Image Descriptor
            out.write(0x2C)
            writeShortLE(out, 0)
            writeShortLE(out, 0)
            writeShortLE(out, width)
            writeShortLE(out, height)
            out.write(0x00) // No local color table, non-interlaced

            // LZW-compressed Image Data
            lzwEncoder.compressFrame(indexed, expectedPixels)
        }

        // 6. GIF Trailer
        out.write(0x3B)
        return out.toByteArray()
    }

    private fun quantizeArgb(argb: Int): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF

        // Nearest 6x6x6 cube entry
        val ri = ((r + 25) / 51).coerceIn(0, 5)
        val gi = ((g + 25) / 51).coerceIn(0, 5)
        val bi = ((b + 25) / 51).coerceIn(0, 5)
        val cubeIdx = ri * 36 + gi * 6 + bi
        val dr = r - gctR[cubeIdx]
        val dg = g - gctG[cubeIdx]
        val db = b - gctB[cubeIdx]
        val cubeDist = dr * dr + dg * dg + db * db

        // Nearest 40-step grayscale entry (indices 216..255)
        val lum = (r * 299 + g * 587 + b * 114 + 500) / 1000
        val grayStep = ((lum * 39 + 127) / 255).coerceIn(0, 39)
        val grayIdx = 216 + grayStep
        val gr = r - gctR[grayIdx]
        val gg = g - gctG[grayIdx]
        val gb = b - gctB[grayIdx]
        val grayDist = gr * gr + gg * gg + gb * gb

        return if (grayDist < cubeDist) grayIdx else cubeIdx
    }

    private fun writeShortLE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }

    /**
     * Fast open-addressing LZW compressor emitting LSB-first GIF sub-blocks (max 255 bytes each).
     */
    private class LzwBitEncoder(private val out: ByteArrayOutputStream) {
        private val hashKeys = IntArray(HASH_SIZE)
        private val hashValues = IntArray(HASH_SIZE)
        private val subBlock = ByteArray(255)
        private var subBlockLen = 0
        private var bitAccum = 0
        private var bitCount = 0

        fun compressFrame(pixels: ByteArray, length: Int) {
            out.write(MIN_CODE_SIZE)
            subBlockLen = 0
            bitAccum = 0
            bitCount = 0

            var codeSize = MIN_CODE_SIZE + 1 // 9 bits
            var nextCode = END_CODE + 1      // 258
            clearTable()

            emitCode(CLEAR_CODE, codeSize)
            if (length <= 0) {
                emitCode(END_CODE, codeSize)
                flushBits()
                out.write(0x00)
                return
            }

            var prefix = pixels[0].toInt() and 0xFF
            for (i in 1 until length) {
                val k = pixels[i].toInt() and 0xFF
                val key = (prefix shl 8) or k
                var slot = ((prefix shl 5) xor k xor (key ushr 3)) and HASH_MASK
                var foundCode = -1

                while (true) {
                    val existingKey = hashKeys[slot]
                    if (existingKey == -1) {
                        break
                    }
                    if (existingKey == key) {
                        foundCode = hashValues[slot]
                        break
                    }
                    slot = (slot + 1) and HASH_MASK
                }

                if (foundCode >= 0) {
                    prefix = foundCode
                } else {
                    emitCode(prefix, codeSize)
                    if (nextCode < MAX_TABLE_SIZE) {
                        // Lockstep with GIF decoder: bump codeSize right after emitting the code
                        // that causes decoder.nextCode to hit 1 shl codeSize.
                        if (nextCode == (1 shl codeSize) && codeSize < 12) {
                            codeSize++
                        }
                        hashKeys[slot] = key
                        hashValues[slot] = nextCode
                        nextCode++
                    } else {
                        emitCode(CLEAR_CODE, codeSize)
                        clearTable()
                        codeSize = MIN_CODE_SIZE + 1
                        nextCode = END_CODE + 1
                    }
                    prefix = k
                }
            }

            emitCode(prefix, codeSize)
            emitCode(END_CODE, codeSize)
            flushBits()
            out.write(0x00) // Sub-block terminator
        }

        private fun clearTable() {
            hashKeys.fill(-1)
        }

        private fun emitCode(code: Int, widthBits: Int) {
            bitAccum = bitAccum or (code shl bitCount)
            bitCount += widthBits
            while (bitCount >= 8) {
                subBlock[subBlockLen++] = (bitAccum and 0xFF).toByte()
                bitAccum = bitAccum ushr 8
                bitCount -= 8
                if (subBlockLen == 255) {
                    out.write(255)
                    out.write(subBlock, 0, 255)
                    subBlockLen = 0
                }
            }
        }

        private fun flushBits() {
            if (bitCount > 0) {
                subBlock[subBlockLen++] = (bitAccum and 0xFF).toByte()
                bitAccum = 0
                bitCount = 0
            }
            if (subBlockLen > 0) {
                out.write(subBlockLen)
                out.write(subBlock, 0, subBlockLen)
                subBlockLen = 0
            }
        }
    }
}

enum class GifAnimStyle {
    SPARKLE,
    CONFETTI,
    HEARTS,
    PULSE,
    WAVE,
    FIRE
}

data class GifPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val emoji: String,
    val category: String,
    val keywords: String,
    val bgStartArgb: Long,
    val bgEndArgb: Long,
    val accentArgb: Long,
    val animationStyle: GifAnimStyle
)

val VELA_GIF_CATEGORIES: List<String> = listOf(
    "All", "Celebrate", "Laugh", "Love", "Agree", "Hype", "Vibes"
)

val VELA_GIF_PRESETS: List<GifPreset> = listOf(
    // Celebrate (4)
    GifPreset(
        id = "party_time",
        title = "PARTY TIME!",
        subtitle = "Confetti drop",
        emoji = "🎉",
        category = "Celebrate",
        keywords = "party celebrate confetti hooray fun weekend",
        bgStartArgb = 0xFF3B0764L,
        bgEndArgb = 0xFFBE185DL,
        accentArgb = 0xFFFDE047L,
        animationStyle = GifAnimStyle.CONFETTI
    ),
    GifPreset(
        id = "happy_bday",
        title = "HAPPY B-DAY",
        subtitle = "Make a wish",
        emoji = "🎂",
        category = "Celebrate",
        keywords = "birthday cake wish celebrate party hbd",
        bgStartArgb = 0xFF1D4ED8L,
        bgEndArgb = 0xFF7C3AEDL,
        accentArgb = 0xFFF9A8D4L,
        animationStyle = GifAnimStyle.CONFETTI
    ),
    GifPreset(
        id = "cheers_to_you",
        title = "CHEERS!",
        subtitle = "To good news",
        emoji = "🥂",
        category = "Celebrate",
        keywords = "cheers toast champagne congrats celebrate",
        bgStartArgb = 0xFF0F172AL,
        bgEndArgb = 0xFF92400EL,
        accentArgb = 0xFFFBBF24L,
        animationStyle = GifAnimStyle.SPARKLE
    ),
    GifPreset(
        id = "big_congrats",
        title = "CONGRATS!",
        subtitle = "You crushed it",
        emoji = "🏆",
        category = "Celebrate",
        keywords = "congrats congratulations win trophy proud",
        bgStartArgb = 0xFF064E3BL,
        bgEndArgb = 0xFF0284C7L,
        accentArgb = 0xFF34D399L,
        animationStyle = GifAnimStyle.SPARKLE
    ),
    // Laugh (4)
    GifPreset(
        id = "im_crying",
        title = "IM CRYING",
        subtitle = "Too funny",
        emoji = "😂",
        category = "Laugh",
        keywords = "lol laugh crying funny joke lmao",
        bgStartArgb = 0xFF78350FL,
        bgEndArgb = 0xFFD97706L,
        accentArgb = 0xFFFEF08AL,
        animationStyle = GifAnimStyle.WAVE
    ),
    GifPreset(
        id = "rofl_mode",
        title = "NO WAY LOL",
        subtitle = "Actually dying",
        emoji = "🤣",
        category = "Laugh",
        keywords = "rofl lmao funny hilarious dead",
        bgStartArgb = 0xFF4C1D95L,
        bgEndArgb = 0xFF2563EBL,
        accentArgb = 0xFF38BDF8L,
        animationStyle = GifAnimStyle.PULSE
    ),
    GifPreset(
        id = "im_dead",
        title = "I'M DEAD",
        subtitle = "Send help",
        emoji = "💀",
        category = "Laugh",
        keywords = "skull dead rip hilarious funny bruh",
        bgStartArgb = 0xFF18181BL,
        bgEndArgb = 0xFF3F3F46L,
        accentArgb = 0xFFA78BFAL,
        animationStyle = GifAnimStyle.WAVE
    ),
    GifPreset(
        id = "plot_twist",
        title = "PLOT TWIST",
        subtitle = "Wait what?!",
        emoji = "🤯",
        category = "Laugh",
        keywords = "mindblown shocked twist surprise wow",
        bgStartArgb = 0xFF831843L,
        bgEndArgb = 0xFF1E3A8AL,
        accentArgb = 0xFF67E8F9L,
        animationStyle = GifAnimStyle.SPARKLE
    ),
    // Love (4)
    GifPreset(
        id = "love_you",
        title = "LOVE YOU",
        subtitle = "All the hearts",
        emoji = "❤️",
        category = "Love",
        keywords = "love heart ily romantic sweet adore",
        bgStartArgb = 0xFF881337L,
        bgEndArgb = 0xFFE11D48L,
        accentArgb = 0xFFFBCFE8L,
        animationStyle = GifAnimStyle.HEARTS
    ),
    GifPreset(
        id = "miss_you",
        title = "MISS YOU",
        subtitle = "See you soon",
        emoji = "🥰",
        category = "Love",
        keywords = "miss hug affection cute warm",
        bgStartArgb = 0xFF581C87L,
        bgEndArgb = 0xFFEC4899L,
        accentArgb = 0xFFFDE68AL,
        animationStyle = GifAnimStyle.HEARTS
    ),
    GifPreset(
        id = "sending_hugs",
        title = "BIG HUG",
        subtitle = "Right there",
        emoji = "🫂",
        category = "Love",
        keywords = "hug comfort support care friend",
        bgStartArgb = 0xFF134E4AL,
        bgEndArgb = 0xFF0284C7L,
        accentArgb = 0xFF99F6E4L,
        animationStyle = GifAnimStyle.PULSE
    ),
    GifPreset(
        id = "thank_you",
        title = "THANK YOU",
        subtitle = "So grateful",
        emoji = "🙏",
        category = "Love",
        keywords = "thanks grateful appreciate merci please",
        bgStartArgb = 0xFF312E81L,
        bgEndArgb = 0xFF0D9488L,
        accentArgb = 0xFFFDE047L,
        animationStyle = GifAnimStyle.SPARKLE
    ),
    // Agree (4)
    GifPreset(
        id = "say_less",
        title = "SAY LESS",
        subtitle = "I'm in",
        emoji = "💯",
        category = "Agree",
        keywords = "yes agree 100 deal bet sure facts",
        bgStartArgb = 0xFF065F46L,
        bgEndArgb = 0xFF047857L,
        accentArgb = 0xFF6EE7B7L,
        animationStyle = GifAnimStyle.PULSE
    ),
    GifPreset(
        id = "approved",
        title = "APPROVED!",
        subtitle = "Green light",
        emoji = "✅",
        category = "Agree",
        keywords = "ok yes approve check good done",
        bgStartArgb = 0xFF0C4A6EL,
        bgEndArgb = 0xFF059669L,
        accentArgb = 0xFFBAE6FDL,
        animationStyle = GifAnimStyle.SPARKLE
    ),
    GifPreset(
        id = "big_facts",
        title = "BIG FACTS",
        subtitle = "Zero lies",
        emoji = "👍",
        category = "Agree",
        keywords = "facts true agree thumbs up real",
        bgStartArgb = 0xFF1E3A8AL,
        bgEndArgb = 0xFF0369A1L,
        accentArgb = 0xFF38BDF8L,
        animationStyle = GifAnimStyle.WAVE
    ),
    GifPreset(
        id = "on_my_way",
        title = "ON MY WAY",
        subtitle = "Heading out",
        emoji = "🚀",
        category = "Agree",
        keywords = "omw coming soon rocket fast leave",
        bgStartArgb = 0xFF0F172AL,
        bgEndArgb = 0xFF4338CAL,
        accentArgb = 0xFF38BDF8L,
        animationStyle = GifAnimStyle.FIRE
    ),
    // Hype (4)
    GifPreset(
        id = "pure_fire",
        title = "SO FIRE",
        subtitle = "Unmatched",
        emoji = "🔥",
        category = "Hype",
        keywords = "fire lit hot awesome hype insane",
        bgStartArgb = 0xFF7C2D12L,
        bgEndArgb = 0xFFDC2626L,
        accentArgb = 0xFFFDE047L,
        animationStyle = GifAnimStyle.FIRE
    ),
    GifPreset(
        id = "lets_go",
        title = "LET'S GO!",
        subtitle = "Full energy",
        emoji = "⚡",
        category = "Hype",
        keywords = "hype energy pumped go excited lfg",
        bgStartArgb = 0xFF1E1B4BL,
        bgEndArgb = 0xFF7C3AEDL,
        accentArgb = 0xFF22D3EEL,
        animationStyle = GifAnimStyle.PULSE
    ),
    GifPreset(
        id = "mind_blown",
        title = "EPIC WIN",
        subtitle = "Next level",
        emoji = "🤩",
        category = "Hype",
        keywords = "epic win star amazed wow hype",
        bgStartArgb = 0xFF4A044EL,
        bgEndArgb = 0xFFC026D3L,
        accentArgb = 0xFFF0ABFCL,
        animationStyle = GifAnimStyle.SPARKLE
    ),
    GifPreset(
        id = "clap_it_up",
        title = "BRAVO!",
        subtitle = "Standing ovation",
        emoji = "👏",
        category = "Hype",
        keywords = "clap bravo applause respect awesome",
        bgStartArgb = 0xFF0C4A6EL,
        bgEndArgb = 0xFF4F46E5L,
        accentArgb = 0xFFFDE047L,
        animationStyle = GifAnimStyle.CONFETTI
    ),
    // Vibes (4)
    GifPreset(
        id = "good_vibes",
        title = "GOOD VIBES",
        subtitle = "All day long",
        emoji = "✨",
        category = "Vibes",
        keywords = "vibe chill relax positive sparkle glow",
        bgStartArgb = 0xFF164E63L,
        bgEndArgb = 0xFF6D28D9L,
        accentArgb = 0xFF67E8F9L,
        animationStyle = GifAnimStyle.WAVE
    ),
    GifPreset(
        id = "coffee_time",
        title = "COFFEE FIRST",
        subtitle = "Morning fuel",
        emoji = "☕",
        category = "Vibes",
        keywords = "coffee morning cafe brew chill",
        bgStartArgb = 0xFF451A03L,
        bgEndArgb = 0xFF92400EL,
        accentArgb = 0xFFFDE68AL,
        animationStyle = GifAnimStyle.WAVE
    ),
    GifPreset(
        id = "mood_check",
        title = "SHADES ON",
        subtitle = "Too cool",
        emoji = "😎",
        category = "Vibes",
        keywords = "cool chill shades mood flex",
        bgStartArgb = 0xFF0F172AL,
        bgEndArgb = 0xFF0E7490L,
        accentArgb = 0xFF34D399L,
        animationStyle = GifAnimStyle.PULSE
    ),
    GifPreset(
        id = "good_night",
        title = "GOOD NIGHT",
        subtitle = "Sweet dreams",
        emoji = "🌙",
        category = "Vibes",
        keywords = "night sleep moon dream rest bye",
        bgStartArgb = 0xFF020617L,
        bgEndArgb = 0xFF312E81L,
        accentArgb = 0xFFFDE047L,
        animationStyle = GifAnimStyle.SPARKLE
    )
)

fun searchGifPresets(query: String, category: String = "All"): List<GifPreset> {
    val pool = if (category.isBlank() || category.equals("All", ignoreCase = true)) {
        VELA_GIF_PRESETS
    } else {
        VELA_GIF_PRESETS.filter { it.category.equals(category, ignoreCase = true) }
    }
    val trimmed = query.trim().lowercase()
    if (trimmed.isEmpty()) return pool
    val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
    return pool.filter { preset ->
        val haystack = "${preset.title} ${preset.subtitle} ${preset.category} ${preset.keywords} ${preset.emoji}"
            .lowercase()
        tokens.all { haystack.contains(it) }
    }
}

object VelaGifStudio {

    private const val GIF_WIDTH = 240
    private const val GIF_HEIGHT = 160
    private const val FRAME_COUNT = 8
    private const val MAX_IMPORT_BYTES = 25L * 1024L * 1024L

    fun gifCacheDir(context: Context): File =
        File(context.cacheDir, "vela_gifs").apply { mkdirs() }

    /**
     * Renders an animated 8-frame 240x160 GIF89a for [preset] into the app cache directory.
     */
    fun renderPresetGifToCache(context: Context, preset: GifPreset): File {
        val dir = gifCacheDir(context)
        val outFile = File(dir, "preset_${preset.id}.gif")
        if (outFile.exists() && outFile.length() > 64L) return outFile

        val frames = renderFrames(
            title = preset.title,
            subtitle = preset.subtitle,
            emoji = preset.emoji,
            bgStart = preset.bgStartArgb.toInt(),
            bgEnd = preset.bgEndArgb.toInt(),
            accent = preset.accentArgb.toInt(),
            style = preset.animationStyle
        )
        val bytes = Gif89aEncoder.encode(GIF_WIDTH, GIF_HEIGHT, frames, delayCs = 11)
        FileOutputStream(outFile).use { it.write(bytes) }
        return outFile
    }

    /**
     * Renders a custom animated text GIF89a into the app cache directory.
     */
    fun renderCustomTextGifToCache(
        context: Context,
        text: String,
        emoji: String = "✨"
    ): File {
        val cleanText = text.trim().ifBlank { "VELA!" }.take(40)
        val cleanEmoji = emoji.trim().ifBlank { "✨" }
        val key = "${cleanText}_${cleanEmoji}".hashCode().toUInt().toString(16)
        val outFile = File(gifCacheDir(context), "custom_$key.gif")

        val frames = renderFrames(
            title = cleanText.uppercase(Locale.getDefault()),
            subtitle = "Vela GIF Studio",
            emoji = cleanEmoji,
            bgStart = 0xFF0F172A.toInt(),
            bgEnd = 0xFF0284C7.toInt(),
            accent = 0xFFFDE047.toInt(),
            style = GifAnimStyle.SPARKLE
        )
        val bytes = Gif89aEncoder.encode(GIF_WIDTH, GIF_HEIGHT, frames, delayCs = 12)
        FileOutputStream(outFile).use { it.write(bytes) }
        return outFile
    }

    /**
     * Copies an incoming content URI (image/GIF/sticker) into the Vela GIF cache directory and
     * returns a corresponding [Attachment], or `null` if the URI cannot be read or exceeds 25 MB.
     */
    fun copyIncomingMediaUriToGifCache(
        context: Context,
        sourceUri: Uri,
        preferredMime: String? = null
    ): Attachment? {
        return runCatching {
            val resolver = context.contentResolver
            val detectedMime = preferredMime?.takeIf { it.isNotBlank() }
                ?: resolver.getType(sourceUri)
                ?: "image/gif"
            val ext = MimeTypeMap.getSingleton()
                .getExtensionFromMimeType(detectedMime)
                ?.takeIf { it.isNotBlank() }
                ?: when {
                    detectedMime.contains("png", ignoreCase = true) -> "png"
                    detectedMime.contains("webp", ignoreCase = true) -> "webp"
                    detectedMime.contains("jpeg", ignoreCase = true) ||
                        detectedMime.contains("jpg", ignoreCase = true) -> "jpg"
                    else -> "gif"
                }

            val displayName = queryDisplayName(context, sourceUri)
                ?.replace(Regex("[^A-Za-z0-9._-]"), "_")
                ?.take(64)
                ?: "media_${System.currentTimeMillis()}.$ext"
            val finalName = if (displayName.contains('.')) displayName else "$displayName.$ext"
            val destFile = File(gifCacheDir(context), "imp_${System.currentTimeMillis()}_$finalName")

            var totalBytes = 0L
            resolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        totalBytes += read
                        if (totalBytes > MAX_IMPORT_BYTES) {
                            destFile.delete()
                            return null
                        }
                        output.write(buffer, 0, read)
                    }
                }
            } ?: return null

            if (totalBytes <= 0L) {
                destFile.delete()
                return null
            }

            Attachment(
                messageId = "",
                mimeType = detectedMime,
                fileName = finalName,
                localUri = Uri.fromFile(destFile).toString(),
                byteSize = totalBytes
            )
        }.getOrNull()
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        if (uri.scheme != "content") return uri.lastPathSegment
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private fun renderFrames(
        title: String,
        subtitle: String,
        emoji: String,
        bgStart: Int,
        bgEnd: Int,
        accent: Int,
        style: GifAnimStyle
    ): List<IntArray> {
        val frames = ArrayList<IntArray>(FRAME_COUNT)
        val w = GIF_WIDTH
        val h = GIF_HEIGHT
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val motifPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 36f
        }
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = if (title.length > 16) 19f else 24f
            setShadowLayer(4f, 0f, 2f, 0x80000000.toInt())
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xDDFFFFFF.toInt()
            textAlign = Paint.Align.CENTER
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x55000000
        }
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textAlign = Paint.Align.CENTER
            textSize = 9f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        try {
            for (f in 0 until FRAME_COUNT) {
                val t = f.toFloat() / FRAME_COUNT.toFloat()
                val angle = t * 2f * PI.toFloat()

                // Shifting diagonal gradient
                val shift = sin(angle) * 28f
                bgPaint.shader = LinearGradient(
                    shift, 0f, w.toFloat() - shift, h.toFloat(),
                    bgStart, bgEnd, Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

                // Style-specific background motion
                drawAnimationMotifs(canvas, w.toFloat(), h.toFloat(), t, angle, accent, style, motifPaint)

                // Center pulsing emoji
                val bounceY = sin(angle) * 4.5f
                val emojiScale = 1f + 0.08f * sin(angle * 2f)
                canvas.save()
                canvas.translate(w / 2f, 44f + bounceY)
                canvas.scale(emojiScale, emojiScale)
                canvas.drawText(emoji, 0f, 12f, emojiPaint)
                canvas.restore()

                // Title text (wrapped cleanly via StaticLayout)
                val maxTextWidth = w - 28
                val layout = StaticLayout.Builder
                    .obtain(title, 0, title.length, titlePaint, maxTextWidth)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setMaxLines(2)
                    .setIncludePad(false)
                    .build()
                canvas.save()
                canvas.translate(14f, 76f + (44f - layout.height).coerceAtLeast(0f) / 2f)
                layout.draw(canvas)
                canvas.restore()

                // Subtitle
                canvas.drawText(subtitle, w / 2f, h - 18f, subPaint)

                // Crisp corner "GIF" pill
                val pillRect = RectF(w - 36f, 8f, w - 8f, 22f)
                canvas.drawRoundRect(pillRect, 7f, 7f, badgePaint)
                canvas.drawText("GIF", pillRect.centerX(), pillRect.centerY() + 3f, badgeTextPaint)

                val pixels = IntArray(w * h)
                bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                frames.add(pixels)
            }
        } finally {
            bitmap.recycle()
        }
        return frames
    }

    private fun drawAnimationMotifs(
        canvas: Canvas,
        w: Float,
        h: Float,
        t: Float,
        angle: Float,
        accent: Int,
        style: GifAnimStyle,
        paint: Paint
    ) {
        val accentSoft = (accent and 0x00FFFFFF) or 0xAA000000.toInt()
        when (style) {
            GifAnimStyle.SPARKLE -> {
                paint.style = Paint.Style.FILL
                for (i in 0 until 10) {
                    val phase = (t + i * 0.1f) % 1f
                    val sx = ((i * 53 + 22) % (w.toInt() - 24)).toFloat() + 12f
                    val sy = ((i * 37 + 16) % (h.toInt() - 24)).toFloat() + 12f
                    val r = 2f + 6f * sin(phase * PI.toFloat())
                    paint.color = if (i % 2 == 0) accentSoft else 0xAAFFFFFF.toInt()
                    drawDiamond(canvas, sx, sy, r, paint)
                }
            }
            GifAnimStyle.CONFETTI -> {
                val colors = intArrayOf(accent, 0xFFF472B6.toInt(), 0xFF38BDF8.toInt(), 0xFFFFFFFF.toInt())
                paint.style = Paint.Style.FILL
                for (i in 0 until 18) {
                    val cx = ((i * 41 + 13) % w.toInt()).toFloat() + sin(angle + i) * 6f
                    val cy = ((i * 29 + t * h) % h)
                    paint.color = colors[i % colors.size]
                    canvas.save()
                    canvas.translate(cx, cy)
                    canvas.rotate((t * 360f) + i * 27f)
                    canvas.drawRect(-4f, -2f, 4f, 2f, paint)
                    canvas.restore()
                }
            }
            GifAnimStyle.HEARTS -> {
                paint.style = Paint.Style.FILL
                for (i in 0 until 8) {
                    val hx = ((i * 31 + 18) % (w.toInt() - 20)).toFloat() + 10f + sin(angle + i) * 5f
                    val hy = h - ((i * 23 + t * h) % h)
                    paint.color = if (i % 2 == 0) accentSoft else 0x99FB7185.toInt()
                    drawMiniHeart(canvas, hx, hy, 5f + (i % 3) * 2f, paint)
                }
            }
            GifAnimStyle.PULSE -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3f
                for (ring in 0 until 3) {
                    val p = (t + ring / 3f) % 1f
                    val radius = 18f + p * (w * 0.52f)
                    val alpha = ((1f - p) * 140f).roundToInt().coerceIn(0, 255)
                    paint.color = (accent and 0x00FFFFFF) or (alpha shl 24)
                    canvas.drawCircle(w / 2f, h / 2f, radius, paint)
                }
            }
            GifAnimStyle.WAVE -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.5f
                paint.color = accentSoft
                val path = Path()
                for (band in 0 until 2) {
                    path.reset()
                    val baseY = if (band == 0) h * 0.25f else h * 0.80f
                    var x = 0f
                    while (x <= w) {
                        val y = baseY + sin((x / 26f) + angle + band * 1.6f) * 8f
                        if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
                        x += 8f
                    }
                    canvas.drawPath(path, paint)
                }
            }
            GifAnimStyle.FIRE -> {
                paint.style = Paint.Style.FILL
                val colors = intArrayOf(accent, 0xFFFB923C.toInt(), 0xFFEF4444.toInt())
                for (i in 0 until 14) {
                    val fx = ((i * 19 + 10) % (w.toInt() - 16)).toFloat() + 8f + cos(angle + i) * 4f
                    val progress = (t + (i * 0.13f)) % 1f
                    val fy = h - progress * (h * 0.85f)
                    val r = (1f - progress) * 7f + 2f
                    paint.color = colors[i % colors.size]
                    canvas.drawCircle(fx, fy, r, paint)
                }
            }
        }
    }

    private fun drawDiamond(canvas: Canvas, cx: Float, cy: Float, r: Float, paint: Paint) {
        val path = Path().apply {
            moveTo(cx, cy - r)
            lineTo(cx + r * 0.7f, cy)
            lineTo(cx, cy + r)
            lineTo(cx - r * 0.7f, cy)
            close()
        }
        canvas.drawPath(path, paint)
    }

    private fun drawMiniHeart(canvas: Canvas, cx: Float, cy: Float, s: Float, paint: Paint) {
        val path = Path().apply {
            moveTo(cx, cy + s * 0.7f)
            cubicTo(cx - s, cy + s * 0.1f, cx - s, cy - s * 0.6f, cx, cy - s * 0.15f)
            cubicTo(cx + s, cy - s * 0.6f, cx + s, cy + s * 0.1f, cx, cy + s * 0.7f)
            close()
        }
        canvas.drawPath(path, paint)
    }
}
