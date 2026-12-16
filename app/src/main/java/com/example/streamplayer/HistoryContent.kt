package com.example.streamplayer

import android.net.Uri
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.anilbeesetti.nextplayer.core.model.ApplicationPreferences
import dev.anilbeesetti.nextplayer.core.model.Video
import dev.anilbeesetti.nextplayer.core.ui.R as NextR
import dev.anilbeesetti.nextplayer.core.ui.components.NextDialog
import dev.anilbeesetti.nextplayer.core.ui.components.WatchHistoryConfirmationDialog
import dev.anilbeesetti.nextplayer.core.ui.components.tvFocusRing
import dev.anilbeesetti.nextplayer.core.ui.designsystem.NextIcons
import dev.anilbeesetti.nextplayer.feature.videopicker.composables.VideoListItem
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs

/** Next Player v0.21 History presentation, hosted under FiloraX's existing tab and vault shortcut. */
@Composable
internal fun HistoryContent(
    host: View,
    settings: AppSettings,
    rows: List<HistoryEntry>,
    ready: Boolean,
    onPlay: (HistoryEntry) -> Unit,
    onAdd: (HistoryEntry) -> Unit,
    onRemove: (HistoryEntry) -> Unit,
    onClear: () -> Unit,
    onEnableHistory: (Boolean) -> Unit,
) {
    var showClear by rememberSaveable { mutableStateOf(false) }
    var enableHistory by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var menu by remember { mutableStateOf(false) }
    MaterialTheme(colorScheme = filoraXColorScheme(host)) {
        val colors = MaterialTheme.colorScheme
        // Modifier.background paints only pixels; it never supplies the matching content
        // color. This ComposeView has no upstream Surface to set that default.
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = colors.surfaceContainer,
            contentColor = colors.onSurface,
        ) {
            Column(Modifier.fillMaxSize()) {
                // The surrounding Activity already provides navigation, settings and status-bar insets.
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(NextR.string.history), Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
                    Box {
                        IconButton(onClick = { menu = true }, enabled = ready,
                            modifier = Modifier.tvFocusRing().testTag("historyMenu")) {
                            Icon(NextIcons.MoreVert, contentDescription = stringResource(NextR.string.menu),
                                tint = colors.onSurfaceVariant)
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(if (settings.localWatchHistory)
                                    NextR.string.turn_off_watch_history else NextR.string.turn_on_watch_history)) },
                                onClick = { menu = false; enableHistory = !settings.localWatchHistory },
                            )
                            DropdownMenuItem(text = { Text(stringResource(NextR.string.clear_history)) },
                                enabled = rows.isNotEmpty(), onClick = { menu = false; showClear = true })
                        }
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                    color = colors.background,
                    contentColor = colors.onBackground,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        when {
                            !ready -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                            !settings.localWatchHistory -> HistoryEmpty(isOff = true)
                            rows.isEmpty() -> HistoryEmpty(isOff = false)
                            else -> LazyColumn(
                                Modifier.fillMaxSize().testTag("historyList"),
                                contentPadding = PaddingValues(8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                itemsIndexed(rows, key = { index, _ -> index }, contentType = { _, _ -> "history" }) { index, row ->
                                    androidx.compose.runtime.key(row.entry.id, row.playedAt) {
                                        HistoryRow(row, settings, index == 0, index == rows.lastIndex, onPlay, onAdd, onRemove)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        enableHistory?.let { enabled ->
            WatchHistoryConfirmationDialog(
                enableHistory = enabled,
                onConfirm = { onEnableHistory(enabled); enableHistory = null },
                onDismiss = { enableHistory = null },
            )
        }
        if (showClear) {
            NextDialog(
                onDismissRequest = { showClear = false },
                title = { Text(stringResource(NextR.string.clear_history)) },
                confirmButton = { TextButton(onClick = { onClear(); showClear = false }) {
                    Text(stringResource(NextR.string.clear_all))
                } },
                dismissButton = { TextButton(onClick = { showClear = false }) { Text(stringResource(NextR.string.cancel)) } },
                content = { Text(stringResource(NextR.string.clear_history_confirmation)) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HistoryEmpty(isOff: Boolean) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(24.dp), contentAlignment = Alignment.Center) {
            Icon(NextIcons.History, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.size(16.dp))
        Text(stringResource(if (isOff) NextR.string.watch_history_turned_off else NextR.string.no_watch_history),
            style = MaterialTheme.typography.titleLargeEmphasized, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onBackground)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryRow(
    row: HistoryEntry,
    settings: AppSettings,
    first: Boolean,
    last: Boolean,
    play: (HistoryEntry) -> Unit,
    add: (HistoryEntry) -> Unit,
    remove: (HistoryEntry) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val currentRemove by rememberUpdatedState { remove(row) }
    val dismiss = rememberSwipeToDismissBoxState(confirmValueChange = {
        if (it == SwipeToDismissBoxValue.Settled) true else { currentRemove(); false }
    })
    val video = remember(row.entry, row.playedAt) { row.asHistoryVideo() }
    val date = remember(row.playedAt) { DateFormat.getDateTimeInstance().format(Date(row.playedAt)) }
    val swiping by remember(dismiss) {
        derivedStateOf {
            // The anchors are not installed until layout; do not paint an action color
            // before the first offset exists, or at the settled zero offset.
            val offset = runCatching { dismiss.requireOffset() }.getOrDefault(0f)
            offset.isFinite() && abs(offset) > 0.5f
        }
    }
    SwipeToDismissBox(
        state = dismiss,
        modifier = Modifier.testTag("historyRow").semantics {
            customActions = listOf(CustomAccessibilityAction("Remove from history") {
                currentRemove()
                true
            })
        },
        backgroundContent = {
            if (swiping) {
                Box(
                    Modifier.fillMaxSize().clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.clearAndSetSemantics {})
                }
            }
        },
    ) {
        Box {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                VideoListItem(
                    video = video, isRecentlyPlayedVideo = false,
                    preferences = ApplicationPreferences(
                        showExtensionField = true, showThumbnailField = settings.localGenerateThumbnails,
                        showDurationField = false, showResolutionField = false, showSizeField = false, showPathField = false,
                    ),
                    isFirstItem = first, isLastItem = last,
                    onClick = { play(row) }, onLongClick = { menu = true },
                )
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(if (row.positionMs >= 1000) "$date · ${libraryDuration(row.positionMs)}" else date) },
                    enabled = false, onClick = {})
                DropdownMenuItem(text = { Text("Play") }, onClick = { menu = false; play(row) })
                DropdownMenuItem(text = { Text("Add to playlist") }, onClick = { menu = false; add(row) })
                DropdownMenuItem(text = { Text("Remove") }, onClick = { menu = false; remove(row) })
            }
        }
    }
}

private fun HistoryEntry.asHistoryVideo(): Video {
    val uri = Uri.parse(entry.url)
    val local = uri.scheme == "content" || uri.scheme == "file"
    // The renderer never receives network URLs, cookies, DRM settings or origins. The original
    // StreamEntry is reserved for the host's established playback and playlist callbacks.
    return Video(
        id = entry.id.hashCode().toLong(), path = "", duration = 0,
        uriString = if (local) entry.url else "",
        nameWithExtension = PlaybackFilename.fallback(uri, entry.title) ?: "Media",
        width = 0, height = 0, size = 0, lastPlayedAt = Date(playedAt),
    )
}
