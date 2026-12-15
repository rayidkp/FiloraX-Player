package com.example.streamplayer

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatDelegate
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
class HomeLibraryFirstLaunchTest {
    @Test fun freshHomePromptsAndShowsActualFolderWithoutScanStrip() {
        assumeTrue(Build.VERSION.SDK_INT >= 33)
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val resolver = context.contentResolver
        val folder = "FiloraX Camera"
        val clip = checkNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "smoke-test.mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/$folder")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }))
        try {
            checkNotNull(resolver.openOutputStream(clip)).use { it.write(Base64.decode(VIDEO, Base64.DEFAULT)) }
            resolver.update(clip, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            runner.runOnMainSync { AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES) }
            val store = StreamStore.get(context)
            waitUntil { store.ready.value }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                waitUntil {
                    var visible = false
                    scenario.onActivity { visible = "Allow media access" in text(it.window.decorView) }
                    visible
                }
                scenario.onActivity { host ->
                    val labels = text(host.window.decorView)
                    assertFalse("Home must not show the old Scan/Select strip", "Scan" in labels || "Select" in labels)
                    capture(host, "library-first-launch.png")
                }
                val automation = runner.uiAutomation
                automation.grantRuntimePermission(context.packageName, "android.permission.READ_MEDIA_VIDEO")
                scenario.recreate()
                waitUntil {
                    var ready = false
                    scenario.onActivity { host ->
                        val labels = text(host.window.decorView)
                        ready = folder in labels && "1 video" in labels && "Allow media access" !in labels
                    }
                    ready
                }
                scenario.onActivity { capture(it, "library-folders.png") }
            }
        } finally {
            resolver.delete(clip, null, null)
        }
    }

    @Test
    @OptIn(UnstableApi::class)
    fun realPlaybackSwipeChangesBrightnessButLockBlocksIt() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val fixture = File(context.cacheDir, "controller-smoke.mp4")
        fixture.writeBytes(Base64.decode(VIDEO, Base64.DEFAULT))
        val entry = StreamEntry(url = Uri.fromFile(fixture).toString(), title = "Controller smoke")
        try {
            ActivityScenario.launch<PlayerActivity>(PlayerActivity.intent(context, listOf(entry), 0, 0L, false, 0))
                .use { scenario ->
                    waitUntil {
                        var ready = false
                        scenario.onActivity { activity ->
                            ready = activity.controller?.let { player ->
                                player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED
                            } ?: false
                        }
                        ready
                    }
                    scenario.onActivity { host ->
                        host.applyGestureBrightness(.40f)
                        swipeUp(host)
                        assertTrue("Left swipe should raise window brightness", host.window.attributes.screenBrightness > .45f)
                        val brightness = host.window.attributes.screenBrightness
                        host.setScreenLock(true)
                        swipeUp(host)
                        assertTrue("Lock should block brightness gestures", host.window.attributes.screenBrightness == brightness)
                    }
                }
        } finally {
            fixture.delete()
        }
    }

    private fun swipeUp(host: PlayerActivity) {
        val root = host.findViewById<View>(R.id.player_root)
        val x = root.width * .14f
        val y = root.height * .57f
        val shift = root.height * .16f
        val now = SystemClock.uptimeMillis()
        val actions = intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP)
        val positions = floatArrayOf(y, y - shift * .46f, y - shift, y - shift)
        actions.forEachIndexed { index, action ->
            val event = MotionEvent.obtain(now, now + index * 32, action, x, positions[index], 0)
            try { host.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }

    private fun waitUntil(where: () -> Boolean) {
        val limit = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < limit) {
            if (where()) return
            SystemClock.sleep(100)
        }
        assertTrue("Timed out waiting for first-launch library state", where())
    }

    private fun text(view: View): List<String> {
        if (!view.isShown) return emptyList()
        if (view is TextView) return listOf(view.text.toString())
        return if (view is ViewGroup) (0 until view.childCount).flatMap { text(view.getChildAt(it)) } else emptyList()
    }

    private fun capture(host: MainActivity, fileName: String) {
        val decor = host.findViewById<View>(android.R.id.content)
        check(decor.width > 0 && decor.height > 0)
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        try {
            decor.draw(Canvas(bitmap))
            File(checkNotNull(host.getExternalFilesDir(null)), fileName).outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
    }

    // A generated two-second blue frame; not a user media file.
    private companion object {
        const val VIDEO = """
AAAAIGZ0eXBpc29tAAACAGlzb21pc28yYXZjMW1wNDEAAANBbW9vdgAAAGxtdmhkAAAAAAAAAAAAAAAAAAAD6AAAB9AAAQAAAQAA
AAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgAA
Amx0cmFrAAAAXHRraGQAAAADAAAAAAAAAAAAAAABAAAAAAAAB9AAAAAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAA
AAAAAAAAAAAAAABAAAAAAEAAAABAAAAAAAAkZWR0cwAAABxlbHN0AAAAAAAAAAEAAAfQAAAAAAABAAAAAAHkbWRpYQAAACBtZGhk
AAAAAAAAAAAAAAAAAABAAAAAgABVxAAAAAAALWhkbHIAAAAAAAAAAHZpZGUAAAAAAAAAAAAAAABWaWRlb0hhbmRsZXIAAAABj21p
bmYAAAAUdm1oZAAAAAEAAAAAAAAAAAAAACRkaW5mAAAAHGRyZWYAAAAAAAAAAQAAAAx1cmwgAAAAAQAAAU9zdGJsAAAAt3N0c2QA
AAAAAAAAAQAAAKdhdmMxAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAAEAAQABIAAAASAAAAAAAAAABFUxhdmM2MS4xOS4xMDEgbGli
eDI2NAAAAAAAAAAAAAAAGP//AAAALWF2Y0MBQsAK/+EAFmdCwAraEJsBEAAAAwAQAAADAIDxImoBAARozg/IAAAAEHBhc3AAAAAB
AAAAAQAAABRidHJ0AAAAAAAACwAAAAAAAAAAGHN0dHMAAAAAAAAAAQAAAAgAABAAAAAAFHN0c3MAAAAAAAAAAQAAAAEAAAAcc3Rz
YwAAAAAAAAABAAAAAQAAAAgAAAABAAAANHN0c3oAAAAAAAAAAAAAAAgAAAJ6AAAACgAAAAoAAAAKAAAACgAAAAoAAAAKAAAACgAA
ABRzdGNvAAAAAAAAAAEAAANxAAAAYXVkdGEAAABZbWV0YQAAAAAAAAAhaGRscgAAAAAAAAAAbWRpcmFwcGwAAAAAAAAAAAAAAAAs
aWxzdAAAACSpdG9vAAAAHGRhdGEAAAABAAAAAExhdmY2MS43LjEwMwAAAAhmcmVlAAACyG1kYXQAAAJTBgX//0/cRem95tlIt5Ys
2CDZI+7veDI2NCAtIGNvcmUgMTY0IHIzMTA4IDMxZTE5ZjkgLSBILjI2NC9NUEVHLTQgQVZDIGNvZGVjIC0gQ29weWxlZnQgMjAw
My0yMDIzIC0gaHR0cDovL3d3dy52aWRlb2xhbi5vcmcveDI2NC5odG1sIC0gb3B0aW9uczogY2FiYWM9MCByZWY9MSBkZWJsb2Nr
PTA6MDowIGFuYWx5c2U9MDowIG1lPWRpYSBzdWJtZT0wIHBzeT0xIHBzeV9yZD0xLjAwOjAuMDAgbWl4ZWRfcmVmPTAgbWVfcmFu
Z2U9MTYgY2hyb21hX21lPTEgdHJlbGxpcz0wIDh4OGRjdD0wIGNxbT0wIGRlYWR6b25lPTIxLDExIGZhc3RfcHNraXA9MSBjaHJv
bWFfcXBfb2Zmc2V0PTAgdGhyZWFkcz0yIGxvb2thaGVhZF90aHJlYWRzPTEgc2xpY2VkX3RocmVhZHM9MCBucj0wIGRlY2ltYXRl
PTEgaW50ZXJsYWNlZD0wIGJsdXJheV9jb21wYXQ9MCBjb25zdHJhaW5lZF9pbnRyYT0wIGJmcmFtZXM9MCB3ZWlnaHRwPTAga2V5
aW50PTI1MCBrZXlpbnRfbWluPTQgc2NlbmVjdXQ9MCBpbnRyYV9yZWZyZXNoPTAgcmM9Y3JmIG1idHJlZT0wIGNyZj0yMy4wIHFj
b21wPTAuNjAgcXBtaW49MCBxcG1heD02OSBxcHN0ZXA9NCBpcF9yYXRpbz0xLjQwIGFxPTAAgAAAAB9liIQ6EYoAAjFxwABDyjgA
CAXJycnXXXXXXXXXXXXgAAAABkGaIBSgjAAAAAZBmkAVoIwAAAAGQZpgFaCMAAAABkGagBWgjAAAAAZBmqAVoIwAAAAGQZrAFaCM
AAAABkGa4BagjA==
"""
    }
}
