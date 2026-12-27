package app.spanishreader.ui

import android.app.Activity
import android.widget.Toast
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.activity.compose.BackHandler
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.spanishreader.LibraryViewModel
import app.spanishreader.data.Library
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Authors (or Learners) -> Works -> Chapters -> Reader. Works with a single chapter skip the Chapters list. */
@Composable
fun AppNav(library: Library, vm: LibraryViewModel) {
    val nav = rememberNavController()
    val idArg = { name: String -> listOf(navArgument(name) { type = NavType.LongType }) }

    // The reference on an Anki card opens its place here; Back then returns to Anki.
    val context = LocalContext.current
    var fromLink by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(vm.link) {
        val link = vm.link ?: return@LaunchedEffect
        val id = withContext(Dispatchers.IO) { library.findChapter(link.workKey, link.chapterRef) }
        if (id == null) {
            Toast.makeText(context, "That place isn't in this version of the library.", Toast.LENGTH_LONG).show()
        } else {
            nav.navigate("reader/$id?n=${link.n}")
            fromLink = true
        }
        vm.link = null
    }

    // Screens fade into each other, except in e-ink mode.
    val eInk = LocalEInk.current
    NavHost(
        nav,
        startDestination = "authors",
        enterTransition = { if (eInk) EnterTransition.None else fadeIn(tween(700)) },
        exitTransition = { if (eInk) ExitTransition.None else fadeOut(tween(700)) },
    ) {
        composable("authors") {
            AuthorsScreen(
                library = library,
                prefs = vm.prefs,
                onAuthor = { nav.navigate("works/$it") },
                news = vm.news,
                onNews = { nav.navigate("news") },
                onLearners = { nav.navigate("learners") },
                onWork = { work ->
                    if (work.chapterCount == 1) nav.navigate("reader/${work.firstChapterId}")
                    else nav.navigate("chapters/${work.id}")
                },
                onContinue = { nav.navigate("reader/$it") },
                bookmarks = vm.bookmarks,
                onBookmark = { id, n -> nav.navigate("reader/$id?n=$n") },
                onReference = { nav.navigate("reference") },
                onAbout = { nav.navigate("about") },
                onSettings = { nav.navigate("settings") },
            )
        }
        composable("works/{authorId}", idArg("authorId")) { entry ->
            WorksScreen(
                library = library,
                authorId = entry.arguments!!.getLong("authorId"),
                onBack = { nav.popBackStack() },
                onWork = { work ->
                    if (work.chapterCount == 1) nav.navigate("reader/${work.firstChapterId}")
                    else nav.navigate("chapters/${work.id}")
                },
            )
        }
        composable("learners") {
            LearnersScreen(
                library = library,
                onBack = { nav.popBackStack() },
                onWork = { work ->
                    if (work.chapterCount == 1) nav.navigate("reader/${work.firstChapterId}")
                    else nav.navigate("chapters/${work.id}")
                },
            )
        }
        composable("chapters/{workId}", idArg("workId")) { entry ->
            ChaptersScreen(
                library = library,
                workId = entry.arguments!!.getLong("workId"),
                onBack = { nav.popBackStack() },
                onChapter = { nav.navigate("reader/$it") },
            )
        }
        composable(
            "reader/{chapterId}?n={n}",
            idArg("chapterId") + navArgument("n") { type = NavType.IntType; defaultValue = 0 },
        ) { entry ->
            ReaderScreen(
                library = library,
                prefs = vm.prefs,
                vm = vm,
                chapterId = entry.arguments!!.getLong("chapterId"),
                jumpN = entry.arguments!!.getInt("n"),
                onBack = { nav.popBackStack() },
                onOpenSettings = { nav.navigate("settings") },
                onGoToChapter = { id ->
                    // Replace the current reader rather than stacking chapters.
                    nav.navigate("reader/$id") {
                        popUpTo("reader/{chapterId}?n={n}") { inclusive = true }
                    }
                },
            )
        }
        composable("news") {
            NewsScreen(
                news = vm.news,
                onBack = { nav.popBackStack() },
                onArticle = { nav.navigate("article/${Uri.encode(it.link)}") },
            )
        }
        composable("article/{link}") { entry ->
            NewsArticleScreen(
                vm = vm,
                link = entry.arguments!!.getString("link")!!,
                onBack = { nav.popBackStack() },
                onOpenSettings = { nav.navigate("settings") },
            )
        }
        composable("settings") {
            // A token may have been added or restored: try the bookmarks sync now.
            DisposableEffect(Unit) { onDispose { vm.bookmarks.syncSoon() } }
            SettingsScreen(
                ai = vm.ai,
                backup = vm.keysBackup,
                prefs = vm.prefs,
                bookmarkSyncError = vm.bookmarks.syncError,
                onBack = { nav.popBackStack() },
            )
        }
        composable("reference") {
            ReferenceScreen(vm = vm, onBack = { nav.popBackStack() })
        }
        composable("about") {
            AboutScreen(library = library, vm = vm, onBack = { nav.popBackStack() })
        }
    }
    BackHandler(enabled = fromLink) {
        fromLink = false
        (context as? Activity)?.moveTaskToBack(true)
    }
}
