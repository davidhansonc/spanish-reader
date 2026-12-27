package app.spanishreader.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * E-ink mode (Settings): the look for a black and white e-ink screen, matched to Ministry Player's
 * (src/eink.css there). Black on white with no tints, shadows or animations; a few solid greys that e-ink shows
 * well; outlines where the usual look has shading, underlines where it has color, and the selected item white on
 * dark grey. Material's components get this from EInkColors; what color alone can't do is in the helpers here.
 */

/** Whether e-ink mode is on. */
val LocalEInk = staticCompositionLocalOf { false }

/** A marked word or selected text. */
internal val EInkHighlight = Color(0xFFB0B0B0)
/** Large filled areas (main buttons, selected chips and tabs): solid black is too heavy there. */
private val Fill = Color(0xFF444444)
private val Muted = Color(0xFF444444)       // secondary text
private val Separator = Color(0xFF777777)

internal val EInkColors = lightColorScheme(
    primary = Color.Black, onPrimary = Color.White,
    primaryContainer = Fill, onPrimaryContainer = Color.White,
    inversePrimary = Color.White,
    secondary = Color.Black, onSecondary = Color.White,
    secondaryContainer = Fill, onSecondaryContainer = Color.White,     // a selected chip
    tertiary = Color.Black, onTertiary = Color.White,
    tertiaryContainer = Fill, onTertiaryContainer = Color.White,
    error = Color.Black, onError = Color.White,
    errorContainer = Color.White, onErrorContainer = Color.Black,
    background = Color.White, onBackground = Color.Black,
    surface = Color.White, onSurface = Color.Black,
    surfaceVariant = Color.White, onSurfaceVariant = Muted,
    surfaceTint = Color.White,
    surfaceBright = Color.White, surfaceDim = Color.White,
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White, surfaceContainerHighest = Color.White,
    inverseSurface = Fill, inverseOnSurface = Color.White,
    outline = Color.Black, outlineVariant = Separator,
)

/** Turns animations off in e-ink mode; otherwise they follow the phone's own animation setting. */
class EInkMotion(context: Context, private val eInk: () -> Boolean) : MotionDurationScale {
    private val resolver = context.applicationContext.contentResolver
    override val scaleFactor: Float
        get() = if (eInk()) 0f else Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
}

/** The outline of a card or menu that is otherwise told apart by its shade or shadow. */
@Composable
internal fun eInkBorder(width: Dp = 1.dp): BorderStroke? = if (LocalEInk.current) BorderStroke(width, Color.Black) else null

/** No shadows in e-ink mode. */
@Composable
internal fun shadow(usual: Dp): Dp = if (LocalEInk.current) 0.dp else usual

/** A word that can be tapped: colored, and in e-ink mode underlined. */
@Composable
internal fun linkSpan() = SpanStyle(
    color = MaterialTheme.colorScheme.primary,
    textDecoration = if (LocalEInk.current) TextDecoration.Underline else null,
)

/** The hint in an empty text box: in e-ink mode italic, since it is nearly as dark as typed text. */
@Composable
internal fun Hint(text: String) = Text(text, fontStyle = if (LocalEInk.current) FontStyle.Italic else null)

/** The main button of a screen: filled, dark grey rather than black in e-ink mode. */
@Composable
internal fun MainButton(onClick: () -> Unit, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) = Button(
    onClick = onClick,
    enabled = enabled,
    colors = if (LocalEInk.current) {
        ButtonDefaults.buttonColors(containerColor = Fill, disabledContainerColor = Color.White, disabledContentColor = Separator)
    } else {
        ButtonDefaults.buttonColors()
    },
    border = if (LocalEInk.current && !enabled) BorderStroke(1.dp, Separator) else null,
    content = content,
)

/** Something is on its way: a spinner, or in e-ink mode a word that stays still. */
@Composable
internal fun Busy(
    modifier: Modifier = Modifier,
    label: String = "Loading…",
    strokeWidth: Dp = ProgressIndicatorDefaults.CircularStrokeWidth,
) {
    if (LocalEInk.current) Text(label, modifier) else CircularProgressIndicator(modifier, strokeWidth = strokeWidth)
}

/** A drop-down menu. */
@Composable
internal fun AppMenu(expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) = DropdownMenu(
    expanded = expanded,
    onDismissRequest = onDismiss,
    shadowElevation = shadow(MenuDefaults.ShadowElevation),
    border = eInkBorder(),
    content = content,
)

/** A sheet from the bottom, opened in full. In e-ink mode a line marks its top edge. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val eInk = LocalEInk.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = if (eInk) RectangleShape else BottomSheetDefaults.ExpandedShape,
        scrimColor = if (eInk) Color.Transparent else BottomSheetDefaults.ScrimColor,      // no grey veil behind it
        dragHandle = {
            if (eInk) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    HorizontalDivider(thickness = 2.dp, color = Color.Black)
                    Box(Modifier.padding(vertical = 16.dp).width(32.dp).height(4.dp).background(Color.Black))
                }
            } else {
                BottomSheetDefaults.DragHandle()
            }
        },
        content = content,
    )
}
