package org.velamessages.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.velamessages.app.data.AppSettings
import org.velamessages.app.data.FontChoice
import org.velamessages.app.data.ThemeMode

private val VelaSky = Color(0xFF38BDF8)
private val VelaIndigo = Color(0xFF818CF8)
private val VelaEmerald = Color(0xFF34D399)
private val VelaAmber = Color(0xFFF59E0B)

private val VelaLightScheme = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = Color(0xFF0284C7),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0C4A6E),
    tertiary = Color(0xFF059669),
    background = Color(0xFFF8FAFC),
    surface = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = Color(0xFFF1F5F9),
    surfaceContainerHigh = Color(0xFFE2E8F0),
    surfaceContainerHighest = Color(0xFFD8E4F0),
    surfaceVariant = Color(0xFFEFF3F8),
    onBackground = Color(0xFF0F172A),
    onSurface = Color(0xFF0F172A),
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFCBD5E1)
)

private val VelaDarkScheme = darkColorScheme(
    primary = VelaSky,
    onPrimary = Color(0xFF06283D),
    primaryContainer = Color(0xFF0C4A6E),
    onPrimaryContainer = Color(0xFFBAE6FD),
    secondary = VelaSky,
    onSecondary = Color(0xFF06283D),
    secondaryContainer = Color(0xFF0C4A6E),
    onSecondaryContainer = Color(0xFFBAE6FD),
    tertiary = VelaEmerald,
    background = Color(0xFF0B1120),
    surface = Color(0xFF111827),
    surfaceContainerLowest = Color(0xFF060B16),
    surfaceContainerLow = Color(0xFF0F172A),
    surfaceContainer = Color(0xFF151E31),
    surfaceContainerHigh = Color(0xFF1E293B),
    surfaceContainerHighest = Color(0xFF283548),
    surfaceVariant = Color(0xFF1E293B),
    onBackground = Color(0xFFF1F5F9),
    onSurface = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF334155)
)

private val VelaAmoledScheme = VelaDarkScheme.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF09090B),
    surfaceContainer = Color(0xFF111114),
    surfaceContainerHigh = Color(0xFF18181B),
    surfaceContainerHighest = Color(0xFF222226),
    surfaceVariant = Color(0xFF141417)
)

val SimColors = listOf(VelaSky, VelaAmber, VelaEmerald, VelaIndigo)

@Composable
fun VelaTheme(
    settings: AppSettings,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (settings.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val context = LocalContext.current
    val baseScheme = when {
        settings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val dyn = if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            if (useDark && settings.amoledBlack) {
                dyn.copy(
                    background = Color.Black,
                    surface = Color.Black,
                    surfaceContainerLowest = Color.Black
                )
            } else dyn
        }
        useDark && settings.amoledBlack -> VelaAmoledScheme
        useDark -> VelaDarkScheme
        else -> VelaLightScheme
    }

    val fontFamily = when (settings.fontChoice) {
        FontChoice.DEFAULT -> FontFamily.Default
        FontChoice.SERIF -> FontFamily.Serif
        FontChoice.MONOSPACE -> FontFamily.Monospace
        FontChoice.ROUNDED -> FontFamily.SansSerif
    }

    val scale = settings.fontScale.coerceIn(0.85f, 1.35f)
    val typography = Typography(
        headlineSmall = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.SemiBold, fontSize = (22 * scale).sp),
        titleLarge = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.SemiBold, fontSize = (20 * scale).sp),
        titleMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Medium, fontSize = (16 * scale).sp),
        bodyLarge = TextStyle(fontFamily = fontFamily, fontSize = (15 * scale).sp, lineHeight = (21 * scale).sp),
        bodyMedium = TextStyle(fontFamily = fontFamily, fontSize = (14 * scale).sp, lineHeight = (19 * scale).sp),
        bodySmall = TextStyle(fontFamily = fontFamily, fontSize = (12 * scale).sp, lineHeight = (16 * scale).sp),
        labelMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Medium, fontSize = (12 * scale).sp),
        labelSmall = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Medium, fontSize = (10 * scale).sp)
    )

    MaterialTheme(
        colorScheme = baseScheme,
        typography = typography,
        content = content
    )
}
