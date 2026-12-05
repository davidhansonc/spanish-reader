package app.spanishreader.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.UUID

enum class CorrectionKind(val label: String, val hint: String) {
    TYPO("Typo", "wrong letter, accent or punctuation"),
    MISSING("Missing text", "a dropped word or line"),
    FORMATTING("Formatting", "stray markup, numbers or spacing"),
    READING("Reading", "a deliberate departure from the printed edition"),
}

/**
 * One fix to the library text, kept as a patch on top of spanish.db.
 * Keyed like reading positions (work key + chapter ref + paragraph number), never row ids.
 * The anchor is the original string itself plus which occurrence it is in the paragraph,
 * so a fix survives library rebuilds as long as that paragraph's wording is unchanged.
 */
data class Correction(
    val id: String,
    val workKey: String,
    val chapterRef: String?,
    val n: Int,                // paragraph number within the chapter
    val original: String,
    val corrected: String,
    val occurrence: Int,
    val kind: CorrectionKind,
    val note: String?,
    val source: String,        // "gutenberg", ...
    val label: String,         // display only, e.g. "Don Quijote · Capítulo I"
    val createdAt: Long,
) {
    /** Full citation within the work, e.g. "12 ¶5". */
    val citation: String get() = listOfNotNull(chapterRef, "¶$n").joinToString(" ")

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("work_key", workKey)
        .put("chapter_ref", chapterRef ?: JSONObject.NULL)
        .put("n", n)
        .put("original", original)
        .put("corrected", corrected)
        .put("occurrence", occurrence)
        .put("kind", kind.name.lowercase())
        .put("note", note ?: JSONObject.NULL)
        .put("source", source)
        .put("label", label)
        .put("created_at", createdAt)

    companion object {
        fun fromJson(j: JSONObject) = Correction(
            id = j.getString("id"),
            workKey = j.getString("work_key"),
            chapterRef = j.optStringOrNull("chapter_ref"),
            n = j.getInt("n"),
            original = j.getString("original"),
            corrected = j.getString("corrected"),
            occurrence = j.optInt("occurrence", 0),
            kind = runCatching { CorrectionKind.valueOf(j.getString("kind").uppercase()) }
                .getOrDefault(CorrectionKind.TYPO),
            note = j.optStringOrNull("note"),
            source = j.optString("source", ""),
            label = j.optString("label", ""),
            createdAt = j.optLong("created_at", 0L),
        )
    }
}

enum class PatchState {
    /** Applied on top of the library text. */
    APPLIED,
    /** The library already reads the corrected text (fixed upstream or built into spanish.db). */
    BUILT_IN,
    /** The original text is no longer in that paragraph; needs review. */
    STALE,
}

/** Where one correction landed in the patched text. */
data class FixSpan(val range: IntRange, val id: String)

/** A paragraph's text after corrections, with the corrected ranges for highlighting and tapping. */
data class Patched(val text: String, val spans: List<FixSpan>, val states: Map<String, PatchState>)

