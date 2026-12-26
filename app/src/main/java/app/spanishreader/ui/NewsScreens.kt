package app.spanishreader.ui

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.TextToolbarStatus
import app.spanishreader.data.Reading
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spanishreader.LibraryViewModel
import app.spanishreader.data.NEWS_SOURCES
import app.spanishreader.data.NewsArticle
import app.spanishreader.data.NewsSource
import app.spanishreader.data.NewsStore
import app.spanishreader.data.NewsTopic
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
private val DAY_TIME = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)

private fun dayOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()

private fun dayLabel(day: LocalDate): String = when (day) {
    LocalDate.now() -> "Today"
    LocalDate.now().minusDays(1) -> "Yesterday"
    else -> day.format(DAY)
}

private fun sourceOf(a: NewsArticle): NewsSource? = NEWS_SOURCES.firstOrNull { it.id == a.source }

/** The latest articles by day: all, or one topic, from all sources or one. */
@Composable
fun NewsScreen(news: NewsStore, onBack: () -> Unit, onArticle: (NewsArticle) -> Unit) {
    var topic by rememberSaveable { mutableStateOf<NewsTopic?>(null) }
    var only by rememberSaveable { mutableStateOf<String?>(null) }      // a source's id
    var choosing by remember { mutableStateOf(false) }
    LaunchedEffect(news) { news.start() }      // refreshes only if the news is old

    ScreenScaffold(
        title = "News",
        subtitle = if (news.updatedAt > 0) {
            "Updated " + Instant.ofEpochMilli(news.updatedAt).atZone(ZoneId.systemDefault()).format(DAY_TIME)
        } else null,
        onBack = onBack,
        actions = {
            if (news.refreshing) CircularProgressIndicator(Modifier.padding(12.dp), strokeWidth = 2.dp)
            else IconButton(onClick = news::refreshNow) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        },
    ) { padding ->
        val days = remember(news.articles, topic, only) {
            news.articles.filter { (topic == null || topic in it.topics) && (only == null || it.source == only) }.groupBy { dayOf(it.published) }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            item(key = "topics") {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(selected = topic == null, onClick = { topic = null }, label = { Text("All") })
                    NewsTopic.entries.forEach { t ->
                        FilterChip(selected = topic == t, onClick = { topic = t }, label = { Text(t.label) })
                    }
                }
            }
            item(key = "sources") {
                val source = NEWS_SOURCES.firstOrNull { it.id == only }
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        TextButton(onClick = { choosing = true }) {
                            Text(source?.name ?: "All sources")
                            Icon(Icons.Filled.ArrowDropDown, contentDescription = "Choose a source")
                        }
                        DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                            DropdownMenuItem(text = { Text("All sources") }, onClick = { only = null; choosing = false })
                            NEWS_SOURCES.forEach { s ->
                                DropdownMenuItem(text = { Text(s.name) }, onClick = { only = s.id; choosing = false })
                            }
                        }
                    }
                    if (source != null) {
                        Text(
                            source.about,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (news.failed.isNotEmpty() && !news.refreshing) {
                item(key = "failed") {
                    Text(
                        "Couldn't update " + news.failed.joinToString(", ") + ". Check the connection and refresh.",
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (days.isEmpty()) {
                item(key = "none") {
                    Text(
                        if (news.refreshing) "Fetching the news…" else if (topic == null && only == null) "No articles yet." else "No articles here right now.",
                        Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            days.forEach { (day, articles) ->
                item(key = "day|$day") {
                    Text(
                        dayLabel(day),
                        Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                    )
                }
                items(articles, key = { it.link }) { a ->
                    val seen = a.link in news.read
                    ListItem(
                        overlineContent = {
                            // In the order of the filters, without the one being shown.
                            val topics = NewsTopic.entries.filter { it in a.topics && it != topic }.map { it.label }
                            Text((listOf(sourceOf(a)?.name.orEmpty()) + topics).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        headlineContent = {
                            Text(
                                a.title, fontFamily = ReaderFont,
                                fontWeight = if (seen) FontWeight.Normal else FontWeight.SemiBold,
                                color = if (seen) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            )
                        },
                        supportingContent = {
                            if (a.summary.isNotEmpty()) {
                                Text(a.summary, fontFamily = ReaderFont, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        },
                        modifier = Modifier.clickable { onArticle(a) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

/** One article, read like a chapter: same type, Reference panel and selection tools. */
@Composable
fun NewsArticleScreen(vm: LibraryViewModel, link: String, onBack: () -> Unit, onOpenSettings: () -> Unit) {
    // Held for as long as the screen is open: a refresh may drop the article from the store.
    var held by remember(link) { mutableStateOf<NewsArticle?>(null) }
    val stored = vm.news.article(link)
    LaunchedEffect(stored) { if (held == null) held = stored }
    LaunchedEffect(link) { vm.news.markRead(link) }
    val article = held ?: stored

    val prefs = vm.prefs
    var fontSize by remember { mutableFloatStateOf(prefs.fontSize) }
    var aiTarget by remember { mutableStateOf<AiTarget?>(null) }
    var reference by rememberSaveable { mutableStateOf<String?>(null) }   // as in ReaderScreen
    val taps = remember { WordTapState() }
    var here by remember { mutableStateOf<Reading?>(null) }
    fun refer(text: String?, reading: Reading? = null) { reference = text; here = reading }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var ankiWord by remember { mutableStateOf<AnkiWordTarget?>(null) }
    val snack = remember { SnackbarHostState() }
    val source = article?.let(::sourceOf)

    ScreenScaffold(
        title = source?.name ?: "News",
        onBack = onBack,
        snackbarHost = { SnackbarHost(snack) },
        actions = {
            IconButton(onClick = { taps.close(); refer(if (reference == null) "" else null) }) {
                Icon(bookVector, contentDescription = "Reference: dictionary and parsing")
            }
            TextButton(onClick = { fontSize = (fontSize - 2f).coerceAtLeast(12f); prefs.fontSize = fontSize }) {
                Text("A−", fontSize = 14.sp)
            }
            TextButton(onClick = { fontSize = (fontSize + 2f).coerceAtMost(40f); prefs.fontSize = fontSize }) {
                Text("A+", fontSize = 18.sp)
            }
        },
    ) { padding ->
        if (article == null) {
            Text("This article is no longer on the phone.", Modifier.padding(padding).padding(16.dp))
            return@ScreenScaffold
        }
        val paragraphs = article.paragraphs
        val listState = rememberLazyListState()
        val cited = listOf(article.author, article.title, source?.name.orEmpty()).filter { it.isNotEmpty() }.joinToString(", ")
        fun context(text: String) = contextAround(paragraphs, text, (listState.firstVisibleItemIndex - 1).coerceAtLeast(0))

        fun tell(msg: String) { scope.launch { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(msg) } }
        fun toAnki(text: String) {
            if (!text.all { it.isLetter() }) return tell("Select one word for Anki.")
            // Item 0 is the headline, so paragraph i is item i + 1.
            val visible = listState.layoutInfo.visibleItemsInfo.map { it.index - 1 }.filter { it in paragraphs.indices }
            ankiWord = AnkiWordTarget(
                word = text,
                places = placesOf(text, paragraphs, visible).map { (_, at) -> AnkiWordTarget.Place(at, article.link) },
                workKey = "news",
                workTitle = "News",
                source = cited,
            )
        }

        val view = LocalView.current
        val toolbar = remember(view, article) {
            ReaderTextToolbar(
                view,
                onLookup = { text -> taps.close(); refer(text) },
                onAiAction = { action, text -> aiTarget = AiTarget(action, text, context(text), cited) },
                onAnki = ::toAnki,
            )
        }
        val panelSpace = if (reference != null) (LocalConfiguration.current.screenHeightDp * prefs.referenceHeight).dp else 0.dp
        Box(Modifier.fillMaxSize()) {
            WordTapArea(
                state = taps,
                dict = vm.dictionary,
                enabled = prefs.tapWords,
                referenceOpen = reference != null,
                selecting = { toolbar.status == TextToolbarStatus.Shown },
                onReference = { w, gloss ->
                    refer(w.word, gloss?.reading)
                    scope.launch { listState.keepAbovePanel(taps.boundsOf(w), prefs.referenceHeight, density) }
                },
                contentPadding = padding,
            ) { CompositionLocalProvider(LocalTextToolbar provides toolbar) {
                SelectionContainer {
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
                        item(key = "head") { ArticleHead(article, fontSize) }
                        items(paragraphs, key = { it.n }) { p ->
                            if (p.isHeading) Subheading(p, fontSize) else ProseBlock(p, fontSize)
                        }
                        item(key = "credit") { ArticleCredit(article, source) }
                    }
                }
            } }
            reference?.let { text ->
                Box(Modifier.padding(top = padding.calculateTopPadding())) {
                    ReferencePanel(
                        query = text,
                        vm = vm,
                        here = here,
                        onQuery = { taps.close(); refer(it) },
                        onAskAi = { action -> aiTarget = AiTarget(action, text, context(text), cited) },
                        onDismiss = { refer(null) },
                        onAnki = ::toAnki,
                    )
                }
            }
        }

        ankiWord?.let { target -> AnkiWordSheet(target, vm, onDismiss = { ankiWord = null }, onMessage = ::tell) }

        aiTarget?.let { target ->
            AiSheet(
                target = target,
                vm = vm,
                onDismiss = { aiTarget = null },
                onOpenSettings = { aiTarget = null; onOpenSettings() },
            )
        }
    }
}

@Composable
private fun ArticleHead(a: NewsArticle, fontSize: Float) {
    Column(Modifier.padding(bottom = 16.dp)) {
        TapText(
            a.title,
            blockKey = "title",
            style = LocalTextStyle.current.copy(
                fontFamily = ReaderFont,
                fontSize = (fontSize * 1.3f).sp,
                lineHeight = (fontSize * 1.65f).sp,
                fontWeight = FontWeight.SemiBold,
            ),
        )
        Text(
            listOf(a.author, dayLabel(dayOf(a.published))).filter { it.isNotEmpty() }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/** Where the article comes from, its license, and the way to the original page. */
@Composable
private fun ArticleCredit(a: NewsArticle, source: NewsSource?) {
    val uri = LocalUriHandler.current
    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        Text(
            "Published by ${source?.name.orEmpty()} (${source?.license.orEmpty()}). Text only; pictures are on the original page.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // openUri throws when no app can open a web page.
        OutlinedButton(onClick = { runCatching { uri.openUri(a.link) } }) { Text("Open the original") }
    }
}
