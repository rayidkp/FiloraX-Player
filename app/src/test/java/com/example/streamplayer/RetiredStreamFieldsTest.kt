package com.example.streamplayer

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class RetiredStreamFieldsTest {
    @Test fun sanitizesAllSavedEntriesWithoutLosingUrlsHistoryOrUnknownData() {
        val entry = """{"id":"v","url":"https://example.test/video.m3u8?foo=bar","cookie":"old-cookie",
            "license":"https://example.test/old-license","drmScheme":"old-scheme","referer":"https://example.test",
            "origin":"https://example.test","customUserAgent":"My UA","anotherField":"keep"}""".trimIndent()
        val raw = """{"version":1,"settings":{"anotherSetting":true},"home":$entry,
            "local":[$entry],"history":[{"entry":$entry,"positionMs":8245,"playedAt":19}],
            "playlists":[{"name":"List","items":[$entry]}]}""".trimIndent()
        val rewritten = requireNotNull(RetiredStreamFields.library(raw))
        val root = JSONObject(rewritten)
        val history = root.getJSONArray("history").getJSONObject(0)
        assertEquals(8245L, history.getLong("positionMs"))
        assertEquals(19L, history.getLong("playedAt"))
        assertEquals(true, root.getJSONObject("settings").getBoolean("anotherSetting"))
        val entries = listOf(
            root.getJSONObject("home"), root.getJSONArray("local").getJSONObject(0),
            history.getJSONObject("entry"),
            root.getJSONArray("playlists").getJSONObject(0).getJSONArray("items").getJSONObject(0),
        )
        entries.forEach { value ->
            assertEquals("https://example.test/video.m3u8?foo=bar", value.getString("url"))
            assertEquals("https://example.test", value.getString("referer"))
            assertEquals("https://example.test", value.getString("origin"))
            assertEquals("My UA", value.getString("customUserAgent"))
            assertEquals("keep", value.getString("anotherField"))
            for (key in listOf("cookie", "license", "drmScheme")) assertFalse(value.has(key))
        }
        assertNull(RetiredStreamFields.library(rewritten))
        val queue = requireNotNull(RetiredStreamFields.queue("[$entry]"))
        assertEquals(root.getJSONObject("home").toString(), JSONArray(queue).getJSONObject(0).toString())
        assertNull(RetiredStreamFields.queue(queue))
    }
}
