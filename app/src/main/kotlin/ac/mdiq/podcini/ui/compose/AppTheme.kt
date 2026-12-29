package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.PodciniApp.Companion.getAppContext
import ac.mdiq.podcini.storage.database.appPrefsFlow
import ac.mdiq.podcini.storage.database.upsertBlk
import android.app.Activity
import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private const val TAG = "AppTheme"

// Keep Android's scalable type roles; give titles a clearer hierarchy than body copy.
val CustomTypography = Typography().let { base ->
    base.copy(
        headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Bold),
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold),
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold)
    )
}

object CustomTextStyles {
    val titleCustom: TextStyle
        @Composable
        @ReadOnlyComposable
        get() = MaterialTheme.typography.titleMedium
}

val borderColor: Color
    @Composable
    @ReadOnlyComposable
    get() = MaterialTheme.colorScheme.outlineVariant

val textColor: Color
    @Composable
    @ReadOnlyComposable
    get() = MaterialTheme.colorScheme.onSurface

val buttonColor: Color
    @Composable
    @ReadOnlyComposable
    get() = MaterialTheme.colorScheme.primary

val downloadSavedColor: Color
    @Composable
    get() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF9BD5A5) else Color(0xFF216C3A)

val downloadOnSavedColor: Color
    @Composable
    get() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF003916) else Color.White

val Shapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF62367C), onPrimary = Color.White,
    primaryContainer = Color(0xFFEBE0F5), onPrimaryContainer = Color(0xFF2B1739),
    secondary = Color(0xFF515B86), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6DEFF), onSecondaryContainer = Color(0xFF202C55),
    tertiary = Color(0xFF83502D), tertiaryContainer = Color(0xFFF2BC92),
    onTertiary = Color.White, onTertiaryContainer = Color(0xFF311A09),
    background = Color(0xFFFAF9FC), onBackground = Color(0xFF21172B),
    surface = Color(0xFFFAF9FC), onSurface = Color(0xFF21172B),
    surfaceVariant = Color(0xFFEAE5F0), onSurfaceVariant = Color(0xFF62596D),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF4F0F8),
    surfaceContainer = Color(0xFFEEE8F5), surfaceContainerHigh = Color(0xFFE8E0F0),
    surfaceContainerHighest = Color(0xFFE2D8EB),
    outline = Color(0xFF7D7288), outlineVariant = Color(0xFFD5CBDF)
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFFDDB6F4), onPrimary = Color(0xFF3C1C52),
    primaryContainer = Color(0xFF53316C), onPrimaryContainer = Color(0xFFF2DFFF),
    secondary = Color(0xFFBAC5F2), onSecondary = Color(0xFF242E54),
    secondaryContainer = Color(0xFF3B466D), onSecondaryContainer = Color(0xFFDDE3FF),
    tertiary = Color(0xFFF2BC92), tertiaryContainer = Color(0xFF653B1D),
    onTertiary = Color(0xFF48260F), onTertiaryContainer = Color(0xFFFFDCC1),
    background = Color(0xFF19141F), onBackground = Color(0xFFF0E7F5),
    surface = Color(0xFF19141F), onSurface = Color(0xFFF0E7F5),
    surfaceVariant = Color(0xFF4B4055), onSurfaceVariant = Color(0xFFD2C4DB),
    surfaceContainerLowest = Color(0xFF130F19), surfaceContainerLow = Color(0xFF221B2C),
    surfaceContainer = Color(0xFF2A2235), surfaceContainerHigh = Color(0xFF352B40),
    surfaceContainerHighest = Color(0xFF40344C),
    outline = Color(0xFFA092AB), outlineVariant = Color(0xFF4B4055)
)

enum class AppThemes {
    LIGHT, DARK, BLACK, SYSTEM
}

var appTheme: AppThemes
    get() = when (appPrefsFlow!!.value.theme) {
        "0" -> AppThemes.LIGHT
        "1" -> AppThemes.DARK
        else -> AppThemes.SYSTEM
    }
    set(theme) {
        val t = when (theme) {
            AppThemes.LIGHT -> "0"
            AppThemes.DARK -> "1"
            else -> "system"
        }
        upsertBlk(appPrefsFlow!!.value) { it.theme = t }
    }

internal val LocalShowMediaCovers = androidx.compose.runtime.compositionLocalOf { true }

