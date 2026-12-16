/* FiloraX integration for Next Player v0.21.0. SPDX-License-Identifier: GPL-3.0-only */
package com.example.streamplayer

import android.net.Uri
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import com.google.android.material.color.MaterialColors
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.anilbeesetti.nextplayer.core.ui.theme.NextPlayerTheme
import dev.anilbeesetti.nextplayer.feature.videopicker.screens.vault.VaultScreen
import dev.anilbeesetti.nextplayer.feature.videopicker.screens.vault.VaultStage
import dev.anilbeesetti.nextplayer.feature.videopicker.screens.vault.VaultViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

class NextVaultActivity : AppCompatActivity() {
    private class PickerSession : ViewModel() {
        var pending = false
    }

    private lateinit var vault: VaultViewModel
    private lateinit var pickerSession: PickerSession
    private var importing = false
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                pickerSession.pending = false
                finish()
            }
        }
    }
    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { result ->
        val wasPicking = pickerSession.pending
        pickerSession.pending = false
        if (!wasPicking || isFinishing || !isVaultUnlocked() || result.isEmpty()) {
            return@registerForActivityResult
        }
        importing = true
        lifecycleScope.launch {
            var failed = 0
            try {
                for (uri in result.distinct()) {
                    if (uri.scheme != "content") {
                        failed++
                    } else {
                        try {
                            importIntoNextVault(this@NextVaultActivity, uri)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            failed++
                        }
                    }
                }
                if (failed != 0) {
                    Toast.makeText(this@NextVaultActivity, "Some videos couldn’t be added", Toast.LENGTH_SHORT).show()
                }
            } finally {
                importing = false
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val appearance = AppearanceSnapshot.from(StreamStore.get(this).state.value.settings)
        delegate.localNightMode = appearance.nightMode
        super.onCreate(savedInstanceState)
        StreamPalette.apply(this, appearance.palette)
        enableEdgeToEdge()
        val palette = filoraXColorScheme(window.decorView)
        val lightBars = MaterialColors.isColorLight(palette.surfaceContainer.toArgb())
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = lightBars
            isAppearanceLightNavigationBars = lightBars
        }

        pickerSession = ViewModelProvider(this, viewModelFactory {
            initializer { PickerSession() }
        })[PickerSession::class.java]
        ContextCompat.registerReceiver(this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        val output = VaultViewModel.Output(
            navigateUp = { finish() },
            playVideo = { openPrivate(listOf(it)) },
            playVideos = ::openPrivate,
        )
        vault = ViewModelProvider(this, viewModelFactory {
            initializer {
                val dependencies = GlobalContext.get()
                VaultViewModel(
                    vaultRepository = dependencies.get(),
                    vaultPinRepository = dependencies.get(),
                    getHiddenVideosUseCase = dependencies.get(),
                    preferencesRepository = dependencies.get(),
                    output = output,
                )
            }
        })[VaultViewModel::class.java]
        vault.updateFiloraxOutput(output)

        setContent {
            // Retain Next Player's typography and motion, but use FiloraX's actual palette.
            NextPlayerTheme(darkTheme = !lightBars, dynamicColor = false) {
                MaterialTheme(colorScheme = palette) {
                    VaultScreen(viewModel = vault, onAddVideos = ::addVideos)
                }
            }
        }
    }

    private fun isVaultUnlocked() = ::vault.isInitialized &&
        vault.state.value.stage == VaultStage.UNLOCKED &&
        getSystemService(KeyguardManager::class.java)?.isDeviceLocked != true

    private fun addVideos() {
        if (!isVaultUnlocked() || pickerSession.pending || importing) return
        pickerSession.pending = true
        try {
            picker.launch(arrayOf("video/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            pickerSession.pending = false
            Toast.makeText(this, "No video picker is available", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openPrivate(uris: List<Uri>) {
        if (!isVaultUnlocked() || uris.isEmpty()) return
        playNextVaultItems(this, uris)
        finish()
    }

    override fun onDestroy() {
        if (::pickerSession.isInitialized) unregisterReceiver(screenOff)
        super.onDestroy()
    }

    override fun onStop() {
        super.onStop()
        // A stopped gallery does not preserve an unlocked session. The Activity-owned
        // picker may return temporary grants only to this same in-memory session.
        if (!pickerSession.pending && !isChangingConfigurations) finish()
    }
}
