package com.app.ralaunch.feature.steam.data

import android.content.Context
import com.app.ralaunch.core.common.KeystoreEncryptedFileStore
import com.app.ralaunch.core.logging.AppLog
import org.json.JSONObject

/**
 * 保存 Steam refresh token。
 * 文件为 JSON，token 字段使用 Android Keystore 的 AES-GCM 加密；密码从不落盘。
 * Criptografia delegada a [KeystoreEncryptedFileStore] (mesmo arquivo, alias e
 * formato de antes — sem migração de dados).
 */
class SteamTokenStore(context: Context) {

    data class Session(
        val accountName: String,
        val refreshToken: String,
        val guardData: String?,
        /** AuthSession.clientID，Steam Cloud 上传批次需要 */
        val clientId: Long = 0L
    )

    private val store = KeystoreEncryptedFileStore(context, FILE_NAME, ALIAS)

    @Synchronized
    fun load(): Session? {
        val json = store.loadJson() ?: return null
        return try {
            Session(
                accountName = json.getString(KEY_ACCOUNT),
                refreshToken = store.decrypt(json.getString(KEY_TOKEN)),
                guardData = json.optString(KEY_GUARD).takeIf { it.isNotEmpty() }?.let(store::decrypt),
                clientId = json.optLong(KEY_CLIENT, 0L)
            )
        } catch (e: Exception) {
            AppLog.w(TAG, "读取 Steam 会话失败，已清除 / Failed to read session, clearing: ${e.message}")
            clear()
            null
        }
    }

    @Synchronized
    fun save(session: Session) {
        val json = JSONObject()
            .put("version", 1)
            .put(KEY_ACCOUNT, session.accountName)
            .put(KEY_TOKEN, store.encrypt(session.refreshToken))
            .put(KEY_CLIENT, session.clientId)
        session.guardData?.let { json.put(KEY_GUARD, store.encrypt(it)) }
        store.saveJson(json)
    }

    @Synchronized
    fun clear() {
        store.clear()
    }

    private companion object {
        const val TAG = "SteamTokenStore"
        const val FILE_NAME = "steam_session.json"
        const val ALIAS = "ralaunch_steam_token"
        const val KEY_ACCOUNT = "account"
        const val KEY_TOKEN = "refreshToken"
        const val KEY_GUARD = "guardData"
        const val KEY_CLIENT = "clientId"
    }
}
