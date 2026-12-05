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
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.spanishreader.data.AiSettings
import app.spanishreader.data.Correction
import app.spanishreader.data.CorrectionStore
import app.spanishreader.data.FixSpan
import app.spanishreader.data.Library
import app.spanishreader.data.Paragraph
import app.spanishreader.data.Patcher
import app.spanishreader.data.ReadingPrefs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun ReaderScreen(
    library: Library,
    prefs: ReadingPrefs,
    ai: AiSettings,
    corrections: CorrectionStore,
    chapterId: Long,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onGoToChapter: (Long) -> Unit,
) {
    val ctx = rememberQuery(library, chapterId) { library.chapterContext(chapterId) }
    val paragraphs = rememberQuery(library, chapterId) { library.paragraphs(chapterId) }
    var fontSize by remember { mutableFloatStateOf(prefs.fontSize) }
    var aiTarget by remember { mutableStateOf<AiTarget?>(null) }
    var fixTarget by remember { mutableStateOf<FixTarget?>(null) }
    var fixMessage by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Correction?>(null) }
    val scope = rememberCoroutineScope()

    val title = ctx?.let {
        if (it.work.chapterCount > 1) "${it.work.displayTitle} · ${it.chapter.fullLabel}" else it.work.displayTitle
    } ?: ""

    ScreenScaffold(
        title = title,
        subtitle = ctx?.authorName,
        onBack = onBack,
        actions = {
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

        // Your corrections (CorrectionStore) laid over the library text, with the changed spans marked.
        val fixes = corrections.forChapter(workKey, chapterRef)
        val shown = remember(paragraphs, fixes) {
            val byParagraph = fixes.groupBy { it.n }
            paragraphs.map { p ->
                val cs = byParagraph[p.n] ?: return@map Shown(p, emptyList())
                val patched = Patcher.apply(p.text, cs)
                Shown(p.copy(text = patched.text), patched.spans)
            }
        }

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

        // Selecting text offers Translate / Parse / Define (see SelectionToolbar.kt).
        val source = listOfNotNull(
            ctx.authorName.takeIf { it.isNotEmpty() },
            ctx.work.displayTitle,
            ctx.chapter.fullLabel.takeIf { ctx.work.chapterCount > 1 },
        ).joinToString(", ")
        val view = LocalView.current
        val toolbar = remember(view, shown) {
            ReaderTextToolbar(
                view,
                onAiAction = { action, text ->
                    val texts = shown.map { it.paragraph }
                    aiTarget = AiTarget(action, text, contextAround(texts, text, listState.firstVisibleItemIndex), source)
                },
                onFix = { text ->
                    // Fixes are anchored in the library's own text, so look the selection up there.
                    val sel = Patcher.nfc(text)
                    val first = listState.firstVisibleItemIndex
                    val hits = paragraphs.indices.filter { sel in Patcher.flat(paragraphs[it].text) }
                    if (hits.isEmpty()) {
                        fixMessage = if (shown.any { sel in Patcher.flat(it.paragraph.text) }) {
                            "That selection includes text you've already corrected. Delete that correction " +
                                "(Settings → Text corrections) and make one fix covering both."
                        } else {
                            "Select text within a single paragraph or stanza."
                        }
                    } else {
                        val i = hits.minBy { if (it >= first) it - first else first - it + paragraphs.size }
                        val p = paragraphs[i]
                        fixTarget = FixTarget(
                            paragraph = p,
                            selection = sel,
                            offsets = Patcher.occurrences(p.text, sel),
                            citation = listOfNotNull(chapterRef, "¶${p.n}").joinToString(" "),
                        )
                    }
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
                // Tapping tinted (corrected) text opens that fix for editing.
                val onFixTap: (String) -> Unit = { id -> editing = fixes.firstOrNull { it.id == id } }
                itemsIndexed(shown, key = { _, s -> s.paragraph.id }) { _, s ->
                    when {
                        s.paragraph.isVerse -> Stanza(s, fontSize, onFixTap)
                        s.paragraph.isHeading -> Subheading(s, fontSize)
                        else -> ProseBlock(s, fontSize, onFixTap)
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

        aiTarget?.let { target ->
            AiSheet(
                target = target,
                settings = ai,
                onDismiss = { aiTarget = null },
                onOpenSettings = { aiTarget = null; onOpenSettings() },
            )
        }

        fixTarget?.let { t ->
            FixTextDialog(
                target = t,
                onDismiss = { fixTarget = null },
                onSave = { corrected, occurrence, kind, note ->
                    fixTarget = null
                    scope.launch {
                        corrections.add(
                            workKey = workKey, chapterRef = chapterRef, n = t.paragraph.n,
                            original = t.selection, corrected = corrected, occurrence = occurrence,
                            kind = kind, note = note, source = ctx.work.source, label = title,
                        )
                    }
                },
            )
        }

        editing?.let { c ->
            EditFixDialog(
                correction = c,
                onDismiss = { editing = null },
                onSave = { corrected, kind, note ->
                    editing = null
                    scope.launch { corrections.update(c.id, corrected, kind, note) }
                },
                onDelete = {
                    editing = null
                    scope.launch { corrections.delete(setOf(c.id)) }
                },
            )
        }

        fixMessage?.let { msg ->
            AlertDialog(
                onDismissRequest = { fixMessage = null },
                confirmButton = { TextButton(onClick = { fixMessage = null }) { Text("OK") } },
                text = { Text(msg) },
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
    val hit = paragraphs.indexOfFirst { probe in Patcher.flat(it.text) }
    val center = if (hit >= 0) hit else visibleIndex.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
    val from = (center - 2).coerceAtLeast(0)
    val to = (center + 2).coerceAtMost(paragraphs.size - 1)
    if (from > to) return ""
    return (from..to).joinToString("\n") { i ->
        paragraphs[i].text
    }.take(4000)
}

/** A paragraph as displayed: corrections applied, [fixed] = where each correction landed. */
private data class Shown(val paragraph: Paragraph, val fixed: List<FixSpan>)

/** Corrected text gets a light tint so you can see what differs from the library. */
@Composable
private fun fixedStyle() = TextLinkStyles(style = SpanStyle(background = MaterialTheme.colorScheme.tertiaryContainer))

/** Tint each corrected span and make it tappable; [base] = where the paragraph text starts in the builder. */
private fun AnnotatedString.Builder.markFixes(
    fixed: List<FixSpan>, base: Int, style: TextLinkStyles, onTap: (String) -> Unit,
) {
    fixed.forEach { f ->
        val link = LinkAnnotation.Clickable(tag = f.id, styles = style) { onTap(f.id) }
        addLink(link, base + f.range.first, base + f.range.last + 1)
    }
}

/** Poetry: one stanza per paragraph, every line break kept, a blank line between stanzas. */
@Composable
private fun Stanza(s: Shown, fontSize: Float, onFixTap: (String) -> Unit) {
    val style = fixedStyle()
    Text(
        buildAnnotatedString {
            append(s.paragraph.text)
            markFixes(s.fixed, 0, style, onFixTap)
        },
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
private fun ProseBlock(s: Shown, fontSize: Float, onFixTap: (String) -> Unit) {
    val style = fixedStyle()
    val text = buildAnnotatedString {
        append(s.paragraph.text)
        markFixes(s.fixed, 0, style, onFixTap)
    }
    Text(
        text,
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
private fun Subheading(s: Shown, fontSize: Float) {
    Text(
        s.paragraph.text,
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
