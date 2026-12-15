package com.example.streamplayer

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.Formatter
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LockedFolderFragment : Fragment(R.layout.fragment_locked_folder) {
    private var unlocked = false
    private var confirming = false
    private var grantOnResume = false
    private var ownsSecureFlag = false
    private var pendingImport: List<Uri> = emptyList()
    private var worker: Job? = null
    private var deleteDialog: AlertDialog? = null
    private var binding: VaultScreen? = null
    private var rows: MediaLibraryRows<PrivateVault.Item>? = null

    private val credentialPrompt = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        confirming = false
        grantOnResume = result.resultCode == Activity.RESULT_OK && deviceSecure()
        if (isResumed) acceptGrant()
    }

    private val pickMedia = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        // The picker is external: its result is not itself an authorization to access the vault.
        pendingImport = uris.distinct()
        unlocked = false
        grantOnResume = false
        if (isResumed) redact()
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        super.onViewCreated(view, state)
        val secureFlag = WindowManager.LayoutParams.FLAG_SECURE
        requireActivity().window.let { window ->
            ownsSecureFlag = window.attributes.flags and secureFlag == 0
            if (ownsSecureFlag) window.addFlags(secureFlag)
        }
        val screen = VaultScreen(view)
        binding = screen
        listOf(screen.gate, screen.actions).forEach(::styleCard)
        val context = requireContext()
        rows = MediaLibraryRows(
            key = { it.id },
            title = { it.name },
            detail = { Formatter.formatShortFileSize(context, it.bytes) },
            onClick = { item, _ -> play(item) },
            onMenu = { anchor, item, _ ->
                if (canAccess()) anchor.libraryMenu(
                    "Play" to { play(item) },
                    "Delete copy" to { confirmDelete(item) }
                )
            },
        )
        screen.rows.layoutManager = LinearLayoutManager(context)
        screen.rows.itemAnimator = null
        screen.rows.adapter = rows
        screen.unlock.setOnClickListener {
            if (deviceSecure()) requestCredential() else openScreenLockSettings()
        }
        screen.importButton.setOnClickListener {
            if (canAccess()) pickMedia.launch(arrayOf("video/*", "audio/*"))
        }
        redact()
    }

    override fun onResume() {
        super.onResume()
        acceptGrant()
    }

    override fun onPause() {
        // A live authentication owns no persistent UI or media permission. Redact before leaving.
        unlocked = false
        grantOnResume = false
        worker?.cancel()
        worker = null
        deleteDialog?.dismiss()
        deleteDialog = null
        redact()
        super.onPause()
    }

    override fun onDestroyView() {
        unlocked = false
        grantOnResume = false
        pendingImport = emptyList()
        worker?.cancel()
        worker = null
        binding?.rows?.adapter = null
        rows = null
        binding = null
        if (ownsSecureFlag) activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        ownsSecureFlag = false
        super.onDestroyView()
    }

    private fun canAccess() = unlocked && isResumed && deviceSecure()

    private fun deviceSecure(): Boolean =
        context?.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    @Suppress("DEPRECATION")
    private fun requestCredential() {
        if (confirming) return
        val manager = requireContext().getSystemService(KeyguardManager::class.java)
        if (manager?.isDeviceSecure != true) { redact(); return }
        val prompt = manager.createConfirmDeviceCredentialIntent("Unlock Locked folder", null)
        if (prompt == null) { redact(); return }
        confirming = true
        try {
            credentialPrompt.launch(prompt)
            redact()
        } catch (_: Exception) {
            confirming = false
            redact()
        }
    }

    private fun openScreenLockSettings() {
        runCatching { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
    }

    private fun acceptGrant() {
        if (grantOnResume) {
            grantOnResume = false
            if (deviceSecure()) {
                unlocked = true
                val selected = pendingImport
                pendingImport = emptyList()
                if (selected.isEmpty()) refresh() else copySelected(selected)
                return
            }
        }
        if (!canAccess()) redact()
    }

    private fun redact() {
        val screen = binding ?: return
        screen.rows.isVisible = false
        rows?.submit(emptyList())
        screen.actions.isVisible = false
        screen.count.text = ""
        screen.notice.isVisible = false
        screen.notice.text = ""
        screen.gate.isVisible = true
        val secure = deviceSecure()
        screen.status.text = if (secure) "Locked" else "Set a screen lock in Android Settings"
        screen.unlock.text = when {
            !secure -> "Settings"
            pendingImport.isNotEmpty() -> "Unlock to import"
            else -> "Unlock"
        }
        screen.unlock.isEnabled = !confirming
    }

    private fun refresh() = doPrivateWork { context -> PrivateVault.list(context) }

    private fun copySelected(uris: List<Uri>) {
        var failures = 0
        doPrivateWork(working = "Importing…", finished = {
            if (failures > 0) {
                Toast.makeText(requireContext(), "Some files could not be copied", Toast.LENGTH_SHORT).show()
            }
        }) { context ->
            for (uri in uris) {
                try {
                    PrivateVault.copy(context, uri)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    failures++
                }
            }
            PrivateVault.list(context)
        }
    }

    private fun play(item: PrivateVault.Item) {
        if (!canAccess() || worker?.isActive == true) return
        startActivity(PlayerActivity.privateIntent(requireContext(), item.playbackEntry()))
    }

    private fun confirmDelete(item: PrivateVault.Item) {
        if (!canAccess() || worker?.isActive == true) return
        deleteDialog?.dismiss()
        deleteDialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Delete private copy?")
            .setMessage("The original file will stay where it is.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                doPrivateWork(working = "Deleting…") { context ->
                    check(PrivateVault.delete(context, item.id))
                    PrivateVault.list(context)
                }
            }.show()
    }

    private fun doPrivateWork(
        working: String = "",
        finished: () -> Unit = {},
        read: suspend (Context) -> List<PrivateVault.Item>,
    ) {
        if (!canAccess()) return
        val screen = binding ?: return
        val context = requireContext().applicationContext
        worker?.cancel()
        screen.gate.isVisible = false
        screen.actions.isVisible = true
        screen.importButton.isEnabled = false
        screen.count.text = "Private media"
        screen.notice.isVisible = working.isNotEmpty()
        screen.notice.text = working
        worker = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val items = withContext(Dispatchers.IO) { read(context) }
                if (!canAccess() || binding !== screen) return@launch
                rows?.submit(items)
                screen.rows.isVisible = items.isNotEmpty()
                screen.count.text = if (items.size == 1) "1 private item" else "${items.size} private items"
                screen.notice.text = "No private media yet"
                screen.notice.isVisible = items.isEmpty()
                finished()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (canAccess() && binding === screen) {
                    screen.notice.text = "Private media could not be opened"
                    screen.notice.isVisible = true
                }
            } finally {
                if (canAccess() && binding === screen) screen.importButton.isEnabled = true
            }
        }
    }

    private fun styleCard(card: MaterialCardView) {
        val surface = MaterialColors.getColor(card, MaterialR.attr.colorSurface)
        val foreground = MaterialColors.getColor(card, MaterialR.attr.colorOnSurface)
        card.setCardBackgroundColor(MaterialColors.layer(surface, foreground, .045f))
        card.setStrokeColor(ColorStateList.valueOf(MaterialColors.layer(surface, foreground, .09f)))
        card.strokeWidth = resources.displayMetrics.density.toInt().coerceAtLeast(1)
    }

    private class VaultScreen(view: View) {
        val gate: MaterialCardView = view.findViewById(R.id.vault_lock_card)
        val actions: MaterialCardView = view.findViewById(R.id.vault_actions)
        val status: TextView = view.findViewById(R.id.vault_gate_status)
        val count: TextView = view.findViewById(R.id.vault_item_count)
        val notice: TextView = view.findViewById(R.id.vault_notice)
        val unlock: MaterialButton = view.findViewById(R.id.vault_unlock)
        val importButton: MaterialButton = view.findViewById(R.id.vault_import)
        val rows: RecyclerView = view.findViewById(R.id.vault_rows)
    }
}
