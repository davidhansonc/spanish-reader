package app.spanishreader.data

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.xml.parsers.DocumentBuilderFactory

/** One address to fetch, and the topics everything in it has. */
data class NewsFeed(val url: String, val topics: Set<NewsTopic> = emptySet())

/** A news site that offers whole articles in Spanish, under a Creative Commons license. */
data class NewsSource(
    val id: String,            // saved with each article: don't change it
    val name: String,
    val about: String,
    val license: String,
    val feeds: List<NewsFeed>,
)

const val DEMOCRACY_NOW = "democracynow"
private const val PRESSENZA = "https://www.pressenza.com/es"
private const val CONVERSATION = "https://theconversation.com/es"
private const val GLOBAL_VOICES = "https://es.globalvoices.org"

/** The sites read by the News section. Most other papers' feeds only carry a sentence or two of each article. */
val NEWS_SOURCES = listOf(
    NewsSource(
        DEMOCRACY_NOW, "Democracy Now!", "Daily headlines from the United States and the world", "CC BY-NC-ND 3.0",
        listOf(NewsFeed("https://www.democracynow.org/podcast-es.xml")),      // see DemocracyNow.kt
    ),
    NewsSource(
        "pressenza", "Pressenza", "World news, peace and human rights", "Creative Commons 4.0",
        listOf(
            NewsFeed("$PRESSENZA/feed/"),
            NewsFeed("$PRESSENZA/-/region-es/europa-es/feed/", setOf(NewsTopic.EUROPE)),
            NewsFeed("$PRESSENZA/-/region-es/norteamerica/feed/"),
        ),
    ),
    NewsSource(
        "conversation", "The Conversation", "Current affairs explained by academics", "CC BY-ND 4.0",
        // Its articles carry no labels, but each section has a feed.
        listOf(
            NewsFeed("$CONVERSATION/articles.atom"),
            NewsFeed("$CONVERSATION/sociedad/articles.atom", setOf(NewsTopic.POLITICS)),
            NewsFeed("$CONVERSATION/economia/articles.atom", setOf(NewsTopic.ECONOMY)),
            NewsFeed("$CONVERSATION/ciencia/articles.atom", setOf(NewsTopic.SCIENCE)),
            NewsFeed("$CONVERSATION/medicina/articles.atom", setOf(NewsTopic.HEALTH)),
            NewsFeed("$CONVERSATION/medioambiente/articles.atom", setOf(NewsTopic.ENVIRONMENT)),
            NewsFeed("$CONVERSATION/arte-humanidades/articles.atom", setOf(NewsTopic.CULTURE)),
            NewsFeed("$CONVERSATION/educacion/articles.atom", setOf(NewsTopic.CULTURE)),
        ),
    ),
    NewsSource(
        "globalvoices", "Global Voices", "Stories from around the world", "CC BY 3.0",
        listOf(
            NewsFeed("$GLOBAL_VOICES/feed/", setOf(NewsTopic.INTERNATIONAL)),
            NewsFeed("$GLOBAL_VOICES/category/world/western-europe/feed/", setOf(NewsTopic.INTERNATIONAL, NewsTopic.EUROPE)),
            NewsFeed("$GLOBAL_VOICES/category/world/eastern-central-europe/feed/", setOf(NewsTopic.INTERNATIONAL, NewsTopic.EUROPE)),
            NewsFeed("$GLOBAL_VOICES/category/world/north-america/feed/", setOf(NewsTopic.INTERNATIONAL)),
        ),
    ),
    NewsSource(
        "sinc", "Agencia SINC", "Science news from Spain", "Creative Commons 4.0",
        listOf(NewsFeed("https://www.agenciasinc.es/feed/Noticias", setOf(NewsTopic.SCIENCE))),
    ),
)

data class NewsArticle(
    val source: String,        // NewsSource.id
    val link: String,          // the article's web page; also its identity
    val title: String,
    val author: String,
    val published: Long,       // epoch milliseconds
    val summary: String,
    val paragraphs: List<Paragraph>,
    val topics: Set<NewsTopic> = emptySet(),
)

/** Reads an RSS 2.0 or Atom feed. Items without a title, web address, date or text, or not in Spanish, are left out. */
fun parseFeed(xml: String, source: String): List<NewsArticle> {
    // No feed needs a DOCTYPE, and refusing one rules out entity tricks.
    if (xml.contains("<!DOCTYPE", ignoreCase = true)) throw IOException("Not a news feed")
    val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
    val root = try {
        factory.newDocumentBuilder().parse(InputSource(StringReader(xml.trimStart('\uFEFF', ' ', '\n', '\r', '\t')))).documentElement
    } catch (e: org.xml.sax.SAXException) {
        throw IOException("The feed could not be read", e)
    }
    val items = when (root.name()) {
        "rss" -> root.children("channel").flatMap { it.children("item") }
        "feed" -> root.children("entry")
        else -> throw IOException("Not a news feed")
    }
    return items.mapNotNull { readItem(it, source) }
}

