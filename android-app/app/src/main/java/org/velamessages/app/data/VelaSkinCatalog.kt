package org.velamessages.app.data

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class SkinPackCategory(val label: String) {
    ALL("All"),
    MINIMAL("Built-in"),
    NASA("NASA & Space"),
    FINE_ART("Fine Art")
}

enum class ProceduralBackdropKind {
    NONE,
    AURORA_GLASS,
    STARFIELD,
    WARM_LINEN
}

data class ChatSkinPack(
    val id: String,
    val name: String,
    val subtitle: String,
    val licenseLabel: String,
    val category: SkinPackCategory,
    val imageUrl: String? = null,
    val proceduralKind: ProceduralBackdropKind = ProceduralBackdropKind.NONE,
    val previewGradientColors: List<Long>,
    val outgoingBubbleDarkArgb: Long,
    val outgoingBubbleLightArgb: Long,
    val incomingBubbleDarkArgb: Long,
    val incomingBubbleLightArgb: Long,
    val scrimDarkArgb: Long = 0xFF060B16L,
    val scrimLightArgb: Long = 0xFFF8FAFC,
    val defaultScrimAlpha: Float = 0.48f
) {
    val isBuiltIn: Boolean get() = imageUrl == null && id != VelaSkinCatalog.CUSTOM_PHOTO_SKIN_ID
    val isDownloadable: Boolean get() = !imageUrl.isNullOrBlank()
}

/**
 * Curated zero-bloat theme & wallpaper skin catalog.
 *
 * - 0 KB of bundled raster images in `res/drawable`.
 * - Built-in skins render purely with gradients & lightweight Canvas vectors.
 * - Public-domain NASA/ESA/JWST & Fine Art paintings lazy-download over HTTPS on demand
 *   and are downscaled/cached locally as compact WebP files (~60-120 KB).
 * - Every bubble color pair is tuned to pass WCAG AA/AAA text contrast.
 */
object VelaSkinCatalog {
    const val DEFAULT_SKIN_ID = "default"
    const val CUSTOM_PHOTO_SKIN_ID = "custom_photo"

    val defaultSkin = ChatSkinPack(
        id = DEFAULT_SKIN_ID,
        name = "Default Clean",
        subtitle = "Pure system theme with zero backdrop overhead",
        licenseLabel = "Built-in · 0 KB",
        category = SkinPackCategory.MINIMAL,
        proceduralKind = ProceduralBackdropKind.NONE,
        previewGradientColors = listOf(0xFF0B1120L, 0xFF151E31L, 0xFF0C4A6EL),
        outgoingBubbleDarkArgb = 0xFF0369A1L,
        outgoingBubbleLightArgb = 0xFF026AA2L,
        incomingBubbleDarkArgb = 0xFF1E293BL,
        incomingBubbleLightArgb = 0xFFEEF2F6L,
        scrimDarkArgb = 0xFF0B1120L,
        scrimLightArgb = 0xFFF8FAFC,
        defaultScrimAlpha = 0.45f
    )

    val customPhotoSkin = ChatSkinPack(
        id = CUSTOM_PHOTO_SKIN_ID,
        name = "Your Custom Photo",
        subtitle = "Personal wallpaper stored locally on this device",
        licenseLabel = "Local Device",
        category = SkinPackCategory.MINIMAL,
        proceduralKind = ProceduralBackdropKind.NONE,
        previewGradientColors = listOf(0xFF1E293BL, 0xFF334155L, 0xFF0F766EL),
        outgoingBubbleDarkArgb = 0xFF0F5C6EL,
        outgoingBubbleLightArgb = 0xFF0E6073L,
        incomingBubbleDarkArgb = 0xFF1B2432L,
        incomingBubbleLightArgb = 0xFFF1F5F9L,
        scrimDarkArgb = 0xFF070C16L,
        scrimLightArgb = 0xFFF8FAFC,
        defaultScrimAlpha = 0.50f
    )

