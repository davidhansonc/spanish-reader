package app.spanishreader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.spanishreader.data.Dictionary
import app.spanishreader.data.Gloss
import app.spanishreader.data.TapGloss
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/*
 * Tap a word: a small card by it with its meaning and its parsing there, as in the Greek Bible app. Tapping the card
 * opens the Reference panel on the word; tapping another word moves the card; tapping the same word or anywhere else
 * closes it. While the Reference panel is open, a tap looks the word up there instead.
 *
 * To give a screen this: put its text in a WordTapArea, show the Spanish in TapText, and open a ReferencePanel from
 * onReference (see ReaderScreen and NewsArticleScreen; the AI sheet's SimplerText shows the entries in place).
 */

/** A word tapped in a [TapText]: [start] until [end] of [text], in the TapText whose key is [block]. */
data class TappedWord(val block: Any, val text: String, val start: Int, val end: Int) {
    val word: String get() = text.substring(start, end)
}

@Stable
class WordTapState {
    /** The word whose card shows, and the word that is highlighted (it stays so while the Reference panel is open). */
    var card: TappedWord? by mutableStateOf(null)
        private set
    var marked: TappedWord? by mutableStateOf(null)
        private set

    internal class Block(val key: Any, val text: String) {
        var layout: TextLayoutResult? = null
        val place = Place()
    }

    /** Where a node is. Only a real move changes [at]: the card reads it while it is placed, which must not set off another layout. */
    internal class Place {
        private var node: LayoutCoordinates? = null
        private var root by mutableStateOf(Offset.Zero)
        val at: Offset? get() = root.takeIf { node?.isAttached == true }
        fun set(c: LayoutCoordinates) { node = c; root = c.positionInRoot() }
    }

    internal val blocks = HashMap<Any, Block>()
    internal val area = Place()

    internal fun show(w: TappedWord) { card = w; marked = w }

    /** Highlight [w] without a card: it is in the Reference panel. */
    fun mark(w: TappedWord?) { card = null; marked = w }

    fun close() = mark(null)

    /** Where [w] is within the area (its first line, if it breaks across two), or null when it is off screen. */
    fun boundsOf(w: TappedWord): Rect? {
        val block = blocks[w.block] ?: return null
        val layout = block.layout ?: return null
        val offset = (block.place.at ?: return null) - (area.at ?: return null)
        if (w.end > layout.layoutInput.text.length) return null
        return wordRects(layout, w.start, w.end).first().translate(offset)
    }

    /** The word at [pos] of the area; null between lines and beside the text. */
    internal fun wordAt(pos: Offset, slop: Float): TappedWord? {
        val origin = area.at ?: return null
        for (b in blocks.values) {
            val at = b.place.at ?: continue
            val layout = b.layout ?: continue
            val p = pos - (at - origin)
            if (p.y < 0 || p.y > layout.size.height) continue
            val range = wordRange(b.text, layout.getOffsetForPosition(p)) ?: continue
            if (wordRects(layout, range.first, range.last + 1).any { it.inflate(slop).contains(p) }) {
                return TappedWord(b.key, b.text, range.first, range.last + 1)
            }
        }
        return null
    }
}

/** The word's box on each line it stands on. */
private fun wordRects(layout: TextLayoutResult, start: Int, end: Int): List<Rect> =
    (layout.getLineForOffset(start)..layout.getLineForOffset(end - 1)).map { line ->
        val boxes = (maxOf(start, layout.getLineStart(line)) until minOf(end, layout.getLineEnd(line)))
            .map { layout.getBoundingBox(it) }
        Rect(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom })
    }

