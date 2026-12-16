# FiloraX integration for Next Player v0.21.0. SPDX-License-Identifier: GPL-3.0-only.
player_palette_activity = ns + "PlayerActivity.kt"
change(player_palette_activity, '@SuppressLint("UnsafeOptInUsageError")\nclass PlayerActivity : ComponentActivity() {', """object FiloraXPlaybackPalette {
    var colorScheme: (@androidx.compose.runtime.Composable (android.content.Context) ->
        androidx.compose.material3.ColorScheme?)? = null
}

@SuppressLint("UnsafeOptInUsageError")
class PlayerActivity : ComponentActivity() {""")
change(player_palette_activity, """                NextPlayerTheme(
                    darkTheme = true,
                    dynamicColor = preferences.useDynamicColors,
                ) {
                    MediaPlayerScreen(
                        viewModel = viewModel,
                        player = player,
                        api = playerApi,
                    )
                }""", """                val palette = FiloraXPlaybackPalette.colorScheme?.invoke(this)
                NextPlayerTheme(
                    darkTheme = true,
                    dynamicColor = palette == null && preferences.useDynamicColors,
                ) {
                    val content: @androidx.compose.runtime.Composable () -> Unit = {
                        MediaPlayerScreen(
                            viewModel = viewModel,
                            player = player,
                            api = playerApi,
                        )
                    }
                    if (palette == null) {
                        content()
                    } else {
                        androidx.compose.material3.MaterialTheme(colorScheme = palette, content = content)
                    }
                }""")
# White labels over a translucent white wash could vanish on a white video frame.
# Keep the upstream edge animation and add a small, opaque surface beneath its label/glyphs.
double_tap = ns + "ui/DoubleTapIndicator.kt"
change(double_tap, "import androidx.compose.foundation.layout.size",
       "import androidx.compose.foundation.layout.padding\nimport androidx.compose.foundation.layout.size")
change(double_tap, """            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                DoubleTapSeekTriangles(isForward = tapGestureState.seekMillis > 0)""", """            Column(
                modifier = Modifier
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                DoubleTapSeekTriangles(isForward = tapGestureState.seekMillis > 0)""")
change(double_tap, "                    color = Color.White,", "                    color = MaterialTheme.colorScheme.onSurface,")
change(double_tap, "        tint = Color.White,", "        tint = MaterialTheme.colorScheme.onSurface,")
