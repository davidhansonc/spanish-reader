package app.spanishreader.data

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleTranslateTest {

    private val sent = mutableListOf<JSONObject>()

    /** Google as it answers: with the language it found when it wasn't told one. */
    private fun google(detected: String) = GoogleTranslate { body ->
        sent += body
        val t = JSONObject().put("translatedText", "${body.optString("source", detected)}>${body.getString("target")}")
        if (!body.has("source")) t.put("detectedSourceLanguage", detected)
        JSONObject().put("data", JSONObject().put("translations", JSONArray().put(t)))
    }

    @Test fun spanishTakesOneRequest() = runBlocking {
        assertEquals(Translation(Lang.Spanish, "es>en"), google("es").translate(" casa grande "))
        assertEquals("casa grande", sent.single().getString("q"))
    }

    @Test fun englishGoesToSpanish() = runBlocking {
        assertEquals(Translation(Lang.English, "en>es"), google("en").translate("red wine"))
    }

    @Test fun anotherLanguageIsReadAsSpanish() = runBlocking {
        assertEquals(Translation(Lang.Spanish, "es>en"), google("gl").translate("a casa"))
    }

    @Test fun chosenDirectionIsKept() = runBlocking {
        assertEquals(Translation(Lang.English, "en>es"), google("es").translate("no me gusta", Lang.English))
        assertEquals(1, sent.size)
    }

    @Test fun onlyMoreThanOneWordIsAPhrase() {
        listOf("", "casa", " ¡casa! ", "don't", "Sr.").forEach { assertFalse(it, GoogleTranslate.isPhrase(it)) }
        listOf("red wine", "a pesar de", "¿qué tal?").forEach { assertTrue(it, GoogleTranslate.isPhrase(it)) }
    }

    @Test fun errorsSayWhatGoogleSaid() {
        assertEquals(
            "Google: API key not valid.",
            GoogleTranslate.errorMessage(400, """{"error":{"code":400,"message":"API key not valid."}}"""),
        )
        assertEquals("Google Translate didn't answer (HTTP 502).", GoogleTranslate.errorMessage(502, "<html>"))
    }
}
