package app.spanishreader

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.spanishreader.data.AiSettings
import app.spanishreader.data.CorrectionStore
import app.spanishreader.data.Library
import app.spanishreader.data.LibraryInstaller
import app.spanishreader.data.LibraryManifest
import app.spanishreader.data.ReadingPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface LibraryState {
    data object Loading : LibraryState
    /** No database yet: the setup screen offers the download. */
    data class Missing(val manifest: LibraryManifest?, val error: String?) : LibraryState
    data class Ready(val library: Library, val generation: Int) : LibraryState
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val manifest: LibraryManifest) : UpdateState
    data class AppTooOld(val manifest: LibraryManifest) : UpdateState
    data class Downloading(val progress: Float) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/** Owns the open Library and the install/update flow; survives rotation. */
class LibraryViewModel(app: Application) : AndroidViewModel(app) {

    val prefs = ReadingPrefs(app)
    val ai = AiSettings(app)
    val installer = LibraryInstaller(app) { ai.githubToken }
    val corrections = CorrectionStore(app)

    var state: LibraryState by mutableStateOf(LibraryState.Loading)
        private set
    var update: UpdateState by mutableStateOf(UpdateState.Idle)
        private set

    private var generation = 0
    private var job: Job? = null

    init {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        try {
            installer.cleanUp()
            if (!installer.isInstalled() && installer.hasBundledDb()) installer.installBundled()
            if (installer.isInstalled()) {
                openLibrary()
            } else {
                state = LibraryState.Missing(null, null)
                checkForUpdate()
            }
        } catch (e: Exception) {
            state = LibraryState.Missing(null, e.message ?: e.toString())
        }
    }

    private suspend fun openLibrary() {
        val lib = withContext(Dispatchers.IO) { Library.open(installer.dbFile) }
        state = LibraryState.Ready(lib, ++generation)
    }

    fun checkForUpdate() {
        val url = BuildConfig.LIBRARY_MANIFEST_URL
        if (url.isBlank() || "YOUR_GITHUB_USER" in url) {
            update = UpdateState.Failed("No download address is set (libraryManifestUrl in gradle.properties).")
            return
        }
        if (job?.isActive == true) return
        update = UpdateState.Checking
        job = viewModelScope.launch {
            update = try {
                val m = installer.fetchManifest(url)
                when {
                    m.schemaVersion > BuildConfig.SUPPORTED_SCHEMA -> UpdateState.AppTooOld(m)
                    installer.isInstalled() && m.version <= prefs.installedVersion -> UpdateState.UpToDate
                    else -> UpdateState.Available(m)
                }
            } catch (e: Exception) {
                UpdateState.Failed(e.message ?: e.toString())
            }
        }
    }

    fun download(manifest: LibraryManifest) {
        if (job?.isActive == true) return
        update = UpdateState.Downloading(0f)
        job = viewModelScope.launch {
            try {
                installer.download(manifest) { p ->
                    // Called from IO thread; Compose snapshot state is thread-safe to write.
                    update = UpdateState.Downloading(p)
                }
                // Past this point the swap must finish even if the user cancels.
                withContext(NonCancellable) {
                    (state as? LibraryState.Ready)?.library?.close()
                    state = LibraryState.Loading
                    withContext(Dispatchers.IO) { installer.commit() }
                    prefs.installedVersion = manifest.version
                    openLibrary()
                    update = UpdateState.UpToDate
                }
            } catch (e: CancellationException) {
                installer.cleanUp()
                update = UpdateState.Idle
                throw e
            } catch (e: Exception) {
                installer.cleanUp()
                update = UpdateState.Failed(e.message ?: e.toString())
                if (state is LibraryState.Loading || state is LibraryState.Missing) {
                    if (installer.isInstalled()) openLibrary()
                    else state = LibraryState.Missing(manifest, null)
                }
            }
        }
    }

    fun cancelDownload() {
        job?.cancel()
    }

    override fun onCleared() {
        (state as? LibraryState.Ready)?.library?.close()
    }
}
