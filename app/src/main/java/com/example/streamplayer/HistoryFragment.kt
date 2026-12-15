package com.example.streamplayer

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.R as MaterialR
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

class HistoryFragment : Fragment(R.layout.fragment_history) {
    private val host get() = requireActivity() as MainActivity
    private val store get() = StreamStore.get(requireContext())
    private lateinit var adapter: MediaLibraryRows<HistoryEntry>

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val context = requireContext()
        val locked = view.findViewById<MaterialCardView>(R.id.historyLockedCard)
        styleCard(locked)
        locked.contentDescription = view.findViewById<TextView>(R.id.historyLockedLabel).text
        locked.setOnClickListener { host.openLockedFolder() }
        val lockedIcon = view.findViewById<View>(R.id.historyLockedIcon)
        lockedIcon.background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(MaterialColors.layer(locked, MaterialR.attr.colorSurface, androidx.appcompat.R.attr.colorPrimary, 0.13f))
        }
        val bar = view.findViewById<LinearLayout>(R.id.historyToolbar)
        bar.addView(TextView(context).apply {
            text = "History"
            ViewCompat.setAccessibilityHeading(this, true)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val clear = context.libraryButton("Clear all") {
            MaterialAlertDialogBuilder(context)
                .setTitle("Clear history?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear") { _, _ -> store.mutate { it.copy(history = emptyList()) } }
                .show()
        }
        bar.addView(clear)
        val dateFormat = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        adapter = MediaLibraryRows(
            key = { it.entry.id },
            title = { it.entry.libraryTitle() },
            detail = { row ->
                val at = dateFormat.format(Date(row.playedAt))
                val pos = row.positionMs
                if (pos >= 1000) "$at · ${libraryDuration(pos)}" else at
            },
            onClick = { item, _ -> host.playFromHome(item.entry) },
            onMenu = { anchor, item, _ ->
                anchor.libraryMenu(
                    "Play" to { host.playFromHome(item.entry) },
                    "Add to playlist" to { host.addToPlaylist(listOf(item.entry)) },
                    "Remove" to { remove(item) }
                )
            }
        )
        val rows = view.findViewById<RecyclerView>(R.id.historyRows)
        rows.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) {
                if (view is MaterialCardView) styleCard(view)
            }

            override fun onChildViewDetachedFromWindow(view: View) = Unit
        })
        rows.layoutManager = LinearLayoutManager(context)
        rows.adapter = adapter
        helper.attachToRecyclerView(rows)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                store.state.collect { state ->
                    clear.isEnabled = state.history.isNotEmpty()
                    adapter.submit(state.history)
                }
            }
        }
    }

    private fun styleCard(card: MaterialCardView) {
        card.radius = dp(20).toFloat()
        card.cardElevation = 0f
        card.strokeWidth = dp(1)
        card.setCardBackgroundColor(MaterialColors.layer(card, MaterialR.attr.colorSurface, MaterialR.attr.colorOnSurface, 0.045f))
        card.setStrokeColor(MaterialColors.layer(card, MaterialR.attr.colorSurface, MaterialR.attr.colorOnSurface, 0.09f))
        card.rippleColor = ColorStateList.valueOf(
            MaterialColors.layer(card, MaterialR.attr.colorSurface, androidx.appcompat.R.attr.colorPrimary, 0.11f)
        )
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onDestroyView() {
        helper.attachToRecyclerView(null)
        super.onDestroyView()
    }

    private fun remove(entry: HistoryEntry) {
        store.mutate { state ->
            state.copy(history = state.history.filterNot {
                it.entry.id == entry.entry.id && it.playedAt == entry.playedAt
            })
        }
    }

    private val helper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
        0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
    ) {
        override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder) = false
        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {
            adapter.at(holder.bindingAdapterPosition)?.let { entry ->
                adapter.submit(adapter.snapshot().filterNot { it == entry })
                remove(entry)
            }
        }
    })
}
