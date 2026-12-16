package com.example.streamplayer

import android.net.Uri
import android.content.ContentValues
import android.provider.MediaStore
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class SeekBarPreviewTest {
    @Test fun draggingShowsLocalFrameAndTimeWithoutSeekingUntilRelease() {
        assumeTrue(Build.VERSION.SDK_INT >= 27)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val clip = File(context.cacheDir, "scrub-preview-smoke.mp4")
        clip.writeBytes(Base64.decode(GestureFeedbackTest.VIDEO, Base64.DEFAULT))
        val entry = StreamEntry(url = Uri.fromFile(clip).toString(), title = "Seek preview test")
        try {
            ActivityScenario.launch<PlayerActivity>(PlayerActivity.intent(context, listOf(entry), 0, 0L, false, 0)).use { scenario ->
                waitFor(scenario, "Video ready") { it.controller?.playbackState == Player.STATE_READY }
                var start = 0L
                var x = 0f
                var y = 0f
                var down = 0L
                scenario.onActivity { host ->
                    val p = requireNotNull(host.controller)
                    p.pause()
                    start = p.currentPosition
                    val seek = seekBar(host)
                    if (!seek.isShown) host.toggleController()
                }
                waitFor(scenario, "Timeline visible") { seekBar(it).isShown && seekBar(it).width > 0 }
                scenario.onActivity { host ->
                    val seek = seekBar(host)
                    val loc = IntArray(2).also(seek::getLocationOnScreen)
                    x = loc[0] + seek.width * .52f
                    y = loc[1] + seek.height * .5f
                    down = SystemClock.uptimeMillis()
                    event(host, down, MotionEvent.ACTION_DOWN, x - 8f, y)
                    event(host, down, MotionEvent.ACTION_MOVE, x, y)
                }
                waitFor(scenario, "Seek preview renders a decoded frame") { host ->
                    val frame = host.findViewById<ImageView>(R.id.seek_frame_thumbnail)
                    frame != null && frame.isShown && frame.drawable != null
                }
                scenario.onActivity { host ->
                    val label = host.findViewById<TextView>(R.id.seek_frame_time)
                    assertTrue("Timestamp should show the selected position", label.text.toString().startsWith("00:1"))
                    assertTrue("Preview must not seek live playback", kotlin.math.abs(host.controller!!.currentPosition - start) < 1_500)
                    event(host, down, MotionEvent.ACTION_UP, x, y)
                    assertFalse(host.findViewById<View>(R.id.seek_frame_preview).isShown)
                }
                waitFor(scenario, "Seek committed") { it.controller!!.currentPosition >= 12_000L }
            }
        } finally {
            clip.delete()
        }
    }

    @Test fun localMatroskaShowsTheFrameAboveTheTimestamp() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val resolver = context.contentResolver
        val uri = checkNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "filorax-mkv-preview.mkv")
            put(MediaStore.Video.Media.MIME_TYPE, "video/x-matroska")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FiloraX Preview Tests")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }))
        try {
            checkNotNull(resolver.openOutputStream(uri)).use { target ->
                runner.context.assets.open("track-timing-fixture.mkv").use { it.copyTo(target) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            val entry = StreamEntry(url = uri.toString(), title = "Local Matroska preview")
            ActivityScenario.launch<PlayerActivity>(PlayerActivity.intent(context, listOf(entry), 0, 0L, false, 0)).use { scenario ->
                waitFor(scenario, "MKV ready") { it.controller?.playbackState == Player.STATE_READY }
                scenario.onActivity { host ->
                    requireNotNull(host.controller).pause()
                    if (!seekBar(host).isShown) host.toggleController()
                }
                waitFor(scenario, "Timeline visible") { seekBar(it).isShown && seekBar(it).width > 0 }
                var x = 0f
                var y = 0f
                var down = 0L
                scenario.onActivity { host ->
                    val seek = seekBar(host)
                    val loc = IntArray(2).also(seek::getLocationOnScreen)
                    x = loc[0] + seek.width * .63f
                    y = loc[1] + seek.height * .5f
                    down = SystemClock.uptimeMillis()
                    event(host, down, MotionEvent.ACTION_DOWN, x - 8f, y)
                    event(host, down, MotionEvent.ACTION_MOVE, x, y)
                }
                waitFor(scenario, "Local MKV must show an actual image with its timestamp") { host ->
                    val frame = host.findViewById<ImageView>(R.id.seek_frame_thumbnail)
                    val label = host.findViewById<TextView>(R.id.seek_frame_time)
                    frame?.isShown == true && frame.drawable != null && label?.isShown == true &&
                        label.text.toString().startsWith("00:02")
                }
                scenario.onActivity { host -> event(host, down, MotionEvent.ACTION_UP, x, y) }
            }
        } finally {
            resolver.delete(uri, null, null)
        }
    }

    private fun seekBar(host: PlayerActivity): SeekBar =
        descendants(host.findViewById(R.id.player_chrome)).filterIsInstance<SeekBar>().first()

    private fun descendants(root: View): Sequence<View> = sequence {
        yield(root)
        if (root is ViewGroup) for (i in 0 until root.childCount) yieldAll(descendants(root.getChildAt(i)))
    }

    private fun waitFor(scenario: ActivityScenario<PlayerActivity>, name: String, check: (PlayerActivity) -> Boolean) {
        val until = SystemClock.uptimeMillis() + 8_000L
        do {
            var met = false
            scenario.onActivity { met = check(it) }
            if (met) return
            SystemClock.sleep(45)
        } while (SystemClock.uptimeMillis() < until)
        assertTrue(name, false)
    }

    private fun event(host: PlayerActivity, down: Long, action: Int, x: Float, y: Float) {
        val motion = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        try { host.dispatchTouchEvent(motion) } finally { motion.recycle() }
    }
}
