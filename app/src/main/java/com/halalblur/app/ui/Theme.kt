package com.halalblur.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.halalblur.app.settings.ThemeMode

// Casual light palette: crisp airy neutral background, pure white cards, fresh emerald-teal accent.
private val Canvas = Color(0xFFF6F8F7)
private val SurfaceWhite = Color(0xFFFFFFFF)
private val SurfaceSunk = Color(0xFFEEF2F0)
private val SurfaceDeep = Color(0xFFE6ECE9)
private val Ink = Color(0xFF141C19)
private val InkMuted = Color(0xFF5C6B66)
private val Rule = Color(0xFFE3E9E6)
private val Brand = Color(0xFF0F8A65)
private val BrandSoft = Color(0xFFE0F4EC)
private val BrandDark = Color(0xFF0A5C44)
private val Amber = Color(0xFFB45309)
private val AmberSoft = Color(0xFFFEF3C7)
private val Coral = Color(0xFFC83E3B)
private val CoralSoft = Color(0xFFFDECEC)

private val Night = Color(0xFF0F1412)
private val NightLowest = Color(0xFF0A0E0C)
private val NightRaised = Color(0xFF171F1C)
private val NightSunk = Color(0xFF131917)
private val NightDeep = Color(0xFF26332E)
private val Chalk = Color(0xFFECF2EF)
private val ChalkMuted = Color(0xFF9AA9A3)
private val NightRule = Color(0xFF28342F)
private val Mint = Color(0xFF4FD1A5)
private val MintDeep = Color(0xFF16382E)
private val Honey = Color(0xFFF0C36D)
private val HoneyDeep = Color(0xFF3A2D14)
private val Clay = Color(0xFFF08A82)
private val ClayDeep = Color(0xFF43211E)

private val Light = lightColorScheme(
    primary = Brand, onPrimary = Color.White,
    primaryContainer = BrandSoft, onPrimaryContainer = BrandDark,
    secondaryContainer = BrandSoft, onSecondaryContainer = BrandDark,
    tertiary = Amber, onTertiary = Color.White,
    tertiaryContainer = AmberSoft, onTertiaryContainer = Amber,
    background = Canvas, onBackground = Ink,
    surface = SurfaceWhite, onSurface = Ink,
    surfaceVariant = SurfaceSunk, onSurfaceVariant = InkMuted,
    surfaceContainerLowest = SurfaceWhite,
    surfaceContainerLow = SurfaceWhite,
    surfaceContainer = SurfaceSunk,
    surfaceContainerHigh = SurfaceSunk,
    surfaceContainerHighest = SurfaceDeep,
    outline = Rule, outlineVariant = Rule,
    error = Coral, onError = Color.White,
    errorContainer = CoralSoft, onErrorContainer = Coral,
)

private val Dark = darkColorScheme(
    primary = Mint, onPrimary = Night,
    primaryContainer = MintDeep, onPrimaryContainer = Mint,
    secondaryContainer = MintDeep, onSecondaryContainer = Mint,
    tertiary = Honey, onTertiary = Night,
    tertiaryContainer = HoneyDeep, onTertiaryContainer = Honey,
    background = Night, onBackground = Chalk,
    surface = NightRaised, onSurface = Chalk,
    surfaceVariant = NightSunk, onSurfaceVariant = ChalkMuted,
    surfaceContainerLowest = NightLowest,
    surfaceContainerLow = NightRaised,
    surfaceContainer = NightSunk,
    surfaceContainerHigh = NightDeep,
    surfaceContainerHighest = NightDeep,
    outline = NightRule, outlineVariant = NightRule,
    error = Clay, onError = Night,
    errorContainer = ClayDeep, onErrorContainer = Clay,
)

// Clean modern sans-serif headings give the app a casual, approachable voice.
private val Base = Typography()
private val AppTypography = Base.copy(
    displaySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.4).sp),
    headlineSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 27.sp, letterSpacing = (-0.2).sp),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = Base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    labelMedium = Base.labelMedium.copy(letterSpacing = 0.8.sp, fontWeight = FontWeight.SemiBold),
    labelLarge = Base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)

// Softened radii: 12 for controls, 18 for cards, 26 for hero surfaces.
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Colours for the blur preview illustration, which must read as a photo in either theme. */
@Immutable
data class SceneColors(
    val wall: Color,
    val window: Color,
    val floor: Color,
    val skin: Color,
    val hair: Color,
    val garment: Color,
    val text: Color,
    val solid: Color,
)

private val LightScene = SceneColors(
    wall = Color(0xFFE4ECE9), window = Color(0xFFF8FBFA), floor = Color(0xFFC5D2CD),
    skin = Color(0xFFD69F7E), hair = Color(0xFF332722), garment = Color(0xFF2B7A78),
    text = Color(0xFF26332F), solid = Color(0xFF26332F),
)

private val DarkScene = SceneColors(
    wall = Color(0xFF222D2A), window = Color(0xFF33433E), floor = Color(0xFF18211E),
    skin = Color(0xFFC49274), hair = Color(0xFF241B17), garment = Color(0xFF2A7F72),
    text = Color(0xFFDCE7E3), solid = Color(0xFF0C110F),
)

val LocalSceneColors = staticCompositionLocalOf { LightScene }

@Composable
fun HalalBlurTheme(themeMode: ThemeMode = ThemeMode.LIGHT, content: @Composable () -> Unit) {
    val dark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    CompositionLocalProvider(LocalSceneColors provides if (dark) DarkScene else LightScene) {
        MaterialTheme(
            colorScheme = if (dark) Dark else Light,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
