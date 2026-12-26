package app.spanishreader.data

import java.util.Locale

/** One way to read a word: "casa" is casa (noun) or casar (verb). [tag] is one parsing of an [Analysis], or "". */
data class Reading(
    val lemma: String,
    val pos: String,
    val tag: String,
    val gender: String? = null,
    val meaning: String = "",
    val clitics: List<String> = emptyList(),
    val via: String = "",
)

/** What the card of a tapped word says. [sure] = false: the parsing is only a likely one ("possibly"). */
data class Gloss(
    val lemma: String,
    val pos: String,
    val meaning: String,
    val parsings: List<String>,
    val sure: Boolean,
    /** The reading chosen, for the Reference panel to mark as the one meant here. */
    val reading: Reading,
)

/**
 * The short meaning and parsing of a word where it stands in a text, for the tap card. The dictionary gives every
 * reading a form can have; the words beside it decide between them (la casa / se casa, el vino / él vino). These are
 * rules of thumb, so a close call lists the alternatives and is marked as not sure.
 */
class TapGloss(private val lookup: (String) -> LookupResult) {

    /** The word at [start] until [end] of [text], or null if the dictionary doesn't have it. */
    fun gloss(text: String, start: Int, end: Int): Gloss? {
        val word = text.substring(start, end)
        val readings = readings(lookup(if (text.getOrNull(end) == '.') "$word." else word), word)
        if (readings.isEmpty()) return null
        val c = Context(text, start, end, word)
        val scored = readings.mapIndexed { i, r ->
            // Homographs of another gender (la cura, el cura): the first one, unless the article says otherwise.
            val homograph = readings.take(i).any { it.lemma == r.lemma && it.pos == r.pos && it.tag == r.tag }
            r to score(r, c) - if (homograph) 1.2 else 0.0
        }.sortedByDescending { it.second }   // stable: dictionary order
        val (best, top) = scored.first()
        val same = scored.filter { (r, _) -> r.lemma == best.lemma && r.pos == best.pos }
        val rival = scored.firstOrNull { (r, _) -> !r.lemma.equals(best.lemma, ignoreCase = true) || r.pos != best.pos }
        val clearWord = rival == null || top - rival.second >= CLEAR
        val close = same.filter { top - it.second < CLEAR }.map { describe(it.first) }.let(::mergePersons)
        return Gloss(
            lemma = best.lemma,
            pos = best.pos,
            meaning = best.meaning,
            parsings = (
                if (clearWord) close
                else close.take(2) + rival!!.first.let { r ->
                    describe(r) + if (r.lemma != best.lemma) " of ${r.lemma}" else ""
                }
                ).distinct().take(3),
            sure = clearWord && close.size == 1,
            reading = best,
        )
    }

    /** The words around the tapped one, within its clause. */
    private inner class Context(text: String, start: Int, end: Int, val word: String) {
        val lower = word.lowercase(Locale.ROOT)
        val prev: String
        val prev2: String
        val next: String
        val opensSentence: Boolean

        init {
            val before = Regex("[\\p{L}\\p{M}]+").findAll(text.substring((start - 120).coerceAtLeast(0), start)).toList()
            val from = (start - 120).coerceAtLeast(0)
            fun joined(a: Int, b: Int) = text.substring(a, b).none { it in STOPS }
            val p1 = before.lastOrNull()?.takeIf { joined(from + it.range.last + 1, start) }
            val p2 = if (p1 == null) null else before.getOrNull(before.size - 2)
                ?.takeIf { joined(from + it.range.last + 1, from + p1.range.first) }
            val n1 = Regex("[\\p{L}\\p{M}]+").find(text, end)?.takeIf { joined(end, it.range.first) }
            prev = p1?.value?.lowercase(Locale.ROOT).orEmpty()
            prev2 = p2?.value?.lowercase(Locale.ROOT).orEmpty()
            next = n1?.value?.lowercase(Locale.ROOT).orEmpty()
            val gap = text.substring(0, start).trimEnd { it.isWhitespace() || it in "«\"“‘'¡¿(—–-" }
            opensSentence = gap.isEmpty() || gap.last() in ".!?…:\n" ||
                text.substring(gap.length, start).any { it in "\n¡¿—«“" }
        }

        val nextReadings by lazy { if (next.isEmpty()) emptyList() else readings(lookup(next), next) }
        val prevReadings by lazy { if (prev.isEmpty()) emptyList() else readings(lookup(prev), prev) }

        val infinitive by lazy { lower.endsWith("r") && readings(lookup(word), word).any { it.pos == "v" && it.tag == "infinitive" } }

        /** The next word can only be a verb form (la vio), so an article can't stand before it. */
        val verbNext by lazy {
            next in CLITICS || next in COMMON_VERB_FORMS ||
                nextReadings.any { it.pos == "v" && finite(it) } && nextReadings.none { it.pos in NOMINAL && it.pos != "prop" }
        }
        val prevIsNoun by lazy {
            prev !in FUNCTION_WORDS && prevReadings.any { it.pos == "n" } &&
                prevReadings.none { it.pos == "adj" || it.pos == "v" && it.lemma in COMMON_VERBS }
        }
        val prevLemmas by lazy { prevReadings.filter { it.pos == "v" }.map { it.lemma }.toSet() }
    }

