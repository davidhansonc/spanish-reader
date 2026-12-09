package app.spanishreader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.spanishreader.data.AiAction
import app.spanishreader.data.AiSettings
import app.spanishreader.LibraryViewModel
import app.spanishreader.data.Library
import app.spanishreader.data.Paragraph
import app.spanishreader.data.ReadingPrefs
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
fun ReaderScreen(
    library: Library,
    prefs: ReadingPrefs,
    ai: AiSettings,
    vm: LibraryViewModel,
    chapterId: Long,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onGoToChapter: (Long) -> Unit,
) {
    val ctx = rememberQuery(library, chapterId) { library.chapterContext(chapterId) }
    val paragraphs = rememberQuery(library, chapterId) { library.paragraphs(chapterId) }
    var fontSize by remember { mutableFloatStateOf(prefs.fontSize) }
    var aiTarget by remember { mutableStateOf<AiTarget?>(null) }
    var lookup by remember { mutableStateOf<String?>(null) }
    var lookupTab by remember { mutableStateOf(LookupTab.Dictionary) }

    val title = ctx?.let {
        if (it.work.chapterCount > 1) "${it.work.displayTitle} · ${it.chapter.fullLabel}" else it.work.displayTitle
    } ?: ""

    ScreenScaffold(
        title = title,
        subtitle = ctx?.authorName,
        onBack = onBack,
        actions = {
            DictionaryButton(onClick = { lookupTab = LookupTab.Dictionary; lookup = "" })
            TextButton(onClick = { fontSize = (fontSize - 2f).coerceAtLeast(12f); prefs.fontSize = fontSize }) {
                Text("A−", fontSize = 14.sp)
            }
            TextButton(onClick = { fontSize = (fontSize + 2f).coerceAtMost(40f); prefs.fontSize = fontSize }) {
                Text("A+", fontSize = 18.sp)
            }
        },
    ) { padding ->
        if (ctx == null || paragraphs == null) return@ScreenScaffold Loading(padding)

        val workKey = ctx.work.key
        val chapterRef = ctx.chapter.ref
        LaunchedEffect(chapterId) { prefs.saveLastRead(workKey, chapterRef, title) }

        // Restore the saved position by paragraph number (row ids change between library versions).
        val startIndex = remember(paragraphs) {
            prefs.position(workKey, chapterRef)?.let { pos ->
                paragraphs.indexOfFirst { it.n == pos.n }.takeIf { it >= 0 }
            } ?: 0
        }
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = startIndex)
        LaunchedEffect(listState, paragraphs) {
            snapshotFlow { listState.firstVisibleItemIndex }
                .distinctUntilChanged()
                .collect { i ->
                    paragraphs.getOrNull(i)?.let { prefs.savePosition(workKey, chapterRef, it.n) }
                }
        }

        // Selecting text offers Dictionary / Parsing / AI (see SelectionToolbar.kt).
        val source = listOfNotNull(
            ctx.authorName.takeIf { it.isNotEmpty() },
            ctx.work.displayTitle,
            ctx.chapter.fullLabel.takeIf { ctx.work.chapterCount > 1 },
        ).joinToString(", ")
        val view = LocalView.current
        val toolbar = remember(view, paragraphs) {
            ReaderTextToolbar(
                view,
                onLookup = { text, tab -> lookupTab = tab; lookup = text },
                onAi = { text ->
                    aiTarget = AiTarget(AiAction.Define, text, contextAround(paragraphs, text, listState.firstVisibleItemIndex), source)
                },
            )
        }
        CompositionLocalProvider(LocalTextToolbar provides toolbar) { SelectionContainer {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 24.dp,
                ),
            ) {
                itemsIndexed(paragraphs, key = { _, p -> p.id }) { _, p ->
                    when {
                        p.isVerse -> Stanza(p, fontSize)
                        p.isHeading -> Subheading(p, fontSize)
                        else -> ProseBlock(p, fontSize)
                    }
                }
                item {
                    ChapterFooter(
                        prevId = ctx.prevChapterId,
                        nextId = ctx.nextChapterId,
                        onGoToChapter = onGoToChapter,
                    )
                }
            }
        } }

        lookup?.let { text ->
            DictionarySheet(
                selection = text,
                vm = vm,
                onAskAi = { query ->
                    lookup = null
                    aiTarget = AiTarget(AiAction.Define, query, contextAround(paragraphs, query, listState.firstVisibleItemIndex), source)
                },
                onDismiss = { lookup = null },
                initialTab = lookupTab,
            )
        }

        aiTarget?.let { target ->
            AiSheet(
                target = target,
                settings = ai,
                onDismiss = { aiTarget = null },
                onOpenSettings = { aiTarget = null; onOpenSettings() },
            )
        }
    }
}

/**
 * The paragraphs around a selection, for the AI to read it in context: the paragraph
 * containing the selection (or the top visible one) plus two on each side.
 */
private fun contextAround(paragraphs: List<Paragraph>, selection: String, visibleIndex: Int): String {
    val probe = selection.take(40)
    val hit = paragraphs.indexOfFirst { probe in it.text.replace('\n', ' ') }
    val center = if (hit >= 0) hit else visibleIndex.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
    val from = (center - 2).coerceAtLeast(0)
    val to = (center + 2).coerceAtMost(paragraphs.size - 1)
    if (from > to) return ""
    return (from..to).joinToString("\n") { i ->
        paragraphs[i].text
    }.take(4000)
}

/** Poetry: one stanza per paragraph, every line break kept, a blank line between stanzas. */
@Composable
private fun Stanza(p: Paragraph, fontSize: Float) {
    Text(
        p.text,
        fontFamily = ReaderFont,
        fontSize = fontSize.sp,
        lineHeight = (fontSize * 1.45f).sp,
        modifier = Modifier.padding(start = 8.dp, bottom = (fontSize * 0.9f).dp),
    )
}

/**
 * Prose: one paragraph per row with a first-line indent. A "\n" inside a paragraph
 * (a dialogue line or a short quoted verse) is kept as a line break.
 */
@Composable
private fun ProseBlock(p: Paragraph, fontSize: Float) {
    Text(
        p.text,
        fontFamily = ReaderFont,
        fontSize = fontSize.sp,
        lineHeight = (fontSize * 1.5f).sp,
        textAlign = TextAlign.Start,
        style = LocalTextStyle.current.copy(textIndent = TextIndent(firstLine = 1.5.em)),
        modifier = Modifier.padding(bottom = (fontSize * 0.5f).dp),
    )
}

/** A heading inside a chapter (a letter's opening, a scene title): centered, no indent. */
@Composable
private fun Subheading(p: Paragraph, fontSize: Float) {
    Text(
        p.text,
        fontFamily = ReaderFont,
        fontSize = (fontSize * 0.95f).sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = (fontSize * 0.5f).dp, bottom = (fontSize * 0.75f).dp),
    )
}

@Composable
private fun ChapterFooter(prevId: Long?, nextId: Long?, onGoToChapter: (Long) -> Unit) {
    if (prevId == null && nextId == null) return
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 24.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (prevId != null) OutlinedButton(onClick = { onGoToChapter(prevId) }) { Text("← Previous") }
        else Spacer(Modifier.width(1.dp))
        if (nextId != null) Button(onClick = { onGoToChapter(nextId) }) { Text("Next →") }
    }
}
