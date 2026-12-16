package com.example.streamplayer

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder

internal object SettingsAbout {
    private const val REPO = "https://github.com/rayidkp/FiloraX-Player"
    private const val UPDATES_HANDLE = "tgfiloraX"
    private const val UPDATES = "https://t.me/$UPDATES_HANDLE"

    @Suppress("DEPRECATION")
    fun show(root: LinearLayout) {
        val context = root.context
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        val primaryContainer = MaterialColors.getColor(root, MaterialR.attr.colorPrimaryContainer)
        val onPrimaryContainer = MaterialColors.getColor(root, MaterialR.attr.colorOnPrimaryContainer)
        val surface = MaterialColors.getColor(root, MaterialR.attr.colorSurface)
        val accent = MaterialColors.getColor(root, androidx.appcompat.R.attr.colorPrimary)
        fun dp(size: Int) = (context.resources.displayMetrics.density * size + .5f).toInt()
        fun title(value: String, size: Float) = TextView(context).apply {
            text = value
            textSize = size
            setTextColor(onPrimaryContainer)
            gravity = Gravity.CENTER
        }
        val hero = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(26), dp(20), dp(25))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(
                MaterialColors.layer(primaryContainer, accent, .11f),
                MaterialColors.layer(primaryContainer, surface, .22f),
            )).apply { cornerRadius = dp(26).toFloat() }
            addView(ImageView(context).apply {
                setImageResource(context.applicationInfo.icon)
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(58), dp(58)).apply { bottomMargin = dp(10) })
            addView(title(context.getString(R.string.app_name), 24f).apply {
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            })
            if (version.isNotEmpty()) addView(title("Version $version", 14f))
        }
        root.addView(hero, LinearLayout.LayoutParams(-1, -2))
        fun open(url: String) {
            try {
                val target = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
                val chooser = Intent.createChooser(target, null).putExtra(
                    Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java)),
                )
                context.startActivity(chooser)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, "No app available to open this link", Toast.LENGTH_SHORT).show()
            }
        }
        val links = SettingsDetailRows(context)
        links.group("Project")
        links.action("Libraries", "Open-source components") {
            MaterialAlertDialogBuilder(context).setTitle("Libraries")
                .setMessage("AndroidX (including Media3 and DataStore)\nMaterial Components for Android\nKotlin and Kotlin coroutines\n\nApache License 2.0")
                .setPositiveButton("Done", null).show()
        }
        links.action("GitHub", "Source code and releases") { open(REPO) }
        links.action("Official updates", "@$UPDATES_HANDLE") { open(UPDATES) }
        // The surrounding Settings page already owns vertical scrolling.
        val content = links.scroll.getChildAt(0)
        links.scroll.removeView(content)
        content.setPaddingRelative(0, dp(2), 0, dp(8))
        root.addView(content, LinearLayout.LayoutParams(-1, -2))
    }
}
