package com.example.streamplayer

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatDialog
import androidx.core.view.ViewCompat
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.roundToInt

/** One dialog with a persistent header, so the same menu fits short landscape windows. */
internal class PlayerOptionsPanel(private val context: Context) {
    data class Group(val name: String, @DrawableRes val icon: Int, val actions: List<Action>)
    data class Action(val name: String, val opensPanel: Boolean, val run: () -> Unit)

    fun show(groups: List<Group>, info: Action? = null) {
        val builder = MaterialAlertDialogBuilder(context)
        val themed = builder.context
        val surface = MaterialColors.getColor(themed, MaterialR.attr.colorSurface, 0xFF18181B.toInt())
        val ink = MaterialColors.getColor(themed, MaterialR.attr.colorOnSurface, 0xFFFFFFFF.toInt())
        val subtle = MaterialColors.getColor(themed, MaterialR.attr.colorOnSurfaceVariant, ink)
        val primary = MaterialColors.getColor(themed, androidx.appcompat.R.attr.colorPrimary, ink)
        val root = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        val header = LinearLayout(themed).apply { gravity = Gravity.CENTER_VERTICAL }
        val title = TextView(themed).apply {
            textSize = 20f
            setTextColor(ink)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            ViewCompat.setAccessibilityHeading(this, true)
        }
        val nav = ImageButton(themed).apply {
            imageTintList = ColorStateList.valueOf(subtle)
            scaleType = ImageView.ScaleType.CENTER
            setBackgroundResource(selectable(themed))
        }
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(nav, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(header, LinearLayout.LayoutParams(-1, -2))
        val list = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(MaterialColors.layer(surface, ink, .055f))
                cornerRadius = dp(16).toFloat()
            }
            clipToOutline = true
        }
        val scroll = ScrollView(themed).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            addView(list)
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2, 1f))
        val dialog = builder.setView(root).create()

        fun row(label: String, @DrawableRes icon: Int, arrow: Boolean, click: () -> Unit): View {
            val row = LinearLayout(themed).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setPadding(dp(13), dp(6), dp(13), dp(6))
                setBackgroundResource(selectable(themed))
                isFocusable = true
                setOnClickListener { click() }
            }
            if (icon != 0) {
                row.addView(ImageView(themed).apply {
                    setImageResource(icon)
                    imageTintList = ColorStateList.valueOf(primary)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(24), dp(24)).also { it.marginEnd = dp(13) })
            }
            row.addView(TextView(themed).apply {
                text = label
                textSize = 15f
                setTextColor(ink)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (arrow) row.addView(ImageView(themed).apply {
                setImageResource(R.drawable.ic_settings_chevron)
                imageTintList = ColorStateList.valueOf(subtle)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(18), dp(18)).also { it.marginStart = dp(8) })
            return row
        }

        val back = object : androidx.activity.OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = render(null)
            fun render(group: Group?) {
                isEnabled = group != null
                title.text = group?.name ?: "Playback options"
                nav.setImageResource(if (group == null) R.drawable.player_ic_options_close else R.drawable.player_ic_back)
                nav.contentDescription = if (group == null) "Close playback options" else "Back to playback options"
                nav.setOnClickListener { if (group == null) dialog.dismiss() else render(null) }
                list.removeAllViews()
                if (group == null) {
                    groups.forEach { list.addView(row(it.name, it.icon, true) { render(it) }) }
                    info?.let { action ->
                        list.addView(row(action.name, R.drawable.ic_settings, true) {
                            dialog.dismiss()
                            action.run()
                        })
                    }
                } else {
                    group.actions.forEach { entry ->
                        list.addView(row(entry.name, 0, entry.opensPanel) {
                            dialog.dismiss()
                            entry.run()
                        })
                    }
                }
                scroll.scrollTo(0, 0)
            }
        }
        (dialog as AppCompatDialog).onBackPressedDispatcher.addCallback(back)
        back.render(null)
        dialog.show()
    }

    private fun selectable(context: Context): Int = TypedValue().let {
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
        it.resourceId
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()
}
