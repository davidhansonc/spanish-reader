package app.spanishreader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.time.Instant

/** Small feeds shaped like the real ones (see NEWS_SOURCES). */
class NewsFeedTest {

    private fun texts(html: String) = articleParagraphs(html).map { "${it.kind}:${it.text}" }

    @Test fun rssWithFullText() {
        val a = parseFeed(
            """<?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/" xmlns:dc="http://purl.org/dc/elements/1.1/"
                 xmlns:atom="http://www.w3.org/2005/Atom"><channel><title>Canal</title>
            <atom:link href="https://example.org/feed/" rel="self"/>
            <item><title>Elecciones &#038; pactos</title><link>https://example.org/a/</link>
              <dc:creator><![CDATA[Ana Ruiz]]></dc:creator><pubDate>Fri, 25 Dec 2026 06:00:49 +0000</pubDate>
              <description><![CDATA[<p>Un resumen&#8230;</p>]]></description>
              <content:encoded><![CDATA[<p>Primero.</p>
                <p>Segundo.</p><p><a href="https://example.org/author/ana/">Ana Ruiz</a></p>]]></content:encoded></item>
            <item><title>Sin fecha</title><link>https://example.org/b/</link><description>x</description></item>
            </channel></rss>""", "pressenza",
        ).single()
        assertEquals("Elecciones & pactos", a.title)
        assertEquals("https://example.org/a/", a.link)
        assertEquals("Ana Ruiz", a.author)
        assertEquals("Un resumen…", a.summary)
        assertEquals(Instant.parse("2026-12-25T06:00:49Z").toEpochMilli(), a.published)
        assertEquals(listOf("Primero.", "Segundo."), a.paragraphs.map { it.text })
    }

    @Test fun atomWithEscapedHtml() {
        val a = parseFeed(
            """<feed xmlns="http://www.w3.org/2005/Atom" xmlns:foaf="http://xmlns.com/foaf/0.1/">
            <link rel="self" href="https://example.org/feed"/>
            <entry><id>tag:x,2011:article/1</id><published>2026-12-23T18:22:28Z</published>
              <link rel="alternate" type="text/html" href="https://example.org/1"/><title>Título</title>
              <content type="html">&lt;figure&gt;&lt;figcaption&gt;Pie&lt;/figcaption&gt;&lt;/figure&gt;&lt;p&gt;Texto.&lt;/p&gt;</content>
              <summary>Resumen</summary>
              <author><name>Luis Gil, Universidad de Vigo</name></author><author><name>Eva Sanz</name></author></entry>
            </feed>""", "conversation",
        ).single()
        assertEquals("https://example.org/1", a.link)
        assertEquals("Luis Gil, Universidad de Vigo; Eva Sanz", a.author)
        assertEquals(listOf("Texto."), a.paragraphs.map { it.text })
    }

    @Test fun summaryStandsInForMissingText() {
        val a = parseFeed(
            """<rss><channel><item><title>T</title><link>https://example.org/a</link>
            <pubDate>Thu, 17 Dec 2026 09:00:03 +0100</pubDate><description>Solo esto.</description></item></channel></rss>""", "sinc",
        ).single()
        assertEquals(listOf("Solo esto."), a.paragraphs.map { it.text })
    }

    @Test fun rejectsWhatIsNotAFeed() {
        assertThrows(IOException::class.java) { parseFeed("<!DOCTYPE html><html></html>", "x") }
        assertThrows(IOException::class.java) { parseFeed("<html></html>", "x") }
        assertThrows(IOException::class.java) { parseFeed("<rss><channel>", "x") }
    }

    @Test fun headingsListsAndBreaks() = assertEquals(
        listOf("h:La crisis", "p:Uno\ndos y tres", "p:• primero", "p:• segundo", "p:Fin"),
        texts("<h2>La <strong>crisis</strong></h2>\n<p>Uno<br/>dos\n  y&nbsp;tres</p><ul>\n<li>primero</li><li><p>segundo</p></li></ul>Fin"),
    )

    @Test fun leavesOutCaptionsCodeAndCredits() = assertEquals(
        listOf("p:Antes", "p:Después", "p:Último"),
        texts(
            """<p>Antes</p><div class="wp-caption x"><div><img src="a.jpg" alt="a > b"></div><p class="wp-caption-text">Foto</p></div>
            <script>if (a < b) document.write("<p>no</p>")</script><p>Después</p>
            <p class="texto_destacado_central_p">Cita<p>Último</p><!-- <p>no</p> -->
            <hr><p><em><strong>Leer más: <a href="#">Otro artículo</a></strong></em></p><hr>
            <div class='gv-rss-footer'><div class='text-credits-section'>Escrito por</div>Fuente</div>""",
        ),
    )

    /** As in SINC's feed: a pull quote's share script without its tag, then a related article's author. */
    @Test fun leavesOutLooseScriptAndRelatedAuthor() = assertEquals(
        listOf("p:Uno, según Eva.", "p:Dos"),
        texts(
            """<p>Uno, según <a href="https://www.agenciasinc.es/Autor/Eva">Eva</a>.</p><p class="texto_destacado_central_p">Cita</p>
            (function () { const f = t => t; })();
            <a href="/x" class="small_fotoderecha_titulo"><h3 class="small_fotoderecha_titulo">Otro</h3></a>
            <a href="https://www.agenciasinc.es/Autor/SINC"> SINC </a>
            <p>Dos</p><p>¿Quiere recibir más artículos como este? Suscríbase</p>""",
        ),
    )

    @Test fun leavesOutEnglishArticles() {
        fun feed(text: String) = """<rss><channel><item><title>T</title><link>https://example.org/a</link>
            <pubDate>Thu, 17 Dec 2026 09:00:03 +0100</pubDate><description>$text</description></item></channel></rss>"""
        assertEquals(0, parseFeed(feed("This is the history of trade in the ancient world."), "conversation").size)
        assertEquals(1, parseFeed(feed("Esta es la historia del comercio en el mundo antiguo."), "conversation").size)
    }

    @Test fun entitiesAndStrayMarkup() = assertEquals(
        listOf("p:¿Qué? 3 < 5 & «sí» 😀 &foo;"),
        texts("<p>&iquest;Qu&eacute;? 3 < 5 &amp; &laquo;s&#237;&raquo; &#x1F600; &foo;</p><p>&nbsp;</p>"),
    )
}
