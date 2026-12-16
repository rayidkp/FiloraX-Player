package com.example.streamplayer

import android.app.KeyguardManager
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executor
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {
    private lateinit var root: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var chrome: PlayerChrome
    private lateinit var statusView: TextView
    private lateinit var statsView: TextView
    private lateinit var controls: PlayerOptions
    private lateinit var gestures: PlaybackGestures
    private lateinit var gestureFeedback: GestureFeedback
    private lateinit var subtitles: ExternalSubtitles
    private lateinit var translation: SubtitleTranslation
    private val uiHandler = Handler(Looper.getMainLooper())
    private val uiExecutor = Executor { command -> uiHandler.post(command) }
    private val store by lazy { StreamStore.get(applicationContext) }
    private val trackMemory by lazy { PlaybackTrackMemory(this) }
    private var appliedSettings: AppSettings? = null
    private var manualOrientation: Int? = null
    private var boostPercent = 100
    internal val volumeBoostEnabled: Boolean get() = store.state.value.settings.volumeBoostEnabled
    internal val systemVolumePanelOnHeadset: Boolean get() = store.state.value.settings.systemVolumePanelOnHeadset
    internal val currentVolumeBoost: Int get() = boostPercent.takeIf { volumeBoostEnabled } ?: 100
    private var connection: ListenableFuture<MediaController>? = null
    internal var controller: Player? = null
        private set
    internal val isPrivatePlayback: Boolean get() = intent.hasExtra(EXTRA_PRIVATE_LAUNCH)
    private var privateEngine: ExoPlayer? = null
    private val privateEffects = PlaybackEffects()
    private val privateSleep = Runnable { privateEngine?.pause() }
    private var privateClosed = false
    private var screenReceiverRegistered = false
    private val privateScreenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) closePrivatePlayback()
        }
    }
    private var queuedIntent: Intent? = null
    private var recreated = false
    private var restoreIndex = 0
    private var restorePosition: Long? = null
    private var restorePlaying = true
    private var restoreShuffle: Boolean? = null
    private var restoreRepeat: Int? = null
    private var restoreSpeed: Float? = null
    private var gestureTarget = false
    private var persistentError = false
    private var stopped = false
    private var droppedFrames = -1
    private var bitrate = -1
    internal val backgroundPlaybackEnabled: Boolean
        get() = !isPrivatePlayback && store.backgroundPlaybackEnabled
    internal var aspect = 0
        private set
    private var videoZoom = 1f
    private var panX = 0f
    private var panY = 0f
    internal val interactionSettings get() = store.state.value.settings.playerInteraction
    internal var locked = false
        private set
    internal var showStats = false
        private set

    private val chooseSubtitles = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) subtitles.pick(uri)
    }

    private val clearStatus = Runnable {
        if (!persistentError) statusView.visibility = View.GONE
    }

    private val statsTicker = object : Runnable {
        override fun run() {
            if (!showStats || stopped || isInPictureInPictureMode) return
            val c = controller ?: return
            if (c === privateEngine) {
                val counters = privateEngine?.videoDecoderCounters
                counters?.ensureUpdated()
                droppedFrames = counters?.droppedBufferCount ?: 0
                bitrate = privateEngine?.videoFormat?.bitrate ?: -1
            }
            drawStats(c)
            val command = SessionCommand(PlaybackService.COMMAND_STATS, Bundle.EMPTY)
            val remote = c as? MediaController
            if (remote?.isSessionCommandAvailable(command) == true) {
                val result = remote.sendCustomCommand(command, Bundle.EMPTY)
                result.addListener({
                    if (controller === c && isActive()) {
                        runCatching {
                            val b = result.get().extras
                            droppedFrames = b.getInt("droppedFrames", -1)
                            bitrate = b.getInt("bitrate", -1)
                            if (showStats) drawStats(c)
                        }
                    }
                }, uiExecutor)
            }
            uiHandler.postDelayed(this, 1250)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            showMessage(error.errorCodeName, persistent = true)
        }

        override fun onCues(cueGroup: CueGroup) {
            translation.onCues(cueGroup.cues)
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            translation.invalidate()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            translation.invalidate()
            clearError()
            droppedFrames = -1
            bitrate = -1
            if (!isPrivatePlayback) subtitles.refreshForItem(mediaItem?.mediaId)
            updateOrientation()
            refreshAutoPip()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            updateOrientation()
            refreshAutoPip()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = refreshAutoPip()

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            refreshAutoPip()
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            if (isPrivatePlayback) privateEffects.attach(audioSessionId)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) clearError()
            refreshAutoPip()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isPrivatePlayback) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val appearance = store.state.value.settings
        StreamPalette.apply(this, StreamPalette.effective(appearance.palette), appearance.highContrastDark)
        setupFullscreenWindow()
        setContentView(R.layout.activity_player)
        root = findViewById(R.id.player_root)
        playerView = findViewById(R.id.player)
        statusView = findViewById(R.id.player_status)
        statsView = findViewById(R.id.player_stats)
        subtitles = ExternalSubtitles(this, playerView)
        translation = SubtitleTranslation(this, playerView)
        chrome = PlayerChrome(this, findViewById(R.id.player_chrome))
        controls = PlayerOptions(this, chrome.menuAnchor, subtitles)
        gestureFeedback = GestureFeedback(this, root)
        gestures = PlaybackGestures(this)
        keepOverlaysClearOfCutout()
        val settings = store.state.value.settings
        applyPlayerPreferences(settings)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    store.state.map { it.settings }.distinctUntilChanged().collect(::applyPlayerPreferences)
                }
                store.backgroundPlaybackChanges.collect { chrome.refreshBackground() }
            }
        }
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) applyAspect()
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        immersive()
        recreated = savedInstanceState != null
        restoreIndex = savedInstanceState?.getInt(STATE_INDEX, 0) ?: 0
        restorePosition = savedInstanceState?.takeIf { it.containsKey(STATE_POSITION) }?.getLong(STATE_POSITION)
        restorePlaying = savedInstanceState?.getBoolean(STATE_PLAYING, true) ?: true
        restoreShuffle = savedInstanceState?.takeIf { it.containsKey(STATE_SHUFFLE) }?.getBoolean(STATE_SHUFFLE)
        restoreRepeat = savedInstanceState?.takeIf { it.containsKey(STATE_REPEAT) }?.getInt(STATE_REPEAT)
        restoreSpeed = savedInstanceState?.takeIf { it.containsKey(STATE_SPEED) }?.getFloat(STATE_SPEED)
        setAspect(savedInstanceState?.getInt(STATE_ASPECT, 0) ?: 0)
        videoZoom = savedInstanceState?.getFloat(STATE_ZOOM)?.takeIf { it.isFinite() }
            ?.coerceIn(1f, MAX_VIDEO_ZOOM) ?: 1f
        panX = savedInstanceState?.getFloat(STATE_PAN_X)?.takeIf { it.isFinite() } ?: 0f
        panY = savedInstanceState?.getFloat(STATE_PAN_Y)?.takeIf { it.isFinite() } ?: 0f
        applyVideoZoom()
        playerView.post { applyVideoZoom() }
        setScreenLock(savedInstanceState?.getBoolean(STATE_LOCK, false) ?: false)
        showStats = savedInstanceState?.getBoolean(STATE_STATS, false) ?: false
        subtitles.restore(savedInstanceState.takeUnless { isPrivatePlayback })
        controls.restore(savedInstanceState.takeUnless { isPrivatePlayback })
        if (!isPrivatePlayback) queuedIntent = intent
    }

    override fun onStart() {
        super.onStart()
        stopped = false
        if (isPrivatePlayback) return // This mode never opens a media controller/session.
        if (connection != null) return
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        connection = future
        future.addListener({
            if (connection !== future || stopped) return@addListener
            val c = runCatching { future.get() }.getOrElse {
                showMessage("PLAYER_CONNECTION_ERROR", persistent = true)
                return@addListener
            }
            controller = c
            playerView.player = c
            chrome.bind(c)
            c.addListener(playerListener)
            val request = queuedIntent ?: intent.takeIf { c.mediaItemCount == 0 }
            queuedIntent = null
            if (request != null) {
                val requestId = request.getStringExtra(EXTRA_LAUNCH)
                val alreadyPlaying = c.mediaItemCount > 0 && recreated && PlaybackLaunches.activeId == requestId
                if (!alreadyPlaying) startRequest(c, request, restored = recreated)
            }
            recreated = false
            updateOrientation()
            refreshAutoPip()
            c.playerError?.let { playerListener.onPlayerError(it) }
            subtitles.refreshForItem(c.currentMediaItem?.mediaId)
            syncTranslationVisibility()
            updateStatsTicker()
        }, uiExecutor)
    }

    override fun onStop() {
        stopped = true
        gestures.cancel()
        gestureFeedback.hide()
        uiHandler.removeCallbacks(statsTicker)
        if (isPrivatePlayback) {
            closePrivatePlayback()
            unregisterPrivateScreenReceiver()
            super.onStop()
            return
        }
        if (store.ready.value && store.state.value.settings.rememberBrightness) {
            regularSessionBrightness?.let { brightness ->
                getSharedPreferences(BRIGHTNESS_PREFS, MODE_PRIVATE).edit()
                    .putFloat(BRIGHTNESS_VALUE, brightness).apply()
            }
        }
        val c = controller
        if (c != null) {
            captureState(c)
            val allowBackground = backgroundPlaybackEnabled
            if (!allowBackground && !isInPictureInPictureMode && !isChangingConfigurations) c.pause()
            c.removeListener(playerListener)
        }
        chrome.bind(null)
        playerView.player = null
        controller = null
        connection?.let { MediaController.releaseFuture(it) }
        connection = null
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (isPrivatePlayback) return
        controller?.let {
            captureState(it)
        }
        outState.putInt(STATE_INDEX, restoreIndex)
        restorePosition?.let { outState.putLong(STATE_POSITION, it) }
        outState.putBoolean(STATE_PLAYING, restorePlaying)
        restoreShuffle?.let { outState.putBoolean(STATE_SHUFFLE, it) }
        restoreRepeat?.let { outState.putInt(STATE_REPEAT, it) }
        restoreSpeed?.let { outState.putFloat(STATE_SPEED, it) }
        outState.putInt(STATE_ASPECT, aspect)
        outState.putFloat(STATE_ZOOM, videoZoom)
        outState.putFloat(STATE_PAN_X, panX)
        outState.putFloat(STATE_PAN_Y, panY)
        outState.putBoolean(STATE_LOCK, locked)
        outState.putBoolean(STATE_STATS, showStats)
        controls.save(outState)
        subtitles.save(outState)
    }

    private fun captureState(c: Player) {
        if (c.mediaItemCount == 0) return
        restoreIndex = c.currentMediaItemIndex
        restorePosition = c.currentPosition
        restorePlaying = c.playWhenReady
        restoreShuffle = c.shuffleModeEnabled
        restoreRepeat = c.repeatMode
        restoreSpeed = c.playbackParameters.speed
    }

    override fun onDestroy() {
        if (isPrivatePlayback) {
            closePrivatePlayback()
            unregisterPrivateScreenReceiver()
        }
        uiHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (isPrivatePlayback || intent.hasExtra(EXTRA_PRIVATE_LAUNCH)) return
        val c = controller as? MediaController
        if (intent.hasExtra(EXTRA_LAUNCH)) {
            recreated = false
            setIntent(intent)
            if (c != null) startRequest(c, intent, restored = false) else queuedIntent = intent
        }
    }

    private fun startRequest(c: MediaController, intent: Intent, restored: Boolean) {
        if (!intent.hasExtra(EXTRA_LAUNCH)) return // Notification opens the existing session.
        gestures.cancel()
        gestureFeedback.hide()
        val id = intent.getStringExtra(EXTRA_LAUNCH)
        val entries = PlaybackLaunches.load(this, id)?.filterNot { it.referencesVault(this) }
        if (entries.isNullOrEmpty()) {
            showMessage("PLAYBACK_QUEUE_UNAVAILABLE", persistent = true)
            return
        }
        val reuse = restored || (PlaybackLaunches.activeId == id && restorePosition != null)
        val index = (if (reuse) restoreIndex else intent.getIntExtra(EXTRA_INDEX, 0)).coerceIn(entries.indices)
        val time = (if (reuse) restorePosition else null) ?: intent.getLongExtra(EXTRA_POSITION, 0)
        clearError()
        statusView.visibility = View.GONE
        c.setMediaItems(entries.map { subtitles.restoreEntry(it).toMediaItem() }, index, time.coerceAtLeast(0))
        PlaybackLaunches.activeId = id
        c.shuffleModeEnabled = (if (reuse) restoreShuffle else null) ?: intent.getBooleanExtra(EXTRA_SHUFFLE, false)
        val queueRepeat = intent.getIntExtra(EXTRA_REPEAT, Player.REPEAT_MODE_OFF)
        c.repeatMode = ((if (reuse) restoreRepeat else null)
            ?: (if (entries.size > 1 || queueRepeat != Player.REPEAT_MODE_OFF) queueRepeat
                else interactionSettings.defaultRepeat)).coerceIn(0, 2)
        if (!reuse) setAspect(interactionSettings.defaultAspect)
        c.setPlaybackSpeed(
            ((if (reuse) restoreSpeed else null) ?: store.state.value.settings.defaultPlaybackSpeed).safePlaybackSpeed(),
        )
        c.prepare()
        if (!reuse || restorePlaying) c.play() else c.pause()
    }

    private fun isActive(): Boolean = !stopped && !isDestroyed && !isFinishing

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    override fun onResume() {
        super.onResume()
        immersive()
        if (isPrivatePlayback && privateEngine == null && !privateClosed) startPrivatePlayback()
        if (!isPrivatePlayback) playerView.post { syncTranslationVisibility() }
    }

    private fun syncTranslationVisibility() {
        if (isPrivatePlayback || isInPictureInPictureMode ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        translation.activate()
        controller?.let { c ->
            if (c.isCommandAvailable(Player.COMMAND_GET_TEXT)) translation.onCues(c.currentCues.cues)
        }
    }

    override fun onPause() {
        translation.deactivate()
        gestures.cancel()
        gestureFeedback.hide()
        if (isPrivatePlayback) closePrivatePlayback()
        super.onPause()
    }

    override fun onUserLeaveHint() {
        if (isPrivatePlayback) closePrivatePlayback()
        else if (Build.VERSION.SDK_INT < 31 && shouldAutoPip()) startPip()
        super.onUserLeaveHint()
    }

    private fun startPrivatePlayback() {
        // The token is consumed only when active. A process restart cannot resume private media.
        val file = PrivatePlayback.consume(this, intent.getStringExtra(EXTRA_PRIVATE_LAUNCH))
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (file == null || keyguard == null || !keyguard.isDeviceSecure || keyguard.isDeviceLocked) {
            closePrivatePlayback()
            return
        }
        runCatching {
            ContextCompat.registerReceiver(
                this, privateScreenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            screenReceiverRegistered = true
            val player = PrivatePlayback.newPlayer(this, file).apply {
                val settings = store.state.value.settings
                setPlaybackSpeed(settings.defaultPlaybackSpeed.safePlaybackSpeed())
                setAudioAttributes(AudioAttributes.DEFAULT, settings.requireAudioFocus)
                setHandleAudioBecomingNoisy(settings.pauseOnDisconnect)
                trackSelectionParameters = trackSelectionParameters.withLanguagePreferences(settings)
            }
            privateEngine = player
            controller = player
            playerView.player = player
            chrome.bind(player)
            player.addListener(playerListener)
            privateEffects.attach(player.audioSessionId)
            player.prepare()
            player.play()
            updateStatsTicker()
        }.onFailure { closePrivatePlayback() }
    }

    private fun closePrivatePlayback() {
        if (privateClosed) return
        privateClosed = true
        gestures.cancel()
        gestureFeedback.hide()
        uiHandler.removeCallbacks(privateSleep)
        uiHandler.removeCallbacks(statsTicker)
        playerView.videoSurfaceView?.visibility = View.INVISIBLE
        playerView.visibility = View.INVISIBLE
        chrome.suppress(true)
        statusView.visibility = View.GONE
        statsView.visibility = View.GONE
        chrome.bind(null)
        playerView.player = null
        controller = null
        privateEffects.release()
        val player = privateEngine
        privateEngine = null
        player?.run {
            removeListener(playerListener)
            runCatching { stop() }
            runCatching { clearMediaItems() }
            release()
        }
        if (!isFinishing) finish()
    }

    private fun unregisterPrivateScreenReceiver() {
        if (!screenReceiverRegistered) return
        screenReceiverRegistered = false
        unregisterReceiver(privateScreenReceiver)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyAspect()
        immersive()
        ViewCompat.requestApplyInsets(root)
    }

    private fun applyPlayerPreferences(settings: AppSettings) {
        val previous = appliedSettings
        appliedSettings = settings
        if (previous?.subtitlePreferences != settings.subtitlePreferences) {
            subtitles.setPreferences(settings.subtitlePreferences)
        }
        if (previous?.hiddenPlayerShortcuts != settings.hiddenPlayerShortcuts ||
            previous?.palette != settings.palette
        ) applyControllerPreferences(settings.hiddenPlayerShortcuts, settings.palette)
        if (previous?.controllerTimeoutSeconds != settings.controllerTimeoutSeconds ||
            previous?.materialYouControls != settings.materialYouControls
        ) chrome.setControllerBehavior(settings.controllerTimeoutSeconds, settings.materialYouControls)
        if (previous?.playerInteraction != settings.playerInteraction) {
            chrome.applyInteractionStyle(settings.playerInteraction)
        }
        if (previous?.playerOrientation != settings.playerOrientation) {
            manualOrientation = null
            updateOrientation()
        }
        if (previous?.rememberBrightness != settings.rememberBrightness && (!isPrivatePlayback || !settings.rememberBrightness)) {
            if (!settings.rememberBrightness) {
                regularSessionBrightness = null
                if (store.ready.value) getSharedPreferences(BRIGHTNESS_PREFS, MODE_PRIVATE).edit()
                    .remove(BRIGHTNESS_VALUE).apply()
            } else if (!isPrivatePlayback) {
                val remembered = regularSessionBrightness ?: getSharedPreferences(BRIGHTNESS_PREFS, MODE_PRIVATE)
                    .getFloat(BRIGHTNESS_VALUE, Float.NaN).takeIf { it in .02f..1f }
                remembered?.let(::applyGestureBrightness)
            }
        }
        if (previous?.volumeBoostEnabled != settings.volumeBoostEnabled && !settings.volumeBoostEnabled) {
            boostPercent = 100
            privateEffects.apply(100, null)
        }
        if (previous?.autoPip != settings.autoPip) refreshAutoPip()
    }

    private fun applyControllerPreferences(hidden: Set<String>, palette: String) {
        chrome.setVisibleShortcuts(hidden)
        val paletteContext = when (StreamPalette.effective(palette)) {
            "dynamic" -> DynamicColors.wrapContextIfAvailable(this)
            "ocean" -> ContextThemeWrapper(this, R.style.StreamPalette_Ocean)
            "forest" -> ContextThemeWrapper(this, R.style.StreamPalette_Forest)
            "lavender" -> ContextThemeWrapper(this, R.style.StreamPalette_Lavender)
            else -> null
        }
        val accent = MaterialColors.getColor(
            paletteContext ?: this, androidx.appcompat.R.attr.colorPrimary, 0xFFF6B3A9.toInt(),
        )
        chrome.setAccentColor(accent)
        gestureFeedback.setAccent(accent)
    }

    @Suppress("DEPRECATION")
    private fun setupFullscreenWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 28) {
            window.navigationBarDividerColor = Color.TRANSPARENT
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30)
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
    }

    private fun immersive() {
        if (isInPictureInPictureMode) return
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun keepOverlaysClearOfCutout() {
        val stats = statsView.layoutParams as FrameLayout.LayoutParams
        val status = statusView.layoutParams as FrameLayout.LayoutParams
        val statsStart = stats.marginStart
        val statsTop = stats.topMargin
        val statusStart = status.marginStart
        val statusEnd = status.marginEnd
        val statusBottom = status.bottomMargin
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val rtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val start = if (rtl) cutout.right else cutout.left
            val end = if (rtl) cutout.left else cutout.right
            if (stats.marginStart != statsStart + start || stats.topMargin != statsTop + cutout.top) {
                stats.marginStart = statsStart + start
                stats.topMargin = statsTop + cutout.top
                statsView.layoutParams = stats
            }
            if (status.marginStart != statusStart + start || status.marginEnd != statusEnd + end ||
                status.bottomMargin != statusBottom + cutout.bottom) {
                status.marginStart = statusStart + start
                status.marginEnd = statusEnd + end
                status.bottomMargin = statusBottom + cutout.bottom
                statusView.layoutParams = status
            }
            insets // The video fills the window; Chrome applies its own insets to tap targets.
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!::chrome.isInitialized) return super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            gestureTarget = !isInPictureInPictureMode && !chrome.intercepts(event) &&
                !startsInSystemGestureRegion(event)
        }
        if (!gestureTarget) return super.dispatchTouchEvent(event)
        if (locked) {
            if (event.actionMasked == MotionEvent.ACTION_UP) chrome.show()
        } else gestures.onTouch(event)
        return true
    }

    private fun startsInSystemGestureRegion(event: MotionEvent): Boolean {
        val insets = ViewCompat.getRootWindowInsets(root)?.getInsets(WindowInsetsCompat.Type.systemGestures())
            ?: return false
        return event.x < insets.left || event.x >= root.width - insets.right ||
            event.y >= root.height - insets.bottom
    }

    internal fun showGestureFeedback(
        style: GestureFeedback.Style, label: String, detail: String = "", progress: Float? = null,
        level: Int = 0, muted: Boolean = false,
    ) {
        if (!locked && !isInPictureInPictureMode && !persistentError) {
            chrome.hideForGesture()
            gestureFeedback.show(style, label, detail, progress, level, muted)
        }
    }

    internal fun releaseGestureFeedback() = gestureFeedback.release()
    internal fun hideGestureFeedback() = gestureFeedback.hide()

    internal fun applyGestureBrightness(amount: Float) {
        window.attributes = window.attributes.apply { screenBrightness = amount.coerceIn(.02f, 1f) }
        if (!isPrivatePlayback && store.state.value.settings.rememberBrightness) {
            regularSessionBrightness = amount
        }
    }

    internal fun applyVolumeBoost(percent: Int) {
        sendPlaybackCommand(PlaybackService.COMMAND_AUDIO, Bundle().apply { putInt("boost", percent) })
    }

    internal fun rememberCurrentTrackSelection(type: Int) {
        if (!isPrivatePlayback && store.state.value.settings.rememberTracks) {
            controller?.let { trackMemory.remember(it, type) }
        }
    }

    internal fun toggleController() = chrome.toggle()
    internal fun showPlaybackOptions() = controls.show()
    internal fun showQueue() = chrome.showQueue()
    internal fun toggleShuffle() = chrome.toggleShuffle()
    internal fun toggleBackgroundPlayback() {
        if (locked || isInPictureInPictureMode || isPrivatePlayback) return
        store.toggleBackgroundPlayback()
        chrome.refreshBackground()
    }
    internal fun togglePlaybackMute() = controls.toggleMute()
    internal fun showPlaybackSpeed() = controls.setSpeed()
    internal fun showPlaybackTrack(type: Int) = controls.selectTrack(
        if (type == androidx.media3.common.C.TRACK_TYPE_AUDIO) "Audio track" else "Subtitle track", type,
    )
    internal fun showPlaybackAspect() = dialog("Aspect ratio", ASPECTS, aspect, ::setAspect)
    internal fun showPlaybackRepeat() = controls.selectRepeat()
    internal fun showPlaybackAudio() = controls.audio()

    internal fun sendPlaybackCommand(action: String, data: Bundle) {
        val player = controller ?: return
        if (action == PlaybackService.COMMAND_AUDIO) {
            boostPercent = if (volumeBoostEnabled) data.getInt("boost", 100).coerceIn(100, 200) else 100
            data.putInt("boost", boostPercent)
        }
        if (player === privateEngine) {
            when (action) {
                PlaybackService.COMMAND_AUDIO ->
                    privateEffects.apply(data.getInt("boost", 100), data.getIntArray("eq"))
                PlaybackService.COMMAND_SLEEP -> {
                    uiHandler.removeCallbacks(privateSleep)
                    val delay = data.getLong("delayMs").coerceIn(0L, 86_400_000L)
                    if (delay > 0L) uiHandler.postDelayed(privateSleep, delay)
                }
            }
        } else if (player is MediaController) {
            val command = SessionCommand(action, Bundle.EMPTY)
            if (player.isSessionCommandAvailable(command)) player.sendCustomCommand(command, data)
            else showMessage("Control unavailable")
        }
    }

    internal fun rotatePlayback() {
        manualOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        updateOrientation()
    }

    internal fun followDeviceRotation() {
        manualOrientation = ActivityInfo.SCREEN_ORIENTATION_USER
        updateOrientation()
    }

    private fun updateOrientation() {
        if (isInPictureInPictureMode || isFinishing) return
        val requested = manualOrientation ?: when (store.state.value.settings.playerOrientation) {
            "portrait" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            "video" -> controller?.videoSize?.let {
                when {
                    it.width <= 0 || it.height <= 0 || it.width == it.height -> null
                    it.width > it.height -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                }
            } ?: ActivityInfo.SCREEN_ORIENTATION_USER
            else -> ActivityInfo.SCREEN_ORIENTATION_USER
        }
        if (requestedOrientation != requested) requestedOrientation = requested
    }

    internal fun showMessage(message: String, persistent: Boolean = false) {
        if (persistentError && !persistent) return
        if (persistent) {
            gestureFeedback.hide()
            persistentError = true
            chrome.forceVisible(true)
        }
        statusView.text = message
        statusView.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        uiHandler.removeCallbacks(clearStatus)
        if (!persistent) uiHandler.postDelayed(clearStatus, 700)
    }

    private fun clearError() {
        if (persistentError) {
            statusView.visibility = View.GONE
            chrome.forceVisible(false)
        }
        persistentError = false
    }

    internal fun setScreenLock(value: Boolean) {
        locked = value
        chrome.setLocked(value)
        if (value) {
            gestures.cancel()
            gestureFeedback.hide()
            immersive()
        }
        refreshAutoPip()
    }

    internal fun setAspect(value: Int) {
        aspect = value.coerceIn(0, ASPECTS.lastIndex)
        resetVideoZoom()
        applyAspect()
        if (::chrome.isInitialized) chrome.refreshFit()
    }

    internal fun cycleScreenFit() = setAspect(if (aspect == 1) 0 else 1)

    internal fun resetVideoZoom() {
        videoZoom = 1f
        panX = 0f
        panY = 0f
        applyVideoZoom()
    }

    internal fun scaleVideoBy(factor: Float) {
        if (locked || isInPictureInPictureMode || !factor.isFinite() || factor <= 0f) return
        val next = (videoZoom * factor).coerceIn(1f, MAX_VIDEO_ZOOM)
        if (next != videoZoom) {
            videoZoom = next
            applyVideoZoom()
        }
        showGestureFeedback(GestureFeedback.Style.Zoom, "${(videoZoom * 100f).roundToInt()}%")
    }

    internal fun showCurrentZoom() = showGestureFeedback(GestureFeedback.Style.Zoom, "${(videoZoom * 100f).roundToInt()}%")

    internal fun togglePlaybackState() = chrome.togglePlayback()

    internal fun panVideoBy(dx: Float, dy: Float) {
        if (locked || isInPictureInPictureMode || videoZoom <= 1f || !dx.isFinite() || !dy.isFinite()) return
        panX += dx
        panY += dy
        applyVideoZoom()
    }

    private fun applyVideoZoom() {
        // Transform only the output surface. Keeping SurfaceView preserves secure/HDR playback;
        // PlayerView still lays out captions, overlays and buffering at their normal scale.
        val scale = if (isInPictureInPictureMode) 1f else videoZoom
        playerView.videoSurfaceView?.apply {
            scaleX = scale
            scaleY = scale
            val maxX = (width * (videoZoom - 1f) * .5f).coerceAtLeast(0f)
            val maxY = (height * (videoZoom - 1f) * .5f).coerceAtLeast(0f)
            if (width > 0) panX = panX.coerceIn(-maxX, maxX)
            if (height > 0) panY = panY.coerceIn(-maxY, maxY)
            translationX = if (isInPictureInPictureMode) 0f else panX
            translationY = if (isInPictureInPictureMode) 0f else panY
        }
    }

    private fun applyAspect() {
        val activeAspect = if (isInPictureInPictureMode) 0 else aspect
        playerView.resizeMode = when (activeAspect) {
            1 -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            2, 3, 4 -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        val params = playerView.layoutParams as FrameLayout.LayoutParams
        val ratio = when (activeAspect) {
            3 -> 16f / 9f
            4 -> 4f / 3f
            else -> null
        }
        val size = if (ratio != null && root.width > 0 && root.height > 0) {
            val w = minOf(root.width, (root.height * ratio).toInt())
            w to (w / ratio).toInt()
        } else FrameLayout.LayoutParams.MATCH_PARENT to FrameLayout.LayoutParams.MATCH_PARENT
        if (params.width != size.first || params.height != size.second) {
            params.width = size.first
            params.height = size.second
            params.gravity = Gravity.CENTER
            playerView.layoutParams = params
        }
    }

    internal fun setStats(value: Boolean) {
        showStats = value
        updateStatsTicker()
    }

    private fun updateStatsTicker() {
        uiHandler.removeCallbacks(statsTicker)
        statsView.visibility = if (showStats && !isInPictureInPictureMode) View.VISIBLE else View.GONE
        if (showStats && !stopped) uiHandler.post(statsTicker)
    }

    private fun drawStats(c: Player) {
        val size = c.videoSize
        val buffer = (c.bufferedPosition - c.currentPosition).coerceAtLeast(0) / 1000
        val dimensions = if (size.width > 0 && size.height > 0) "${size.width}×${size.height}" else "—"
        val rate = if (bitrate > 0) "${bitrate / 1000} kbps" else "—"
        val dropped = if (droppedFrames >= 0) droppedFrames.toString() else "—"
        statsView.text = "$dimensions  ·  $rate\nDropped $dropped  ·  Buffer ${buffer}s"
    }

    internal fun translateSubtitles() = translation.show()

    internal fun browseSubtitles() {
        if (!isPrivatePlayback) chooseSubtitles.launch(arrayOf("*/*"))
    }

    internal fun searchOnlineSubtitles() {
        if (isPrivatePlayback) return
        val expectedId = controller?.currentMediaItem?.mediaId ?: return
        fun active() = !isPrivatePlayback && !isFinishing && !isDestroyed &&
            controller?.currentMediaItem?.mediaId == expectedId
        OnlineSubtitleDialog(this, ::active) { uri ->
            if (active()) subtitles.pick(uri)
        }.show()
    }

    internal fun hasPip(): Boolean =
        !isPrivatePlayback && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun shouldAutoPip(): Boolean {
        if (!hasPip() || locked || isInPictureInPictureMode || !isActive() ||
            !store.state.value.settings.autoPip
        ) return false
        val p = controller ?: return false
        return p.playWhenReady && p.playbackState != Player.STATE_IDLE &&
            p.playbackState != Player.STATE_ENDED && p.videoSize.width > 0 && p.videoSize.height > 0
    }

    private fun refreshAutoPip() {
        if (Build.VERSION.SDK_INT < 31 || !hasPip() || isFinishing) return
        val size = controller?.videoSize ?: VideoSize.UNKNOWN
        runCatching {
            setPictureInPictureParams(PictureInPictureParams.Builder()
                .setAspectRatio(pipRatio(size))
                .setAutoEnterEnabled(shouldAutoPip())
                .build())
        }
    }

    internal fun startPip() {
        val c = controller ?: return
        if (!hasPip() || locked || isInPictureInPictureMode) return
        val params = PictureInPictureParams.Builder().setAspectRatio(pipRatio(c.videoSize)).build()
        val entered = runCatching { enterPictureInPictureMode(params) }.getOrDefault(false)
        if (!entered) showMessage("Picture-in-picture unavailable")
    }

    private fun pipRatio(size: VideoSize): Rational {
        val w = size.width.takeIf { it > 0 } ?: return Rational(16, 9)
        val h = size.height.takeIf { it > 0 } ?: return Rational(16, 9)
        val ratio = w.toFloat() / h
        return if (ratio in .43f..2.32f) Rational(w, h) else Rational(16, 9)
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, config: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(inPip, config)
        gestures.cancel()
        gestureFeedback.hide()
        chrome.suppress(inPip)
        applyAspect()
        applyVideoZoom()
        subtitles.setInPip(inPip)
        if (inPip) translation.deactivate()
        else syncTranslationVisibility()
        if (inPip) statusView.visibility = View.GONE
        if (!inPip) {
            updateOrientation()
            immersive()
        }
        refreshAutoPip()
        updateStatsTicker()
    }

    internal fun dialog(title: String, labels: Array<String>, checked: Int = -1, choose: (Int) -> Unit) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setSingleChoiceItems(labels, checked) { d, which ->
                d.dismiss()
                choose(which)
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    companion object {
        internal val ASPECTS = arrayOf("Fit", "Fill", "Stretch", "16:9", "4:3")
        private const val EXTRA_LAUNCH = "streamLaunch"
        private const val EXTRA_PRIVATE_LAUNCH = "privateStreamLaunch"
        private const val EXTRA_INDEX = "streamIndex"
        private const val EXTRA_POSITION = "streamPosition"
        private const val EXTRA_SHUFFLE = "streamShuffle"
        private const val EXTRA_REPEAT = "streamRepeat"
        // Vault playback never reads or writes ordinary player brightness preferences.
        private const val BRIGHTNESS_PREFS = "player_brightness"
        private const val BRIGHTNESS_VALUE = "level"
        private var regularSessionBrightness: Float? = null
        private const val STATE_INDEX = "savedIndex"
        private const val STATE_POSITION = "savedPosition"
        private const val STATE_PLAYING = "savedPlaying"
        private const val STATE_SHUFFLE = "savedShuffle"
        private const val STATE_REPEAT = "savedRepeat"
        private const val STATE_SPEED = "savedSpeed"
        private const val STATE_ASPECT = "savedAspect"
        private const val STATE_ZOOM = "savedVideoZoom"
        private const val STATE_PAN_X = "savedVideoPanX"
        private const val STATE_PAN_Y = "savedVideoPanY"
        private const val MAX_VIDEO_ZOOM = 4f
        private const val STATE_LOCK = "savedLock"
        private const val STATE_STATS = "savedStats"

        internal fun privateIntent(context: Context, entry: StreamEntry): Intent =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_PRIVATE_LAUNCH, PrivatePlayback.issue(context, entry))

        fun intent(
            context: Context,
            entries: List<StreamEntry>,
            startIndex: Int,
            positionMs: Long,
            shuffle: Boolean,
            repeatMode: Int,
        ) = Intent(context, PlayerActivity::class.java)
            .putExtra(EXTRA_LAUNCH, PlaybackLaunches.save(context, entries.filterNot { it.referencesVault(context) }))
            .putExtra(EXTRA_INDEX, startIndex)
            .putExtra(EXTRA_POSITION, positionMs)
            .putExtra(EXTRA_SHUFFLE, shuffle)
            .putExtra(EXTRA_REPEAT, repeatMode)
    }
}