    private fun score(r: Reading, c: Context): Double {
        var s = PRIOR[r.pos] ?: -2.0
        val capital = c.word.first().isUpperCase()
        if (r.pos == "prop") s += if (!capital) -4.0 else if (c.opensSentence) 0.5 else 5.0
        // The usual reading of the commonest words.
        USUAL[c.lower]?.let { usual -> if (r.pos == usual) s += 2.5 }
        if (r.via.isNotEmpty()) s -= 3.0
        if (CROSS_REFERENCE.containsMatchIn(r.meaning)) s -= 2.0
        if (r.pos == "v" && r.tag.isEmpty()) s -= 2.0
        if (r.clitics.isNotEmpty() && r.tag.startsWith("imperative")) s += 3.0          // dime: decir, not di (dar) + me

        // The infinitive as a noun (el comer, un andar) needs its article.
        if (r.pos == "n" && c.infinitive && c.prev !in DETERMINERS) s -= 2.0
        val finite = r.pos == "v" && finite(r)
        val noun = r.pos == "n"
        val adj = r.pos == "adj" || "participle" in r.tag

        when {
            c.prev in DETERMINERS -> {
                // la, los, las and lo are also pronouns: la cuenta (the account; tells it)
                val alsoPronoun = c.prev in setOf("la", "los", "las", "lo")
                if (noun) s += 3.0
                if (adj) s += 1.5
                if (finite) s -= if (alsoPronoun) 0.5 else 3.0
                if (r.pos in setOf("prep", "conj", "adv")) s -= if (c.prev == "lo") 0.0 else 2.5
                if (noun || adj) s += agreement(r, c.prev)
            }
            c.prev in CLITICS || c.prev in SUBJECTS || c.prev == "no" -> {
                if (finite) s += 3.0
                if (noun) s -= 2.0
            }
            c.prev in PREPOSITIONS -> {
                if (noun) s += 1.0
                if (r.tag.startsWith("infinitive") || c.lower.endsWith("r") && r.pos == "v") s += 2.0
                if (finite) s -= 2.5
                if (r.pos == "pron") s += 0.5
            }
            c.prevIsNoun -> {
                if (adj) s += 1.5
                if (finite) s += 0.3
                if (noun) s -= 1.0
            }
        }
        val nounNext = c.nextReadings.any { it.pos == "n" } && c.next !in FUNCTION_WORDS
        if (r.pos == "adj" && nounNext && c.prev in PREPOSITIONS) s += 2.0
        if (r.pos == "adv" && c.lower == "no") s += 3.0
        if (c.prev !in DETERMINERS && c.prev !in PREPOSITIONS) {
            val adjBefore = c.prev !in FUNCTION_WORDS && c.prevReadings.any { it.pos == "adj" }
            if (noun) s += if (adjBefore) 1.0 else if (nounNext) -1.0 else -0.5
            if (r.pos == "adj" && nounNext) s += 1.0
            if (r.pos == "adj" && !nounNext && !c.prevIsNoun) s -= 1.0
            if (finite && c.prevReadings.any { it.pos == "adv" } && !c.prevIsNoun) s += 1.5
        }
        if ("participle" in r.tag) s += if ("haber" in c.prevLemmas) 4.0 else -0.5
        if (r.pos == "adj" && c.prevLemmas.any { it == "ser" || it == "estar" }) s += 1.5
        if (r.tag.startsWith("gerund")) s += 2.0
        if (r.pos == "pron" && c.lower in CLITICS && c.lower !in DETERMINERS) s += 3.0

        when (c.lower) {
            "la", "las", "los", "lo" -> {
                if (r.pos == "pron") s += if (c.verbNext) 4.0 else if (c.next.isEmpty()) 1.0 else -1.0
                if (r.pos == "art" && c.verbNext) s -= 2.0
            }
            "que" -> if (r.pos == "pron") s += if (c.prevIsNoun) 4.2 else if (c.prev in DETERMINERS || c.prev == "con" || c.prev == "en") 2.5 else -1.0
            "una", "un", "unos", "unas" -> if (r.pos == "art" && c.next.isNotEmpty()) s += 2.0
        }
        if (finite) {
            if (r.lemma in COMMON_VERBS) s += 1.5
            if (c.next in DETERMINERS || c.next == "que" || c.next == "a") s += 0.7
            s += mood(r.tag, c)
        }
        if (noun && c.next in setOf("de", "del")) s += 0.7
        if (r.pos == "determiner") {
            if (c.verbNext) s -= 3.0
            else if (c.nextReadings.any { it.pos == "n" || it.pos == "adj" }) s += 1.0
        }
        // fue, era, fuera...: ser or ir
        if (finite && r.lemma == "ir" && (c.prev == "se" || "se" in r.clitics || c.next in TOWARD)) s += 1.5
        if (finite && r.lemma == "ser" && c.prev != "se" && "se" !in r.clitics && c.next !in TOWARD) s += 1.0
        if (r.pos == "pron" && c.lower !in CLITICS && c.nextReadings.any { it.pos == "n" } && !c.verbNext) s -= 0.5
        return s
    }