/** The word around offset [i0] of [t] (letters, with any combining accents), or null. */
internal fun wordRange(t: String, i0: Int): IntRange? {
    fun isW(c: Char) = Character.isLetter(c) || Character.getType(c) == Character.NON_SPACING_MARK.toInt()
    var i = i0.coerceIn(0, t.length)
    if (i >= t.length || !isW(t[i])) { if (i > 0 && isW(t[i - 1])) i-- else return null }
    var a = i; var b = i + 1
    while (a > 0 && isW(t[a - 1])) a--
    while (b < t.length && isW(t[b])) b++
    return a until b
}

private val LocalWordTap = compositionLocalOf<WordTapState?> { null }

/** Spanish text whose words can be tapped inside a [WordTapArea]. [blockKey] tells it from the area's other texts. */
@Composable
fun TapText(text: String, blockKey: Any, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current) {
    val state = LocalWordTap.current ?: return Text(text, modifier, style = style)
    val block = remember(state, blockKey, text) { WordTapState.Block(blockKey, text) }
    DisposableEffect(block) {
        state.blocks[blockKey] = block
        onDispose { if (state.blocks[blockKey] === block) state.blocks.remove(blockKey) }
    }
    val highlight = if (LocalEInk.current) EInkHighlight else MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
    Text(
        text,
        style = style,
        onTextLayout = { block.layout = it },
        modifier = modifier
            .onGloballyPositioned { block.place.set(it) }
            .drawBehind { drawWord(state.marked?.takeIf { it.block == blockKey }, block, highlight) },
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawWord(
    word: TappedWord?, block: WordTapState.Block, color: Color,
) {
    val layout = block.layout ?: return
    if (word == null || word.end > layout.layoutInput.text.length) return
    drawPath(layout.getPathForRange(word.start, word.end), color)
}

/**
 * The part of a screen whose [TapText] words can be tapped.
 *
 * [enabled] is the Settings switch for the card. [referenceOpen] says that the Reference panel is showing: a tap then
 * goes straight to [onReference], with or without the card. [selecting] tells whether text is selected, when a tap
 * only clears the selection. [onReference] gets the word and the reading chosen for it (null if the dictionary has none).
 */
@Composable
fun WordTapArea(
    state: WordTapState,
    dict: Dictionary?,
    enabled: Boolean,
    referenceOpen: Boolean,
    selecting: () -> Boolean,
    onReference: (TappedWord, Gloss?) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    content: @Composable () -> Unit,
) {
    val glosser = remember(dict) { dict?.let { TapGloss(it::lookup) } }
    val look by rememberUpdatedState(glosser)
    val scope = rememberCoroutineScope()
    val isSelecting by rememberUpdatedState(selecting)
    val reference by rememberUpdatedState(onReference)
    val open by rememberUpdatedState(referenceOpen)
    val on by rememberUpdatedState(enabled)

    // Selecting text closes the card; so does closing the panel, for its highlight.
    LaunchedEffect(referenceOpen) { if (!referenceOpen && state.card == null) state.close() }
    if (state.card != null) BackHandler { state.close() }

    Box(
        modifier
            .onGloballyPositioned { state.area.set(it) }
            .pointerInput(state) {
                val slop = 5.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val hadSelection = isSelecting()
                    val up = try {
                        withTimeout(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }
                    } catch (_: PointerEventTimeoutCancellationException) {
                        if (state.card != null) state.close()       // a long press selects the word
                        null
                    } ?: return@awaitEachGesture
                    val was = state.card
                    val hit = if (hadSelection || !(on || open)) null else state.wordAt(down.position, slop)
                    when {
                        open -> if (hit != null) { 
                            up.consume()
                            state.mark(hit)
                            scope.launch {
                                val gloss = withContext(Dispatchers.IO) { look?.gloss(hit.text, hit.start, hit.end) }
                                if (state.marked == hit) reference(hit, gloss)
                            }
                        }
                        hit == null || hit == was -> if (was != null) { up.consume(); state.close() }
                        else -> { up.consume(); state.show(hit) }
                    }
                }
            },
    ) {
        CompositionLocalProvider(LocalWordTap provides state, content = content)
        state.card?.let { w ->
            // As large as the content, never larger: the card must not stretch an area that wraps its text.
            Box(Modifier.matchParentSize()) {
                WordCard(w, state, dict != null, glosser, contentPadding) { gloss -> state.mark(w); reference(w, gloss) }
            }
        }
    }
}

/** Scrolls so that a word just opened in the Reference panel ([panelShare] of the screen) isn't hidden behind it. */
suspend fun LazyListState.keepAbovePanel(word: Rect?, panelShare: Float, density: Density) {
    val panelTop = layoutInfo.viewportSize.height * (1 - panelShare)
    val over = (word ?: return).bottom + with(density) { 48.dp.toPx() } - panelTop
    if (over > 0) animateScrollBy(over)
}

/** A looked-up word: [gloss] is null when the dictionary doesn't have it. */
private class LookedUp(val gloss: Gloss?)

@Composable
private fun WordCard(
    word: TappedWord,
    state: WordTapState,
    hasDictionary: Boolean,
    glosser: TapGloss?,
    padding: PaddingValues,
    onClick: (Gloss?) -> Unit,
) {
    val found = rememberQuery(word, glosser) { word to LookedUp(glosser?.gloss(word.text, word.start, word.end)) }
        ?.takeIf { it.first == word }?.second ?: return
    val gloss = found.gloss
    val colors = MaterialTheme.colorScheme
    Layout(
        content = {
            Surface(
                onClick = { onClick(gloss) },
                shape = RoundedCornerShape(12.dp),
                color = colors.surfaceContainerHigh,
                contentColor = colors.onSurface,
                border = eInkBorder() ?: BorderStroke(1.dp, colors.outlineVariant),
                shadowElevation = shadow(6.dp),
                modifier = Modifier.widthIn(max = 400.dp).semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
                    if (gloss != null) {
                        Text(
                            buildAnnotatedString {
                                withStyle(
                                    MaterialTheme.typography.titleLarge.toSpanStyle()
                                        .copy(fontFamily = ReaderFont, fontWeight = FontWeight.SemiBold),
                                ) { append(gloss.lemma) }
                                append("  ")
                                append(gloss.meaning)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    Text(
                        when {
                            gloss != null -> buildAnnotatedString {
                                val italic = SpanStyle(fontStyle = FontStyle.Italic)
                                if (!gloss.sure) withStyle(italic) { append("possibly ") }
                                gloss.parsings.forEachIndexed { i, p ->
                                    if (i > 0) withStyle(italic) { append(" or ") }
                                    append(p)
                                }
                            }
                            hasDictionary -> buildAnnotatedString { append("No parsing for ${word.word}. Tap to look it up.") }
                            else -> buildAnnotatedString { append("The offline dictionary isn’t installed. Tap to get it.") }
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val edge = 8.dp.roundToPx()
        val gap = 6.dp.roundToPx()
        val card = measurables.first().measure(
            Constraints(maxWidth = (constraints.maxWidth - 2 * edge).coerceAtLeast(0), maxHeight = constraints.maxHeight),
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            // Read while placing, so the card follows the text as it scrolls. A word scrolled away takes its card along.
            val b = state.boundsOf(word) ?: return@layout
            val top = padding.calculateTopPadding().roundToPx()
            val bottom = constraints.maxHeight - padding.calculateBottomPadding().roundToPx()
            if (b.bottom < top || b.top > bottom) return@layout
            val x = (b.center.x - card.width / 2f).roundToInt()
                .coerceIn(edge, (constraints.maxWidth - card.width - edge).coerceAtLeast(edge))
            // Above the word, so that what comes next stays in view; under it where there is no room.
            var y = b.top.roundToInt() - card.height - gap
            val below = b.bottom.roundToInt() + gap
            if (y < top + 4.dp.roundToPx() && below + card.height < bottom) y = below
            card.place(x, y)
        }
    }
}