private fun readItem(item: Element, source: String): NewsArticle? {
    val title = plainText(item.text("title"))
    val link = item.children("link").let { links ->
        links.firstOrNull { it.getAttribute("rel") == "alternate" } ?: links.firstOrNull()
    }?.let { it.getAttribute("href").ifEmpty { it.textContent } }?.trim().orEmpty()
    val published = parseDate(item.text("pubDate").ifEmpty { item.text("published") }.ifEmpty { item.text("updated") })
    if (title.isEmpty() || !(link.startsWith("https://") || link.startsWith("http://")) || published == null) return null

    // Atom: one <author><name> per author. RSS: <dc:creator>, or <author>.
    val author = (item.children("creator") + item.children("author"))
        .map { a -> plainText(a.children("name").firstOrNull()?.textContent ?: a.textContent) }
        .filter { it.isNotEmpty() }.distinct().joinToString("; ")
    val summary = plainText(item.text("description").ifEmpty { item.text("summary") })
    val body = articleParagraphs(item.text("encoded").ifEmpty { item.text("content") })
        .dropLastWhile { it.text == author }           // Pressenza ends with the author's name
        .ifEmpty { listOf(summary).filter { it.isNotEmpty() }.map { Paragraph(1, 1, 'p', it) } }
    if (body.isEmpty() || !isSpanish(body)) return null

    val labels = item.children("category").map { plainText(it.getAttribute("term").ifEmpty { it.textContent }) }
    // SINC reports on studies, so the countries it names are rarely the subject.
    val regions = if (source == "sinc") emptySet() else regionsIn((labels + title).joinToString(" · "))
    return NewsArticle(source, link, title, author, published, summary, body, topicsOfLabels(labels) + regions)
}

private val SPANISH_WORDS = setOf("de", "la", "que", "el", "en", "los", "las", "del", "una", "por", "con")
private val ENGLISH_WORDS = setOf("the", "of", "and", "to", "is", "in", "that", "for", "with", "are", "on")

/** The Conversation's Spanish feed has the odd article in English. */
private fun isSpanish(body: List<Paragraph>): Boolean {
    val words = body.flatMap { it.text.lowercase().split(NOT_LETTERS) }
    return words.count { it in SPANISH_WORDS } >= words.count { it in ENGLISH_WORDS }
}

private val NOT_LETTERS = Regex("[^\\p{L}]+")

private fun Element.name(): String = localName ?: tagName

private fun Element.children(name: String): List<Element> = buildList {
    var n: Node? = firstChild
    while (n != null) {
        if (n is Element && n.name() == name) add(n)
        n = n.nextSibling
    }
}

private fun Element.text(name: String): String = children(name).firstOrNull()?.textContent?.trim().orEmpty()

private fun parseDate(s: String): Long? =
    runCatching { OffsetDateTime.parse(s).toInstant() }
        .recoverCatching { Instant.from(ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME)) }
        .getOrNull()?.toEpochMilli()

internal fun plainText(html: String): String = articleParagraphs(html).joinToString(" ") { it.text.replace('\n', ' ') }

// ------------------------------------------------------------------ HTML to paragraphs

private val VOID = setOf("img", "br", "hr", "input", "meta", "link", "source", "wbr", "embed", "col")
private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
private val BLOCKS = HEADINGS + setOf(
    "p", "div", "li", "ul", "ol", "blockquote", "hr", "table", "tr", "section", "article", "header", "footer", "aside", "pre", "dl", "dt", "dd",
)
/** Left out whole: pictures with their captions, media, code. */
private val SKIPPED = setOf(
    "figure", "figcaption", "script", "style", "iframe", "noscript", "svg", "video", "audio", "object", "form", "button",
)
/** Left out by class: captions, Global Voices' credits, SINC's pull quotes, share icons and related-article boxes. */
private val SKIPPED_CLASSES = listOf(
    "wp-caption", "gv-rss-footer", "post-gallery", "texto_destacado", "icones_articulo", "copy-link", "small_fotoderecha", "originally-published",
)
/** Left out by how a paragraph starts: links to other articles, newsletter notices, and code SINC leaves in its text. */
private val SKIPPED_STARTS = listOf("Leer más:", "¿Quiere recibir ", "Haga clic aquí", "(function")
/** The author of a related article, which SINC leaves loose after its box. */
private const val SINC_AUTHOR = "agenciasinc.es/Autor/"

/**
 * The text of an article's HTML as reader paragraphs: 'h' for headings, 'p' for the rest,
 * list items with a bullet, <br> as a line break.
 */
