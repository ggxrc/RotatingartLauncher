package com.app.ralaunch.feature.steam.data

import android.content.Context
import android.os.Build
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.feature.steam.model.SteamGuardChallenge
import com.app.ralaunch.feature.steam.model.SteamGuardType
import com.app.ralaunch.feature.steam.model.SteamLoginState
import `in`.dragonbra.javasteam.enums.EOSType
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.authentication.AuthSessionDetails
import `in`.dragonbra.javasteam.steam.authentication.IAuthenticator
import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import `in`.dragonbra.javasteam.steam.handlers.steamapps.callback.LicenseListCallback
import `in`.dragonbra.javasteam.steam.handlers.steamcloud.SteamCloud
import `in`.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails
import `in`.dragonbra.javasteam.steam.handlers.steamuser.SteamUser
import `in`.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback
import `in`.dragonbra.javasteam.steam.steamclient.SteamClient
import `in`.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback
import `in`.dragonbra.javasteam.util.compat.Consumer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.future.asCompletableFuture
import kotlinx.coroutines.future.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CompletableFuture

/**
 * Steam 连接与登录会话（JavaSteam）。
 *
 * - 首次登录：用户名 + 密码 + Steam Guard，成功后只保存 refresh token（[SteamTokenStore]）。
 * - 后续登录：用 refresh token 直接 logOn，不再需要密码。
 * - 同一时刻只维护一个 [SteamClient]；下载器与云存档共用它。
 */
