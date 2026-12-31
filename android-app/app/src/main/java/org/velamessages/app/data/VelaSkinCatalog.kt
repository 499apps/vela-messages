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

data class ExternalArtworkGallery(
    val id: String,
    val title: String,
    val subtitle: String,
    val url: String
)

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
        subtitle = "Personal photo or imported web image stored locally",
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

    val onlineGalleries: List<ExternalArtworkGallery> = listOf(
        ExternalArtworkGallery(
            id = "nasa_iotd",
            title = "NASA Image of the Day",
            subtitle = "Daily free public-domain space photography",
            url = "https://www.nasa.gov/image-of-the-day/"
        ),
        ExternalArtworkGallery(
            id = "nasa_library",
            title = "NASA Image Library",
            subtitle = "Search 140,000+ free NASA photos & mission archives",
            url = "https://images.nasa.gov/"
        ),
        ExternalArtworkGallery(
            id = "wikimedia_art",
            title = "Wikimedia Fine Art",
            subtitle = "Curated public-domain classic paintings",
            url = "https://commons.wikimedia.org/wiki/Category:Featured_pictures_of_paintings"
        ),
        ExternalArtworkGallery(
            id = "artic_open",
            title = "Art Institute of Chicago",
            subtitle = "Public-domain museum collection (CC0)",
            url = "https://www.artic.edu/collection?is_public_domain=1"
        ),
        ExternalArtworkGallery(
            id = "met_open",
            title = "The Met Open Access",
            subtitle = "490,000+ free museum artworks (CC0)",
            url = "https://www.metmuseum.org/art/collection/search?showOnly=openAccess"
        )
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
        ),
        ChatSkinPack(
            id = "nasa_helix",
            name = "Helix Nebula",
            subtitle = "NGC 7293 · Spitzer & Hubble",
            licenseLabel = "NASA · Public Domain",
            category = SkinPackCategory.NASA,
            imageUrl = "https://images-assets.nasa.gov/image/PIA07902/PIA07902~medium.jpg",
            previewGradientColors = listOf(0xFF0A1128L, 0xFF1B4F72L, 0xFFA04000L),
            outgoingBubbleDarkArgb = 0xFF1A4F70L,
            outgoingBubbleLightArgb = 0xFF154563L,
            incomingBubbleDarkArgb = 0xFF131D2AL,
            incomingBubbleLightArgb = 0xFFF2F6FAL,
            scrimDarkArgb = 0xFF060B16L,
            scrimLightArgb = 0xFFF5F8FBL,
            defaultScrimAlpha = 0.48f
        ),
        ChatSkinPack(
            id = "nasa_dumbbell",
            name = "Dumbbell Nebula",
            subtitle = "Messier 27 · Spitzer Infrared",
            licenseLabel = "NASA · Public Domain",
            category = SkinPackCategory.NASA,
            imageUrl = "https://images-assets.nasa.gov/image/PIA14417/PIA14417~medium.jpg",
            previewGradientColors = listOf(0xFF071A1CL, 0xFF145A5AL, 0xFF7D2E2EL),
            outgoingBubbleDarkArgb = 0xFF175E5CL,
            outgoingBubbleLightArgb = 0xFF125250L,
            incomingBubbleDarkArgb = 0xFF132222L,
            incomingBubbleLightArgb = 0xFFF1F7F7L,
            scrimDarkArgb = 0xFF061112L,
            scrimLightArgb = 0xFFF4F9F9L,
            defaultScrimAlpha = 0.48f
        ),
        ChatSkinPack(
            id = "nasa_milky_way",
            name = "Milky Way Core",
            subtitle = "Great Observatories Mosaic · NASA",
            licenseLabel = "NASA · Public Domain",
            category = SkinPackCategory.NASA,
            imageUrl = "https://images-assets.nasa.gov/image/PIA12348/PIA12348~medium.jpg",
            previewGradientColors = listOf(0xFF0B0A1AL, 0xFF3E2F5BL, 0xFF8C5319L),
            outgoingBubbleDarkArgb = 0xFF4A3670L,
            outgoingBubbleLightArgb = 0xFF402D63L,
            incomingBubbleDarkArgb = 0xFF191628L,
            incomingBubbleLightArgb = 0xFFF4F2F9L,
            scrimDarkArgb = 0xFF080712L,
            scrimLightArgb = 0xFFF7F5FBL,
            defaultScrimAlpha = 0.46f
        ),
        ChatSkinPack(
            id = "nasa_crab",
            name = "Crab Nebula",
            subtitle = "Messier 1 · Herschel & Hubble",
            licenseLabel = "NASA · Public Domain",
            category = SkinPackCategory.NASA,
            imageUrl = "https://images-assets.nasa.gov/image/PIA17563/PIA17563~medium.jpg",
            previewGradientColors = listOf(0xFF140B1CL, 0xFF6B2D3CL, 0xFF284B78L),
            outgoingBubbleDarkArgb = 0xFF6E2F42L,
            outgoingBubbleLightArgb = 0xFF612738L,
            incomingBubbleDarkArgb = 0xFF1E1622L,
            incomingBubbleLightArgb = 0xFFF8F2F4L,
            scrimDarkArgb = 0xFF0B070EL,
            scrimLightArgb = 0xFFFAF5F6L,
            defaultScrimAlpha = 0.48f
        ),
        ChatSkinPack(
            id = "nasa_webb_pillars",
            name = "Webb Pillars (MIRI)",
            subtitle = "Eagle Nebula Mid-Infrared · JWST",
            licenseLabel = "ESA/NASA · CC BY 4.0",
            category = SkinPackCategory.NASA,
            imageUrl = "https://cdn.esawebb.org/archives/images/screen/weic2216b.jpg",
            previewGradientColors = listOf(0xFF0E1528L, 0xFF394B6CL, 0xFF7B4358L),
            outgoingBubbleDarkArgb = 0xFF394E78L,
            outgoingBubbleLightArgb = 0xFF30446BL,
            incomingBubbleDarkArgb = 0xFF161D2CL,
            incomingBubbleLightArgb = 0xFFF2F5FAL,
            scrimDarkArgb = 0xFF080D18L,
            scrimLightArgb = 0xFFF5F7FBL,
            defaultScrimAlpha = 0.48f
        ),
        ChatSkinPack(
            id = "nasa_webb_tarantula",
            name = "Tarantula Nebula",
            subtitle = "30 Doradus Star Nursery · JWST",
            licenseLabel = "ESA/NASA · CC BY 4.0",
            category = SkinPackCategory.NASA,
            imageUrl = "https://cdn.esawebb.org/archives/images/screen/weic2209a.jpg",
            previewGradientColors = listOf(0xFF0B1424L, 0xFF28486BL, 0xFFA35D33L),
            outgoingBubbleDarkArgb = 0xFF7E4424L,
            outgoingBubbleLightArgb = 0xFF703B1DL,
            incomingBubbleDarkArgb = 0xFF141E2BL,
            incomingBubbleLightArgb = 0xFFF7F4F1L,
            scrimDarkArgb = 0xFF070C15L,
            scrimLightArgb = 0xFFFAF7F4L,
            defaultScrimAlpha = 0.50f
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
        ),
        ChatSkinPack(
            id = "art_impression_sunrise",
            name = "Impression, Sunrise",
            subtitle = "Claude Monet · 1872",
            licenseLabel = "Public Domain",
            category = SkinPackCategory.FINE_ART,
            imageUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/5/59/Monet_-_Impression%2C_Sunrise.jpg/960px-Monet_-_Impression%2C_Sunrise.jpg",
            previewGradientColors = listOf(0xFF283C4EL, 0xFF5D6B78L, 0xFFC47A5AL),
            outgoingBubbleDarkArgb = 0xFF8A4528L,
            outgoingBubbleLightArgb = 0xFF7B3C22L,
            incomingBubbleDarkArgb = 0xFF1B232CL,
            incomingBubbleLightArgb = 0xFFF8F4F1L,
            scrimDarkArgb = 0xFF0C1218L,
            scrimLightArgb = 0xFFFAF7F4L,
            defaultScrimAlpha = 0.52f
        ),
        ChatSkinPack(
            id = "art_pearl_earring",
            name = "Girl with a Pearl Earring",
            subtitle = "Johannes Vermeer · c. 1665",
            licenseLabel = "Public Domain",
            category = SkinPackCategory.FINE_ART,
            imageUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/0/0f/1665_Girl_with_a_Pearl_Earring.jpg/960px-1665_Girl_with_a_Pearl_Earring.jpg",
            previewGradientColors = listOf(0xFF0E1216L, 0xFF2C4D72L, 0xFFA68638L),
            outgoingBubbleDarkArgb = 0xFF264E78L,
            outgoingBubbleLightArgb = 0xFF1F446BL,
            incomingBubbleDarkArgb = 0xFF161A22L,
            incomingBubbleLightArgb = 0xFFF4F5F8L,
            scrimDarkArgb = 0xFF070A0FL,
            scrimLightArgb = 0xFFF6F7FAL,
            defaultScrimAlpha = 0.48f
        ),
        ChatSkinPack(
            id = "art_the_kiss",
            name = "The Kiss",
            subtitle = "Gustav Klimt · 1908",
            licenseLabel = "Public Domain",
            category = SkinPackCategory.FINE_ART,
            imageUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/f/f3/Gustav_Klimt_016.jpg/960px-Gustav_Klimt_016.jpg",
            previewGradientColors = listOf(0xFF2B2212L, 0xFF6B5420L, 0xFFA88E40L),
            outgoingBubbleDarkArgb = 0xFF6D4F18L,
            outgoingBubbleLightArgb = 0xFF5F4413L,
            incomingBubbleDarkArgb = 0xFF221E14L,
            incomingBubbleLightArgb = 0xFFF8F6EEL,
            scrimDarkArgb = 0xFF100D08L,
            scrimLightArgb = 0xFFFAF8F2L,
            defaultScrimAlpha = 0.54f
        ),
        ChatSkinPack(
            id = "art_mona_lisa",
            name = "Mona Lisa",
            subtitle = "Leonardo da Vinci · c. 1503",
            licenseLabel = "Public Domain",
            category = SkinPackCategory.FINE_ART,
            imageUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/e/ec/Mona_Lisa%2C_by_Leonardo_da_Vinci%2C_from_C2RMF_retouched.jpg/960px-Mona_Lisa%2C_by_Leonardo_da_Vinci%2C_from_C2RMF_retouched.jpg",
            previewGradientColors = listOf(0xFF1E2218L, 0xFF474934L, 0xFF7B623CL),
            outgoingBubbleDarkArgb = 0xFF4E502FL,
            outgoingBubbleLightArgb = 0xFF434527L,
            incomingBubbleDarkArgb = 0xFF1D2018L,
            incomingBubbleLightArgb = 0xFFF5F6F0L,
            scrimDarkArgb = 0xFF0D0E0AL,
            scrimLightArgb = 0xFFF7F8F3L,
            defaultScrimAlpha = 0.52f
        ),
        ChatSkinPack(
            id = "art_the_scream",
            name = "The Scream",
            subtitle = "Edvard Munch · 1893",
            licenseLabel = "Public Domain",
            category = SkinPackCategory.FINE_ART,
            imageUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/c/c5/Edvard_Munch%2C_1893%2C_The_Scream%2C_oil%2C_tempera_and_pastel_on_cardboard%2C_91_x_73_cm%2C_National_Gallery_of_Norway.jpg/960px-Edvard_Munch%2C_1893%2C_The_Scream%2C_oil%2C_tempera_and_pastel_on_cardboard%2C_91_x_73_cm%2C_National_Gallery_of_Norway.jpg",
            previewGradientColors = listOf(0xFF1F2B38L, 0xFF6B3E28L, 0xFFB85E24L),
            outgoingBubbleDarkArgb = 0xFF8C3B1AL,
            outgoingBubbleLightArgb = 0xFF7D3214L,
            incomingBubbleDarkArgb = 0xFF1E1C24L,
            incomingBubbleLightArgb = 0xFFF8F3EFL,
            scrimDarkArgb = 0xFF0E0C10L,
            scrimLightArgb = 0xFFFAF6F2L,
            defaultScrimAlpha = 0.52f
        ),
        ChatSkinPack(
            id = "art_bedroom_arles",
            name = "The Bedroom",
            subtitle = "Vincent van Gogh · 1888",
            licenseLabel = "Public Domain",
            category = SkinPackCategory.FINE_ART,
            imageUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/7/76/Vincent_van_Gogh_-_De_slaapkamer_-_Google_Art_Project.jpg/960px-Vincent_van_Gogh_-_De_slaapkamer_-_Google_Art_Project.jpg",
            previewGradientColors = listOf(0xFF284664L, 0xFF5A7596L, 0xFFA68540L),
            outgoingBubbleDarkArgb = 0xFF295378L,
            outgoingBubbleLightArgb = 0xFF22496CL,
            incomingBubbleDarkArgb = 0xFF19222CL,
            incomingBubbleLightArgb = 0xFFF4F6FAL,
            scrimDarkArgb = 0xFF0B1118L,
            scrimLightArgb = 0xFFF6F8FBL,
            defaultScrimAlpha = 0.54f
        ),
        ChatSkinPack(
            id = "art_van_gogh_portrait",
            name = "Self-Portrait",
            subtitle = "Vincent van Gogh · 1889",
            licenseLabel = "Public Domain",
            category = SkinPackCategory.FINE_ART,
            imageUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/4/4c/Vincent_van_Gogh_-_Self-Portrait_-_Google_Art_Project_%28454045%29.jpg/960px-Vincent_van_Gogh_-_Self-Portrait_-_Google_Art_Project_%28454045%29.jpg",
            previewGradientColors = listOf(0xFF1C3F4AL, 0xFF3E6A75L, 0xFF8C6238L),
            outgoingBubbleDarkArgb = 0xFF215B66L,
            outgoingBubbleLightArgb = 0xFF1A505BL,
            incomingBubbleDarkArgb = 0xFF152226L,
            incomingBubbleLightArgb = 0xFFF1F7F8L,
            scrimDarkArgb = 0xFF091316L,
            scrimLightArgb = 0xFFF4F9FAL,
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
