package com.example.streamplayer

import java.net.URI
import java.time.OffsetDateTime
import kotlin.math.roundToLong

internal data class PreviewTiles(val width: Int, val height: Int, val cols: Int, val rows: Int, val intervalMs: Long)
internal data class PreviewImage(val uri: URI, val tiles: PreviewTiles?, val tile: Int)

/** Deliberately supports only the public JPEG subset of the HLS Image Media Playlist spec. */
internal object HlsPreviewPlaylist {
    data class Segment(val uri: URI, val fromMs: Long, val wallMs: Long?, val durationMs: Long, val tiles: PreviewTiles?)
    data class Index(val segments: List<Segment>, val ended: Boolean, val durationMs: Long) {
        fun imageAt(timeMs: Long, windowStartMs: Long?): PreviewImage? {
            if (windowStartMs == null && !ended) return null
            val target = windowStartMs?.plus(timeMs) ?: timeMs
            val segment = segments.firstOrNull {
                val start = if (windowStartMs == null) it.fromMs else it.wallMs ?: return@firstOrNull false
                target >= start && target - start < it.durationMs
            } ?: return null
            val start = if (windowStartMs == null) segment.fromMs else requireNotNull(segment.wallMs)
            val tile = segment.tiles?.let {
                val i = (target - start) / it.intervalMs
                if (i >= it.cols * it.rows) return null
                i.toInt()
            } ?: 0
            return PreviewImage(segment.uri, segment.tiles, tile)
        }
    }

    fun publicHttps(raw: String): URI? {
        if (raw.length !in 1..2048 || '\\' in raw) return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        return uri.takeIf {
            it.scheme.equals("https", true) && it.host?.contains('.') == true &&
                it.rawUserInfo == null && it.rawQuery == null && it.rawFragment == null &&
                it.port in setOf(-1, 443) && !it.host.endsWith(".local", true)
        }
    }

    fun sameOrigin(base: URI, reference: String): URI? {
        val resolved = runCatching { base.resolve(reference) }.getOrNull() ?: return null
        val url = publicHttps(resolved.toString()) ?: return null
        return url.takeIf { it.host.equals(base.host, true) }
    }

    fun advertised(master: URI, tags: List<String>): URI? = tags.asSequence()
        .filter { it.startsWith("#EXT-X-IMAGE-STREAM-INF:") }
        .map { attrs(it.substringAfter(':')) }
        .filter { it["CODECS"].equals("jpeg", true) }
        .mapNotNull { it["URI"]?.let { reference -> sameOrigin(master, reference) } }
        .firstOrNull()

    fun read(base: URI, body: String): Index? {
        val lines = body.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        if (lines.firstOrNull() != "#EXTM3U" || "#EXT-X-IMAGES-ONLY" !in lines ||
            lines.any { it.startsWith("#EXT-X-KEY:") || it.startsWith("#EXT-X-SESSION-KEY:") ||
                it.startsWith("#EXT-X-BYTERANGE:") || it.startsWith("#EXT-X-SKIP:") ||
                it.startsWith("#EXT-X-MAP:") }) return null
        val out = ArrayList<Segment>()
        var wall: Long? = null
        var from = 0L
        var duration: Long? = null
        var tile: PreviewTiles? = null
        var gap = false
        var skipImage = false
        for (line in lines) when {
            line.startsWith("#EXT-X-PROGRAM-DATE-TIME:") ->
                wall = runCatching { OffsetDateTime.parse(line.substringAfter(':')).toInstant().toEpochMilli() }.getOrNull()
            line.startsWith("#EXTINF:") ->
                duration = millis(line.substringAfter(':').substringBefore(','))
            line == "#EXT-X-DISCONTINUITY" -> wall = null
            line == "#EXT-X-GAP" -> gap = true
            line.startsWith("#EXT-X-TILES:") -> {
                tile = tiles(attrs(line.substringAfter(':')))
                skipImage = tile == null
            }
            !line.startsWith('#') -> {
                val span = duration ?: return null
                val url = sameOrigin(base, line)
                if (url != null && !gap && !skipImage) out += Segment(url, from, wall, span, tile)
                from += span
                wall = wall?.plus(span)
                gap = false
                skipImage = false
                duration = null
                tile = null
            }
        }
        if (out.isEmpty()) return null
        return Index(out, "#EXT-X-ENDLIST" in lines, from)
    }

    private fun tiles(params: Map<String, String>): PreviewTiles? {
        fun dims(key: String): Pair<Int, Int>? {
            val values = params[key]?.split('x') ?: return null
            if (values.size != 2) return null
            return (values[0].toIntOrNull() ?: return null) to (values[1].toIntOrNull() ?: return null)
        }
        val (w, h) = dims("RESOLUTION") ?: return null
        val (c, r) = dims("LAYOUT") ?: return null
        val period = millis(params["DURATION"] ?: return null) ?: return null
        if (w !in 1..1024 || h !in 1..1024 || c !in 1..16 || r !in 1..16 ||
            w * c > 4096 || h * r > 4096 || w.toLong() * h * c * r > 2_500_000L) return null
        return PreviewTiles(w, h, c, r, period)
    }

    private fun millis(raw: String): Long? = raw.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.001..3600.0 }
        ?.let { (it * 1000).roundToLong() }

    private val fields = Regex("""([A-Z0-9-]+)=(?:"([^"]*)"|([^,]+))""")
    private fun attrs(raw: String): Map<String, String> = fields.findAll(raw)
        .associate { it.groupValues[1] to it.groupValues[2].ifEmpty { it.groupValues[3] } }
}
