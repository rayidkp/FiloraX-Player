package com.example.streamplayer

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class GestureFeedbackTest {
    @Test fun realGesturesUpdateMediaAndAnimateInBothOrientations() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val store = StreamStore.get(context)
        waitUntil("settings loaded") { store.ready.value }
        val before = store.state.value.settings
        val tested = PlayerInteractionSettings(seekSeconds = 3)
        store.mutate { it.copy(settings = it.settings.copy(playerInteraction = tested)) }
        waitUntil("gesture interval set") { store.state.value.settings.playerInteraction == tested }
        val deviceAudio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val previousVolume = deviceAudio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val clip = File(context.cacheDir, "gesture-smoke.mp4")
        clip.writeBytes(Base64.decode(VIDEO, Base64.DEFAULT))
        val entry = StreamEntry(url = Uri.fromFile(clip).toString(), title = "Gesture sample")
        val automation = runner.uiAutomation
        fun shell(command: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand(command),
        ).use { it.bufferedReader().readText().trim() }
        val previousAnimations = shell("settings get global animator_duration_scale")
        shell("settings put global animator_duration_scale 1")
        try {
            ActivityScenario.launch<PlayerActivity>(PlayerActivity.intent(context, listOf(entry), 0, 0L, false, 0)).use { scenario ->
                await(scenario, "video ready") { it.controller?.playbackState == Player.STATE_READY }
                scenario.onActivity { it.controller?.pause() }
                listOf(
                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT to Configuration.ORIENTATION_PORTRAIT,
                    ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE to Configuration.ORIENTATION_LANDSCAPE,
                ).forEach { (request, orientation) ->
                    scenario.onActivity { host -> host.requestedOrientation = request }
                    await(scenario, "requested video orientation") { host ->
                        val root = host.findViewById<View>(R.id.player_root)
                        host.resources.configuration.orientation == orientation && root.width > 0 && root.height > 0 &&
                            (if (orientation == Configuration.ORIENTATION_LANDSCAPE) root.width > root.height else root.height > root.width)
                    }
                    var held: HeldTouch? = null
                    scenario.onActivity { host ->
                        host.applyGestureBrightness(.36f)
                        drag(host, .15f, .54f, .154f, .542f)
                        assertTrue("Tiny movement must not change brightness",
                            abs(host.window.attributes.screenBrightness - .36f) < .01f)
                        held = drag(host, .15f, .55f, .15f, .31f, hold = true)
                        assertTrue("Brightness drag changes real window brightness", host.window.attributes.screenBrightness > .60f)
                        assertTrue(hud(host).contentDescription?.toString().orEmpty().startsWith("Brightness"))
                        assertFalse("Controller must hide during a gesture", timelineVisible(host))
                    }
                    await(scenario, "brightness fade in") { hud(it).isShown && hud(it).alpha >= .95f }
                    capture(if (orientation == Configuration.ORIENTATION_PORTRAIT) "gesture-brightness" else "gesture-landscape")
                    scenario.onActivity { finish(it, checkNotNull(held)) }
                    await(scenario, "brightness fades out after release") { !hud(it).isShown }
                    scenario.onActivity { host ->
                        deviceAudio.setStreamVolume(AudioManager.STREAM_MUSIC, (deviceAudio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 3).coerceAtLeast(1), 0)
                        val startVolume = deviceAudio.getStreamVolume(AudioManager.STREAM_MUSIC)
                        held = drag(host, .84f, .55f, .84f, .32f, hold = true)
                        assertTrue(hud(host).contentDescription?.toString().orEmpty().startsWith("Volume"))
                        assertTrue("Volume changes the Android media stream", deviceAudio.getStreamVolume(AudioManager.STREAM_MUSIC) > startVolume)
                        assertFalse(timelineVisible(host))
                    }
                    await(scenario, "volume fade in") { hud(it).isShown && hud(it).alpha >= .95f }
                    if (orientation == Configuration.ORIENTATION_PORTRAIT) capture("gesture-volume")
                    scenario.onActivity { finish(it, checkNotNull(held)) }
                    await(scenario, "volume fades out") { !hud(it).isShown }
                    scenario.onActivity { it.controller?.seekTo(8_000L) }
                    await(scenario, "known starting position") { abs((it.controller?.currentPosition ?: 0L) - 8_000L) < 800L }
                    scenario.onActivity { host ->
                        held = drag(host, .21f, .41f, .53f, .414f, hold = true)
                        assertTrue("Scrub shows signed difference and total", hud(host).contentDescription?.toString().orEmpty().contains("Seek +") &&
                            hud(host).contentDescription?.toString().orEmpty().contains(" / 00:32"))
                    }
                    await(scenario, "scrub fade in") { hud(it).isShown && hud(it).alpha >= .95f }
                    if (orientation == Configuration.ORIENTATION_PORTRAIT) capture("gesture-seek")
                    scenario.onActivity { finish(it, checkNotNull(held)) }
                    await(scenario, "scrub committed to Media3") { (it.controller?.currentPosition ?: 0L) >= 15_000L }
                    await(scenario, "scrub fades out") { !hud(it).isShown }

                    scenario.onActivity { it.controller?.seekTo(8_000L) }
                    await(scenario, "known tap starting position") { abs((it.controller?.currentPosition ?: 0L) - 8_000L) < 800L }
                    scenario.onActivity { host ->
                        val time = SystemClock.uptimeMillis()
                        tap(host, .78f, .42f, time)
                        tap(host, .78f, .42f, time + 80L)
                        assertEquals("Double tap advances configured 3 seconds", "Seek +00:03", hud(host).contentDescription)
                        tap(host, .78f, .42f, time + 170L)
                        assertEquals("Third tap extends cumulative seek", "Seek +00:06", hud(host).contentDescription)
                    }
                    await(scenario, "forward seek advances playback") { abs((it.controller?.currentPosition ?: 0L) - 14_000L) < 800L }
                    await(scenario, "forward ripple clears") { !hud(it).isShown }
                    scenario.onActivity { host ->
                        val time = SystemClock.uptimeMillis()
                        tap(host, .22f, .42f, time)
                        tap(host, .22f, .42f, time + 80L)
                        assertEquals("Double tap shows rewind", "Seek −00:03", hud(host).contentDescription)
                    }
                    await(scenario, "rewind updates playback") { abs((it.controller?.currentPosition ?: 0L) - 11_000L) < 800L }
                    await(scenario, "rewind ripple clears") { !hud(it).isShown }
                    scenario.onActivity { host ->
                        host.resetVideoZoom()
                        pinch(host)
                        val surface = host.findViewById<PlayerView>(R.id.player).videoSurfaceView!!
                        assertTrue("Pinch scales the playback surface", surface.scaleX > 1.15f)
                        assertTrue(hud(host).contentDescription?.toString().orEmpty().startsWith("Zoom"))
                        host.setScreenLock(true)
                        val brightness = host.window.attributes.screenBrightness
                        val scale = surface.scaleX
                        drag(host, .15f, .55f, .15f, .30f)
                        pinch(host)
                        assertEquals("Locked brightness stays unchanged", brightness, host.window.attributes.screenBrightness, .001f)
                        assertEquals("Locked zoom stays unchanged", scale, surface.scaleX, .001f)
                        assertFalse(hud(host).isShown)
                        host.setScreenLock(false)
                    }
                }
                store.mutate { it.copy(settings = it.settings.copy(playerInteraction =
                    tested.copy(brightnessSwipe = false, horizontalSeek = false, pinchZoom = false, doubleTap = "off"))) }
                await(scenario, "disabled gesture preferences") { !it.interactionSettings.brightnessSwipe }
                scenario.onActivity { host ->
                    host.applyGestureBrightness(.42f)
                    host.resetVideoZoom()
                    val position = host.controller!!.currentPosition
                    drag(host, .17f, .53f, .17f, .28f)
                    drag(host, .17f, .42f, .42f, .42f)
                    pinch(host)
                    assertEquals(.42f, host.window.attributes.screenBrightness, .001f)
                    assertEquals(1f, host.findViewById<PlayerView>(R.id.player).videoSurfaceView!!.scaleX, .001f)
                    assertEquals(position, host.controller!!.currentPosition)
                    assertFalse(hud(host).isShown)
                }
            }
        } finally {
            store.mutate { it.copy(settings = it.settings.copy(playerInteraction = before.playerInteraction)) }
            deviceAudio.setStreamVolume(AudioManager.STREAM_MUSIC, previousVolume, 0)
            if (previousAnimations.isBlank() || previousAnimations == "null") shell("settings delete global animator_duration_scale")
            else shell("settings put global animator_duration_scale ${previousAnimations.toFloatOrNull() ?: 0f}")
            clip.delete()
        }
    }

    private fun hud(host: PlayerActivity): View = host.findViewById(R.id.player_gesture_feedback)
    private fun timelineVisible(host: PlayerActivity): Boolean {
        fun visible(view: View): Boolean {
            if (view.contentDescription == "Playback position" && view.isShown) return true
            return view is ViewGroup && (0 until view.childCount).any { visible(view.getChildAt(it)) }
        }
        return visible(host.findViewById(R.id.player_chrome))
    }

    private fun await(scenario: ActivityScenario<PlayerActivity>, label: String, test: (PlayerActivity) -> Boolean) =
        waitUntil(label) { var met = false; scenario.onActivity { met = test(it) }; met }

    private fun waitUntil(label: String, test: () -> Boolean) {
        val timeout = SystemClock.uptimeMillis() + 6_000
        while (SystemClock.uptimeMillis() < timeout) {
            if (test()) return
            SystemClock.sleep(35)
        }
        assertTrue(label, test())
    }

    private data class HeldTouch(val down: Long, val x: Float, val y: Float)

    private fun tap(host: PlayerActivity, x: Float, y: Float, time: Long) =
        drag(host, x, y, x, y, tap = true, now = time)

    private fun drag(
        host: PlayerActivity, x: Float, y: Float, toX: Float, toY: Float, tap: Boolean = false,
        hold: Boolean = false, now: Long = SystemClock.uptimeMillis(),
    ): HeldTouch {
        val root = host.findViewById<View>(R.id.player_root)
        fun point(action: Int, time: Long, fx: Float, fy: Float) =
            send(host, now, now + time, action, root.width * fx, root.height * fy)
        point(MotionEvent.ACTION_DOWN, 0L, x, y)
        if (!tap) {
            point(MotionEvent.ACTION_MOVE, 18L, (x + toX) / 2f, (y + toY) / 2f)
            point(MotionEvent.ACTION_MOVE, 37L, toX, toY)
        }
        if (!hold) point(MotionEvent.ACTION_UP, if (tap) 8L else 53L, toX, toY)
        return HeldTouch(now, root.width * toX, root.height * toY)
    }

    private fun finish(host: PlayerActivity, touch: HeldTouch) =
        send(host, touch.down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, touch.x, touch.y)

    private fun send(host: PlayerActivity, down: Long, time: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, time, action, x, y, 0)
        try { host.dispatchTouchEvent(event) } finally { event.recycle() }
    }

    private fun pinch(host: PlayerActivity) {
        val root = host.findViewById<View>(R.id.player_root)
        val now = SystemClock.uptimeMillis()
        fun event(action: Int, tick: Long, vararg xs: Float) {
            val props = Array(xs.size) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val coords = Array(xs.size) { i -> MotionEvent.PointerCoords().apply {
                x = xs[i] * root.width; y = .43f * root.height; pressure = 1f; size = .1f
            } }
            val m = MotionEvent.obtain(now, now + tick, action, xs.size, props, coords, 0, 0, 1f, 1f,
                0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { host.dispatchTouchEvent(m) } finally { m.recycle() }
        }
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        event(MotionEvent.ACTION_DOWN, 0, .25f)
        event(MotionEvent.ACTION_POINTER_DOWN or second, 10, .25f, .46f)
        event(MotionEvent.ACTION_MOVE, 28, .21f, .53f)
        event(MotionEvent.ACTION_MOVE, 50, .14f, .68f)
        event(MotionEvent.ACTION_MOVE, 67, .08f, .76f)
        event(MotionEvent.ACTION_POINTER_UP or second, 82, .08f, .76f)
        event(MotionEvent.ACTION_UP, 90, .08f)
    }

    private fun capture(name: String) {
        val runner = InstrumentationRegistry.getInstrumentation()
        val image = runner.uiAutomation.takeScreenshot() ?: return
        File(runner.targetContext.getExternalFilesDir(null), "$name.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        image.recycle()
    }

    internal companion object {
        // Small generated test-only clip with keyframes every two seconds.
        const val VIDEO = """
AAAAIGZ0eXBpc29tAAACAGlzb21pc28yYXZjMW1wNDEAAARdbW9vdgAAAGxtdmhkAAAAAAAAAAAAAAAAAAAD6AAAfQAAAQAAAQAA
AAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgAA
A4h0cmFrAAAAXHRraGQAAAADAAAAAAAAAAAAAAABAAAAAAAAfQAAAAAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAA
AAAAAAAAAAAAAABAAAAAAEAAAABAAAAAAAAkZWR0cwAAABxlbHN0AAAAAAAAAAEAAH0AAAAAAAABAAAAAAMAbWRpYQAAACBtZGhk
AAAAAAAAAAAAAAAAAABAAAAIAABVxAAAAAAALWhkbHIAAAAAAAAAAHZpZGUAAAAAAAAAAAAAAABWaWRlb0hhbmRsZXIAAAACq21p
bmYAAAAUdm1oZAAAAAEAAAAAAAAAAAAAACRkaW5mAAAAHGRyZWYAAAAAAAAAAQAAAAx1cmwgAAAAAQAAAmtzdGJsAAAAt3N0c2QA
AAAAAAAAAQAAAKdhdmMxAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAAEAAQABIAAAASAAAAAAAAAABFUxhdmM2MS4xOS4xMDEgbGli
eDI2NAAAAAAAAAAAAAAAGP//AAAALWF2Y0MBQsAK/+EAFmdCwAraEJsBEAAAAwAQAAADAEDxImoBAARozg/IAAAAEHBhc3AAAAAB
AAAAAQAAABRidHJ0AAAAAAAAAZwAAAAAAAAAGHN0dHMAAAAAAAAAAQAAAEAAACAAAAAAUHN0c3MAAAAAAAAAEAAAAAEAAAAFAAAA
CQAAAA0AAAARAAAAFQAAABkAAAAdAAAAIQAAACUAAAApAAAALQAAADEAAAA1AAAAOQAAAD0AAAAcc3RzYwAAAAAAAAABAAAAAQAA
AEAAAAABAAABFHN0c3oAAAAAAAAAAAAAAEAAAAJ0AAAACgAAAAoAAAAKAAAAJAAAAAoAAAAKAAAACgAAACQAAAAKAAAACgAAAAoA
AAAkAAAACgAAAAoAAAAKAAAAJAAAAAoAAAAKAAAACgAAACQAAAAKAAAACgAAAAoAAAAkAAAACgAAAAoAAAAKAAAAJAAAAAoAAAAK
AAAACgAAACQAAAAKAAAACgAAAAoAAAAkAAAACgAAAAoAAAAKAAAAJAAAAAoAAAAKAAAACgAAACQAAAAKAAAACgAAAAoAAAAkAAAA
CgAAAAoAAAAKAAAAJAAAAAoAAAAKAAAACgAAACQAAAAKAAAACgAAAAoAAAAkAAAACgAAAAoAAAAKAAAAFHN0Y28AAAAAAAAAAQAA
BI0AAABhdWR0YQAAAFltZXRhAAAAAAAAACFoZGxyAAAAAAAAAABtZGlyYXBwbAAAAAAAAAAAAAAAACxpbHN0AAAAJKl0b28AAAAc
ZGF0YQAAAAEAAAAATGF2ZjYxLjcuMTAzAAAACGZyZWUAAAZ4bWRhdAAAAlEGBf//TdxF6b3m2Ui3lizYINkj7u94MjY0IC0gY29y
ZSAxNjQgcjMxMDggMzFlMTlmOSAtIEguMjY0L01QRUctNCBBVkMgY29kZWMgLSBDb3B5bGVmdCAyMDAzLTIwMjMgLSBodHRwOi8v
d3d3LnZpZGVvbGFuLm9yZy94MjY0Lmh0bWwgLSBvcHRpb25zOiBjYWJhYz0wIHJlZj0xIGRlYmxvY2s9MDowOjAgYW5hbHlzZT0w
OjAgbWU9ZGlhIHN1Ym1lPTAgcHN5PTEgcHN5X3JkPTEuMDA6MC4wMCBtaXhlZF9yZWY9MCBtZV9yYW5nZT0xNiBjaHJvbWFfbWU9
MSB0cmVsbGlzPTAgOHg4ZGN0PTAgY3FtPTAgZGVhZHpvbmU9MjEsMTEgZmFzdF9wc2tpcD0xIGNocm9tYV9xcF9vZmZzZXQ9MCB0
aHJlYWRzPTIgbG9va2FoZWFkX3RocmVhZHM9MSBzbGljZWRfdGhyZWFkcz0wIG5yPTAgZGVjaW1hdGU9MSBpbnRlcmxhY2VkPTAg
Ymx1cmF5X2NvbXBhdD0wIGNvbnN0cmFpbmVkX2ludHJhPTAgYmZyYW1lcz0wIHdlaWdodHA9MCBrZXlpbnQ9NCBrZXlpbnRfbWlu
PTEgc2NlbmVjdXQ9MCBpbnRyYV9yZWZyZXNoPTAgcmM9Y3JmIG1idHJlZT0wIGNyZj0yMy4wIHFjb21wPTAuNjAgcXBtaW49MCBx
cG1heD02OSBxcHN0ZXA9NCBpcF9yYXRpbz0xLjQwIGFxPTAAgAAAABtliIQ6EYoAAigxwMcAArJycnXXXXXXXXXXXXgAAAAGQZog
F6CMAAAABkGaQBegjAAAAAZBmmAXoIwAAAAgZYiCAUoRigADRPHAAEB6OAAIPcnJyddddddddddddeAAAAAGQZogF6CMAAAABkGa
QBegjAAAAAZBmmAXoIwAAAAgZYiEBehGKAAPIscAAQOI4AAhcycnJ1111111111114AAAAAGQZogF6CMAAAABkGaQBegjAAAAAZB
mmAXoIwAAAAgZYiCAXoRigADyLHAAEDiOAAIXMnJyddddddddddddeAAAAAGQZogF6CMAAAABkGaQBegjAAAAAZBmmAXoIwAAAAg
ZYiEBehGKAAPIscAAQOI4AAhcycnJ1111111111114AAAAAGQZogF6CMAAAABkGaQBegjAAAAAZBmmAXoIwAAAAgZYiCAXoRigAD
yLHAAEDiOAAIXMnJyddddddddddddeAAAAAGQZogF6CMAAAABkGaQBegjAAAAAZBmmAXoIwAAAAgZYiEBehGKAAPIscAAQOI4AAh
cycnJ1111111111114AAAAAGQZogF6CMAAAABkGaQBegjAAAAAZBmmAXoIwAAAAgZYiCAXoRigADyLHAAEDiOAAIXMnJyddddddd
dddddeAAAAAGQZogF6CMAAAABkGaQBegjAAAAAZBmmAXoIwAAAAgZYiEBehGKAAPIscAAQOI4AAhcycnJ1111111111114AAAAAG
QZogF6CMAAAABkGaQBegjAAAAAZBmmAXoIwAAAAgZYiCAXoRigADyLHAAEDiOAAIXMnJyddddddddddddeAAAAAGQZogF6CMAAAA
BkGaQBegjAAAAAZBmmAXoIwAAAAgZYiEBehGKAAPIscAAQOI4AAhcycnJ1111111111114AAAAAGQZogF6CMAAAABkGaQBegjAAA
AAZBmmAXoIwAAAAgZYiCAXoRigADyLHAAEDiOAAIXMnJyddddddddddddeAAAAAGQZogF6CMAAAABkGaQBegjAAAAAZBmmAXoIwA
AAAgZYiEBehGKAAPIscAAQOI4AAhcycnJ1111111111114AAAAAGQZogF6CMAAAABkGaQBegjAAAAAZBmmAXoIwAAAAgZYiCAXoR
igADyLHAAEDiOAAIXMnJyddddddddddddeAAAAAGQZogF6CMAAAABkGaQBegjAAAAAZBmmAXoIwAAAAgZYiEBehGKAAPIscAAQOI
4AAhcycnJ1111111111114AAAAAGQZogF6CMAAAABkGaQBegjAAAAAZBmmAXoIwAAAAgZYiCAXoRigADyLHAAEDiOAAIXMnJyddd
dddddddddeAAAAAGQZogF6CMAAAABkGaQBegjAAAAAZBmmAXoIw=
"""
    }
}
