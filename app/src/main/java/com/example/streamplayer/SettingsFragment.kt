package com.example.streamplayer

import android.content.Context
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import android.widget.TextView
import com.google.android.material.slider.Slider
import com.google.android.material.color.MaterialColors
import com.google.android.material.R as MaterialR
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import coil3.SingletonImageLoader
import dev.anilbeesetti.nextplayer.core.media.extensions.clearAllCache
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.roundToInt

class SettingsFragment : Fragment(R.layout.fragment_settings_cards) {
    private val store get() = StreamStore.get(requireContext())
    private var section: SettingsSection? = null
    private var gesturesPage = false
    internal val toolbarTitle: String? get() = if (gesturesPage) "Gestures" else section?.label

    internal fun goBackWithinSettings(): Boolean {
        if (section == null) return false
        if (gesturesPage) openGestures(false) else navigate(null, landingY)
        return true
    }

    private var landingY = 0
    private var scroll: NestedScrollView? = null
    private var pageMotion: SettingsPageMotion? = null
    private var cards: SettingsCards? = null
    private var back: OnBackPressedCallback? = null

    private val exportBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) fileOperation { ctx ->
            val output = ctx.contentResolver.openOutputStream(uri, "wt") ?: error("Cannot open backup")
            output.bufferedWriter().use { writer ->
                writer.write(StreamJson.backup(StreamStore.get(ctx).state.value).toString(2))
            }
        }
    }

    private val importBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) fileOperation { ctx ->
            val input = ctx.contentResolver.openInputStream(uri) ?: error("Cannot open backup")
            val raw = input.bufferedReader().use { reader ->
                val buffer = CharArray(8192)
                val text = StringBuilder()
                while (true) {
                    val read = reader.read(buffer)
                    if (read < 0) break
                    require(text.length + read <= 5_000_000)
                    text.append(buffer, 0, read)
                }
                text.toString()
            }
            val imported = StreamJson.restoreBackup(JSONObject(raw), LibraryState())
            require(imported.playlists.none { list -> list.items.any { it.referencesVault(ctx) } })
            check(StreamStore.get(ctx).mutateAndAwait { it.copy(settings = imported.settings, playlists = imported.playlists) })
        }
    }

    private val pickExcludedFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // Store the selected path and its volume; no persistent tree access is needed.
            val folder = runCatching { DocumentsContract.getTreeDocumentId(uri) }
                .getOrNull()?.takeIf { uri.authority == "com.android.externalstorage.documents" && ':' in it }
                ?.let(LibraryFolderKey::parse)
            if (folder == null) {
                Toast.makeText(requireContext(), "Choose a folder in device storage", Toast.LENGTH_SHORT).show()
            } else {
                update { settings ->
                    val present = settings.localExcludedFolders.any { LibraryFolderKey.parse(it)?.contains(folder) == true }
                    if (present) settings else settings.copy(localExcludedFolders = settings.localExcludedFolders + folder.encoded)
                }
            }
        }
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        super.onViewCreated(view, state)
        section = state?.getString(SECTION)?.let { saved -> SettingsSection.entries.firstOrNull { it.name == saved } }
        gesturesPage = section == SettingsSection.PLAYBACK && state?.getBoolean(GESTURES_PAGE) == true
        landingY = state?.getInt(LANDING_Y) ?: 0
        scroll = view.findViewById(R.id.settings_scroll)
        pageMotion = SettingsPageMotion(view, requireNotNull(scroll))
        cards = SettingsCards(view.findViewById(R.id.settings_cards))
        back = object : OnBackPressedCallback(section != null) {
            override fun handleOnBackPressed() { goBackWithinSettings() }
        }.also { requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, it) }
        render(state?.getInt(SCROLL_Y) ?: 0)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                store.state.map { it.settings }.distinctUntilChanged().collect { settings ->
                    cards?.update(settings, ::toggle)
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SECTION, section?.name)
        outState.putBoolean(GESTURES_PAGE, gesturesPage)
        outState.putInt(LANDING_Y, landingY)
        outState.putInt(SCROLL_Y, scroll?.scrollY ?: 0)
    }

    override fun onDestroyView() {
        pageMotion?.dispose()
        pageMotion = null
        back = null
        cards = null
        scroll = null
        super.onDestroyView()
    }

    private fun render(y: Int) {
        val ui = cards ?: return
        val category = section
        if (category == null) ui.landing { navigate(it, 0) }
        else if (category == SettingsSection.ABOUT) ui.about()
        else if (category == SettingsSection.PLAYBACK) {
            ui.player(playerSettingsContent(requireView(), gesturesPage, ::select, ::toggle, ::update))
        } else ui.section(category, ::select, ::toggle)
        (activity as? MainActivity)?.updateSettingsToolbar()
        ui.update(store.state.value.settings, ::toggle)
        scroll?.let { view -> view.post { if (scroll === view) view.scrollTo(0, y) } }
    }

    private fun navigate(next: SettingsSection?, y: Int) {
        if (section == null && next != null) landingY = scroll?.scrollY ?: 0
        val update = {
            section = next
            gesturesPage = false
            back?.isEnabled = next != null
            render(y)
        }
        pageMotion?.navigate(forward = next != null, showDestination = update) ?: update()
    }

    private fun openGestures(open: Boolean) {
        val show = {
            gesturesPage = open
            render(0)
        }
        pageMotion?.navigate(forward = open, showDestination = show) ?: show()
    }

    private fun toggle(preference: SettingsPreference, enabled: Boolean) = update { old ->
        when (preference) {
            SettingsPreference.MATERIAL3_CONTROLS -> old.copy(playerInteraction = old.playerInteraction.copy(material3Controls = enabled))
            SettingsPreference.AUTOPLAY -> old.copy(autoplayNext = enabled)
            SettingsPreference.AUTO_PIP -> old.copy(autoPip = enabled)
            SettingsPreference.SEEK_BAR_PREVIEW -> old.copy(playerInteraction = old.playerInteraction.copy(seekBarPreview = enabled))
            SettingsPreference.REMEMBER_SELECTIONS -> old.copy(rememberTracks = enabled)
            SettingsPreference.VOLUME_BOOST -> old.copy(volumeBoostEnabled = enabled)
            SettingsPreference.CAPTION_SYSTEM -> old.copy(subtitlePreferences = old.subtitlePreferences.copy(useSystemStyle = enabled))
            SettingsPreference.SUBTITLE_BACKGROUND -> old.copy(subtitlePreferences = old.subtitlePreferences.copy(background = enabled))
            SettingsPreference.LAST_PLAYED -> old.copy(localLastPlayed = enabled)
            SettingsPreference.THUMBNAILS -> old.copy(localGenerateThumbnails = enabled)
            SettingsPreference.NETWORK_HISTORY -> old.copy(networkWatchHistory = enabled)
            SettingsPreference.BACKGROUND -> old.copy(backgroundPlay = enabled)
            else -> old
        }
    }

    private fun select(preference: SettingsPreference) {
        val current = store.state.value.settings
        when (preference) {
            SettingsPreference.THEME -> {
                val keys = arrayOf("dark", "light", "system")
                choice(preference, arrayOf("Dark", "Light", "System"), keys.indexOf(current.theme)) { index ->
                    update { it.copy(theme = keys[index]) }
                }
            }
            SettingsPreference.PALETTE -> {
                val palettes = playerPaletteLabels.filterKeys { it != "dynamic" || StreamPalette.wallpaperAvailable() }
                val keys = palettes.keys.toList()
                choice(preference, palettes.values.toTypedArray(), keys.indexOf(current.palette)) { index ->
                    update { it.copy(palette = keys[index]) }
                }
            }
            SettingsPreference.PLAYER_SHORTCUTS -> selectPlayerShortcuts(current.hiddenPlayerShortcuts)
            SettingsPreference.GESTURES -> openGestures(true)
            SettingsPreference.DEFAULT_SPEED -> sliderSetting(
                preference, current.defaultPlaybackSpeed, 0.25f, 2f, 0.05f, 1f,
                { "%.2f×".format(java.util.Locale.getDefault(), it) },
            ) { value -> update { it.copy(defaultPlaybackSpeed = value) } }
            SettingsPreference.RESUME -> {
                val keys = arrayOf("ask", "always", "never")
                choice(preference, arrayOf("Ask", "Always", "Never"), keys.indexOf(current.resumeMode)) { index ->
                    update { it.copy(resumeMode = keys[index]) }
                }
            }
            SettingsPreference.ORIENTATION -> {
                val keys = arrayOf("video", "device", "portrait", "landscape")
                choice(preference, arrayOf("Follow video", "Follow device", "Portrait", "Landscape"),
                    keys.indexOf(current.playerOrientation)) { index ->
                    update { it.copy(playerOrientation = keys[index]) }
                }
            }
            SettingsPreference.EXCLUDED_FOLDERS -> manageExcludedFolders(current.localExcludedFolders)
            SettingsPreference.WATCH_HISTORY -> setWatchHistory(!current.localWatchHistory)
            SettingsPreference.SUBTITLE_LANGUAGE ->
                showTrackLanguageChoice(requireContext(), preference.label, current.subtitleLanguage) { value ->
                    update { it.copy(subtitleLanguage = value) }
                }
            SettingsPreference.AUDIO_LANGUAGE ->
                showTrackLanguageChoice(requireContext(), preference.label, current.audioLanguage) { value ->
                    update { it.copy(audioLanguage = value) }
                }
            SettingsPreference.SUBTITLE_SIZE -> sliderSetting(
                preference, current.subtitlePreferences.sizeSp.toFloat(), 10f, 60f, 1f,
                SubtitlePreferences().sizeSp.toFloat(), { "${it.roundToInt()} sp" },
            ) { value -> editSubtitles { it.copy(sizeSp = value.roundToInt()) } }
            SettingsPreference.SUBTITLE_COLOR -> {
                val colors = SubtitlePreferences.colors.entries.toList()
                choice(preference, colors.map { it.value }.toTypedArray(),
                    colors.indexOfFirst { it.key == current.subtitlePreferences.color }) { index ->
                    editSubtitles { it.copy(color = colors[index].key) }
                }
            }
            SettingsPreference.HISTORY -> MaterialAlertDialogBuilder(requireContext()).setTitle("Clear history?")
                .setNegativeButton("Cancel", null).setPositiveButton("Clear") { _, _ ->
                    saveSettings("History cleared") { it.copy(history = emptyList()) }
                }.show()
            SettingsPreference.CLEAR_THUMBNAILS -> MaterialAlertDialogBuilder(requireContext())
                .setTitle("Clear thumbnail cache?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear") { _, _ ->
                    val appContext = requireContext().applicationContext
                    viewLifecycleOwner.lifecycleScope.launch {
                        LocalThumbnailCache.clear()
                        val cleared = runCatching { SingletonImageLoader.get(appContext).clearAllCache() }.isSuccess
                        Toast.makeText(appContext, if (cleared) "Thumbnail cache cleared" else "Could not clear thumbnail cache",
                            Toast.LENGTH_SHORT).show()
                    }
                }.show()
            SettingsPreference.RESET_SETTINGS -> MaterialAlertDialogBuilder(requireContext())
                .setTitle("Reset settings?")
                .setMessage("This restores defaults, including recording watch history and network media, and removes folder exclusions. Existing history, playlists and files stay unchanged.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Reset") { _, _ -> saveSettings("Settings reset") { it.copy(settings = AppSettings()) } }
                .show()
            SettingsPreference.EXPORT -> MaterialAlertDialogBuilder(requireContext()).setTitle("Export backup?")
                .setMessage("Backups contain settings and playlists, including saved stream URLs and compatibility headers. Share only with people you trust.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Export") { _, _ -> exportBackup.launch("FiloraX-Player-backup.json") }
                .show()
            SettingsPreference.IMPORT -> MaterialAlertDialogBuilder(requireContext()).setTitle("Replace settings and playlists?")
                .setNegativeButton("Cancel", null).setPositiveButton("Import") { _, _ ->
                    importBackup.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                }.show()
            else -> Unit
        }
    }

    private fun editSubtitles(change: (SubtitlePreferences) -> SubtitlePreferences) =
        update { it.copy(subtitlePreferences = change(it.subtitlePreferences)) }

    private fun update(change: (AppSettings) -> AppSettings) = store.mutate { it.copy(settings = change(it.settings)) }

    private fun choice(preference: SettingsPreference, values: Array<String>, selected: Int, apply: (Int) -> Unit) {
        MaterialAlertDialogBuilder(requireContext()).setTitle(preference.label)
            .setSingleChoiceItems(values, selected) { dialog, index ->
                apply(index)
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun manageExcludedFolders(excluded: Set<String>) {
        val paths = excluded.sortedWith(String.CASE_INSENSITIVE_ORDER)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(SettingsPreference.EXCLUDED_FOLDERS.label)
            .setPositiveButton("Add folder") { _, _ -> pickExcludedFolder.launch(null) }
            .setNegativeButton("Done", null)
        if (paths.isEmpty()) {
            dialog.setMessage("No folders excluded")
        } else {
            dialog.setItems(paths.toTypedArray()) { _, index ->
                val path = paths[index]
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Include this folder again?")
                    .setMessage(path)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Include") { _, _ ->
                        update { it.copy(localExcludedFolders = it.localExcludedFolders - path) }
                    }
                    .show()
            }
        }
        dialog.show()
    }

    private fun setWatchHistory(enabled: Boolean) {
        if (enabled) {
            saveSettings("Watch history on") { it.copy(settings = it.settings.copy(localWatchHistory = true)) }
            return
        }
        MaterialAlertDialogBuilder(requireContext()).setTitle("Turn off watch history?")
            .setMessage("This clears watched items and saved playback positions, and stops recording them.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Turn off") { _, _ ->
                saveSettings("Watch history off") {
                    it.copy(settings = it.settings.copy(localWatchHistory = false), history = emptyList())
                }
            }.show()
    }

    private fun sliderSetting(
        preference: SettingsPreference, initial: Float, minValue: Float, maxValue: Float,
        step: Float, default: Float, format: (Float) -> String, apply: (Float) -> Unit,
    ) {
        val context = requireContext()
        val inset = (24 * resources.displayMetrics.density).roundToInt()
        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(inset, inset / 2, inset, 0)
        }
        val valueLabel = TextView(context).apply {
            textSize = 18f
            setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurface))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val control = Slider(context).apply {
            contentDescription = preference.label
            // Keep the native slider in the selected palette, including inside its dialog overlay.
            val primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
            val onPrimary = MaterialColors.getColor(this, MaterialR.attr.colorOnPrimary)
            val inactive = MaterialColors.getColor(this, MaterialR.attr.colorSecondaryContainer)
            val onInactive = MaterialColors.getColor(this, MaterialR.attr.colorOnSecondaryContainer)
            fun tint(color: Int) = android.content.res.ColorStateList.valueOf(color)
            trackActiveTintList = tint(primary)
            trackInactiveTintList = tint(inactive)
            thumbTintList = tint(primary)
            haloTintList = tint(primary)
            tickActiveTintList = tint(onPrimary)
            tickInactiveTintList = tint(onInactive)
            valueFrom = minValue
            valueTo = maxValue
            stepSize = step
            val clamped = if (initial.isFinite()) initial.coerceIn(minValue, maxValue) else default
            value = ((clamped - minValue) / step).roundToInt() * step + minValue
            setLabelFormatter { format(it) }
            valueLabel.text = format(value)
            addOnChangeListener { _, newValue, _ -> valueLabel.text = format(newValue) }
        }
        wrapper.addView(valueLabel)
        wrapper.addView(control, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        MaterialAlertDialogBuilder(context).setTitle(preference.label).setView(wrapper)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Reset") { _, _ -> apply(default) }
            .setPositiveButton("Save") { _, _ -> apply(control.value) }
            .show()
    }

    private fun selectPlayerShortcuts(hidden: Set<String>) {
        val options = PlayerChrome.SHORTCUT_IDS.entries.toList()
        val checked = BooleanArray(options.size) { options[it].key !in hidden }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(SettingsPreference.PLAYER_SHORTCUTS.label)
            .setMultiChoiceItems(options.map { it.value }.toTypedArray(), checked) { _, index, value ->
                checked[index] = value
            }
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Reset") { _, _ ->
                update { it.copy(hiddenPlayerShortcuts = defaultHiddenPlayerShortcuts) }
            }
            .setPositiveButton("Save") { _, _ ->
                update { state ->
                    state.copy(hiddenPlayerShortcuts = options.filterIndexed { index, _ -> !checked[index] }
                        .map { it.key }.toSet())
                }
            }
            .show()
    }

    private fun saveSettings(successMessage: String, change: (LibraryState) -> LibraryState) {
        val ctx = requireContext().applicationContext
        CoroutineScope(Dispatchers.Main).launch {
            val success = StreamStore.get(ctx).mutateAndAwait(change)
            Toast.makeText(ctx, if (success) successMessage else "Changes could not be saved", Toast.LENGTH_SHORT).show()
        }
    }

    private fun fileOperation(block: suspend (Context) -> Unit) {
        val context = requireContext().applicationContext
        CoroutineScope(Dispatchers.Main).launch {
            val success = withContext(Dispatchers.IO) { runCatching { block(context) }.isSuccess }
            Toast.makeText(context, if (success) "Done" else "Backup could not be processed", Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        const val SECTION = "settings.section"
        const val GESTURES_PAGE = "settings.gesturesPage"
        const val LANDING_Y = "settings.landingY"
        const val SCROLL_Y = "settings.scrollY"
    }
}
