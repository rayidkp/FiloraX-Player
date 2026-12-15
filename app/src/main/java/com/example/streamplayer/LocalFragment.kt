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
import android.util.Size
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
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
    private data class Row(val item: StreamEntry, val duration: Long = 0, val date: Long = 0, val video: Boolean = false)
    private val store get() = StreamStore.get(requireContext())
    private val host get() = requireActivity() as MainActivity
    private val picked = mutableSetOf<String>()
    private var selecting = false
    private var adapter: Rows? = null
    private var reload: Job? = null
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
        selecting = savedInstanceState?.getBoolean("localSelecting") ?: false
        picked.addAll(savedInstanceState?.getStringArrayList("localSelection").orEmpty())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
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
        action(button("Browse") { documents.launch(arrayOf("video/*", "audio/*")) })
        action(button("Scan") {
            val request = if (Build.VERSION.SDK_INT >= 33)
                arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
            else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            val absent = request.filterNot { allowed(c, it) }
            if (absent.isEmpty()) refresh() else permissions.launch(absent.toTypedArray())
        })
        action(button("Sort") { v ->
            PopupMenu(c, v).apply {
                menu.add("Name")
                menu.add("Date")
                setOnMenuItemClickListener { option ->
                    val sort = if (option.title == "Date") "date" else "name"
                    store.mutate { it.copy(settings = it.settings.copy(localSort = sort)) }
                    true
                }
                show()
            }
        })
        selectButton = button("Select") {
            selecting = !selecting
            if (!selecting) picked.clear()
            syncSelection()
        }
        addButton = button("Add to playlist") {
            val entries = adapter?.items.orEmpty().filter { it.item.url in picked }.map { it.item }
            if (entries.isNotEmpty()) host.addToPlaylist(entries)
        }
        action(selectButton)
        actions.addView(controls, LinearLayout.LayoutParams(-1, -2))
        addButton.setTextColor(MaterialColors.getColor(addButton, MaterialR.attr.colorPrimary))
        actions.addView(addButton, LinearLayout.LayoutParams(-1, -2))
        card.addView(actions)
        box.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
        val rows = Rows(c)
        adapter = rows
        box.addView(ListView(c).apply {
            this.adapter = rows
            divider = null
            dividerHeight = 0
            setSelector(android.R.color.transparent)
            clipToPadding = false
            setPadding(0, 0, 0, dp(20))
            isVerticalScrollBarEnabled = false
            setOnItemClickListener { _, _, i, _ ->
                val row = rows.items.getOrNull(i) ?: return@setOnItemClickListener
                if (selecting) {
                    if (!picked.add(row.item.url)) picked.remove(row.item.url)
                    syncSelection()
                } else host.playEntries(listOf(row.item))
            }
            setOnItemLongClickListener { _, _, i, _ ->
                rows.items.getOrNull(i)?.let {
                    selecting = true
                    picked.add(it.item.url)
                    syncSelection()
                }
                true
            }
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        return box
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        syncSelection()
        viewLifecycleOwner.lifecycleScope.launch {
            var previousLocal: List<StreamEntry>? = null
            var previousSort: String? = null
            store.state.collect { state ->
                if (previousLocal != state.local || previousSort != state.settings.localSort) {
                    previousLocal = state.local
                    previousSort = state.settings.localSort
                    refresh()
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
        super.onDestroyView()
    }

    private fun syncSelection() {
        if (adapter == null) return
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
                val titleOrder = compareBy<Row> { it.item.title.lowercase(Locale.ROOT) }
                seen.values.sortedWith(if (state.settings.localSort == "date") compareByDescending<Row> { it.date }.then(titleOrder) else titleOrder)
            }
            adapter?.items = rows
            syncSelection()
        }
    }

    private fun scan(c: Context, base: Uri, video: Boolean): List<Row> = runCatching {
        val cols = arrayOf("_id", "_display_name", "duration", "date_modified")
        val results = mutableListOf<Row>()
        c.contentResolver.query(base, cols, null, null, null)?.use { cur ->
            while (cur.moveToNext()) {
                val url = ContentUris.withAppendedId(base, cur.getLong(0)).toString()
                results.add(Row(StreamEntry(id = url, url = url, title = cur.getString(1).orEmpty().ifBlank { "Media" }),
                    cur.getLong(2), cur.getLong(3) * 1000, video))
            }
        }
        results
    }.getOrDefault(emptyList())

    private fun readDocument(c: Context, entry: StreamEntry): Row {
        val uri = Uri.parse(entry.url)
        val name = runCatching {
            c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        val video = runCatching { c.contentResolver.getType(uri)?.startsWith("video/") }.getOrNull() ?: false
        val meta = runCatching {
            val m = MediaMetadataRetriever()
            try {
                m.setDataSource(c, uri)
                val duration = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                val raw = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
                val date = if (raw != null) runCatching {
                    java.text.SimpleDateFormat("yyyyMMdd'T'HHmmss.SSSX", Locale.ROOT).parse(raw)?.time ?: 0
                }.getOrDefault(0) else 0
                duration to date
            } finally { m.release() }
        }.getOrDefault(0L to 0L)
        return Row(entry.copy(title = entry.title.ifBlank { name ?: uri.lastPathSegment ?: "Media" }), meta.first, meta.second, video)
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
            holder.duration.text = if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
                else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
            holder.check.visibility = if (selecting) View.VISIBLE else View.GONE
            holder.check.isChecked = row.item.url in picked
            holder.card.setCardBackgroundColor(if (holder.check.isChecked) {
                MaterialColors.layer(holder.card, MaterialR.attr.colorSurface, MaterialR.attr.colorPrimary, 0.14f)
            } else localFill(holder.card))
            val url = row.item.url
            holder.thumbnail.tag = url
            holder.thumbnail.setImageResource(if (row.video) fallbackVideo else fallbackAudio)
            holder.thumbnail.scaleType = ImageView.ScaleType.CENTER_INSIDE
            holder.thumbnail.setColorFilter(MaterialColors.getColor(holder.thumbnail, MaterialR.attr.colorOnSurfaceVariant))
            val bitmap = cache.get(url)
            if (bitmap != null) holder.displayBitmap(bitmap)
            else if (row.video) viewLifecycleOwner.lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    val uri = Uri.parse(url)
                    val loaded = if (Build.VERSION.SDK_INT >= 29) runCatching {
                        context.contentResolver.loadThumbnail(uri, Size(144, 104), null)
                    }.getOrNull() else null
                    loaded ?: runCatching {
                        val m = MediaMetadataRetriever()
                        try {
                            m.setDataSource(context, uri)
                            if (Build.VERSION.SDK_INT >= 27) m.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 144, 104)
                            else m.getFrameAtTime(0)?.let { frame ->
                                Bitmap.createScaledBitmap(frame, 144, 104, true).also { if (it !== frame) frame.recycle() }
                            }
                        } finally { m.release() }
                    }.getOrNull()
                }
                if (result != null) {
                    cache.put(url, result)
                    if (holder.thumbnail.tag == url) holder.displayBitmap(result)
                }
            }
            return holder.root
        }
    }

    private inner class Holder(context: Context) {
        val root = FrameLayout(context)
        val card = MaterialCardView(context)
        private val content = LinearLayout(context)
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
            val labels = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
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

        fun displayBitmap(bitmap: Bitmap) {
            thumbnail.clearColorFilter()
            thumbnail.scaleType = ImageView.ScaleType.CENTER_CROP
            thumbnail.setImageBitmap(bitmap)
        }
    }
}
