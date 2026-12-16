package com.example.streamplayer

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.IntentSender
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.R as MaterialR
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import dev.anilbeesetti.nextplayer.core.model.ApplicationPreferences
import dev.anilbeesetti.nextplayer.core.model.Folder
import dev.anilbeesetti.nextplayer.core.model.MediaLayoutMode
import dev.anilbeesetti.nextplayer.core.model.Video
import dev.anilbeesetti.nextplayer.core.model.Sort
import java.util.Date
import java.util.Locale

class LocalFragment : Fragment() {
    private data class Row(
        val item: StreamEntry,
        val duration: Long = 0,
        val date: Long = 0,
        val video: Boolean = false,
        val path: String = "",
        val bytes: Long = 0,
        val resolution: String = "",
        val members: List<Row>? = null,
        val folder: String = "",
        val storageFolder: LibraryFolderKey? = null,
    )
    private var query = ""
    private var directory = ""
    private val presentation = mutableStateOf<LocalLibraryPresentation?>(null)
    private var libraryReady = false
    private var visibleRows = emptyList<Row>()
    private var pullRefreshing = false
    internal var completedPullRefreshes = 0
        private set
    private lateinit var location: TextView
    private var files = emptyList<Row>()
    private var heldSettings: AppSettings? = null
    private val store get() = StreamStore.get(requireContext())
    private val host get() = requireActivity() as MainActivity
    private val picked = mutableSetOf<String>()
    private var selecting = false
    private var reload: Job? = null
    private var libraryBack: OnBackPressedCallback? = null
    private lateinit var selectionChrome: LocalSelectionChrome
    internal val isSelectingLibrary: Boolean get() = selecting
    private lateinit var emptyState: LinearLayout
    private lateinit var emptyTitle: TextView
    private lateinit var folderPlay: FloatingActionButton
    private lateinit var accessButton: MaterialButton
    private var loading = true