    val builtInSkins: List<ChatSkinPack> = listOf(
        defaultSkin,
        ChatSkinPack(
            id = "builtin_aurora",
            name = "Aurora Glass",
            subtitle = "Soft northern-lights gradient with frosted bubbles",
            licenseLabel = "Built-in · 0 KB",
            category = SkinPackCategory.MINIMAL,
            proceduralKind = ProceduralBackdropKind.AURORA_GLASS,
            previewGradientColors = listOf(0xFF061A2EL, 0xFF0D4454L, 0xFF28205EL),
            outgoingBubbleDarkArgb = 0xFF0D6E6EL,
            outgoingBubbleLightArgb = 0xFF0B696BL,
            incomingBubbleDarkArgb = 0xFF122638L,
            incomingBubbleLightArgb = 0xFFEDF7F6L,
            scrimDarkArgb = 0xFF040F1BL,
            scrimLightArgb = 0xFFF0F9FFL,
            defaultScrimAlpha = 0.42f
        ),
        ChatSkinPack(
            id = "builtin_starfield",
            name = "Starfield Observatory",
            subtitle = "Deep midnight sky with subtle twinkling pinpoints",
            licenseLabel = "Built-in · 0 KB",
            category = SkinPackCategory.MINIMAL,
            proceduralKind = ProceduralBackdropKind.STARFIELD,
            previewGradientColors = listOf(0xFF050814L, 0xFF0E1730L, 0xFF1E2046L),
            outgoingBubbleDarkArgb = 0xFF3949ABL,
            outgoingBubbleLightArgb = 0xFF303F9FL,
            incomingBubbleDarkArgb = 0xFF171E36L,
            incomingBubbleLightArgb = 0xFFEEF2FFL,
            scrimDarkArgb = 0xFF040712L,
            scrimLightArgb = 0xFFF4F6FCL,
            defaultScrimAlpha = 0.40f
        ),
        ChatSkinPack(
            id = "builtin_warm_linen",
            name = "Botanical Linen",
            subtitle = "Warm woven texture paired with sage & slate ink",
            licenseLabel = "Built-in · 0 KB",
            category = SkinPackCategory.MINIMAL,
            proceduralKind = ProceduralBackdropKind.WARM_LINEN,
            previewGradientColors = listOf(0xFF2B2822L, 0xFF3E3B31L, 0xFF2C4034L),
            outgoingBubbleDarkArgb = 0xFF2E5D46L,
            outgoingBubbleLightArgb = 0xFF26573FL,
            incomingBubbleDarkArgb = 0xFF232622L,
            incomingBubbleLightArgb = 0xFFF6F3ECL,
            scrimDarkArgb = 0xFF161511L,
            scrimLightArgb = 0xFFFAF7F2L,
            defaultScrimAlpha = 0.42f
        )
    )