    /** Between the forms of one verb: subject pronouns settle the person, que and the like favour the subjunctive. */
    private fun mood(tag: String, c: Context): Double {
        var s = 0.0
        val subjunctive = "subjunctive" in tag
        val near = setOf(c.prev, c.prev2)
        if (subjunctive) s += if (near.any { it in SUBJUNCTIVE_CUES }) 1.5 else -1.0
        if (tag.startsWith("imperative")) {
            s += if (near.any { it in SUBJUNCTIVE_CUES } || c.prev in CLITICS || c.prev == "no") -4.0 else -1.0
            if ("(vos)" in tag) s -= 2.0
        }
        if ("(vos)" in tag) s -= 1.0
        val yo = "yo" in near || c.next == "yo"
        val third = near.any { it in THIRD } || c.next in THIRD
        if ("1st person singular" in tag) s += if (yo) 3.0 else if (third) -3.0 else 0.0
        if ("3rd person singular" in tag && yo) s -= 3.0
        return s
    }

    private fun agreement(r: Reading, determiner: String): Double {
        val gender = when {
            "feminine" in r.tag -> 'f'
            "masculine" in r.tag -> 'm'
            r.gender == null || r.gender.startsWith("mf") || ';' in r.gender -> return 0.0
            else -> r.gender.first()
        }
        return when (determiner) {
            "la", "las", "una", "unas", "esta", "estas", "aquella", "aquellas" -> if (gender == 'f') 0.5 else -2.0
            "los", "unos", "estos", "aquellos", "del", "al" -> if (gender == 'm') 0.5 else -1.0
            else -> 0.0       // el and un also stand before feminine nouns (el agua, un alma)
        }
    }

