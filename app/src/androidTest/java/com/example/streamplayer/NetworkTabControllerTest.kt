package com.example.streamplayer

import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.EditText
import android.widget.TextView
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.bottomnavigation.BottomNavigationView
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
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
                    host.findViewById<EditText>(R.id.url).setText(server.url)
                    assertTrue(host.findViewById<View>(R.id.play).performClick())
                }
                val tracks = compose.onNode(hasContentDescription("Streaming tracks"))
                compose.waitUntil(9_000L) { tracks.isDisplayed() && texts().contains("00:12") }
                assertTrue(compose.onNode(hasContentDescription("Mute")).isDisplayed())
                listOf("Playback speed", "Queue", "Repeat off", "Enable shuffle").forEach { label ->
                    assertFalse("$label must not be on the stream controller", compose.onNode(hasContentDescription(label)).isDisplayed())
                }
                tracks.performClick()
                compose.waitUntil(4_000L) { texts().containsAll(listOf("Quality · Auto", "Audio", "Subtitles")) }
                assertTrue(clickText("Quality · Auto"))
                compose.waitUntil(4_000L) {
                    val labels = texts()
                    labels.contains("Auto") && labels.any { it.startsWith("90p") } && labels.any { it.startsWith("180p") }
                }
                val manualLabel = texts().first { it.startsWith("90p") }
                assertTrue(clickText(manualLabel))
                // Open the same actual panel again and check Media3's resulting manual override, not only labels.
                tracks.performClick()
                compose.waitUntil(4_000L) { texts().any { it.startsWith("Quality · 90p") } }
                assertTrue(clickText("Cancel"))
                compose.onNode(hasContentDescription("More playback options")).performClick()
                compose.waitUntil(4_000L) { texts().contains("Playback options") && texts().contains("Playback") }
                assertTrue(clickText("Playback"))
                compose.waitUntil(4_000L) { texts().contains("Sleep timer") }
                val extra = texts()
                assertFalse(extra.any { it in setOf("Speed", "Queue", "Repeat", "Enable shuffle", "Lock controls", "Background playback") })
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
    private class FixtureServer : Closeable {
        private val listening = AtomicBoolean(true)
        private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        private val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val url = "http://127.0.0.1:${server.localPort}/fixture.m3u8"
        val liveUrl = "http://127.0.0.1:${server.localPort}/live.m3u8"
        private val worker = thread(name = "network-controller-fixture", isDaemon = true) {
            while (listening.get()) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                client.use { socket ->
                    runCatching {
                        socket.soTimeout = 1500
                        val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                        val name = input.readLine()?.split(' ')?.getOrNull(1)?.substringBefore('?')?.removePrefix("/")
                        while (!input.readLine().isNullOrBlank()) Unit
                        if (name == null || !name.matches(Regex("[a-z0-9-]+\\.(m3u8|ts)"))) return@runCatching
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
