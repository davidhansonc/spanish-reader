package app.spanishreader.data

import app.spanishreader.data.NewsTopic.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class NewsTopicsTest {

    @Test fun regionsByName() {
        assertEquals(setOf(US, LATIN_AMERICA), regionsIn("El Ejército de EE.UU. se prepara para posibles ataques contra Cuba"))
        assertEquals(setOf(EUROPE), regionsIn("La UE y los ucranianos"))
        assertEquals(setOf(INTERNATIONAL), regionsIn("Un bebé muere de hipotermia en Gaza"))
        assertEquals(emptySet<NewsTopic>(), regionsIn("Reunión en Valencia: qué sucede, según el curso"))   // not "UE", "Reino", "ruso"
    }

    @Test fun internationalFollowsFromRegions() {
        assertEquals(setOf(EUROPE, INTERNATIONAL), withInternational(setOf(EUROPE)))
        assertEquals(setOf(US, LATIN_AMERICA, INTERNATIONAL), withInternational(setOf(US, LATIN_AMERICA)))
        assertEquals(setOf(US), withInternational(setOf(US)))
    }

    @Test fun feedLabels() {
        val a = parseFeed(
            """<rss><channel><item><title>Primarias en Ohio</title><link>https://example.org/a</link>
            <pubDate>Thu, 17 Dec 2026 09:00:03 +0100</pubDate><description>La campaña de los partidos.</description>
            <category><![CDATA[Política]]></category><category>EE.UU</category><category>Noticia</category></item></channel></rss>""", "pressenza",
        ).single()
        assertEquals(setOf(POLITICS, US), a.topics)
    }

    @Test fun democracyNow() {
        assertEquals(
            listOf(LocalDate.of(2026, 12, 23), LocalDate.of(2026, 12, 22)),
            democracyNowDays(
                "<link>https://www.democracynow.org/shows/2026/12/21</link><link>https://www.democracynow.org/shows/2026/12/23</link>" +
                    "<link>https://www.democracynow.org/shows/2026/12/22</link>", 2,
            ),
        )
        val day = LocalDate.of(2026, 12, 3)
        val page = """<h1>Titulares</h1><div class="headline" id="uno"><h2>El <span class="caps">ICE</span> despide a un agente</h2>
            <div class="social"><a title="x" href="y"></a><button>Copiar</button></div><div class="headline_body"><div class="headline_summary">
            <p>En Maine, un agente.</p><blockquote><p><strong>Ana</strong>: &#8220;Sí&#8221;.</p></blockquote><p><a href="z">Haga clic aquí</a> para ver.</p>
            <div class="topics"><div class="label">Temas:</div><ul><li><a data-x="Topic" href="/es/temas/ice">Inmigración</a></li></ul></div></div></div></div>
            <div class="headline" id="dos"><h2>Muere un bebé</h2><div class="headline_body"><div class="headline_summary"><p>El frío.</p>
            <div class="topics"><ul><li><a href="/es/temas/gaza">Gaza</a></li></ul></div></div></div></div>
            <div class="headline" id="tres"><h2>Liberan a una familia</h2><div class="headline_body"><div class="headline_summary"><p>Texto.</p>
            <div class="topics"><ul><li><a href="/es/temas/m">México</a></li><li><a href="/es/temas/i">Inmigración</a></li></ul></div></div></div></div><div class="fine_print">License</div>"""
        val (one, two, three) = parseDemocracyNow(page, day, DEMOCRACY_NOW)
        assertEquals("El ICE despide a un agente", one.title)
        assertEquals("https://www.democracynow.org/es/2026/12/3/titulares/uno", one.link)
        assertEquals(listOf("En Maine, un agente.", "Ana: “Sí”."), one.paragraphs.map { it.text })
        assertEquals(setOf(POLITICS, US), one.topics)
        assertEquals(setOf(POLITICS, INTERNATIONAL), two.topics)
        assertEquals(setOf(POLITICS, US, LATIN_AMERICA, INTERNATIONAL), three.topics)
        assertEquals(0, parseDemocracyNow("<h1>Titulares</h1>", day, DEMOCRACY_NOW).size)
    }
}
