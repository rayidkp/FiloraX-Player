package com.example.streamplayer

import android.content.Context
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.InputType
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
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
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
    internal val toolbarTitle: String? get() = section?.label

    internal fun goBackWithinSettings(): Boolean {
        if (section == null) return false
        navigate(null, landingY)
        return true
    }

    private var landingY = 0
    private var scroll: NestedScrollView? = null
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
            StreamStore.get(ctx).mutate { it.copy(settings = imported.settings, playlists = imported.playlists) }
        }
    }

    private val pickExcludedFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // MediaStore keys are paths relative to a storage volume. Do not retain SAF access.
            val path = runCatching { DocumentsContract.getTreeDocumentId(uri) }
                .getOrNull()
                ?.takeIf { uri.authority == "com.android.externalstorage.documents" && ':' in it }
                ?.substringAfter(':')
                ?.trim('/')
                .orEmpty()
            if (path.isEmpty()) {
                Toast.makeText(requireContext(), "Choose a folder in device storage", Toast.LENGTH_SHORT).show()
            } else {
                update { settings ->
                    if (settings.localExcludedFolders.any { it.equals(path, ignoreCase = true) }) settings
                    else settings.copy(localExcludedFolders = settings.localExcludedFolders + path)
                }
            }
        }
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        super.onViewCreated(view, state)
        section = state?.getString(SECTION)?.let { saved -> SettingsSection.entries.firstOrNull { it.name == saved } }
        landingY = state?.getInt(LANDING_Y) ?: 0
        scroll = view.findViewById(R.id.settings_scroll)
        cards = SettingsCards(view.findViewById(R.id.settings_cards))
        back = object : OnBackPressedCallback(section != null) {
            override fun handleOnBackPressed() = navigate(null, landingY)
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
        outState.putInt(LANDING_Y, landingY)
        outState.putInt(SCROLL_Y, scroll?.scrollY ?: 0)
    }

    override fun onDestroyView() {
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
        else ui.section(category, ::select, ::toggle)
        (activity as? MainActivity)?.updateSettingsToolbar()
        ui.update(store.state.value.settings, ::toggle)
        scroll?.let { view -> view.post { if (scroll === view) view.scrollTo(0, y) } }
    }

    private fun navigate(next: SettingsSection?, y: Int) {
        if (section == null && next != null) landingY = scroll?.scrollY ?: 0
        section = next
        back?.isEnabled = next != null
        render(y)
    }

    private fun toggle(preference: SettingsPreference, enabled: Boolean) = update { old ->
        when (preference) {
            SettingsPreference.HIGH_CONTRAST -> old.copy(highContrastDark = enabled)
            SettingsPreference.AUTOPLAY -> old.copy(autoplayNext = enabled)
            SettingsPreference.MATERIAL_CONTROLS -> old.copy(materialYouControls = enabled)
            SettingsPreference.AUTO_PIP -> old.copy(autoPip = enabled)
            SettingsPreference.REMEMBER_BRIGHTNESS -> old.copy(rememberBrightness = enabled)
            SettingsPreference.REMEMBER_SELECTIONS -> old.copy(rememberTracks = enabled)
            SettingsPreference.AUDIO_FOCUS -> old.copy(requireAudioFocus = enabled)
            SettingsPreference.PAUSE_DISCONNECT -> old.copy(pauseOnDisconnect = enabled)
            SettingsPreference.HEADSET_PANEL -> old.copy(systemVolumePanelOnHeadset = enabled)
            SettingsPreference.VOLUME_BOOST -> old.copy(volumeBoostEnabled = enabled)
            SettingsPreference.CAPTION_SYSTEM -> old.copy(subtitlePreferences = old.subtitlePreferences.copy(useSystemStyle = enabled))
            SettingsPreference.SUBTITLE_BOLD -> old.copy(subtitlePreferences = old.subtitlePreferences.copy(bold = enabled))
            SettingsPreference.SUBTITLE_BACKGROUND -> old.copy(subtitlePreferences = old.subtitlePreferences.copy(background = enabled))
            SettingsPreference.SUBTITLE_EMBEDDED -> old.copy(subtitlePreferences = old.subtitlePreferences.copy(embeddedStyles = enabled))
            SettingsPreference.LAST_PLAYED -> old.copy(localLastPlayed = enabled)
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
            SettingsPreference.PLAYER_INTERFACE, SettingsPreference.GESTURES -> showPlayerInteraction(
                requireContext(), preference == SettingsPreference.GESTURES, current, ::update,
            )
            SettingsPreference.CONTROLLER_TIMEOUT -> editPlayerNumber(
                requireContext(), "Controller timeout (0 = Off)", current.controllerTimeoutSeconds, 0, 600,
            ) { value -> update { it.copy(controllerTimeoutSeconds = value) } }
            SettingsPreference.DEFAULT_SPEED -> sliderSetting(
                preference, current.defaultPlaybackSpeed, 0.25f, 2f, 0.05f, 1f,
                { "%.2f×".format(java.util.Locale.getDefault(), it) },
            ) { value -> update { it.copy(defaultPlaybackSpeed = value) } }
            SettingsPreference.RESUME -> {
                val keys = arrayOf("ask", "always", "never")
                choice(preference, arrayOf("Ask", "Always", "Never"), keys.indexOf(current.resumeMode)) { index ->
                    update { it.copy(resumeMode = keys[index], resumePlayback = index != 2) }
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
            SettingsPreference.NEW_MEDIA -> sliderSetting(
                preference, current.localNewMediaDays.toFloat(), 0f, 30f, 1f, 0f,
                { when (val days = it.roundToInt()) { 0 -> "Off"; 1 -> "1 day"; else -> "$days days" } },
            ) { value -> update { it.copy(localNewMediaDays = value.roundToInt()) } }
            SettingsPreference.WATCH_HISTORY -> setWatchHistory(!current.localWatchHistory)
            SettingsPreference.THUMBNAILS -> choice(
                preference, arrayOf("Off", "First frame", "Frame at position", "Smart"),
                if (!current.localGenerateThumbnails) 0 else when (current.localThumbnailMode) {
                    "first" -> 1; "hybrid" -> 3; else -> 2
                },
            ) { index ->
                if (index >= 2) {
                    val mode = if (index == 3) "hybrid" else "position"
                    view?.post {
                        if (isAdded && view != null) showThumbnailPosition(current.localThumbnailPositionPercent, mode)
                    }
                } else {
                    update { it.copy(localGenerateThumbnails = index != 0,
                        localThumbnailMode = if (index == 1) "first" else it.localThumbnailMode) }
                }
            }
            SettingsPreference.USER_AGENT -> choice(preference, agentOptions, agentOptions.indexOf(current.defaultUserAgent)) { index ->
                update { it.copy(defaultUserAgent = agentOptions[index]) }
            }
            SettingsPreference.CUSTOM_AGENT -> textSetting(preference, current.customUserAgent) { value ->
                update { it.copy(customUserAgent = value) }
            }
            SettingsPreference.BUFFER -> numberSetting(preference, current.bufferMs, 5..120) { value ->
                update { it.copy(bufferMs = value) }
            }
            SettingsPreference.TIMEOUT -> numberSetting(preference, current.timeoutMs, 3..90) { value ->
                update { it.copy(timeoutMs = value) }
            }
            SettingsPreference.DECODER -> {
                val keys = arrayOf("auto", "hardware", "software")
                choice(preference, arrayOf("Auto", "Hardware", "Software"), keys.indexOf(current.decoder)) { index ->
                    update { it.copy(decoder = keys[index]) }
                }
            }
            SettingsPreference.SUBTITLE_LANGUAGE ->
                showTrackLanguageChoice(requireContext(), preference.label, current.subtitleLanguage) { value ->
                    update { it.copy(subtitleLanguage = value) }
                }
            SettingsPreference.AUDIO_LANGUAGE ->
                showTrackLanguageChoice(requireContext(), preference.label, current.audioLanguage) { value ->
                    update { it.copy(audioLanguage = value) }
                }
            SettingsPreference.SUBTITLE_ENCODING -> {
                val options = SubtitlePreferences.encodings.entries.toList()
                choice(preference, options.map { it.value }.toTypedArray(),
                    options.indexOfFirst { it.key == current.subtitlePreferences.encoding }) { index ->
                    editSubtitles { it.copy(encoding = options[index].key) }
                }
            }
            SettingsPreference.SUBTITLE_FONT -> {
                val options = SubtitlePreferences.fonts.entries.toList()
                choice(preference, options.map { it.value }.toTypedArray(),
                    options.indexOfFirst { it.key == current.subtitlePreferences.font }) { index ->
                    editSubtitles { it.copy(font = options[index].key) }
                }
            }
            SettingsPreference.SUBTITLE_SIZE -> sliderSetting(
                preference, current.subtitlePreferences.sizeSp.toFloat(), 10f, 60f, 1f,
                SubtitlePreferences().sizeSp.toFloat(), { "${it.roundToInt()} sp" },
            ) { value -> editSubtitles { it.copy(sizeSp = value.roundToInt()) } }
            SettingsPreference.SUBTITLE_POSITION -> sliderSetting(
                preference, current.subtitlePreferences.verticalPercent.toFloat(),
                SubtitlePreferences.MIN_HEIGHT_PERCENT.toFloat(), SubtitlePreferences.MAX_HEIGHT_PERCENT.toFloat(),
                1f, 0f, { if (it == 0f) "Default" else "${it.roundToInt()}% higher" },
            ) { value -> editSubtitles { it.copy(verticalPercent = value.roundToInt()) } }
            SettingsPreference.SUBTITLE_POSITION_RESET -> editSubtitles { it.copy(verticalPercent = 0) }
            SettingsPreference.HISTORY -> MaterialAlertDialogBuilder(requireContext()).setTitle("Clear history?")
                .setNegativeButton("Cancel", null).setPositiveButton("Clear") { _, _ ->
                    store.mutate { it.copy(history = emptyList()) }
                }.show()
            SettingsPreference.CLEAR_THUMBNAILS -> MaterialAlertDialogBuilder(requireContext())
                .setTitle("Clear thumbnail cache?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear") { _, _ ->
                    LocalThumbnailCache.clear()
                    Toast.makeText(requireContext(), "Thumbnail cache cleared", Toast.LENGTH_SHORT).show()
                }.show()
            SettingsPreference.RESET_SETTINGS -> MaterialAlertDialogBuilder(requireContext())
                .setTitle("Reset settings?")
                .setMessage("This restores default preferences. Playlists, watch history and media files stay unchanged.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Reset") { _, _ -> update { AppSettings() } }
                .show()
            SettingsPreference.EXPORT -> exportBackup.launch("FiloraX-Player-backup.json")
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
            update { it.copy(localWatchHistory = true) }
            return
        }
        MaterialAlertDialogBuilder(requireContext()).setTitle("Turn off watch history?")
            .setMessage("This clears watched items and saved playback positions, and stops recording them.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Turn off") { _, _ ->
                store.mutate { it.copy(settings = it.settings.copy(localWatchHistory = false), history = emptyList()) }
            }.show()
    }

    private fun showThumbnailPosition(current: Int, mode: String) {
        sliderSetting(SettingsPreference.THUMBNAIL_POSITION, current.toFloat(), 1f, 99f, 1f, 25f,
            { "${it.roundToInt()}%" }) { value ->
            update { it.copy(localGenerateThumbnails = true, localThumbnailMode = mode,
                localThumbnailPositionPercent = value.roundToInt()) }
        }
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

    private fun textSetting(
        preference: SettingsPreference,
        initial: String,
        hint: String = preference.label,
        range: IntRange? = null,
        apply: (String) -> Unit,
    ) {
        val context = requireContext()
        val inset = (24 * resources.displayMetrics.density).roundToInt()
        val wrapper = LinearLayout(context).apply {
            setPaddingRelative(inset, 0, inset, 0)
        }
        val field = TextInputLayout(context).apply {
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            this.hint = hint
        }
        val input = TextInputEditText(field.context).apply {
            inputType = if (range == null) InputType.TYPE_CLASS_TEXT else InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            setText(initial)
            selectAll()
        }
        // TextInputLayout transfers these params to its internal frame in a LinearLayout.
        field.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        wrapper.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        MaterialAlertDialogBuilder(context)
            .setTitle(preference.label)
            .setView(wrapper)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .show().also { dialog ->
                dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                    val value = input.text?.toString()?.trim().orEmpty()
                    if (range != null && value.toIntOrNull()?.let { it in range } != true) {
                        field.error = "${range.first}–${range.last} seconds"
                    } else {
                        apply(value)
                        dialog.dismiss()
                    }
                }
            }
    }

    private fun numberSetting(preference: SettingsPreference, value: Int, range: IntRange, apply: (Int) -> Unit) {
        textSetting(preference, (value / 1000).toString(), "Seconds", range) { apply(it.toInt() * 1000) }
    }

    private fun fileOperation(block: (Context) -> Unit) {
        val context = requireContext().applicationContext
        lifecycleScope.launch {
            val success = withContext(Dispatchers.IO) { runCatching { block(context) }.isSuccess }
            Toast.makeText(context, if (success) "Done" else "Backup could not be processed", Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        const val SECTION = "settings.section"
        const val LANDING_Y = "settings.landingY"
        const val SCROLL_Y = "settings.scrollY"
    }
}
