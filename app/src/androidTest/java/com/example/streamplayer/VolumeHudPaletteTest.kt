package com.example.streamplayer

import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.anilbeesetti.nextplayer.feature.player.ui.VerticalProgressView
import dev.anilbeesetti.nextplayer.core.ui.R as NextR
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VolumeHudPaletteTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val runner = InstrumentationRegistry.getInstrumentation()

    @Test fun actualVolumeIndicatorPaintsBothResolvedFiloraXAccents() {
        val context = runner.targetContext
        val palettes = mapOf("ocean" to 0xff99cbff.toInt(), "forest" to 0xff9bd7a7.toInt())
        for ((palette, primary) in palettes) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { host ->
                    val shell = host.findViewById<ViewGroup>(android.R.id.content)
                    val colors = resolvePlaybackColors(
                        context, AppearanceSnapshot(androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES, palette),
                        host.resources.configuration,
                    )
                    shell.addView(ComposeView(host).apply {
                        setContent {
                            MaterialTheme(colorScheme = colors) {
                                Surface(Modifier.fillMaxSize()) {
                                    Box(contentAlignment = Alignment.Center) {
                                        VerticalProgressView(
                                            modifier = Modifier.height(240.dp).testTag("isolatedActualVolumeHud"),
                                            value = 60,
                                            icon = painterResource(NextR.drawable.ic_volume),
                                        )
                                    }
                                }
                            }
                        }
                    }, ViewGroup.LayoutParams(-1, -1))
                }
                val pixels = compose.onNodeWithTag("isolatedActualVolumeHud")
                    .assertIsDisplayed().captureToImage().toPixelMap()
                var accentPixels = 0
                for (y in 0 until pixels.height) for (x in 0 until pixels.width)
                    if (pixels[x, y].toArgb() == primary) accentPixels++
                assertTrue("$palette rendered only $accentPixels exact volume-fill pixels", accentPixels >= 20)
            }
        }
    }

}
