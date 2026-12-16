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
import android.os.SystemClock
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.anilbeesetti.nextplayer.core.ui.theme.NextPlayerTheme
import dev.anilbeesetti.nextplayer.feature.videopicker.screens.vault.VaultScreen
import dev.anilbeesetti.nextplayer.feature.videopicker.screens.vault.VaultStage
import dev.anilbeesetti.nextplayer.feature.videopicker.screens.vault.VaultViewModel
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

class NextVaultActivity : AppCompatActivity() {
    companion object {
        private const val IMPORT_TOKEN = "filorax.lockedFolderImport"
        private data class ImportRequest(val token: String, val uris: List<Uri>, val expires: Long)
        private var importRequest: ImportRequest? = null

        internal fun openForImport(context: Context, uris: List<Uri>): Boolean {
            val sources = uris.filter { it.scheme == "content" && !PrivateVault.isVaultUri(context, it) }.distinct()
            if (sources.isEmpty()) return false
            val token = UUID.randomUUID().toString()
            synchronized(this) {
                importRequest = ImportRequest(token, sources, SystemClock.elapsedRealtime() + 30_000L)
            }
            return try {
                // The nonexported activity receives a one-use token, never raw paths or a durable job.
                context.startActivity(Intent(context, NextVaultActivity::class.java).putExtra(IMPORT_TOKEN, token))
                true
            } catch (_: android.content.ActivityNotFoundException) {
                takeImport(token)
                Toast.makeText(context, "Couldn’t open Locked Folder", Toast.LENGTH_SHORT).show()
                false
            }
        }

        @Synchronized private fun takeImport(token: String?): List<Uri> {
            val pending = importRequest ?: return emptyList()
            if (pending.token != token) return emptyList()
            importRequest = null
            return pending.uris.takeIf { SystemClock.elapsedRealtime() <= pending.expires }.orEmpty()
        }
    }

    private class PickerSession : ViewModel() {
        var pending = false
        var selectedVideos: List<Uri> = emptyList()
    }

    private lateinit var vault: VaultViewModel
    private lateinit var pickerSession: PickerSession
    private var importing: Job? = null
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                pickerSession.pending = false
                pickerSession.selectedVideos = emptyList()
                importing?.cancel()
                finish()
            }
        }
    }
    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { result ->
        val wasPicking = pickerSession.pending
        pickerSession.pending = false
        if (wasPicking) importVideos(result)
    }

    private fun importVideos(sources: List<Uri>) {
        if (isFinishing || !isVaultUnlocked() || sources.isEmpty() || importing?.isActive == true) return
        importing = lifecycleScope.launch {
            var added = 0
            val uris = sources.distinct()
            for (uri in uris) {
                if (!isVaultUnlocked() || isFinishing) break
                if (uri.scheme != "content" || PrivateVault.isVaultUri(this@NextVaultActivity, uri)) continue
                try {
                    importIntoNextVault(this@NextVaultActivity, uri)
                    added++
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Continue with other selected videos if a source is no longer readable.
                }
            }
            val message = when {
                added == uris.size && added == 1 -> "Video copied to Locked Folder"
                added == uris.size -> "$added videos copied to Locked Folder"
                added == 0 -> "Couldn’t add videos to Locked Folder"
                else -> "$added of ${uris.size} videos copied to Locked Folder"
            }
            Toast.makeText(this@NextVaultActivity, message, Toast.LENGTH_SHORT).show()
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
        if (savedInstanceState == null) {
            pickerSession.selectedVideos = takeImport(intent.getStringExtra(IMPORT_TOKEN))
        }
        intent.removeExtra(IMPORT_TOKEN)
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
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                vault.state.collect {
                    if (isVaultUnlocked() && !isFinishing && pickerSession.selectedVideos.isNotEmpty()) {
                        val sources = pickerSession.selectedVideos
                        pickerSession.selectedVideos = emptyList()
                        importVideos(sources)
                    }
                }
            }
        }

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
        if (!isVaultUnlocked() || pickerSession.pending || importing?.isActive == true) return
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
        if (!pickerSession.pending && !isChangingConfigurations) {
            pickerSession.selectedVideos = emptyList()
            importing?.cancel()
            finish()
        }
    }
}
