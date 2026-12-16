/*
 * Derived from Next Player v0.18.0, commit 70f775318e3d20731617d548b8a1686780c9073a.
 * Copyright the Next Player contributors, led by Anil Kumar Beesetti.
 * SPDX-License-Identifier: GPL-3.0-only
 * Modified for FiloraX: action model, existing Media3 controller, and native seek/preview bridge.
 */
package com.example.streamplayer.nextcontroller

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.example.streamplayer.TransportSkipIcon
import kotlin.math.roundToInt
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal data class RowAction(
    val icon: Int,
    val description: String,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val skip: Pair<Int, Boolean>? = null,
    val action: () -> Unit,
)

@Composable
internal fun ControllerTheme(
    accent: Int, hitRegions: ControllerHitRegions, material3: Boolean,
    content: @Composable () -> Unit,
) {
    val tone = Color(accent)
    MaterialTheme(colorScheme = darkColorScheme(
        primary = tone,
        secondaryContainer = lerp(Color(0xFF202024), tone, .25f),
        onSecondaryContainer = Color.White,
    )) {
        CompositionLocalProvider(
            LocalUseMaterialYouControls provides material3,
            LocalControllerHitRegions provides hitRegions,
        ) { content() }
    }
}

// Adapted from upstream ControlsTopView.kt; the containing Android View supplies safe insets.
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
internal fun ControlsTopView(title: String, back: RowAction, actions: List<RowAction>, more: RowAction) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        // Reserve enough room for the filename instead of letting fixed-width icons consume it.
        val split = maxWidth < (120 + 48 * (actions.size + 2) + 16).dp
        val separateName = maxWidth < 230.dp
        val filenameAction = Modifier.testTag("playbackFilename").controllerTarget("title")
            .combinedClickable(onClick = {}, onLongClickLabel = "More playback options", onLongClick = more.action)
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ActionButton(back)
                if (!separateName) Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = if (split) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).then(filenameAction).padding(vertical = 10.dp),
                ) else Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!split) actions.forEach { ActionButton(it) }
                    ActionButton(more)
                }
            }
            if (separateName) Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().then(filenameAction).padding(horizontal = 8.dp, vertical = 6.dp),
            )
            if (split && actions.isNotEmpty()) {
                Row(Modifier.align(Alignment.End).horizontalScroll(rememberScrollState())) {
                    actions.forEach { ActionButton(it) }
                }
            }
        }
    }
}

// Adapted from ControlsMiddleView inside MediaPlayerScreen.kt and the three upstream transport buttons.
@Composable
internal fun ControlsMiddleView(previous: RowAction?, play: RowAction, next: RowAction?) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(32.dp, alignment = Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        previous?.let { ActionButton(it, size = 48, glyph = 28) }
        ActionButton(play, size = 64, glyph = 48)
        next?.let { ActionButton(it, size = 48, glyph = 28) }
    }
}

// Adapted from the action row in ControlsBottomView.kt; the seekbar above remains FiloraX-native.
@Composable
internal fun ControlsBottomActions(actions: List<RowAction>) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            actions.forEach { ActionButton(it) }
        }
    }
}

@Composable
internal fun ActionButton(action: RowAction, size: Int = 48, glyph: Int = 24) {
    PlayerButton(
        modifier = Modifier.size(size.dp).controllerTarget(action.description, action.enabled)
            .semantics { contentDescription = action.description },
        isEnabled = action.enabled,
        onClick = action.action,
    ) {
        val skip = action.skip
        if (skip == null) {
            Icon(
                painter = painterResource(action.icon),
                contentDescription = null,
                modifier = Modifier.size(glyph.dp),
                tint = when {
                    action.selected -> MaterialTheme.colorScheme.primary
                    action.enabled -> Color.White
                    else -> Color.White.copy(alpha = 0.48f)
                },
            )
        } else {
            val icon = remember(skip) { TransportSkipIcon(24, skip.first, skip.second) }
            Canvas(Modifier.size(glyph.dp)) {
                icon.setBounds(0, 0, this.size.width.roundToInt(), this.size.height.roundToInt())
                icon.setAlpha(if (action.enabled) 255 else 122)
                drawIntoCanvas { icon.draw(it.nativeCanvas) }
            }
        }
    }
}
