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
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.text.TextUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.R as MaterialR
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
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
    private lateinit var grid: GridView
    private lateinit var location: TextView
    private var files = emptyList<Row>()
    private var heldSettings: AppSettings? = null
    private val store get() = StreamStore.get(requireContext())
    private val host get() = requireActivity() as MainActivity
    private val picked = mutableSetOf<String>()
    private var selecting = false
    private var adapter: Rows? = null
    private var reload: Job? = null
    private var libraryBack: OnBackPressedCallback? = null
    private lateinit var selectionChrome: LocalSelectionChrome
    internal val isSelectingLibrary: Boolean get() = selecting
    private lateinit var emptyState: LinearLayout
    private lateinit var emptyTitle: TextView
    private lateinit var folderPlay: FloatingActionButton
    private lateinit var accessButton: MaterialButton
    private var loading = true
    private var libraryTouchActive = false
    private var renderPending = false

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
        val rows = Rows(c)
        adapter = rows
        grid = object : GridView(c) {
            private var touchSequence = 0
            private val slop = ViewConfiguration.get(c).scaledTouchSlop
            private val bounds = Rect()
            private var pressedCard: MaterialCardView? = null
            private var downX = 0f
            private var downY = 0f
            private var pendingHold: Runnable? = null
            private var consumedHold = false

            private fun endFeedback() {
                pendingHold?.let { removeCallbacks(it) }
                pendingHold = null
                pressedCard?.isPressed = false
                pressedCard = null
            }

            private fun cancelChildPress(downTime: Long, inputSource: Int) {
                val cancel = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_CANCEL, downX, downY, 0).apply { source = inputSource }
                try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
            }

            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                val action = event.actionMasked
                if (action == MotionEvent.ACTION_DOWN) {
                    endFeedback()
                    consumedHold = false
                    touchSequence++
                    libraryTouchActive = true
                    downX = event.x
                    downY = event.y
                    val index = pointToPosition(downX.toInt(), downY.toInt()) - firstVisiblePosition
                    val row = if (index in 0 until childCount) getChildAt(index) else null
                    val card = (row?.tag as? Holder)?.card
                    if (row != null && card != null) {
                        card.getDrawingRect(bounds)
                        offsetDescendantRectToMyCoords(card, bounds)
                        pressedCard = card
                        card.drawableHotspotChanged(
                            (downX - bounds.left).coerceIn(0f, card.width.toFloat()),
                            (downY - bounds.top).coerceIn(0f, card.height.toFloat()),
                        )
                        card.isPressed = true
                        if (row.isLongClickable) {
                            val start = event.downTime
                            val source = event.source
                            val sequence = touchSequence
                            val hold = Runnable {
                                if (touchSequence != sequence || pressedCard !== card || row.parent !== this ||
                                    this@LocalFragment.adapter !== rows) return@Runnable
                                // The grid owns row press feedback and stationary holds. Cancel the underlying
                                // child gesture so lifting after selection cannot replay its ordinary click.
                                cancelChildPress(start, source)
                                consumedHold = true
                                pendingHold = null
                                row.performLongClick()
                            }
                            pendingHold = hold
                            postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                        }
                    }
                } else if (action == MotionEvent.ACTION_MOVE) {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (dx * dx + dy * dy > slop * slop) endFeedback()
                } else if (action == MotionEvent.ACTION_POINTER_DOWN ||
                    action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    endFeedback()
                }
                val handled = if (consumedHold) true else super.dispatchTouchEvent(event)
                if (!handled && action == MotionEvent.ACTION_DOWN) endFeedback()
                if ((!handled && action == MotionEvent.ACTION_DOWN) ||
                    action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    val sequence = touchSequence
                    // Let any framework click finish before a deferred refresh can replace the row.
                    postDelayed({
                        if (sequence == touchSequence && this@LocalFragment.adapter === rows) {
                            libraryTouchActive = false
                            if (renderPending) render()
                        }
                    }, ViewConfiguration.getPressedStateDuration().toLong() + 16L)
                }
                return handled
            }

            override fun onDetachedFromWindow() {
                endFeedback()
                super.onDetachedFromWindow()
            }
        }.apply {
            this.adapter = rows
            numColumns = 1
            horizontalSpacing = dp(8)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            setSelector(android.R.color.transparent)
            clipToPadding = false
            setPadding(0, 0, 0, dp(20))
            isVerticalScrollBarEnabled = false
            // Keep AdapterView's activation path for keyboard and accessibility events.
            setOnItemClickListener { _, _, i, _ -> rows.items.getOrNull(i)?.let { activateRow(rows, it) } }
            setOnItemLongClickListener { _, _, i, _ ->
                rows.items.getOrNull(i)?.let(::selectRow) ?: false
            }
        }
        val content = FrameLayout(c)
        content.addView(grid, FrameLayout.LayoutParams(-1, -1))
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
        return box
    }

    private fun activateRow(rows: Rows, row: Row) {
        if (adapter !== rows) return
        if (row.members != null && !selecting) {
            directory = row.folder
            render()
        } else if (selecting) {
            val candidates = (row.members ?: listOf(row)).mapTo(HashSet()) { it.item.url }
            val ids = selectableVideos().filter { it.item.url in candidates }.mapTo(HashSet()) { it.item.url }
            if (picked.containsAll(ids)) picked.removeAll(ids) else picked.addAll(ids)
            syncSelection()
        } else {
            val queue = rows.items.filter { it.members == null }.map { it.item }
            val start = queue.indexOfFirst { it.url == row.item.url }
            if (start >= 0) host.playEntries(queue, startIndex = start)
        }
    }

    private fun selectableVideos(): List<Row> {
        val candidates = adapter?.items.orEmpty().flatMap { it.members ?: listOf(it) }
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
        syncSelection()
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
        adapter = null
        libraryTouchActive = false
        renderPending = false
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
        val queue = adapter?.items.orEmpty().filter { it.members == null }.map { it.item }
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

    private fun syncSelection(updateRows: Boolean = true) {
        if (adapter == null) return
        libraryBack?.isEnabled = selecting || query.isNotEmpty() || directory.isNotEmpty()
        val visible = if (selecting) selectableVideos() else emptyList()
        val chosen = visible.filter { it.item.url in picked }
        selectionChrome.update(selecting, chosen.size, visible.size,
            canRename = chosen.singleOrNull()?.let { renameSupported(it.item.url) } == true,
            canShare = chosen.isNotEmpty() && chosen.all { ordinaryUri(it.item.url)?.scheme == "content" })
        host.updateLibraryFolder(openFolderTitle)
        folderPlay.visibility = if (!selecting && directory.isNotEmpty() &&
            adapter?.items?.any { it.members == null } == true) View.VISIBLE else View.GONE
        val bottomPadding = dp(if (folderPlay.visibility == View.VISIBLE) 84 else 22)
        if (grid.paddingBottom != bottomPadding) grid.setPadding(0, 0, 0, bottomPadding)
        if (updateRows) adapter?.notifyDataSetChanged()
    }

    private fun refresh() {
        val c = context?.applicationContext ?: return
        if (adapter == null) return
        val state = store.state.value
        reload?.cancel()
        reload = viewLifecycleOwner.lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) {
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
        val a = adapter ?: return
        if (libraryTouchActive) {
            renderPending = true
            return
        }
        renderPending = false
        val state = store.state.value
        val settings = state.settings
        val filtered = includedFiles(settings).filter {
            query.isBlank() || (it.item.title.contains(query, true) || it.path.contains(query, true)) &&
                (directory.isBlank() || it.path.startsWith(directory))
        }
        val comparator = when (settings.localSort) {
            "duration" -> compareBy<Row> { it.duration }
            "date" -> compareBy<Row> { it.date }
            "size" -> compareBy<Row> { it.bytes }
            "location" -> compareBy<Row> { it.path.lowercase(Locale.ROOT) }
            else -> compareBy<Row> { it.item.title.lowercase(Locale.ROOT) }
        }.thenBy { it.item.title.lowercase(Locale.ROOT) }.thenBy { it.item.url }
        val order = if (settings.localDescending) comparator.reversed() else comparator
        val visibleFiles = filtered.sortedWith(order)
        val items = when {
            query.isNotBlank() -> visibleFiles
            settings.localView == "videos" -> visibleFiles.filter { it.video }
            else -> localRows(visibleFiles, settings.localView == "tree", order)
        }
        if (a.renderedDirectory != directory) {
            // A folder click swaps the list while the old ripple is still fading.
            // Finish that screen's ripples before Android can reuse any of its children.
            for (i in 0 until grid.childCount) (grid.getChildAt(i).tag as? Holder)?.clearFeedback()
        }
        val updateRows = a.items != items || a.renderedSettings != settings ||
            a.renderedHistory != state.history || a.renderedDirectory != directory
        a.items = items
        a.updateLastLocal(state.history, includedFiles(settings))
        a.renderedSettings = settings
        a.renderedHistory = state.history
        a.renderedDirectory = directory
        val columns = if (directory.isEmpty() && settings.localLayout == "grid") if (resources.configuration.screenWidthDp >= 600) 3 else 2 else 1
        if (grid.numColumns != columns) grid.numColumns = columns
        location.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
        location.text = "‹  $query"
        val c = requireContext()
        val anyAccess = hasVideoAccess(c) || mediaPermissions().any { allowed(c, it) }
        val canRequestMore = mediaPermissions().any { !allowed(c, it) }
        emptyState.visibility = if (!loading && a.items.isEmpty()) View.VISIBLE else View.GONE
        accessButton.visibility = if (canRequestMore && query.isBlank()) View.VISIBLE else View.GONE
        emptyTitle.text = when {
            query.isNotBlank() -> "No matching media"
            anyAccess -> "No media found"
            else -> "Local media"
        }
        syncSelection(updateRows)
    }

    private fun localRows(input: List<Row>, tree: Boolean, order: Comparator<Row>): List<Row> {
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
        }.sortedWith(order) + direct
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

    private fun localFill(view: View) = MaterialColors.layer(view, MaterialR.attr.colorSurface, MaterialR.attr.colorOnSurface, 0.045f)

    private fun localStroke(view: View) = MaterialColors.layer(view, MaterialR.attr.colorSurface, MaterialR.attr.colorOnSurface, 0.09f)

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private inner class Rows(private val context: Context) : BaseAdapter() {
        var items: List<Row> = emptyList()
        var renderedSettings: AppSettings? = null
        var renderedHistory = store.state.value.history
        var renderedDirectory = ""
        private var lastLocalUrl: String? = null
        fun updateLastLocal(history: List<HistoryEntry>, visible: List<Row>) {
            val eligible = visible.mapTo(HashSet()) { it.item.url }
            lastLocalUrl = history.firstOrNull { it.entry.url in eligible }?.entry?.url
        }
        private val fallbackVideo = android.R.drawable.ic_media_play
        private val fallbackAudio = android.R.drawable.ic_lock_silent_mode_off

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (getItem(position).members != null) 0 else 1

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val holder = (convertView?.tag as? Holder) ?: Holder(context)
            val row = getItem(position)
            holder.bindFeedback(row.item.id)
            // Use one real clickable surface for touch; don't depend on GridView's deferred click.
            // GridView still intercepts scrolling and cancels the child on drag.
            holder.root.setOnClickListener { activateRow(this, row) }
            holder.root.setOnLongClickListener { adapter === this && selectRow(row) }
            holder.root.isFocusable = false
            holder.title.text = row.item.title.ifBlank { if (row.members == null) "Video" else "Folder" }
            val seconds = row.duration / 1000
            val durationText = if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
                else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
            val settings = store.state.value.settings
            val folder = row.members != null
            val detail = directory.isNotEmpty() && !folder
            holder.layout(directory.isEmpty() && settings.localLayout == "grid", folder, detail)
            val fields = settings.localFields
            val history = store.state.value.history.firstOrNull { it.entry.url == row.item.url }
            val last = row.item.url == lastLocalUrl
            val ext = row.item.title.substringAfterLast('.', "")
            holder.duration.text = buildList {
                if ((!detail || "thumbnail" !in fields) && row.members == null && "duration" in fields) add(durationText)
                if (!detail && row.members == null && "size" in fields && row.bytes > 0) add(android.text.format.Formatter.formatShortFileSize(context, row.bytes))
                if ("extension" in fields && row.members == null && ext.isNotEmpty()) add(ext.uppercase(Locale.ROOT))
                if ("path" in fields && row.path.isNotEmpty()) add(row.path.trimEnd('/'))
                if (!detail && "resolution" in fields && row.resolution.isNotEmpty()) add(row.resolution)
                if ((!detail || "thumbnail" !in fields) && "playedProgress" in fields && history != null && row.duration > 0)
                    add("${((history.positionMs.toDouble() / row.duration) * 100).toInt().coerceIn(0, 100)}% played")
                if (last && settings.localLastPlayed) add("Last played")
            }.joinToString(" · ")
            holder.duration.visibility = if (holder.duration.text.isBlank()) View.GONE else View.VISIBLE
            holder.folderDuration.text = durationText
            holder.folderDuration.visibility = if (seconds > 0 &&
                (detail && "duration" in fields || folder && "folderDuration" in fields)) View.VISIBLE else View.GONE
            holder.playedProgress.visibility = if (detail && "playedProgress" in fields && history != null && history.positionMs > 0 && row.duration > 0) View.VISIBLE else View.GONE
            holder.playedProgress.progress = if (history != null && row.duration > 0)
                ((history.positionMs.toDouble() / row.duration) * 1000).toInt().coerceIn(0, 1000) else 0
            holder.folderStats(buildList {
                if (row.members != null) {
                    val noun = if (row.members.all { it.video }) "video" else "file"
                    add("${row.members.size} $noun" + if (row.members.size == 1) "" else "s")
                    if (row.bytes > 0) add(android.text.format.Formatter.formatShortFileSize(context, row.bytes))
                } else if (detail) {
                    if ("size" in fields && row.bytes > 0) add(android.text.format.Formatter.formatShortFileSize(context, row.bytes))
                    if ("resolution" in fields && row.resolution.isNotBlank()) add(row.resolution)
                }
            })
            holder.check.visibility = if (selecting) View.VISIBLE else View.GONE
            holder.check.isChecked = (row.members ?: listOf(row)).all { it.item.url in picked }
            holder.card.setCardBackgroundColor(if (holder.check.isChecked) {
                MaterialColors.layer(holder.card, MaterialR.attr.colorSurface, androidx.appcompat.R.attr.colorPrimary, 0.14f)
            } else if (folder || detail) android.graphics.Color.TRANSPARENT else localFill(holder.card))
            holder.card.strokeWidth = if (folder || detail) 0 else dp(1)
            val url = row.item.url
            val binding = Any()
            holder.thumbnail.tag = binding
            holder.thumbnailJob?.cancel()
            val thumbnail = row.members != null || "thumbnail" in fields
            holder.setArtVisible(thumbnail)
            holder.thumbnail.visibility = if (thumbnail) View.VISIBLE else View.GONE
            holder.thumbnail.setImageResource(if (row.members != null) R.drawable.ic_local_folder_tile else if (row.video) fallbackVideo else fallbackAudio)
            holder.thumbnail.scaleType = if (folder) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_INSIDE
            holder.thumbnail.background.alpha = if (folder) 0 else 255
            holder.thumbnail.setColorFilter(MaterialColors.getColor(holder.thumbnail,
                if (folder) MaterialR.attr.colorSurfaceContainerHigh else MaterialR.attr.colorOnSurfaceVariant))
            if (row.video && !folder && thumbnail && settings.localGenerateThumbnails) {
                holder.whenThumbnailLaidOut { width, height ->
                    if (holder.thumbnail.tag !== binding || width < 1 || height < 1) return@whenThumbnailLaidOut
                    val target = ThumbnailSizing.target(width, height)
                    val key = "$url:${row.date}:smart:${target.width}x${target.height}"
                    val generation = LocalThumbnailCache.generation()
                    val cached = LocalThumbnailCache.get(key, generation)
                    if (cached != null) {
                        holder.displayBitmap(cached)
                    } else {
                        val scope = viewLifecycleOwnerLiveData.value?.lifecycleScope ?: return@whenThumbnailLaidOut
                        holder.thumbnailJob = scope.launch {
                            val result = LocalThumbnailDecoder.load(context.applicationContext, Uri.parse(url),
                                row.duration, target)
                                ?: return@launch
                            if (LocalThumbnailCache.put(key, result, generation)) {
                                if (holder.thumbnail.tag === binding) holder.displayBitmap(result)
                            } else result.recycle()
                        }
                    }
                }
            }
            return holder.root
        }
    }

    private inner class Holder(context: Context) {
        val root = object : FrameLayout(context) {
            // AbsListView also posts a pressed state for its selector; don't replay the row ripple.
            override fun dispatchSetPressed(pressed: Boolean) = Unit
        }
        val card = MaterialCardView(context)
        private val content = LinearLayout(context)
        private val labels = LinearLayout(context)
        private val badges = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        private val badgeViews = List(3) {
            TextView(context).apply badge@ {
                maxLines = 1
                textSize = 11f
                setPaddingRelative(dp(4), dp(2), dp(4), dp(2))
                setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurface))
                background = GradientDrawable().apply {
                    cornerRadius = dp(3).toFloat()
                    setColor(MaterialColors.getColor(this@badge, MaterialR.attr.colorSurfaceContainerHigh))
                }
                badges.addView(this, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(4) })
            }
        }
        val thumbnail = ImageView(context)
        var thumbnailJob: Job? = null
        private val art = FrameLayout(context)
        val folderDuration = TextView(context).apply {
            visibility = View.GONE
            maxLines = 1
            textSize = 11f
            setPaddingRelative(dp(4), dp(2), dp(4), dp(2))
            setTextColor(android.graphics.Color.WHITE)
            background = GradientDrawable().apply { cornerRadius = dp(5).toFloat(); setColor(0xD9100D0C.toInt()) }
        }
        val playedProgress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            visibility = View.GONE
            progressTintList = ColorStateList.valueOf(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
            progressBackgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(this, MaterialR.attr.colorSurfaceContainerHigh))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val title = TextView(context)
        val duration = TextView(context)
        val check = CheckBox(context)
        init {
            root.tag = this
            root.setPadding(0, 0, 0, dp(9))
            card.radius = dp(16).toFloat()
            card.cardElevation = 0f
            card.strokeWidth = dp(1)
            card.setStrokeColor(localStroke(card))
            root.addView(card, FrameLayout.LayoutParams(-1, -2))
            card.addView(content, FrameLayout.LayoutParams(-1, -2))
            val ripple = ColorStateList.valueOf(
                androidx.core.graphics.ColorUtils.setAlphaComponent(
                    MaterialColors.getColor(card, MaterialR.attr.colorOnSurface), 42))
            card.foreground = RippleDrawable(ripple, null, GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(android.graphics.Color.WHITE)
            })
            content.gravity = Gravity.CENTER_VERTICAL
            content.minimumHeight = dp(64)
            content.setPaddingRelative(dp(14), dp(9), dp(12), dp(9))
            thumbnail.background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(MaterialColors.layer(card, MaterialR.attr.colorSurface, MaterialR.attr.colorOnSurface, 0.10f))
            }
            thumbnail.clipToOutline = true
            thumbnail.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            art.addView(thumbnail, FrameLayout.LayoutParams(-1, -1))
            art.addView(folderDuration, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(8)
                bottomMargin = dp(7)
            })
            art.addView(playedProgress, FrameLayout.LayoutParams(-1, dp(4), Gravity.BOTTOM))
            content.addView(art, LinearLayout.LayoutParams(dp(58), dp(46)))
            labels.orientation = LinearLayout.VERTICAL
            labels.setPaddingRelative(dp(12), 0, 0, 0)
            title.textSize = 16f
            title.maxLines = 2
            title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            title.setTextColor(MaterialColors.getColor(title, MaterialR.attr.colorOnSurface))
            duration.textSize = 12f
            duration.setTextColor(MaterialColors.getColor(duration, MaterialR.attr.colorOnSurfaceVariant))
            labels.addView(title, LinearLayout.LayoutParams(-1, -2))
            labels.addView(duration, LinearLayout.LayoutParams(-1, -2))
            // Badges are labels, not a competing horizontal touch target.
            badges.setPadding(0, dp(5), 0, 0)
            labels.addView(badges, LinearLayout.LayoutParams(-1, -2))
            content.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            check.isClickable = false
            check.isFocusable = false
            content.addView(check)
        }

        private var feedbackId: String? = null

        fun bindFeedback(id: String) {
            if (feedbackId != id) {
                clearFeedback()
                feedbackId = id
            }
        }

        fun clearFeedback() {
            card.isPressed = false
            card.foreground?.jumpToCurrentState()
        }

        fun folderStats(values: List<String>) {
            // Only the optional badge row may disappear. The parent also owns the filename.
            badges.visibility = if (values.isEmpty()) View.GONE else View.VISIBLE
            badgeViews.forEachIndexed { index, badge ->
                val value = values.getOrNull(index)
                badge.text = value.orEmpty()
                badge.visibility = if (value == null) View.GONE else View.VISIBLE
            }
        }

        fun layout(grid: Boolean, folder: Boolean, detail: Boolean) {
            content.orientation = if (grid) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            content.gravity = if (grid) Gravity.START else Gravity.CENTER_VERTICAL
            content.setPaddingRelative(dp(if (folder || detail) 2 else 14), dp(5), dp(8), dp(5))
            labels.setPaddingRelative(if (grid) 0 else dp(12), if (grid) dp(7) else 0, 0, 0)
            // Budget the preview against the actual row. A fixed minimum based on
            // screen width can use up a narrow window before the title gets measured.
            val rowWidth = this@LocalFragment.grid.let { list -> list.width - list.paddingLeft - list.paddingRight }
                .takeIf { it > 0 } ?: dp(resources.configuration.screenWidthDp)
            val previewWidth = (rowWidth * .42f).toInt().coerceIn(1, dp(160))
            art.layoutParams = if (detail) LinearLayout.LayoutParams(previewWidth, (previewWidth * .625f).toInt().coerceAtLeast(1))
                else if (grid) LinearLayout.LayoutParams(-1, dp(88))
                else if (folder) LinearLayout.LayoutParams(dp(104), dp(78))
                else LinearLayout.LayoutParams(dp(58), dp(46))
            labels.layoutParams = if (grid) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(0, -2, 1f)
            title.visibility = View.VISIBLE
            title.maxLines = 2
            title.ellipsize = TextUtils.TruncateAt.END
            title.textSize = if (folder) 17f else 16f
            title.typeface = Typeface.create(if (folder) "sans-serif" else "sans-serif-medium", Typeface.NORMAL)
        }

        fun setArtVisible(visible: Boolean) {
            art.visibility = if (visible) View.VISIBLE else View.GONE
        }

        fun whenThumbnailLaidOut(block: (Int, Int) -> Unit) {
            art.doOnLayout { block(thumbnail.width, thumbnail.height) }
        }

        fun displayBitmap(bitmap: Bitmap) {
            thumbnail.clearColorFilter()
            thumbnail.scaleType = ImageView.ScaleType.CENTER_CROP
            thumbnail.setImageBitmap(bitmap)
        }
    }
}
