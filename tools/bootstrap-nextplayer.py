#!/usr/bin/env python3
"""Materialize the pinned, unmodified upstream modules plus the FiloraX integration hooks."""
from pathlib import Path
import hashlib, io, os, subprocess, zipfile
import shutil

root = Path(__file__).resolve().parent.parent
pin = "v0.21.0"
sha256 = "d254b1a9f7bda82d17ee899cab962c6638f741ebc32f422ec237f21ad3cc2847"
archive = os.environ.get("NEXTPLAYER_SOURCE_ZIP")
data = Path(archive).read_bytes() if archive else subprocess.check_output([
    "curl", "--fail", "--silent", "--show-error", "--location", "--retry", "3",
    f"https://codeload.github.com/anilbeesetti/nextplayer/zip/refs/tags/{pin}",
])
if hashlib.sha256(data).hexdigest() != sha256:
    raise SystemExit(f"Next Player {pin} source checksum mismatch")
dest = root / ".nextplayer"
if dest.exists():
    shutil.rmtree(dest)
prefix = "nextplayer-0.21.0/"
with zipfile.ZipFile(io.BytesIO(data)) as z:
    for name in z.namelist():
        if not name.startswith(prefix) or name.endswith("/"):
            continue
        local = name[len(prefix):]
        if not (local.startswith(("core/", "feature/player/", "gradle/")) or local == "LICENSE"):
            continue
        path = dest / local
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(z.read(name))

def change(file, old, new):
    f = dest / file
    value = f.read_text()
    if value.count(old) != 1:
        raise RuntimeError(f"Expected one upstream anchor in {f}: {old}")
    f.write_text(value.replace(old, new, 1))

ns = "feature/player/src/main/java/dev/anilbeesetti/nextplayer/feature/player/"
manifest = dest / "feature/player/src/main/AndroidManifest.xml"
# FiloraX's validated intent router is the only external entry. Keep actual player/service internal.
manifest.write_text('''<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application>
        <activity android:name="dev.anilbeesetti.nextplayer.feature.player.PlayerActivity"
            android:exported="false" android:launchMode="singleTop"
            android:configChanges="orientation|screenSize|smallestScreenSize|screenLayout|uiMode|keyboard|keyboardHidden|navigation"
            android:supportsPictureInPicture="true" android:resizeableActivity="true"
            android:theme="@style/NextPlayer" android:windowSoftInputMode="adjustResize" />
        <service android:name="dev.anilbeesetti.nextplayer.feature.player.service.PlayerService"
            android:exported="false" android:foregroundServiceType="mediaPlayback">
            <intent-filter>
                <action android:name="androidx.media3.session.MediaSessionService" />
            </intent-filter>
        </service>
    </application>
</manifest>
''')
# Report real playback to the existing FiloraX History data store, including PiP/background.
change(ns + "service/PlayerService.kt", "class PlayerService : MediaSessionService() {",
'''object FiloraXPlaybackEvents {
    var onProgress: ((String, CharSequence?, Long, Boolean) -> Unit)? = null
}

@OptIn(UnstableApi::class)
class PlayerService : MediaSessionService() {
    private var historyItemId: String? = null
    private fun updateFiloraXHistory(item: MediaItem, position: Long, markPlayed: Boolean = false) {
        if (position == C.TIME_UNSET) {
            FiloraXPlaybackEvents.onProgress?.invoke(item.mediaId, item.mediaMetadata.title, 0L, false)
        } else {
            FiloraXPlaybackEvents.onProgress?.invoke(item.mediaId, item.mediaMetadata.title, position, markPlayed)
        }
    }
''')
change(ns + "service/PlayerService.kt", "            isMediaItemReady = false\n            loadArtworkForCurrentMediaItem()",
'''            isMediaItemReady = false
            historyItemId = null
            loadArtworkForCurrentMediaItem()''')
change(ns + "service/PlayerService.kt", "                    mediaSession?.player?.replaceMediaItem(\n                        oldPosition.mediaItemIndex,",
'''                    updateFiloraXHistory(oldMediaItem, updatedPosition)
                    mediaSession?.player?.replaceMediaItem(
                        oldPosition.mediaItemIndex,''')
change(ns + "service/PlayerService.kt", "            super.onIsPlayingChanged(isPlaying)\n            mediaSession?.run {",
'''            super.onIsPlayingChanged(isPlaying)
            mediaSession?.run {
                player.currentMediaItem?.let { item ->
                    val first = isPlaying && item.mediaId != historyItemId
                    if (first) historyItemId = item.mediaId
                    updateFiloraXHistory(item, player.currentPosition, first)
                }''')
change(ns + "service/PlayerService.kt", "            val position = player.currentPosition\n            player.clearMediaItems()",
'''            val position = player.currentPosition
            mediaItem?.let { updateFiloraXHistory(it, position) }
            player.clearMediaItems()''')
# Bind the host's existing preferences without replacing or duplicating its Settings UI.
change("core/data/src/main/java/dev/anilbeesetti/nextplayer/core/data/repository/LocalPreferencesRepository.kt",
       "@Single\nclass LocalPreferencesRepository", "class LocalPreferencesRepository")
change(ns + "utils/PlayerApi.kt", "        return playlist.mapIndexed { index, uri ->",
       """        val hostHeaders = value("filorax_media_headers") as? ArrayList<*>
        return playlist.mapIndexed { index, uri ->""")
