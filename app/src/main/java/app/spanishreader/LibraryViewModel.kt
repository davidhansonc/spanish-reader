package app.spanishreader

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.spanishreader.data.AiSettings
import app.spanishreader.data.AnkiPrefs
import app.spanishreader.data.BookmarkStore
import app.spanishreader.data.Dictionary
import app.spanishreader.data.KeysBackup
import app.spanishreader.data.Library
import app.spanishreader.data.LibraryInstaller
import app.spanishreader.data.LibraryManifest
import app.spanishreader.data.PlaceLink
import app.spanishreader.data.NewsStore
import app.spanishreader.data.ReadingPrefs
import app.spanishreader.data.Vocab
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
    val keysBackup = KeysBackup(app, ai)
    val bookmarks = BookmarkStore(app, ai)
    val ankiPrefs = AnkiPrefs(app)

    /** The word list for Anki cards, read from the app's assets the first time (takes a moment: call it off the main thread). */
    fun vocab(): Vocab = vocabulary
    private val vocabulary by lazy { app.assets.open(Vocab.ASSET).bufferedReader().use(Vocab::read) }

    /** A place to open, from the reference on an Anki card; null once opened. */
    var link: PlaceLink? by mutableStateOf(null)
    val news = NewsStore.get(app)

    var state: LibraryState by mutableStateOf(LibraryState.Loading)
        private set
    var update: UpdateState by mutableStateOf(UpdateState.Idle)
        private set

    private var generation = 0
    private var job: Job? = null

    // Offline dictionary (see below). Declared before init, which opens it.
    val dictInstaller = LibraryInstaller(app, Dictionary.DB_NAME) { ai.githubToken }

    var dictionary: Dictionary? by mutableStateOf(null)
        private set
    var dictUpdate: UpdateState by mutableStateOf(UpdateState.Idle)
        private set
    private var dictJob: Job? = null

    init {
        viewModelScope.launch { load() }
        viewModelScope.launch { openDictionary() }
        news.start()
        NewsStore.scheduleDaily(app)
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

    // ---------------------------------------------------------- offline dictionary
    // dictionary.db is published beside the library, in the same release, with
    // its own manifest (dictionary-manifest.json). It is optional: the reader
    // works without it, and Look up offers the download.

    private suspend fun openDictionary() {
        try {
            dictInstaller.cleanUp()
            if (!dictInstaller.isInstalled() && dictInstaller.hasBundledDb()) dictInstaller.installBundled()
            if (dictInstaller.isInstalled()) {
                dictionary = withContext(Dispatchers.IO) { Dictionary.open(dictInstaller.dbFile) }
            }
        } catch (e: Exception) {
            dictUpdate = UpdateState.Failed(e.message ?: e.toString())
        }
    }

    fun checkDictionary() {
        val libraryUrl = BuildConfig.LIBRARY_MANIFEST_URL
        if (libraryUrl.isBlank() || "YOUR_GITHUB_USER" in libraryUrl) {
            dictUpdate = UpdateState.Failed("No download address is set (libraryManifestUrl in gradle.properties).")
            return
        }
        val url = libraryUrl.substringBeforeLast('/') + "/dictionary-manifest.json"
        if (dictJob?.isActive == true) return
        dictUpdate = UpdateState.Checking
        dictJob = viewModelScope.launch {
            dictUpdate = try {
                val m = dictInstaller.fetchManifest(url)
                when {
                    m.schemaVersion > Dictionary.SUPPORTED_SCHEMA -> UpdateState.AppTooOld(m)
                    dictionary != null && m.version <= prefs.dictionaryVersion -> UpdateState.UpToDate
                    else -> UpdateState.Available(m)
                }
            } catch (e: Exception) {
                UpdateState.Failed(e.message ?: e.toString())
            }
        }
    }

    fun downloadDictionary(manifest: LibraryManifest) {
        if (dictJob?.isActive == true) return
        dictUpdate = UpdateState.Downloading(0f)
        dictJob = viewModelScope.launch {
            try {
                dictInstaller.download(manifest) { p -> dictUpdate = UpdateState.Downloading(p) }
                withContext(NonCancellable) {
                    val old = dictionary
                    dictionary = null
                    old?.close()
                    withContext(Dispatchers.IO) { dictInstaller.commit() }
                    prefs.dictionaryVersion = manifest.version
                    dictionary = withContext(Dispatchers.IO) { Dictionary.open(dictInstaller.dbFile) }
                    dictUpdate = UpdateState.UpToDate
                }
            } catch (e: CancellationException) {
                dictInstaller.cleanUp()
                dictUpdate = UpdateState.Idle
                throw e
            } catch (e: Exception) {
                dictInstaller.cleanUp()
                dictUpdate = UpdateState.Failed(e.message ?: e.toString())
                if (dictionary == null && dictInstaller.isInstalled()) openDictionary()
            }
        }
    }

    fun cancelDictionaryDownload() {
        dictJob?.cancel()
    }

    override fun onCleared() {
        (state as? LibraryState.Ready)?.library?.close()
        dictionary?.close()
    }
}
