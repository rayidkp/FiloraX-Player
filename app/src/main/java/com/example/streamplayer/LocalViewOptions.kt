package com.example.streamplayer

import android.content.Context
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup

internal class LocalViewOptions(private val context: Context, settings: AppSettings) {
    private var mode = settings.localView
    private var layout = settings.localLayout
    private var sort = settings.localSort
    private var descending = settings.localDescending
    private val fields = settings.localFields.toMutableSet()
    private fun dp(px: Int) = (px * context.resources.displayMetrics.density).toInt()
    private val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPaddingRelative(dp(22), dp(4), dp(22), dp(8))
    }
    val view = ScrollView(context).apply { addView(body) }

    init {
        group("Media view mode", listOf("tree" to "Tree", "folders" to "Folders", "videos" to "Videos"), mode) { mode = it }
        group("Media layout", listOf("list" to "List", "grid" to "Grid"), layout) { layout = it }
        var orderButtons = emptyMap<String, MaterialButton>()
        group("Sort", listOf("name" to "Title", "duration" to "Duration", "date" to "Date",
            "size" to "Size", "location" to "Location"), sort) {
            sort = it
            val (asc, desc) = localSortLabels(sort)
            orderButtons["asc"]?.text = asc
            orderButtons["desc"]?.text = desc
        }
        val (asc, desc) = localSortLabels(sort)
        orderButtons = group("", listOf("asc" to asc, "desc" to desc), if (descending) "desc" else "asc") {
            descending = it == "desc"
        }
        heading("Fields")
        val list = listOf("duration" to "Duration", "folderDuration" to "Folder duration",
            "extension" to "Extension", "path" to "Path", "playedProgress" to "Played progress", "resolution" to "Resolution",
            "size" to "Size", "thumbnail" to "Thumbnail")
        body.addView(ChipGroup(context).apply {
            chipSpacingHorizontal = dp(8)
            chipSpacingVertical = dp(4)
            list.forEach { (key, title) ->
                addView(Chip(context).apply {
                    text = title
                    isCheckable = true
                    ensureAccessibleTouchTarget(dp(48))
                    isChecked = key in fields
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) fields.add(key) else fields.remove(key)
                    }
                })
            }
        }, LinearLayout.LayoutParams(-1, -2))
    }

    fun applyTo(settings: AppSettings) = settings.copy(localView = mode, localLayout = layout,
        localSort = sort, localDescending = descending, localFields = fields.toSet())

    private fun heading(title: String) {
        body.addView(TextView(body.context).apply {
            text = title
            setTextAppearance(MaterialR.style.TextAppearance_Material3_TitleSmall)
            setPadding(0, dp(8), 0, dp(2))
        })
    }

    private fun group(
        label: String,
        choices: List<Pair<String, String>>,
        value: String,
        change: (String) -> Unit,
    ): Map<String, MaterialButton> {
        if (label.isNotEmpty()) heading(label)
        val c = body.context
        val group = MaterialButtonToggleGroup(c).apply {
            isSingleSelection = true
            isSelectionRequired = true
        }
        val values = mutableMapOf<Int, String>()
        val buttons = linkedMapOf<String, MaterialButton>()
        choices.forEach { (key, title) ->
            val segment = MaterialButton(c, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                id = View.generateViewId()
                text = title
                isAllCaps = false
                minWidth = 0
                minimumWidth = 0
            }
            values[segment.id] = key
            buttons[key] = segment
            if (choices.size <= 3) group.addView(segment, LinearLayout.LayoutParams(0, -2, 1f))
            else group.addView(segment)
        }
        group.check(values.entries.firstOrNull { it.value == value }?.key ?: values.keys.first())
        group.addOnButtonCheckedListener { _, id, checked -> if (checked) values[id]?.let(change) }
        if (choices.size <= 3) body.addView(group, LinearLayout.LayoutParams(-1, -2))
        else body.addView(HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            addView(group)
        }, LinearLayout.LayoutParams(-1, -2))
        return buttons
    }
}
