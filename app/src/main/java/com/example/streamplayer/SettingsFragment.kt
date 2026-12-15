package com.example.streamplayer

import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.ListFragment
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsFragment : ListFragment() {
    private val store get() = StreamStore.get(requireContext())
    private val labels = arrayOf("Theme", "Default UserAgent", "Custom UserAgent", "Buffer size",
        "Network timeout", "Decoder", "Autoplay next", "Resume playback", "Background play",
        "Subtitle language", "Audio language", "Clear history", "Export backup", "Import backup")
    private val export = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) fileOperation {
            val output = it.contentResolver.openOutputStream(uri) ?: error("Cannot open output")
            output.bufferedWriter().use { out -> out.write(StreamJson.backup(StreamStore.get(it).state.value).toString(2)) }
        }
    }
    private val import = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) fileOperation { ctx ->
            val input = ctx.contentResolver.openInputStream(uri) ?: error("Cannot open backup")
            val raw = input.bufferedReader().use { reader ->
                val buffer = CharArray(8192)
                val result = StringBuilder()
                var n = reader.read(buffer)
                while (n >= 0) {
                    result.append(buffer, 0, n)
                    require(result.length <= 5_000_000)
                    n = reader.read(buffer)
                }
                result.toString()
            }
            val backup = JSONObject(raw)
            StreamJson.restoreBackup(backup, LibraryState())
            StreamStore.get(ctx).mutate { StreamJson.restoreBackup(backup, it) }
        }
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        super.onViewCreated(view, state)
        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                store.state.map { it.settings }.distinctUntilChanged().collect { a ->
                    val settings = listOf(a.theme.replaceFirstChar { c -> c.uppercase() }, a.defaultUserAgent, a.customUserAgent,
                        "${a.bufferMs / 1000} s", "${a.timeoutMs / 1000} s", a.decoder.replaceFirstChar { c -> c.uppercase() },
                        onOff(a.autoplayNext), onOff(a.resumePlayback), onOff(a.backgroundPlay),
                        a.subtitleLanguage, a.audioLanguage)
                    listAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1,
                        labels.mapIndexed { i, label -> settings.getOrNull(i)?.takeIf(String::isNotBlank)?.let { v -> "$label · $v" } ?: label })
                }
            }
        }
    }
    override fun onListItemClick(l: ListView, v: View, position: Int, id: Long) {
        val s = store.state.value.settings
        when (position) {
            0 -> choice(0, arrayOf("Dark","Light","System"), arrayOf("dark","light","system").indexOf(s.theme)) { i ->
                update { it.copy(theme = arrayOf("dark","light","system")[i]) }
            }
            1 -> choice(1, agentOptions, agentOptions.indexOf(s.defaultUserAgent)) { i ->
                update { it.copy(defaultUserAgent = agentOptions[i]) }
            }
            2 -> textSetting(2, s.customUserAgent) { value -> update { it.copy(customUserAgent = value) } }
            3 -> numberSetting(3, s.bufferMs, 5..120) { n -> update { it.copy(bufferMs = n) } }
            4 -> numberSetting(4, s.timeoutMs, 3..90) { n -> update { it.copy(timeoutMs = n) } }
            5 -> choice(5, arrayOf("Auto","Hardware","Software"), arrayOf("auto","hardware","software").indexOf(s.decoder)) { i ->
                update { it.copy(decoder = arrayOf("auto","hardware","software")[i]) }
            }
            6 -> update { it.copy(autoplayNext = !it.autoplayNext) }
            7 -> update { it.copy(resumePlayback = !it.resumePlayback) }
            8 -> update { it.copy(backgroundPlay = !it.backgroundPlay) }
            9 -> textSetting(9, s.subtitleLanguage) { value -> update { it.copy(subtitleLanguage = value) } }
            10 -> textSetting(10, s.audioLanguage) { value -> update { it.copy(audioLanguage = value) } }
            11 -> MaterialAlertDialogBuilder(requireContext()).setTitle("Clear history?")
                .setNegativeButton("Cancel", null).setPositiveButton("Clear") { _, _ ->
                    store.mutate { it.copy(history = emptyList()) }
                }.show()
            12 -> export.launch("StreamPlayer-backup.json")
            13 -> MaterialAlertDialogBuilder(requireContext()).setTitle("Replace settings and playlists?")
                .setNegativeButton("Cancel", null).setPositiveButton("Import") { _, _ ->
                    import.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                }.show()
        }
    }
    private fun onOff(value: Boolean) = if (value) "On" else "Off"
    private fun update(change: (AppSettings) -> AppSettings) = store.mutate { it.copy(settings = change(it.settings)) }
    private fun choice(i: Int, values: Array<String>, selected: Int, onSelect: (Int) -> Unit) {
        MaterialAlertDialogBuilder(requireContext()).setTitle(labels[i]).setSingleChoiceItems(values, selected) { d, n ->
            onSelect(n); d.dismiss()
        }.setNegativeButton("Cancel", null).show()
    }
    private fun textSetting(i: Int, initial: String, numeric: Boolean = false, onSave: (String) -> Unit) {
        val edit = android.widget.EditText(requireContext()).apply {
            setText(initial); isSingleLine = true
            if (numeric) inputType = android.text.InputType.TYPE_CLASS_NUMBER
            if (i == 9 || i == 10) hint = "ISO code"
        }
        MaterialAlertDialogBuilder(requireContext()).setTitle(labels[i] + if (numeric) " (seconds)" else "")
            .setView(edit).setNegativeButton("Cancel", null).setPositiveButton("Save") { _, _ ->
                onSave(edit.text.toString().trim())
            }.show()
    }
    private fun numberSetting(i: Int, value: Int, range: IntRange, apply: (Int) -> Unit) {
        textSetting(i, (value / 1000).toString(), numeric = true) { text ->
            val n = text.toIntOrNull()
            if (n == null || n !in range) Toast.makeText(requireContext(), "${range.first}–${range.last} seconds", Toast.LENGTH_SHORT).show()
            else apply(n * 1000)
        }
    }
    private fun fileOperation(block: (android.content.Context) -> Unit) {
        val context = requireContext().applicationContext
        lifecycleScope.launch {
            val success = withContext(Dispatchers.IO) { runCatching { block(context) }.isSuccess }
            Toast.makeText(context, if (success) "Done" else "Backup could not be processed", Toast.LENGTH_SHORT).show()
        }
    }
}
