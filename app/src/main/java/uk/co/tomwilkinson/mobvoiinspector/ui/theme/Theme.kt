package uk.co.tomwilkinson.mobvoiinspector.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColours = lightColorScheme(
    primary = Color(0xFF006C54),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF73F8CD),
    onPrimaryContainer = Color(0xFF002118),
    secondary = Color(0xFF4B635A),
    background = Color(0xFFF7F9F7),
    surface = Color(0xFFF7F9F7),
    surfaceVariant = Color(0xFFE0E3E0),
    error = Color(0xFFBA1A1A),
)

private val DarkColours = darkColorScheme(
    primary = Color(0xFF52DBB2),
    onPrimary = Color(0xFF00382A),
    primaryContainer = Color(0xFF00513E),
    onPrimaryContainer = Color(0xFF73F8CD),
    secondary = Color(0xFFB2CCC0),
    background = Color(0xFF101412),
    surface = Color(0xFF101412),
    error = Color(0xFFFFB4AB),
)

@Composable
fun MobvoiInspectorTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColours else LightColours,
        content = content,
    )
}
