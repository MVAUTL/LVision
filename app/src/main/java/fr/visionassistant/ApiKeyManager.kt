package fr.visionassistant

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

internal class ApiKeyManager(
    context: Context,
    private val alias: String,
    fileName: String
) {
    private val file = AtomicFile(File(context.noBackupFilesDir, fileName))
    private val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun read(): String? {
        if (!file.baseFile.exists()) return null
        val encrypted = file.readFully()
        require(encrypted.size > IV_SIZE + 16)
        val key = store.getKey(alias, null) as? SecretKey ?: error("Clé locale indisponible")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, encrypted.copyOf(IV_SIZE)))
        return cipher.doFinal(encrypted, IV_SIZE, encrypted.size - IV_SIZE).toString(Charsets.UTF_8)
    }

    fun save(value: String) {
        val key = store.getKey(alias, null) as? SecretKey
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(
                        alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                    ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build()
                )
                generateKey()
            }

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        check(cipher.iv.size == IV_SIZE)
        val encrypted = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val output = file.startWrite()
        try {
            output.write(encrypted)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    fun remove() {
        store.deleteEntry(alias)
        file.delete()
    }

    private companion object {
        const val IV_SIZE = 12
    }
}
