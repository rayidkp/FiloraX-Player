package com.example.streamplayer

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.google.android.material.R as MaterialR
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import kotlin.math.roundToInt

/** Styling for the Playlist tab only; library and playback behavior stays in its fragment. */
internal class PlaylistChrome(
    private val root: LinearLayout,
    choose: () -> Unit,
    options: (View) -> Unit,
    create: () -> Unit,
    importPlaylist: () -> Unit,
    playAll: () -> Unit,
    shuffle: () -> Unit,
    repeat: (View) -> Unit,
) {
    private val context = root.context
    private val surface = MaterialColors.getColor(root, MaterialR.attr.colorSurface)
    private val ink = MaterialColors.getColor(root, MaterialR.attr.colorOnSurface)
    private val muted = MaterialColors.getColor(root, MaterialR.attr.colorOnSurfaceVariant)
    private val accent = MaterialColors.getColor(root, androidx.appcompat.R.attr.colorPrimary)
    private val border = MaterialColors.layer(surface, ink, .09f)
    private val fill = MaterialColors.layer(surface, ink, .045f)
    private val touch = MaterialColors.layer(fill, accent, .12f)

    private val name = text("", 16f, ink, bold = true)
    private val count = text("", 13f, muted)
    private val selector = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(64)
        setPaddingRelative(dp(14), dp(9), dp(9), dp(9))
        background = pressBackground()
        setOnClickListener { choose() }
        isFocusable = true
        a11yButton()
        addView(badge(R.drawable.ic_playlist))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            name.maxLines = 2
            name.ellipsize = TextUtils.TruncateAt.END
            addView(name)
            addView(count)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(icon(R.drawable.ic_playlist_expand, muted, 20))
    }

    private val collection = card().apply {
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(selector, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(ImageButton(context).apply {
                setImageResource(R.drawable.ic_library_more)
                imageTintList = ColorStateList.valueOf(muted)
                contentDescription = "Playlist options"
                background = pressBackground()
                setOnClickListener { options(it) }
            }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(4) })
        })
    }

    private val manage = card().apply {
        addView(actions(
            action("New playlist", R.drawable.ic_playlist_add, accent) { create() },
            action("Import", R.drawable.ic_playlist_import, muted) { importPlaylist() },
        ))
    }

    private val repeatAction = action("Repeat: Off", R.drawable.player_ic_repeat, muted, repeat)
    private val playback = card().apply {
        addView(actions(
            action("Play all", R.drawable.ic_play, accent) { playAll() },
            action("Shuffle", R.drawable.player_ic_shuffle, muted) { shuffle() },
            repeatAction,
        ))
    }

    private val tracks = text("Tracks", 13f, muted, bold = true).apply {
        setPaddingRelative(dp(4), dp(2), dp(4), dp(8))
        ViewCompat.setAccessibilityHeading(this, true)
    }
    private val emptyText = text("", 15f, muted)
    private val empty = card().apply {
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPaddingRelative(dp(14), dp(8), dp(14), dp(8))
            addView(badge(R.drawable.ic_playlist))
            addView(emptyText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        })
    }

    init {
        insert(collection)
        insert(manage)
        insert(playback)
        root.addView(tracks)
        insert(empty)
    }

    fun render(playlist: StreamPlaylist?, playlistCount: Int, ready: Boolean) {
        val numberOfTracks = playlist?.items?.size ?: 0
        val hasTracks = numberOfTracks > 0
        collection.isVisible = playlist != null
        manage.isVisible = ready
        playback.isVisible = hasTracks
        tracks.isVisible = hasTracks
        empty.isVisible = ready && !hasTracks
        emptyText.text = if (playlist == null) "No playlists yet" else "No tracks yet"
        if (playlist != null) {
            name.text = playlist.name
            count.text = when (numberOfTracks) {
                1 -> "1 track"
                else -> "$numberOfTracks tracks"
            }
            selector.contentDescription = "${playlist.name}, ${count.text}, switch playlist"
            // One playlist still has a usable selector; the picker visibly identifies the active list.
            selector.isEnabled = playlistCount > 0
        }
    }

    fun repeatLabel(label: String, active: Boolean) {
        repeatAction.text = label
        repeatAction.setTextColor(if (active) accent else muted)
        repeatAction.compoundDrawablesRelative.firstOrNull()?.setTint(if (active) accent else muted)
    }

    fun styleTrack(view: View) {
        (view as? MaterialCardView)?.apply {
            radius = dp(16).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1).coerceAtLeast(1)
            setStrokeColor(border)
            setCardBackgroundColor(fill)
            rippleColor = ColorStateList.valueOf(touch)
        }
    }

    private fun insert(card: View) {
        root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(8) })
    }

    private fun actions(vararg buttons: TextView) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(58)
        setPaddingRelative(dp(4), dp(2), dp(4), dp(2))
        buttons.forEach { button ->
            addView(button, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    private fun action(title: String, @DrawableRes drawable: Int, color: Int, click: (View) -> Unit) =
        text(title, 13f, color, bold = true).apply {
            minHeight = dp(50)
            maxLines = 2
            gravity = Gravity.CENTER
            background = pressBackground()
            setPaddingRelative(dp(8), dp(6), dp(8), dp(6))
            val symbol = context.getDrawable(drawable)?.mutate()?.apply {
                setBounds(0, 0, dp(17), dp(17))
                setTint(color)
            }
            setCompoundDrawablesRelative(symbol, null, null, null)
            compoundDrawablePadding = dp(4)
            setOnClickListener { click(it) }
            isFocusable = true
            a11yButton()
        }

    private fun card() = MaterialCardView(context).apply {
        radius = dp(20).toFloat()
        clipToOutline = true
        cardElevation = 0f
        strokeWidth = dp(1).coerceAtLeast(1)
        setStrokeColor(border)
        setCardBackgroundColor(fill)
    }

    private fun badge(@DrawableRes drawable: Int) = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(MaterialColors.layer(surface, accent, .14f))
        }
        layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(12) }
        addView(icon(drawable, accent, 22), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private fun icon(@DrawableRes drawable: Int, tint: Int, size: Int) = ImageView(context).apply {
        setImageResource(drawable)
        imageTintList = ColorStateList.valueOf(tint)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun text(label: String, size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = label
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun View.a11yButton() {
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Button"
            }
        }
    }

    private fun pressBackground() = RippleDrawable(ColorStateList.valueOf(touch), null, ColorDrawable(android.graphics.Color.WHITE))
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
}