    val nasaSkins: List<ChatSkinPack> = listOf(
        ChatSkinPack(
            id = "nasa_pillars",
            name = "Pillars of Creation",
            subtitle = "Eagle Nebula (M16) · Hubble Heritage",
            licenseLabel = "NASA · Public Domain",
            category = SkinPackCategory.NASA,
            imageUrl = "https://images-assets.nasa.gov/image/GSFC_20171208_Archive_e000842/GSFC_20171208_Archive_e000842~medium.jpg",
            previewGradientColors = listOf(0xFF0B1C28L, 0xFF3A4B56L, 0xFF7B542CL),
            outgoingBubbleDarkArgb = 0xFF0E5E76L,
            outgoingBubbleLightArgb = 0xFF0A566EL,
            incomingBubbleDarkArgb = 0xFF15222CL,
            incomingBubbleLightArgb = 0xFFF2F6F8L,
            scrimDarkArgb = 0xFF060E15L,
            scrimLightArgb = 0xFFF5F8FAL,
            defaultScrimAlpha = 0.50f
        ),
        ChatSkinPack(
            id = "nasa_carina",
            name = "Carina Cosmic Cliffs",
            subtitle = "NGC 3324 Star Nursery · JWST NIRCam",
            licenseLabel = "ESA/NASA · CC BY 4.0",
            category = SkinPackCategory.NASA,
            imageUrl = "https://cdn.esawebb.org/archives/images/screen/weic2205a.jpg",
            previewGradientColors = listOf(0xFF15263EL, 0xFF45576AL, 0xFF91532CL),
            outgoingBubbleDarkArgb = 0xFF8B4518L,
            outgoingBubbleLightArgb = 0xFF7F3E14L,
            incomingBubbleDarkArgb = 0xFF16202CL,
            incomingBubbleLightArgb = 0xFFF9F5F0L,
            scrimDarkArgb = 0xFF070C14L,
            scrimLightArgb = 0xFFFBF8F4L,
            defaultScrimAlpha = 0.50f
        ),
        ChatSkinPack(
            id = "nasa_earthrise",
            name = "Apollo 8 Earthrise",
            subtitle = "Lunar horizon view · December 1968",
            licenseLabel = "NASA · Public Domain",
            category = SkinPackCategory.NASA,
            imageUrl = "https://images-assets.nasa.gov/image/as08-14-2383/as08-14-2383~medium.jpg",
            previewGradientColors = listOf(0xFF030508L, 0xFF1A3A64L, 0xFF4D5158L),
            outgoingBubbleDarkArgb = 0xFF1D4E89L,
            outgoingBubbleLightArgb = 0xFF18467CL,
            incomingBubbleDarkArgb = 0xFF161A22L,
            incomingBubbleLightArgb = 0xFFF1F5F9L,
            scrimDarkArgb = 0xFF04070CL,
            scrimLightArgb = 0xFFF4F7FAL,
            defaultScrimAlpha = 0.44f
        ),
        ChatSkinPack(
            id = "nasa_blue_marble",
            name = "Blue Marble",
            subtitle = "Full-disk Earth & atmosphere from space",
            licenseLabel = "NASA · Public Domain",
            category = SkinPackCategory.NASA,
            imageUrl = "https://images-assets.nasa.gov/image/PIA18033/PIA18033~medium.jpg",
            previewGradientColors = listOf(0xFF050B16L, 0xFF0F4C81L, 0xFF1E7E8CL),
            outgoingBubbleDarkArgb = 0xFF0D5982L,
            outgoingBubbleLightArgb = 0xFF0A4F75L,
            incomingBubbleDarkArgb = 0xFF121F2EL,
            incomingBubbleLightArgb = 0xFFEFF6FCL,
            scrimDarkArgb = 0xFF040A14L,
            scrimLightArgb = 0xFFF2F8FDL,
            defaultScrimAlpha = 0.46f
        )
    )

