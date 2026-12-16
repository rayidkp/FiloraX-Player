package com.example.streamplayer

import android.content.Intent
import android.net.Uri
import android.view.View
import androidx.core.view.isVisible
import android.os.Bundle
import android.os.SystemClock
import android.app.Dialog
import android.widget.Toast
import androidx.core.view.WindowCompat
import com.google.android.material.color.MaterialColors
import com.google.android.material.R as MaterialR
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Locale

private const val STATE_INCOMING_HANDLED = "external_media_handled"
internal val agentOptions = arrayOf("Default", "Chrome Android", "Chrome Desktop", "VLC", "Custom")
internal fun validStreamUrl(value: String): Boolean {
    val raw = value.substringAfter(':', "")
    if (raw.isBlank()) return false
    return when (value.substringBefore(':').lowercase(Locale.US)) {
        "http", "https" -> Uri.parse(value).let { !it.host.isNullOrBlank() && it.userInfo == null }
        "rtsp" -> isPlainNetworkTransportUri(value, "rtsp")
        "rtmp" -> BuildConfig.RTMP_QA && isPlainNetworkTransportUri(value, "rtmp")
        "content", "file" -> true
        else -> false
    }
}

class MainActivity : AppCompatActivity() {
    internal val store by lazy { StreamStore.get(this) }
    private lateinit var nav: BottomNavigationView
    private var selectedTab = R.id.tab_local
    private var resumePrompt: Dialog? = null
    private var launchPendingUntil = 0L
    private var preparingPlayback: Job? = null
    private var pausedForLaunch = false
    private lateinit var appliedAppearance: AppearanceSnapshot
    private var appearanceRelaunchRequested = false
    override fun onCreate(savedInstanceState: Bundle?) {
        // A restored task from an earlier version may still reference the removed Samples screen.
        supportFragmentManager.fragmentFactory = object : FragmentFactory() {
            override fun instantiate(classLoader: ClassLoader, className: String): Fragment =
                if (className == "com.example.streamplayer.SamplesFragment") LocalFragment()
                else super.instantiate(classLoader, className)
        }
        appliedAppearance = AppearanceSnapshot.from(store.state.value.settings)
        delegate.localNightMode = appliedAppearance.nightMode
        super.onCreate(savedInstanceState)
        StreamPalette.apply(this, appliedAppearance.palette)
        setContentView(R.layout.activity_shell)
        nav = findViewById(R.id.bottom_nav)
        StreamPalette.applyChrome(this, nav)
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
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                store.state.map { AppearanceSnapshot.from(it.settings) }.distinctUntilChanged().collect {
                    if (it != appliedAppearance && !appearanceRelaunchRequested &&
                        !isFinishing && !isDestroyed && !isChangingConfigurations
                    ) {
                        // Apply both resources together on the next Activity. Mixing global mode,
                        // local mode and a separately posted palette recreation can queue duplicates.
                        appearanceRelaunchRequested = true
                        recreate()
                    }
                }
            }
        }
        incomingHandled = savedInstanceState?.getBoolean(STATE_INCOMING_HANDLED) ?: false
        if (!incomingHandled) handleIncoming(intent)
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
        incomingHandled = false
        handleIncoming(intent)
    }
    private var incomingVersion = 0L
    private var incomingHandled = false

    private fun handleIncoming(intent: Intent?) {
        if (intent == null) return
        val uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> (
                androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: intent.clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.uri
                    ?: intent.data
                )?.takeIf { it.scheme == "content" || it.scheme == "file" }
                    ?: intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.let(Uri::parse)
            else -> null
        } ?: return
        val url = uri.toString()
        if (!validStreamUrl(url) || PrivateVault.isVaultUri(this, uri)) return
        val local = uri.scheme == "content" || uri.scheme == "file"
        val grant = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        if (uri.scheme == "content" && intent.flags and grant == grant) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        val version = ++incomingVersion
        lifecycleScope.launch {
            store.ready.first { it }
            // Launch "Open with" or a shared local video as a local request, without depending on
            // Network form navigation. The controller resolves provider names off the UI thread.
            lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
            if (version == incomingVersion && !isFinishing && !isDestroyed &&
                !appearanceRelaunchRequested && appliedAppearance == AppearanceSnapshot.from(store.state.value.settings)
            ) {
                if (local) {
                    playEntries(
                        listOf(StreamEntry(url = url, title = PlaybackFilename.fallback(uri).orEmpty())),
                        launchGuard = {
                            version == incomingVersion && !appearanceRelaunchRequested &&
                                appliedAppearance == AppearanceSnapshot.from(store.state.value.settings)
                        },
                        onStarted = { incomingHandled = true },
                    )
                } else {
                    showEntry(StreamEntry(url = url))
                    incomingHandled = true
                }
            }
        }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_INCOMING_HANDLED, incomingHandled)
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
        val localSelecting = (overlay as? LocalFragment)?.isSelectingLibrary == true
        val label = when {
            settings -> (overlay as SettingsFragment).toolbarTitle ?: getString(R.string.tab_settings)
            locked -> "Locked folder"
            overlay is LocalFragment -> openFolder ?: getString(R.string.library_title)
            else -> nav.menu.findItem(selectedTab).title
        }
        findViewById<android.widget.TextView>(R.id.screen_title).text = label
        findViewById<View>(R.id.toolbar_row).isVisible = !localSelecting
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
        findViewById<View>(R.id.library_play).isVisible = home && openFolder == null && !localSelecting
        findViewById<View>(R.id.tab_dock_container).apply {
            isVisible = !settings && !locked && openFolder == null && !localSelecting
            val surface = MaterialColors.getColor(this,
                if (home) MaterialR.attr.colorSurfaceContainerLowest else MaterialR.attr.colorSurface)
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
        supportFragmentManager.beginTransaction().apply {
            if (SettingsPageMotion.enabled()) setCustomAnimations(
                R.anim.settings_enter, R.anim.settings_exit,
                R.anim.settings_pop_enter, R.anim.settings_pop_exit,
            )
            replace(R.id.tab_content, SettingsFragment())
            addToBackStack("settings")
            commit()
        }
    }

    internal fun openLockedFolder() {
        if (selectedTab != R.id.tab_history || supportFragmentManager.isStateSaved ||
            supportFragmentManager.backStackEntryCount > 0) return
        if (!PrivateVault.hasLegacyMedia(this)) {
            startActivity(Intent(this, NextVaultActivity::class.java))
        } else {
            MaterialAlertDialogBuilder(this)
                .setTitle("Locked folder")
                .setItems(arrayOf("Next Player vault", "Previous Locked Folder")) { _, which ->
                    if (which == 0) startActivity(Intent(this, NextVaultActivity::class.java))
                    else if (!supportFragmentManager.isStateSaved && supportFragmentManager.backStackEntryCount == 0) {
                        supportFragmentManager.beginTransaction().replace(R.id.tab_content, LockedFolderFragment())
                            .addToBackStack("locked_folder").commit()
                    }
                }.show()
        }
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
        val local = Uri.parse(entry.url).scheme?.lowercase(Locale.US) in setOf("content", "file")
        // Saved network history reopens the stream controls, but no cookies or DRM credentials are saved.
        playEntries(listOf(entry), fromNetworkTab = !local)
    }
    internal fun playEntries(entries: List<StreamEntry>, startIndex: Int = 0, shuffle: Boolean = false,
        repeatMode: Int = 0, offerResume: Boolean = true, fromNetworkTab: Boolean = false, explicitQueue: Boolean = false,
        launchGuard: () -> Boolean = { true }, onStarted: () -> Unit = {},
        networkOptions: NetworkPlaybackOptions? = null,
    ) {
        if (resumePrompt != null || preparingPlayback?.isActive == true || SystemClock.elapsedRealtime() < launchPendingUntil || isFinishing) return
        val item = entries.getOrNull(startIndex) ?: return
        if (fromNetworkTab) networkOptions?.validationError(item.url)?.let { reason ->
            Toast.makeText(this, reason, Toast.LENGTH_SHORT).show()
            return
        }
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
            preparingPlayback = lifecycleScope.launch {
                val request = nextPlayerIntent(entries, startIndex, whenMs, shuffle, repeatMode, explicitQueue, fromNetworkTab, networkOptions)
                lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
                if (!isFinishing && !isDestroyed && launchGuard()) {
                    startActivity(request)
                    onStarted()
                }
            }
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
