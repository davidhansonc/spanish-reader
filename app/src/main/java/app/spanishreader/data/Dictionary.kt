package app.spanishreader.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import java.io.File
import java.text.Normalizer
import java.util.Locale

data class Sense(
    val gloss: String,
    val qualifier: String?,
    val synonyms: String?,
    val sub: List<Sense>,
)

/** One part of speech of a Wiktionary headword. */
data class DictEntry(
    val word: String,
    val pos: String,          // n, v, adj, adv, prop, prep, pron, ...
    val gender: String?,      // m, f, mf, ...
    val etymology: String?,
    val usage: String?,
    val senses: List<Sense>,
)

/** What an inflected word is: "dijo" = decir, preterite, 3rd person singular. */
data class Analysis(
    val form: String,
    val lemma: String,
    val pos: String,
    val tags: String,          // "preterite, 3rd person singular; ..." or ""
    val via: String,           // standard spelling an old one was resolved through (dixo -> dijo), or ""
    val clitics: List<String>, // pronouns split off the end (dímelo: me, lo)
    val entries: List<DictEntry>,
)

data class LookupResult(
    val word: String,
    val headwords: List<DictEntry>,
    val analyses: List<Analysis>,
) {
    val isEmpty: Boolean get() = headwords.isEmpty() && analyses.isEmpty()
}

/** A Spanish word for an English one: the entry, and the senses that give [english]. */
data class EnglishMatch(
    val english: String,       // the word searched for, or what it is a form of (went: go)
    val entry: DictEntry,
    val senses: List<Sense>,
)

/**
 * The offline Spanish-English dictionary (dictionary.db, built from Wiktionary by
 * pipeline/build_dict.py). [lookup] follows the same steps as pipeline/dict_lookup.py;
 * keep the two in step: exact spelling, then other accents, then attached pronouns
 * split off, then older verb endings respelled.
 */
class Dictionary private constructor(private val db: SQLiteDatabase) {

    fun close() = db.close()

    fun meta(key: String): String? =
        query("SELECT value FROM meta WHERE key = ?", arrayOf(key)) { it.getString(0) }.firstOrNull()

    /** The entries of a headword, spelled just so. */
    fun entriesOf(headword: String): List<DictEntry> = entriesFor(fold(headword)).filter { it.word == headword }

    fun lookup(word: String): LookupResult {
        val r = lookupAsWritten(word)
        if (!r.isEmpty) return r
        // Older verb endings (seguistes, hacelle): try the modern spelling.
        for (alt in archaicRespellings(r.word.lowercase(Locale.ROOT))) {
            val r2 = lookupAsWritten(alt)
            if (r2.isEmpty) continue
            val analyses = r2.analyses.map { if (it.via.isEmpty()) it.copy(via = alt) else it } +
                r2.headwords.map { h -> Analysis(alt, h.word, h.pos, "", alt, emptyList(), listOf(h)) }
            return LookupResult(r.word, emptyList(), analyses)
        }
        return r
    }

    /**
     * The Reference section's other dictionaries and thesauruses. An older dictionary.db
     * doesn't have them: then this is empty, and the app offers the update.
     */
    val sources: List<RefSource> by lazy {
        if (query("SELECT 1 FROM sqlite_master WHERE name = 'articles'", emptyArray()) { 1 }.isEmpty()) emptyList()
        else query("SELECT id, name, kind, license, url, entries FROM sources ORDER BY ord", emptyArray()) { c ->
            RefSource(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getInt(5))
        }
    }

    /** What the other sources say of a word that was looked up: under the word itself and under its lemmas. */
    fun articles(r: LookupResult): List<Article> {
        if (sources.isEmpty()) return emptyList()
        val lemmas = r.analyses.map { it.lemma }
        val words = if (r.headwords.isNotEmpty() || lemmas.isEmpty()) listOf(r.word) + lemmas else lemmas + r.word
        val verbs = r.analyses.filter { it.pos == "v" }.map { it.lemma } +
            r.headwords.filter { it.pos == "v" }.map { it.word }
        return words.distinctBy { fold(it) }.flatMap { w ->
            val own = articlesFor(w)
            // The 1899 dictionary lists some verbs only as reflexive (arrepentirse).
            if (w in verbs && own.none { it.source == Article.ACADEMY_1899 }) {
                own + articlesFor(w + "se").filter { it.source == Article.ACADEMY_1899 }
            } else own
        }
    }

