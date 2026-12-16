package com.example.streamplayer

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import javax.net.ssl.HttpsURLConnection

/** LibreTranslate-compatible endpoint. No redirect, no logging, no media data in the request. */
internal object SubtitleTranslationClient {
    private const val MAX_RESPONSE_BYTES = 64 * 1024
    private val languageCode = Regex("[a-z]{2,3}(?:-[a-zA-Z]{2,8})?")

    fun endpoint(input: String): URI {
        val uri = URI(input.trim())
        require(uri.scheme.equals("https", true) && !uri.host.isNullOrEmpty() && uri.userInfo == null &&
            uri.rawQuery == null && uri.rawFragment == null && (uri.port == -1 || uri.port in 1..65535))
        val root = uri.path.trimEnd('/')
        val path = if (root.endsWith("/translate")) root else "$root/translate"
        return URI("https", null, uri.host, uri.port, path, null, null)
    }

    fun validLanguage(value: String) = languageCode.matches(value) && value != "auto"

    fun request(text: List<String>, source: String, target: String, key: String): ByteArray {
        require(text.isNotEmpty() && text.size <= 8 && text.all { it.isNotBlank() && it.length <= 1_000 })
        require((source == "auto" || validLanguage(source)) && validLanguage(target))
        require(key.length <= 512)
        return JSONObject().put("q", JSONArray(text)).put("format", "text")
            .put("source", source).put("target", target).apply {
                if (key.isNotEmpty()) put("api_key", key)
            }.toString().toByteArray(Charsets.UTF_8)
    }

    fun response(data: String, expected: Int): List<String> {
        val raw = JSONObject(data).get("translatedText")
        val result = when (raw) {
            is JSONArray -> (0 until raw.length()).map { raw.get(it) as? String ?: error("Invalid translation") }
            is String -> listOf(raw)
            else -> error("Invalid translation")
        }
        require(result.size == expected && result.all { it.isNotBlank() && it.length <= 4_000 })
        return result
    }

    fun connect(url: URI) = (url.toURL().openConnection() as HttpsURLConnection).apply {
        instanceFollowRedirects = false
        useCaches = false
        requestMethod = "POST"
        connectTimeout = 4_000
        readTimeout = 5_000
        setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        setRequestProperty("Accept", "application/json")
        setRequestProperty("Cache-Control", "no-store")
        doOutput = true
    }

    fun exchange(connection: HttpsURLConnection, body: ByteArray, expected: Int): List<String> {
        connection.setFixedLengthStreamingMode(body.size)
        connection.outputStream.use { it.write(body) }
        if (connection.responseCode != 200) {
            connection.errorStream?.close()
            error("Subtitle translation unavailable")
        }
        val bytes = connection.inputStream.use { stream ->
            val result = ByteArrayOutputStream()
            val buffer = ByteArray(4_096)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                require(result.size() + count <= MAX_RESPONSE_BYTES)
                result.write(buffer, 0, count)
            }
            result.toByteArray()
        }
        return response(String(bytes, Charsets.UTF_8), expected)
    }
}
