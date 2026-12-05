package app.spanishreader.ui

import androidx.compose.runtime.Composable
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
                onLearners = { nav.navigate("learners") },
                onContinue = { nav.navigate("reader/$it") },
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
        composable("reader/{chapterId}", idArg("chapterId")) { entry ->
            ReaderScreen(
                library = library,
                prefs = vm.prefs,
                ai = vm.ai,
                corrections = vm.corrections,
                chapterId = entry.arguments!!.getLong("chapterId"),
                onBack = { nav.popBackStack() },
                onOpenSettings = { nav.navigate("settings") },
                onGoToChapter = { id ->
                    // Replace the current reader rather than stacking chapters.
                    nav.navigate("reader/$id") {
                        popUpTo("reader/{chapterId}") { inclusive = true }
                    }
                },
            )
        }
        composable("settings") {
            SettingsScreen(
                ai = vm.ai,
                correctionCount = vm.corrections.all.size,
                onCorrections = { nav.navigate("corrections") },
                onBack = { nav.popBackStack() },
            )
        }
        composable("corrections") {
            CorrectionsScreen(library = library, store = vm.corrections, onBack = { nav.popBackStack() })
        }
        composable("about") {
            AboutScreen(library = library, vm = vm, onBack = { nav.popBackStack() })
        }
    }
}