    /** A whole phrase (a pesar de), which only some sources have. */
    fun articlesFor(word: String): List<Article> {
        if (sources.isEmpty()) return emptyList()
        val lw = word.lowercase(Locale.ROOT)
        return query(
            "SELECT source, word, pos, body FROM articles WHERE key = ? ORDER BY id", arrayOf(fold(word)),
        ) { c -> Article.parse(c.getString(0), c.getString(1), c.getString(2), c.getString(3)) }
            .groupBy { it.source }
            // With the same spelling, accents included, if the source has it (como, cómo).
            .flatMap { (_, all) ->
                all.filter { it.word.substringBefore(',').lowercase(Locale.ROOT) == lw }.ifEmpty { all }
            }
    }

    /** The page of the 1899 dictionary's scan where [word] would stand: that of the entry before it. */
    fun academyPageNear(word: String): Int? = if (sources.isEmpty()) null else query(
        "SELECT word, body FROM articles WHERE key < ? AND source = '${Article.ACADEMY_1899}' ORDER BY key DESC LIMIT 1",
        arrayOf(fold(word)),
    ) { c -> Article.parse(Article.ACADEMY_1899, c.getString(0), "", c.getString(1)).page }.firstOrNull()

    /** Headwords beginning with [prefix], for the search box. */
    fun suggest(prefix: String, limit: Int = 12): List<String> {
        val key = fold(prefix.trim())
        if (key.length < 2) return emptyList()
        val end = key + '\uFFFF'
        val tables = if (sources.isEmpty()) listOf("entries") else listOf("entries", "articles")
        return tables.flatMap { t ->
            query("SELECT DISTINCT key, word FROM $t WHERE key >= ? AND key < ? ORDER BY key LIMIT ${limit * 3}", arrayOf(key, end)) {
                it.getString(0) to it.getString(1).substringBefore(',')
            }
        }.distinctBy { it.second.lowercase(Locale.ROOT) }.sortedBy { it.first }.take(limit).map { it.second }
    }

    /** Whether this dictionary.db can be searched by English word; an older one can't. */
    val hasEnglish: Boolean by lazy {
        query("SELECT 1 FROM sqlite_master WHERE name = 'english'", emptyArray()) { 1 }.isNotEmpty()
    }

    /**
     * Spanish words for one English word, best first: those of the word itself, then those of what it
     * is a form of (left: izquierda ...; leave: salir ...). Same as pipeline/english_index.py's search.
     */
    fun english(word: String): List<EnglishMatch> {
        if (!hasEnglish) return emptyList()
        val key = englishKey(word)
        val bases = query("SELECT base FROM english_forms WHERE form = ? ORDER BY base", arrayOf(key)) { it.getString(0) }
        val seen = HashSet<Long>()
        return (listOf(key) + bases).flatMap { k ->
            query(
                "SELECT e.word, e.pos, e.gender, e.etymology, e.usage, e.senses, e.id, x.senses " +
                    "FROM english x JOIN entries e ON e.id = x.entry WHERE x.key = ? ORDER BY x.ord",
                arrayOf(k),
            ) { c ->
                val entry = entry(c)
                val every = flatten(entry.senses)
                c.getLong(6) to EnglishMatch(k, entry, c.getString(7).split(",").mapNotNull { every.getOrNull(it.toInt()) })
            }
        }.filter { seen.add(it.first) }.map { it.second }
    }

    /** English words beginning with [prefix], those with most translations first. */
    fun suggestEnglish(prefix: String, limit: Int = 4): List<String> {
        val key = englishKey(prefix)
        if (key.length < 2 || !hasEnglish) return emptyList()
        return query(
            "SELECT key FROM english WHERE key >= ? AND key < ? GROUP BY key ORDER BY key = ? DESC, count(*) DESC, key LIMIT $limit",
            arrayOf(key, key + '\uFFFF', key),
        ) { it.getString(0) }
    }

    private fun englishKey(word: String) = fold(word.trim().trim { it in "¡!¿?.,;:\"“”" }.replace('’', '\''))

    private fun flatten(senses: List<Sense>): List<Sense> = senses.flatMap { listOf(it) + flatten(it.sub) }