fun articleParagraphs(html: String): List<Paragraph> {
    val out = mutableListOf<Paragraph>()
    val sb = StringBuilder()
    var kind = 'p'
    var skipTag: String? = null    // inside an element that is left out...
    var skipDepth = 0              // ...at this nesting of the same tag

    fun flush() {
        val text = decodeEntities(sb.toString())
            .split('\n').joinToString("\n") { it.replace(SPACES, " ").trim() }
            .replace(BLANK_LINES, "\n").trim()
        sb.setLength(0)
        if (text.any { it.isLetterOrDigit() } && SKIPPED_STARTS.none { text.startsWith(it) }) {
            val n = out.size + 1
            out += Paragraph(n.toLong(), n, kind, text)
        }
    }

    var i = 0
    while (i < html.length) {
        val lt = html.indexOf('<', i)
        val textEnd = if (lt < 0) html.length else lt
        // Line breaks in the source are only spaces; <br> adds the real ones.
        if (skipTag == null) for (k in i until textEnd) sb.append(if (html[k] == '\n' || html[k] == '\r') ' ' else html[k])
        if (lt < 0) break
        if (html.startsWith("<!--", lt)) {
            val end = html.indexOf("-->", lt + 4)
            i = if (end < 0) html.length else end + 3
            continue
        }
        val next = html.getOrNull(lt + 1)
        if (next == null || !(next.isLetter() || next == '/' || next == '!' || next == '?')) {
            if (skipTag == null) sb.append('<')
            i = lt + 1
            continue
        }
        val gt = tagEnd(html, lt)
        val tag = html.substring(lt + 1, gt)
        i = (gt + 1).coerceAtMost(html.length)
        val closing = tag.startsWith("/")
        val name = tag.removePrefix("/").takeWhile { it.isLetterOrDigit() }.lowercase()
        val void = name in VOID || tag.endsWith("/")

        if (skipTag != null) {
            if (name == "p" && skipTag == "p" && !closing) {
                skipTag = null         // a <p> ends an unclosed one; read it below
            } else {
                if (name == skipTag && !void) skipDepth += if (closing) -1 else 1
                if (skipDepth == 0) skipTag = null
                continue
            }
        }
        val skip = name in SKIPPED || classOf(tag).let { c -> SKIPPED_CLASSES.any { it in c } } ||
            (name == "a" && SINC_AUTHOR in tag && sb.isBlank())
        if (!closing && !void && skip) {
            if (name in BLOCKS || name == "figure") flush()
            if (name == "script" || name == "style") {
                // Their content isn't markup.
                val end = html.indexOf("</$name", i, ignoreCase = true)
                i = if (end < 0) html.length else tagEnd(html, end) + 1
            } else {
                skipTag = name
                skipDepth = 1
            }
            continue
        }
        when {
            name == "br" -> sb.append('\n')
            name in BLOCKS -> {
                // A <p> inside a list item belongs to its bullet.
                if (sb.toString() != BULLET) flush()
                if (name in HEADINGS) kind = if (closing) 'p' else 'h'
                if (name == "li") { sb.setLength(0); if (!closing) sb.append(BULLET) }
            }
            name == "td" || name == "th" -> sb.append(' ')
        }
    }
    flush()
    return out
}

private const val BULLET = "• "
private val SPACES = Regex("[ \\t\\u00A0]+")
private val BLANK_LINES = Regex("\\n{2,}")
private val CLASS = Regex("\\bclass\\s*=\\s*(\"[^\"]*\"|'[^']*')", RegexOption.IGNORE_CASE)
private val ENTITY = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")

private fun classOf(tag: String): String = CLASS.find(tag)?.groupValues?.get(1).orEmpty()

/** Index of the '>' closing the tag that opens at [lt]; a '>' inside a quoted attribute doesn't count. */
private fun tagEnd(html: String, lt: Int): Int {
    var quote: Char? = null
    for (i in lt + 1 until html.length) {
        val c = html[i]
        when {
            quote != null -> if (c == quote) quote = null
            (c == '"' || c == '\'') && html[i - 1] == '=' -> quote = c
            c == '>' -> return i
        }
    }
    return html.length
}

private val NAMED = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
    "aacute" to "á", "eacute" to "é", "iacute" to "í", "oacute" to "ó", "uacute" to "ú", "uuml" to "ü", "ntilde" to "ñ",
    "Aacute" to "Á", "Eacute" to "É", "Iacute" to "Í", "Oacute" to "Ó", "Uacute" to "Ú", "Uuml" to "Ü", "Ntilde" to "Ñ",
    "iquest" to "¿", "iexcl" to "¡", "laquo" to "«", "raquo" to "»", "ldquo" to "“", "rdquo" to "”",
    "lsquo" to "‘", "rsquo" to "’", "ndash" to "–", "mdash" to "—", "hellip" to "…", "middot" to "·", "bull" to "•",
    "ordm" to "º", "ordf" to "ª", "deg" to "°", "euro" to "€", "ccedil" to "ç", "Ccedil" to "Ç",
)

private fun decodeEntities(s: String): String = ENTITY.replace(s) { m ->
    val e = m.groupValues[1]
    val code = when {
        e.startsWith("#x") || e.startsWith("#X") -> e.drop(2).toInt(16)
        e.startsWith("#") -> e.drop(1).toInt()
        else -> return@replace NAMED[e] ?: m.value
    }
    if (Character.isValidCodePoint(code) && code > 0) String(Character.toChars(code)) else ""
}