    companion object {
        /** How far ahead a reading must be to be shown as the one meant. */
        private const val CLEAR = 1.0

        private const val STOPS = ".,;:!?¡¿()«»\"“”—–…\n"
        private val NOMINAL = setOf("n", "adj", "prop", "num", "determiner")
        private val PRIOR = mapOf(
            "art" to 4.0, "prep" to 4.0, "contraction" to 4.0, "conj" to 3.5, "determiner" to 3.5, "pron" to 3.0,
            "num" to 3.0, "adv" to 2.5, "n" to 2.0, "adj" to 2.0, "v" to 1.5, "prop" to 0.0, "interj" to 0.0,
            "part" to 0.5, "particle" to 0.5, "phrase" to 0.0,
        )
        private val USUAL = mapOf(
            "que" to "conj", "como" to "conj", "no" to "adv", "más" to "adv", "muy" to "adv", "ya" to "adv",
            "bien" to "adv", "sí" to "adv", "nada" to "pron", "uno" to "pron", "algo" to "pron", "todo" to "determiner",
            "si" to "conj", "cuando" to "conj", "donde" to "adv", "era" to "v", "luego" to "adv", "fuera" to "v",
            "su" to "determiner", "sus" to "determiner", "mi" to "determiner", "tu" to "determiner", "la" to "art",
            "las" to "art", "los" to "art", "sobre" to "prep", "entre" to "prep", "para" to "prep", "se" to "pron", "yo" to "pron", "he" to "v",
            "tan" to "adv", "así" to "adv", "plata" to "n", "hay" to "v", "fácil" to "adj",
            "señor" to "n", "señora" to "n",
        )
        private val DETERMINERS = setOf(
            "el", "la", "los", "las", "lo", "un", "una", "unos", "unas", "del", "al", "este", "esta", "estos", "estas",
            "ese", "esa", "esos", "esas", "aquel", "aquella", "aquellos", "aquellas", "mi", "mis", "tu", "tus", "su",
            "sus", "nuestro", "nuestra", "nuestros", "nuestras", "vuestro", "vuestra", "vuestros", "vuestras", "cada",
            "algún", "alguna", "algunos", "algunas", "ningún", "ninguna", "otro", "otra", "otros", "otras", "cuyo",
            "cuya", "cuyos", "cuyas", "dos", "tres", "cuatro", "gran", "buen", "primer", "aquél",
        )
        private val CLITICS = setOf("me", "te", "se", "le", "les", "nos", "os", "la", "las", "los", "lo")
        private val SUBJECTS = setOf(
            "yo", "tú", "él", "ella", "nosotros", "vosotros", "ellos", "ellas", "usted", "ustedes", "vos", "quien",
        )
        private val THIRD = setOf("él", "ella", "usted", "quien", "se")
        private val PREPOSITIONS = setOf(
            "a", "á", "ante", "bajo", "con", "contra", "de", "desde", "en", "entre", "hacia", "hasta", "para", "por",
            "según", "sin", "sobre", "tras",
        )
        private val FUNCTION_WORDS = DETERMINERS + CLITICS + SUBJECTS + PREPOSITIONS +
            setOf("que", "y", "e", "o", "u", "ni", "si", "no", "como", "más", "muy", "ya", "pero", "cuando")
        private val TOWARD = setOf("a", "á", "al", "hacia", "para", "hasta")
        private val SUBJUNCTIVE_CUES = setOf("que", "ojalá", "aunque", "cuando", "si", "quizá", "quizás", "acaso", "como")
        private val COMMON_VERBS = setOf(
            "ser", "estar", "haber", "ir", "tener", "hacer", "decir", "ver", "dar", "venir", "poder", "querer",
            "saber", "deber", "poner", "parecer", "salir", "llegar", "dejar", "llevar", "hallar", "pasar",
        )
        private val COMMON_VERB_FORMS = setOf(
            "ha", "he", "han", "has", "hemos", "había", "habían", "hubo", "es", "era", "eran", "fue", "fué", "son",
        )

        private fun finite(r: Reading) =
            r.tag.isNotEmpty() && listOf("infinitive", "gerund", "past participle").none { r.tag.startsWith(it) }

        /** Every reading of a looked-up word, one per parsing, the dictionary's cross-references left out. */
        fun readings(r: LookupResult, word: String): List<Reading> {
            val lower = word.lowercase(Locale.ROOT)
            val out = ArrayList<Reading>()
            fun meaning(entries: List<DictEntry>, pos: String): String =
                SHORT["$lower|$pos"] ?: entries.firstOrNull()?.let { SHORT["${it.word}|$pos"] } ?: entries.asSequence().flatMap { shortMeanings(it) }.firstOrNull().orEmpty()
            for (h in r.headwords) {
                val curated = SHORT["$lower|${h.pos}"]
                // "feminine of uno", "alternative form of cuy": the analyses have the word itself.
                if (curated == null && r.analyses.isNotEmpty() && h.senses.all { CROSS_REFERENCE.containsMatchIn(it.gloss) }) continue
                out += Reading(h.word, h.pos, if (h.pos == "v" && h.word == lower) "infinitive" else "", h.gender,
                    meaning(listOf(h), h.pos))
            }
            for (a in r.analyses) {
                // la, los, una: the curated headword says what the word is.
                val curated = SHORT["$lower|${a.pos}"]
                if (curated != null && a.pos != "art" && out.any { it.pos == a.pos && it.lemma == lower }) continue
                if (a.pos == "art") out.removeAll { it.pos == "art" }
                // hija, señora: a headword of their own, not only the feminine of hijo, señor.
                if (a.pos == "n" && (a.tags == "feminine" || a.tags.isEmpty()) && out.any { it.pos == "n" && it.lemma == lower }) continue
                val gender = a.entries.firstOrNull()?.gender
                for (tag in a.tags.split("; ")) {
                    out += Reading(a.lemma, a.pos, tag, gender, meaning(a.entries, a.pos), a.clitics, a.via)
                }
            }
            return out.distinct()
        }

        /** The parsing in words: "noun, feminine plural", "preterite, 3rd person singular + me + lo". */
        fun describe(r: Reading): String {
            val name = posLabel(r.pos)
            val tag = when {
                r.pos == "v" -> r.tag
                r.pos == "n" -> {
                    val gender = if ("feminine" in r.tag) "feminine" else when (r.gender) {
                        "m", "m-s", "m-p" -> "masculine"
                        "f", "f-s", "f-p" -> "feminine"
                        null, "?" -> ""
                        else -> "masculine or feminine"
                    }
                    val number = if ("plural" in r.tag || r.gender.orEmpty().endsWith("-p")) "plural" else "singular"
                    "$gender $number".trim()
                }
                r.pos == "adj" && r.tag.isEmpty() -> if (r.lemma.endsWith("o")) "masculine singular" else "singular"
                r.pos == "art" && r.tag.isEmpty() -> "masculine singular"
                else -> r.tag
            }
            val clitics = r.clitics.joinToString("") { " + $it" }
            return (if (r.pos == "v" && tag.isNotEmpty()) "verb, $tag" else listOf(name, tag).filter { it.isNotEmpty() }.joinToString(", ")) + clitics
        }

        /** "imperfect, 1st person singular" and "imperfect, 3rd person singular" -> "imperfect, 1st or 3rd person singular". */
        private fun mergePersons(parsings: List<String>): List<String> {
            val all = parsings.distinct()
            return all.map { p ->
                val first = p.replace("3rd person singular", "1st person singular")
                val third = p.replace("1st person singular", "3rd person singular")
                if (first != third && first in all && third in all) p.replace(Regex("(1st|3rd) person singular"), "1st or 3rd person singular") else p
            }.distinct()
        }

        private val CROSS_REFERENCE = Regex(
            "^(?:\\([^)]*\\)\\s*)?(?:[\\w-]+ )*(?:form|spelling|misspelling|inflection|abbreviation|feminine|masculine|singular|plural|participle) of \"",
        )

        private fun shortMeanings(e: DictEntry): Sequence<String> = sequence {
            for (s in e.senses) {
                // "Senses relating to literal movement" only heads a group.
                if (s.sub.isNotEmpty() && s.gloss.startsWith("Senses")) s.sub.forEach { yield(shorten(it.gloss)) }
                else yield(shorten(s.gloss))
            }
        }.filter { it.isNotEmpty() }

        /** A dictionary sense cut to a few words: notes in brackets go, and what follows the first synonyms. */
        fun shorten(gloss: String): String {
            var s = gloss
            while (true) {                                       // innermost brackets first
                val t = s.replace(Regex("\\s*(?:\\([^()]*\\)|\\[[^\\[\\]]*])"), "")
                if (t == s) break
                s = t
            }
            s = s.replace(Regex("\\s+([,;.])"), "$1").trim().trimEnd('.', ',', ';', ':')
            if (s.length <= MAX) return s
            val out = StringBuilder()
            for (part in s.split(Regex("(?<=[,;])\\s"))) {
                if (out.isNotEmpty() && out.length + part.length + 1 > MAX) break
                if (out.isNotEmpty()) out.append(' ')
                out.append(part)
            }
            val cut = out.toString().trimEnd(',', ';')
            return if (cut.length <= MAX + 20) cut else cut.take(MAX).substringBeforeLast(' ') + "…"
        }

        private const val MAX = 60

        /** Meanings of the small words, whose dictionary entries explain grammar rather than translate. */
        private val SHORT = mapOf(
            "el|art" to "the", "la|art" to "the", "los|art" to "the", "las|art" to "the", "lo|art" to "the; that which is",
            "un|art" to "a, an", "una|art" to "a, an", "unos|art" to "some", "unas|art" to "some",
            "me|pron" to "me, to me, myself", "te|pron" to "you, to you, yourself", "nos|pron" to "us, to us, ourselves",
            "os|pron" to "you, to you, yourselves", "lo|pron" to "him, it, you", "la|pron" to "her, it, you",
            "los|pron" to "them, you", "las|pron" to "them, you", "le|pron" to "to him, to her, to you; him",
            "les|pron" to "to them, to you; them",
            "se|pron" to "himself, herself, itself, themselves, each other; to him, to her, to them",
            "él|pron" to "he, him, it", "ella|pron" to "she, her, it", "ellos|pron" to "they, them", "ellas|pron" to "they, them",
            "que|pron" to "who, that, which", "que|conj" to "that; than", "mi|determiner" to "my", "mis|determiner" to "my",
            "tu|determiner" to "your", "tus|determiner" to "your", "su|determiner" to "his, her, its, their, your",
            "sus|determiner" to "his, her, its, their, your", "al|contraction" to "to the (a + el)",
            "del|contraction" to "of the, from the (de + el)", "a|prep" to "to, at", "á|prep" to "to, at", "de|prep" to "of, from",
            "y|conj" to "and", "e|conj" to "and", "o|conj" to "or", "u|conj" to "or", "ni|conj" to "nor, neither, not even", "yo|pron" to "I", "ello|pron" to "it",
            "usted|pron" to "you", "ustedes|pron" to "you", "ud|pron" to "you", "uds|pron" to "you", "vd|pron" to "you",
            "ser|v" to "to be", "estar|v" to "to be", "haber|v" to "to have (done something); to be (there is, there are)",
            "ir|v" to "to go", "esperar|v" to "to wait, to hope, to expect", "don|n" to "sir, Mr.", "Don|n" to "sir, Mr.",
        )
    }
}

/** A part of speech in words. */
internal fun posLabel(pos: String): String = when (pos) {
    "n" -> "noun"
    "v" -> "verb"
    "adj" -> "adjective"
    "adv" -> "adverb"
    "prop" -> "proper noun"
    "prep" -> "preposition"
    "pron" -> "pronoun"
    "conj" -> "conjunction"
    "interj" -> "interjection"
    "art" -> "article"
    "num" -> "numeral"
    "part", "particle" -> "particle"
    "phrase" -> "phrase"
    "abbrev" -> "abbreviation"
    else -> pos
}
