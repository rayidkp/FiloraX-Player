package com.example.streamplayer

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors

/** Contextual actions for ordinary library videos. No vault or media-provider policy lives here. */
internal class LocalSelectionChrome(
    private val context: Context,
    close: () -> Unit,
    selectAll: () -> Unit,
    play: () -> Unit,
    add: () -> Unit,
    addToVault: () -> Unit,
    rename: () -> Unit,
    share: () -> Unit,
    details: () -> Unit,
) {
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density + .5f).toInt()

    private fun button(label: String, icon: Int, action: () -> Unit) =
        MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = label
            isAllCaps = false
            minHeight = dp(48)
            minimumHeight = dp(48)
            cornerRadius = dp(24)
            strokeWidth = 0
            setSingleLine(true)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            setIconResource(icon)
            iconSize = dp(19)
            iconPadding = dp(6)
            val foreground = MaterialColors.getColor(this, MaterialR.attr.colorOnSurface)
            setTextColor(foreground)
            iconTint = ColorStateList.valueOf(foreground)
            backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(this, MaterialR.attr.colorSurfaceContainerHigh))
            setOnClickListener { action() }
        }

    private val closeButton = button("", R.drawable.player_ic_options_close, close)
    private val allButton = button("Select all", R.drawable.ic_audio_track_checked, selectAll)
    private val playButton = button("Play", R.drawable.ic_play, play)
    private val addButton = button("Add to playlist", R.drawable.ic_playlist_add, add)
    private val vaultButton = button("Add to Locked Folder", R.drawable.ic_locked_folder, addToVault)
    private val renameButton = button("Rename", android.R.drawable.ic_menu_edit, rename)
    private val shareButton = button("Share", android.R.drawable.ic_menu_share, share)
    private val detailsButton = button("Details", android.R.drawable.ic_menu_info_details, details)

    val top = LinearLayout(context).apply {
        visibility = View.GONE
        gravity = Gravity.CENTER_VERTICAL
        setPaddingRelative(0, 0, 0, dp(4))
        addView(closeButton, LinearLayout.LayoutParams(-2, -2))
        addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
        addView(allButton, LinearLayout.LayoutParams(-2, -2))
    }

    val bottom = HorizontalScrollView(context).apply {
        visibility = View.GONE
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        setPaddingRelative(dp(12), dp(5), dp(12), dp(5))
        setBackgroundColor(MaterialColors.getColor(this, MaterialR.attr.colorSurfaceContainer))
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            listOf(playButton, addButton, vaultButton, renameButton, shareButton, detailsButton).forEach { button ->
                addView(button, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(7) })
            }
        })
    }

    fun update(active: Boolean, selected: Int, total: Int, canRename: Boolean, canShare: Boolean, canAddToVault: Boolean) {
        top.visibility = if (active) View.VISIBLE else View.GONE
        bottom.visibility = top.visibility
        closeButton.text = "$selected/$total Selected"
        closeButton.contentDescription = "$selected of $total selected. Exit selection"
        allButton.text = if (total > 0 && selected == total) "Deselect all" else "Select all"
        allButton.isEnabled = total > 0
        playButton.isEnabled = selected > 0
        addButton.isEnabled = selected > 0
        vaultButton.visibility = if (canAddToVault) View.VISIBLE else View.GONE
        renameButton.visibility = if (canRename) View.VISIBLE else View.GONE
        shareButton.isEnabled = canShare
        detailsButton.visibility = if (selected == 1) View.VISIBLE else View.GONE
    }
}
