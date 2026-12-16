package com.example.streamplayer

import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.log10
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var engine: ExoPlayer
    private lateinit var selector: DefaultTrackSelector
    private var session: MediaSession? = null
    private val store by lazy { StreamStore.get(this) }
    private val handler = Handler(Looper.getMainLooper())
    private val effects = PlaybackEffects()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val trackMemory by lazy { PlaybackTrackMemory(this) }
    private var trackSelectionPending = false
    private var appliedAudioPolicy: AudioPolicy? = null
    private data class AudioPolicy(
        val requestFocus: Boolean, val noisy: Boolean, val boost: Boolean, val tunnel: Boolean,
        val audioLanguage: String, val subtitleLanguage: String,
    )
    private var currentEntry: StreamEntry? = null
    private var videoDecoder: String? = null
    private var audioDecoder: String? = null
    private val decoderListener = object : AnalyticsListener {
        override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String,
            initializedTimestampMs: Long, initializationDurationMs: Long) { videoDecoder = decoderName }
        override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String,
            initializedTimestampMs: Long, initializationDurationMs: Long) { audioDecoder = decoderName }
        override fun onVideoDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
            videoDecoder = null
        }
        override fun onAudioDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
            audioDecoder = null
        }
        override fun onVideoDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
            if (videoDecoder == decoderName) videoDecoder = null
        }
        override fun onAudioDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
            if (audioDecoder == decoderName) audioDecoder = null
        }
    }
    private var currentBookmark = 0L
    private var playedEntry = false
    private var lastBookmarkWrite = 0L

    private val sleep = Runnable { engine.pause() }
    private val samplePosition = object : Runnable {
        override fun run() {
            if (!::engine.isInitialized) return
            if (engine.isPlaying) writeBookmark()
            handler.postDelayed(this, 10_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val settings = store.state.value.settings
        val buffer = settings.bufferMs.coerceIn(2_000, 180_000)
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(minOf(15_000, buffer), buffer, 1_000, 2_000)
            .build()
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        renderers.setMediaCodecSelector { mime, secure, tunnel ->
            val decoders = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunnel)
            when (store.state.value.settings.decoder.lowercase()) {
                "software" -> decoders.sortedByDescending { it.softwareOnly }
                "hardware" -> decoders.sortedByDescending { it.hardwareAccelerated }
                else -> decoders
            }
        }
        selector = DefaultTrackSelector(this)
        engine = ExoPlayer.Builder(this, renderers)
            .setLoadControl(load)
            .setMediaSourceFactory(StreamMediaSourceFactory(this) { store.state.value.settings })
            .setTrackSelector(selector)
            .build()
        engine.setWakeMode(C.WAKE_MODE_LOCAL)
        engine.addListener(PlaybackListener())
        engine.addAnalyticsListener(decoderListener)
        engine.setPlaybackSpeed(settings.defaultPlaybackSpeed.safePlaybackSpeed())
        serviceScope.launch {
            store.state.map { it.settings.audioPolicy() }.distinctUntilChanged().collect(::applyAudioPolicy)
        }
        applyDefaults()
        val resume = PendingIntent.getActivity(
            this, 0,
            Intent(this, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        session = MediaSession.Builder(this, engine)
            .setSessionActivity(resume)
            .setCallback(SessionCallback())
            .build()
        handler.post(samplePosition)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        session.takeIf { controllerInfo.packageName == packageName || controllerInfo.isTrusted }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!store.backgroundPlaybackEnabled && ::engine.isInitialized) {
            engine.pause()
            writeBookmark(force = true)
            stopSelf()
        } else {
            super.onTaskRemoved(rootIntent)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        if (::engine.isInitialized) {
            writeBookmark(force = true)
            effects.release()
            session?.release()
            session = null
            engine.release()
        }
        super.onDestroy()
    }

    private fun applyDefaults() {
        val settings = store.state.value.settings
        applyAudioPolicy(settings.audioPolicy())
        engine.setPauseAtEndOfMediaItems(!settings.autoplayNext)
    }

    private fun AppSettings.audioPolicy() = AudioPolicy(
        requireAudioFocus, pauseOnDisconnect, volumeBoostEnabled, playerInteraction.tunneledPlayback,
        audioLanguage, subtitleLanguage,
    )

    private fun applyAudioPolicy(policy: AudioPolicy) {
        val previous = appliedAudioPolicy
        if (previous?.requestFocus != policy.requestFocus) {
            engine.setAudioAttributes(AudioAttributes.DEFAULT, policy.requestFocus)
        }
        if (previous?.noisy != policy.noisy) engine.setHandleAudioBecomingNoisy(policy.noisy)
        if (previous?.boost != policy.boost && !policy.boost) effects.apply(100, null)
        appliedAudioPolicy = policy
        if (previous?.audioLanguage != policy.audioLanguage || previous?.subtitleLanguage != policy.subtitleLanguage) {
            val parameters = engine.trackSelectionParameters
            val changed = parameters.withLanguagePreferences(policy.audioLanguage, policy.subtitleLanguage)
            if (parameters != changed) engine.trackSelectionParameters = changed
        }
        updateTunneling()
    }

    private fun updateTunneling() {
        // Tunnel-capable hardware can skip the normal audio path. Prefer the
        // user’s active EQ/boost rather than quietly bypassing its processing.
        val wanted = appliedAudioPolicy?.tunnel == true && !effects.isProcessing
        if (selector.parameters.tunnelingEnabled == wanted) return
        selector.setParameters(selector.parameters.buildUpon().setTunnelingEnabled(wanted))
    }

    private fun writeBookmark(force: Boolean = false) {
        val entry = currentEntry ?: return
        if (!playedEntry || entry.url.isBlank()) return
        currentBookmark = if (engine.playbackState == Player.STATE_ENDED) 0
            else engine.currentPosition.coerceAtLeast(0)
        if (force || kotlin.math.abs(currentBookmark - lastBookmarkWrite) >= 5_000) {
            store.recordPlayback(entry, currentBookmark, false)
            lastBookmarkWrite = currentBookmark
        }
    }

    private inner class PlaybackListener : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            currentEntry?.takeIf { playedEntry && it.url.isNotBlank() }?.let {
                store.recordPlayback(it, currentBookmark, false)
            }
            // Restart/repeat of the same item should preserve the current manual choice.
            val next = mediaItem?.toStreamEntry()
            if (currentEntry?.id != next?.id || currentEntry?.url != next?.url) {
                trackSelectionPending = store.state.value.settings.rememberTracks && next != null
                trackMemory.reset(engine)
            }
            currentEntry = next
            currentBookmark = engine.currentPosition.coerceAtLeast(0)
            lastBookmarkWrite = currentBookmark
            playedEntry = false
            if (engine.isPlaying) markPlaying()
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (!trackSelectionPending ||
                !events.containsAny(Player.EVENT_TRACKS_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION) ||
                player.currentTracks.groups.isEmpty()
            ) return
            // Mark in-flight before applying parameters, so a synchronous track event cannot recurse.
            trackSelectionPending = false
            if (store.state.value.settings.rememberTracks) {
                trackSelectionPending = !trackMemory.restore(engine, currentEntry)
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (oldPosition.mediaItemIndex != newPosition.mediaItemIndex ||
                oldPosition.mediaItem?.mediaId != newPosition.mediaItem?.mediaId) {
                currentBookmark = if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) 0L
                    else oldPosition.positionMs.coerceAtLeast(0)
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) markPlaying() else writeBookmark(force = true)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                currentEntry?.takeIf { playedEntry && it.url.isNotBlank() }?.let {
                    store.recordPlayback(it, 0, false)
                }
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) = effects.attach(audioSessionId)

        private fun markPlaying() {
            val entry = currentEntry ?: engine.currentMediaItem?.toStreamEntry()?.also { currentEntry = it }
                ?: return
            if (!playedEntry && entry.url.isNotBlank()) {
                currentBookmark = engine.currentPosition.coerceAtLeast(0)
                store.recordPlayback(entry, currentBookmark, true)
                playedEntry = true
            }
        }
    }

    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession, controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            if (controller.packageName != packageName) return super.onConnect(session, controller)
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(COMMAND_AUDIO, Bundle.EMPTY))
                .add(SessionCommand(COMMAND_SLEEP, Bundle.EMPTY))
                .add(SessionCommand(COMMAND_STATS, Bundle.EMPTY))
                .add(SessionCommand(COMMAND_SUBTITLE_DELAY, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onAddMediaItems(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>
        ): ListenableFuture<List<MediaItem>> {
            if (controller.packageName != packageName) return Futures.immediateFuture(emptyList())
            applyDefaults()
            return Futures.immediateFuture(mediaItems.mapNotNull { item ->
                item.requestedEntry()?.takeUnless { it.referencesVault(this@PlaybackService) }
                    ?.let { item.withResolvedRequest() }
            })
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand, args: Bundle
        ): ListenableFuture<SessionResult> {
            if (controller.packageName != packageName) {
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_PERMISSION_DENIED))
            }
            val result = when (customCommand.customAction) {
                COMMAND_AUDIO -> {
                    effects.apply(
                        if (store.state.value.settings.volumeBoostEnabled) args.getInt("boost", 100) else 100,
                        args.getIntArray("eq"),
                    )
                    updateTunneling()
                    SessionResult(SessionResult.RESULT_SUCCESS)
                }
                COMMAND_SLEEP -> {
                    handler.removeCallbacks(sleep)
                    val ms = args.getLong("delayMs").coerceIn(0, 86_400_000)
                    if (ms > 0) handler.postDelayed(sleep, ms)
                    SessionResult(SessionResult.RESULT_SUCCESS)
                }
                COMMAND_SUBTITLE_DELAY -> changeSubtitleTiming(args)
                COMMAND_STATS -> SessionResult(SessionResult.RESULT_SUCCESS, Bundle().apply {
                    val counters = engine.videoDecoderCounters
                    counters?.ensureUpdated()
                    putInt("droppedFrames", counters?.droppedBufferCount ?: 0)
                    putInt("bitrate", engine.videoFormat?.bitrate ?: -1)
                    putString("mediaId", engine.currentMediaItem?.mediaId)
                    engine.videoFormat?.let {
                        putString("videoMime", it.sampleMimeType)
                        putString("videoCodec", it.codecs)
                        putInt("videoWidth", it.width)
                        putInt("videoHeight", it.height)
                        putFloat("fps", it.frameRate)
                        putString("videoDecoder", videoDecoder)
                    }
                    engine.audioFormat?.let {
                        putString("audioMime", it.sampleMimeType)
                        putString("audioCodec", it.codecs)
                        putInt("audioChannels", it.channelCount)
                        putInt("audioSampleRate", it.sampleRate)
                        putInt("audioBitrate", it.bitrate)
                        putString("audioDecoder", audioDecoder)
                    }
                })
                else -> SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED)
            }
            return Futures.immediateFuture(result)
        }
    }

    private fun changeSubtitleTiming(args: Bundle): SessionResult {
        val item = engine.currentMediaItem
        if (item == null || args.getString("mediaId") != item.mediaId ||
            !engine.isCurrentMediaItemSeekable || !EmbeddedSubtitleTiming.supported(this, item.toStreamEntry()) ||
            !engine.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT)
        ) return SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED)

        val millis = args.getInt("delayMs").coerceIn(-SubtitleDelayValue.LIMIT_MS, SubtitleDelayValue.LIMIT_MS)
        if (millis == EmbeddedSubtitleTiming.offset(item.localConfiguration?.customCacheKey)) {
            return SessionResult(SessionResult.RESULT_SUCCESS)
        }
        val index = engine.currentMediaItemIndex
        val position = engine.currentPosition
        val selections = engine.trackSelectionParameters
        val playing = engine.playWhenReady
        // Custom cache keys identify otherwise identical progressive source versions. This app
        // doesn't write a media cache. Media3 reloads just this one item instead of the whole queue.
        val updated = item.buildUpon().setCustomCacheKey(EmbeddedSubtitleTiming.key(millis)).build()
        EmbeddedSubtitleTiming.remember(item.mediaId, millis)
        engine.replaceMediaItem(index, updated)
        engine.seekTo(index, position)
        engine.trackSelectionParameters = selections
        engine.playWhenReady = playing
        if (engine.playbackState == Player.STATE_IDLE) engine.prepare()
        return SessionResult(SessionResult.RESULT_SUCCESS)
    }

    companion object {
        const val COMMAND_SUBTITLE_DELAY = "streamplayer.subtitleDelay"
        const val COMMAND_AUDIO = "streamplayer.audio"
        const val COMMAND_SLEEP = "streamplayer.sleep"
        const val COMMAND_STATS = "streamplayer.stats"
    }
}

