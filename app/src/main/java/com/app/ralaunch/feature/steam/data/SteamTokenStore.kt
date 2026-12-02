package com.app.ralaunch.feature.steam.data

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
 * 保存 Steam refresh token。
 * 文件为 JSON，token 字段使用 Android Keystore 的 AES-GCM 加密；密码从不落盘。
 */
class SteamTokenStore(context: Context) {

    data class Session(
        val accountName: String,
        val refreshToken: String,
        val guardData: String?,
        /** AuthSession.clientID，Steam Cloud 上传批次需要 */
        val clientId: Long = 0L
    )

    private val file = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun load(): Session? {
        if (!file.isFile) return null
        return try {
            val json = JSONObject(file.readText())
            Session(
                accountName = json.getString(KEY_ACCOUNT),
                refreshToken = decrypt(json.getString(KEY_TOKEN)),
                guardData = json.optString(KEY_GUARD).takeIf { it.isNotEmpty() }?.let(::decrypt),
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
            .put(KEY_TOKEN, encrypt(session.refreshToken))
            .put(KEY_CLIENT, session.clientId)
        session.guardData?.let { json.put(KEY_GUARD, encrypt(it)) }
        file.writeText(json.toString())
    }

    @Synchronized
    fun clear() {
        file.delete()
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = cipher.iv + cipher.doFinal(plain.toByteArray())
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val raw = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORM).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, IV_SIZE))
        }
        return String(cipher.doFinal(raw, IV_SIZE, raw.size - IV_SIZE))
    }

    private companion object {
        const val TAG = "SteamTokenStore"
        const val FILE_NAME = "steam_session.json"
        const val ALIAS = "ralaunch_steam_token"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val KEY_ACCOUNT = "account"
        const val KEY_TOKEN = "refreshToken"
        const val KEY_GUARD = "guardData"
        const val KEY_CLIENT = "clientId"
    }
}
