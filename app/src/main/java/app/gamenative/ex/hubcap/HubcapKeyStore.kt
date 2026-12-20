package app.gamenative.ex.hubcap

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES key stays in Android Keystore. The encrypted token lives outside Android backup. */
internal class HubcapKeyStore(file: File) {
    private val storage = AtomicFile(file)
    private val alias = "steamidra.hubcap.api.v1"

    @Synchronized fun save(value: String) {
        val key = value.trim()
        if (key.isEmpty()) { storage.delete(); return }
        if (key.length > 4096 || key.any { it.code !in 33..126 }) throw HubcapException("Enter a valid Hubcap API key")
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val encrypted = cipher.doFinal(key.toByteArray(Charsets.UTF_8))
            val stream = storage.startWrite()
            try {
                stream.write(byteArrayOf(1, cipher.iv.size.toByte()))
                stream.write(cipher.iv)
                stream.write(encrypted)
                storage.finishWrite(stream)
            } catch (e: Exception) { storage.failWrite(stream); throw e }
        } catch (e: Exception) { throw HubcapException("Could not securely save the Hubcap API key", e) }
    }

    @Synchronized fun read(): String? {
        if (!storage.baseFile.exists() && !File(storage.baseFile.path + ".bak").exists()) return null
        try {
            val data = storage.openRead().use { stream ->
                if (stream.channel.size() !in 30..8192) throw HubcapException("Stored Hubcap key is invalid; enter it again")
                val bytes = stream.readBytes()
                if (bytes.size !in 30..8192) throw HubcapException("Stored Hubcap key is invalid; enter it again")
                bytes
            }
            val ivSize = data[1].toInt() and 0xff
            if (data[0].toInt() != 1 || ivSize != 12 || data.size <= 2 + ivSize + 16) throw HubcapException("Stored Hubcap key is invalid; enter it again")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, data.copyOfRange(2, 2 + ivSize)))
            return cipher.doFinal(data.copyOfRange(2 + ivSize, data.size)).toString(Charsets.UTF_8)
        } catch (e: Exception) { throw HubcapException("Cannot unlock the saved Hubcap API key. Enter it again in Settings.", e) }
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
}
