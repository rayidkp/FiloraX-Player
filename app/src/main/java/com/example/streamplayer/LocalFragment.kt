package com.example.streamplayer

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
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
    private lateinit var selectButton: MaterialButton
    private lateinit var addButton: MaterialButton

    private val documents = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val resolver = requireContext().contentResolver
        val usable = uris.mapNotNull { uri ->
            try {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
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
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("query", query)
        outState.putString("directory", directory)
        outState.putBoolean("localSelecting", selecting)
        outState.putStringArrayList("localSelection", ArrayList(picked))
    }

    override fun onCreateView(inflater: android.view.LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val c = requireContext()
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(dp(20), dp(8), dp(20), 0)
        }
        val card = MaterialCardView(c).apply {
            radius = dp(20).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            setCardBackgroundColor(localFill(this))
            setStrokeColor(localStroke(this))
        }
        val actions = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(dp(6), dp(2), dp(6), dp(2))
        }
        val controls = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        fun action(control: MaterialButton) {
            controls.addView(control, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            })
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
        action(button("Browse") { openDocuments() })
        action(button("Scan") {
            val request = if (Build.VERSION.SDK_INT >= 33)
                arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
            else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            val absent = request.filterNot { allowed(c, it) }
            if (absent.isEmpty()) refresh() else permissions.launch(absent.toTypedArray())
        })
        selectButton = button("Select") {
            selecting = !selecting
            if (!selecting) picked.clear()
            syncSelection()
        }
        addButton = button("Add to playlist") {
            val entries = files.filter { it.item.url in picked }.map { it.item }
            if (entries.isNotEmpty()) host.addToPlaylist(entries)
        }
        action(selectButton)
        actions.addView(controls, LinearLayout.LayoutParams(-1, -2))
        addButton.setTextColor(MaterialColors.getColor(addButton, MaterialR.attr.colorPrimary))
        actions.addView(addButton, LinearLayout.LayoutParams(-1, -2))
        card.addView(actions)
        box.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
        location = TextView(c).apply {
            setPaddingRelative(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
            setOnClickListener { backUp() }
        }
        box.addView(location)
        val rows = Rows(c)
        adapter = rows
        grid = GridView(c).apply {
            this.adapter = rows
            numColumns = 1
            horizontalSpacing = dp(8)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            setSelector(android.R.color.transparent)
            clipToPadding = false
            setPadding(0, 0, 0, dp(20))
            isVerticalScrollBarEnabled = false
            setOnItemClickListener { _, _, i, _ ->
                val row = rows.items.getOrNull(i) ?: return@setOnItemClickListener
                if (row.members != null && !selecting) {
                    directory = row.folder
                    render()
                } else if (selecting) {
                    val ids = (row.members ?: listOf(row)).map { it.item.url }
                    if (picked.containsAll(ids)) picked.removeAll(ids.toSet()) else picked.addAll(ids)
                    syncSelection()
                } else {
                    val queue = rows.items.filter { it.members == null }.map { it.item }
                    host.playEntries(queue, startIndex = queue.indexOfFirst { it.url == row.item.url }.coerceAtLeast(0))
                }
            }
            setOnItemLongClickListener { _, _, i, _ ->
                rows.items.getOrNull(i)?.let {
                    selecting = true
                    picked.addAll((it.members ?: listOf(it)).map { row -> row.item.url })
                    syncSelection()
                }
                true
            }
        }
        box.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        return box
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        libraryBack = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() { backUp() }
        }.also { requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, it) }
        syncSelection()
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
        libraryBack = null
        super.onDestroyView()
    }

    private fun backUp() {
        when {
            selecting -> { selecting = false; picked.clear(); syncSelection(); return }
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
        if (adapter == null) return
        libraryBack?.isEnabled = selecting || query.isNotEmpty() || directory.isNotEmpty()
        selectButton.text = if (selecting) "Done" else "Select"
        addButton.visibility = if (selecting) View.VISIBLE else View.GONE
        addButton.isEnabled = picked.isNotEmpty()
        adapter?.notifyDataSetChanged()
    }

    private fun refresh() {
        val c = context?.applicationContext ?: return
        if (adapter == null) return
        val state = store.state.value
        reload?.cancel()
        reload = viewLifecycleOwner.lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) {
                val seen = linkedMapOf<String, Row>()
                for (entry in state.local) seen[entry.url] = readDocument(c, entry)
                val legacy = Build.VERSION.SDK_INT < 33 && allowed(c, Manifest.permission.READ_EXTERNAL_STORAGE)
                if (legacy || Build.VERSION.SDK_INT >= 33 && allowed(c, Manifest.permission.READ_MEDIA_VIDEO))
                    scan(c, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true).forEach { seen.putIfAbsent(it.item.url, it) }
                if (legacy || Build.VERSION.SDK_INT >= 33 && allowed(c, Manifest.permission.READ_MEDIA_AUDIO))
                    scan(c, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, false).forEach { seen.putIfAbsent(it.item.url, it) }
                seen.values.toList()
            }
            files = rows
            heldSettings = store.state.value.settings
            render()
        }
    }

    internal fun openDocuments() { documents.launch(arrayOf("video/*", "audio/*")) }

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
        val settings = store.state.value.settings
        val excluded = settings.localExcludedFolders.map { it.trim('/').lowercase(Locale.ROOT) }.filter(String::isNotEmpty)
        val filtered = files.filter {
            val path = it.path.trim('/').lowercase(Locale.ROOT)
            excluded.none { blocked -> path == blocked || path.startsWith("$blocked/") || (Build.VERSION.SDK_INT < 29 && (path.endsWith("/$blocked") || path.contains("/$blocked/"))) } &&
                (query.isBlank() || it.item.title.contains(query, true) || it.path.contains(query, true))
        }
        val comparator = when (settings.localSort) {
            "duration" -> compareBy<Row> { it.duration }
            "date" -> compareBy<Row> { it.date }
            "size" -> compareBy<Row> { it.bytes }
            "location" -> compareBy<Row> { it.path.lowercase(Locale.ROOT) }
            else -> compareBy<Row> { it.item.title.lowercase(Locale.ROOT) }
        }.thenBy { it.item.title.lowercase(Locale.ROOT) }
        val order = if (settings.localDescending) comparator.reversed() else comparator
        val visibleFiles = filtered.sortedWith(order)
        a.items = when {
            query.isNotBlank() -> visibleFiles
            settings.localView == "videos" -> visibleFiles.filter { it.video }
            else -> localRows(visibleFiles, settings.localView == "tree", order)
        }
        val columns = if (settings.localLayout == "grid") if (resources.configuration.screenWidthDp >= 600) 3 else 2 else 1
        if (grid.numColumns != columns) grid.numColumns = columns
        location.visibility = if (directory.isEmpty() && query.isEmpty()) View.GONE else View.VISIBLE
        location.text = if (query.isNotEmpty()) "‹  $query" else "‹  ${directory.trimEnd('/').substringAfterLast('/')}"
        syncSelection()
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
        val cols = if (video) arrayOf("_id", "_display_name", "duration", "date_modified", "_size", pathColumn, "width", "height")
            else arrayOf("_id", "_display_name", "duration", "date_modified", "_size", pathColumn)
        val results = mutableListOf<Row>()
        c.contentResolver.query(base, cols, null, null, null)?.use { cur ->
            while (cur.moveToNext()) {
                val url = ContentUris.withAppendedId(base, cur.getLong(0)).toString()
                results.add(Row(StreamEntry(id = url, url = url, title = cur.getString(1).orEmpty().ifBlank { "Media" }),
                    cur.getLong(2), cur.getLong(3) * 1000, video,
                    cur.getString(5).orEmpty().let { if (Build.VERSION.SDK_INT >= 29) it.trim('/') + "/" else it.substringBeforeLast('/', "").trim('/') + "/" },
                    cur.getLong(4),
                    if (video && cur.getInt(6) > 0 && cur.getInt(7) > 0) "${cur.getInt(6)}×${cur.getInt(7)}" else ""))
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
        return Row(entry.copy(title = entry.title.ifBlank { name ?: uri.lastPathSegment ?: "Media" }), meta.first, meta.second, video || resolution.isNotEmpty(), "Picked files/", bytes, resolution)
    }

    private fun allowed(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun localFill(view: View) = MaterialColors.layer(view, MaterialR.attr.colorSurface, MaterialR.attr.colorOnSurface, 0.045f)

    private fun localStroke(view: View) = MaterialColors.layer(view, MaterialR.attr.colorSurface, MaterialR.attr.colorOnSurface, 0.09f)

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private inner class Rows(private val context: Context) : BaseAdapter() {
        var items: List<Row> = emptyList()
        private val cache = LruCache<String, Bitmap>(32)
        private val fallbackVideo = android.R.drawable.ic_media_play
        private val fallbackAudio = android.R.drawable.ic_lock_silent_mode_off

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val holder = (convertView?.tag as? Holder) ?: Holder(context)
            val row = getItem(position)
            holder.title.text = row.item.title
            val seconds = row.duration / 1000
            val durationText = if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
                else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
            val settings = store.state.value.settings
            holder.layout(settings.localLayout == "grid")
            val fields = settings.localFields
            val history = store.state.value.history.firstOrNull { it.entry.url == row.item.url }
            val last = store.state.value.history.firstOrNull()?.entry?.url == row.item.url
            val ext = row.item.title.substringAfterLast('.', "")
            holder.duration.text = buildList {
                if (row.members != null) add("${row.members.size} files")
                if (row.members != null && "folderDuration" in fields || row.members == null && "duration" in fields) add(durationText)
                if ((row.members != null || "size" in fields) && row.bytes > 0) add(android.text.format.Formatter.formatShortFileSize(context, row.bytes))
                if ("extension" in fields && row.members == null && ext.isNotEmpty()) add(ext.uppercase(Locale.ROOT))
                if ("path" in fields && row.path.isNotEmpty()) add(row.path.trimEnd('/'))
                if ("resolution" in fields && row.resolution.isNotEmpty()) add(row.resolution)
                if ("playedProgress" in fields && history != null && row.duration > 0)
                    add("${((history.positionMs.toDouble() / row.duration) * 100).toInt().coerceIn(0, 100)}% played")
                if (last && settings.localLastPlayed) add("Last played")
            }.joinToString(" · ")
            holder.duration.visibility = if (holder.duration.text.isBlank()) View.GONE else View.VISIBLE
            holder.check.visibility = if (selecting) View.VISIBLE else View.GONE
            holder.check.isChecked = (row.members ?: listOf(row)).all { it.item.url in picked }
            holder.card.setCardBackgroundColor(if (holder.check.isChecked) {
                MaterialColors.layer(holder.card, MaterialR.attr.colorSurface, MaterialR.attr.colorPrimary, 0.14f)
            } else localFill(holder.card))
            val url = row.item.url
            holder.thumbnail.tag = url
            val thumbnail = row.members != null || "thumbnail" in fields
            holder.thumbnail.visibility = if (thumbnail) View.VISIBLE else View.GONE
            holder.thumbnail.setImageResource(if (row.members != null) android.R.drawable.ic_menu_agenda else if (row.video) fallbackVideo else fallbackAudio)
            holder.thumbnail.scaleType = ImageView.ScaleType.CENTER_INSIDE
            holder.thumbnail.setColorFilter(MaterialColors.getColor(holder.thumbnail, MaterialR.attr.colorOnSurfaceVariant))
            val thumbnailKey = "$url:${settings.localThumbnailMode}:${settings.localThumbnailPositionPercent}"
            holder.thumbnail.tag = thumbnailKey
            val bitmap = if (settings.localGenerateThumbnails) cache.get(thumbnailKey) else null
            if (bitmap != null) holder.displayBitmap(bitmap)
            else if (row.video && thumbnail && settings.localGenerateThumbnails) viewLifecycleOwner.lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    val uri = Uri.parse(url)
                    runCatching {
                        val m = MediaMetadataRetriever()
                        try {
                            m.setDataSource(context, uri)
                            val at = if (settings.localThumbnailMode == "first") 0L
                                else row.duration * settings.localThumbnailPositionPercent.coerceIn(0, 100) * 10
                            if (Build.VERSION.SDK_INT >= 27) m.getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 144, 104)
                            else m.getFrameAtTime(at)?.let { frame ->
                                Bitmap.createScaledBitmap(frame, 144, 104, true).also { if (it !== frame) frame.recycle() }
                            }
                        } finally { m.release() }
                    }.getOrNull()
                }
                if (result != null) {
                    cache.put(thumbnailKey, result)
                    if (holder.thumbnail.tag == thumbnailKey) holder.displayBitmap(result)
                }
            }
            return holder.root
        }
    }

    private inner class Holder(context: Context) {
        val root = FrameLayout(context)
        val card = MaterialCardView(context)
        private val content = LinearLayout(context)
        private val labels = LinearLayout(context)
        private var isGrid = false
        val thumbnail = ImageView(context)
        val title = TextView(context)
        val duration = TextView(context)
        val check = CheckBox(context)
        init {
            root.tag = this
            root.setPadding(0, 0, 0, dp(9))
            card.radius = dp(20).toFloat()
            card.cardElevation = 0f
            card.isDuplicateParentStateEnabled = true
            card.strokeWidth = dp(1)
            card.setStrokeColor(localStroke(card))
            root.addView(card, FrameLayout.LayoutParams(-1, -2))
            card.addView(content)
            val ripple = ColorStateList.valueOf(MaterialColors.layer(card, MaterialR.attr.colorSurface, MaterialR.attr.colorPrimary, 0.11f))
            card.foreground = RippleDrawable(ripple, null, GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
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
            content.addView(thumbnail, LinearLayout.LayoutParams(dp(58), dp(46)))
            labels.orientation = LinearLayout.VERTICAL
            labels.setPaddingRelative(dp(12), 0, 0, 0)
            title.textSize = 16f
            title.maxLines = 2
            title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            title.setTextColor(MaterialColors.getColor(title, MaterialR.attr.colorOnSurface))
            duration.textSize = 12f
            duration.setTextColor(MaterialColors.getColor(duration, MaterialR.attr.colorOnSurfaceVariant))
            labels.addView(title)
            labels.addView(duration)
            content.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            check.isClickable = false
            check.isFocusable = false
            content.addView(check)
        }

        fun layout(grid: Boolean) {
            if (grid == isGrid) return
            isGrid = grid
            content.orientation = if (grid) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            content.gravity = if (grid) Gravity.START else Gravity.CENTER_VERTICAL
            labels.setPaddingRelative(if (grid) 0 else dp(12), if (grid) dp(7) else 0, 0, 0)
            thumbnail.layoutParams = if (grid) LinearLayout.LayoutParams(-1, dp(88)) else LinearLayout.LayoutParams(dp(58), dp(46))
            labels.layoutParams = if (grid) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(0, -2, 1f)
        }

        fun displayBitmap(bitmap: Bitmap) {
            thumbnail.clearColorFilter()
            thumbnail.scaleType = ImageView.ScaleType.CENTER_CROP
            thumbnail.setImageBitmap(bitmap)
        }
    }
}
