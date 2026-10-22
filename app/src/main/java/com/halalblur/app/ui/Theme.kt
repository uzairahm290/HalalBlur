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

// Palette: warm paper and ink, with one deep green accent. Amber marks "works, but could be better";
// rust is used only for "Stop" and errors.
private val Paper = Color(0xFFF5F2EA)
private val PaperRaised = Color(0xFFFBF9F4)
private val PaperSunk = Color(0xFFEDE8DC)
private val PaperDeep = Color(0xFFE4DDCD)
private val Ink = Color(0xFF1D221F)
private val InkMuted = Color(0xFF5B635E)
private val Rule = Color(0xFFDCD6C8)
private val Green = Color(0xFF1E5B47)
private val GreenSoft = Color(0xFFDCE8E1)
private val Amber = Color(0xFF7A5210)
private val AmberSoft = Color(0xFFF3E6CA)
private val Rust = Color(0xFF9A3B2E)
private val RustSoft = Color(0xFFF4DDD7)

private val Night = Color(0xFF121614)
private val NightRaised = Color(0xFF1A201D)
private val NightSunk = Color(0xFF161B19)
private val NightDeep = Color(0xFF242B28)
private val Chalk = Color(0xFFE6E8E3)
private val ChalkMuted = Color(0xFFA3ABA6)
private val NightRule = Color(0xFF2E3632)
private val Mint = Color(0xFF86C7AA)
private val MintDeep = Color(0xFF1F3A30)
private val Honey = Color(0xFFE3B86C)
private val HoneyDeep = Color(0xFF3A2E17)
private val Clay = Color(0xFFE08A7B)
private val ClayDeep = Color(0xFF452520)

private val Light = lightColorScheme(
    primary = Green, onPrimary = Color.White,
    primaryContainer = GreenSoft, onPrimaryContainer = Green,
    secondaryContainer = GreenSoft, onSecondaryContainer = Green,
    tertiary = Amber, onTertiary = Color.White,
    tertiaryContainer = AmberSoft, onTertiaryContainer = Amber,
    background = Paper, onBackground = Ink,
    surface = PaperRaised, onSurface = Ink,
    surfaceVariant = PaperSunk, onSurfaceVariant = InkMuted,
    surfaceContainerLowest = PaperRaised,
    surfaceContainerLow = PaperRaised,
    surfaceContainer = PaperSunk,
    surfaceContainerHigh = PaperSunk,
    surfaceContainerHighest = PaperDeep,
    outline = Rule, outlineVariant = Rule,
    error = Rust, onError = Color.White,
    errorContainer = RustSoft, onErrorContainer = Rust,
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
    surfaceContainerLowest = Night,
    surfaceContainerLow = NightRaised,
    surfaceContainer = NightSunk,
    surfaceContainerHigh = NightDeep,
    surfaceContainerHighest = NightDeep,
    outline = NightRule, outlineVariant = NightRule,
    error = Clay, onError = Night,
    errorContainer = ClayDeep, onErrorContainer = Clay,
)

// Serif for headings gives the app its editorial voice; the system sans carries everything you read
// at small sizes. Labels are tracked uppercase for section markers.
private val Base = Typography()
private val AppTypography = Base.copy(
    displaySmall = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.3).sp),
    headlineSmall = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.2).sp),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = Base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    labelMedium = Base.labelMedium.copy(letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold),
    labelLarge = Base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)

// Radii as a system: 10 for controls, 16 for cards, 24 for the hero surfaces.
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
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
    wall = Color(0xFFD8CDB6), window = Color(0xFFF1EBDD), floor = Color(0xFFB59E7C),
    skin = Color(0xFFC49272), hair = Color(0xFF3A2A21), garment = Color(0xFF8C4A3A),
    text = Color(0xFF2B2A25), solid = Color(0xFF2E3532),
)

private val DarkScene = SceneColors(
    wall = Color(0xFF5A5246), window = Color(0xFF857C6C), floor = Color(0xFF473D30),
    skin = Color(0xFFB0846A), hair = Color(0xFF261B15), garment = Color(0xFF7D4234),
    text = Color(0xFFEDE7DA), solid = Color(0xFF0E1110),
)

val LocalSceneColors = staticCompositionLocalOf { LightScene }

@Composable
fun HalalBlurTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    CompositionLocalProvider(LocalSceneColors provides if (dark) DarkScene else LightScene) {
        MaterialTheme(
            colorScheme = if (dark) Dark else Light,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
