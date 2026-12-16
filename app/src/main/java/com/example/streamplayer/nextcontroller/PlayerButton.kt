/*
 * Derived from Next Player v0.18.0 (70f775318e3d20731617d548b8a1686780c9073a).
 * Copyright the Next Player contributors, led by Anil Kumar Beesetti.
 * SPDX-License-Identifier: GPL-3.0-only
 * Modified for FiloraX: scoped theme, native Compose click semantics, no TV-specific dependency.
 */
package com.example.streamplayer.nextcontroller

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.size
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

internal val LocalUseMaterialYouControls = staticCompositionLocalOf { false }

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PlayerButton(
    modifier: Modifier = Modifier,
    isEnabled: Boolean = true,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    containerColor: Color = Color.Transparent,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val viewConfiguration = LocalViewConfiguration.current
    val hapticFeedback = LocalHapticFeedback.current

    val currentClick by androidx.compose.runtime.rememberUpdatedState(onClick)
    val currentLongClick by androidx.compose.runtime.rememberUpdatedState(onLongClick)
    var isLongPressClicked by remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collectLatest { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    isLongPressClicked = false
                    delay(viewConfiguration.longPressTimeoutMillis)
                    currentLongClick?.let {
                        isLongPressClicked = true
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        it.invoke()
                    }
                }
                else -> Unit
            }
        }
    }

    if (LocalUseMaterialYouControls.current) {
        FilledTonalIconButton(
            onClick = { if (!isLongPressClicked) currentClick(); isLongPressClicked = false },
            enabled = isEnabled,
            modifier = modifier.size(40.dp).testTag("material3PlayerButton"),
            interactionSource = interactionSource,
            content = content
        )
    } else {
        CompositionLocalProvider(
            LocalContentColor provides Color.White,
            LocalRippleConfiguration provides RippleConfiguration(
                color = Color.White,
                rippleAlpha = RippleAlpha(
                    pressedAlpha = 0.5f,
                    focusedAlpha = 0.5f,
                    draggedAlpha = 0.5f,
                    hoveredAlpha = 0.5f
                )
            )
        ) {
            IconButton(
                onClick = { if (!isLongPressClicked) currentClick(); isLongPressClicked = false },
                enabled = isEnabled,
                modifier = modifier.testTag("classicPlayerButton"),
                interactionSource = interactionSource,
                colors = IconButtonDefaults.iconButtonColors().copy(containerColor = containerColor),
                content = content,
            )
        }
    }
}