    private fun lookupAsWritten(word: String): LookupResult {
        val w = Normalizer.normalize(word, Normalizer.Form.NFC).trim().trim { it in PUNCT }
        val lw = w.lowercase(Locale.ROOT)
        val key = fold(w)
        var forms = formsFor(key)
        var heads = entriesFor(key)
        if (forms.isEmpty() && heads.isEmpty() && word.trimEnd().endsWith(".")) {
            heads = entriesFor("$key.").filter { it.word.lowercase(Locale.ROOT) == "$lw." }   // Sr., Vd.
        }
        // Exact spelling first; otherwise accept other accents (fué, á in older texts).
        val exactF = forms.filter { it.form == lw }
        val exactH = heads.filter { it.word == w || it.word == lw }
            .ifEmpty { heads.filter { it.word.lowercase(Locale.ROOT) == lw } }
        if (exactF.isNotEmpty() || exactH.isNotEmpty()) {
            forms = exactF
            heads = exactH
        }
        var clitics = emptyList<String>()
        if (forms.isEmpty() && heads.isEmpty()) {
            for ((base, cl) in splitClitics(lw)) {
                val found = formsFor(fold(base)).filter { it.pos == "v" && it.form == base }
                    .ifEmpty {
                        entriesFor(fold(base)).filter { it.pos == "v" && it.word == base }
                            .map { FormRow(base, it.word, "v", "infinitive", "") }
                    }
                if (found.isNotEmpty()) {
                    forms = found
                    clitics = cl
                    break
                }
            }
        }
        // A headword that is only a variant of another word (fué, mesmo, á): bring in that word.
        for (h in heads) {
            val targets = h.senses.mapNotNull { VARIANT_OF.find(it.gloss)?.groupValues?.get(1) }.distinct()
            for (target in targets) {
                if (fold(target) == key && target.lowercase(Locale.ROOT) == lw) continue
                val tl = target.lowercase(Locale.ROOT)
                forms = forms + formsFor(fold(target)).filter { it.form == tl }.map { it.copy(via = target) } +
                    entriesFor(fold(target)).filter { it.word == target }
                        .map { FormRow(target, it.word, it.pos, "", target) }
            }
        }

        val ordered = if (clitics.isEmpty()) forms else forms.sortedBy { rank(it) }
        val seen = HashSet<Triple<String, String, String>>()
        val analyses = ordered.mapNotNull { f ->
            if (!seen.add(Triple(f.lemma, f.pos, f.tags))) return@mapNotNull null
            val lemmaEntries = entriesFor(fold(f.lemma)).filter { it.word == f.lemma }
            val samePos = lemmaEntries.filter { it.pos == f.pos }
            Analysis(f.form, f.lemma, f.pos, f.tags, f.via, clitics, samePos.ifEmpty { lemmaEntries })
        }
        return LookupResult(w, heads, analyses)
    }

    private data class FormRow(val form: String, val lemma: String, val pos: String, val tags: String, val via: String)

    private fun rank(f: FormRow): Int =
        if (listOf("imperative", "infinitive", "gerund").any { it in f.tags }) 0 else 1

    private fun formsFor(key: String): List<FormRow> = query(
        "SELECT f.form, f.lemma, f.pos, t.text, f.via FROM forms f JOIN tagsets t ON t.id = f.tags WHERE f.key = ?",
        arrayOf(key),
    ) { c -> FormRow(c.getString(0).ifEmpty { key }, c.getString(1), c.getString(2), c.getString(3), c.getString(4)) }

    private fun entriesFor(key: String): List<DictEntry> = query(
        "SELECT word, pos, gender, etymology, usage, senses FROM entries WHERE key = ? ORDER BY id",
        arrayOf(key),
    ) { c -> entry(c) }

    /** From the columns word, pos, gender, etymology, usage, senses. */
    private fun entry(c: Cursor) = DictEntry(
        word = c.getString(0),
        pos = c.getString(1),
        gender = c.getStringOrNull(2),
        etymology = c.getStringOrNull(3),
        usage = c.getStringOrNull(4),
        senses = parseSenses(JSONArray(c.getString(5))),
    )

    private fun parseSenses(a: JSONArray): List<Sense> = (0 until a.length()).map { i ->
        val o = a.getJSONObject(i)
        Sense(
            gloss = o.optString("g"),
            qualifier = o.optString("q").ifEmpty { null },
            synonyms = o.optString("s").ifEmpty { null },
            sub = o.optJSONArray("sub")?.let(::parseSenses) ?: emptyList(),
        )
    }

