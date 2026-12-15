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
        put("subtitlePreferences", JSONObject().apply {
            val p = s.subtitlePreferences
            put("encoding", p.encoding)
            put("systemStyle", p.useSystemStyle)
            put("font", p.font)
            put("bold", p.bold)
            put("sizeSp", p.sizeSp)
            put("background", p.background)
            put("embeddedStyles", p.embeddedStyles)
            put("verticalPercent", p.verticalPercent)
        })
        put("palette", s.palette)
        put("highContrastDark", s.highContrastDark)
        put("controllerLayoutVersion", 3)
        put("hiddenPlayerShortcuts", JSONArray(s.hiddenPlayerShortcuts.sorted()))
        put("materialYouControls", s.materialYouControls)
        put("controllerTimeoutSeconds", s.controllerTimeoutSeconds)
        put("playerInteraction", s.playerInteraction.toJson())
        put("resumeMode", s.resumeMode)
        put("defaultPlaybackSpeed", s.defaultPlaybackSpeed.toDouble())
        put("autoPip", s.autoPip)
        put("rememberBrightness", s.rememberBrightness)
        put("rememberTracks", s.rememberTracks)
        put("playerOrientation", s.playerOrientation)
        put("requireAudioFocus", s.requireAudioFocus)
        put("pauseOnDisconnect", s.pauseOnDisconnect)
        put("systemVolumePanelOnHeadset", s.systemVolumePanelOnHeadset)
        put("volumeBoostEnabled", s.volumeBoostEnabled)
        put("localView", s.localView)
        put("localLayout", s.localLayout)
        put("localDescending", s.localDescending)
        put("localFields", JSONArray(s.localFields.sorted()))
        put("localExcludedFolders", JSONArray(s.localExcludedFolders.sorted()))
        put("localGenerateThumbnails", s.localGenerateThumbnails)
        put("localLastPlayed", s.localLastPlayed)
        put("localNewMediaDays", s.localNewMediaDays)
        put("localWatchHistory", s.localWatchHistory)
        put("networkWatchHistory", s.networkWatchHistory)
        put("localThumbnailMode", s.localThumbnailMode)
        put("localThumbnailPositionPercent", s.localThumbnailPositionPercent)
    }
    private fun settings(o: JSONObject) = AppSettings(
        theme = o.optString("theme", "dark"),
        defaultUserAgent = o.optString("defaultUserAgent", "Default"),
        customUserAgent = o.optString("customUserAgent"), bufferMs = o.optInt("bufferMs", 30_000).coerceIn(5_000, 120_000),
        timeoutMs = o.optInt("timeoutMs", 15_000).coerceIn(3_000, 90_000), decoder = o.optString("decoder", "auto"),
        autoplayNext = o.optBoolean("autoplayNext", true), resumePlayback = o.optBoolean("resumePlayback", true),
        backgroundPlay = o.optBoolean("backgroundPlay", false), subtitleLanguage = o.optString("subtitleLanguage"),
        audioLanguage = o.optString("audioLanguage"),
        subtitlePreferences = o.optJSONObject("subtitlePreferences")?.let {
            SubtitlePreferences(
                encoding = it.optString("encoding").takeIf(SubtitlePreferences.encodings::containsKey) ?: "",
                useSystemStyle = it.optBoolean("systemStyle", false),
                font = it.optString("font").takeIf(SubtitlePreferences.fonts::containsKey) ?: "default",
                bold = it.optBoolean("bold", true),
                sizeSp = it.optInt("sizeSp", 20).coerceIn(10, 60),
                background = it.optBoolean("background", false),
                embeddedStyles = it.optBoolean("embeddedStyles", true),
                verticalPercent = it.optInt("verticalPercent", 0)
                    .coerceIn(SubtitlePreferences.MIN_HEIGHT_PERCENT, SubtitlePreferences.MAX_HEIGHT_PERCENT),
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
        materialYouControls = o.optBoolean("materialYouControls", true),
        controllerTimeoutSeconds = o.optInt("controllerTimeoutSeconds", 4).coerceIn(0, 600),
        playerInteraction = PlayerInteractionSettings.fromJson(o.optJSONObject("playerInteraction")),
        resumeMode = o.option("resumeMode", if (o.optBoolean("resumePlayback", true)) "ask" else "never", "ask", "always", "never"),
        defaultPlaybackSpeed = o.optDouble("defaultPlaybackSpeed", 1.0).takeIf { it.isFinite() }
            ?.coerceIn(0.25, 2.0)?.toFloat() ?: 1f,
        autoPip = o.optBoolean("autoPip", false),
        rememberBrightness = o.optBoolean("rememberBrightness", false),
        rememberTracks = o.optBoolean("rememberTracks", false),
        playerOrientation = o.option("playerOrientation", "video", "device", "portrait", "landscape"),
        requireAudioFocus = o.optBoolean("requireAudioFocus", true),
        pauseOnDisconnect = o.optBoolean("pauseOnDisconnect", true),
        systemVolumePanelOnHeadset = o.optBoolean("systemVolumePanelOnHeadset", false),
        volumeBoostEnabled = o.optBoolean("volumeBoostEnabled", false),
        localView = o.option("localView", "folders", "tree", "videos", "files"),
        localLayout = o.option("localLayout", "list", "grid"),
        localDescending = o.optBoolean("localDescending", false),
        localFields = o.optJSONArray("localFields")?.strings(40)?.intersect(localFieldKeys) ?: defaultLocalFields,
        localExcludedFolders = o.optJSONArray("localExcludedFolders")?.strings(2_000).orEmpty(),
        localGenerateThumbnails = o.optBoolean("localGenerateThumbnails", true),
        localLastPlayed = o.optBoolean("localLastPlayed", true),
        localNewMediaDays = o.optInt("localNewMediaDays", 0).coerceIn(0, 30),
        localWatchHistory = o.optBoolean("localWatchHistory", true),
        networkWatchHistory = o.optBoolean("networkWatchHistory", true),
        localThumbnailMode = o.option("localThumbnailMode", "position", "first", "hybrid"),
        localThumbnailPositionPercent = o.optInt("localThumbnailPositionPercent", 25).coerceIn(0, 100),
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
