package com.example.streamplayer

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.view.View
import android.view.ViewTreeObserver
import androidx.core.view.isVisible
import android.os.Bundle
import android.os.SystemClock
import android.app.Dialog
import android.widget.Toast
import androidx.core.view.WindowCompat
import com.google.android.material.color.MaterialColors
import com.google.android.material.R as MaterialR
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentFactory
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Locale

internal val agentOptions = arrayOf("Default", "Chrome Android", "Chrome Desktop", "VLC", "Custom")
internal fun validStreamUrl(value: String) = value.substringBefore(':').lowercase(Locale.US) in
    setOf("https", "http", "content", "file") && value.substringAfter(':', "").isNotBlank()

class MainActivity : AppCompatActivity() {
    internal val store by lazy { StreamStore.get(this) }
    private lateinit var nav: BottomNavigationView
    private var selectedTab = R.id.tab_local
    private var resumePrompt: Dialog? = null
    private var launchPendingUntil = 0L
    private var pausedForLaunch = false
    private var appliedPalette = "classic"
    private var appliedHighContrast = false
    private var appliedNightConfig = Configuration.UI_MODE_NIGHT_UNDEFINED
    private var paletteRecreationPosted = false
    override fun onCreate(savedInstanceState: Bundle?) {
        // A restored task from an earlier version may still reference the removed Samples screen.
        supportFragmentManager.fragmentFactory = object : FragmentFactory() {
            override fun instantiate(classLoader: ClassLoader, className: String): Fragment =
                if (className == "com.example.streamplayer.SamplesFragment") LocalFragment()
                else super.instantiate(classLoader, className)
        }
        if (store.ready.value) delegate.localNightMode = appearanceNightMode(store.state.value.settings)
        super.onCreate(savedInstanceState)
        appliedPalette = StreamPalette.effective(store.state.value.settings.palette)
        appliedHighContrast = store.state.value.settings.highContrastDark
        appliedNightConfig = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        StreamPalette.apply(this, appliedPalette, appliedHighContrast)
        setContentView(R.layout.activity_shell)
        nav = findViewById(R.id.bottom_nav)
        StreamPalette.applyChrome(this, nav)
        if (usesBlackShell()) {
            val content = findViewById<android.view.ViewGroup>(android.R.id.content)
            content.getChildAt(0)?.setBackgroundColor(android.graphics.Color.BLACK)
            window.statusBarColor = android.graphics.Color.BLACK
            window.navigationBarColor = android.graphics.Color.BLACK
        }
        val firstFrame = window.decorView.viewTreeObserver
        firstFrame.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val settings = store.state.value.settings
                if (!store.ready.value || needsPaletteUpdate(settings) ||
                    AppCompatDelegate.getDefaultNightMode() != appearanceNightMode(settings)) return false
                if (firstFrame.isAlive) firstFrame.removeOnPreDrawListener(this)
                return true
            }
        })
        val dockContainer = findViewById<View>(R.id.tab_dock_container)
        val dock = findViewById<View>(R.id.tab_dock)
        dockContainer.addOnLayoutChangeListener { view, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                val available = (right - left - view.paddingStart - view.paddingEnd).coerceAtLeast(0)
                val width = minOf(available, (312 * resources.displayMetrics.density).toInt())
                if (width > 0 && dock.layoutParams.width != width) {
                    dock.layoutParams = dock.layoutParams.apply { this.width = width }
                }
            }
        }
        findViewById<View>(R.id.toolbar_folder_back).setOnClickListener {
            when (val current = supportFragmentManager.findFragmentById(R.id.tab_content)) {
                is SettingsFragment -> if (!current.goBackWithinSettings()) leaveOverlay() else Unit
                is LockedFolderFragment -> leaveOverlay()
                is LocalFragment -> current.closeFolder()
                else -> Unit
            }
        }
        findViewById<View>(R.id.toolbar_search).setOnClickListener { library()?.openSearch() }
        findViewById<View>(R.id.toolbar_quick_settings).setOnClickListener { library()?.openQuickSettings() }
        findViewById<View>(R.id.library_play).apply {
            setOnClickListener { playLastLocal() }
            setOnLongClickListener {
                val local = library() ?: return@setOnLongClickListener false
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setItems(arrayOf("Browse files", "Manage media access")) { _, option ->
                        if (option == 0) local.openDocuments() else local.openMediaPermissions()
                    }.show()
                true
            }
        }
        selectedTab = restoredTab(savedInstanceState)
        nav.menu.findItem(selectedTab).isChecked = true
        findViewById<View>(R.id.toolbar_action).setOnClickListener { openSettings() }
        supportFragmentManager.addOnBackStackChangedListener { updateHeader() }
        nav.setOnItemSelectedListener {
            if (it.itemId != selectedTab || supportFragmentManager.backStackEntryCount > 0) switchTab(it.itemId)
            true
        }
        nav.setOnItemReselectedListener { if (supportFragmentManager.backStackEntryCount > 0) switchTab(it.itemId) }
        if (supportFragmentManager.findFragmentById(R.id.tab_content) == null) switchTab(selectedTab)
        else updateHeader()
        lifecycleScope.launch {
            store.ready.first { it }
            store.state.map { it.settings }.distinctUntilChanged().collect(::updateAppearance)
        }
        if (savedInstanceState == null) handleIncoming(intent)
    }

    private fun leaveOverlay() {
        if (supportFragmentManager.backStackEntryCount > 0) onBackPressedDispatcher.onBackPressed()
        else switchTab(selectedTab)
    }

    override fun onPause() {
        pausedForLaunch = launchPendingUntil > 0L
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (pausedForLaunch) {
            pausedForLaunch = false
            launchPendingUntil = 0L
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }
    private fun handleIncoming(intent: Intent?) {
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.let(android.net.Uri::parse)
            else -> null
        } ?: return
        val url = uri.toString()
        if (!validStreamUrl(url) || PrivateVault.isVaultUri(this, uri)) return
        if (uri.scheme == "content" && intent!!.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        lifecycleScope.launch {
            store.ready.first { it }
            showEntry(StreamEntry(url = url))
        }
    }
    private fun updateAppearance(settings: AppSettings) {
        val mode = appearanceNightMode(settings)
        if (AppCompatDelegate.getDefaultNightMode() != mode) AppCompatDelegate.setDefaultNightMode(mode)
        if (delegate.localNightMode != mode) delegate.localNightMode = mode
        window.decorView.postInvalidateOnAnimation()
        if (needsPaletteUpdate(settings) && !paletteRecreationPosted) {
            paletteRecreationPosted = true
            // A simultaneous theme change may already have asked AppCompat to recreate us.
            // React to the latest persisted palette rather than a stale intermediate choice.
            nav.postOnAnimation {
                paletteRecreationPosted = false
                if (!isFinishing && !isDestroyed && !isChangingConfigurations &&
                    needsPaletteUpdate(store.state.value.settings)) {
                    recreate()
                }
            }
        }
    }
    private fun appearanceNightMode(settings: AppSettings): Int = when (settings.theme) {
        "light" -> AppCompatDelegate.MODE_NIGHT_NO
        "system" -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        else -> AppCompatDelegate.MODE_NIGHT_YES
    }

    private fun usesBlackShell(): Boolean = appliedHighContrast &&
        appliedNightConfig == Configuration.UI_MODE_NIGHT_YES

    private fun needsPaletteUpdate(settings: AppSettings): Boolean =
        StreamPalette.effective(settings.palette) != appliedPalette || settings.highContrastDark != appliedHighContrast ||
            (settings.highContrastDark && appliedNightConfig != (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK))

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("primary_tab", when (selectedTab) {
            R.id.tab_home -> "network"
            R.id.tab_playlist -> "playlist"
            R.id.tab_history -> "history"
            else -> "local"
        })
        super.onSaveInstanceState(outState)
    }

    private fun restoredTab(state: Bundle?): Int = when (state?.getString("primary_tab")) {
        "network" -> R.id.tab_home
        "playlist" -> R.id.tab_playlist
        "history" -> R.id.tab_history
        "local" -> R.id.tab_local
        else -> when (supportFragmentManager.findFragmentById(R.id.tab_content)) {
            is HomeFragment -> R.id.tab_home
            is PlaylistFragment -> R.id.tab_playlist
            is HistoryFragment, is LockedFolderFragment -> R.id.tab_history
            else -> R.id.tab_local
        }
    }

    internal fun updateLibraryFolder(title: String?) {
        if (::nav.isInitialized && library()?.openFolderTitle == title) updateHeader()
    }

    internal fun updateSettingsToolbar() {
        if (::nav.isInitialized) updateHeader()
    }

    private fun updateHeader() {
        val overlay = supportFragmentManager.findFragmentById(R.id.tab_content)
        val settings = overlay is SettingsFragment
        val locked = overlay is LockedFolderFragment
        val openFolder = (overlay as? LocalFragment)?.openFolderTitle
        val label = when {
            settings -> (overlay as SettingsFragment).toolbarTitle ?: getString(R.string.tab_settings)
            locked -> "Locked folder"
            overlay is LocalFragment -> openFolder ?: getString(R.string.library_title)
            else -> nav.menu.findItem(selectedTab).title
        }
        findViewById<android.widget.TextView>(R.id.screen_title).text = label
        findViewById<android.widget.ImageButton>(R.id.toolbar_action).apply {
            setImageResource(R.drawable.ic_settings)
            contentDescription = getString(R.string.tab_settings)
            isVisible = overlay is LocalFragment || overlay is HistoryFragment
        }
        val home = overlay is LocalFragment
        findViewById<View>(R.id.toolbar_search).isVisible = home
        findViewById<View>(R.id.toolbar_quick_settings).isVisible = home
        findViewById<View>(R.id.toolbar_folder_back).apply {
            isVisible = settings || locked || (home && openFolder != null)
            contentDescription = if (home) "Back to folders" else "Back"
        }
        findViewById<View>(R.id.library_play).isVisible = home && openFolder == null
        findViewById<View>(R.id.tab_dock_container).apply {
            isVisible = !settings && !locked && openFolder == null
            val surface = if (usesBlackShell()) android.graphics.Color.BLACK else
                MaterialColors.getColor(this, if (home) MaterialR.attr.colorSurfaceContainerLowest else MaterialR.attr.colorSurface)
            setBackgroundColor(surface)
            window.navigationBarColor = surface
            WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars =
                MaterialColors.isColorLight(surface)
        }
    }

    private fun library(): LocalFragment? =
        supportFragmentManager.findFragmentById(R.id.tab_content) as? LocalFragment

    private fun playLastLocal() {
        val local = library()
        val entry = store.state.value.history.firstOrNull {
            isOrdinaryEntry(it.entry) && local?.isLibraryVideo(it.entry.url) == true
        }?.entry
        if (entry != null) playEntries(listOf(entry)) else library()?.openDocuments()
    }

    private fun openSettings() {
        if (supportFragmentManager.isStateSaved || supportFragmentManager.backStackEntryCount > 0) return
        supportFragmentManager.beginTransaction().replace(R.id.tab_content, SettingsFragment())
            .addToBackStack("settings").commit()
    }

    internal fun openLockedFolder() {
        if (selectedTab != R.id.tab_history || supportFragmentManager.isStateSaved ||
            supportFragmentManager.backStackEntryCount > 0) return
        supportFragmentManager.beginTransaction().replace(R.id.tab_content, LockedFolderFragment())
            .addToBackStack("locked_folder").commit()
    }
    private fun switchTab(next: Int) {
        if (supportFragmentManager.isStateSaved) return
        supportFragmentManager.popBackStackImmediate()
        selectedTab = next
        val new: Fragment = when (next) {
            R.id.tab_home -> HomeFragment()
            R.id.tab_playlist -> PlaylistFragment()
            R.id.tab_history -> HistoryFragment()
            else -> LocalFragment()
        }
        supportFragmentManager.beginTransaction().replace(R.id.tab_content, new).commitNow()
        updateHeader()
    }
    private fun showEntry(entry: StreamEntry) {
        if (nav.selectedItemId != R.id.tab_home) nav.selectedItemId = R.id.tab_home
        else if (supportFragmentManager.backStackEntryCount > 0) switchTab(R.id.tab_home)
        (supportFragmentManager.findFragmentById(R.id.tab_content) as? HomeFragment)?.fill(entry)
        store.mutate { it.copy(home = entry) }
    }
    fun playFromHome(entry: StreamEntry) {
        if (!isOrdinaryEntry(entry)) return
        showEntry(entry)
        playEntries(listOf(entry))
    }
    fun playEntries(entries: List<StreamEntry>, startIndex: Int = 0, shuffle: Boolean = false,
        repeatMode: Int = 0, offerResume: Boolean = true) {
        if (resumePrompt != null || SystemClock.elapsedRealtime() < launchPendingUntil || isFinishing) return
        val item = entries.getOrNull(startIndex) ?: return
        if (entries.any { !isOrdinaryEntry(it) }) {
            Toast.makeText(this, "Invalid media URL", Toast.LENGTH_SHORT).show()
            return
        }
        val current = store.state.value
        val pos = current.history.firstOrNull { it.entry.url == item.url }?.positionMs ?: 0L
        val launch: (Long) -> Unit = launch@ { whenMs ->
            if (SystemClock.elapsedRealtime() < launchPendingUntil || isFinishing) return@launch
            // One video launch during the transition; resume prompts use a separate guard.
            launchPendingUntil = SystemClock.elapsedRealtime() + 1400L
            startActivity(PlayerActivity.intent(this, entries, startIndex, whenMs, shuffle, repeatMode))
        }
        when {
            !offerResume || pos < 2000L || current.settings.resumeMode == "never" -> launch(0L)
            current.settings.resumeMode == "always" -> launch(pos)
            else -> {
                val prompt = MaterialAlertDialogBuilder(this).setTitle(item.displayTitle())
                    .setPositiveButton("Resume from ${clock(pos)}") { _, _ -> launch(pos) }
                    .setNegativeButton("Start over") { _, _ -> launch(0L) }
                    .create()
                resumePrompt = prompt
                prompt.setOnDismissListener { if (resumePrompt === prompt) resumePrompt = null }
                prompt.show()
            }
        }
    }

    fun addToPlaylist(entries: List<StreamEntry>) {
        if (entries.isEmpty() || entries.any { !isOrdinaryEntry(it) }) return
        val lists = store.state.value.playlists
        if (lists.isEmpty()) { createListWith(entries); return }
        MaterialAlertDialogBuilder(this).setTitle("Add to playlist")
            .setItems((lists.map { it.name } + "New playlist").toTypedArray()) { _, which ->
                if (which == lists.size) createListWith(entries)
                else store.mutate { s ->
                    s.copy(playlists = s.playlists.map { p ->
                        if (p.id == lists[which].id) p.copy(items = p.items + entries.map { it.copy(id = java.util.UUID.randomUUID().toString()) }) else p
                    })
                }
            }.show()
    }
    private fun createListWith(entries: List<StreamEntry>) {
        val edit = android.widget.EditText(this).apply { hint = "Playlist name"; isSingleLine = true }
        MaterialAlertDialogBuilder(this).setTitle("New playlist").setView(edit)
            .setNegativeButton("Cancel", null).setPositiveButton("Save") { _, _ ->
                val name = edit.text.toString().trim()
                if (name.isNotEmpty()) store.mutate { it.copy(playlists = it.playlists + StreamPlaylist(name = name, items = entries.map { e -> e.copy(id = java.util.UUID.randomUUID().toString()) })) }
            }.show()
    }
    private fun isOrdinaryEntry(entry: StreamEntry): Boolean =
        validStreamUrl(entry.url) && !entry.referencesVault(this)

    private fun clock(ms: Long): String = String.format(Locale.US, "%02d:%02d", ms / 60_000, ms / 1000 % 60)
}
