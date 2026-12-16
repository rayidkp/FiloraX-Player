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
        if local == "app/src/main/java/dev/anilbeesetti/nextplayer/VideoThumbnailDecoder.kt":
            local = "feature/videopicker/src/main/java/dev/anilbeesetti/nextplayer/VideoThumbnailDecoder.kt"
        if not (local.startswith(("core/", "feature/player/", "feature/videopicker/", "gradle/")) or local == "LICENSE"):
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
# Host the real upstream vault with one FiloraX-only gallery entry point.
change("feature/videopicker/build.gradle.kts",
       "    implementation(libs.coil.compose)",
       "    implementation(libs.coil.compose)\n    implementation(libs.github.anilbeesetti.nextlib.mediainfo)")

vault_sources = "feature/videopicker/src/main/java/dev/anilbeesetti/nextplayer/feature/videopicker/screens/vault/"
vault_screen = vault_sources + "VaultScreen.kt"
change(vault_screen, "fun VaultScreen(viewModel: VaultViewModel) {",
       """fun VaultScreen(
    viewModel: VaultViewModel,
    onAddVideos: (() -> Unit)? = null,
) {""")
change(vault_screen, "        onAction = viewModel::onAction,",
       "        onAction = viewModel::onAction,\n        onAddVideos = onAddVideos,")
change(vault_screen, "internal fun VaultScreenContent(state: VaultUiState, onAction: (VaultAction) -> Unit) {",
       """internal fun VaultScreenContent(
    state: VaultUiState,
    onAddVideos: (() -> Unit)? = null,
    onAction: (VaultAction) -> Unit,
) {""")
change(vault_screen, """        VaultStage.UNLOCKED -> VaultGalleryContent(
            state = state,
            onAction = onAction,
        )""", """        VaultStage.UNLOCKED -> VaultGalleryContent(
            state = state,
            onAction = onAction,
            onAddVideos = onAddVideos,
        )""")
change(vault_screen, "private fun VaultGalleryContent(state: VaultUiState, onAction: (VaultAction) -> Unit) {",
       """private fun VaultGalleryContent(
    state: VaultUiState,
    onAction: (VaultAction) -> Unit,
    onAddVideos: (() -> Unit)?,
) {""")
change(vault_screen, """                    } else {
                        IconButton(
                            onClick = { showQuickSettings = true },""", """                    } else {
                        if (onAddVideos != null) {
                            IconButton(onClick = onAddVideos, modifier = Modifier.tvFocusRing()) {
                                Icon(imageVector = NextIcons.Add, contentDescription = "Add videos")
                            }
                        }
                        IconButton(
                            onClick = { showQuickSettings = true },""")
change(vault_sources + "VaultViewModel.kt", "    private val stateInternal =",
       """    fun updateFiloraxOutput(output: Output) {
        this.output = output
    }

    private val stateInternal =""")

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
    var factory: ((Context, android.net.Uri, Map<String, String>, String?) -> DataSource.Factory)? = null
    var drm: ((android.net.Uri, String?) -> MediaItem.DrmConfiguration?)? = null
    var localSubtitle: ((Context, android.net.Uri, android.net.Uri) -> MediaItem.SubtitleConfiguration?)? = null
    var withLocalSubtitles: ((Context, MediaItem, MediaSource.Factory) -> MediaSource)? = null
}

