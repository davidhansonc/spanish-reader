package app.spanishreader.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import app.spanishreader.data.Bookmark
import kotlinx.coroutines.launch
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.spanishreader.data.AiSettings
import app.spanishreader.data.InSentence
import app.spanishreader.data.PlaceLink
import app.spanishreader.data.Vocab
import app.spanishreader.LibraryViewModel
import app.spanishreader.data.Library
import app.spanishreader.data.Paragraph
import app.spanishreader.data.ReadingPrefs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs

@Composable
fun ReaderScreen(
    library: Library,
    prefs: ReadingPrefs,
    ai: AiSettings,
    vm: LibraryViewModel,
    chapterId: Long,
    jumpN: Int = 0,                   // open at this paragraph (from a bookmark)
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onGoToChapter: (Long) -> Unit,
) {
    val ctx = rememberQuery(library, chapterId) { library.chapterContext(chapterId) }
    val paragraphs = rememberQuery(library, chapterId) { library.paragraphs(chapterId) }
    var fontSize by remember { mutableFloatStateOf(prefs.fontSize) }
    var aiTarget by remember { mutableStateOf<AiTarget?>(null) }
    // The Reference panel: null = closed, else the word(s) looked up ("" = open, nothing yet).
    var reference by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var ankiWord by remember { mutableStateOf<AnkiWordTarget?>(null) }
    var wordsToAnki by rememberSaveable { mutableStateOf(false) }
    val bookmarks = vm.bookmarks
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    /** The paragraph on the reading line (the top of the screen): what the bookmark button marks. */
    var here by remember { mutableStateOf<Paragraph?>(null) }

    val title = ctx?.let {
        if (it.work.chapterCount > 1) "${it.work.displayTitle} · ${it.chapter.fullLabel}" else it.work.displayTitle
    } ?: ""

    ScreenScaffold(
        title = title,
        subtitle = ctx?.authorName,
        onBack = onBack,
        snackbarHost = { SnackbarHost(snack) },
        actions = {
            val h = here
            if (ctx != null && h != null) {
                val mark = bookmarks.find(ctx.work.key, ctx.chapter.ref, h.n)
                fun tell(msg: String, undo: () -> Unit) = scope.launch {
                    snack.currentSnackbarData?.dismiss()
                    if (snack.showSnackbar(msg, "Undo", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) undo()
                }
                IconButton(onClick = {
                    if (mark != null) {
                        val i = bookmarks.remove(mark)
                        tell("Removed ${mark.label}") { bookmarks.add(mark, i) }
                    } else {
                        val b = Bookmark(
                            workKey = ctx.work.key, chapterRef = ctx.chapter.ref, n = h.n,
                            title = title, author = ctx.authorName, at = System.currentTimeMillis(),
                        )
                        bookmarks.add(b)
                        tell("Bookmarked ${b.label}") { bookmarks.remove(b) }
                    }
                }) {
                    Icon(
                        bookmarkVector(mark != null),
                        contentDescription = if (mark != null) "Remove bookmark" else "Bookmark this place",
                    )
                }
            }
            if (ctx != null) {
                // The Reference panel: offline dictionary and parsing, as in the Greek reader.
                IconButton(onClick = { reference = if (reference == null) "" else null }) {
                    Icon(bookVector, contentDescription = "Reference: dictionary and parsing")
                }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Text size")
                        TextButton(onClick = { fontSize = (fontSize - 2f).coerceAtLeast(12f); prefs.fontSize = fontSize }) {
                            Text("A−", fontSize = 14.sp)
                        }
                        TextButton(onClick = { fontSize = (fontSize + 2f).coerceAtMost(40f); prefs.fontSize = fontSize }) {
                            Text("A+", fontSize = 18.sp)
                        }
                    }
                    if (ctx != null) {
                        DropdownMenuItem(
                            text = { Text("Words to Anki") },
                            onClick = { menu = false; wordsToAnki = true },
                        )
                    }
                }
            }
        },
    ) { padding ->
        if (ctx == null || paragraphs == null) return@ScreenScaffold Loading(padding)

        val workKey = ctx.work.key
        val chapterRef = ctx.chapter.ref
        LaunchedEffect(chapterId) { prefs.saveLastRead(workKey, chapterRef, title) }

        // Restore the saved position by paragraph number (row ids change between library versions).
        // A bookmark opens at its paragraph instead.
        val startIndex = remember(paragraphs) {
            if (jumpN > 0) paragraphs.indexOfFirst { it.n == jumpN }.takeIf { it >= 0 }?.let { return@remember it }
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
        // The reading line: the paragraph at the top, once less than half a line of the one above shows.
        val density = LocalDensity.current
        LaunchedEffect(listState, paragraphs) {
            snapshotFlow {
                val y = with(density) { (fontSize * 0.75f).sp.toPx() }
                listState.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.index < paragraphs.size && it.offset + it.size > y }?.index
                    ?: listState.firstVisibleItemIndex.coerceAtMost(paragraphs.size - 1)
            }
                .distinctUntilChanged()
                .collect { i -> here = paragraphs.getOrNull(i) }
        }

        // Selecting text offers Look up / Translate / Parse / Define (see SelectionToolbar.kt).
        val source = listOfNotNull(
            ctx.authorName.takeIf { it.isNotEmpty() },
            ctx.work.displayTitle,
            ctx.chapter.labelIn(ctx.work).takeIf { ctx.work.chapterCount > 1 },
        ).joinToString(", ")
        fun tell(msg: String) { scope.launch { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(msg) } }
        fun toAnki(text: String) {
            if (!text.all { it.isLetter() }) return tell("Select one word for Anki.")
            val visible = listState.layoutInfo.visibleItemsInfo.map { it.index }.filter { it < paragraphs.size }
            ankiWord = AnkiWordTarget(
                word = text,
                places = placesOf(text, paragraphs, visible).map { (p, at) -> AnkiWordTarget.Place(at, PlaceLink(workKey, chapterRef, p.n).toString()) },
                workKey = workKey,
                workTitle = ctx.work.displayTitle,
                source = source,
            )
        }
        val view = LocalView.current
        val toolbar = remember(view, paragraphs) {
            ReaderTextToolbar(
                view,
                onLookup = { text -> reference = text },
                onAiAction = { action, text ->
                    aiTarget = AiTarget(action, text, contextAround(paragraphs, text, listState.firstVisibleItemIndex), source)
                },
                onAnki = ::toAnki,
            )
        }
        // While the Reference panel is open, a tap on a word looks it up, and the text can scroll clear of the panel.
        val onWord: ((String) -> Unit)? = if (reference != null) { w -> reference = w } else null
        val panelSpace = if (reference != null) (LocalConfiguration.current.screenHeightDp * prefs.referenceHeight).dp else 0.dp
        Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalTextToolbar provides toolbar) { SelectionContainer {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 24.dp + panelSpace,
                ),
            ) {
                itemsIndexed(paragraphs, key = { _, p -> p.id }) { _, p ->
                    when {
                        p.isVerse -> Stanza(p, fontSize, onWord)
                        p.isHeading -> Subheading(p, fontSize, onWord)
                        else -> ProseBlock(p, fontSize, onWord)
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

        reference?.let { text -> Box(Modifier.padding(top = padding.calculateTopPadding())) {
            ReferencePanel(
                query = text,
                vm = vm,
                onQuery = { reference = it },
                onAskAi = { action ->
                    aiTarget = AiTarget(action, text, contextAround(paragraphs, text, listState.firstVisibleItemIndex), source)
                },
                onDismiss = { reference = null },
                onAnki = ::toAnki,
            )
        } }
        }

        ankiWord?.let { target -> AnkiWordSheet(target, vm, onDismiss = { ankiWord = null }, onMessage = ::tell) }
        if (wordsToAnki) WordsToAnkiSheet(library, ctx, vm, onDismiss = { wordsToAnki = false }, onMessage = ::tell)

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
internal fun contextAround(paragraphs: List<Paragraph>, selection: String, visibleIndex: Int): String {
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

/**
 * Where [word] stands: each place in the paragraphs on screen ([visible]), else the nearest place in the chapter.
 * The selection menu reports only the word itself, so when it is on screen more than once the reader picks which.
 */
internal fun placesOf(word: String, paragraphs: List<Paragraph>, visible: List<Int>): List<Pair<Paragraph, InSentence>> {
    val whole = Regex("(?<!\\p{L})" + Regex.escape(word) + "(?!\\p{L})")
    fun inside(p: Paragraph) = whole.findAll(p.text).map { p to Vocab.sentenceAround(p.text, it.range.first, it.range.last + 1) }
    val here = visible.mapNotNull { paragraphs.getOrNull(it) }.flatMap { inside(it) }
    if (here.isNotEmpty()) return here
    val from = visible.firstOrNull() ?: 0
    return paragraphs.withIndex().sortedBy { abs(it.index - from) }
        .firstNotNullOfOrNull { (_, p) -> inside(p).firstOrNull() }.let(::listOfNotNull)
}

/** Poetry: one stanza per paragraph, every line break kept, a blank line between stanzas. */
@Composable
private fun Stanza(p: Paragraph, fontSize: Float, onWord: ((String) -> Unit)?) {
    val layout = remember { arrayOfNulls<TextLayoutResult>(1) }
    Text(
        p.text,
        onTextLayout = { layout[0] = it },
        fontFamily = ReaderFont,
        fontSize = fontSize.sp,
        lineHeight = (fontSize * 1.45f).sp,
        modifier = Modifier.padding(start = 8.dp, bottom = (fontSize * 0.9f).dp).wordTaps(onWord, layout),
    )
}

/**
 * Prose: one paragraph per row with a first-line indent. A "\n" inside a paragraph
 * (a dialogue line or a short quoted verse) is kept as a line break.
 */
@Composable
internal fun ProseBlock(p: Paragraph, fontSize: Float, onWord: ((String) -> Unit)?) {
    val layout = remember { arrayOfNulls<TextLayoutResult>(1) }
    Text(
        p.text,
        onTextLayout = { layout[0] = it },
        fontFamily = ReaderFont,
        fontSize = fontSize.sp,
        lineHeight = (fontSize * 1.5f).sp,
        textAlign = TextAlign.Start,
        style = LocalTextStyle.current.copy(textIndent = TextIndent(firstLine = 1.5.em)),
        modifier = Modifier.padding(bottom = (fontSize * 0.5f).dp).wordTaps(onWord, layout),
    )
}

/** A heading inside a chapter (a letter's opening, a scene title): centered, no indent. */
@Composable
internal fun Subheading(p: Paragraph, fontSize: Float, onWord: ((String) -> Unit)?) {
    val layout = remember { arrayOfNulls<TextLayoutResult>(1) }
    Text(
        p.text,
        onTextLayout = { layout[0] = it },
        fontFamily = ReaderFont,
        fontSize = (fontSize * 0.95f).sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = (fontSize * 0.5f).dp, bottom = (fontSize * 0.75f).dp)
            .wordTaps(onWord, layout),
    )
}

/** With [onWord], a tap on a word of this text reports the word (the Reference panel is open). */
internal fun Modifier.wordTaps(onWord: ((String) -> Unit)?, layout: Array<TextLayoutResult?>): Modifier =
    if (onWord == null) this else pointerInput(onWord) {
        detectTapGestures { pos ->
            val l = layout[0] ?: return@detectTapGestures
            wordAt(l.layoutInput.text.text, l.getOffsetForPosition(pos))?.let(onWord)
        }
    }

/** The word around offset [i0] of [t] (letters, with any combining accents), or null. */
internal fun wordAt(t: String, i0: Int): String? {
    fun isW(c: Char) = Character.isLetter(c) || Character.getType(c) == Character.NON_SPACING_MARK.toInt()
    var i = i0.coerceIn(0, t.length)
    if (i >= t.length || !isW(t[i])) { if (i > 0 && isW(t[i - 1])) i-- else return null }
    var a = i; var b = i + 1
    while (a > 0 && isW(t[a - 1])) a--
    while (b < t.length && isW(t[b])) b++
    return t.substring(a, b)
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
