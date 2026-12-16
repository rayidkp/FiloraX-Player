package com.example.streamplayer

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class SubDlKeyStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "subtitle-provider-key.v1"))

    fun read(): String? = runCatching {
        val blob = file.readFully()
        require(blob.size in 29..1052)
        aes().run {
            init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, blob.copyOfRange(0, 12)))
            String(doFinal(blob.copyOfRange(12, blob.size)), Charsets.UTF_8)
        }.takeIf(::valid)
    }.getOrNull()

    fun save(value: String) {
        require(valid(value)) { "Enter a valid SubDL API key." }
        val valueBytes = value.toByteArray(Charsets.UTF_8)
        try {
            val cipher = aes()
            cipher.init(Cipher.ENCRYPT_MODE, key(true))
            val data = cipher.iv + cipher.doFinal(valueBytes)
            require(cipher.iv.size == 12)
            val out = file.startWrite()
            try {
                out.write(data)
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        } finally {
            valueBytes.fill(0)
        }
    }

    fun clear() {
        file.delete()
        runCatching { keystore().deleteEntry(ALIAS) }
    }

    private fun aes() = Cipher.getInstance("AES/GCM/NoPadding")
    private fun keystore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun key(create: Boolean): SecretKey {
        (keystore().getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }

    companion object {
        private const val ALIAS = "filorax-subdl-api-v1"
        fun valid(value: String) = value.length in 8..1000 && value.all { it.code in 33..126 }
    }
}
