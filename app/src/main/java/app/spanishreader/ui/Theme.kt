package app.spanishreader.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpanishReaderTheme(eInk: Boolean = false, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = when {
        eInk -> EInkColors      // over dark mode too
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(LocalContext.current) else dynamicLightColorScheme(LocalContext.current)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = colors) {
        CompositionLocalProvider(
            LocalEInk provides eInk,
            // The ripple of a tap is an animation in grey.
            LocalRippleConfiguration provides if (eInk) null else LocalRippleConfiguration.current,
            LocalTextSelectionColors provides
                if (eInk) TextSelectionColors(handleColor = Color.Black, backgroundColor = EInkHighlight) else LocalTextSelectionColors.current,
            content = content,
        )
    }
}
