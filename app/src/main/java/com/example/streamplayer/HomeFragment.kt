package com.example.streamplayer

import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class HomeFragment : Fragment(R.layout.activity_main) {
    private val host get() = requireActivity() as MainActivity
    private lateinit var inputs: List<EditText>
    private lateinit var ua: MaterialAutoCompleteTextView
    private lateinit var customLayout: TextInputLayout
    private var current: StreamEntry? = null
    private var filling = false
    private var touched = false
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        inputs = listOf(R.id.url, R.id.referer, R.id.origin, R.id.custom_ua)
            .map { view.findViewById(it) }
        ua = view.findViewById(R.id.ua)
        customLayout = view.findViewById(R.id.custom_ua_layout)
        ua.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, agentOptions))
        (inputs + ua).forEach { text -> text.doAfterTextChanged { changed() } }
        view.findViewById<TextInputLayout>(R.id.url_layout).setEndIconOnClickListener {
            val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip ?: return@setEndIconOnClickListener
            if (clip.itemCount > 0) inputs[0].setText(clip.getItemAt(0).coerceToText(requireContext()).toString().trim())
        }
        view.findViewById<View>(R.id.home_add).setOnClickListener { withValid { host.addToPlaylist(listOf(it)) } }
        view.findViewById<View>(R.id.play).setOnClickListener { withValid { host.playEntries(listOf(it), fromNetworkTab = true) } }
        viewLifecycleOwner.lifecycleScope.launch {
            host.store.ready.first { it }
            if (!touched && current == null) {
                val state = host.store.state.value
                fill(state.home?.takeUnless(::isLockedEntry) ?: StreamEntry(url = ""))
            }
        }
    }
    fun fill(entry: StreamEntry) {
        current = entry
        if (!::inputs.isInitialized || view == null) return
        filling = true
        listOf(entry.url, entry.referer, entry.origin, entry.customUserAgent)
            .forEachIndexed { i, text -> inputs[i].setText(text) }
        ua.setText(entry.userAgent, false)
        customLayout.visibility = if (entry.userAgent == "Custom") View.VISIBLE else View.GONE
        filling = false
    }
    private fun changed() {
        if (filling) return
        touched = true
        customLayout.visibility = if (ua.text.toString() == "Custom") View.VISIBLE else View.GONE
        val state = gather()
        if (!isLockedEntry(state)) host.store.mutate { it.copy(home = state) }
    }
    private fun gather(): StreamEntry {
        fun field(i: Int) = inputs[i].text.toString().trim()
        val previous = current
        val base = if (previous != null && previous.url == field(0)) previous else StreamEntry(url = field(0))
        return base.copy(url = field(0), referer = field(1), origin = field(2),
            customUserAgent = field(3), userAgent = ua.text.toString().ifBlank { "Default" })
    }
    private fun isLockedEntry(entry: StreamEntry): Boolean =
        entry.referencesVault(requireContext())

    private fun withValid(action: (StreamEntry) -> Unit) {
        val entry = gather()
        if (!validStreamUrl(entry.url) || isLockedEntry(entry)) {
            Toast.makeText(requireContext(), "Enter a valid stream URL", Toast.LENGTH_SHORT).show()
            return
        }
        host.store.mutate { it.copy(home = entry) }
        action(entry)
    }
}
