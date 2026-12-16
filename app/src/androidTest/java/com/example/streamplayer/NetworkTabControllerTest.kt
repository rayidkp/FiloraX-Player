package com.example.streamplayer

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dev.anilbeesetti.nextplayer.feature.player.PlayerActivity as UpstreamActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.textfield.TextInputLayout
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.LinkedBlockingQueue
import org.junit.Assert.assertEquals
import kotlin.concurrent.thread
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NetworkTabControllerTest {
    private val device get() = InstrumentationRegistry.getInstrumentation().uiAutomation

    @Test fun networkTabOpensCompactControlsAndActualAdaptiveTracks() {
        FixtureServer().use { server ->
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { host ->
                    host.findViewById<BottomNavigationView>(R.id.bottom_nav).selectedItemId = R.id.tab_home
                }
                await(8_000L) {
                    var ready = false
                    scenario.onActivity { ready = it.findViewById<EditText>(R.id.url) != null }
                    ready
                }
                scenario.onActivity { host ->
                    val hints = children(host.window.decorView).filterIsInstance<TextInputLayout>()
                        .mapNotNull { it.hint?.toString() }.toList()
                    assertTrue(hints.any { it.contains("Stream URL") })
                    assertTrue("Optional cookie input is present", hints.any { it.contains("Cookie", true) })
                    assertTrue("Optional DRM license URL input is present",
                        hints.any { it.contains("License", true) && it.contains("URL", true) })
                    assertTrue("DRM scheme selector is present", hints.any { it.contains("Scheme", true) })
                    host.findViewById<EditText>(R.id.url).setText(server.url + "?fixture=1")
                    host.findViewById<EditText>(R.id.referer).setText(server.origin + "/page")
                    host.findViewById<EditText>(R.id.origin).setText(server.origin)
                    assertTrue(host.findViewById<View>(R.id.play).performClick())
                }
                val runner = InstrumentationRegistry.getInstrumentation()
                // Await the actual Android launch before asserting on a Compose tree. The Network
                // entry screen is a View hierarchy and can still be visible during the handoff.
                var upstream: UpstreamActivity? = null
                await(12_000L) {
                    runner.runOnMainSync {
                        upstream = ActivityLifecycleMonitorRegistry.getInstance()
                            .getActivitiesInStage(Stage.RESUMED).filterIsInstance<UpstreamActivity>().firstOrNull()
                    }
                    upstream != null
                }
                val checkpoints = mutableListOf<String>()
                try {
                    await(12_000L, "HLS segment request") {
                        server.requests.any { it.path.substringBefore('?').endsWith(".ts") }
                    }
                    // This landscape fixture starts in the device orientation, then the player
                    // adopts the video orientation. Do not inject a portrait coordinate mid-rotation.
                    await(12_000L, "landscape video layout") {
                        var landscape = false
                        runner.runOnMainSync {
                            upstream = ActivityLifecycleMonitorRegistry.getInstance()
                                .getActivitiesInStage(Stage.RESUMED).filterIsInstance<UpstreamActivity>().firstOrNull()
                            val player = upstream
                            val view = player?.window?.decorView
                            landscape = player?.resources?.configuration?.orientation ==
                                android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
                                view != null && view.isLaidOut && view.width > view.height && view.hasWindowFocus()
                        }
                        landscape
                    }
                    val tracks = "Streaming tracks"
                    // Wait for the actual a11y target; if the real controls timed out, a
                    // tap away from the transport buttons reveals them without pausing.
                    var nextReveal = SystemClock.elapsedRealtime() + 350L
                    await(12_000L, tracks) {
                        if (hasNode(description = tracks)) return@await true
                        if (waitForEmulatorSystemUi()) {
                            nextReveal = SystemClock.elapsedRealtime() + 350L
                            return@await false
                        }
                        val elapsed = SystemClock.elapsedRealtime()
                        if (elapsed < nextReveal) return@await false
                        nextReveal = elapsed + 1_200L
                        val position = IntArray(2)
                        var focused = false
                        runner.runOnMainSync {
                            val content = upstream?.window?.decorView ?: return@runOnMainSync
                            focused = content.hasWindowFocus() && content.width > content.height
                            if (!focused) return@runOnMainSync
                            content.getLocationOnScreen(position)
                            position[0] += content.width / 3
                            position[1] += content.height / 3
                        }
                        if (focused) {
                            touchscreenTap(position[0].toFloat(), position[1].toFloat(), "reveal video controls")
                            checkpoints += "Reveal tap at ${position.contentToString()}: ${visibleState()}"
                        }
                        false
                    }
                    assertTrue("Network title should show the filename without query credentials",
                        hasNode(text = "fixture.m3u8"))
                    assertFalse(texts().any { it.contains("fixture=1") })
                    val direct = server.requests.first { it.path == "/fixture.m3u8?fixture=1" }
                    assertEquals(server.origin, direct.headers["origin"])
                    assertEquals(server.origin + "/page", direct.headers["referer"])
                    val blankCredentialRequests = server.requests.toList()
                    assertTrue(blankCredentialRequests.any { it.path.substringBefore('?').endsWith(".ts") })
                    assertTrue("Blank credential fields must not emit Cookie or Authorization on any HLS request",
                        blankCredentialRequests.all { "cookie" !in it.headers && "authorization" !in it.headers })

                    checkpoints += "Before Streaming tracks: ${visibleState()}"
                    // Use the actionable accessibility node as soon as it appears: waiting
                    // for two coordinate samples can outlast the auto-hiding overlay in CI.
                    var reopenedAt = 0L
                    await(10_000L, "Open Streaming tracks before auto-hide") {
                        val button = nodes().firstOrNull { it.matches(null, tracks) && it.isClickable && it.isEnabled }
                        if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return@await true
                        val now = SystemClock.elapsedRealtime()
                        if (button == null && now - reopenedAt >= 1_200L) {
                            reopenedAt = now
                            val bounds = Rect()
                            device.rootInActiveWindow?.getBoundsInScreen(bounds)
                            if (bounds.width() > bounds.height()) {
                                touchscreenTap((bounds.left + bounds.width() / 3).toFloat(),
                                    (bounds.top + bounds.height() / 3).toFloat(), "reopen video controls")
                            }
                        }
                        false
                    }
                    await(8_000L, "Streaming tracks panel") { hasNode(text = tracks) }
                    checkpoints += "Streaming tracks open: ${visibleState()}"
                    click(text = "Quality · Auto")
                    await(8_000L, "adaptive quality options") {
                        val labels = texts()
                        labels.contains("Auto") && labels.any { it.startsWith("90p") } && labels.any { it.startsWith("180p") }
                    }
                    val panelBack = "Back to streaming tracks"
                    click(description = panelBack)
                    click(text = "Select audio track")
                    await(8_000L, "audio page") { hasNode(description = panelBack) && !hasNode(text = "Quality · Auto") }
                    click(description = panelBack)
                    click(text = "Subtitles")
                    await(8_000L, "subtitle page") { hasNode(description = panelBack) && hasNode(text = "Select subtitle track") }
                    click(description = panelBack)
                    click(text = "Subtitles")
                    await(8_000L, "subtitle page again") { hasNode(text = "Select subtitle track") }
                    runner.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                    click(text = "Quality · Auto")
                    await(8_000L, "90p track") { texts().any { it.startsWith("90p") } }
                    click(text = texts().first { it.startsWith("90p") })
                    await(8_000L, "manual quality selected") { texts().any { it.startsWith("Quality · 90p") } }
                    click(text = texts().first { it.startsWith("Quality · 90p") })
                    click(text = "Auto")
                    await(8_000L, "Auto restored") { hasNode(text = "Quality · Auto") }
                } catch (cause: Throwable) {
                    val screenshot = captureFailureScreenshot()
                    throw AssertionError(
                        "Stream UI: ${visibleState()}; history: $checkpoints; screenshot: $screenshot; " +
                            "fixture requests: ${server.requests.map { it.path }}",
                        cause,
                    )
                } finally {
                    runner.runOnMainSync { upstream?.finish() }
                    runner.waitForIdleSync()
                }
            }
        }
    }

    @Test fun dashAndSmoothStreamingRequestAudioAndVideoChunks() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        listOf("/dash/fixture.mpd", "/smooth.ism/Manifest").forEach { manifest ->
            FixtureServer().use { server ->
                val url = server.origin + manifest
                ActivityScenario.launch<PlayerActivity>(PlayerActivity.intent(context,
                    listOf(StreamEntry(url = url)), 0, 0L, false, 0, fromNetworkTab = true)).use {
                    await(15_000L, "$manifest media chunks") {
                        val requests = server.requests.map { request -> request.path }
                        manifest in requests && if (manifest.endsWith(".mpd")) {
                            requests.any { it.startsWith("/dash/chunk-0-") } &&
                                requests.any { it.startsWith("/dash/chunk-1-") }
                        } else {
                            requests.any { it.contains("/Fragments(video=") } &&
                                requests.any { it.contains("/Fragments(audio=") }
                        }
                    }
                    await(12_000L, "$manifest plays through the network route") {
                        StreamStore.get(context).state.value.history.any { entry -> entry.entry.url == url }
                    }
                }
                StreamStore.get(context).mutate { state ->
                    state.copy(history = state.history.filterNot { it.entry.url == url })
                }
            }
        }
    }

    @Test fun sameHttpMediaDoesNotSelectNetworkProfileWithoutTabOrigin() {
        FixtureServer().use { server ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val launch = PlayerActivity.intent(context, listOf(StreamEntry(url = server.url, title = "Ordinary")),
                0, 0L, false, 0)
            ActivityScenario.launch<PlayerActivity>(launch).use {
                await(8_000L) { hasNode(description = "Playback speed") }
                assertFalse(hasNode(description = "Streaming tracks"))
            }
        }
    }

    @Test fun networkLivePlaylistDisplaysLiveStatus() {
        FixtureServer().use { server ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val launch = PlayerActivity.intent(context, listOf(StreamEntry(url = server.liveUrl, title = "Live fixture")),
                0, 0L, false, 0, fromNetworkTab = true)
            ActivityScenario.launch<PlayerActivity>(launch).use {
                await(8_000L) { texts().any { label -> label == "LIVE" || label.startsWith("LIVE  ·") } }
                assertTrue(hasNode(description = "Streaming tracks"))
            }
        }
    }

    @Test fun crossOriginRedirectDoesNotForwardCompatibilityHeaders() {
        FixtureServer().use { destination ->
            FixtureServer(redirectTo = destination.url).use { origin ->
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                val entry = StreamEntry(url = origin.url, referer = origin.origin + "/page",
                    origin = origin.origin, userAgent = "Custom", customUserAgent = "FiloraX Fixture")
                ActivityScenario.launch<PlayerActivity>(PlayerActivity.intent(context, listOf(entry), 0, 0L, false, 0)).use {
                    await(8_000L) { destination.requests.any { it.path == "/fixture.m3u8" } }
                    val before = origin.requests.first { it.path == "/fixture.m3u8" }
                    val after = destination.requests.first { it.path == "/fixture.m3u8" }
                    assertEquals(origin.origin, before.headers["origin"])
                    assertEquals("FiloraX Fixture", before.headers["user-agent"])
                    for (name in listOf("origin", "referer", "cookie", "authorization")) {
                        assertFalse("No $name forwarded to a different origin", after.headers.containsKey(name))
                    }
                }
            }
        }
    }

    private fun await(timeoutMs: Long, target: String = "condition", ready: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        do {
            if (ready()) return
            SystemClock.sleep(80)
        } while (SystemClock.elapsedRealtime() < until)
        throw AssertionError("Timed out waiting for $target")
    }

    // The stock Android app-ANR dialog may be hosted by the framework ("android"),
    // not by the unresponsive process. Require both its system window and exact title.
    private fun waitForEmulatorSystemUi(): Boolean {
        val root = device.rootInActiveWindow ?: return false
        if (root.packageName?.toString() !in setOf("android", "com.android.systemui")) return false
        val dialog = nodes(root)
        if (dialog.none {
                it.text?.toString()?.replace('’', '\'') == "System UI isn't responding"
            }
        ) return false
        return dialog.firstOrNull { it.text?.toString() == "Wait" && it.isClickable }
            ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun nodes(root: AccessibilityNodeInfo? = device.rootInActiveWindow): List<AccessibilityNodeInfo> = buildList {
        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (node.isVisibleToUser) add(node)
            for (i in 0 until node.childCount) visit(node.getChild(i))
        }
        visit(root)
    }

    private fun AccessibilityNodeInfo.matches(text: String?, description: String?) =
        if (text != null) this.text?.toString() == text else contentDescription?.toString() == description

    private fun texts(): Set<String> = nodes().mapNotNull { it.text?.toString() }.toSet()

    private fun hasNode(text: String? = null, description: String? = null) =
        nodes().any { it.matches(text, description) }

    private fun click(text: String? = null, description: String? = null) {
        val bounds = Rect()
        var previous: Rect? = null
        await(8_000L, text ?: description ?: "touch target") {
            val candidates = nodes().filter { it.matches(text, description) }
                .mapNotNull { start ->
                    generateSequence(start) { it.parent }
                        .firstOrNull { it.isVisibleToUser && it.isClickable && it.isEnabled }
                        ?.let { node -> Rect().also(node::getBoundsInScreen) }
                        ?.takeUnless(Rect::isEmpty)
                }.distinct()
            val candidate = candidates.singleOrNull()
            val stable = candidate != null && candidate == previous
            previous = candidate
            if (stable && candidate != null) bounds.set(candidate)
            stable
        }
        touchscreenTap(bounds.exactCenterX(), bounds.exactCenterY(), text ?: description ?: "control")
    }

    private fun touchscreenTap(x: Float, y: Float, target: String) {
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                assertTrue("Could not inject touchscreen tap for $target at ($x, $y)",
                    device.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
        }
    }

    private fun visibleState(): String = runCatching {
        val root = device.rootInActiveWindow ?: return@runCatching "no active window"
        val labels = nodes(root).mapNotNull {
            val text = it.text ?: it.contentDescription ?: return@mapNotNull null
            val bounds = Rect().also(it::getBoundsInScreen)
            "$text@${bounds.toShortString()}"
        }.take(40)
        "window=${root.packageName}/${root.className} labels=$labels"
    }.getOrElse { "accessibility snapshot unavailable: ${it.message}" }

    private fun captureFailureScreenshot(): String = runCatching {
        val directory = InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null)
            ?: return@runCatching "no output directory"
        val screenshot = device.takeScreenshot() ?: return@runCatching "unavailable"
        val file = File(directory, "streaming-network-failure.png")
        try {
            file.outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            screenshot.recycle()
        }
        file.absolutePath
    }.getOrElse { "unavailable: ${it.message}" }

    private fun children(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(children(view.getChildAt(i)))
    }

    /** Local-only synthetic dual-variant static HLS, no Internet or private stream credentials. */
    private class FixtureServer(private val redirectTo: String? = null) : Closeable {
        data class Request(val path: String, val headers: Map<String, String>)
        val requests = LinkedBlockingQueue<Request>()
        private val listening = AtomicBoolean(true)
        private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        private val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val origin = "http://127.0.0.1:${server.localPort}"
        val url = "$origin/fixture.m3u8"
        val liveUrl = "http://127.0.0.1:${server.localPort}/live.m3u8"
        private val worker = thread(name = "network-controller-fixture", isDaemon = true) {
            while (listening.get()) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                client.use { socket ->
                    runCatching {
                        socket.soTimeout = 1500
                        val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                        val path = input.readLine()?.split(' ')?.getOrNull(1) ?: return@runCatching
                        val name = path.substringBefore('?').removePrefix("/")
                        val headersFromClient = linkedMapOf<String, String>()
                        while (true) {
                            val line = input.readLine().orEmpty()
                            if (line.isBlank()) break
                            val colon = line.indexOf(':')
                            if (colon >= 0) headersFromClient[line.substring(0, colon).lowercase()] = line.substring(colon + 1).trim()
                        }
                        requests.offer(Request(path, headersFromClient))
                        if (redirectTo != null && name == "fixture.m3u8") {
                            socket.getOutputStream().apply {
                                write("HTTP/1.1 302 Found\r\nLocation: $redirectTo\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                    .toByteArray(Charsets.US_ASCII))
                                flush()
                            }
                            return@runCatching
                        }
                        val mime = when {
                            name.matches(Regex("""[a-z0-9-]+[.]m3u8""")) -> "application/vnd.apple.mpegurl"
                            name.matches(Regex("""[a-z0-9-]+[.]ts""")) -> "video/mp2t"
                            name == "dash/fixture.mpd" -> "application/dash+xml"
                            name.matches(Regex("""dash/[a-z0-9-]+[.]m4s""")) -> "application/octet-stream"
                            name == "smooth.ism/Manifest" -> "application/vnd.ms-sstr+xml"
                            name.matches(Regex("""smooth[.]ism/QualityLevels[(][0-9]+[)]/Fragments[(](video|audio)=[0-9]+[)]""")) ->
                                "application/octet-stream"
                            else -> return@runCatching
                        }
                        val bytes = assets.open("network-controller/$name").use { it.readBytes() }
                        val headers = "HTTP/1.1 200 OK\r\nContent-Type: $mime\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().apply { write(headers.toByteArray(Charsets.US_ASCII)); write(bytes); flush() }
                    }
                }
            }
        }

        override fun close() {
            listening.set(false)
            server.close()
            worker.join(2000)
        }
    }
}
