package com.example.streamplayer

import android.app.Application
import android.content.Context
import android.net.Uri
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.decode.ContentMetadata
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.toAndroidUri
import dev.anilbeesetti.nextplayer.ThumbnailStrategy
import dev.anilbeesetti.nextplayer.VideoThumbnailDecoder
import org.koin.android.ext.android.inject
import dev.anilbeesetti.nextplayer.core.common.di.DispatchersModule
import dev.anilbeesetti.nextplayer.core.data.repository.PreferencesRepository
import dev.anilbeesetti.nextplayer.core.model.ApplicationPreferences
import dev.anilbeesetti.nextplayer.core.model.DoubleTapGesture
import dev.anilbeesetti.nextplayer.core.model.PlayerPreferences
import dev.anilbeesetti.nextplayer.core.model.Resume
import dev.anilbeesetti.nextplayer.core.model.ScreenOrientation
import dev.anilbeesetti.nextplayer.core.model.ThemeConfig
import dev.anilbeesetti.nextplayer.feature.player.FiloraXPlaybackPalette
import dev.anilbeesetti.nextplayer.feature.player.PlayerModule
import dev.anilbeesetti.nextplayer.feature.player.service.FiloraXPlaybackEvents
import dev.anilbeesetti.nextplayer.feature.player.service.FiloraXSourcePolicy
import dev.anilbeesetti.nextplayer.feature.player.ui.controls.FiloraXSeekPreview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.android.ext.koin.androidContext
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single
import org.koin.plugin.module.dsl.startKoin

@Module(includes = [DispatchersModule::class, PlayerModule::class])
class FiloraXPlayerModule {
    @Single fun preferences(context: Context): PreferencesRepository =
        (context.applicationContext as FiloraXApplication).playerPreferences

    @Single fun playerImageLoader(context: Context): ImageLoader {
        val native = VideoThumbnailDecoder.Factory { ThumbnailStrategy.Hybrid() }
        return ImageLoader.Builder(context)
            .components {
                add(object : Decoder.Factory {
                    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
                        if (result.mimeType?.startsWith("video/") != true) return null
                        val source = result.source
                        val uri = (source.metadata as? ContentMetadata)?.uri?.toAndroidUri()
                            ?: runCatching { Uri.fromFile(source.file().toFile()) }.getOrNull()
                            ?: return null
                        // The library's thumbnail cache never contains locked video frames.
                        return if (PrivateVault.isVaultUri(context, uri)) null else native.create(result, options, imageLoader)
                    }
                })
            }
            .diskCache { DiskCache.Builder().directory(context.cacheDir.resolve("nextplayer-thumbnails"))
                .maxSizeBytes(48L * 1024 * 1024).build() }
            .build()
    }
}

@KoinApplication(modules = [FiloraXPlayerModule::class])
class FiloraXApplication : Application(), SingletonImageLoader.Factory {
    private val thumbnailLoader: ImageLoader by inject()

    override fun newImageLoader(context: PlatformContext): ImageLoader = thumbnailLoader

    internal val playbackInput = LinkedHashMap<String, StreamEntry>()
    internal lateinit var playerPreferences: FiloraXPreferences
        private set

    override fun onCreate() {
        super.onCreate()
        val store = StreamStore.get(this)
        playerPreferences = FiloraXPreferences(this, store.state.value.settings)
        val bridge = playerPreferences
        startKoin<FiloraXApplication> {
            androidContext(this@FiloraXApplication)
            allowOverride(false)
        }
        CoroutineScope(Dispatchers.Main.immediate + SupervisorJob()).launch {
            store.state.map { it.settings }.distinctUntilChanged().collect(bridge::apply)
        }
        FiloraXSourcePolicy.factory = ::nextPlayerSources
        FiloraXSourcePolicy.localSubtitle = NetworkLocalSubtitles::attach
        FiloraXSourcePolicy.withLocalSubtitles = NetworkLocalSubtitles::create
        FiloraXSourcePolicy.drm = { uri, token ->
            NetworkPlaybackSessions.find(token, uri)?.drmConfiguration()
        }
        FiloraXPlaybackPalette.colorScheme = { context -> filoraXPlaybackColors(context) }
        FiloraXSeekPreview.enabled = { store.state.value.settings.playerInteraction.seekBarPreview }
        FiloraXSeekPreview.allowLocalFrame = { context, uri -> !PrivateVault.isVaultUri(context, uri) }
        FiloraXPlaybackEvents.onProgress = progress@{ source, title, position, started ->
            val item = playbackInput[source] ?: return@progress
            if (!validStreamUrl(item.url) || item.referencesVault(this)) return@progress
            val name = PlaybackFilename.clean(title)
            store.recordPlayback(if (name != null) item.copy(title = name) else item, position, started)
        }
    }
}

