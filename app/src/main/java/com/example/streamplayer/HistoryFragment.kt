package com.example.streamplayer

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.material.R as MaterialR
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors

class HistoryFragment : Fragment(R.layout.fragment_history) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val host = requireActivity() as MainActivity
        val context = requireContext().applicationContext
        val store = StreamStore.get(context)
        val locked = view.findViewById<MaterialCardView>(R.id.historyLockedCard)
        locked.radius = dp(20)
        locked.cardElevation = 0f
        locked.strokeWidth = dp(1).toInt()
        locked.setCardBackgroundColor(MaterialColors.layer(locked, MaterialR.attr.colorSurface, MaterialR.attr.colorOnSurface, 0.045f))
        locked.setStrokeColor(MaterialColors.layer(locked, MaterialR.attr.colorSurface, MaterialR.attr.colorOnSurface, 0.09f))
        locked.rippleColor = ColorStateList.valueOf(
            MaterialColors.layer(locked, MaterialR.attr.colorSurface, androidx.appcompat.R.attr.colorPrimary, 0.11f)
        )
        locked.contentDescription = view.findViewById<TextView>(R.id.historyLockedLabel).text
        locked.setOnClickListener { host.openLockedFolder() }
        view.findViewById<View>(R.id.historyLockedIcon).background = GradientDrawable().apply {
            cornerRadius = dp(14)
            setColor(MaterialColors.layer(locked, MaterialR.attr.colorSurface, androidx.appcompat.R.attr.colorPrimary, 0.13f))
        }
        val compose = view.findViewById<ComposeView>(R.id.historyContent)
        compose.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        compose.setContent {
            val state by store.state.collectAsStateWithLifecycle()
            val ready by store.ready.collectAsStateWithLifecycle()
            val rows = state.history.filterNot { it.entry.referencesVault(context) }
            HistoryContent(
                host = compose, settings = state.settings, rows = rows, ready = ready,
                onPlay = { host.playFromHome(it.entry) },
                onAdd = { host.addToPlaylist(listOf(it.entry)) },
                onRemove = { row ->
                    store.mutate { current ->
                        current.copy(history = current.history.filterNot {
                            it.entry.url == row.entry.url && it.playedAt == row.playedAt
                        })
                    }
                },
                onClear = { store.mutate { it.copy(history = emptyList()) } },
                onEnableHistory = { enabled ->
                    store.mutate { current ->
                        current.copy(
                            settings = current.settings.copy(localWatchHistory = enabled),
                            history = if (enabled) current.history else emptyList(),
                        )
                    }
                },
            )
        }
    }

    private fun dp(value: Int) = value * resources.displayMetrics.density
}
