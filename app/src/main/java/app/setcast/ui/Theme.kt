package app.setcast.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Channel Strip: the app as one more channel on the mixer. All visual choices live in this file. */
@Immutable
data class DeckColors(
    val live: Color = Color(0xFFFF6155),
    val onLive: Color = Color(0xFF190504),
    val good: Color = Color(0xFF52E07A),
    val warn: Color = Color(0xFFFFC533),
    val well: Color = Color(0xFF121315),
    val cellOff: Color = Color(0xFF292B2E),
    val cap: Color = Color(0xFFD9D4C9),
    val capLine: Color = Color(0xFF1A1B1D),
    val rail: Color = Color(0xFF1C1D20),
    val edge: Color = Color(0xFF1B1C1F),
)

val LocalDeck = staticCompositionLocalOf { DeckColors() }

private val scheme = darkColorScheme(
    primary = Color(0xFFFF8F2B), onPrimary = Color(0xFF1C0E02),
    primaryContainer = Color(0xFF5A3209), onPrimaryContainer = Color(0xFFFFDCBC),
    secondary = Color(0xFFD9D4C9), onSecondary = Color(0xFF1A1B1D),
    secondaryContainer = Color(0xFF43474D), onSecondaryContainer = Color(0xFFF1EEE7),
    background = Color(0xFF25272A), onBackground = Color(0xFFF1EEE7),
    surface = Color(0xFF25272A), onSurface = Color(0xFFF1EEE7),
    surfaceVariant = Color(0xFF3A3E44), onSurfaceVariant = Color(0xFFBDB9B0),
    surfaceContainerLowest = Color(0xFF121315), surfaceContainerLow = Color(0xFF2A2C30),
    surfaceContainer = Color(0xFF303338), surfaceContainerHigh = Color(0xFF363A40),
    surfaceContainerHighest = Color(0xFF3D4147),
    outline = Color(0xFF85827B), outlineVariant = Color(0xFF43474D),
    error = Color(0xFFFF9C93), onError = Color(0xFF190504),
    errorContainer = Color(0xFF5A1E19), onErrorContainer = Color(0xFFFFDAD6),
)

/** Roboto Condensed ships with Android, so no font files are needed. */
private val condensed = FontFamily(
    Font(DeviceFontFamilyName("sans-serif-condensed"), FontWeight.Normal),
    Font(DeviceFontFamilyName("sans-serif-condensed"), FontWeight.Bold),
)
private fun TextStyle.deck(bold: Boolean = false) = copy(
    fontFamily = condensed, letterSpacing = 0.sp, fontFeatureSettings = "tnum",
    fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
)
private val type = Typography().run {
    copy(
        displaySmall = displaySmall.deck(true), headlineMedium = headlineMedium.deck(true), headlineSmall = headlineSmall.deck(true),
        titleLarge = titleLarge.deck(true), titleMedium = titleMedium.copy(fontSize = 17.sp).deck(true), titleSmall = titleSmall.deck(true),
        bodyLarge = bodyLarge.copy(fontSize = 17.sp).deck(), bodyMedium = bodyMedium.copy(fontSize = 15.sp).deck(), bodySmall = bodySmall.copy(fontSize = 13.sp).deck(),
        labelLarge = labelLarge.copy(fontSize = 15.sp).deck(true), labelMedium = labelMedium.copy(fontSize = 13.sp).deck(true), labelSmall = labelSmall.copy(fontSize = 12.sp).deck(true),
    )
}
val Numeric = TextStyle(fontSize = 14.sp).deck()

@Composable
fun SetCastTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDeck provides DeckColors()) {
        MaterialTheme(
            colorScheme = scheme,
            typography = type,
            shapes = Shapes(
                extraSmall = RoundedCornerShape(4.dp), small = RoundedCornerShape(6.dp), medium = RoundedCornerShape(6.dp),
                large = RoundedCornerShape(8.dp), extraLarge = RoundedCornerShape(8.dp),
            ),
            content = content,
        )
    }
}
