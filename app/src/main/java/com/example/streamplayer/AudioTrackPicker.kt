package com.example.streamplayer

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal data class SubtitleDelayControl(val millis: Int, val apply: (Int) -> Unit)

@OptIn(UnstableApi::class)
internal object AudioTrackPicker {
    private data class Item(val name: String, val group: Tracks.Group? = null, val index: Int = -1, val disable: Boolean = false)

    fun show(
        host: PlayerActivity, player: Player, type: Int,
        openLocal: (() -> Unit)? = null, delay: SubtitleDelayControl? = null,
    ): Dialog {
        val text = type == C.TRACK_TYPE_TEXT
        val expectedMediaId = player.currentMediaItem?.mediaId
        val expectedMediaIndex = player.currentMediaItemIndex
        val canSelect = player.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)
        val items = buildList {
            for (group in player.currentTracks.groups.filter { canSelect && it.type == type }) {
                for (i in 0 until group.length) {
                    if (!group.isTrackSupported(i)) continue
                    val format = group.getTrackFormat(i)
                    val ordinal = size + 1
                    add(Item(if (text) TrackLabels.subtitle(format, ordinal) else TrackLabels.audio(format, ordinal), group, i))
                }
            }
            if (isNotEmpty()) {
                add(Item("Disable", disable = true))
                add(Item("Auto"))
            }
        }
        val params = player.trackSelectionParameters
        val override = params.overrides.values.firstOrNull { it.mediaTrackGroup.type == type }
        val checked = if (type in params.disabledTrackTypes) items.indexOfFirst { it.disable } else items.indexOfFirst {
            val group = it.group ?: return@indexOfFirst false
            override != null && group.mediaTrackGroup == override.mediaTrackGroup && it.index in override.trackIndices
        }.takeIf { it >= 0 } ?: items.lastIndex

