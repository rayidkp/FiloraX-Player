"""Keep FiloraX's existing optional fields when rendering with Next Player v0.21.0."""
model = "core/model/src/main/java/dev/anilbeesetti/nextplayer/core/model/ApplicationPreferences.kt"
rows = "feature/videopicker/src/main/java/dev/anilbeesetti/nextplayer/feature/videopicker/composables/"
video = rows + "VideoItem.kt"
folder = rows + "FolderItem.kt"
change(model, "    val showThumbnailField: Boolean = true,",
       """    val showThumbnailField: Boolean = true,
    val filoraxLibraryFields: Boolean = false,
    val filoraxShowArtwork: Boolean = true,""")
change(video, """    val showResolution = preferences.showResolutionField && video.height > 0

    NextSegmentedListItem(""",
       """    val showResolution = preferences.showResolutionField && video.height > 0
    val showArtwork = !preferences.filoraxLibraryFields || preferences.filoraxShowArtwork

    NextSegmentedListItem(""")
change(video, """        leadingContent = {
            ThumbnailView(""", """        leadingContent = if (showArtwork) {{
            ThumbnailView(""")
change(video, """        },
        content = {
            Text(""", """        }} else null,
        content = {
            Text(""")
change(video, """        supportingContent = if (showPath || showSize || showResolution) {""",
       """        supportingContent = if (showPath || showSize || showResolution || !showArtwork) {""")
change(video, """                    if (showPath) {""", """                    if (!showArtwork) FiloraxVideoFields(video, preferences, includeDetails = false)
                    if (showPath) {""")
change(video, """                ThumbnailView(
                    video = video,
                    preferences = preferences,
                )""",
       """                if (!preferences.filoraxLibraryFields || preferences.filoraxShowArtwork) {
                    ThumbnailView(video = video, preferences = preferences)
                }""")
change(video, """                        ListItemDefaults.colors().contentColor
                    },
                )
            }
        },
    )
}""", """                        ListItemDefaults.colors().contentColor
                    },
                )
                if (preferences.filoraxLibraryFields) FiloraxVideoFields(video, preferences, includeDetails = true)
            }
        },
    )
}""")
change(video, """/** True if the video is local.""", """@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FiloraxVideoFields(video: Video, preferences: ApplicationPreferences, includeDetails: Boolean) {
    if (includeDetails && preferences.showPathField && video.parentPath.isNotBlank()) {
        Text(video.parentPath, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall)
    }
    val badges = buildList {
        if (includeDetails && preferences.showSizeField && video.size > 0) add(video.formattedFileSize)
        if (includeDetails && preferences.showResolutionField && video.height > 0) add("${video.height}p")
        if (!preferences.filoraxShowArtwork) {
            if (preferences.showDurationField && video.duration > 0) add(video.formattedDuration)
            if (preferences.showPlayedProgress) video.playedPercentage?.let {
                add("${(it.coerceIn(0f, 1f) * 100).toInt()}% played")
            }
        }
    }
    if (badges.isNotEmpty()) FlowRow(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { badges.filter(String::isNotBlank).forEach { InfoChip(text = it) } }
}

/** True if the video is local.""")
change(folder, """                modifier = modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),""",
       """                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),""")
change(folder, """                        textAlign = TextAlign.Center,
                    )
                }
            }
        },
    )
}""", """                        textAlign = TextAlign.Center,
                    )
                    if (preferences.filoraxLibraryFields && preferences.showPathField) {
                        val path = folder.path.substringBeforeLast('/', "")
                        if (path.isNotBlank()) Text(path, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (preferences.filoraxLibraryFields && preferences.showSizeField && folder.totalSize > 0) {
                        InfoChip(text = Utils.formatFileSize(folder.totalSize))
                    }
                }
            }
        },
    )
}""")