object Patcher {
    fun nfc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC)

    /** Line breaks (verse lines, speaker changes) count as spaces when matching; same length, so offsets hold. */
    fun flat(text: String): String = text.replace('\n', ' ')

    /** If the replaced text spanned line breaks, put '\n' back at the same word gaps in the correction. */
    fun keepBreaks(region: String, corrected: String): String {
        if ('\n' !in region) return corrected
        val gaps = region.indices.filter { region[it] == ' ' || region[it] == '\n' }
        val spaces = corrected.indices.filter { corrected[it] == ' ' }
        val out = corrected.toCharArray()
        gaps.forEachIndexed { n, i -> if (region[i] == '\n' && n < spaces.size) out[spaces[n]] = '\n' }
        return String(out)
    }

    fun occurrences(haystack: String, needle: String): List<Int> {
        if (needle.isEmpty()) return emptyList()
        val text = flat(haystack)
        val out = mutableListOf<Int>()
        var from = 0
        while (true) {
            val i = text.indexOf(needle, from)
            if (i < 0) return out
            out += i
            from = i + needle.length
        }
    }

    /** Apply [corrections] (all for this one paragraph) to [source]. */
    fun apply(source: String, corrections: List<Correction>): Patched {
        if (corrections.isEmpty()) return Patched(source, emptyList(), emptyMap())
        val states = mutableMapOf<String, PatchState>()
        // Locate every anchor in the unpatched text; skip any that overlap one already taken.
        val located = mutableListOf<Pair<IntRange, Correction>>()
        for (c in corrections.sortedBy { it.createdAt }) {
            val at = occurrences(source, c.original).getOrNull(c.occurrence)
            if (at == null) {
                states[c.id] = if (c.corrected.isNotEmpty() && c.corrected in flat(source)) PatchState.BUILT_IN
                else PatchState.STALE
                continue
            }
            val range = at until at + c.original.length
            if (located.any { (r, _) -> r.first <= range.last && range.first <= r.last }) {
                states[c.id] = PatchState.STALE
                continue
            }
            located += range to c
            states[c.id] = PatchState.APPLIED
        }
        // Rebuild left to right, tracking where each replacement lands.
        val sb = StringBuilder()
        val spans = mutableListOf<FixSpan>()
        var cursor = 0
        for ((r, c) in located.sortedBy { it.first.first }) {
            sb.append(source, cursor, r.first)
            val start = sb.length
            sb.append(keepBreaks(source.substring(r.first, r.last + 1), c.corrected))
            if (c.corrected.isNotEmpty()) spans += FixSpan(start until sb.length, c.id)
            cursor = r.last + 1
        }
        sb.append(source, cursor, source.length)
        return Patched(sb.toString(), spans, states)
    }
}

/** Corrections saved on this device, in files/corrections.json. */
class CorrectionStore(context: Context) {
    private val file = File(context.filesDir, "corrections.json")
    private val tmp = File(context.filesDir, "corrections.json.tmp")

    var all: List<Correction> by mutableStateOf(load())
        private set

    fun forChapter(workKey: String, chapterRef: String?): List<Correction> =
        all.filter { it.workKey == workKey && it.chapterRef == chapterRef }

    suspend fun add(
        workKey: String, chapterRef: String?, n: Int,
        original: String, corrected: String, occurrence: Int,
        kind: CorrectionKind, note: String?, source: String, label: String,
    ) {
        val c = Correction(
            id = UUID.randomUUID().toString(),
            workKey = workKey, chapterRef = chapterRef, n = n,
            original = Patcher.nfc(original), corrected = Patcher.nfc(corrected),
            occurrence = occurrence, kind = kind, note = note?.trim()?.takeIf { it.isNotEmpty() },
            source = source, label = label, createdAt = System.currentTimeMillis(),
        )
        save(all + c)
    }

    suspend fun update(id: String, corrected: String, kind: CorrectionKind, note: String?) = save(
        all.map {
            if (it.id != id) it
            else it.copy(
                corrected = Patcher.nfc(corrected),
                kind = kind,
                note = note?.trim()?.takeIf { n -> n.isNotEmpty() },
            )
        },
    )

    suspend fun delete(ids: Set<String>) = save(all.filterNot { it.id in ids })

    /** The same format as pipeline/corrections.json. */
    fun exportJson(): String = JSONObject()
        .put("format", 1)
        .put("corrections", JSONArray(all.map { it.toJson() }))
        .toString(2)

    private suspend fun save(list: List<Correction>) {
        all = list
        val text = JSONObject()
            .put("format", 1)
            .put("corrections", JSONArray(list.map { it.toJson() }))
            .toString()
        withContext(Dispatchers.IO) {
            tmp.writeText(text)
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    private fun load(): List<Correction> = try {
        if (!file.exists()) emptyList()
        else {
            val arr = JSONObject(file.readText()).getJSONArray("corrections")
            (0 until arr.length()).map { Correction.fromJson(arr.getJSONObject(it)) }
        }
    } catch (e: Exception) {
        emptyList()
    }
}

private fun JSONObject.optStringOrNull(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
