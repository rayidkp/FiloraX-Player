package com.example.streamplayer

import androidx.core.content.FileProvider

/** Only the new vault's internal directory is resolvable, never shared with another app. */
class FiloraXVaultFileProvider : FileProvider()
