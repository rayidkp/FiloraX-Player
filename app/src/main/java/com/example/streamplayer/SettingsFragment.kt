package com.example.streamplayer

import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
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
        else ui.section(category, { navigate(null, landingY) }, ::select, ::toggle)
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
            SettingsPreference.AUTOPLAY -> old.copy(autoplayNext = enabled)
            SettingsPreference.RESUME -> old.copy(resumePlayback = enabled)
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
            SettingsPreference.SUBTITLE_LANGUAGE -> textSetting(preference, current.subtitleLanguage, hint = "ISO code") { value ->
                update { it.copy(subtitleLanguage = value) }
            }
            SettingsPreference.AUDIO_LANGUAGE -> textSetting(preference, current.audioLanguage, hint = "ISO code") { value ->
                update { it.copy(audioLanguage = value) }
            }
            SettingsPreference.HISTORY -> MaterialAlertDialogBuilder(requireContext()).setTitle("Clear history?")
                .setNegativeButton("Cancel", null).setPositiveButton("Clear") { _, _ ->
                    store.mutate { it.copy(history = emptyList()) }
                }.show()
            SettingsPreference.EXPORT -> exportBackup.launch("FiloraX-Player-backup.json")
            SettingsPreference.IMPORT -> MaterialAlertDialogBuilder(requireContext()).setTitle("Replace settings and playlists?")
                .setNegativeButton("Cancel", null).setPositiveButton("Import") { _, _ ->
                    importBackup.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                }.show()
            else -> Unit
        }
    }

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