internal class FiloraXPreferences(context: Context, initial: AppSettings) : PreferencesRepository {
    private val playerMemory = context.getSharedPreferences("nextplayer_selection", Context.MODE_PRIVATE)
    override val applicationPreferences = MutableStateFlow(ApplicationPreferences())
    override val playerPreferences = MutableStateFlow(PlayerPreferences())
    init {
        playerPreferences.value = playerPreferences.value.copy(
            playerBrightness = playerMemory.getFloat("brightness", .5f),
            subtitleOffsetY = playerMemory.getFloat("subtitleOffsetY", 0f),
        )
        apply(initial)
    }

    fun apply(settings: AppSettings) {
        val application = applicationPreferences.value
        applicationPreferences.value = application.copy(
            themeConfig = when (settings.theme) {
                "light" -> ThemeConfig.OFF
                "dark" -> ThemeConfig.ON
                else -> ThemeConfig.SYSTEM
            },
            useDynamicColors = settings.palette == "dynamic",
            isHistoryPaused = !settings.localWatchHistory,
            includeNetworkWatchHistory = settings.networkWatchHistory,
        )
        val interaction = settings.playerInteraction
        playerPreferences.value = playerPreferences.value.copy(
            resume = if (settings.resumeMode == "never") Resume.NO else Resume.YES,
            autoplay = settings.autoplayNext,
            autoPip = settings.autoPip,
            autoBackgroundPlay = settings.backgroundPlay,
            defaultPlaybackSpeed = settings.defaultPlaybackSpeed,
            rememberSelections = settings.rememberTracks,
            preferredAudioLanguage = settings.audioLanguage,
            preferredSubtitleLanguage = settings.subtitleLanguage.takeUnless { it == "off" }.orEmpty(),
            playerScreenOrientation = when (settings.playerOrientation) {
                "portrait" -> ScreenOrientation.PORTRAIT
                "landscape" -> ScreenOrientation.LANDSCAPE
                "device" -> ScreenOrientation.AUTOMATIC
                else -> ScreenOrientation.VIDEO_ORIENTATION
            },
            enableVolumeBoost = settings.volumeBoostEnabled,
            enableBrightnessSwipeGesture = interaction.brightnessSwipe,
            enableVolumeSwipeGesture = interaction.volumeSwipe,
            useSeekControls = interaction.horizontalSeek,
            useZoomControls = interaction.pinchZoom,
            doubleTapGesture = when (interaction.doubleTap) {
                "play" -> DoubleTapGesture.PLAY_PAUSE
                "seek" -> DoubleTapGesture.FAST_FORWARD_AND_REWIND
                "off" -> DoubleTapGesture.NONE
                else -> DoubleTapGesture.BOTH
            },
            seekIncrement = interaction.seekSeconds,
            useMaterialYouControls = interaction.material3Controls,
            hidePlayerButtonsBackground = !interaction.material3Controls,
            filoraxHiddenShortcuts = settings.hiddenPlayerShortcuts,
            useSystemCaptionStyle = settings.subtitlePreferences.useSystemStyle,
            subtitleTextSize = settings.subtitlePreferences.sizeSp,
            subtitleTextArgb = when (settings.subtitlePreferences.color) {
                "yellow" -> android.graphics.Color.YELLOW
                "green" -> android.graphics.Color.GREEN
                "cyan" -> android.graphics.Color.CYAN
                else -> android.graphics.Color.WHITE
            },
            subtitleBackground = settings.subtitlePreferences.background,
        )
    }

    override suspend fun updateApplicationPreferences(transform: suspend (ApplicationPreferences) -> ApplicationPreferences) {
        applicationPreferences.value = transform(applicationPreferences.value)
    }

    override suspend fun updatePlayerPreferences(transform: suspend (PlayerPreferences) -> PlayerPreferences) {
        val value = transform(playerPreferences.value)
        playerPreferences.value = value
        playerMemory.edit().putFloat("brightness", value.playerBrightness)
            .putFloat("subtitleOffsetY", value.subtitleOffsetY).apply()
    }

    override suspend fun resetPreferences() {
        playerMemory.edit().clear().apply()
        applicationPreferences.value = ApplicationPreferences()
        playerPreferences.value = PlayerPreferences()
    }
}
