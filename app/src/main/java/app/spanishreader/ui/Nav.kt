package app.spanishreader.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.spanishreader.LibraryViewModel
import app.spanishreader.data.Library

/** Authors (or Learners) -> Works -> Chapters -> Reader. Works with a single chapter skip the Chapters list. */
@Composable
fun AppNav(library: Library, vm: LibraryViewModel) {
    val nav = rememberNavController()
    val idArg = { name: String -> listOf(navArgument(name) { type = NavType.LongType }) }

    NavHost(nav, startDestination = "authors") {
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
                ai = vm.ai,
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
}
