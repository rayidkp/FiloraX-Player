package com.example.streamplayer

import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executor

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {
    private lateinit var root: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var optionButton: View
    private lateinit var statusView: TextView
    private lateinit var statsView: TextView
    private lateinit var controls: PlayerOptions
    private lateinit var gestures: PlaybackGestures
    private lateinit var subtitles: ExternalSubtitles
    private val uiHandler = Handler(Looper.getMainLooper())
    private val uiExecutor = Executor { command -> uiHandler.post(command) }
    private val store by lazy { StreamStore.get(applicationContext) }
    private var connection: ListenableFuture<MediaController>? = null
    internal var controller: MediaController? = null
        private set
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
    internal var aspect = 0
        private set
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
            drawStats(c)
            val command = SessionCommand(PlaybackService.COMMAND_STATS, Bundle.EMPTY)
            if (c.isSessionCommandAvailable(command)) {
                val result = c.sendCustomCommand(command, Bundle.EMPTY)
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
            persistentError = true
            showMessage(error.errorCodeName, persistent = true)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            clearError()
            droppedFrames = -1
            bitrate = -1
            subtitles.refreshForItem(mediaItem?.mediaId)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) clearError()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        root = findViewById(R.id.player_root)
        playerView = findViewById(R.id.player)
        optionButton = findViewById(R.id.player_options)
        statusView = findViewById(R.id.player_status)
        statsView = findViewById(R.id.player_stats)
        subtitles = ExternalSubtitles(this, playerView)
        controls = PlayerOptions(this, optionButton, subtitles)
        gestures = PlaybackGestures(this)
        optionButton.setOnClickListener {
            if (locked) setScreenLock(false) else controls.show()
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
        setScreenLock(savedInstanceState?.getBoolean(STATE_LOCK, false) ?: false)
        showStats = savedInstanceState?.getBoolean(STATE_STATS, false) ?: false
        subtitles.restore(savedInstanceState)
        controls.restore(savedInstanceState)
        queuedIntent = intent
    }

    override fun onStart() {
        super.onStart()
        stopped = false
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
            c.addListener(playerListener)
            val request = queuedIntent ?: intent.takeIf { c.mediaItemCount == 0 }
            queuedIntent = null
            if (request != null) {
                val requestId = request.getStringExtra(EXTRA_LAUNCH)
                val alreadyPlaying = c.mediaItemCount > 0 && recreated && PlaybackLaunches.activeId == requestId
                if (!alreadyPlaying) startRequest(c, request, restored = recreated)
            }
            recreated = false
            c.playerError?.let { playerListener.onPlayerError(it) }
            subtitles.refreshForItem(c.currentMediaItem?.mediaId)
            updateStatsTicker()
        }, uiExecutor)
    }

    override fun onStop() {
        stopped = true
        uiHandler.removeCallbacks(statsTicker)
        val c = controller
        if (c != null) {
            captureState(c)
            val allowBackground = store.state.value.settings.backgroundPlay
            if (!allowBackground && !isInPictureInPictureMode && !isChangingConfigurations) c.pause()
            c.removeListener(playerListener)
        }
        playerView.player = null
        controller = null
        connection?.let { MediaController.releaseFuture(it) }
        connection = null
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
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
        outState.putBoolean(STATE_LOCK, locked)
        outState.putBoolean(STATE_STATS, showStats)
        controls.save(outState)
        subtitles.save(outState)
    }

    private fun captureState(c: MediaController) {
        if (c.mediaItemCount == 0) return
        restoreIndex = c.currentMediaItemIndex
        restorePosition = c.currentPosition
        restorePlaying = c.playWhenReady
        restoreShuffle = c.shuffleModeEnabled
        restoreRepeat = c.repeatMode
        restoreSpeed = c.playbackParameters.speed
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val c = controller
        if (intent.hasExtra(EXTRA_LAUNCH)) {
            recreated = false
            setIntent(intent)
            if (c != null) startRequest(c, intent, restored = false) else queuedIntent = intent
        }
    }

    private fun startRequest(c: MediaController, intent: Intent, restored: Boolean) {
        if (!intent.hasExtra(EXTRA_LAUNCH)) return // Notification opens the existing session.
        val id = intent.getStringExtra(EXTRA_LAUNCH)
        val entries = PlaybackLaunches.load(this, id)
        if (entries.isNullOrEmpty()) {
            showMessage("PLAYBACK_QUEUE_UNAVAILABLE", persistent = true)
            return
        }
        val reuse = restored || (PlaybackLaunches.activeId == id && restorePosition != null)
        val index = (if (reuse) restoreIndex else intent.getIntExtra(EXTRA_INDEX, 0)).coerceIn(entries.indices)
        val time = (if (reuse) restorePosition else null) ?: intent.getLongExtra(EXTRA_POSITION, 0)
        persistentError = false
        statusView.visibility = View.GONE
        c.setMediaItems(entries.map { subtitles.restoreEntry(it).toMediaItem() }, index, time.coerceAtLeast(0))
        PlaybackLaunches.activeId = id
        c.shuffleModeEnabled = (if (reuse) restoreShuffle else null) ?: intent.getBooleanExtra(EXTRA_SHUFFLE, false)
        c.repeatMode = ((if (reuse) restoreRepeat else null)
            ?: intent.getIntExtra(EXTRA_REPEAT, Player.REPEAT_MODE_OFF)).coerceIn(0, 2)
        if (reuse) restoreSpeed?.let(c::setPlaybackSpeed)
        c.prepare()
        if (!reuse || restorePlaying) c.play() else c.pause()
    }

    private fun isActive(): Boolean = !stopped && !isDestroyed && !isFinishing

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    private fun immersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val y = event.y
            val x = event.x
            val density = resources.displayMetrics.density
            val onMenu = x > root.width - 70 * density && y < 64 * density
            val onControls = playerView.isControllerFullyVisible && (
                y > root.height * .70f || y < root.height * .14f ||
                    isOnVisibleControl(event, androidx.media3.ui.R.id.exo_center_controls)
                )
            gestureTarget = !isInPictureInPictureMode && !onMenu && (locked || !onControls)
        }
        if (!gestureTarget) return super.dispatchTouchEvent(event)
        if (!locked) gestures.onTouch(event)
        return true
    }

    private fun isOnVisibleControl(event: MotionEvent, id: Int): Boolean {
        val child = playerView.findViewById<View>(id) ?: return false
        if (!child.isShown || child.width == 0 || child.height == 0) return false
        val pos = IntArray(2)
        child.getLocationOnScreen(pos)
        return event.rawX >= pos[0] && event.rawX < pos[0] + child.width &&
            event.rawY >= pos[1] && event.rawY < pos[1] + child.height
    }

    internal fun toggleController() {
        if (playerView.isControllerFullyVisible) playerView.hideController() else playerView.showController()
    }

    internal fun showMessage(message: String, persistent: Boolean = false) {
        if (persistentError && !persistent) return
        statusView.text = message
        statusView.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        uiHandler.removeCallbacks(clearStatus)
        if (!persistent) uiHandler.postDelayed(clearStatus, 700)
    }

    private fun clearError() {
        if (persistentError) statusView.visibility = View.GONE
        persistentError = false
    }

    internal fun setScreenLock(value: Boolean) {
        locked = value
        playerView.useController = !value && !isInPictureInPictureMode
        if (value) playerView.hideController()
        (optionButton as? TextView)?.text = if (value) "🔒" else "⋮"
        optionButton.contentDescription = if (value) "Unlock controls" else "Player controls"
        if (value) immersive()
    }

    internal fun setAspect(value: Int) {
        aspect = value.coerceIn(0, ASPECTS.lastIndex)
        applyAspect()
    }

    private fun applyAspect() {
        playerView.resizeMode = when (aspect) {
            1 -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            2, 3, 4 -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        val params = playerView.layoutParams as FrameLayout.LayoutParams
        val ratio = if (aspect == 3) (16f / 9f) else if (aspect == 4) (4f / 3f) else null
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

    private fun drawStats(c: MediaController) {
        val size = c.videoSize
        val buffer = (c.bufferedPosition - c.currentPosition).coerceAtLeast(0) / 1000
        val dimensions = if (size.width > 0 && size.height > 0) "${size.width}×${size.height}" else "—"
        val rate = if (bitrate > 0) "${bitrate / 1000} kbps" else "—"
        val dropped = if (droppedFrames >= 0) droppedFrames.toString() else "—"
        statsView.text = "$dimensions  ·  $rate\nDropped $dropped  ·  Buffer ${buffer}s"
    }

    internal fun browseSubtitles() {
        chooseSubtitles.launch(arrayOf("*/*"))
    }

    internal fun hasPip(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    internal fun startPip() {
        val c = controller ?: return
        if (!hasPip()) return
        val size = c.videoSize
        val ratio = pipRatio(size)
        val params = PictureInPictureParams.Builder().setAspectRatio(ratio).build()
        playerView.hideController()
        runCatching { enterPictureInPictureMode(params) }
            .onFailure { showMessage("Picture-in-picture unavailable") }
    }

    private fun pipRatio(size: VideoSize): Rational {
        val w = size.width.takeIf { it > 0 } ?: return Rational(16, 9)
        val h = size.height.takeIf { it > 0 } ?: return Rational(16, 9)
        val ratio = w.toFloat() / h
        return if (ratio in .43f..2.32f) Rational(w, h) else Rational(16, 9)
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, config: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(inPip, config)
        optionButton.visibility = if (inPip) View.GONE else View.VISIBLE
        if (inPip) statusView.visibility = View.GONE
        playerView.useController = !inPip && !locked
        if (!inPip) immersive()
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
        private const val EXTRA_INDEX = "streamIndex"
        private const val EXTRA_POSITION = "streamPosition"
        private const val EXTRA_SHUFFLE = "streamShuffle"
        private const val EXTRA_REPEAT = "streamRepeat"
        private const val STATE_INDEX = "savedIndex"
        private const val STATE_POSITION = "savedPosition"
        private const val STATE_PLAYING = "savedPlaying"
        private const val STATE_SHUFFLE = "savedShuffle"
        private const val STATE_REPEAT = "savedRepeat"
        private const val STATE_SPEED = "savedSpeed"
        private const val STATE_ASPECT = "savedAspect"
        private const val STATE_LOCK = "savedLock"
        private const val STATE_STATS = "savedStats"

        fun intent(
            context: Context,
            entries: List<StreamEntry>,
            startIndex: Int,
            positionMs: Long,
            shuffle: Boolean,
            repeatMode: Int,
        ) = Intent(context, PlayerActivity::class.java)
            .putExtra(EXTRA_LAUNCH, PlaybackLaunches.save(context, entries))
            .putExtra(EXTRA_INDEX, startIndex)
            .putExtra(EXTRA_POSITION, positionMs)
            .putExtra(EXTRA_SHUFFLE, shuffle)
            .putExtra(EXTRA_REPEAT, repeatMode)
    }
}
