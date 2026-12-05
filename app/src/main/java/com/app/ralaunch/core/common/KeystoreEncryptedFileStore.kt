package com.app.ralaunch.core.common

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.app.ralaunch.core.logging.AppLog
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Arquivo JSON com valores sensíveis criptografados com AES-GCM no Android
 * Keystore. Extraído de [com.app.ralaunch.feature.steam.data.SteamTokenStore]
 * para reutilizar o mesmo padrão sem duplicar o código de criptografia
 * (ex.: tokens da GOG).
 *
 * Cada store tem seu próprio arquivo e alias de chave; o formato é o mesmo:
 * campos de texto sensível guardados como Base64(iv + ciphertext).
 */
class KeystoreEncryptedFileStore(
    context: Context,
    fileName: String,
    private val keyAlias: String
) {
    private val file = File(context.filesDir, fileName)

    /** Lê o JSON; null quando o arquivo não existe ou está ilegível. */
    @Synchronized
    fun loadJson(): JSONObject? {
        if (!file.isFile) return null
        return runCatching { JSONObject(file.readText()) }.getOrElse {
            AppLog.w(TAG, "Failed to read $file: ${it.message}")
            null
        }
    }

    @Synchronized
    fun saveJson(json: JSONObject) {
        file.writeText(json.toString())
    }

    @Synchronized
    fun clear() {
        file.delete()
    }

    fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = cipher.iv + cipher.doFinal(plain.toByteArray())
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    fun decrypt(encoded: String): String {
        val raw = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORM).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, IV_SIZE))
        }
        return String(cipher.doFinal(raw, IV_SIZE, raw.size - IV_SIZE))
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private companion object {
        const val TAG = "KeystoreStore"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
