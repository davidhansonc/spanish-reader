package app.spanishreader.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily

/** Android's serif (Noto Serif) for the texts. */
val ReaderFont: FontFamily = FontFamily.Serif

private val Light = lightColorScheme(
    primary = Color(0xFF7A4A1E),
    secondary = Color(0xFF6B5D4F),
    background = Color(0xFFFBF8F3),
    surface = Color(0xFFFBF8F3),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFE2B98A),
    secondary = Color(0xFFD3C4B4),
)

@Composable
fun SpanishReaderTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(LocalContext.current) else dynamicLightColorScheme(LocalContext.current)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = colors, content = content)
}
