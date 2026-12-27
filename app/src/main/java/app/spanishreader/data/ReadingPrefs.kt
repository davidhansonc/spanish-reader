package app.spanishreader.data

import android.content.Context
import androidx.compose.runtime.mutableStateOf

/** Reading position, last chapter read, and display settings. Keyed by work key + chapter ref + paragraph number, never row ids. */
class ReadingPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE)

    var fontSize: Float
        get() = prefs.getFloat("font_size", 20f)
        set(v) = prefs.edit().putFloat("font_size", v.coerceIn(12f, 40f)).apply()

    var installedVersion: Long
        get() = prefs.getLong("installed_version", 0L)
        set(v) = prefs.edit().putLong("installed_version", v).apply()

    /** Version of the installed offline dictionary (dictionary-manifest.json "version"). */
    var dictionaryVersion: Long
        get() = prefs.getLong("dictionary_version", 0L)
        set(v) = prefs.edit().putLong("dictionary_version", v).apply()

    /** The Reference panel's height, as a share of the screen (dragged by its handle). */
    var referenceHeight: Float
        get() = prefs.getFloat("reference_height", 0.45f)
        set(v) = prefs.edit().putFloat("reference_height", v.coerceIn(0.25f, 1f)).apply()

    /** The Reference tab last used (a ReferenceTab name). */
    var referenceTab: String
        get() = prefs.getString("reference_tab", "") ?: ""
        set(v) = prefs.edit().putString("reference_tab", v).apply()

    /** Tap a word in the text for a card with its meaning and parsing. */
    var tapWords: Boolean
        get() = prefs.getBoolean("tap_words", true)
        set(v) = prefs.edit().putBoolean("tap_words", v).apply()

    /** What suits this device only: left out of Android's backups (res/xml), so it doesn't follow to another. */
    private val device = context.getSharedPreferences("device", Context.MODE_PRIVATE)

    /** The black and white look for e-ink screens (ui/EInk.kt). Kept as state, so the whole app changes at once. */
    private val eInkState = mutableStateOf(device.getBoolean("e_ink", false))
    var eInk: Boolean
        get() = eInkState.value
        set(v) { eInkState.value = v; device.edit().putBoolean("e_ink", v).apply() }

    data class Position(val n: Int)
    data class LastRead(val workKey: String, val chapterRef: String?, val label: String)

    fun savePosition(workKey: String, chapterRef: String?, n: Int) {
        prefs.edit().putInt(posKey(workKey, chapterRef), n).apply()
    }

    fun position(workKey: String, chapterRef: String?): Position? {
        val n = prefs.getInt(posKey(workKey, chapterRef), 0)
        return if (n > 0) Position(n) else null
    }

    fun saveLastRead(workKey: String, chapterRef: String?, label: String) {
        prefs.edit()
            .putString("last_work", workKey)
            .putString("last_chapter", chapterRef ?: "")
            .putString("last_label", label)
            .apply()
    }

    fun lastRead(): LastRead? {
        val key = prefs.getString("last_work", null) ?: return null
        val ref = prefs.getString("last_chapter", "")?.takeIf { it.isNotEmpty() }
        return LastRead(key, ref, prefs.getString("last_label", "") ?: "")
    }

    private fun posKey(workKey: String, chapterRef: String?) = "pos|$workKey|${chapterRef ?: ""}"
}
