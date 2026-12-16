package com.example.streamplayer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleTranslationClientTest {
    @Test fun acceptsHttpsBaseOrFullEndpoint() {
        assertEquals("https://subtitle.example/translate", SubtitleTranslationClient.endpoint("https://subtitle.example/").toString())
        assertEquals("https://subtitle.example:8443/language/translate",
            SubtitleTranslationClient.endpoint("https://subtitle.example:8443/language/translate").toString())
        listOf("http://subtitle.example", "file:///tmp/a", "https://u:p@subtitle.example/",
            "https://subtitle.example/?key=bad", "https://subtitle.example/#fragment").forEach {
            assertTrue(runCatching { SubtitleTranslationClient.endpoint(it) }.isFailure)
        }
    }

    @Test fun sendsOnlyCueStringsAndExplicitSettings() {
        val payload = JSONObject(SubtitleTranslationClient.request(listOf("ഒരു വരി", "Second cue"), "auto", "ml", "")
            .toString(Charsets.UTF_8))
        assertEquals(4, payload.length())
        assertFalse(payload.has("api_key"))
        assertEquals("auto", payload.getString("source"))
        assertEquals("ml", payload.getString("target"))
        assertEquals("ഒരു വരി", payload.getJSONArray("q").getString(0))
    }

    @Test fun parsesTranslatedCueBatchInOrderAndRejectsUnexpectedShape() {
        assertEquals(listOf("നമസ്കാരം", "നന്ദി"),
            SubtitleTranslationClient.response("""{"translatedText":["നമസ്കാരം","നന്ദി"]}""", 2))
        assertEquals(listOf("hello"), SubtitleTranslationClient.response("""{"translatedText":"hello"}""", 1))
        assertTrue(runCatching { SubtitleTranslationClient.response("""{"translatedText":[""]}""", 1) }.isFailure)
        assertTrue(runCatching { SubtitleTranslationClient.response("""{"translatedText":[123]}""", 1) }.isFailure)
        assertTrue(runCatching { SubtitleTranslationClient.response("""{"translatedText":["only one"]}""", 2) }.isFailure)
        assertTrue(runCatching { SubtitleTranslationClient.request(listOf("x".repeat(1001)), "en", "ml", "") }.isFailure)
    }
}