        val title = when {
            text && items.isEmpty() -> "Subtitle options"
            text -> "Select subtitle track"
            else -> "Select audio track"
        }
        val card = TrackPanel(host, title)
        if (!text && items.isEmpty()) card.addEmpty("No audio tracks available")
        val audioRows = mutableListOf<Pair<androidx.media3.common.Format, MaterialRadioButton>>()
        items.forEachIndexed { index, item ->
            val row = card.addRadio(item.name, index == checked) {
                if (player.currentMediaItem?.mediaId != expectedMediaId || player.currentMediaItemIndex != expectedMediaIndex ||
                    !player.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS) ||
                    item.group?.let { expected ->
                        player.currentTracks.groups.none { group ->
                            group.mediaTrackGroup == expected.mediaTrackGroup && item.index in 0 until group.length &&
                                group.isTrackSupported(item.index)
                        }
                    } == true
                ) {
                    card.dismiss()
                    host.showMessage("This track is no longer available")
                    return@addRadio
                }
                val selection = player.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(type)
                    .setTrackTypeDisabled(type, item.disable)
                item.group?.let { selection.setOverrideForType(TrackSelectionOverride(it.mediaTrackGroup, item.index)) }
                player.trackSelectionParameters = selection.build()
                host.rememberCurrentTrackSelection(type)
                card.dismiss()
            }
            if (!text) item.group?.let { audioRows += it.getTrackFormat(item.index) to row }
        }
        if (text && !host.isPrivatePlayback && openLocal != null) {
            card.addPill("Open local subtitle") {
                card.dismiss()
                openLocal()
            }
        }
        if (text && !host.isPrivatePlayback && player.currentMediaItem != null) {
            card.addPill("Translate subtitles") {
                card.dismiss()
                host.translateSubtitles()
            }
            card.addPill("Search online subtitles") {
                card.dismiss()
                host.searchOnlineSubtitles()
            }
        }
        if (text && !host.isPrivatePlayback) card.addDelay(delay)
        val dialog = card.show()
        val item = player.currentMediaItem
        if (!text && !host.isPrivatePlayback && item != null && audioRows.any { LocalAudioMetadata.needsProbe(it.first) }) {
            val entry = item.toStreamEntry()
            val context = host.applicationContext
            host.lifecycleScope.launch {
                val details = withContext(Dispatchers.IO) {
                    LocalAudioMetadata.peek(context, entry, audioRows.map { it.first })
                }
                if (dialog.isShowing && player.currentMediaItem?.mediaId == item.mediaId) {
                    audioRows.forEachIndexed { n, (format, row) ->
                        row.text = TrackLabels.audio(format, n + 1, details[n])
                    }
                }
            }
        }
        return dialog
    }

    fun showDelay(host: PlayerActivity, delay: SubtitleDelayControl): Dialog {
        val card = TrackPanel(host, "Subtitle delay")
        card.addDelay(delay)
        return card.show()
    }

    private class TrackPanel(private val host: PlayerActivity, name: String) {
        private val dialog = Dialog(host)
        private val labelColor = MaterialColors.getColor(host, MaterialR.attr.colorOnSurface, Color.WHITE)
        private val accent = MaterialColors.getColor(host, androidx.appcompat.R.attr.colorPrimary, 0xfff6b3a9.toInt())
        private val surface = MaterialColors.getColor(host, MaterialR.attr.colorSurface, 0xff151517.toInt())
        private val content = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(14))
            isFocusableInTouchMode = true
            clipToOutline = true
            background = GradientDrawable().apply {
                cornerRadius = dp(23).toFloat()
                setColor(surface)
            }
        }
        private val choices = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        private val list = ScrollView(host).apply {
            visibility = View.GONE
            isFillViewport = false
            addView(choices, android.widget.FrameLayout.LayoutParams(-1, -2))
        }

        init {
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.setContentView(content)
            dialog.setCanceledOnTouchOutside(true)
            content.addView(TextView(host).apply {
                text = name
                textSize = 24f
                setTextColor(labelColor)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(48)
                ViewCompat.setAccessibilityHeading(this, true)
            })
            content.addView(list, LinearLayout.LayoutParams(-1, -2, 1f))
        }

        fun addEmpty(message: String) {
            list.visibility = View.VISIBLE
            choices.addView(TextView(host).apply {
                text = message
                setTextColor(labelColor)
                setPadding(0, dp(8), 0, dp(8))
            })
        }

        fun addRadio(label: String, checked: Boolean, select: () -> Unit): MaterialRadioButton {
            list.visibility = View.VISIBLE
            val radio = MaterialRadioButton(host).apply {
                text = label
                isChecked = checked
                textSize = 15f
                buttonTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(accent, labelColor),
                )
                setTextColor(labelColor)
                minHeight = dp(46)
                compoundDrawablePadding = dp(8)
                maxLines = 3
                setOnClickListener { select() }
            }
            choices.addView(radio, LinearLayout.LayoutParams(-1, -2))
            if (checked) list.post {
                if (radio.bottom > list.height) list.scrollTo(0, radio.top)
            }
            return radio
        }

        fun addPill(label: String, run: () -> Unit) {
            content.addView(MaterialButton(host).apply {
                text = label
                isAllCaps = false
                cornerRadius = dp(24)
                backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(
                    host, MaterialR.attr.colorPrimaryContainer, accent,
                ))
                setTextColor(MaterialColors.getColor(host, MaterialR.attr.colorOnPrimaryContainer, Color.BLACK))
                minHeight = dp(48)
                setOnClickListener { run() }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }

        fun addDelay(delay: SubtitleDelayControl?, unavailable: String = "Delay unavailable") {
            val bar = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
            val field = TextInputLayout(host).apply {
                hint = "Subtitle delay"
                if (delay == null) helperText = unavailable
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                suffixText = "s"
                setBoxCornerRadii(dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat())
                isEnabled = delay != null
            }
            val input = TextInputEditText(field.context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                setSingleLine(true)
                setText(SubtitleDelayValue.format(delay?.millis ?: 0))
                isEnabled = delay != null
            }
            field.addView(input, LinearLayout.LayoutParams(-1, -2))
            var value = delay?.millis ?: 0
            var applied = value
            val applyFromButtons = Runnable {
                if (value != applied) {
                    delay?.apply?.invoke(value)
                    applied = value
                }
            }
            fun bump(increment: Int) {
                val current = SubtitleDelayValue.parse(input.text?.toString().orEmpty()) ?: value
                value = (current + increment).coerceIn(-SubtitleDelayValue.LIMIT_MS, SubtitleDelayValue.LIMIT_MS)
                input.setText(SubtitleDelayValue.format(value))
                field.error = null
                input.removeCallbacks(applyFromButtons)
                input.postDelayed(applyFromButtons, 450L)
            }
            fun submit(): Boolean {
                val parsed = SubtitleDelayValue.parse(input.text?.toString().orEmpty())
                if (parsed == null) {
                    field.error = "Use −60 to 60 seconds"
                    return false
                }
                value = parsed
                input.removeCallbacks(applyFromButtons)
                applyFromButtons.run()
                field.error = null
                return true
            }
            input.setOnEditorActionListener { _, action, _ ->
                if (action != EditorInfo.IME_ACTION_DONE) false
                else if (!submit()) true
                else {
                    androidx.core.view.WindowInsetsControllerCompat(requireNotNull(dialog.window), input)
                        .hide(WindowInsetsCompat.Type.ime())
                    input.clearFocus()
                    true
                }
            }
            fun roundButton(label: String, description: String, step: Int) = MaterialButton(host).apply {
                text = label
                contentDescription = description
                isAllCaps = false
                textSize = 19f
                setPadding(0, 0, 0, 0)
                minWidth = dp(44)
                cornerRadius = dp(24)
                isEnabled = delay != null
                setOnClickListener { bump(step) }
            }
            bar.addView(roundButton("−", "Decrease subtitle delay", -SubtitleDelayValue.STEP_MS),
                LinearLayout.LayoutParams(dp(46), dp(48)).apply { marginEnd = dp(6) })
            bar.addView(field, LinearLayout.LayoutParams(0, -2, 1f))
            bar.addView(roundButton("+", "Increase subtitle delay", SubtitleDelayValue.STEP_MS),
                LinearLayout.LayoutParams(dp(46), dp(48)).apply { marginStart = dp(6) })
            content.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            if (delay != null) {
                content.addView(TextView(host).apply {
                    text = "Apply delay"
                    minHeight = dp(48)
                    gravity = Gravity.CENTER_VERTICAL or Gravity.END
                    setTextColor(accent)
                    setPadding(0, 0, dp(8), 0)
                    val style = android.util.TypedValue()
                    if (host.theme.resolveAttribute(android.R.attr.selectableItemBackground, style, true)) {
                        setBackgroundResource(style.resourceId)
                    }
                    isFocusable = true
                    setOnClickListener { submit() }
                }, LinearLayout.LayoutParams(-1, -2))
                dialog.setOnDismissListener {
                    input.removeCallbacks(applyFromButtons)
                    // A click on + or - is an explicit edit even if the panel is closed before debounce.
                    applyFromButtons.run()
                }
            }
        }

        fun show(): Dialog {
            // The panel owns only its window. The underlying fullscreen video stays visible and undimmed.
            val window = requireNotNull(dialog.window)
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            val hostView = host.window.decorView
            val safe = ViewCompat.getRootWindowInsets(hostView)?.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            val width = hostView.width.takeIf { it > 0 } ?: host.resources.displayMetrics.widthPixels
            val height = hostView.height.takeIf { it > 0 } ?: host.resources.displayMetrics.heightPixels
            val wide = width > height && width >= dp(540)
            val safeW = (width - (safe?.left ?: 0) - (safe?.right ?: 0)).coerceAtLeast(dp(240))
            val safeH = (height - (safe?.top ?: 0) - (safe?.bottom ?: 0)).coerceAtLeast(dp(180))
            val panelWidth = if (wide) (safeW * .45f).roundToInt().coerceIn(dp(265), dp(520))
                else minOf(safeW - dp(16), dp(480))
            val panelHeight = if (wide) safeH - dp(16) else minOf(dp(460), (safeH * .68f).roundToInt())
            // Measure portrait content so a short audio list does not reserve empty space.
            if (!wide) content.measure(
                View.MeasureSpec.makeMeasureSpec(panelWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(panelHeight, View.MeasureSpec.AT_MOST),
            )
            content.requestFocus()
            dialog.show()
            window.setGravity(if (wide) Gravity.RIGHT or Gravity.CENTER_VERTICAL else Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            window.attributes = window.attributes.apply {
                x = if (wide) dp(8) else 0
                y = if (wide) 0 else dp(8)
            }
            window.setLayout(panelWidth, if (wide) panelHeight else content.measuredHeight.coerceAtLeast(dp(120)))
            WindowInsetsControllerCompat(window, window.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
            return dialog
        }

        fun dismiss() = dialog.dismiss()
        private fun dp(value: Int) = (value * host.resources.displayMetrics.density).roundToInt()
    }
}


@OptIn(UnstableApi::class)
internal fun Tracks.hasSupportedType(type: Int): Boolean = groups.any { group ->
    group.type == type && (0 until group.length).any(group::isTrackSupported)
}
