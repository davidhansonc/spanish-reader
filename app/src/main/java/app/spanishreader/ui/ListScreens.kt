package app.spanishreader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Clear
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import app.spanishreader.data.Bookmark
import app.spanishreader.data.BookmarkStore
import app.spanishreader.data.Library
import app.spanishreader.data.NewsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.spanishreader.data.ReadingPrefs
import app.spanishreader.data.Work

@Composable
fun AuthorsScreen(
    library: Library,
    prefs: ReadingPrefs,
    onAuthor: (Long) -> Unit,
    news: NewsStore,
    onNews: () -> Unit,
    onLearners: () -> Unit,
    onWork: (Work) -> Unit,
    onContinue: (Long) -> Unit,
    bookmarks: BookmarkStore,
    onBookmark: (chapterId: Long, n: Int) -> Unit,
    onReference: () -> Unit,
    onAbout: () -> Unit,
    onSettings: () -> Unit,
) {
    val authors = rememberQuery(library) { library.authors() }
    val learnerCount = rememberQuery(library) { library.learnerWorks().size } ?: 0
    // Titles are searched too: anonymous books (Lazarillo) sit under "Anónimo",
    // which nobody would think to type.
    val allWorks = rememberQuery(library) { library.allWorks() }.orEmpty()
    val lastRead = remember { prefs.lastRead() }
    val continueId = rememberQuery(library, lastRead) {
        lastRead?.let { library.findChapter(it.workKey, it.chapterRef) }
    }
    var filter by rememberSaveable { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var allMarks by rememberSaveable { mutableStateOf(false) }

    fun openMark(b: Bookmark) = scope.launch {
        val id = withContext(Dispatchers.IO) { library.findChapter(b.workKey, b.chapterRef) }
        if (id != null) onBookmark(id, b.n)
        else { snack.currentSnackbarData?.dismiss(); snack.showSnackbar("That place isn't in this version of the library.") }
    }
    fun removeMark(b: Bookmark) {
        val i = bookmarks.remove(b)
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            if (snack.showSnackbar("Removed ${b.label}", "Undo", duration = SnackbarDuration.Short) ==
                SnackbarResult.ActionPerformed
            ) bookmarks.add(b, i)
        }
    }

    ScreenScaffold(
        title = "Spanish Reader",
        snackbarHost = { SnackbarHost(snack) },
        actions = {
            IconButton(onClick = onReference) { Icon(bookVector, contentDescription = "Reference: dictionaries and thesauruses") }
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = "Settings") }
            IconButton(onClick = onAbout) { Icon(Icons.Filled.Info, contentDescription = "About") }
        },
    ) { padding ->
        if (authors == null) return@ScreenScaffold Loading(padding)
        val folded = foldForSearch(filter.trim())
        val shown = if (folded.isEmpty()) authors else authors.filter {
            folded in foldForSearch(it.name)
        }
        val shownWorks = if (folded.isEmpty()) emptyList() else allWorks.filter {
            folded in foldForSearch(it.title) || (it.subtitle?.let { st -> folded in foldForSearch(st) } ?: false)
        }
        // The search box sits above the list, not inside it: as a list item it was
        // rebuilt whenever the list above it changed, which dropped focus and the keyboard.
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            OutlinedTextField(
                value = filter,
                onValueChange = { filter = it },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (filter.isNotEmpty()) {
                        IconButton(onClick = { filter = "" }) {
                            Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                        }
                    }
                },
                placeholder = { Hint("Search authors and titles") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = padding.calculateBottomPadding()),
            ) {
                if (continueId != null && lastRead != null && filter.isEmpty()) {
                    item(key = "continue") {
                        Card(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .clickable { onContinue(continueId) },
                            border = eInkBorder(),
                        ) {
                            ListItem(
                                overlineContent = { Text("Continue reading") },
                                headlineContent = { Text(lastRead.label, fontFamily = ReaderFont) },
                            )
                        }
                    }
                }
                val marks = bookmarks.all
                if (marks.isNotEmpty() && filter.isEmpty()) {
                    item(key = "bm-head") {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(bookmarkVector(true), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                "Bookmarks",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 8.dp).weight(1f),
                            )
                            if (marks.size > BOOKMARKS_SHOWN) {
                                TextButton(onClick = { allMarks = !allMarks }) {
                                    Text(if (allMarks) "Show fewer" else "Show all ${marks.size}")
                                }
                            }
                        }
                    }
                    items(
                        if (allMarks) marks else marks.take(BOOKMARKS_SHOWN),
                        key = { "bm|${it.workKey}|${it.chapterRef}|${it.n}" },
                    ) { b ->
                        ListItem(
                            headlineContent = { Text(b.label, fontFamily = ReaderFont) },
                            supportingContent = { if (b.author.isNotEmpty()) Text(b.author, fontFamily = ReaderFont) },
                            trailingContent = {
                                IconButton(onClick = { removeMark(b) }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Remove bookmark")
                                }
                            },
                            modifier = Modifier.clickable { openMark(b) },
                        )
                    }
                    item(key = "bm-end") { HorizontalDivider(Modifier.padding(top = 4.dp)) }
                }
                if (filter.isEmpty()) {
                    item(key = "news") {
                        val unread = news.articles.count { it.link !in news.read }
                        ListItem(
                            headlineContent = { Text("News") },
                            supportingContent = {
                                Text("Articles in Spanish, updated daily" + if (unread > 0) " · $unread unread" else "")
                            },
                            modifier = Modifier.clickable { onNews() },
                        )
                        HorizontalDivider()
                    }
                    item(key = "reference") {
                        ListItem(
                            headlineContent = { Text("Reference") },
                            supportingContent = { Text("Dictionaries and thesauruses") },
                            modifier = Modifier.clickable { onReference() },
                        )
                        HorizontalDivider()
                    }
                }
                if (learnerCount > 0 && filter.isEmpty()) {
                    item(key = "learners") {
                        ListItem(
                            headlineContent = { Text("Learners") },
                            supportingContent = {
                                Text("Graded readers and school editions · " +
                                    if (learnerCount == 1) "1 book" else "$learnerCount books")
                            },
                            modifier = Modifier.clickable { onLearners() },
                        )
                        HorizontalDivider()
                    }
                }
                items(shown, key = { "a${it.id}" }) { a ->
                    ListItem(
                        headlineContent = { Text(a.name, fontFamily = ReaderFont) },
                        supportingContent = {
                            val n = if (a.workCount == 1) "1 work" else "${a.workCount} works"
                            Text(listOfNotNull(a.years, n).joinToString(" · "))
                        },
                        modifier = Modifier.clickable { onAuthor(a.id) },
                    )
                    HorizontalDivider()
                }
                if (shownWorks.isNotEmpty()) {
                    item(key = "titles") {
                        Text(
                            "Titles",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                        )
                    }
                    items(shownWorks, key = { "w${it.id}" }) { w ->
                        ListItem(
                            headlineContent = { Text(w.displayTitle, fontFamily = ReaderFont) },
                            supportingContent = {
                                Text(listOfNotNull(w.authorName, if (w.collection == "learners") "Learners" else null)
                                    .joinToString(" · "))
                            },
                            modifier = Modifier.clickable { onWork(w) },
                        )
                        HorizontalDivider()
                    }
                }
                if (folded.isNotEmpty() && shown.isEmpty() && shownWorks.isEmpty()) {
                    item(key = "none") {
                        Text("No authors or titles match", Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Bookmarks listed on the home screen before "Show all". */
private const val BOOKMARKS_SHOWN = 3

@Composable
fun WorksScreen(library: Library, authorId: Long, onBack: () -> Unit, onWork: (Work) -> Unit) {
    val author = rememberQuery(library, authorId) { library.author(authorId) }
    val works = rememberQuery(library, authorId) { library.works(authorId) }

    ScreenScaffold(
        title = author?.name ?: "",
        subtitle = author?.years,
        onBack = onBack,
    ) { padding ->
        if (works == null) return@ScreenScaffold Loading(padding)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            items(works, key = { it.id }) { w ->
                ListItem(
                    headlineContent = { Text(w.displayTitle, fontFamily = ReaderFont) },
                    supportingContent = {
                        val parts = listOfNotNull(
                            w.subtitle,
                            if (w.chapterCount > 1) "${w.chapterCount} chapters" else null,
                        )
                        if (parts.isNotEmpty()) Text(parts.joinToString(" · "))
                    },
                    modifier = Modifier.clickable { onWork(w) },
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
fun ChaptersScreen(library: Library, workId: Long, onBack: () -> Unit, onChapter: (Long) -> Unit) {
    val work = rememberQuery(library, workId) { library.work(workId) }
    val chapters = rememberQuery(library, workId) { library.chapters(workId) }

    ScreenScaffold(
        title = work?.displayTitle ?: "",
        onBack = onBack,
    ) { padding ->
        if (chapters == null) return@ScreenScaffold Loading(padding)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            items(chapters, key = { it.id }) { b ->
                ListItem(
                    overlineContent = b.part?.let { { Text(it) } },
                    headlineContent = { Text(b.label) },
                    supportingContent = b.title?.let { { Text(it, maxLines = 2) } },
                    trailingContent = {
                        Text("${b.paragraphCount}", style = MaterialTheme.typography.labelMedium)
                    },
                    modifier = Modifier.clickable { onChapter(b.id) },
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
fun LearnersScreen(library: Library, onBack: () -> Unit, onWork: (Work) -> Unit) {
    val works = rememberQuery(library) { library.learnerWorks() }

    ScreenScaffold(title = "Learners", subtitle = "Graded readers and school editions", onBack = onBack) { padding ->
        if (works == null) return@ScreenScaffold Loading(padding)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            items(works, key = { it.id }) { w ->
                ListItem(
                    headlineContent = { Text(w.displayTitle, fontFamily = ReaderFont) },
                    supportingContent = { Text(listOfNotNull(w.authorName, w.subtitle).joinToString(" · ")) },
                    modifier = Modifier.clickable { onWork(w) },
                )
                HorizontalDivider()
            }
        }
    }
}
