package dev.pagewatch.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** PageWatch's own colours (teal → blue, like the app icon) instead of the phone's muted dynamic colours. */
object Brand {
    val Teal = Color(0xFF00A389)
    val Mint = Color(0xFF2EE6C5)
    val Blue = Color(0xFF1565C0)
    val Sky = Color(0xFF6EA8FF)
    val Amber = Color(0xFFFFB547)
    val Coral = Color(0xFFFF6B6B)

    private val dark = darkColorScheme(
        primary = Mint, onPrimary = Color(0xFF00382F),
        primaryContainer = Color(0xFF00594C), onPrimaryContainer = Color(0xFF9FF5E3),
        secondary = Sky, onSecondary = Color(0xFF002F66),
        secondaryContainer = Color(0xFF1E3A6B), onSecondaryContainer = Color(0xFFD6E3FF),
        tertiary = Amber, onTertiary = Color(0xFF3F2800),
        background = Color(0xFF0B1020), onBackground = Color(0xFFE7ECF7),
        surface = Color(0xFF0B1020), onSurface = Color(0xFFE7ECF7),
        surfaceVariant = Color(0xFF222B44), onSurfaceVariant = Color(0xFFA9B3C9),
        surfaceContainerLowest = Color(0xFF080C18), surfaceContainerLow = Color(0xFF10172A),
        surfaceContainer = Color(0xFF141B2E), surfaceContainerHigh = Color(0xFF1A2238),
        surfaceContainerHighest = Color(0xFF222B44),
        outline = Color(0xFF3A4560), outlineVariant = Color(0xFF2A3350),
        error = Coral, onError = Color(0xFF450000),
        errorContainer = Color(0xFF5C1A1A), onErrorContainer = Color(0xFFFFD9D6),
    )

    private val light = lightColorScheme(
        primary = Color(0xFF00897B), onPrimary = Color.White,
        primaryContainer = Color(0xFFB2F1E5), onPrimaryContainer = Color(0xFF00201B),
        secondary = Blue, onSecondary = Color.White,
        secondaryContainer = Color(0xFFD6E3FF), onSecondaryContainer = Color(0xFF001B3E),
        tertiary = Color(0xFFE68A00), onTertiary = Color.White,
        background = Color(0xFFF5F7FC), onBackground = Color(0xFF111827),
        surface = Color(0xFFF5F7FC), onSurface = Color(0xFF111827),
        surfaceVariant = Color(0xFFD9E1EE), onSurfaceVariant = Color(0xFF4B5568),
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF0F4FA),
        surfaceContainer = Color(0xFFEAF0F8), surfaceContainerHigh = Color(0xFFE2E9F4),
        surfaceContainerHighest = Color(0xFFD9E1EE),
        outline = Color(0xFFA0AABD), outlineVariant = Color(0xFFC9D1DF),
        error = Color(0xFFD32F2F), onError = Color.White,
        errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
    )

    fun scheme(darkTheme: Boolean) = if (darkTheme) dark else light
}

/** Card backgrounds per state; text on them is always white. */
object Gradients {
    val header = Brush.linearGradient(listOf(Color(0xFF00897B), Color(0xFF1565C0)))
    val met = Brush.linearGradient(listOf(Color(0xFF00C98F), Color(0xFF00897B)))
    val waiting = Brush.linearGradient(listOf(Color(0xFF5B6CFF), Color(0xFF1E88E5)))
    val error = Brush.linearGradient(listOf(Color(0xFFFF5F6D), Color(0xFFFF9A5C)))
    val fresh = Brush.linearGradient(listOf(Color(0xFF8E5CF7), Color(0xFF5B6CFF)))
    val paused = Brush.linearGradient(listOf(Color(0xFF5A6478), Color(0xFF3A4458)))
    val warn = Brush.linearGradient(listOf(Color(0xFFFFA726), Color(0xFFFF7043)))
}

@Composable
fun PageWatchTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Brand.scheme(isSystemInDarkTheme()), content = content)
}