change(ns + "utils/PlayerApi.kt", """                                headers,
""", """                                (hostHeaders?.getOrNull(suppliedIndex) as? Bundle) ?: headers,
""")
change(ns + "PlayerActivity.kt", """            request.applyPlaybackSpeed(controller)
            controller.playWhenReady""", """            request.applyPlaybackSpeed(controller)
            if (intent.hasExtra("filorax_shuffle")) {
                controller.shuffleModeEnabled = intent.getBooleanExtra("filorax_shuffle", false)
                controller.repeatMode = intent.getIntExtra("filorax_repeat", Player.REPEAT_MODE_OFF)
            }
            controller.playWhenReady""")
change(ns + "service/ApiMediaSourceFactory.kt", "/** Creates independent sources", """@UnstableApi
object FiloraXSourcePolicy {
    var factory: ((Context, android.net.Uri, Map<String, String>) -> DataSource.Factory)? = null
}

/** Creates independent sources""")
change(ns + "service/ApiMediaSourceFactory.kt", """        val sources = RequestHeadersDataSourceFactory(""", """        val sources = mediaItem.localConfiguration?.uri?.let { uri ->
            FiloraXSourcePolicy.factory?.invoke(context, uri, mediaItem.apiHeaders)
        } ?: RequestHeadersDataSourceFactory(""")
change(ns + "service/ApiMediaSourceFactory.kt", """            .withFfmpegSubtitles(sources)
            .createMediaSource(mediaItem)""", """            .withFfmpegSubtitles(sources)
            .setDrmSessionManagerProvider { androidx.media3.exoplayer.drm.DrmSessionManager.DRM_UNSUPPORTED }
            .createMediaSource(mediaItem)""")
change(ns + "ui/controls/ControlsTopView.kt", "modifier = Modifier.weight(weight = 1f),",
       'modifier = Modifier.weight(weight = 1f).then(Modifier.testTag("playbackFilename")),')
change(ns + "ui/controls/ControlsTopView.kt", "import androidx.compose.ui.Modifier",
       "import androidx.compose.ui.Modifier\nimport androidx.compose.ui.platform.testTag")
change(ns + "ui/controls/ControlsTopView.kt", "painter = painterResource(R.drawable.ic_arrow_left),\n                contentDescription = null,",
       'painter = painterResource(R.drawable.ic_arrow_left),\n                contentDescription = "Back",')
# Keep the existing named-language behavior, including no forced fallback.
change(ns + "service/PlayerService.kt", """.setPreferredTextLanguage(playerPreferences.preferredSubtitleLanguage),""",
       """.setPreferredTextLanguage(playerPreferences.preferredSubtitleLanguage)
                    .setSelectUndeterminedTextLanguage(false)
                    .setSelectTextByDefault(false)
                    .setIgnoredTextSelectionFlags(
                        if (playerPreferences.preferredSubtitleLanguage.isBlank()) 0
                        else C.SELECTION_FLAG_DEFAULT or C.SELECTION_FLAG_FORCED,
                    ),""")
change("core/model/src/main/java/dev/anilbeesetti/nextplayer/core/model/PlayerPreferences.kt",
       "    val subtitleTextSize: Int", "    val subtitleTextArgb: Int = -1,\n    val subtitleTextSize: Int")
change(ns + "MediaPlayerScreen.kt", "                    textSize = playerPreferences.subtitleTextSize,",
       "                    textSize = playerPreferences.subtitleTextSize,\n                    textArgb = playerPreferences.subtitleTextArgb,")
change(ns + "ui/SubtitleView.kt", "            android.graphics.Color.WHITE,",
       "            configuration.textArgb,")
change(ns + "ui/SubtitleView.kt", "    val textSize: Int,", "    val textSize: Int,\n    val textArgb: Int = -1,")
# Prefer provider/file names passed by FiloraX, then live stream metadata, then a safe basename/host.
change(ns + "state/MetadataState.kt", "        title = player.mediaMetadata.title?.toString()",
       "        title = displayTitle(player)")
change(ns + "state/MetadataState.kt", "        title = player?.mediaMetadata?.title?.toString()",
       "        title = displayTitle(player)")
change(ns + "state/MetadataState.kt", "    suspend fun observe() {", """    private fun displayTitle(current: Player?): String? {
        val item = current?.currentMediaItem ?: return null
        val uri = item.localConfiguration?.uri
        fun clean(name: CharSequence?): String? = name?.toString()
            ?.filterNot { it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }
            ?.trim()?.take(512)?.takeIf { it.isNotEmpty() && "://" !in it }
        val itemTitle = clean(item.mediaMetadata.title)
        val liveTitle = clean(current.mediaMetadata.title)
        return when (uri?.scheme) {
            "file", "content" -> itemTitle ?: liveTitle ?: clean(uri.lastPathSegment)
                ?.takeIf { it.contains('.') }
            "http", "https" -> liveTitle?.takeUnless { '?' in it || '#' in it }
                ?: itemTitle?.takeUnless { '?' in it || '#' in it }
                ?: clean(uri.lastPathSegment)?.takeUnless {
                    '?' in it || '#' in it || it.lowercase() in setOf("index.m3u8", "master.m3u8", "manifest.mpd")
                } ?: clean(uri.host)
            else -> itemTitle ?: liveTitle
        }
    }

    suspend fun observe() {""")
subprocess.run(["git", "apply", str(root / "tools/nextplayer-network-quality.patch")], cwd=root, check=True)
subprocess.run(["git", "apply", "--directory=.nextplayer", str(root / "tools/nextplayer-seek-preview.patch")], cwd=root, check=True)
print(f"Prepared verified Next Player {pin} modules")
