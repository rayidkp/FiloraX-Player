# Executed by bootstrap-nextplayer.py after materializing the pinned upstream sources.
# Use FiloraX's no-backup internal storage rather than upstream's app-specific external folder.
vault_repo = "core/data/src/main/java/dev/anilbeesetti/nextplayer/core/data/repository/LocalVaultRepository.kt"
change(vault_repo, """        val base = context.getExternalFilesDir(null) ?: context.filesDir
""", """        val base = context.noBackupFilesDir
""")
# Existing vault copies remain untouched. This is a separate directory/Room index.
f = dest / vault_repo
value = f.read_text()
anchor = 'VAULT_DIR_NAME = "vault"'
if value.count(anchor) != 1:
    raise RuntimeError("Pinned vault directory constant changed")
f.write_text(value.replace(anchor, 'VAULT_DIR_NAME = "filorax_next_vault"'))
# Do not remove the private copy until Android successfully publishes the whole output.
change(vault_repo, """                vaultFile.inputStream().use { it.copyTo(out = output) }""", """                val expected = vaultFile.length()
                check(expected > 0 && vaultFile.inputStream().use { it.copyTo(out = output) } == expected)
                output.flush()""")
change(vault_repo, """                resolver.update(
                    inserted.uri,""", """                check(resolver.update(
                    inserted.uri,""")
change(vault_repo, """                    null,
                )
            }
            vaultFile.delete()
            inserted.relocated""", """                    null,
                ) == 1)
            }
            if (!vaultFile.delete()) error("Could not retire the private copy")
            inserted.relocated""")
