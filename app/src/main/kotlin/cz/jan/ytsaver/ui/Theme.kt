package cz.jan.ytsaver.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Spotify-like palette; the app is dark only. */
object Spot {
    val Background = Color(0xFF121212)
    val Surface = Color(0xFF181818)
    val SurfaceHigh = Color(0xFF282828)
    val Green = Color(0xFF1DB954)
    val TextPrimary = Color.White
    val TextSecondary = Color(0xFFB3B3B3)
    val Track = Color(0xFF535353)
    val Error = Color(0xFFF15E6C)
}

private val colors = darkColorScheme(
    primary = Spot.Green,
    onPrimary = Color.Black,
    primaryContainer = Spot.Green,
    onPrimaryContainer = Color.Black,
    secondary = Spot.Green,
    onSecondary = Color.Black,
    secondaryContainer = Spot.SurfaceHigh,
    onSecondaryContainer = Spot.TextPrimary,
    tertiary = Spot.Green,
    background = Spot.Background,
    onBackground = Spot.TextPrimary,
    surface = Spot.Surface,
    onSurface = Spot.TextPrimary,
    surfaceVariant = Spot.SurfaceHigh,
    onSurfaceVariant = Spot.TextSecondary,
    surfaceContainerLowest = Spot.Background,
    surfaceContainerLow = Spot.Surface,
    surfaceContainer = Spot.Surface,
    surfaceContainerHigh = Spot.SurfaceHigh,
    surfaceContainerHighest = Spot.SurfaceHigh,
    surfaceBright = Spot.SurfaceHigh,
    surfaceDim = Spot.Background,
    inverseSurface = Spot.TextPrimary,
    inverseOnSurface = Spot.Background,
    outline = Spot.Track,
    outlineVariant = Spot.SurfaceHigh,
    error = Spot.Error,
    onError = Color.Black,
)

private val typography = Typography().run {
    copy(
        headlineLarge = headlineLarge.copy(fontWeight = FontWeight.Bold),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.Bold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.Bold),
    )
}

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun YtSaverTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography, shapes = shapes, content = content)
}
