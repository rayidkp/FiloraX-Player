package com.example.streamplayer

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection
import org.json.JSONArray
import org.json.JSONObject

internal class SubDlClient(
    private val key: String,
    private val request: (URI, String?, Int) -> Response = ::get,
) {
    data class Title(val idParam: String, val id: String, val name: String, val year: Int, val tv: Boolean)
    data class FileChoice(val label: String, val uri: URI, val extension: String?)
    data class Download(val bytes: ByteArray, val extension: String)
    data class Response(val code: Int, val body: ByteArray = byteArrayOf(), val location: String? = null)

    fun titles(query: String): List<Title> {
        require(validQuery(query)) {
            "Enter a title or IMDb ID, not a URL or file path."
        }
        return json("/api/v2/movies/search", mapOf("q" to query, "limit" to "20"))
            .optJSONArray("results").objects().mapNotNull { item ->
                val imdb = item.optString("imdb_id").takeIf { it.matches(Regex("tt[0-9]{3,16}")) }
                val sd = item.optString("sd_id").takeIf { it.matches(Regex("(sd)?[0-9]{1,20}")) }
                val tmdb = item.optString("tmdb_id").takeIf { it.matches(Regex("[0-9]{1,16}")) }
                val id = imdb ?: sd ?: tmdb ?: return@mapNotNull null
                Title(
                    if (imdb != null) "imdb_id" else if (sd != null) "sd_id" else "tmdb_id",
                    id, item.text("name") ?: return@mapNotNull null, item.optInt("year"),
                    item.optString("type") == "tv",
                )
            }
    }

    fun subtitles(title: Title, language: String?, season: Int?, episode: Int?): List<FileChoice> {
        val params = linkedMapOf(title.idParam to title.id, "type" to if (title.tv) "tv" else "movie")
        if (language != null) params["languages"] = language
        if (title.tv && season != null) params["season"] = season.toString()
        if (title.tv && episode != null) params["episode"] = episode.toString()
        return json("/api/v2/subtitles/search", params)
            .optJSONArray("subtitles").objects().flatMap { entry ->
                val release = entry.text("release_name") ?: entry.text("name") ?: "Subtitle"
                val languageLabel = entry.text("language") ?: entry.text("lang")
                val label = listOfNotNull(languageLabel, release).joinToString(" · ")
                val files = entry.optJSONArray("unpack_files").objects()
                val apiFile = entry.text("n_id")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,96}")) }
                    ?.let { URI("https://$API/api/v2/subtitles/$it/download?format=file") }
                if (files.isNotEmpty()) {
                    files.mapNotNull { file ->
                        val name = file.text("file_name") ?: file.text("filename") ?: file.text("name") ?: return@mapNotNull null
                        val extension = name.substringAfterLast('.', "").lowercase().takeIf { it in SUPPORTED }
                            ?: return@mapNotNull null
                        val uri = (apiFile.takeIf { files.size == 1 } ?: directDownload(file.text("url")))
                            ?: return@mapNotNull null
                        FileChoice("$label\n$name", uri, extension)
                    }
                } else {
                    if (apiFile == null) emptyList()
                    else listOf(FileChoice(label, apiFile, null))
                }
            }.distinctBy { it.uri }.take(60)
    }

    fun download(file: FileChoice): Download {
        var uri = file.uri
        repeat(4) {
            check(downloadAllowed(uri)) { "Unsupported subtitle download link." }
            val response = request(uri, key.takeIf { uri.host == API }, MAX_SUBTITLE_BYTES)
            if (response.code in REDIRECTS) {
                uri = runCatching { uri.resolve(response.location ?: "").normalize() }
                    .getOrElse { error("Invalid subtitle redirect.") }
            } else {
                checkStatus(response.code)
                check(response.body.size in 1..MAX_SUBTITLE_BYTES) { "Subtitle is empty or too large." }
                // Detect supported text without changing the bytes or their original encoding.
                val sample = response.body.copyOfRange(0, minOf(response.body.size, 32 * 1024))
                val text = when {
                    sample.size > 1 && sample[0] == 0xFF.toByte() && sample[1] == 0xFE.toByte() ->
                        String(sample, Charsets.UTF_16LE).trimStart('\uFEFF')
                    sample.size > 1 && sample[0] == 0xFE.toByte() && sample[1] == 0xFF.toByte() ->
                        String(sample, Charsets.UTF_16BE).trimStart('\uFEFF')
                    else -> String(sample, Charsets.UTF_8).trimStart('\uFEFF')
                }
                val extension = when {
                    text.startsWith("WEBVTT") -> "vtt"
                    SRT.containsMatchIn(text) -> "srt"
                    else -> error("This download is not a supported SRT or VTT subtitle.")
                }
                return Download(response.body, extension)
            }
        }
        error("Too many subtitle redirects.")
    }

    private fun json(path: String, params: Map<String, String>): JSONObject {
        val query = params.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val result = request(URI("https://$API$path?$query"), key, MAX_JSON_BYTES)
        checkStatus(result.code)
        check(result.body.size in 1..MAX_JSON_BYTES) { "Invalid response from SubDL." }
        return JSONObject(String(result.body, Charsets.UTF_8))
    }

    companion object {
        private const val API = "api.subdl.com"
        private const val CDN = "dl.subdl.com"
        private const val MAX_JSON_BYTES = 1_500_000
        private const val MAX_SUBTITLE_BYTES = 2_000_000
        private val SUPPORTED = setOf("srt", "vtt")
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
        private val SRT = Regex("(?m)^\\s*\\d{1,3}:\\d\\d:\\d\\d[,.]\\d{3}\\s+-->\\s+\\d{1,3}:\\d\\d:\\d\\d[,.]\\d{3}")
        private val downloadPath = Regex("/api/v2/subtitles/[A-Za-z0-9_-]{1,96}/download")
        private val directPath = Regex("/subtitle/[A-Za-z0-9_-]{1,96}/[A-Za-z0-9_-]{1,96}")

        fun validQuery(value: String): Boolean =
            value.length in 2..120 && value.none { it.isISOControl() || it == '/' || it == '\\' } &&
                !value.startsWith("file:", true) && !value.startsWith("content:", true) &&
                !value.startsWith("http:", true) && !value.startsWith("https:", true)

        private fun directDownload(value: String?): URI? {
            if (value == null) return null
            val uri = runCatching { URI(value) }.getOrNull() ?: return null
            val absolute = if (uri.isAbsolute) uri else URI("https://$CDN").resolve(uri)
            return absolute.takeIf { it.host == CDN && downloadAllowed(it) }
        }

        private fun downloadAllowed(uri: URI) =
            uri.scheme == "https" && uri.userInfo == null && uri.fragment == null && uri.port in setOf(-1, 443) &&
                when (uri.host) {
                    API -> downloadPath.matches(uri.path.orEmpty()) && uri.rawQuery == "format=file"
                    CDN -> directPath.matches(uri.path.orEmpty()) && uri.rawQuery == null
                    else -> false
                }

        private fun checkStatus(code: Int) {
            check(code in 200..299) {
                when (code) {
                    401, 403 -> "SubDL did not accept the API key."
                    404 -> "This subtitle is no longer available."
                    429 -> "SubDL's usage limit was reached. Try again later."
                    else -> "SubDL is unavailable (HTTP $code)."
                }
            }
        }

        private fun get(uri: URI, key: String?, limit: Int): Response {
            val c = uri.toURL().openConnection() as HttpsURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 10_000
                c.readTimeout = 10_000
                c.useCaches = false
                c.setRequestProperty("Cookie", "")
                if (key != null && uri.host == API) c.setRequestProperty("Authorization", "Bearer $key")
                val code = c.responseCode
                if (code !in 200..299) return Response(code, location = c.getHeaderField("Location"))
                check(c.contentLengthLong <= limit) { "The response is too large." }
                return Response(code, c.inputStream.use { readBounded(it, limit) })
            } finally {
                c.disconnect()
            }
        }

        private fun readBounded(input: InputStream, limit: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) return out.toByteArray()
                check(out.size() + read <= limit) { "The response is too large." }
                out.write(buffer, 0, read)
            }
        }

        private fun JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else (0 until minOf(length(), 100)).mapNotNull(::optJSONObject)
        private fun JSONObject.text(name: String): String? =
            if (isNull(name)) null else optString(name).take(220).takeIf(String::isNotBlank)
    }
}
