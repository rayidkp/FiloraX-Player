package com.example.streamplayer

import android.content.Context
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.PopupMenu
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import java.util.Locale

internal class MediaLibraryRows<T>(
    private val key: (T) -> Any,
    private val title: (T) -> String,
    private val detail: (T) -> String,
    private val onClick: (T, Int) -> Unit,
    private val onMenu: (View, T, Int) -> Unit
) : RecyclerView.Adapter<MediaLibraryRows.Holder>() {
    private val rows = mutableListOf<T>()

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.libraryRowTitle)
        val detail: TextView = view.findViewById(R.id.libraryRowDetail)
        val menu: ImageButton = view.findViewById(R.id.libraryRowMenu)
    }

    override fun getItemCount(): Int = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_media_library, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = rows[position]
        holder.title.text = title(item)
        holder.detail.text = detail(item)
        holder.detail.isVisible = holder.detail.text.isNotEmpty()
        holder.itemView.setOnClickListener { dispatch(holder, onClick) }
        holder.menu.setOnClickListener { anchor ->
            dispatch(holder) { value, index -> onMenu(anchor, value, index) }
        }
    }

    private fun dispatch(holder: Holder, action: (T, Int) -> Unit) {
        val index = holder.bindingAdapterPosition
        rows.getOrNull(index)?.let { action(it, index) }
    }

    fun submit(next: List<T>) {
        if (rows == next) return
        val previous = rows.toList()
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = previous.size
            override fun getNewListSize() = next.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int) =
                key(previous[oldItemPosition]) == key(next[newItemPosition])
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int) =
                previous[oldItemPosition] == next[newItemPosition]
        })
        rows.clear()
        rows.addAll(next)
        diff.dispatchUpdatesTo(this)
    }

    fun at(index: Int): T? = rows.getOrNull(index)
    fun snapshot(): List<T> = rows.toList()

    fun move(from: Int, to: Int): Boolean {
        if (from !in rows.indices || to !in rows.indices || from == to) return false
        rows.add(to, rows.removeAt(from))
        notifyItemMoved(from, to)
        return true
    }
}

internal fun Context.libraryButton(label: String, action: (View) -> Unit): MaterialButton =
    MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
        text = label
        setAllCaps(false)
        setOnClickListener { action(it) }
    }

internal fun View.libraryMenu(vararg entries: Pair<String, () -> Unit>) {
    PopupMenu(context, this).apply {
        entries.forEachIndexed { index, entry -> menu.add(0, index, index, entry.first) }
        setOnMenuItemClickListener { item -> entries[item.itemId].second(); true }
        show()
    }
}

internal fun StreamEntry.libraryTitle(): String =
    title.ifBlank { Uri.parse(url).lastPathSegment?.takeUnless { it.isBlank() } ?: "Stream" }

internal fun StreamEntry.librarySource(): String {
    val uri = Uri.parse(url)
    if (uri.scheme == "content" || uri.scheme == "file") return ""
    return uri.host.orEmpty()
}

internal fun libraryDuration(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) / 1000).toInt()
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.ROOT, "%02d:%02d", m, s)
}