    private data class PendingRename(val url: String, val name: String)
    private var pendingRename: PendingRename? = null
    private val renameConsent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        val request = pendingRename.also { pendingRename = null }
        if (request != null && it.resultCode == Activity.RESULT_OK) performRename(request, consentGranted = true)
    }

    private val documents = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val resolver = requireContext().contentResolver
        val usable = uris.mapNotNull { uri ->
            try {
                if (resolver.getType(uri)?.startsWith("audio/") == true) return@mapNotNull null
                try {
                    resolver.takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                } catch (_: SecurityException) {
                    resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                StreamEntry(url = uri.toString())
            } catch (_: SecurityException) {
                null
            }
        }
        if (usable.size < uris.size) Toast.makeText(requireContext(), "Some files could not be saved", Toast.LENGTH_SHORT).show()
        store.mutate { s -> s.copy(local = (s.local + usable).distinctBy { it.url }) }
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        query = savedInstanceState?.getString("query").orEmpty()
        directory = savedInstanceState?.getString("directory").orEmpty()
        selecting = savedInstanceState?.getBoolean("localSelecting") ?: false
        picked.addAll(savedInstanceState?.getStringArrayList("localSelection").orEmpty())
        savedInstanceState?.getString("rename.url")?.let { url ->
            savedInstanceState?.getString("rename.name")?.let { name -> pendingRename = PendingRename(url, name) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("query", query)
        outState.putString("directory", directory)
        outState.putBoolean("localSelecting", selecting)
        outState.putStringArrayList("localSelection", ArrayList(picked))
        pendingRename?.let {
            outState.putString("rename.url", it.url)
            outState.putString("rename.name", it.name)
        }
    }

    override fun onCreateView(inflater: android.view.LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val c = requireContext()
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
        }
        val surface = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            clipToOutline = true
            background = GradientDrawable().apply {
                val radius = dp(25).toFloat()
                cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
                setColor(MaterialColors.getColor(box, MaterialR.attr.colorSurfaceContainerLowest))
            }
            setPaddingRelative(dp(16), dp(10), dp(16), 0)
        }
        fun button(label: String, click: (View) -> Unit) = MaterialButton(c, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = label
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(48)
            setPadding(dp(2), 0, dp(2), 0)
            textSize = 13f
            cornerRadius = dp(14)
            strokeWidth = 0
            backgroundTintList = ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
            setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurface))
            setOnClickListener(click)
        }
        selectionChrome = LocalSelectionChrome(c,
            close = ::clearSelection,
            selectAll = ::toggleAll,
            play = { selectedVideos().map { it.item }.takeIf { it.isNotEmpty() }?.let { host.playEntries(it) } },
            add = { selectedVideos().map { it.item }.takeIf { it.isNotEmpty() }?.let { host.addToPlaylist(it) } },
            addToVault = ::addPickedToVault,
            rename = ::showRename,
            share = ::sharePicked,
            details = ::showDetails)
        surface.addView(selectionChrome.top, LinearLayout.LayoutParams(-1, -2))
        location = TextView(c).apply {
            setPaddingRelative(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
            setOnClickListener { backUp() }
        }
        surface.addView(location)
        val content = FrameLayout(c)
        val mediaList = ComposeView(c).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                presentation.value?.let { state ->
                    LocalLibraryContent(
                        host = this, state = state, onRefresh = ::pullToRefresh,
                        onOpen = { key -> visibleRows.firstOrNull { it.item.id == key }?.let(::activateRow) },
                        onSelect = { key -> visibleRows.firstOrNull { it.item.id == key }?.let(::selectRow) },
                    )
                }
            }
        }
        content.addView(mediaList, FrameLayout.LayoutParams(-1, -1))
        folderPlay = FloatingActionButton(c).apply {
            contentDescription = "Play folder"
            setImageResource(R.drawable.ic_play)
            backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
            imageTintList = ColorStateList.valueOf(MaterialColors.getColor(this, MaterialR.attr.colorOnPrimary))
            visibility = View.GONE
            setOnClickListener { playOpenFolder() }
        }
        emptyTitle = TextView(c).apply {
            text = "Local media"
            gravity = Gravity.CENTER
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurface))
        }
        accessButton = button("Allow media access") { openMediaPermissions() }.apply {
            setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
        }
        emptyState = LinearLayout(c).apply {
            visibility = View.GONE
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(ImageView(c).apply {
                setImageResource(R.drawable.ic_local_folder_tile)
                imageTintList = ColorStateList.valueOf(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(64), dp(48)).apply { bottomMargin = dp(12) })
            addView(emptyTitle)
            addView(accessButton, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
            addView(button("Browse files") { openDocuments() }, LinearLayout.LayoutParams(-2, -2))
        }
        content.addView(emptyState, FrameLayout.LayoutParams(-1, -1))
        content.addView(folderPlay, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            marginEnd = dp(8)
            bottomMargin = dp(10)
        })
        surface.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        box.addView(surface, LinearLayout.LayoutParams(-1, 0, 1f))
        box.addView(selectionChrome.bottom, LinearLayout.LayoutParams(-1, -2))
        libraryReady = true
        return box
    }

    private fun activateRow(row: Row) {
        if (row.members != null && !selecting) {
            directory = row.folder
            render()
        } else if (selecting) {
            val candidates = (row.members ?: listOf(row)).mapTo(HashSet()) { it.item.url }
            val ids = selectableVideos().filter { it.item.url in candidates }.mapTo(HashSet()) { it.item.url }
            if (picked.containsAll(ids)) picked.removeAll(ids) else picked.addAll(ids)
            syncSelection()
        } else {
            val queue = visibleRows.filter { it.members == null }.map { it.item }
            val start = queue.indexOfFirst { it.url == row.item.url }
            if (start >= 0) host.playEntries(queue, startIndex = start)
        }
    }

    private fun selectableVideos(): List<Row> {
        val candidates = visibleRows.flatMap { it.members ?: listOf(it) }
        val allowed = includedFiles(store.state.value.settings).mapTo(HashSet()) { it.item.url }
        return candidates.filter { it.video && it.item.url in allowed && ordinaryUri(it.item.url) != null }
            .distinctBy { it.item.url }
    }

    private fun selectedVideos(): List<Row> = selectableVideos().filter { it.item.url in picked }

    private fun selectRow(row: Row): Boolean {
        val keys = (row.members ?: listOf(row)).mapTo(HashSet()) { it.item.url }
        val eligible = selectableVideos().filter { it.item.url in keys }
        if (eligible.isEmpty()) return false
        selecting = true
        picked.addAll(eligible.map { it.item.url })
        syncSelection()
        return true
    }

    private fun clearSelection() {
        selecting = false
        picked.clear()
        syncSelection()
    }

    private fun toggleAll() {
        val urls = selectableVideos().mapTo(HashSet()) { it.item.url }
        if (picked.containsAll(urls)) picked.removeAll(urls) else picked.addAll(urls)
        syncSelection()
    }

    private fun ordinaryUri(url: String): Uri? {
        val ctx = context ?: return null
        val uri = Uri.parse(url)
        return uri.takeIf { (it.scheme == "content" || it.scheme == "file") && !PrivateVault.isVaultUri(ctx, it) }
    }

    private fun renameSupported(url: String): Boolean {
        val ctx = context ?: return false
        val uri = ordinaryUri(url) ?: return false
        return uri.authority == MediaStore.AUTHORITY || DocumentsContract.isDocumentUri(ctx, uri)
    }

    private fun showRename() {
        val row = selectedVideos().singleOrNull() ?: return
        if (!renameSupported(row.item.url) || pendingRename != null) return
        val title = row.item.displayTitle()
        val edit = EditText(requireContext()).apply {
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(title)
            setSelection(0, title.lastIndexOf('.').takeIf { it > 0 } ?: title.length)
        }
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle("Rename video").setView(edit)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Rename", null).show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val name = edit.text.toString().trim()
            if (name.isEmpty() || name == "." || name == ".." || name.any { it == '/' || it == '\\' || it.isISOControl() }) {
                edit.error = "Enter a valid filename"
            } else {
                dialog.dismiss()
                if (name != title) performRename(PendingRename(row.item.url, name), consentGranted = false)
            }
        }
    }

    @Suppress("NewApi")
    private fun performRename(request: PendingRename, consentGranted: Boolean) {
        val ctx = context?.applicationContext ?: return
        val uri = ordinaryUri(request.url) ?: return
        if (!renameSupported(request.url)) return
        lifecycleScope.launch {
            var consent: IntentSender? = null
            val renamed = withContext(Dispatchers.IO) {
                val resolver = ctx.contentResolver
                try {
                    if (DocumentsContract.isDocumentUri(ctx, uri)) {
                        DocumentsContract.renameDocument(resolver, uri, request.name)?.also { newUri ->
                            if (newUri != uri) {
                                runCatching {
                                    resolver.takePersistableUriPermission(newUri,
                                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                                }.recoverCatching {
                                    resolver.takePersistableUriPermission(newUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                            }
                        }
                    } else {
                        val values = android.content.ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, request.name)
                        }
                        uri.takeIf { resolver.update(it, values, null, null) > 0 }
                    }
                } catch (failure: SecurityException) {
                    if (!consentGranted && uri.authority == MediaStore.AUTHORITY) {
                        consent = runCatching {
                            when {
                                Build.VERSION.SDK_INT >= 30 -> MediaStore.createWriteRequest(resolver, listOf(uri)).intentSender
                                Build.VERSION.SDK_INT == 29 && failure is RecoverableSecurityException ->
                                    failure.userAction.actionIntent.intentSender
                                else -> null
                            }
                        }.getOrNull()
                    }
                    null
                } catch (_: Exception) {
                    null
                }
            }
            if (!isAdded) return@launch
            val sender = consent
            if (sender != null) {
                pendingRename = request
                try {
                    renameConsent.launch(IntentSenderRequest.Builder(sender).build())
                } catch (_: Exception) {
                    pendingRename = null
                    Toast.makeText(ctx, "Permission to rename could not be requested", Toast.LENGTH_SHORT).show()
                }
                return@launch
            }
            if (renamed == null) {
                Toast.makeText(ctx, "Could not rename this video. The file provider may not allow changes.", Toast.LENGTH_LONG).show()
                return@launch
            }
            val newUrl = renamed.toString()
            val actualName = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.query(renamed, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                }.getOrNull() ?: request.name
            }
            fun StreamEntry.updateReference(): StreamEntry =
                if (url == request.url) copy(url = newUrl, title = actualName) else this
            StreamStore.get(ctx).mutate { state ->
                state.copy(
                    local = state.local.map { it.updateReference() },
                    home = state.home?.updateReference(),
                    playlists = state.playlists.map { list -> list.copy(items = list.items.map { it.updateReference() }) },
                    history = state.history.map { it.copy(entry = it.entry.updateReference()) },
                )
            }
            if (picked.remove(request.url)) picked.add(newUrl)
            if (view != null) refresh()
        }
    }

    private fun addPickedToVault() {
        val rows = selectedVideos()
        val uris = rows.mapNotNull { ordinaryUri(it.item.url)?.takeIf { uri -> uri.scheme == "content" } }
        if (uris.isEmpty() || uris.size != rows.size) return
        if (NextVaultActivity.openForImport(requireContext(), uris)) clearSelection()
    }

    private fun sharePicked() {
        val rows = selectedVideos()
        val uris = rows.mapNotNull { ordinaryUri(it.item.url)?.takeIf { uri -> uri.scheme == "content" } }
        if (uris.isEmpty() || uris.size != rows.size) return
        val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = "video/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri("Videos", uris.first()).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.first())
            else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        try {
            startActivity(Intent.createChooser(send, "Share video").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(requireContext(), "No app available to share this video", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showDetails() {
        val row = selectedVideos().singleOrNull() ?: return
        val message = buildList {
            if (row.duration > 0) add("Duration: ${formatPlayerTime(row.duration)}")
            if (row.resolution.isNotBlank()) add("Resolution: ${row.resolution}")
            if (row.bytes > 0) add("Size: ${android.text.format.Formatter.formatFileSize(requireContext(), row.bytes)}")
            if (row.path.isNotBlank()) add("Folder: ${row.path.trimEnd('/')}")
        }.joinToString("\n")
        MaterialAlertDialogBuilder(requireContext()).setTitle(row.item.displayTitle())
            .setMessage(message.ifBlank { "No additional video information" })
            .setPositiveButton(android.R.string.ok, null).show()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        libraryBack = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() { backUp() }
        }.also { requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, it) }
        render()
        val mediaChanges = LocalMediaChanges.observe(requireContext())
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                mediaChanges.collect { refresh() }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            var previousLocal: List<StreamEntry>? = null
            store.state.collect { state ->
                if (previousLocal != state.local) {
                    previousLocal = state.local
                    refresh()
                } else {
                    if (heldSettings?.localView != state.settings.localView) directory = ""
                    heldSettings = state.settings
                    render()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroyView() {
        reload?.cancel()
        reload = null
        libraryReady = false
        pullRefreshing = false
        visibleRows = emptyList()
        presentation.value = null
        libraryBack = null
        (activity as? MainActivity)?.updateLibraryFolder(null)
        super.onDestroyView()
    }

    internal fun isLibraryVideo(url: String): Boolean =
        includedFiles(store.state.value.settings).any { it.video && it.item.url == url }

    private fun includedFiles(settings: AppSettings): List<Row> {
        val exclusions = settings.localExcludedFolders.mapNotNull(LibraryFolderKey::parse)
        if (exclusions.isEmpty()) return files
        return files.filter { row ->
            val folder = row.storageFolder
            folder == null || exclusions.none { it.contains(folder) }
        }
    }

    internal val openFolderTitle: String?
        get() = directory.trimEnd('/').substringAfterLast('/').takeIf(String::isNotBlank)

    internal fun closeFolder(): Boolean {
        if (directory.isEmpty() && !selecting) return false
        backUp()
        return true
    }

    internal fun playOpenFolder(): Boolean {
        if (directory.isEmpty()) return false
        val queue = visibleRows.filter { it.members == null }.map { it.item }
        if (queue.isEmpty()) return false
        host.playEntries(queue, startIndex = 0)
        return true
    }

    private fun backUp() {
        when {
            selecting -> { clearSelection(); return }
            query.isNotEmpty() -> query = ""
            directory.isNotEmpty() -> {
                directory = if (store.state.value.settings.localView == "tree") {
                    directory.trimEnd('/').substringBeforeLast('/', "").let { if (it.isBlank()) "" else "$it/" }
                } else ""
            }
        }
        render()
    }

    private fun syncSelection() {
        if (!libraryReady) return
        libraryBack?.isEnabled = selecting || query.isNotEmpty() || directory.isNotEmpty()
        val visible = if (selecting) selectableVideos() else emptyList()
        val chosen = visible.filter { it.item.url in picked }
        val hasOnlyContentVideos = chosen.isNotEmpty() && chosen.all { ordinaryUri(it.item.url)?.scheme == "content" }
        selectionChrome.update(selecting, chosen.size, visible.size,
            canRename = chosen.singleOrNull()?.let { renameSupported(it.item.url) } == true,
            canShare = hasOnlyContentVideos, canAddToVault = hasOnlyContentVideos)
        host.updateLibraryFolder(openFolderTitle)
        folderPlay.visibility = if (!selecting && directory.isNotEmpty() &&
            visibleRows.any { it.members == null }) View.VISIBLE else View.GONE
        updatePresentation(folderPlay.visibility == View.VISIBLE)
    }

    private fun pullToRefresh() {
        if (!libraryReady || pullRefreshing) return
        pullRefreshing = true
        updatePresentation(folderPlay.visibility == View.VISIBLE)
        refresh(manual = true)
    }

    private fun refresh(manual: Boolean = false) {
        val c = context?.applicationContext ?: return
        if (!libraryReady || (!manual && pullRefreshing)) return
        reload?.cancel()
        reload = viewLifecycleOwner.lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) {
                if (manual && hasVideoAccess(c)) refreshExternalMediaIndex(c)
                val state = StreamStore.get(c).state.value
                val seen = linkedMapOf<String, Row>()
                for (entry in state.local) {
                    if (entry.referencesVault(c)) continue
                    val mime = runCatching { c.contentResolver.getType(Uri.parse(entry.url)) }.getOrNull()
                    if (mime?.startsWith("audio/") == true) continue
                    val row = readDocument(c, entry)
                    if (row.video) seen[entry.url] = row
                }
                val legacy = Build.VERSION.SDK_INT < 33 && allowed(c, Manifest.permission.READ_EXTERNAL_STORAGE)
                if (legacy || hasVideoAccess(c))
                    scan(c, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true).forEach { seen.putIfAbsent(it.item.url, it) }
                seen.values.toList()
            }
            files = rows
            loading = false
            if (pullRefreshing) completedPullRefreshes++
            pullRefreshing = false
            heldSettings = store.state.value.settings
            render()
        }
    }

    internal fun openMediaPermissions() {
        val c = context ?: return
        val absent = mediaPermissions().filterNot { allowed(c, it) }.toMutableList()
        if (Build.VERSION.SDK_INT >= 34 && Manifest.permission.READ_MEDIA_VIDEO in absent)
            absent.add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        if (absent.isEmpty()) refresh() else permissions.launch(absent.toTypedArray())
    }

    private fun mediaPermissions() = if (Build.VERSION.SDK_INT >= 33)
        arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
    else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    internal fun openDocuments() { documents.launch(arrayOf("video/*")) }

    internal fun openSearch() {
        val field = EditText(requireContext()).apply {
            hint = "Search media"
            inputType = InputType.TYPE_CLASS_TEXT
            setText(query)
            setSingleLine()
            selectAll()
        }
        MaterialAlertDialogBuilder(requireContext()).setTitle("Search").setView(field)
            .setPositiveButton("Search") { _, _ -> query = field.text.toString().trim(); render() }
            .setNeutralButton("Clear") { _, _ -> query = ""; render() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    internal fun openQuickSettings() {
        val c = requireContext()
        val settings = store.state.value.settings
        val options = LocalViewOptions(c, settings)
        MaterialAlertDialogBuilder(c).setTitle("Quick Settings").setView(options.view)
            .setPositiveButton("Done") { _, _ -> store.mutate { it.copy(settings = options.applyTo(it.settings)) } }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun render() {
        if (!libraryReady) return
        val state = store.state.value
        val settings = state.settings
        val filtered = includedFiles(settings).filter {
            query.isBlank() || (it.item.title.contains(query, true) || it.path.contains(query, true)) &&
                (directory.isBlank() || it.path.startsWith(directory))
        }
        val sort = parseLocalSort(settings.localSort, settings.localDescending)
        val videoOrder = sort.videoComparator()
        val visibleFiles = filtered.map { it to it.asSortVideo() }
            .sortedWith(compareBy(videoOrder) { pair: Pair<Row, Video> -> pair.second }
                .thenBy { it.first.item.id })
            .map { it.first }
        val items = when {
            query.isNotBlank() -> visibleFiles
            settings.localView == "videos" -> visibleFiles.filter { it.video }
            else -> localRows(visibleFiles, settings.localView == "tree", sort)
        }
        visibleRows = items
        location.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
        location.text = "‹  $query"
        val c = requireContext()
        val anyAccess = hasVideoAccess(c) || mediaPermissions().any { allowed(c, it) }
        val canRequestMore = mediaPermissions().any { !allowed(c, it) }
        emptyState.visibility = if (!loading && visibleRows.isEmpty()) View.VISIBLE else View.GONE
        accessButton.visibility = if (canRequestMore && query.isBlank()) View.VISIBLE else View.GONE
        emptyTitle.text = when {
            query.isNotBlank() -> "No matching media"
            anyAccess -> "No media found"
            else -> "Local media"
        }
        syncSelection()
    }

    private fun Row.asSortVideo(): Video {
        val title = item.title.ifBlank { "Video" }
        return Video(
            id = item.url.hashCode().toLong(),
            path = path.trimEnd('/') + "/" + title, // Include the filename, not just the directory.
            duration = duration,
            uriString = item.url,
            nameWithExtension = title,
            width = 0,
            height = 0,
            size = bytes,
            dateModified = date,
        )
    }

    private fun localRows(input: List<Row>, tree: Boolean, sort: Sort): List<Row> {
        if (!tree && directory.isNotEmpty()) return input.filter { it.path == directory }
        val within = if (tree && directory.isNotEmpty()) input.filter { it.path.startsWith(directory) } else input
        val direct = if (tree) within.filter { it.path == directory || it.path.isEmpty() } else emptyList()
        val groups = within.filterNot { it in direct }.groupBy {
            val path = it.path.ifBlank { "Picked files/" }
            if (!tree) path else {
                val part = path.removePrefix(directory).substringBefore('/')
                "$directory$part/"
            }
        }
        return groups.map { (path, children) ->
            Row(StreamEntry(id = "folder:$path", url = "", title = path.trimEnd('/').substringAfterLast('/')),
                children.sumOf { it.duration }, children.maxOf { it.date }, path = path,
                bytes = children.sumOf { it.bytes }, members = children, folder = path)
        }.map { row ->
            row to Folder(row.item.title, row.folder.trimEnd('/'), row.date,
                totalDuration = row.duration, totalSize = row.bytes)
        }.sortedWith(compareBy(sort.folderComparator()) { pair: Pair<Row, Folder> -> pair.second }
            .thenBy { it.first.item.id })
            .map { it.first } + direct
    }

    private fun scan(c: Context, base: Uri, video: Boolean): List<Row> = runCatching {
        val pathColumn = if (Build.VERSION.SDK_INT >= 29) "relative_path" else "_data"
        val cols = arrayOf("_id", "_display_name", "duration", "date_modified", "_size", pathColumn,
            "width", "height") + if (Build.VERSION.SDK_INT >= 29) arrayOf("volume_name") else emptyArray<String>()
        val results = mutableListOf<Row>()
        c.contentResolver.query(base, cols, null, null, null)?.use { cur ->
            while (cur.moveToNext()) {
                val url = ContentUris.withAppendedId(base, cur.getLong(0)).toString()
                results.add(Row(StreamEntry(id = url, url = url, title = fileName(cur.getString(1), if (Build.VERSION.SDK_INT < 29) cur.getString(5) else null)),
                    cur.getLong(2), cur.getLong(3) * 1000, video,
                    cur.getString(5).orEmpty().let { if (Build.VERSION.SDK_INT >= 29) it.trim('/') + "/" else it.substringBeforeLast('/', "").trim('/') + "/" },
                    cur.getLong(4),
                    if (video && cur.getInt(6) > 0 && cur.getInt(7) > 0) "${cur.getInt(6)}×${cur.getInt(7)}" else "",
                    storageFolder = if (Build.VERSION.SDK_INT >= 29)
                        LibraryFolderKey.relative(cur.getString(8), cur.getString(5).orEmpty())
                    else LibraryFolderKey.absoluteFile(cur.getString(5).orEmpty())))
            }
        }
        results
    }.getOrDefault(emptyList())

    private fun readDocument(c: Context, entry: StreamEntry): Row {
        val uri = Uri.parse(entry.url)
        var bytes = 0L
        val name = runCatching {
            c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) { bytes = it.getLong(1); it.getString(0) } else null
            }
        }.getOrNull()
        val video = runCatching { c.contentResolver.getType(uri)?.startsWith("video/") }.getOrNull() ?: false
        var resolution = ""
        val meta = runCatching {
            val m = MediaMetadataRetriever()
            try {
                m.setDataSource(c, uri)
                val width = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val height = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                if (width > 0 && height > 0) resolution = "${width}×${height}"
                val duration = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                val raw = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
                val date = if (raw != null) runCatching {
                    java.text.SimpleDateFormat("yyyyMMdd'T'HHmmss.SSSX", Locale.ROOT).parse(raw)?.time ?: 0
                }.getOrDefault(0) else 0
                duration to date
            } finally { m.release() }
        }.getOrDefault(0L to 0L)
        val folder = when {
            uri.scheme == "file" -> LibraryFolderKey.absoluteFile(uri.path.orEmpty())
            uri.authority == "com.android.externalstorage.documents" ->
                runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()?.let(LibraryFolderKey::externalDocumentFile)
            Build.VERSION.SDK_INT >= 31 -> runCatching {
                val media = if (uri.authority == "media") uri else MediaStore.getMediaUri(c, uri)
                media?.let { mapped ->
                    c.contentResolver.query(mapped, arrayOf("volume_name", "relative_path"), null, null, null)?.use {
                        if (it.moveToFirst()) LibraryFolderKey.relative(it.getString(0), it.getString(1).orEmpty()) else null
                    }
                }
            }.getOrNull()
            else -> null
        }
        return Row(entry.copy(title = fileName(name, entry.title, documentName(uri))),
            meta.first, meta.second, video || resolution.isNotEmpty(), "Picked files/", bytes, resolution, storageFolder = folder)
    }

    private fun fileName(vararg candidates: String?): String = candidates.firstNotNullOfOrNull { value ->
        value?.substringAfterLast('/')?.trim()?.takeIf(String::isNotEmpty)
    } ?: "Video"

    private fun documentName(uri: Uri): String? {
        val segment = uri.lastPathSegment?.substringAfterLast('/')?.trim().orEmpty()
        if (uri.scheme == "file") return segment
        // Document URIs may end in an opaque numeric ID rather than the filename.
        return segment.takeIf { it.substringAfterLast(':').any { char -> !char.isDigit() } }
            ?.substringAfterLast(':')
    }

    private fun hasVideoAccess(context: Context): Boolean = when {
        Build.VERSION.SDK_INT >= 34 -> allowed(context, Manifest.permission.READ_MEDIA_VIDEO) ||
            allowed(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> allowed(context, Manifest.permission.READ_MEDIA_VIDEO)
        else -> allowed(context, Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    private fun allowed(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun updatePresentation(folderAction: Boolean) {
        val state = store.state.value
        val settings = state.settings
        val columns = if (settings.localLayout == "grid") {
            if (resources.configuration.screenWidthDp >= 600) 3 else 2
        } else 1
        val fields = settings.localFields
        val preferences = ApplicationPreferences(
            mediaLayoutMode = if (columns > 1) MediaLayoutMode.GRID else MediaLayoutMode.LIST,
            markLastPlayedMedia = settings.localLastPlayed,
            showDurationField = "duration" in fields,
            showFolderDurationField = "folderDuration" in fields,
            showExtensionField = "extension" in fields,
            showPathField = "path" in fields,
            showResolutionField = "resolution" in fields,
            showSizeField = "size" in fields,
            showThumbnailField = "thumbnail" in fields && settings.localGenerateThumbnails,
            filoraxLibraryFields = true,
            filoraxShowArtwork = "thumbnail" in fields,
            showPlayedProgress = "playedProgress" in fields,
            newVideoThresholdDays = 0,
        )
        val indexedHistory = state.history.associateBy { it.entry.url }
        val eligible = includedFiles(settings).mapTo(HashSet()) { it.item.url }
        val last = state.history.firstOrNull { it.entry.url in eligible }?.entry?.url
        val cells = visibleRows.map { row ->
            val id = row.item.id
            val filename = row.item.title.ifBlank { if (row.members != null) "Folder" else "Video" }
            val children = row.members
            val selected = selecting && (children ?: listOf(row)).all { it.item.url in picked }
            if (children != null) {
                LocalLibraryCell(
                    key = id, selected = selected, recent = children.any { it.item.url == last },
                    folder = Folder(filename, row.folder.trimEnd('/'), row.date, totalSize = row.bytes,
                        totalDuration = row.duration, videosCount = children.size),
                )
            } else {
                val history = indexedHistory[row.item.url]
                LocalLibraryCell(
                    key = id, selected = selected, recent = row.item.url == last,
                    video = Video(
                        id = row.item.url.hashCode().toLong(),
                        path = row.path.trimEnd('/') + "/" + filename,
                        parentPath = row.path.trimEnd('/'),
                        duration = row.duration,
                        uriString = row.item.url,
                        nameWithExtension = filename,
                        width = row.resolution.substringBefore('×').toIntOrNull() ?: 0,
                        height = row.resolution.substringAfter('×', "").toIntOrNull() ?: 0,
                        size = row.bytes,
                        playbackPosition = history?.positionMs,
                        lastPlayedAt = history?.let { Date(it.playedAt) },
                        formattedDuration = formatPlayerTime(row.duration),
                        formattedFileSize = if (row.bytes > 0L)
                            android.text.format.Formatter.formatShortFileSize(requireContext(), row.bytes) else "",
                    ),
                )
            }
        }
        presentation.value = LocalLibraryPresentation(cells, preferences, directory, columns, folderAction, pullRefreshing)
    }
}
