package com.example.streamplayer

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.R as MaterialR
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch

/** Compact grouped rows shared by Player interface and Gestures. */
internal class SettingsDetailRows(private val context: Context) {
    private val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPaddingRelative(dp(18), dp(6), dp(18), dp(8))
    }
    val scroll = NestedScrollView(context).apply {
        addView(body, ViewGroup.LayoutParams(-1, -2))
    }
    private val surface = MaterialColors.getColor(body, MaterialR.attr.colorSurface)
    private val ink = MaterialColors.getColor(body, MaterialR.attr.colorOnSurface)
    private val muted = MaterialColors.getColor(body, MaterialR.attr.colorOnSurfaceVariant)
    private val accent = MaterialColors.getColor(body, androidx.appcompat.R.attr.colorPrimary)
    private lateinit var cardBody: LinearLayout

    fun group(title: String) {
        body.addView(label(title, 13f, accent, true).apply {
            setPaddingRelative(dp(10), dp(12), dp(10), dp(6))
            ViewCompat.setAccessibilityHeading(this, true)
        })
        cardBody = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        body.addView(MaterialCardView(context).apply {
            radius = dp(18).toFloat()
            cardElevation = 0f
            strokeWidth = 0
            setCardBackgroundColor(MaterialColors.layer(surface, ink, .065f))
            addView(cardBody)
        }, LinearLayout.LayoutParams(-1, -2))
    }

    fun toggle(title: String, initial: Boolean, changed: (Boolean) -> Unit) {
        val row = row()
        val text = itemText(row, title, "")
        text.first.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val control = MaterialSwitch(context).apply {
            isChecked = initial
            contentDescription = title
            setOnCheckedChangeListener { _, checked -> changed(checked) }
        }
        row.addView(control)
        row.setOnClickListener { control.toggle() }
        row.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun action(title: String, value: String, tapped: (TextView) -> Unit) {
        val row = row()
        val summary = itemText(row, title, value).second
        row.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_settings_chevron)
            imageTintList = ColorStateList.valueOf(muted)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        row.setOnClickListener { tapped(summary) }
        row.isFocusable = true
    }

    private fun row(): LinearLayout {
        if (cardBody.childCount > 0) cardBody.addView(View(context).apply {
            setBackgroundColor(MaterialColors.layer(surface, ink, .12f))
        }, LinearLayout.LayoutParams(-1, dp(1)).apply { marginStart = dp(12); marginEnd = dp(12) })
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(57)
            setPaddingRelative(dp(14), dp(7), dp(14), dp(7))
            val ripple = TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) {
                setBackgroundResource(ripple.resourceId)
            }
            cardBody.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun itemText(row: LinearLayout, title: String, value: String): Pair<LinearLayout, TextView> {
        val summary = label(value, 13f, muted).apply { if (value.isEmpty()) visibility = View.GONE }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(title, 16f, ink, true))
            addView(summary)
        }
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        return texts to summary
    }

    private fun label(value: String, size: Float, color: Int, medium: Boolean = false) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun dp(amount: Int) = (amount * context.resources.displayMetrics.density + .5f).toInt()
}
