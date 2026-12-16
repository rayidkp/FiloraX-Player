package com.example.streamplayer

import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubDlClientTest {
    @Test fun searchOnlySendsEditedTitleAndSelectedFilters() {
        val calls = mutableListOf<Pair<URI, String?>>()
        val client = SubDlClient("mock-key") { uri, key, _ ->
            calls += uri to key
            val json = if (uri.path.endsWith("/movies/search")) {
                """{"results":[{"imdb_id":"tt12345","name":"A Title","type":"tv","year":2025}]}"""
            } else {
                """{"subtitles":[{"n_id":"abc","language":"Malayalam","release_name":"A Title"}]}"""
            }
            SubDlClient.Response(200, json.toByteArray())
        }
        val title = client.titles("A Title: Part Two").single()
        assertEquals(1, client.subtitles(title, "ml", 2, 3).size)
        assertEquals("q=A+Title%3A+Part+Two&limit=20", calls[0].first.rawQuery)
        assertEquals("imdb_id=tt12345&type=tv&languages=ml&season=2&episode=3", calls[1].first.rawQuery)
        assertTrue(calls.all { it.first.host == "api.subdl.com" && it.second == "mock-key" })
        assertFalse(SubDlClient.validQuery("https://example.com/movie?token=secret"))
        assertFalse(SubDlClient.validQuery("/storage/emulated/0/camera.mkv"))
    }

    @Test fun credentialsNeverFollowOfficialCdnRedirect() {
        val calls = mutableListOf<Pair<URI, String?>>()
        val client = SubDlClient("mock-key") { uri, key, _ ->
            calls += uri to key
            if (uri.host == "api.subdl.com") SubDlClient.Response(302, location = "https://dl.subdl.com/subtitle/abc/xyz")
            else SubDlClient.Response(200, "1\n00:00:01,000 --> 00:00:03,000\nHello\n".toByteArray())
        }
        val file = SubDlClient.FileChoice("English", URI("https://api.subdl.com/api/v2/subtitles/abc/download?format=file"), null)
        assertEquals("srt", client.download(file).extension)
        assertEquals("mock-key", calls[0].second)
        assertEquals("dl.subdl.com", calls[1].first.host)
        assertNull(calls[1].second)
    }

    @Test fun unofficialAndUnboundedDownloadsFailClosed() {
        var calls = 0
        val client = SubDlClient("mock-key") { _, _, limit ->
            calls++
            SubDlClient.Response(200, ByteArray(limit + 1))
        }
        val malicious = SubDlClient.FileChoice("bad", URI("https://dl.subdl.com.evil/subtitle/abc/xyz"), null)
        assertTrue(runCatching { client.download(malicious) }.isFailure)
        assertEquals(0, calls)
        val huge = SubDlClient.FileChoice("huge", URI("https://dl.subdl.com/subtitle/abc/xyz"), "srt")
        assertTrue(runCatching { client.download(huge) }.isFailure)
        assertEquals(1, calls)
    }
}
