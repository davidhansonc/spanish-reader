package app.spanishreader.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Normalizer

/** Run a database query off the main thread; null while loading. */
@Composable
fun <T> rememberQuery(vararg keys: Any?, query: () -> T): T? {
    val value by produceState<T?>(null, *keys) {
        value = withContext(Dispatchers.IO) { query() }
    }
    return value
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenScaffold(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        snackbarHost = snackbarHost,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        TitleBlock(title, subtitle)
                    },
                    navigationIcon = {
                        if (onBack != null) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                        }
                    },
                    actions = actions,
                )
                if (LocalEInk.current) HorizontalDivider()
            }
        },
        content = content,
    )
}

@Composable
private fun TitleBlock(title: String, subtitle: String?) {
    Column {
        Text(title, fontFamily = ReaderFont, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun Loading(padding: PaddingValues) {
    Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) { Busy() }
}

/** Lowercase and strip accents so "garcia" matches "García" and "nino" matches "niño". */
fun foldForSearch(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFD)
        .filterNot { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
        .lowercase()

/** The Greek reader's (and Greek Bible app's) bookmark shape; [filled] = this place is bookmarked. */
fun bookmarkIcon(filled: Boolean): ImageVector =
    ImageVector.Builder(
        name = if (filled) "BookmarkOn" else "BookmarkOff",
        defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).apply {
        path(
            fill = if (filled) SolidColor(Color.Black) else null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(6.5f, 3.5f)
            horizontalLineToRelative(11f)
            verticalLineToRelative(17f)
            lineToRelative(-5.5f, -4f)
            lineToRelative(-5.5f, 4f)
            close()
        }
    }.build()

private val bookmarkOn by lazy { bookmarkIcon(true) }
private val bookmarkOff by lazy { bookmarkIcon(false) }
fun bookmarkVector(filled: Boolean) = if (filled) bookmarkOn else bookmarkOff

/** Open book, the Reference icon of the Greek reader and Greek Bible app (the reading screen's top bar). */
val bookVector: ImageVector by lazy {
    ImageVector.Builder(name = "Book", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineJoin = StrokeJoin.Round, strokeLineCap = StrokeCap.Round) {
            moveTo(12f, 6.5f)
            curveTo(10f, 5f, 7f, 4.5f, 3.5f, 5f)
            verticalLineToRelative(13.5f)
            curveTo(7f, 18f, 10f, 18.5f, 12f, 20f)
            curveTo(14f, 18.5f, 17f, 18f, 20.5f, 18.5f)
            verticalLineTo(5f)
            curveTo(17f, 4.5f, 14f, 5f, 12f, 6.5f)
            close()
            moveTo(12f, 6.5f)
            verticalLineTo(20f)
        }
    }.build()
}

/** Open a web page in the browser. */
fun Context.openWeb(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(this, "No browser to open the page with", Toast.LENGTH_SHORT).show()
    }
}
