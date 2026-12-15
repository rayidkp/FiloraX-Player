package com.example.streamplayer

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object StreamJson {
    fun entry(e: StreamEntry) = JSONObject().apply {
        put("id", e.id); put("url", e.url); put("title", e.title)
        put("cookie", e.cookie); put("referer", e.referer); put("origin", e.origin)
        put("license", e.license); put("userAgent", e.userAgent)
        put("customUserAgent", e.customUserAgent); put("drmScheme", e.drmScheme)
        put("subtitleUri", e.subtitleUri)
    }
    fun entry(o: JSONObject) = StreamEntry(
        id = id(o), url = o.getString("url"), title = o.optString("title"),
        cookie = o.optString("cookie"), referer = o.optString("referer"), origin = o.optString("origin"),
        license = o.optString("license"), userAgent = o.optString("userAgent", "Default"),
        customUserAgent = o.optString("customUserAgent"), drmScheme = o.optString("drmScheme", "widevine"),
        subtitleUri = o.optString("subtitleUri"),
    )
    fun playlist(p: StreamPlaylist) = JSONObject().apply {
        put("id", p.id); put("name", p.name); put("items", JSONArray(p.items.map(::entry)))
    }
    fun playlist(o: JSONObject) = StreamPlaylist(
        id = id(o), name = o.getString("name"), items = readList(o.optJSONArray("items"), ::entry),
    )
    private fun settings(s: AppSettings) = JSONObject().apply {
        put("theme", s.theme); put("defaultUserAgent", s.defaultUserAgent); put("customUserAgent", s.customUserAgent)
        put("bufferMs", s.bufferMs); put("timeoutMs", s.timeoutMs); put("decoder", s.decoder)
        put("autoplayNext", s.autoplayNext); put("resumePlayback", s.resumePlayback); put("backgroundPlay", s.backgroundPlay)
        put("subtitleLanguage", s.subtitleLanguage); put("audioLanguage", s.audioLanguage); put("localSort", s.localSort)
        put("palette", s.palette)
        put("controllerLayoutVersion", 2)
        put("hiddenPlayerShortcuts", JSONArray(s.hiddenPlayerShortcuts.sorted()))
    }
    private fun settings(o: JSONObject) = AppSettings(
        theme = o.optString("theme", "dark"),
        defaultUserAgent = o.optString("defaultUserAgent", "Default"),
        customUserAgent = o.optString("customUserAgent"), bufferMs = o.optInt("bufferMs", 30_000).coerceIn(5_000, 120_000),
        timeoutMs = o.optInt("timeoutMs", 15_000).coerceIn(3_000, 90_000), decoder = o.optString("decoder", "auto"),
        autoplayNext = o.optBoolean("autoplayNext", true), resumePlayback = o.optBoolean("resumePlayback", true),
        backgroundPlay = o.optBoolean("backgroundPlay", false), subtitleLanguage = o.optString("subtitleLanguage"),
        audioLanguage = o.optString("audioLanguage"), localSort = o.optString("localSort", "name"),
        palette = o.optString("palette", "classic").takeIf(playerPaletteLabels::containsKey) ?: "classic",
        hiddenPlayerShortcuts = o.optJSONArray("hiddenPlayerShortcuts")?.let { stored ->
            val hidden = (0 until stored.length()).mapNotNull { stored.opt(it) as? String }.toSet()
            if (o.optInt("controllerLayoutVersion") < 2 && hidden == legacyDefaultHiddenShortcuts) {
                defaultHiddenPlayerShortcuts
            } else hidden.intersect(configurablePlayerShortcutIds)
        } ?: defaultHiddenPlayerShortcuts,
    )
    fun backup(s: LibraryState) = JSONObject().apply {
        put("version", 1); put("settings", settings(s.settings)); put("playlists", JSONArray(s.playlists.map(::playlist)))
    }
    fun restoreBackup(o: JSONObject, current: LibraryState): LibraryState {
        require(o.getInt("version") == 1)
        return current.copy(settings = settings(o.getJSONObject("settings")),
            playlists = readList(o.getJSONArray("playlists"), ::playlist))
    }
    fun encode(s: LibraryState) = backup(s).apply {
        put("home", s.home?.let(::entry) ?: JSONObject.NULL)
        put("local", JSONArray(s.local.map(::entry)))
        put("history", JSONArray(s.history.map {
            JSONObject().put("entry", entry(it.entry)).put("playedAt", it.playedAt).put("positionMs", it.positionMs)
        }))
    }.toString()
    fun decode(raw: String): LibraryState {
        val o = JSONObject(raw)
        return restoreBackup(o, LibraryState()).copy(
            home = o.optJSONObject("home")?.let(::entry),
            local = readList(o.optJSONArray("local"), ::entry),
            history = readList(o.optJSONArray("history")) { h ->
                HistoryEntry(entry(h.getJSONObject("entry")), h.getLong("playedAt"), h.optLong("positionMs"))
            }.take(100),
        )
    }
    private fun id(o: JSONObject) = o.optString("id").ifBlank { UUID.randomUUID().toString() }
    private fun <T> readList(a: JSONArray?, read: (JSONObject) -> T): List<T> =
        if (a == null) emptyList() else List(a.length()) { read(a.getJSONObject(it)) }
}
