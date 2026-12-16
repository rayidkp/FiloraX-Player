package com.example.streamplayer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NetworkSettingsMigrationTest {
    @Test fun preservesEffectiveLegacyAgentInSavedEntriesWithoutRewritingHeaders() {
        val json = """
            {
              "version":1,
              "settings":{"defaultUserAgent":"Custom","customUserAgent":"Saved UA","bufferMs":45000,"timeoutMs":9000},
              "playlists":[{"id":"p","name":"Saved","items":[
                {"id":"a","url":"https://example.test/a","userAgent":"", "cookie":"ssid=1","origin":"https://example.test","referer":"https://example.test/home","license":"https://example.test/key","drmScheme":"clearkey"},
                {"id":"b","url":"https://example.test/b","userAgent":"Custom","customUserAgent":"Own UA"},
                {"id":"c","url":"https://example.test/c","userAgent":"VLC"},
                {"id":"d","url":"https://example.test/d","userAgent":"Default"}
              ]}],
              "home":{"id":"e","url":"https://example.test/e","userAgent":"Custom"},
              "history":[{"entry":{"id":"f","url":"https://example.test/f","userAgent":""},"playedAt":1,"positionMs":10}]
            }
        """.trimIndent()
        val state = StreamJson.decode(json)
        val items = state.playlists.single().items
        assertEquals("Custom", items[0].userAgent)
        assertEquals("Saved UA", items[0].customUserAgent)
        assertEquals("https://example.test/home", items[0].referer)
        assertEquals("https://example.test", items[0].origin)
        assertEquals("Own UA", items[1].customUserAgent)
        assertEquals("VLC", items[2].userAgent)
        assertEquals("Default", items[3].userAgent)
        assertEquals("Saved UA", state.home?.customUserAgent)
        assertEquals("Saved UA", state.history.single().entry.customUserAgent)
        assertEquals(10L, state.history.single().positionMs)
        assertEquals(state, StreamJson.decode(StreamJson.encode(state)))
        val rewritten = JSONObject(StreamJson.encode(state))
        val exported = StreamJson.backup(state).getJSONArray("playlists")
            .getJSONObject(0).getJSONArray("items").getJSONObject(0)
        listOf("cookie", "license", "drmScheme").forEach { assertFalse(exported.has(it)) }
        val migratedSettings = rewritten.getJSONObject("settings")
        listOf("defaultUserAgent", "customUserAgent", "bufferMs", "timeoutMs").forEach {
            assertFalse(migratedSettings.has(it))
        }
    }

    @Test fun oldBackupDoesNotMigrateTheUsersUnrelatedCurrentDraft() {
        val backup = JSONObject("""
            {"version":1,"settings":{"defaultUserAgent":"Chrome Desktop"},
            "playlists":[{"id":"p","name":"Test","items":[{"id":"a","url":"https://example.test","userAgent":""}]}]}
        """.trimIndent())
        val draft = StreamEntry(url = "https://example.test/draft", userAgent = "Custom", customUserAgent = "Personal UA")
        val imported = StreamJson.restoreBackup(backup, LibraryState(home = draft))
        assertEquals("Chrome Desktop", imported.playlists.single().items.single().userAgent)
        assertEquals(draft, imported.home)
    }
}
