package app.spanishreader.data

import java.time.LocalDate
import java.time.ZoneOffset

/*
 * Democracy Now! en Español has no feed of its written news. Each weekday's headlines are one page,
 * /es/<year>/<month>/<day>/titulares, with a dozen short articles and their topics. Its podcast feed
 * tells which days there was a program.
 */

private const val DN_SITE = "https://www.democracynow.org"
private val SHOW = Regex("democracynow\\.org/shows/(\\d{4})/(\\d{1,2})/(\\d{1,2})")
private const val HEADLINE = "<div class=\"headline\" id=\""
/** Its topics that are about the United States, whatever country the people come from. */
private val DOMESTIC = setOf("Inmigración", "Derechos de los inmigrantes", "Deportaciones masivas", "Departamento de Seguridad Nacional")
private val DN_TOPIC = Regex("href=\"/es/temas/[^\"]*\">([^<]*)<")

/** The newest [count] days with a program, from the podcast feed. */
fun democracyNowDays(podcastFeed: String, count: Int): List<LocalDate> =
    SHOW.findAll(podcastFeed).mapNotNull { m ->
        val (y, mo, d) = m.destructured
        runCatching { LocalDate.of(y.toInt(), mo.toInt(), d.toInt()) }.getOrNull()
    }.distinct().sortedDescending().take(count).toList()

fun democracyNowUrl(day: LocalDate) = "$DN_SITE/es/${day.year}/${day.monthValue}/${day.dayOfMonth}/titulares"

/** The headlines of one day's page; none if the page isn't written yet. */
fun parseDemocracyNow(html: String, day: LocalDate, source: String): List<NewsArticle> {
    val published = day.atTime(13, 0).toInstant(ZoneOffset.UTC).toEpochMilli()     // 8:00 in New York
    return html.split(HEADLINE).drop(1).mapNotNull { part ->
        val id = part.substringBefore('"')
        val title = plainText(part.substringAfter("<h2>", "").substringBefore("</h2>"))
        val body = part.substringAfter("<div class=\"headline_summary\">", "")
            .substringBefore("<div class=\"topics\">").substringBefore("<div class=\"fine_print")
        val paragraphs = articleParagraphs(body)
        if (id.isEmpty() || title.isEmpty() || paragraphs.isEmpty()) return@mapNotNull null
        val labels = DN_TOPIC.findAll(part).map { plainText(it.groupValues[1]) }.toList()
        val named = regionsIn((listOf(title) + labels).joinToString(" · ")) +
            if (labels.any { it in DOMESTIC }) setOf(NewsTopic.US) else emptySet()
        val abroad = named - NewsTopic.US
        NewsArticle(
            source = source,
            link = "${democracyNowUrl(day)}/$id",
            title = title,
            author = "",
            published = published,
            summary = paragraphs.first().text.replace('\n', ' '),
            paragraphs = paragraphs,
            // A New York newsroom: what names no other country is about the United States.
            topics = topicsOfLabels(labels) + NewsTopic.POLITICS +
                if (abroad.isEmpty()) setOf(NewsTopic.US) else named + NewsTopic.INTERNATIONAL,
        )
    }
}