    private fun <T> query(sql: String, args: Array<String>, map: (Cursor) -> T): List<T> =
        db.rawQuery(sql, args).use { c ->
            buildList { while (c.moveToNext()) add(map(c)) }
        }

    companion object {
        const val DB_NAME = "dictionary.db"
        /** Highest dictionary.db schema_version this build of the app can read. */
        const val SUPPORTED_SCHEMA = 1

        fun open(file: File): Dictionary = Dictionary(
            SQLiteDatabase.openDatabase(
                file.path,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            ),
        )

        private const val PUNCT = "¡!¿?.,;:«»\"'“”‘’()[]—–-…"
        private val VARIANT_OF = Regex("(?:spelling|form|abbreviation) of \"([^\"]+)\"")
        private const val FOLD_FROM = "áéíóúüàèìòùâêîôûäëïö"
        private const val FOLD_TO = "aeiouuaeiouaeiouaeio"
        private const val ACCENTED = "áéíóú"
        private const val PLAIN = "aeiou"
        private val CLITICS = listOf("me", "te", "se", "nos", "os", "lo", "la", "le", "los", "las", "les")

        /** Lookup key: lower case without accents or diaeresis; keeps ñ. Same as es_morph.fold. */
        fun fold(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFC).lowercase(Locale.ROOT).map { ch ->
                val i = FOLD_FROM.indexOf(ch)
                if (i >= 0) FOLD_TO[i] else ch
            }.joinToString("")

        private fun unaccent(s: String): String =
            s.map { ch -> ACCENTED.indexOf(ch).let { if (it >= 0) PLAIN[it] else ch } }.joinToString("")

        private fun accentLastVowel(s: String): String {
            for (i in s.indices.reversed()) {
                val j = PLAIN.indexOf(s[i])
                if (j >= 0) return s.substring(0, i) + ACCENTED[j] + s.substring(i + 1)
            }
            return s
        }

        /**
         * Ways to read [word] as a verb form plus attached pronouns, fewest
         * pronouns first (dímelo: díme+lo, dime+lo, dí+me+lo, di+me+lo).
         * Same as es_morph.split_clitics.
         */
        fun splitClitics(word: String): List<Pair<String, List<String>>> {
            val out = ArrayList<Pair<String, List<String>>>()
            fun rec(stem: String, tail: List<String>) {
                for (c in CLITICS) {
                    if (stem.endsWith(c) && stem.length > c.length + 1) {
                        val s = stem.dropLast(c.length)
                        val t = listOf(c) + tail
                        if (t.size <= 3) {
                            for (cand in bases(s, c)) out.add(cand to t)
                            rec(s, t)
                        }
                    }
                }
            }
            rec(word, emptyList())
            return out
        }

        /** Older verb endings, tried when a word isn't found. Same list as es_morph.ARCHAIC_ENDINGS. */
        private val ARCHAIC_ENDINGS = listOf(
            "stes" to "steis", "redes" to "reis", "rades" to "rais", "ades" to "áis", "edes" to "éis",
            "ides" to "ís", "llos" to "rlos", "llas" to "rlas", "lles" to "rles", "llo" to "rlo",
            "lla" to "rla", "lle" to "rle",
        )

        fun archaicRespellings(word: String): List<String> = ARCHAIC_ENDINGS
            .filter { (old, _) -> word.endsWith(old) && word.length > old.length + 2 }
            .map { (old, new) -> word.dropLast(old.length) + new }

        private fun bases(s: String, clitic: String): List<String> {
            val hasAccent = s.any { it in ACCENTED }
            val cands = if (hasAccent) mutableListOf(s, unaccent(s)) else mutableListOf(s)
            if (clitic == "os" && s.isNotEmpty() && s.last() in "aei") {
                cands += cands.toList().map { it + "d" }                 // sentaos > sentad
            } else if (s.isNotEmpty() && s.last() in "aeio" && !hasAccent) {
                cands += accentLastVowel(s)                              // decime > decí, volviose > volvió
            }
            if (clitic in setOf("nos", "os", "se") && s.endsWith("mo")) {
                cands += cands.toList().map { it + "s" }                 // vámonos > vamos
            }
            if (clitic == "os" && s.endsWith("í")) cands += unaccent(s) + "d"   // idos > id
            return cands.distinct()
        }
    }
}

private fun Cursor.getStringOrNull(i: Int): String? = if (isNull(i)) null else getString(i)