@Composable
fun PodciniTheme(forceTheme: AppThemes? = null, content: @Composable () -> Unit) {
    val appPrefs by appPrefsFlow!!.collectAsStateWithLifecycle()

    val appThemes: AppThemes = if (forceTheme != null) forceTheme else appTheme
    val isDark = when (appThemes) {
        AppThemes.LIGHT -> false
        AppThemes.DARK, AppThemes.BLACK -> true
        AppThemes.SYSTEM -> isSystemInDarkTheme()
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !isDark
            insetsController.isAppearanceLightNavigationBars = !isDark
        }
    }

    val colorScheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && appPrefs.useDynamicThemes -> {
            val context = LocalContext.current
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        isDark && (appThemes == AppThemes.BLACK || appPrefs.themeBlack) -> DarkColors.copy(surface = Color(0xFF000000))
        isDark -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colorScheme, shapes = Shapes, typography = CustomTypography) {
        androidx.compose.runtime.CompositionLocalProvider(LocalShowMediaCovers provides !appPrefs.hideMediaCovers) {
            content()
            QueueSwitchDialog()
        }
    }
}

fun isLightTheme(): Boolean {
    val curTheme: AppThemes = appTheme
    return when (curTheme) {
        AppThemes.LIGHT -> true
        AppThemes.DARK, AppThemes.BLACK -> false
        AppThemes.SYSTEM -> {
            val uiMode = getAppContext().resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            uiMode != Configuration.UI_MODE_NIGHT_YES
        }
    }
}

fun distinctColorOf(colorA: Color, colorB: Color): Color {
    val hslA = FloatArray(3)
    val hslB = FloatArray(3)
    val argbA = colorA.toArgb()
    val argbB = colorB.toArgb()

    ColorUtils.colorToHSL(argbA, hslA)
    ColorUtils.colorToHSL(argbB, hslB)

    val avgHue = (hslA[0] + hslB[0]) / 2f
    val avgSaturation = (hslA[1] + hslB[1]) / 2f
//    val avgLightness = (hslA[2] + hslB[2]) / 2f

    val targetHue = (avgHue + 180f) % 360f
    val targetSaturation = (1.0f - avgSaturation).coerceIn(0.3f, 0.9f)

    val lumA = ColorUtils.calculateLuminance(argbA)
    val lumB = ColorUtils.calculateLuminance(argbB)
    val avgLuminance = (lumA + lumB) / 2.0

    var currentLightness = if (avgLuminance < 0.5) 0.9f else 0.1f

    val targetColorHSL = floatArrayOf(targetHue, targetSaturation, currentLightness)
    var resultColor = ColorUtils.HSLToColor(targetColorHSL)

    val minContrast = 4.5f
    var attempts = 0

    while (attempts < 10) {
        val contrastA = ColorUtils.calculateContrast(resultColor, argbA)
        val contrastB = ColorUtils.calculateContrast(resultColor, argbB)
        if (contrastA >= minContrast && contrastB >= minContrast) break

        currentLightness = if (avgLuminance < 0.5) (currentLightness + 0.05f).coerceAtMost(1.0f) else (currentLightness - 0.05f).coerceAtLeast(0.0f)

        targetColorHSL[2] = currentLightness
        resultColor = ColorUtils.HSLToColor(targetColorHSL)
        attempts++
    }
    return Color(resultColor)
}

fun complementaryColorOf(color: Color): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(color.toArgb(), hsv)
    hsv[0] = (hsv[0] + 180f) % 360f
    hsv[1] = if (hsv[1] < 0.5f) 0.7f else hsv[1]
    hsv[2] = if (hsv[2] > 0.5f) 0.2f else 0.9f
    return Color(android.graphics.Color.HSVToColor(hsv))
}

fun contrastColorOf(color: Color): Color {
    val luminance = (0.299 * color.red + 0.587 * color.green + 0.114 * color.blue)
    return if (luminance > 0.5) Color.Black else Color.White
}

// Playback is the single strong colour field; browsing surfaces remain quiet.
val playbackPanelColor: Color
    @Composable get() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f)
        MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.primary

val onPlaybackPanelColor: Color
    @Composable get() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f)
        MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onPrimary

val playbackControlColor: Color
    @Composable get() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f)
        MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.secondaryContainer

val onPlaybackControlColor: Color
    @Composable get() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f)
        MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onSecondaryContainer
