package ai.flare.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Flare visual identity tokens adapted directly from desktop Flare (`index.css`):
 *  - Matte dark charcoal surfaces (#111115, #18181E)
 *  - Crisp light surfaces (#EFEFF4, #FFFFFF)
 *  - Signature Flare orange/coral (#FF6321, #FF7246)
 *  - Semantic states: Landed Green (#52C77A), Hold Amber (#F6B73C), Cutaway Red (#FF5B73)
 */
object FlareColors {
    val FlameOrange = Color(0xFFFF6321)
    val FlameCoral = Color(0xFFFF7246)
    val FlameGold = Color(0xFFFFB347)
    val LandedGreen = Color(0xFF52C77A)
    val HoldAmber = Color(0xFFF6B73C)
    val CutawayRed = Color(0xFFFF5B73)

    val DarkBg = Color(0xFF111115)
    val DarkSurface = Color(0xFF18181E)
    val DarkSurfaceElevated = Color(0xFF22222B)
    val DarkOnSurface = Color(0xFFF3F3F7)
    val DarkMuted = Color(0xFFA0A0B0)

    val LightBg = Color(0xFFEFEFF4)
    val LightSurface = Color(0xFFFFFFFF)
    val LightSurfaceElevated = Color(0xFFF7F7FA)
    val LightOnSurface = Color(0xFF14141A)
    val LightMuted = Color(0xFF5C5C6E)
}

private val FlareDarkColors = darkColorScheme(
    primary = FlareColors.FlameOrange,
    onPrimary = Color.White,
    secondary = FlareColors.FlameCoral,
    onSecondary = Color.White,
    tertiary = FlareColors.LandedGreen,
    background = FlareColors.DarkBg,
    onBackground = FlareColors.DarkOnSurface,
    surface = FlareColors.DarkSurface,
    onSurface = FlareColors.DarkOnSurface,
    surfaceVariant = FlareColors.DarkSurfaceElevated,
    onSurfaceVariant = FlareColors.DarkMuted,
    error = FlareColors.CutawayRed,
    onError = Color.White
)

private val FlareLightColors = lightColorScheme(
    primary = FlareColors.FlameOrange,
    onPrimary = Color.White,
    secondary = FlareColors.FlameCoral,
    onSecondary = Color.White,
    tertiary = FlareColors.LandedGreen,
    background = FlareColors.LightBg,
    onBackground = FlareColors.LightOnSurface,
    surface = FlareColors.LightSurface,
    onSurface = FlareColors.LightOnSurface,
    surfaceVariant = FlareColors.LightSurfaceElevated,
    onSurfaceVariant = FlareColors.LightMuted,
    error = FlareColors.CutawayRed,
    onError = Color.White
)

@Composable
fun FlareTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) FlareDarkColors else FlareLightColors,
        content = content
    )
}
