package com.example.streamplayer

import java.net.URI
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class HlsPreviewPlaylistTest {
    private val master = URI("https://test.example/video/master.m3u8")
    private val image = URI("https://test.example/video/image/media.m3u8")

    @Test fun onlySameOriginNamedJpegPlaylistIsAccepted() {
        assertEquals(image, HlsPreviewPlaylist.advertised(master, listOf(
            "#EXT-X-IMAGE-STREAM-INF:CODECS=\"jpeg\",URI=\"https://unrelated.example/steal.m3u8\"",
            "#EXT-X-IMAGE-STREAM-INF:CODECS=\"png\",URI=\"wrong.m3u8\"",
            "#EXT-X-IMAGE-STREAM-INF:CODECS=\"jpeg\",URI=\"image/media.m3u8\"",
        )))
        for (url in listOf("http://test.example/a", "https://name:test@test.example/a",
            "https://test.example/a?auth=example", "https://test.example:444/a", "https://test.example/a#token")) {
            assertNull(HlsPreviewPlaylist.publicHttps(url))
        }
    }

    @Test fun usesWallClockForLiveAndNeverGuessesMissingAnchorsOrGaps() {
        val plan = HlsPreviewPlaylist.read(image, """
            #EXTM3U
            #EXT-X-IMAGES-ONLY
            #EXTINF:2,
            old.jpg
            #EXT-X-PROGRAM-DATE-TIME:2026-12-17T01:00:00.000Z
            #EXTINF:4,
            #EXT-X-TILES:RESOLUTION=160x90,LAYOUT=2x2,DURATION=1.0
            sheet.jpg
            #EXT-X-GAP
            #EXTINF:2,
            missing.jpg
            #EXT-X-DISCONTINUITY
            #EXTINF:2,
            unknown.jpg
        """.trimIndent())!!
        val wall = Instant.parse("2026-12-17T01:00:00Z").toEpochMilli()
        assertEquals(URI("https://test.example/video/image/sheet.jpg"), plan.imageAt(2_900, wall)?.uri)
        assertEquals(2, plan.imageAt(2_900, wall)?.tile)
        assertNull(plan.imageAt(0, null))
        assertNull(plan.imageAt(5_000, wall))
        assertNull(plan.imageAt(6_500, wall))
        assertNull(plan.imageAt(0, wall - 1000))
    }

    @Test fun skipsSignedImagesAndRejectsEncryptedPlaylists() {
        val upstream = """
            #EXTM3U
            #EXT-X-IMAGES-ONLY
            #EXTINF:3,
            signed.jpg?access=example
            #EXTINF:3,
            plain.jpg
            #EXT-X-ENDLIST
        """.trimIndent()
        val plan = HlsPreviewPlaylist.read(image, upstream)!!
        assertNull(plan.imageAt(500, null))
        assertEquals("plain.jpg", plan.imageAt(4500, null)?.uri?.path?.substringAfterLast('/'))
        assertNull(HlsPreviewPlaylist.read(image, upstream.replace("#EXTINF:3,", "#EXT-X-KEY:METHOD=AES-128\n#EXTINF:3,")))
    }
}
