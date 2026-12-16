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
        put("theme", s.theme)
        put("autoplayNext", s.autoplayNext); put("backgroundPlay", s.backgroundPlay)
        put("subtitleLanguage", s.subtitleLanguage); put("audioLanguage", s.audioLanguage); put("localSort", s.localSort)
        put("subtitlePreferences", JSONObject().apply {
            val p = s.subtitlePreferences
            put("systemStyle", p.useSystemStyle)
            put("sizeSp", p.sizeSp)
            put("color", SubtitlePreferences.validColor(p.color))
            put("background", p.background)
        })
        put("palette", s.palette)
        put("highContrastDark", s.highContrastDark)
        put("controllerLayoutVersion", 3)
        put("hiddenPlayerShortcuts", JSONArray(s.hiddenPlayerShortcuts.sorted()))
        put("playerInteraction", s.playerInteraction.toJson())
        put("resumeMode", s.resumeMode)
        put("defaultPlaybackSpeed", s.defaultPlaybackSpeed.toDouble())
        put("autoPip", s.autoPip)
        put("rememberTracks", s.rememberTracks)
        put("playerOrientation", s.playerOrientation)
        put("volumeBoostEnabled", s.volumeBoostEnabled)
        put("localView", s.localView)
        put("localLayout", s.localLayout)
        put("localDescending", s.localDescending)
        put("localFields", JSONArray(s.localFields.sorted()))
        put("localExcludedFolders", JSONArray(s.localExcludedFolders.sorted()))
        put("localGenerateThumbnails", s.localGenerateThumbnails)
        put("localLastPlayed", s.localLastPlayed)
        put("localWatchHistory", s.localWatchHistory)
        put("networkWatchHistory", s.networkWatchHistory)
    }
    private fun settings(o: JSONObject) = AppSettings(
        theme = o.optString("theme", "dark"),
        autoplayNext = o.optBoolean("autoplayNext", true),
        backgroundPlay = o.optBoolean("backgroundPlay", false), subtitleLanguage = o.optString("subtitleLanguage"),
        audioLanguage = o.optString("audioLanguage"),
        subtitlePreferences = o.optJSONObject("subtitlePreferences")?.let {
            SubtitlePreferences(
                useSystemStyle = it.optBoolean("systemStyle", false),
                sizeSp = it.optInt("sizeSp", 20).coerceIn(10, 60),
                color = SubtitlePreferences.validColor(it.optString("color")),
                background = it.optBoolean("background", false),
            )
        } ?: SubtitlePreferences(),
        localSort = o.option("localSort", "name", "duration", "date", "size", "location"),
        palette = o.optString("palette", "classic").takeIf(playerPaletteLabels::containsKey) ?: "classic",
        highContrastDark = o.optBoolean("highContrastDark"),
        hiddenPlayerShortcuts = o.optJSONArray("hiddenPlayerShortcuts")?.let { stored ->
            val hidden = (0 until stored.length()).mapNotNull { stored.opt(it) as? String }.toSet()
            if (o.optInt("controllerLayoutVersion") < 2 && hidden == legacyDefaultHiddenShortcuts) {
                defaultHiddenPlayerShortcuts
            } else (hidden.intersect(configurablePlayerShortcutIds) +
                if (o.optInt("controllerLayoutVersion") == 2 && hidden.isEmpty()) defaultHiddenPlayerShortcuts else emptySet())
        } ?: defaultHiddenPlayerShortcuts,
        playerInteraction = PlayerInteractionSettings.fromJson(o.optJSONObject("playerInteraction")),
        resumeMode = o.option("resumeMode", if (o.optBoolean("resumePlayback", true)) "ask" else "never", "ask", "always", "never"),
        defaultPlaybackSpeed = o.optDouble("defaultPlaybackSpeed", 1.0).takeIf { it.isFinite() }
            ?.coerceIn(0.25, 2.0)?.toFloat() ?: 1f,
        autoPip = o.optBoolean("autoPip", false),
        rememberTracks = o.optBoolean("rememberTracks", false),
        playerOrientation = o.option("playerOrientation", "video", "device", "portrait", "landscape"),
        volumeBoostEnabled = o.optBoolean("volumeBoostEnabled", false),
        localView = o.option("localView", "folders", "tree", "videos"),
        localLayout = o.option("localLayout", "list", "grid"),
        localDescending = o.optBoolean("localDescending", false),
        localFields = o.optJSONArray("localFields")?.strings(40)?.intersect(localFieldKeys) ?: defaultLocalFields,
        localExcludedFolders = o.optJSONArray("localExcludedFolders")?.strings(2_000).orEmpty(),
        localGenerateThumbnails = o.optBoolean("localGenerateThumbnails", true),
        localLastPlayed = o.optBoolean("localLastPlayed", true),
        localWatchHistory = o.optBoolean("localWatchHistory", true),
        networkWatchHistory = o.optBoolean("networkWatchHistory", true),
    )
    private fun JSONObject.option(key: String, fallback: String, vararg allowed: String): String =
        optString(key, fallback).takeIf { it == fallback || it in allowed } ?: fallback
    private fun JSONArray.strings(limit: Int): Set<String> =
        (0 until length().coerceAtMost(limit)).mapNotNull { opt(it) as? String }
            .filter { it.isNotEmpty() && it.length <= 1024 }.toSet()
    fun backup(s: LibraryState) = JSONObject().apply {
        put("version", 1); put("settings", settings(s.settings)); put("playlists", JSONArray(s.playlists.map(::playlist)))
    }
    fun restoreBackup(o: JSONObject, current: LibraryState): LibraryState {
        require(o.getInt("version") == 1)
        val config = o.getJSONObject("settings")
        val legacy = LegacyNetworkAgent(config)
        return current.copy(settings = settings(config),
            playlists = readList(o.getJSONArray("playlists")) { raw ->
                val saved = playlist(raw)
                saved.copy(items = saved.items.map(legacy::apply))
            })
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
        val legacy = LegacyNetworkAgent(o.getJSONObject("settings"))
        return restoreBackup(o, LibraryState()).copy(
            home = o.optJSONObject("home")?.let(::entry)?.let(legacy::apply),
            local = readList(o.optJSONArray("local")) { legacy.apply(entry(it)) },
            history = readList(o.optJSONArray("history")) { h ->
                HistoryEntry(legacy.apply(entry(h.getJSONObject("entry"))), h.getLong("playedAt"), h.optLong("positionMs"))
            }.take(100),
        )
    }
    /** Preserve an old global UA only where it previously supplied this entry's effective value. */
    private class LegacyNetworkAgent(settings: JSONObject) {
        private val defaultAgent = settings.optString("defaultUserAgent", "Default").ifBlank { "Default" }
        private val custom = settings.optString("customUserAgent")
        fun apply(entry: StreamEntry): StreamEntry {
            val agent = entry.userAgent.ifBlank { defaultAgent }
            val customAgent = if (agent == "Custom") entry.customUserAgent.ifBlank { custom } else entry.customUserAgent
            return if (agent == entry.userAgent && customAgent == entry.customUserAgent) entry
            else entry.copy(userAgent = agent, customUserAgent = customAgent)
        }
    }

    private fun id(o: JSONObject) = o.optString("id").ifBlank { UUID.randomUUID().toString() }
    private fun <T> readList(a: JSONArray?, read: (JSONObject) -> T): List<T> =
        if (a == null) emptyList() else List(a.length()) { read(a.getJSONObject(it)) }
}
