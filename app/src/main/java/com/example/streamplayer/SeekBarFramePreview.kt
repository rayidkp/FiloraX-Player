package com.example.streamplayer

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.util.LruCache
import androidx.lifecycle.lifecycleScope
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.inspector.frame.FrameExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Local frames or explicitly advertised public HLS images, never persisted to disk. */
@OptIn(UnstableApi::class)
internal class SeekBarFramePreview(private val host: PlayerActivity, private val controls: FrameLayout) {
    private data class FrameKey(val uri: Uri, val positionMs: Long)
    private data class Request(val epoch: Int, val key: FrameKey)
    private val images = LruCache<FrameKey, Bitmap>(8)
    private val requests = Channel<Request>(Channel.CONFLATED)
    private var current: FrameKey? = null
    private var visibleSession = 0
    private var active = false
    private var backendUri: Uri? = null
    private var preferMedia3 = false
    private var extractionSource: Uri? = null
    private var extraction: FrameExtractor? = null
    private val hls by lazy { HlsPreviewReader() }
    private var hlsRequest: Job? = null
    private var hlsKey: Pair<HlsPreviewTarget, Long>? = null
    private val relative = IntArray(2)
    private val origin = IntArray(2)
    private val caption = TextView(host).apply {
        gravity = Gravity.CENTER
        textSize = 13f
        setTextColor(Color.WHITE)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minHeight = dp(26)
        id = R.id.seek_frame_time
    }
    private val thumbnail = ImageView(host).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        visibility = View.GONE
        id = R.id.seek_frame_thumbnail
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val bubble = LinearLayout(host).apply {
        id = R.id.seek_frame_preview
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(0xEA101012.toInt())
        }
        clipToOutline = true
        gravity = Gravity.CENTER
        isFocusable = false
        isClickable = false
        elevation = dp(3).toFloat()
        addView(thumbnail, LinearLayout.LayoutParams(-1, dp(83)))
        addView(caption, LinearLayout.LayoutParams(-1, dp(27)))
        visibility = View.GONE
    }

    init {
        controls.addView(bubble, FrameLayout.LayoutParams(dp(146), -2, Gravity.TOP or Gravity.LEFT))
        host.lifecycleScope.launch {
            try {
                for (request in requests) {
                    if (!active || request.epoch != visibleSession || request.key != current) continue
                    val frame = read(request)
                    if (active && request.epoch == visibleSession && frame != null) {
                        images.put(request.key, frame)
                        val next = current
                        if (next != null && next.uri == request.key.uri &&
                            abs(next.positionMs - request.key.positionMs) <= 2250L) display(frame)
                    }
                    delay(80)
                }
            } finally {
                closeExtractor()
            }
        }
    }

    fun show(
        anchor: SeekBar, seekFraction: Float, timeMs: Long, playbackUri: Uri?, network: HlsPreviewTarget? = null,
    ) {
        if (!active) { active = true; visibleSession++ }
        bubble.visibility = View.VISIBLE
        caption.text = formatPlayerTime(timeMs)
        val key = playbackUri?.takeIf {
            Build.VERSION.SDK_INT >= 27 && it.scheme in setOf("content", "file") &&
                !PrivateVault.isVaultUri(host, it)
        }?.let { FrameKey(it, timeMs.coerceAtLeast(0) / 750 * 750) }
        if (key != current) {
            val last = current
            current = key
            if (key == null) display(null)
            else images.get(key)?.let(::display) ?: run {
                // Keep a recent frame during continuous dragging, but not across large jumps or items.
                if (last == null || last.uri != key.uri || abs(last.positionMs - key.positionMs) > 2250L) display(null)
                requests.trySend(Request(visibleSession, key))
            }
        }
        showNetwork(network.takeIf { key == null }, timeMs)
        anchor.getLocationOnScreen(relative)
        controls.getLocationOnScreen(origin)
        val thumbCenter = if (anchor.layoutDirection == View.LAYOUT_DIRECTION_RTL) 1f - seekFraction else seekFraction
        val x = relative[0] - origin[0] + anchor.paddingLeft +
            (anchor.width - anchor.paddingLeft - anchor.paddingRight) * thumbCenter
        bubble.translationX = (x - dp(73)).coerceIn(dp(8).toFloat(), (controls.width - dp(154)).coerceAtLeast(dp(8)).toFloat())
        updateY(anchor)
    }

    private fun showNetwork(target: HlsPreviewTarget?, time: Long) {
        val next = target?.let { it to time.coerceAtLeast(0) / 400L }
        if (next == hlsKey) return
        val previous = hlsKey
        hlsKey = next
        hlsRequest?.cancel()
        hlsRequest = null
        if (next == null) {
            if (current == null && previous != null) display(null)
            return
        }
        if (previous == null || abs(previous.second - next.second) > 4 || previous.first.playlist != next.first.playlist) {
            display(null)
        }
        hlsRequest = host.lifecycleScope.launch {
            delay(120)
            val ready = hls.image(next.first, time)
            if (active && hlsKey == next) display(ready)
        }
    }

    private var anchored: SeekBar? = null
    private fun updateY(anchor: SeekBar) {
        anchored = anchor
        anchor.getLocationOnScreen(relative)
        controls.getLocationOnScreen(origin)
        bubble.translationY = (relative[1] - origin[1] -
            dp(if (thumbnail.visibility == View.VISIBLE) 115 else 32)).coerceAtLeast(dp(12)).toFloat()
    }

    private fun display(frame: Bitmap?) {
        thumbnail.setImageBitmap(frame)
        thumbnail.visibility = if (frame == null) View.GONE else View.VISIBLE
        anchored?.let(::updateY)
    }

    fun hide() {
        active = false
        visibleSession++
        current = null
        hlsRequest?.cancel()
        hlsRequest = null
        if (hlsKey != null) hls.clear()
        hlsKey = null
        anchored = null
        closeExtractor()
        bubble.visibility = View.GONE
        thumbnail.visibility = View.GONE
        thumbnail.setImageDrawable(null)
    }

    private suspend fun read(request: Request): Bitmap? {
        val key = request.key
        if (backendUri != key.uri) {
            preferMedia3 = withContext(Dispatchers.IO) {
                val mime = runCatching { host.contentResolver.getType(key.uri) }.getOrNull()
                mime?.contains("matroska", ignoreCase = true) == true ||
                    mime?.contains("webm", ignoreCase = true) == true ||
                    key.uri.lastPathSegment.orEmpty().let {
                        it.endsWith(".mkv", ignoreCase = true) || it.endsWith(".webm", ignoreCase = true)
                    }
            }
            backendUri = key.uri
        }
        if (!active || request.epoch != visibleSession) return null
        if (preferMedia3) {
            readWithMedia3(key)?.let { return it }
            if (!active || request.epoch != visibleSession) return null
        }
        val native = withContext(Dispatchers.IO) { readNative(key) }
        if (native != null || preferMedia3 || !active || request.epoch != visibleSession) return native
        // Content URIs can hide both the container name and its MIME type.
        preferMedia3 = true
        return readWithMedia3(key)
    }

    private suspend fun readWithMedia3(key: FrameKey): Bitmap? {
        try {
            if (extractionSource != key.uri) {
                closeExtractor()
                extraction = FrameExtractor.Builder(host.applicationContext, MediaItem.fromUri(key.uri))
                    .setSeekParameters(SeekParameters.CLOSEST_SYNC)
                    .setEffects(listOf(Presentation.createForHeight(170)))
                    .build()
                extractionSource = key.uri
            }
            return withTimeoutOrNull(1_800L) {
                suspendCancellableCoroutine<Bitmap?> { continuation ->
                    val future = requireNotNull(extraction).getFrame(key.positionMs)
                    continuation.invokeOnCancellation { future.cancel(false) }
                    future.addListener({
                        if (!continuation.isActive) return@addListener
                        if (future.isCancelled) continuation.resumeWith(Result.success(null))
                        else continuation.resumeWith(runCatching { future.get().bitmap })
                    }, java.util.concurrent.Executor { it.run() })
                }
            }.also { if (it == null) closeExtractor() }
        } catch (e: CancellationException) {
            closeExtractor()
            throw e
        } catch (_: Exception) {
            closeExtractor()
            return null
        }
    }

    private fun closeExtractor() {
        extraction?.let { runCatching { it.close() } }
        extraction = null
        extractionSource = null
    }

    private fun readNative(key: FrameKey): Bitmap? {
        if (Build.VERSION.SDK_INT < 27) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(host.applicationContext, key.uri)
            retriever.getScaledFrameAtTime(key.positionMs.coerceAtMost(Long.MAX_VALUE / 1000) * 1000,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 300, 170)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun dp(value: Int): Int = (value * host.resources.displayMetrics.density).toInt()
}