    val fineArtSkins: List<ChatSkinPack> = listOf(
        ChatSkinPack(
            id = "art_starry_night",
            name = "The Starry Night",
            subtitle = "Vincent van Gogh · 1889",
            licenseLabel = "Public Domain",
            category = SkinPackCategory.FINE_ART,
            imageUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/e/ea/Van_Gogh_-_Starry_Night_-_Google_Art_Project.jpg/960px-Van_Gogh_-_Starry_Night_-_Google_Art_Project.jpg",
            previewGradientColors = listOf(0xFF0F2046L, 0xFF284D7EL, 0xFFA68A2EL),
            outgoingBubbleDarkArgb = 0xFF1E4478L,
            outgoingBubbleLightArgb = 0xFF193C6CL,
            incomingBubbleDarkArgb = 0xFF141E32L,
            incomingBubbleLightArgb = 0xFFF3F6FBL,
            scrimDarkArgb = 0xFF070E1FL,
            scrimLightArgb = 0xFFF4F6FBL,
            defaultScrimAlpha = 0.50f
        ),
        ChatSkinPack(
            id = "art_great_wave",
            name = "The Great Wave",
            subtitle = "Katsushika Hokusai · c. 1831",
            licenseLabel = "Public Domain",
            category = SkinPackCategory.FINE_ART,
            imageUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/a/a5/Tsunami_by_hokusai_19th_century.jpg/960px-Tsunami_by_hokusai_19th_century.jpg",
            previewGradientColors = listOf(0xFF162F52L, 0xFF3A6082L, 0xFFD9CBB0L),
            outgoingBubbleDarkArgb = 0xFF1F4B73L,
            outgoingBubbleLightArgb = 0xFF1A4266L,
            incomingBubbleDarkArgb = 0xFF182230L,
            incomingBubbleLightArgb = 0xFFF7F4EEL,
            scrimDarkArgb = 0xFF091220L,
            scrimLightArgb = 0xFFF8F5EFL,
            defaultScrimAlpha = 0.52f
        ),
        ChatSkinPack(
            id = "art_water_lilies",
            name = "Water Lilies",
            subtitle = "Claude Monet · 1906",
            licenseLabel = "Public Domain",
            category = SkinPackCategory.FINE_ART,
            imageUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/a/aa/Claude_Monet_-_Water_Lilies_-_1906%2C_Ryerson.jpg/960px-Claude_Monet_-_Water_Lilies_-_1906%2C_Ryerson.jpg",
            previewGradientColors = listOf(0xFF1A3A36L, 0xFF3B665CL, 0xFF6B7F8CL),
            outgoingBubbleDarkArgb = 0xFF235B52L,
            outgoingBubbleLightArgb = 0xFF1E524AL,
            incomingBubbleDarkArgb = 0xFF172624L,
            incomingBubbleLightArgb = 0xFFF1F7F6L,
            scrimDarkArgb = 0xFF091514L,
            scrimLightArgb = 0xFFF3F8F7L,
            defaultScrimAlpha = 0.52f
        ),
        ChatSkinPack(
            id = "art_wanderer",
            name = "Wanderer Above the Fog",
            subtitle = "Caspar David Friedrich · c. 1818",
            licenseLabel = "Public Domain",
            category = SkinPackCategory.FINE_ART,
            imageUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/b/b9/Caspar_David_Friedrich_-_Wanderer_above_the_sea_of_fog.jpg/960px-Caspar_David_Friedrich_-_Wanderer_above_the_sea_of_fog.jpg",
            previewGradientColors = listOf(0xFF1E2830L, 0xFF4C5B66L, 0xFF9BAAB4L),
            outgoingBubbleDarkArgb = 0xFF2D4859L,
            outgoingBubbleLightArgb = 0xFF273F4EL,
            incomingBubbleDarkArgb = 0xFF1B2228L,
            incomingBubbleLightArgb = 0xFFF2F5F7L,
            scrimDarkArgb = 0xFF0A0E12L,
            scrimLightArgb = 0xFFF5F7F9L,
            defaultScrimAlpha = 0.50f
        ),
        ChatSkinPack(
            id = "art_almond_blossom",
            name = "Almond Blossom",
            subtitle = "Vincent van Gogh · 1890",
            licenseLabel = "Public Domain",
            category = SkinPackCategory.FINE_ART,
            imageUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/6/68/Vincent_van_Gogh_-_Almond_blossom_-_Google_Art_Project.jpg/960px-Vincent_van_Gogh_-_Almond_blossom_-_Google_Art_Project.jpg",
            previewGradientColors = listOf(0xFF1D4E5FL, 0xFF3E7A89L, 0xFFC5DBD8L),
            outgoingBubbleDarkArgb = 0xFF1C5A6BL,
            outgoingBubbleLightArgb = 0xFF175161L,
            incomingBubbleDarkArgb = 0xFF14262CL,
            incomingBubbleLightArgb = 0xFFF2F8F8L,
            scrimDarkArgb = 0xFF08161BL,
            scrimLightArgb = 0xFFF4F9F9L,
            defaultScrimAlpha = 0.52f
        )
    )

    val allSkins: List<ChatSkinPack> = builtInSkins + nasaSkins + fineArtSkins

    fun resolveSkinById(id: String?): ChatSkinPack {
        if (id.isNullOrBlank() || id == DEFAULT_SKIN_ID) return defaultSkin
        if (id == CUSTOM_PHOTO_SKIN_ID) return customPhotoSkin
        return allSkins.firstOrNull { it.id == id } ?: defaultSkin
    }

    fun skinsForCategory(category: SkinPackCategory): List<ChatSkinPack> = when (category) {
        SkinPackCategory.ALL -> allSkins
        else -> allSkins.filter { it.category == category }
    }

    fun relativeLuminance(argb: Long): Double {
        fun channel(shift: Int): Double {
            val srgb = ((argb shr shift) and 0xFF).toDouble() / 255.0
            return if (srgb <= 0.03928) srgb / 12.92 else ((srgb + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    fun contrastRatio(fgArgb: Long, bgArgb: Long): Double {
        val l1 = relativeLuminance(fgArgb)
        val l2 = relativeLuminance(bgArgb)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }
}
