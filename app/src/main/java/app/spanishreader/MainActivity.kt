package app.spanishreader

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import app.spanishreader.data.PlaceLink
import app.spanishreader.ui.AppNav
import app.spanishreader.ui.Busy
import app.spanishreader.ui.EInkMotion
import app.spanishreader.ui.SpanishReaderTheme
import app.spanishreader.ui.SetupScreen

class MainActivity : ComponentActivity() {
    private val vm: LibraryViewModel by viewModels()

    @OptIn(ExperimentalComposeUiApi::class)      // createLifecycleAwareWindowRecomposer
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openLink(intent)
        // Animations stop in e-ink mode, in menus and sheets too.
        val motion = AndroidUiDispatcher.Main + EInkMotion(this) { vm.prefs.eInk }
        setContent(window.decorView.createLifecycleAwareWindowRecomposer(motion, lifecycle)) {
            val eInk = vm.prefs.eInk
            LaunchedEffect(eInk) {
                // Dark icons in the system bars, even when the phone is in dark mode.
                if (eInk) {
                    val white = SystemBarStyle.light(Color.WHITE, Color.WHITE)
                    enableEdgeToEdge(white, white)
                } else {
                    enableEdgeToEdge()
                }
            }
            SpanishReaderTheme(eInk) {
                Surface(Modifier.fillMaxSize()) {
                    when (val s = vm.state) {
                        LibraryState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                            Busy()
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
