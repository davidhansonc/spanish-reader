package app.spanishreader

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.spanishreader.data.PlaceLink
import app.spanishreader.ui.AppNav
import app.spanishreader.ui.SpanishReaderTheme
import app.spanishreader.ui.SetupScreen

class MainActivity : ComponentActivity() {
    private val vm: LibraryViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openLink(intent)
        setContent {
            SpanishReaderTheme {
                Surface(Modifier.fillMaxSize()) {
                    when (val s = vm.state) {
                        LibraryState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                            CircularProgressIndicator()
                        }
                        is LibraryState.Missing -> SetupScreen(vm, s.error)
                        // A new generation (library updated) restarts navigation,
                        // since row ids in the old back stack are no longer valid.
                        is LibraryState.Ready -> key(s.generation) { AppNav(s.library, vm) }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openLink(intent)
    }

    /** spanishreader://open?...: the reference on an Anki card (see AppNav). */
    private fun openLink(intent: Intent) {
        // Reopened from Recents, the app gets its last intent again.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        intent.data?.let { PlaceLink.parse(it.toString()) }?.let { vm.link = it }
    }
}