/** Creates independent sources""")
change(ns + "service/ApiMediaSourceFactory.kt", """        val sources = RequestHeadersDataSourceFactory(""", """        val sessionToken = mediaItem.requestMetadata.extras?.getString("filorax_network_session")
        val sources = mediaItem.localConfiguration?.uri?.let { uri ->
            FiloraXSourcePolicy.factory?.invoke(context, uri, mediaItem.apiHeaders, sessionToken)
        } ?: RequestHeadersDataSourceFactory(""")
change(ns + "service/ApiMediaSourceFactory.kt", """        return DefaultMediaSourceFactory(
""", """        val drmConfiguration = mediaItem.localConfiguration?.uri?.let { uri ->
            FiloraXSourcePolicy.drm?.invoke(uri, sessionToken)
        }
        val configuredMedia = mediaItem.buildUpon().setDrmConfiguration(drmConfiguration).build()
        val primary = DefaultMediaSourceFactory(
""")
change(ns + "service/ApiMediaSourceFactory.kt", """            .createMediaSource(mediaItem)""",
       """        return FiloraXSourcePolicy.withLocalSubtitles?.invoke(context, configuredMedia, primary)
            ?: primary.createMediaSource(configuredMedia)""")
change(ns + "service/PlayerService.kt", '''                    val newSubConfiguration = uriToSubtitleConfiguration(''',
       '''                    val playback = session.player
                    val currentItem = playback.currentMediaItem ?: return@future SessionResult(SessionError.ERROR_INVALID_STATE)
                    val mediaUri = currentItem.localConfiguration?.uri
                    if (mediaUri?.scheme?.lowercase(java.util.Locale.ROOT) in setOf("http", "https", "rtsp", "rtmp", "rtmps")) {
                        if (controller.uid != applicationInfo.uid || mediaUri == null) {
                            return@future SessionResult(SessionError.ERROR_BAD_VALUE)
                        }
                        val attached = withContext(Dispatchers.IO) {
                            FiloraXSourcePolicy.localSubtitle?.invoke(this@PlayerService, mediaUri, subtitleUri)
                        } ?: return@future SessionResult(SessionError.ERROR_BAD_VALUE)
                        // The picker may complete after the queue advances; never attach to the next video.
                        if (playback.currentMediaItem?.localConfiguration?.uri != mediaUri) {
                            return@future SessionResult(SessionError.ERROR_INVALID_STATE)
                        }
                        if (currentItem.localConfiguration?.subtitleConfigurations?.none { it.uri == attached.uri } == true) {
                            playback.addAdditionalSubtitleConfiguration(attached)
                        }
                        return@future SessionResult(SessionResult.RESULT_SUCCESS)
                    }
                    val newSubConfiguration = uriToSubtitleConfiguration(''')
change(ns + "service/PlayerService.kt", "val subConfigurations = (localSubs + externalSubs).map",
       "val subConfigurations = (localSubs + externalSubs.takeUnless { isNetwork }.orEmpty()).map")
change(ns + "PlayerActivity.kt", '''    private fun selectSubtitle() {
        lifecycleScope.launch {
            val uri''', '''    private fun selectSubtitle() {
        lifecycleScope.launch {
            val controller = snapshotFlow { mediaController }.filterNotNull().first()
            val originalUri = controller.currentMediaItem?.localConfiguration?.uri ?: return@launch
            val uri''')
change(ns + "PlayerActivity.kt", '''            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
            snapshotFlow { mediaController }.filterNotNull().first().addSubtitleTrack(uri = uri)''',
       '''            if (controller.currentMediaItem?.localConfiguration?.uri != originalUri) return@launch
            val granted = try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                true
            } catch (_: SecurityException) {
                false
            }
            if (!granted || !controller.addSubtitleTrack(uri = uri)) {
                Toast.makeText(this@PlayerActivity, "Unable to open subtitle", Toast.LENGTH_SHORT).show()
            }''')
change(ns + "service/CustomCommands.kt", "fun MediaController.addSubtitleTrack(uri: Uri) {",
       "suspend fun MediaController.addSubtitleTrack(uri: Uri): Boolean {")
change(ns + "service/CustomCommands.kt", '''    sendCustomCommand(
        CustomCommands.ADD_SUBTITLE_TRACK.sessionCommand,
        args,
    )''', '''    return sendCustomCommand(
        CustomCommands.ADD_SUBTITLE_TRACK.sessionCommand,
        args,
    ).await().resultCode == SessionResult.RESULT_SUCCESS''')
change(ns + "PlayerActivity.kt", "val apiSubs = request.getSubs().map { subtitle ->",
       """val apiSubs = request.getSubs().filter { subtitle ->
            val scheme = android.net.Uri.parse(playlist.getOrElse(mediaItemIndexToPlay) { uri.toString() })
                .scheme?.lowercase(java.util.Locale.ROOT)
            scheme !in setOf("http", "https", "rtsp", "rtmp", "rtmps") ||
                subtitle.uri.scheme in setOf("http", "https")
        }.map { subtitle ->""")
change(ns + "utils/PlayerApi.kt", """                            if (index == selectedIndex &&
                                hasPosition
""", """                            if (index == selectedIndex && filoraxNetworkPlayback) {
                                (value("filorax_network_session") as? String)?.let { token ->
                                    putString("filorax_network_session", token)
                                }
                            }
                            if (index == selectedIndex &&
                                hasPosition
""")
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
        val uri = item.localConfiguration?.uri ?: item.mediaId.takeIf { it.isNotBlank() }?.let(android.net.Uri::parse)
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
# Existing FiloraX Settings controls still govern the matching upstream buttons.
change("core/model/src/main/java/dev/anilbeesetti/nextplayer/core/model/PlayerPreferences.kt",
       "    val hidePlayerButtonsBackground: Boolean", "    val filoraxHiddenShortcuts: Set<String> = setOf(\"mute\"),\n    val hidePlayerButtonsBackground: Boolean")
change(ns + "MediaPlayerControls.kt", "internal val LocalFiloraxNetworkPlayback",
       "internal val LocalFiloraxHiddenShortcuts = staticCompositionLocalOf { setOf(\"mute\") }\ninternal val LocalFiloraxNetworkPlayback")
change(ns + "MediaPlayerControls.kt", "        LocalFiloraxNetworkPlayback provides filoraxNetworkPlayback,",
       "        LocalFiloraxNetworkPlayback provides filoraxNetworkPlayback,\n        LocalFiloraxHiddenShortcuts provides playerPreferences.filoraxHiddenShortcuts,")
top = ns + "ui/controls/ControlsTopView.kt"
bottom = ns + "ui/controls/ControlsBottomView.kt"
change(top, "import androidx.compose.ui.Modifier", "import androidx.compose.ui.Modifier\nimport dev.anilbeesetti.nextplayer.feature.player.LocalFiloraxHiddenShortcuts")
for key, handler in (("queue", "onPlaylistClick"), ("audio", "onAudioClick"), ("subtitles", "onSubtitleClick")):
    change(top, f"                PlayerButton(onClick = {handler})",
           f'                if ("{key}" !in LocalFiloraxHiddenShortcuts.current) PlayerButton(onClick = {handler})')
change(bottom, "import androidx.compose.runtime.Composable", """import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import dev.anilbeesetti.nextplayer.feature.player.LocalFiloraxHiddenShortcuts
import dev.anilbeesetti.nextplayer.feature.player.LocalFiloraxNetworkPlayback""")
change(bottom, "    val timeButtonFocusRequester = remember { FocusRequester() }",
       """    val timeButtonFocusRequester = remember { FocusRequester() }
    val network = LocalFiloraxNetworkPlayback.current
    val hidden = if (network) emptySet() else LocalFiloraxHiddenShortcuts.current
    var volume by remember(player) { mutableFloatStateOf(player?.volume ?: 1f) }
    var priorVolume by remember(player) { mutableFloatStateOf(1f) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVolumeChanged(volumeValue: Float) { volume = volumeValue }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }""")
change(bottom, "                                append(positionText)", """                                if (network && player?.isCurrentMediaItemLive == true) append("LIVE  ·  ")
                                append(positionText)""")
change(bottom, "                        PlaybackSpeedButton(\n", '                        if (!network && "speed" !in hidden) PlaybackSpeedButton(\n')
change(bottom, "                        if (!isTv) {", '                        if (!isTv && "rotate" !in hidden) {')
change(bottom, "                PlayerButton(onClick = onLockControlsClick)", '                if ("lock" !in hidden) PlayerButton(onClick = onLockControlsClick)')
change(bottom, "                PlayerButton(\n                    onClick = onVideoContentScaleClick,", '                if ("aspect" !in hidden) PlayerButton(\n                    onClick = onVideoContentScaleClick,')
change(bottom, "                if (isPipSupported) {", '                if (isPipSupported && "pip" !in hidden) {')
change(bottom, "                PlayerButton(onClick = onPlayInBackgroundClick)", '                if ("background" !in hidden) PlayerButton(onClick = onPlayInBackgroundClick)')
change(bottom, """                LoopButton(player = player)
                ShuffleButton(player = player)
                if (useCompactControls) {
                    PlaybackSpeedButton(
                        player = player,
                        onClick = onPlaybackSpeedClick,
                    )
                    RotateButton()
                }""", """                if (!network && "repeat" !in hidden) LoopButton(player = player)
                if (!network && "shuffle" !in hidden) ShuffleButton(player = player)
                if ("mute" !in hidden && player != null && player.isCommandAvailable(Player.COMMAND_SET_VOLUME)) {
                    PlayerButton(onClick = {
                        if (volume > 0f) {
                            priorVolume = volume
                            player.volume = 0f
                        } else {
                            player.volume = priorVolume
                        }
                    }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_volume),
                            contentDescription = if (volume > 0f) "Mute" else "Unmute",
                            tint = if (volume > 0f) androidx.compose.ui.graphics.Color.White
                                else MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (useCompactControls) {
                    if (!network && "speed" !in hidden) PlaybackSpeedButton(
                        player = player,
                        onClick = onPlaybackSpeedClick,
                    )
                    if ("rotate" !in hidden) RotateButton()
                }""")
# Preserve explicit selection when two playlist entries use the same URL.
change(ns + "PlayerActivity.kt", """        val mediaItemIndexToPlay = playlist.indexOfFirst {
            it == (mediaContentUri ?: uri).toString()
        }.takeIf { it >= 0 } ?: 0""", """        val targetUri = (mediaContentUri ?: uri).toString()
        val mediaItemIndexToPlay = intent.getIntExtra("filorax_queue_index", -1)
            .takeIf { playlist.getOrNull(it) == targetUri }
            ?: playlist.indexOf(targetUri).takeIf { it >= 0 }
            ?: 0""")
subprocess.run(["git", "apply", str(root / "tools/nextplayer-network-back.patch")], cwd=root, check=True)
exec(compile((root / 'tools/nextplayer-vault-storage.py').read_text(), 'nextplayer-vault-storage.py', 'exec'))
exec(compile((root / "tools/nextplayer-library-fields.py").read_text(), "nextplayer-library-fields.py", "exec"))
exec(compile((root / "tools/nextplayer-playback-palette.py").read_text(), "nextplayer-playback-palette.py", "exec"))
subprocess.run(["git", "apply", "--directory=.nextplayer", str(root / "tools/nextplayer-sound-colors.patch")], cwd=root, check=True)
print(f"Prepared verified Next Player {pin} modules")
