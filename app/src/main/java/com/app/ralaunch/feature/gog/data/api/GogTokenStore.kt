package com.app.ralaunch.feature.gog.data.api

import android.content.Context
import com.app.ralaunch.core.common.KeystoreEncryptedFileStore
import com.app.ralaunch.core.logging.AppLog
import org.json.JSONObject

/**
 * Tokens da GOG guardados com o mesmo padrão da Steam: arquivo JSON com os
 * tokens criptografados com AES-GCM no Android Keystore. Antes os tokens
 * ficavam em SharedPreferences sem criptografia.
 */
class GogTokenStore(context: Context) {

    data class Tokens(
        val accessToken: String,
        val refreshToken: String,
        val expiryMs: Long
    )

    private val store = KeystoreEncryptedFileStore(context, FILE_NAME, ALIAS)

    @Synchronized
    fun load(): Tokens? {
        val json = store.loadJson() ?: return null
        return try {
            Tokens(
                accessToken = store.decrypt(json.getString(KEY_ACCESS)),
                refreshToken = store.decrypt(json.getString(KEY_REFRESH)),
                expiryMs = json.optLong(KEY_EXPIRY, 0L)
            )
        } catch (e: Exception) {
            AppLog.w(TAG, "Failed to read GOG session, clearing: ${e.message}")
            clear()
            null
        }
    }

    @Synchronized
    fun save(tokens: Tokens) {
        val json = JSONObject()
            .put("version", 1)
            .put(KEY_ACCESS, store.encrypt(tokens.accessToken))
            .put(KEY_REFRESH, store.encrypt(tokens.refreshToken))
            .put(KEY_EXPIRY, tokens.expiryMs)
        store.saveJson(json)
    }

    @Synchronized
    fun clear() {
        store.clear()
    }

    private companion object {
        const val TAG = "GogTokenStore"
        const val FILE_NAME = "gog_session.json"
        const val ALIAS = "ralaunch_gog_token"
        const val KEY_ACCESS = "accessToken"
        const val KEY_REFRESH = "refreshToken"
        const val KEY_EXPIRY = "tokenExpiry"
    }
}
