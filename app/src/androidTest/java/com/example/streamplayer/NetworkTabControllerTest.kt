package com.example.streamplayer

import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.EditText
import android.widget.TextView
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dev.anilbeesetti.nextplayer.feature.player.PlayerActivity as UpstreamActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.textfield.TextInputLayout
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.LinkedBlockingQueue
import org.junit.Assert.assertEquals
import kotlin.concurrent.thread
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NetworkTabControllerTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun networkTabOpensCompactControlsAndActualAdaptiveTracks() {
        FixtureServer().use { server ->
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { host ->
                    host.findViewById<BottomNavigationView>(R.id.bottom_nav).selectedItemId = R.id.tab_home
                }
                compose.waitUntil(8_000L) {
                    var ready = false
                    scenario.onActivity { ready = it.findViewById<EditText>(R.id.url) != null }
                    ready
                }
                scenario.onActivity { host ->
                    val hints = children(host.window.decorView).filterIsInstance<TextInputLayout>()
                        .mapNotNull { it.hint?.toString() }.toList()
                    assertTrue(hints.any { it.contains("Stream URL") })
                    assertFalse(hints.any { it.contains("Cookie", true) || it.contains("DRM", true) })
                    host.findViewById<EditText>(R.id.url).setText(server.url + "?fixture=1")
                    host.findViewById<EditText>(R.id.referer).setText(server.origin + "/page")
                    host.findViewById<EditText>(R.id.origin).setText(server.origin)
                    assertTrue(host.findViewById<View>(R.id.play).performClick())
                }
                val runner = InstrumentationRegistry.getInstrumentation()
                // Await the actual Android launch before asserting on a Compose tree. The Network
                // entry screen is a View hierarchy and can still be visible during the handoff.
                var upstream: UpstreamActivity? = null
                compose.waitUntil(12_000L) {
                    runner.runOnMainSync {
                        upstream = ActivityLifecycleMonitorRegistry.getInstance()
                            .getActivitiesInStage(Stage.RESUMED).filterIsInstance<UpstreamActivity>().firstOrNull()
                    }
                    upstream != null
                }
                compose.waitUntil(12_000L) {
                    server.requests.any { it.path.substringBefore('?').endsWith(".ts") }
                }
                val tracks = compose.onNode(hasContentDescription("Streaming tracks"))
                if (!runCatching { tracks.isDisplayed() }.getOrDefault(false)) {
                    runner.runOnMainSync {
                        val content = requireNotNull(upstream).window.decorView
                        val now = android.os.SystemClock.uptimeMillis()
                        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                            val tap = android.view.MotionEvent.obtain(
                                now, now, action, content.width / 2f, content.height / 3f, 0,
                            )
                            try { content.dispatchTouchEvent(tap) } finally { tap.recycle() }
                        }
                    }
                }
                compose.waitUntil(8_000L) { runCatching { tracks.isDisplayed() }.getOrDefault(false) }
                assertTrue("Network title should show the filename without query credentials",
                    compose.onNode(hasTestTag("playbackFilename") and hasText("fixture.m3u8"), useUnmergedTree = true).isDisplayed())
                assertFalse(texts().any { it.contains("fixture=1") })
                val direct = server.requests.first { it.path == "/fixture.m3u8?fixture=1" }
                assertEquals(server.origin, direct.headers["origin"])
                assertEquals(server.origin + "/page", direct.headers["referer"])
                assertFalse(direct.headers.containsKey("cookie"))
                assertFalse(direct.headers.containsKey("authorization"))
                tracks.performClick()
                compose.waitUntil(6_000L) { texts().contains("Quality · Auto") }
                assertTrue(clickText("Quality · Auto"))
                compose.waitUntil(4_000L) {
                    val labels = texts()
                    labels.contains("Auto") && labels.any { it.startsWith("90p") } && labels.any { it.startsWith("180p") }
                }
                val manualLabel = texts().first { it.startsWith("90p") }
                assertTrue(clickText(manualLabel))
                compose.waitUntil(6_000L) { texts().any { it.startsWith("Quality · 90p") } }
                assertTrue(clickText(texts().first { it.startsWith("Quality · 90p") }))
                assertTrue(clickText("Auto"))
                compose.waitUntil(6_000L) { texts().contains("Quality · Auto") }
                InstrumentationRegistry.getInstrumentation().uiAutomation
                    .executeShellCommand("input keyevent 4").close()
                InstrumentationRegistry.getInstrumentation().uiAutomation
                    .executeShellCommand("input keyevent 4").close()
            }
        }
    }

    @Test fun sameHttpMediaDoesNotSelectNetworkProfileWithoutTabOrigin() {
        FixtureServer().use { server ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val launch = PlayerActivity.intent(context, listOf(StreamEntry(url = server.url, title = "Ordinary")),
                0, 0L, false, 0)
            ActivityScenario.launch<PlayerActivity>(launch).use {
                compose.waitUntil(8_000L) { compose.onNode(hasContentDescription("Playback speed")).isDisplayed() }
                assertFalse(compose.onNode(hasContentDescription("Streaming tracks")).isDisplayed())
            }
        }
    }

    @Test fun networkLivePlaylistDisplaysLiveStatus() {
        FixtureServer().use { server ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val launch = PlayerActivity.intent(context, listOf(StreamEntry(url = server.liveUrl, title = "Live fixture")),
                0, 0L, false, 0, fromNetworkTab = true)
            ActivityScenario.launch<PlayerActivity>(launch).use {
                compose.waitUntil(8_000L) { texts().any { label -> label == "LIVE" || label.startsWith("LIVE  ·") } }
                assertTrue(compose.onNode(hasContentDescription("Streaming tracks")).isDisplayed())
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
                    compose.waitUntil(8_000L) { destination.requests.any { it.path == "/fixture.m3u8" } }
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

    private fun texts(): Set<String> {
        val run = InstrumentationRegistry.getInstrumentation()
        var result = emptySet<String>()
        run.runOnMainSync { result = textViews().map { it.text.toString() }.toSet() }
        return result
    }

    private fun clickText(label: String): Boolean {
        val run = InstrumentationRegistry.getInstrumentation()
        var clicked = false
        run.runOnMainSync {
            var candidate: View? = textViews().firstOrNull { it.text.toString() == label }
            while (candidate != null && !clicked) {
                val parent = candidate.parent as? View
                if (parent is android.widget.AdapterView<*>) {
                    val position = parent.getPositionForView(candidate)
                    if (position != android.widget.AdapterView.INVALID_POSITION) {
                        clicked = parent.performItemClick(candidate, position, parent.getItemIdAtPosition(position))
                    }
                } else if (candidate.isClickable) clicked = candidate.performClick()
                candidate = parent
            }
        }
        return clicked
    }

    private fun textViews(): List<TextView> =
        WindowInspector.getGlobalWindowViews().asSequence().flatMap(::children)
            .filterIsInstance<TextView>().filter { it.isShown && it.width > 0 }.toList()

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
                        if (!name.matches(Regex("[a-z0-9-]+\\.(m3u8|ts)"))) return@runCatching
                        val bytes = assets.open("network-controller/$name").use { it.readBytes() }
                        val mime = if (name.endsWith(".m3u8")) "application/vnd.apple.mpegurl" else "video/mp2t"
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
