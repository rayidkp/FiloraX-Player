package com.example.streamplayer

import android.app.KeyguardManager
import android.content.ContentValues
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.widget.ImageView
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import dev.anilbeesetti.nextplayer.core.data.repository.VaultRepository
import dev.anilbeesetti.nextplayer.core.database.dao.HiddenVideoDao
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.koin.core.context.GlobalContext
import org.junit.Assume.assumeTrue
import android.net.Uri
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.core.graphics.ColorUtils
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import dev.anilbeesetti.nextplayer.feature.videopicker.screens.vault.VaultStage
import dev.anilbeesetti.nextplayer.feature.videopicker.screens.vault.VaultViewModel
import org.junit.Rule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.R as MaterialR
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LockedFolderTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun privateFilesAreHiddenAtEntryAndBlockedInOrdinaryPlayback() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync { AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES) }
        val context = instrumentation.targetContext
        instrumentation.runOnMainSync { assertVaultPaletteRoles(context) }
        val id = java.util.UUID.randomUUID().toString()
        val record = File(context.noBackupFilesDir, "streamplayer_locked_v1/$id")
        check(record.mkdirs())
        val file = File(record, "media.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        File(record, "item.json").writeText("""{"name":"Protected test item","file":"media.mp4","addedAt":1}""")
        val url = Uri.fromFile(file).toString()
        try {
            assertTrue(PrivateVault.isPrivatePlaybackUri(context, Uri.parse(url)))
            assertTrue(StreamEntry(url = url).referencesVault(context))
            assertTrue(StreamEntry(url = "https://example.com/media.mp4", subtitleUri = url).referencesVault(context))
            assertFalse(StreamEntry(url = "https://example.com/media.mp4").referencesVault(context))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { host -> host.playEntries(listOf(StreamEntry(url = url))) }
                instrumentation.waitForIdleSync()
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
                scenario.onActivity { host ->
                    host.findViewById<BottomNavigationView>(R.id.bottom_nav).selectedItemId = R.id.tab_history
                    val card = host.findViewById<MaterialCardView>(R.id.historyLockedCard)
                    val badge = host.findViewById<ImageView>(R.id.historyLockedIcon)
                    assertEquals(MaterialColors.getColor(card, MaterialR.attr.colorSurfaceContainerLow),
                        card.cardBackgroundColor.defaultColor)
                    assertEquals(MaterialColors.getColor(badge, MaterialR.attr.colorPrimaryContainer),
                        (badge.background as GradientDrawable).color?.defaultColor)
                    assertEquals(MaterialColors.getColor(badge, MaterialR.attr.colorOnPrimaryContainer),
                        badge.imageTintList?.defaultColor)
                    card.performClick()
                }
                assertTrue("The legacy folder must remain reachable if it contains media", waitFor {
                    instrumentation.uiAutomation.rootInActiveWindow
                        ?.findAccessibilityNodeInfosByText("Previous Locked Folder")?.any { node ->
                            generateSequence(node) { it.parent }.any {
                                it.isClickable && it.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            }
                        } == true
                })
                scenario.onActivity { host ->
                    host.supportFragmentManager.executePendingTransactions()
                    assertTrue(host.supportFragmentManager.findFragmentById(R.id.tab_content) is LockedFolderFragment)
                    val secure = host.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
                    val expected = if (secure) "Locked" else "Set a screen lock in Android Settings"
                    assertEquals(expected, host.findViewById<TextView>(R.id.vault_gate_status).text.toString())
                    val gate = host.findViewById<MaterialCardView>(R.id.vault_lock_card)
                    assertEquals(MaterialColors.getColor(gate, MaterialR.attr.colorSurfaceContainerLow),
                        gate.cardBackgroundColor.defaultColor)
                    assertEquals(View.GONE, host.findViewById<View>(R.id.vault_rows).visibility)
                    assertFalse(host.findViewById<View>(R.id.vault_import).isShown)
                    assertTrue(host.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                }
            }
        } finally {
            record.deleteRecursively()
        }
    }
    @Test fun nextVaultUsesOfficialRepositoryWithoutRemovingOriginalOrExposingPlayback() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val resolver = context.contentResolver
        val name = "Vault fixture ${System.nanoTime()}.mkv"
        val original = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/x-matroska")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FiloraX-tests")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }))
        val dao = GlobalContext.get().get<HiddenVideoDao>()
        val vault = GlobalContext.get().get<VaultRepository>()
        val fixtureBytes = runner.context.assets.open("track-timing-fixture.mkv").use { it.readBytes() }
        try {
            requireNotNull(resolver.openOutputStream(original)).use { it.write(fixtureBytes) }
            resolver.update(original, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            runBlocking {
                importIntoNextVault(context, original)
                val row = vault.observeHiddenVideos().first().single { it.nameWithExtension == name }
                val fromOfficialRepository = Uri.parse(row.uriString)
                val file = requireNotNull(NextVaultStorage.playerFile(context, fromOfficialRepository))
                assertTrue(File(file.path.orEmpty()).readBytes().contentEquals(fixtureBytes))
                assertTrue(requireNotNull(resolver.openInputStream(original)).use { it.readBytes() }.contentEquals(fixtureBytes))
                assertTrue("Official vault URI must be blocked from ordinary launches",
                    StreamEntry(url = fromOfficialRepository.toString()).referencesVault(context))
                assertTrue("The vault's underlying file URI must also be blocked", PrivateVault.isVaultUri(context, file))
                val token = PrivatePlayback.issue(context, StreamEntry(url = file.toString()))
                assertEquals(listOf(file), PrivatePlayback.consume(context, token))
                assertEquals(null, PrivatePlayback.consume(context, token))
            }
            ActivityScenario.launch(NextVaultActivity::class.java).use { scenario ->
                scenario.onActivity { host ->
                    assertTrue(host.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                }
                assertTrue("The Next Player view model must remain locked or require PIN setup", waitFor {
                    var guarded = false
                    scenario.onActivity { host ->
                        val stage = ViewModelProvider(host)[VaultViewModel::class.java].state.value.stage
                        guarded = stage == VaultStage.LOCKED || stage == VaultStage.SET_PIN
                    }
                    guarded
                })
                // This screen intentionally sets FLAG_SECURE; inspect its actual Compose hierarchy
                // from the instrumenting process rather than Android's active window.
                fun hasTextNode(value: String): Boolean = runCatching {
                    compose.onAllNodes(hasText(value, substring = true), useUnmergedTree = true)
                        .fetchSemanticsNodes().any { it.boundsInWindow.width > 0 }
                }.getOrDefault(false)
                compose.waitUntil(8_000L) { hasTextNode("Set vault PIN") || hasTextNode("Enter PIN") }
                compose.onNodeWithTag("nextVaultPaletteSurface").assertExists()
                assertFalse("A locked vault must not render the imported filename", hasTextNode(name))
            }
        } finally {
            runBlocking {
                val matches = dao.getAll().first().filter { it.displayName == name }
                matches.forEach { File(it.vaultPath).delete() }
                if (matches.isNotEmpty()) dao.deleteByIds(matches.map { it.id })
            }
            resolver.delete(original, null, null)
        }
    }

    @Test fun vaultMatchesMainAppearanceForCustomPalettes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = StreamStore.get(context)
        val saved = store.state.value.settings
        var previous: androidx.compose.material3.ColorScheme? = null
        try {
            for ((theme, palette) in listOf("light" to "ocean", "dark" to "forest")) {
                runBlocking {
                    assertTrue(store.mutateAndAwait { it.copy(settings = it.settings.copy(theme = theme, palette = palette)) })
                }
                var expected: androidx.compose.material3.ColorScheme? = null
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    scenario.onActivity { host -> expected = filoraXColorScheme(host.window.decorView) }
                }
                val main = requireNotNull(expected)
                previous?.let {
                    assertTrue(main.primary != it.primary)
                    assertTrue(main.surfaceContainer != it.surfaceContainer)
                }
                ActivityScenario.launch(NextVaultActivity::class.java).use { scenario ->
                    scenario.onActivity { host ->
                        val actual = filoraXColorScheme(host.window.decorView)
                        assertEquals("$theme $palette action colour", main.primary, actual.primary)
                        assertEquals("$theme $palette background", main.background, actual.background)
                        assertEquals("$theme $palette header", main.surfaceContainer, actual.surfaceContainer)
                        assertEquals("$theme $palette control tint", main.secondaryContainer, actual.secondaryContainer)
                        assertEquals("$theme $palette text", main.onSurface, actual.onSurface)
                        assertTrue(host.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                    }
                    compose.waitUntil(8_000L) {
                        compose.onAllNodes(hasText("Set vault PIN", substring = true) or
                            hasText("Enter PIN", substring = true), useUnmergedTree = true)
                            .fetchSemanticsNodes().any { it.boundsInWindow.width > 0 }
                    }
                }
                previous = main
            }
        } finally {
            runBlocking { store.mutateAndAwait { it.copy(settings = saved) } }
        }
    }

    private fun assertVaultPaletteRoles(context: android.content.Context) {
        val modes = listOf("light" to Configuration.UI_MODE_NIGHT_NO, "dark" to Configuration.UI_MODE_NIGHT_YES)
        val overlays = linkedMapOf("classic" to 0, "ocean" to R.style.StreamPalette_Ocean,
            "forest" to R.style.StreamPalette_Forest, "lavender" to R.style.StreamPalette_Lavender)
        if (StreamPalette.wallpaperAvailable()) overlays["dynamic"] = 0
        for ((mode, mask) in modes) {
            val config = Configuration(context.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mask
            }
            for ((palette, overlay) in overlays) {
                val basic = ContextThemeWrapper(context.createConfigurationContext(config), R.style.Theme_App)
                if (overlay != 0) basic.theme.applyStyle(overlay, true)
                val themed = if (palette == "dynamic") DynamicColors.wrapContextIfAvailable(basic) else basic
                val card = MaterialCardView(themed).apply { applyVaultCardColors() }
                val scheme = resolvePlaybackColors(context,
                    AppearanceSnapshot.from(AppSettings(theme = mode, palette = palette)), config)
                fun role(attr: Int) = MaterialColors.getColor(card, attr)
                assertEquals(role(MaterialR.attr.colorSurfaceContainerLow), card.cardBackgroundColor.defaultColor)
                assertEquals(role(MaterialR.attr.colorSurfaceContainer), scheme.surfaceContainer.toArgb())
                assertEquals(role(MaterialR.attr.colorOnSurface), scheme.onSurface.toArgb())
                assertEquals(role(MaterialR.attr.colorOnPrimaryContainer), scheme.onPrimaryContainer.toArgb())
                assertTrue(ColorUtils.calculateContrast(scheme.onSurface.toArgb(), scheme.surfaceContainerHigh.toArgb()) >= 4.5)
                assertTrue(ColorUtils.calculateContrast(scheme.onPrimaryContainer.toArgb(), scheme.primaryContainer.toArgb()) >= 4.5)
            }
        }
    }

    private fun waitFor(predicate: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + 8_000L
        do {
            if (predicate()) return true
            SystemClock.sleep(100L)
        } while (SystemClock.elapsedRealtime() < deadline)
        return false
    }

}
