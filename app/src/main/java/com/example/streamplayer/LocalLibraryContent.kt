package com.example.streamplayer

import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import dev.anilbeesetti.nextplayer.core.model.ApplicationPreferences
import dev.anilbeesetti.nextplayer.core.model.Folder
import dev.anilbeesetti.nextplayer.core.model.Video
import dev.anilbeesetti.nextplayer.feature.videopicker.composables.FolderItem
import dev.anilbeesetti.nextplayer.feature.videopicker.composables.VideoItem

internal data class LocalLibraryCell(
    val key: String,
    val video: Video? = null,
    val folder: Folder? = null,
    val selected: Boolean,
    val recent: Boolean,
)

internal data class LocalLibraryPresentation(
    val cells: List<LocalLibraryCell>,
    val preferences: ApplicationPreferences,
    val route: String,
    val columns: Int,
    val folderAction: Boolean,
    val refreshing: Boolean,
)

/**
 * Host the pinned Next Player v0.21.0 VideoItem, FolderItem and MediaPickerScreen
 * pull-to-refresh pattern in FiloraX's own local-library shell.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalLibraryContent(
    host: View,
    state: LocalLibraryPresentation,
    onRefresh: () -> Unit,
    onOpen: (String) -> Unit,
    onSelect: (String) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val nativeSurface = MaterialColors.getColor(host, MaterialR.attr.colorSurface)
    val defaults = if (MaterialColors.isColorLight(nativeSurface)) lightColorScheme() else darkColorScheme()
    fun color(attr: Int, fallback: Color): Color =
        Color(MaterialColors.getColor(host, attr, android.graphics.Color.TRANSPARENT))
            .takeUnless { it == Color.Transparent } ?: fallback
    val colors = defaults.copy(
        primary = color(androidx.appcompat.R.attr.colorPrimary, defaults.primary),
        onPrimary = color(MaterialR.attr.colorOnPrimary, defaults.onPrimary),
        background = Color(nativeSurface),
        surface = Color(nativeSurface),
        onSurface = color(MaterialR.attr.colorOnSurface, defaults.onSurface),
        onSurfaceVariant = color(MaterialR.attr.colorOnSurfaceVariant, defaults.onSurfaceVariant),
        surfaceContainer = color(MaterialR.attr.colorSurfaceContainer, defaults.surfaceContainer),
        surfaceContainerLowest = color(MaterialR.attr.colorSurfaceContainerLowest, defaults.surfaceContainerLowest),
        surfaceContainerLow = color(MaterialR.attr.colorSurfaceContainerLow, defaults.surfaceContainerLow),
        surfaceContainerHigh = color(MaterialR.attr.colorSurfaceContainerHigh, defaults.surfaceContainerHigh),
        surfaceContainerHighest = color(MaterialR.attr.colorSurfaceContainerHighest, defaults.surfaceContainerHighest),
    )
    MaterialTheme(colorScheme = colors) {
        key(state.route, state.columns) {
            PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize().then(
                    if (state.refreshing) Modifier.testTag("localLibraryRefresh") else Modifier,
                ),
            ) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(state.columns),
                    modifier = Modifier.fillMaxSize().testTag(
                        if (state.columns == 1) "localLibraryList" else "localLibraryGrid",
                    ),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = if (state.folderAction) 84.dp else 22.dp),
                ) {
                    itemsIndexed(state.cells, key = { _, cell -> cell.key },
                        contentType = { _, cell -> cell.folder != null }) { index, cell ->
                        val first = state.columns > 1 || index == 0
                        val last = state.columns > 1 || index == state.cells.lastIndex
                        val row = Modifier.fillMaxWidth().animateItem().testTag(
                            if (cell.folder != null) "localFolderRow" else "localVideoRow",
                        )
                        val click = { onOpen(cell.key) }
                        val hold = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onSelect(cell.key)
                        }
                        if (cell.folder != null) {
                            FolderItem(cell.folder, cell.recent, state.preferences, row, first, last,
                                cell.selected, click, hold)
                        } else if (cell.video != null) {
                            val preferences = if (cell.video.displayName.isBlank()) {
                                state.preferences.copy(showExtensionField = true)
                            } else state.preferences
                            VideoItem(cell.video, cell.recent, preferences, row, first, last,
                                cell.selected, click, hold)
                        }
                    }
                }
            }
        }
    }
}
