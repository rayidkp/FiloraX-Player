package com.example.streamplayer

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PlaylistFragment : Fragment(R.layout.fragment_playlists) {
    private val host get() = requireActivity() as MainActivity
    private val store get() = StreamStore.get(requireContext())
    private var selectedId: String? = null
    private var exportId: String? = null
    private var repeatMode = 0
    private var movingId: String? = null
    private var changedOrder = false
    private var chrome: PlaylistChrome? = null
    private var recycler: RecyclerView? = null
    private val rowStyling = object : RecyclerView.OnChildAttachStateChangeListener {
        override fun onChildViewAttachedToWindow(view: View) { chrome?.styleTrack(view) }
        override fun onChildViewDetachedFromWindow(view: View) = Unit
    }
    private lateinit var adapter: MediaLibraryRows<StreamEntry>

    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readImport(uri)
    }
    private val exportM3u = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
        val id = exportId
        exportId = null
        if (uri != null) lists().firstOrNull { it.id == id }?.let { write(uri, PlaylistTransfer.m3u(it)) }
    }
    private val exportJson = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) write(uri, PlaylistTransfer.json(lists()))
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        selectedId = savedInstanceState?.getString("playlist.selected")
        exportId = savedInstanceState?.getString("playlist.export")
        repeatMode = savedInstanceState?.getInt("playlist.repeat")?.coerceIn(0, 2) ?: 0
        val context = requireContext()
        chrome = PlaylistChrome(
            root = view.findViewById(R.id.playlist_sections),
            choose = ::choosePlaylist,
            options = ::showListOptions,
            create = ::createPlaylist,
            importPlaylist = { importFile.launch(arrayOf("*/*")) },
            playAll = { playAll(false) },
            shuffle = { playAll(true) },
            repeat = { anchor ->
                anchor.libraryMenu(
                    "Repeat off" to { selectRepeat(0) },
                    "Repeat one" to { selectRepeat(1) },
                    "Repeat all" to { selectRepeat(2) }
                )
            }
        ).also {
            it.render(null, 0, false)
            it.repeatLabel(repeatLabel(), repeatMode != 0)
        }

        adapter = MediaLibraryRows(
            key = { it.id },
            title = { it.libraryTitle() },
            detail = { it.librarySource() },
            onClick = { _, index ->
                val items = adapter.snapshot()
                if (index in items.indices) host.playEntries(items, index, repeatMode = repeatMode, explicitQueue = true)
            },
            onMenu = { anchor, entry, index -> showItemMenu(anchor, entry, index) }
        )
        recycler = view.findViewById<RecyclerView>(R.id.libraryRows).also { list ->
            list.layoutManager = LinearLayoutManager(context)
            list.addOnChildAttachStateChangeListener(rowStyling)
            list.adapter = adapter
            touchHelper.attachToRecyclerView(list)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                store.ready.first { it }
                store.state.collect { state -> render(state.playlists) }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("playlist.selected", selectedId)
        outState.putString("playlist.export", exportId)
        outState.putInt("playlist.repeat", repeatMode)
    }

    override fun onDestroyView() {
        touchHelper.attachToRecyclerView(null)
        recycler?.removeOnChildAttachStateChangeListener(rowStyling)
        recycler?.adapter = null
        recycler = null
        chrome = null
        movingId = null
        changedOrder = false
        super.onDestroyView()
    }

    private fun lists() = store.state.value.playlists
    private fun current() = lists().firstOrNull { it.id == selectedId }

    private fun render(playlists: List<StreamPlaylist>) {
        val playlist = playlists.firstOrNull { it.id == selectedId } ?: playlists.firstOrNull()
        if (playlist != null) selectedId = playlist.id
        chrome?.render(playlist, playlists.size, ready = true)
        if (movingId == null) adapter.submit(playlist?.items.orEmpty())
    }

    private fun choosePlaylist() {
        val playlists = lists()
        if (playlists.isEmpty()) return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Playlists")
            .setSingleChoiceItems(playlists.map { it.name }.toTypedArray(), playlists.indexOfFirst { it.id == selectedId }) { dialog, index ->
                selectedId = playlists[index].id
                render(lists())
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun createPlaylist() {
        nameDialog("New playlist", "") { name ->
            val playlist = StreamPlaylist(name = name)
            selectedId = playlist.id
            store.mutate { it.copy(playlists = it.playlists + playlist) }
        }
    }

    private fun selectRepeat(mode: Int) {
        repeatMode = mode
        chrome?.repeatLabel(repeatLabel(), mode != 0)
    }

    private fun repeatLabel() = when (repeatMode) {
        1 -> "Repeat: One"
        2 -> "Repeat: All"
        else -> "Repeat: Off"
    }

    private fun playAll(shuffle: Boolean) {
        val items = current()?.items.orEmpty()
        if (items.isNotEmpty()) {
            val index = if (shuffle) items.indices.random() else 0
            host.playEntries(items, index, shuffle = shuffle, repeatMode = repeatMode, explicitQueue = true)
        }
    }

    private fun showListOptions(anchor: View) {
        val playlist = current()
        val options = mutableListOf<Pair<String, () -> Unit>>()
        if (playlist != null) {
            options += "Rename" to { nameDialog("Rename playlist", playlist.name) { name ->
                update(playlist.id) { it.copy(name = name) }
            } }
            options += "Delete" to {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Delete ${playlist.name}?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        store.mutate { it.copy(playlists = it.playlists.filterNot { p -> p.id == playlist.id }) }
                    }
                    .show()
                Unit
            }
            options += "Export M3U" to {
                exportId = playlist.id
                exportM3u.launch("${fileName(playlist.name)}.m3u")
            }
            options += "Export M3U8" to {
                exportId = playlist.id
                exportM3u.launch("${fileName(playlist.name)}.m3u8")
            }
            options += "Export JSON" to { exportJson.launch("FiloraX-Player-playlists.json") }
        }
        anchor.libraryMenu(*options.toTypedArray())
    }

    private fun fileName(name: String) = name.map { c ->
        if (c in listOf('/', 92.toChar(), ':', '*', '?', '"', '<', '>', '|')) '_' else c
    }.joinToString("").ifBlank { "playlist" }

    private fun showItemMenu(anchor: View, entry: StreamEntry, index: Int) {
        val id = selectedId ?: return
        val items = adapter.snapshot()
        anchor.libraryMenu(
            "Play" to { if (index in items.indices) host.playEntries(items, index, repeatMode = repeatMode, explicitQueue = true) },
            "Add to playlist" to { host.addToPlaylist(listOf(entry)) },
            "Rename" to { nameDialog("Rename item", entry.libraryTitle()) { name ->
                update(id) { p -> p.copy(items = p.items.map { if (it.id == entry.id) it.copy(title = name) else it }) }
            } },
            "Remove" to { remove(id, entry.id) }
        )
    }

    private fun nameDialog(title: String, value: String, submit: (String) -> Unit) {
        val context = requireContext()
        val edit = TextInputEditText(context).apply {
            isSingleLine = true
            setText(value)
            selectAll()
        }
        val wrapper = LinearLayout(context).apply {
            val margin = (resources.displayMetrics.density * 24).toInt()
            setPadding(margin, 0, margin, 0)
            addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(wrapper)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .show().also { dialog ->
                dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                    val input = edit.text?.toString()?.trim().orEmpty()
                    if (input.isBlank()) edit.error = "Enter a name"
                    else { submit(input); dialog.dismiss() }
                }
            }
    }

    private fun update(id: String, transform: (StreamPlaylist) -> StreamPlaylist) {
        store.mutate { state ->
            state.copy(playlists = state.playlists.map { if (it.id == id) transform(it) else it })
        }
    }

    private fun remove(playlistId: String, itemId: String) {
        update(playlistId) { p -> p.copy(items = p.items.filterNot { it.id == itemId }) }
    }

    private val touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.UP or ItemTouchHelper.DOWN, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
    ) {
        override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
            super.onSelectedChanged(viewHolder, actionState)
            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                movingId = selectedId
                changedOrder = false
            }
        }

        override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
            val moved = adapter.move(from.bindingAdapterPosition, to.bindingAdapterPosition)
            changedOrder = changedOrder || moved
            return moved
        }

        override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
            super.clearView(recyclerView, viewHolder)
            val id = movingId
            movingId = null
            if (changedOrder && id != null) {
                val order = adapter.snapshot().map { it.id }
                update(id) { playlist ->
                    val byId = playlist.items.associateBy { it.id }
                    val ordered = order.mapNotNull { byId[it] }
                    val existing = ordered.mapTo(hashSetOf()) { it.id }
                    playlist.copy(items = ordered + playlist.items.filterNot { it.id in existing })
                }
            }
            changedOrder = false
        }

        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {
            val id = selectedId ?: return
            val item = adapter.at(holder.bindingAdapterPosition) ?: return
            adapter.submit(adapter.snapshot().filterNot { it.id == item.id })
            remove(id, item.id)
        }
    })

    private fun readImport(uri: Uri) {
        val context = requireContext()
        val resolver = context.contentResolver
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val title = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Imported playlist"
                    val parsed = resolver.openInputStream(uri)?.use { PlaylistTransfer.read(it, title, uri) }
                        ?: error("No document stream")
                    require(parsed.none { list -> list.items.any { it.referencesVault(context) } })
                    if (parsed.any { p -> p.items.any { it.url == uri.toString() } }) {
                        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    parsed
                }
                selectedId = result.first().id
                store.mutate { it.copy(playlists = it.playlists + result) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                Toast.makeText(context, "Could not import playlist", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun write(uri: Uri, data: String) {
        val context = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("No output stream")
                    stream.bufferedWriter(Charsets.UTF_8).use { it.write(data) }
                }
                Toast.makeText(context, "Playlist exported", Toast.LENGTH_SHORT).show()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                Toast.makeText(context, "Could not export playlist", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
