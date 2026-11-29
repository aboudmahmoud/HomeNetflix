package app.nexus.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Same palette as the web and desktop apps.
object NexusColors {
    val Bg = Color(0xFF0B0B0F)
    val Surface = Color(0xFF16161D)
    val Surface2 = Color(0xFF202029)
    val Line = Color(0xFF2C2C36)
    val Ink = Color(0xFFF2F2F5)
    val Muted = Color(0xFF9A9AA8)
    val Accent = Color(0xFFE50914)
}

@Composable
fun NexusTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = NexusColors.Accent,
            onPrimary = Color.White,
            secondary = NexusColors.Ink,
            background = NexusColors.Bg,
            onBackground = NexusColors.Ink,
            surface = NexusColors.Bg,
            onSurface = NexusColors.Ink,
            surfaceVariant = NexusColors.Surface,
            onSurfaceVariant = NexusColors.Muted,
            surfaceContainer = NexusColors.Surface,
            outline = NexusColors.Line,
        ),
        content = content,
    )
}