internal class PlaybackEffects {
    private var equalizer: Equalizer? = null
    private var enhancer: LoudnessEnhancer? = null
    private var percent = 100
    private var gains = IntArray(5)
    private var audioSessionId = C.AUDIO_SESSION_ID_UNSET
    val isProcessing: Boolean get() = percent != 100 || gains.any { it != 0 }

    fun attach(id: Int) {
        if (id == audioSessionId) return
        release()
        audioSessionId = id
        if (id <= 0) return
        equalizer = runCatching { Equalizer(0, id) }.getOrNull()
        enhancer = runCatching { LoudnessEnhancer(id) }.getOrNull()
        update()
    }

    fun apply(boost: Int, values: IntArray?) {
        percent = boost.coerceIn(100, 200)
        values?.takeIf { it.isNotEmpty() }?.let { gains = it.map { db -> db.coerceIn(-15, 15) }.toIntArray() }
        update()
    }

    private fun update() {
        runCatching {
            enhancer?.apply {
                setTargetGain((2000.0 * log10(percent / 100.0)).roundToInt())
                enabled = percent != 100
            }
        }
        runCatching {
            equalizer?.apply {
                for (i in 0 until numberOfBands.toInt()) {
                    val j = if (numberOfBands <= 1) 0 else (i * (gains.size - 1).toFloat() / (numberOfBands - 1)).roundToInt()
                    val level = (gains[j] * 100).coerceIn(bandLevelRange[0].toInt(), bandLevelRange[1].toInt())
                    setBandLevel(i.toShort(), level.toShort())
                }
                enabled = gains.any { it != 0 }
            }
        }
    }

    fun release() {
        runCatching { equalizer?.release() }
        runCatching { enhancer?.release() }
        equalizer = null
        enhancer = null
        audioSessionId = C.AUDIO_SESSION_ID_UNSET
    }
}