class SteamSession(
    context: Context,
    private val tokenStore: SteamTokenStore
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<SteamLoginState>(SteamLoginState.LoggedOut)
    val state: StateFlow<SteamLoginState> = _state.asStateFlow()

    @Volatile var client: SteamClient? = null
        private set
    @Volatile var licenses: List<License> = emptyList()
        private set
    @Volatile var steamCloud: SteamCloud? = null
        private set
    @Volatile var accountId: Long = 0L
        private set

    private var steamUser: SteamUser? = null
    private var pumpJob: Job? = null
    private var guardAnswer: CompletableDeferred<String>? = null
    private var loggedOn = CompletableDeferred<Unit>()
    private var pendingPassword: Pair<String, String>? = null

    val isLoggedIn: Boolean get() = _state.value is SteamLoginState.LoggedIn
    fun hasSavedSession(): Boolean = tokenStore.load() != null

    /** 使用保存的 refresh token 恢复会话；没有保存的会话时返回 false。 */
    suspend fun resume(): Boolean {
        val saved = tokenStore.load() ?: return false
        if (isLoggedIn) return true
        connectAndWait { logOnWithToken(saved.accountName, saved.refreshToken) }
        return isLoggedIn
    }

    /** 账号密码登录；需要 Steam Guard 时状态变为 [SteamLoginState.NeedsGuard]，由 [submitGuardCode] 继续。 */
    suspend fun login(username: String, password: String) {
        pendingPassword = username.trim() to password
        connectAndWait { beginCredentialAuth() }
    }

    fun submitGuardCode(code: String) {
        guardAnswer?.complete(code.trim())
    }

    fun cancelGuard() {
        guardAnswer?.completeExceptionally(IllegalStateException("cancelled"))
    }

    fun logout(forgetSession: Boolean = true) {
        if (forgetSession) tokenStore.clear()
        runCatching { steamUser?.logOff() }
        shutdown()
        _state.value = SteamLoginState.LoggedOut
    }

    private suspend fun connectAndWait(onConnected: () -> Unit) {
        shutdown()
        _state.value = SteamLoginState.Connecting
        loggedOn = CompletableDeferred()

        val steam = SteamClient()
        val manager = CallbackManager(steam)
        client = steam
        steamUser = steam.getHandler(SteamUser::class.java)
        steamCloud = steam.getHandler(SteamCloud::class.java)

        manager.subscribe(ConnectedCallback::class.java, Consumer { onConnected() })
        manager.subscribe(DisconnectedCallback::class.java, Consumer { cb ->
            if (!loggedOn.isCompleted) {
                fail("Disconnected from Steam")
            } else if (!cb.isUserInitiated) {
                _state.value = SteamLoginState.Failed("Disconnected from Steam")
            }
        })
        manager.subscribe(LoggedOnCallback::class.java, Consumer { onLoggedOn(it) })
        manager.subscribe(LicenseListCallback::class.java, Consumer { cb ->
            if (cb.result == EResult.OK) licenses = cb.licenseList
        })

        pumpJob = scope.launch {
            while (isActive) manager.runWaitCallbacks(500L)
        }
        steam.connect()

        try {
            withTimeout(LOGIN_TIMEOUT_MS) { loggedOn.await() }
        } catch (e: Exception) {
            if (_state.value !is SteamLoginState.Failed) {
                _state.value = SteamLoginState.Failed(e.message ?: "Login failed")
            }
            shutdown()
        }
    }

    private fun beginCredentialAuth() {
        val (user, pass) = pendingPassword ?: return fail("No credentials")
        scope.launch {
            try {
                val details = AuthSessionDetails().apply {
                    username = user
                    password = pass
                    persistentSession = true
                    deviceFriendlyName = "Rotating Art Launcher (${Build.MODEL})"
                    clientOSType = EOSType.WinUnknown
                    authenticator = GuardAuthenticator()
                }
                val session = client!!.authentication.beginAuthSessionViaCredentials(details).await()
                val result = session.pollingWaitForResult().await()
                pendingPassword = null
                tokenStore.save(
                    SteamTokenStore.Session(
                        result.accountName, result.refreshToken, result.newGuardData, session.clientID
                    )
                )
                logOnWithToken(result.accountName, result.refreshToken)
            } catch (e: Exception) {
                AppLog.e(TAG, "Steam 认证失败 / Auth failed", e)
                fail(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun logOnWithToken(account: String, refreshToken: String) {
        val details = LogOnDetails().apply {
            username = account
            accessToken = refreshToken
            shouldRememberPassword = true
            loginID = LOGIN_ID
            clientOSType = EOSType.WinUnknown
        }
        steamUser?.logOn(details)
    }

    private fun onLoggedOn(cb: LoggedOnCallback) {
        if (cb.result == EResult.OK) {
            accountId = cb.clientSteamID?.accountID?.toLong() ?: 0L
            _state.value = SteamLoginState.LoggedIn(tokenStore.load()?.accountName ?: "")
            loggedOn.complete(Unit)
        } else {
            // token 失效/被撤销时必须丢弃，否则每次启动都会重试同一个坏 token
            if (cb.result == EResult.InvalidPassword || cb.result == EResult.AccessDenied ||
                cb.result == EResult.Expired || cb.result == EResult.Revoked
            ) tokenStore.clear()
            fail("Steam logon failed: ${cb.result}")
        }
    }

    private fun fail(message: String) {
        _state.value = SteamLoginState.Failed(message)
        loggedOn.complete(Unit)
    }

    private fun shutdown() {
        guardAnswer?.cancel()
        guardAnswer = null
        pumpJob?.cancel()
        pumpJob = null
        runCatching { client?.disconnect() }
        client = null
        steamUser = null
        steamCloud = null
        licenses = emptyList()
    }

    private inner class GuardAuthenticator : IAuthenticator {
        override fun getDeviceCode(previousCodeWasIncorrect: Boolean): CompletableFuture<String> =
            ask(SteamGuardType.DEVICE_CODE, null, previousCodeWasIncorrect)

        override fun getEmailCode(email: String?, previousCodeWasIncorrect: Boolean): CompletableFuture<String> =
            ask(SteamGuardType.EMAIL_CODE, email, previousCodeWasIncorrect)

        /** 不支持手机端“批准登录”，仅支持输入验证码。 */
        override fun acceptDeviceConfirmation(): CompletableFuture<Boolean> =
            CompletableFuture.completedFuture(false)

        private fun ask(type: SteamGuardType, email: String?, wrong: Boolean): CompletableFuture<String> {
            val answer = CompletableDeferred<String>()
            guardAnswer = answer
            _state.value = SteamLoginState.NeedsGuard(SteamGuardChallenge(type, email, wrong))
            return answer.asCompletableFuture()
        }
    }

    private companion object {
        const val TAG = "SteamSession"
        const val LOGIN_TIMEOUT_MS = 180_000L
        /** 区分本客户端与官方客户端的 login id，避免互相踢下线 */
        const val LOGIN_ID = 0x52414C
    }
}
