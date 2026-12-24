package dev.zain.znkeyboard

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

internal val ZainAppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * The settings palette, the same in light and dark as the iOS app: charcoal and champagne gold over warm
 * greys, white grouped cards on a pale page. surfaceContainer is the card; the higher containers
 * are the fills inside a card (key previews, chips, the track of a switch).
 */
private val LightSettingsColors = lightColorScheme(
    primary = Color(0xFF1C1C1E),
    onPrimary = Color(0xFFE8D3AB),
    primaryContainer = Color(0xFFF1E9DA),
    onPrimaryContainer = Color(0xFF5C431C),
    secondary = Color(0xFF6B5A3E),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF1E9DA),
    onSecondaryContainer = Color(0xFF5C431C),
    tertiary = Color(0xFF7A5A28),
    background = Color(0xFFF4F2EE),
    onBackground = Color(0xFF1C1C1E),
    surface = Color(0xFFF4F2EE),
    onSurface = Color(0xFF1C1C1E),
    surfaceVariant = Color(0xFFECE9E3),
    onSurfaceVariant = Color(0xFF6E6A63),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFF5F3EF),
    surfaceContainerHighest = Color(0xFFE4E0D8),
    outline = Color(0xFFBDB7AC),
    outlineVariant = Color(0xFFE9E5DD),
    error = Color(0xFFE5484D),
    errorContainer = Color(0xFFFFE4E4),
    onErrorContainer = Color(0xFF9F1D22),
)

private val DarkSettingsColors = darkColorScheme(
    primary = Color(0xFFD0B183),
    onPrimary = Color(0xFF1C1C1E),
    primaryContainer = Color(0xFF3D3528),
    onPrimaryContainer = Color(0xFFEBD9B8),
    secondary = Color(0xFFC2B296),
    onSecondary = Color(0xFF2A241A),
    secondaryContainer = Color(0xFF3D3528),
    onSecondaryContainer = Color(0xFFEBD9B8),
    tertiary = Color(0xFFD0B183),
    background = Color(0xFF0F0F10),
    onBackground = Color(0xFFF5F3EF),
    surface = Color(0xFF0F0F10),
    onSurface = Color(0xFFF5F3EF),
    surfaceVariant = Color(0xFF262523),
    onSurfaceVariant = Color(0xFFA6A199),
    surfaceContainerLowest = Color(0xFF1C1C1E),
    surfaceContainerLow = Color(0xFF1C1C1E),
    surfaceContainer = Color(0xFF1C1C1E),
    surfaceContainerHigh = Color(0xFF282725),
    surfaceContainerHighest = Color(0xFF34322F),
    outline = Color(0xFF565249),
    outlineVariant = Color(0xFF2C2A27),
    error = Color(0xFFFF6B6F),
    errorContainer = Color(0xFF4A1E22),
    onErrorContainer = Color(0xFFFFD9DA),
)

@Composable
internal fun ZnKeyboardTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkSettingsColors else LightSettingsColors,
        shapes = ZainAppShapes,
        content = content,
    )
}

/** Semantic aliases over the Material color scheme, kept so existing screens restyle in one place. */
internal object ZnKeyboardColors {
    val Background: Color
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surface
    /** A grouped card. */
    val Surface: Color
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceContainer
    val Key: Color
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceContainerHigh
    val FunctionKey: Color
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceContainerHighest
    /** Icons, links and chosen things: gold. Filled buttons and switches use the scheme's primary. */
    val Accent: Color
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.tertiary
    /** Behind a row's icon, and what is chosen. */
    val AccentSoft: Color
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primaryContainer
    val OnSurface: Color
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurface
    val Muted: Color
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val Divider: Color
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.outlineVariant
    val DeleteBackground: Color
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.errorContainer
    val DeleteContent: Color
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onErrorContainer
    /** "Works" green for status dots; Material's scheme has no success role, so it is fixed per theme. */
    val Success: Color
        @Composable @ReadOnlyComposable get() = if (isSystemInDarkTheme()) Color(0xFF5BD08A) else Color(0xFF1F9D55)
    /** "Needs setting up" orange, as on iOS. */
    val Warning: Color
        @Composable @ReadOnlyComposable get() = Color(0xFFF08A24)
    /** The two corners of the faint wash behind the page title. */
    val WashStart: Color
        @Composable @ReadOnlyComposable get() = if (isSystemInDarkTheme()) Color(0xFF2A241A) else Color(0xFFF1E9DA)
    val WashEnd: Color
        @Composable @ReadOnlyComposable get() = if (isSystemInDarkTheme()) Color(0xFF1E1C19) else Color(0xFFECE7DD)
}
