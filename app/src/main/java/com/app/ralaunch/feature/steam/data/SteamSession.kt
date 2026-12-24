package com.app.ralaunch.feature.steam.data

import android.content.Context
import android.os.Build
import android.os.Process
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.feature.steam.model.SteamGuardChallenge
import com.app.ralaunch.feature.steam.model.SteamGuardType
import com.app.ralaunch.feature.steam.model.SteamLoginState
import `in`.dragonbra.javasteam.enums.EOSType
import `in`.dragonbra.javasteam.enums.EPersonaState
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.networking.steam3.IConnectionFactory
import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import `in`.dragonbra.javasteam.steam.discovery.FileServerListProvider
import `in`.dragonbra.javasteam.steam.discovery.IServerListProvider
import `in`.dragonbra.javasteam.steam.discovery.ServerQuality
import `in`.dragonbra.javasteam.steam.discovery.ServerRecord
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthSessionGuardType
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesPlayerSteamclient.CPlayer_GetOwnedGames_Request
import `in`.dragonbra.javasteam.rpc.service.Player
import `in`.dragonbra.javasteam.steam.authentication.AuthSessionDetails
import `in`.dragonbra.javasteam.steam.authentication.CredentialsAuthSession
import `in`.dragonbra.javasteam.steam.authentication.IAuthenticator
import `in`.dragonbra.javasteam.steam.handlers.steamapps.GamePlayedInfo
import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import `in`.dragonbra.javasteam.steam.handlers.steamapps.SteamApps
import `in`.dragonbra.javasteam.steam.handlers.steamapps.callback.LicenseListCallback
import `in`.dragonbra.javasteam.steam.handlers.steamcloud.SteamCloud
import `in`.dragonbra.javasteam.steam.handlers.steamfriends.SteamFriends
import `in`.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails
import `in`.dragonbra.javasteam.steam.handlers.steamuser.SteamUser
import `in`.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback
import `in`.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages
import `in`.dragonbra.javasteam.steam.steamclient.SteamClient
import `in`.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager
import `in`.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback
import `in`.dragonbra.javasteam.util.compat.Consumer
import `in`.dragonbra.javasteam.util.log.LogListener
import `in`.dragonbra.javasteam.util.log.LogManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.future.asCompletableFuture
import kotlinx.coroutines.future.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.io.File
import java.security.Security
import java.time.Instant
import java.util.EnumSet
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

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

    /**
     * Compartilhada entre clientes para que servidores que falharam continuem marcados.
     * WebSocket (porta 443) passa onde o TCP 27017 é bloqueado; a lista de CMs fica em disco
     * para não depender da Web API a cada login.
     */
    private val configuration: SteamConfiguration by lazy {
        SteamConfiguration.create(Consumer { b ->
            b.withProtocolTypes(EnumSet.of(ProtocolTypes.TCP, ProtocolTypes.WEB_SOCKET))
                .withConnectionFactory(
                    IConnectionFactory { cfg, protocol ->
                        if (protocol.contains(ProtocolTypes.WEB_SOCKET)) {
                            OkHttpWebSocketConnection(cfg.httpClient, cfg.connectionTimeout)
                        } else {
                            null
                        }
                    }.thenResolve(IConnectionFactory.DEFAULT)
                )
                .withServerListProvider(
                    PreferPort443ServerListProvider(
                        FileServerListProvider(File(appContext.filesDir, "steam_servers.bin"))
                    )
                )
                .withHttpClient(
                    OkHttpClient.Builder()
                        .dispatcher(Dispatcher().apply {
                            maxRequests = 128
                            maxRequestsPerHost = 32
                        })
                        .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
                        .connectTimeout(15, TimeUnit.SECONDS)
                        .readTimeout(30, TimeUnit.SECONDS)
                        .writeTimeout(30, TimeUnit.SECONDS)
                        .build()
                )
                .withConnectionTimeout(CONNECT_TIMEOUT_MS)
        })
    }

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
    private var steamApps: SteamApps? = null
    private var steamFriends: SteamFriends? = null
    private var pumpJob: Job? = null
    private var authJob: Job? = null
    private var attemptTimeoutJob: Job? = null
    private var guardAnswer: CompletableDeferred<String>? = null
    @Volatile private var authSession: CredentialsAuthSession? = null
    @Volatile private var loggedOn = CompletableDeferred(Unit)
    @Volatile private var pendingPassword: Pair<String, String>? = null

    val isLoggedIn: Boolean get() = _state.value is SteamLoginState.LoggedIn
    internal val steamId64: Long get() = STEAM_ID64_BASE + accountId
    fun hasSavedSession(): Boolean = tokenStore.load() != null

    /**
     * Transmite pra Steam que o usuário está jogando [appId], ou limpa a
     * presença com null. Best-effort: sem sessão ativa não faz nada e uma
     * falha aqui nunca pode derrubar o lançamento do jogo.
     *
     * Assinaturas conferidas no JavaSteam 1.8.0:
     * `SteamApps.notifyGamesPlayed(List<GamePlayedInfo>, EOSType, Int, Boolean)`,
     * limpeza chamando só com `clientOsType` (lista vazia por padrão), e
     * `SteamFriends.setPersonaState(EPersonaState)`.
     */
    fun setPlaying(appId: Int?) {
        if (!isLoggedIn) return
        runCatching {
            if (appId == null) {
                steamApps?.notifyGamesPlayed(clientOsType = EOSType.AndroidUnknown)
            } else {
                steamFriends?.setPersonaState(EPersonaState.Online)
                steamApps?.notifyGamesPlayed(
                    listOf(
                        GamePlayedInfo(
                            gameId = appId.toLong(),
                            processId = Process.myPid(),
                            ownerId = accountId.toInt(),
                            gameBuildId = 0
                        )
                    ),
                    EOSType.AndroidUnknown
                )
            }
            AppLog.i(TAG, "Steam presence playing=${appId ?: "cleared"}")
        }.onFailure { AppLog.w(TAG, "Steam presence update failed: ${it.message}") }
    }

    /** Tempo de jogo de um app na conta Steam, como a Steam registra. */
    data class SteamPlaytime(val totalMs: Long, val lastPlayedAtMs: Long)

    /**
     * Busca o playtime_forever de todos os jogos da conta pelo serviço
     * unificado Player.GetOwnedGames, na sessão CM já logada (sem Web API
     * key). Retorna appId -> tempo; vazio sem sessão ou em qualquer falha —
     * quem chama trata como "nada a sincronizar".
     */
    suspend fun fetchSteamPlaytime(): Map<Int, SteamPlaytime> {
        val steam = client ?: return emptyMap()
        if (!isLoggedIn || accountId == 0L) return emptyMap()
        val unified = steam.getHandler(SteamUnifiedMessages::class.java) ?: return emptyMap()
        val request = CPlayer_GetOwnedGames_Request.newBuilder()
            .setSteamid(steamId64)
            .setIncludePlayedFreeGames(true)
            .build()
        val response = withTimeout(PLAYTIME_TIMEOUT_MS) {
            unified.createService<Player>().getOwnedGames(request).await()
        }
        if (response.result != EResult.OK) {
            AppLog.w(TAG, "GetOwnedGames falhou: ${response.result}")
            return emptyMap()
        }
        return response.body.gamesList.associate { game ->
            game.appid to SteamPlaytime(
                totalMs = game.playtimeForever * 60_000L,
                lastPlayedAtMs = game.rtimeLastPlayed * 1_000L
            )
        }
    }

    /** 使用保存的 refresh token 恢复会话；没有保存的会话时返回 false。 */
    suspend fun resume(): Boolean {
        requestLogin()?.await()
        return isLoggedIn
    }

    /** 账号密码登录；需要 Steam Guard 时状态变为 [SteamLoginState.NeedsGuard]，由 [submitGuardCode] 继续。 */
    suspend fun login(username: String, password: String) {
        requestLogin(username.trim() to password)?.await()
    }

    fun submitGuardCode(code: String) {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) return
        val pending = guardAnswer
        if (pending != null && !pending.isCompleted) {
            pending.complete(trimmed)
            return
        }
        // Aguardando aprovação no app: o código do autenticador é enviado para a mesma sessão,
        // e o polling em andamento recebe o resultado assim que o Steam aceita.
        val challenge = (_state.value as? SteamLoginState.NeedsGuard)?.challenge ?: return
        if (challenge.type != SteamGuardType.DEVICE_CONFIRMATION) return
        val auth = authSession ?: return
        scope.launch {
            try {
                auth.sendSteamGuardCode(trimmed, EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "Código Steam Guard recusado / Guard code rejected: ${e.message}")
                if (_state.value is SteamLoginState.NeedsGuard) {
                    _state.value = SteamLoginState.NeedsGuard(challenge.copy(previousCodeWrong = true))
                }
            }
        }
    }

    fun cancelGuard() {
        guardAnswer?.completeExceptionally(IllegalStateException("cancelled"))
    }

    @Synchronized
    fun logout(forgetSession: Boolean = true) {
        if (forgetSession) tokenStore.clear()
        runCatching { steamUser?.logOff() }
        shutdown()
        pendingPassword = null
        _state.value = SteamLoginState.LoggedOut
        loggedOn.complete(Unit)
    }

    /**
     * A UI e o sync aguardam o mesmo login. O socket pertence à sessão em IO:
     * o timeout curto do sync cancela só a espera dele, sem derrubar a conexão.
     */
    @Synchronized
    private fun requestLogin(credentials: Pair<String, String>? = null): CompletableDeferred<Unit>? {
        if (isLoggedIn) return null
        if (!loggedOn.isCompleted) return loggedOn
        if (credentials == null && !hasSavedSession()) return null

        pendingPassword = credentials
        _state.value = SteamLoginState.Connecting
        val deferred = CompletableDeferred<Unit>()
        loggedOn = deferred
        scope.launch { connectAndWait(deferred) }
        return deferred
    }

    private suspend fun connectAndWait(deferred: CompletableDeferred<Unit>) {
        var reconnects = 0

        // Cada tentativa usa um SteamClient novo. Reutilizar o mesmo após uma queda deixa o
        // CMClient com `connection` != null (ex.: connect() falhou antes de abrir o socket) e o
        // próximo connect() estoura AssertionError, que é um Error e derrubava o app inteiro.
        fun startAttempt() {
            if (deferred.isCompleted) return
            val steam = SteamClient(configuration)
            val manager = CallbackManager(steam)

            // Callbacks de um cliente já descartado (ex.: o resume ao abrir a tela) não podem
            // derrubar a tentativa atual.
            fun current() = client === steam && loggedOn === deferred

            // O CM pode responder ServiceUnavailable e logo depois desconectar.
            // Os dois callbacks do mesmo cliente contam como uma só tentativa.
            var retryScheduled = false
            fun retryOrFail(message: String) {
                val nextRetry = synchronized(this@SteamSession) {
                    if (client !== steam || loggedOn !== deferred || retryScheduled || deferred.isCompleted) return
                    if (reconnects >= MAX_RECONNECTS) {
                        fail(message, steam)
                        return
                    }
                    retryScheduled = true
                    attemptTimeoutJob?.cancel()
                    attemptTimeoutJob = null
                    reconnects++
                    reconnects
                }
                AppLog.w(TAG, "$message (retry=$nextRetry)")
                scope.launch {
                    delay(RECONNECT_DELAY_MS * nextRetry)
                    if (current() && !deferred.isCompleted) startAttempt()
                }
            }

            manager.subscribe(ConnectedCallback::class.java, Consumer {
                if (!current() || retryScheduled || deferred.isCompleted) return@Consumer
                AppLog.i(TAG, "已连接 Steam CM / Connected to Steam CM")
                if (pendingPassword != null) {
                    beginCredentialAuth(steam)
                } else {
                    // Uma reconexão depois do Guard já usa o token que acabamos de salvar.
                    val saved = tokenStore.load() ?: return@Consumer fail("No saved session", steam)
                    if (current()) logOnWithToken(steam, saved.accountName, saved.refreshToken)
                }
            })
            manager.subscribe(DisconnectedCallback::class.java, Consumer { cb ->
                if (!current() || retryScheduled) return@Consumer
                AppLog.w(TAG, "Steam 连接断开 / Disconnected (userInitiated=${cb.isUserInitiated}, loggedOn=${deferred.isCompleted}, retry=$reconnects)")
                when {
                    !deferred.isCompleted -> retryOrFail("Disconnected from Steam (tried ${reconnects + 1} servers; check your connection)")
                    cb.isUserInitiated -> Unit
                    isLoggedIn -> _state.value = SteamLoginState.Failed("Disconnected from Steam")
                }
            })
            manager.subscribe(LoggedOnCallback::class.java, Consumer { cb ->
                if (!current() || retryScheduled || deferred.isCompleted) return@Consumer
                when (cb.result) {
                    EResult.ServiceUnavailable, EResult.TryAnotherCM -> retryOrFail("Steam logon failed: ${cb.result}")
                    else -> onLoggedOn(steam, cb)
                }
            })
            manager.subscribe(LicenseListCallback::class.java, Consumer { cb ->
                if (current() && cb.result == EResult.OK) licenses = cb.licenseList
            })

            synchronized(this) {
                if (deferred.isCompleted || loggedOn !== deferred) return
                shutdown()
                client = steam
                steamUser = steam.getHandler(SteamUser::class.java)
                steamCloud = steam.getHandler(SteamCloud::class.java)
                steamApps = steam.getHandler(SteamApps::class.java)
                steamFriends = steam.getHandler(SteamFriends::class.java)
                pumpJob = scope.launch {
                    while (isActive) manager.runWaitCallbacks(500L)
                }
                attemptTimeoutJob = scope.launch {
                    delay(ATTEMPT_TIMEOUT_MS)
                    if (current() && !deferred.isCompleted && _state.value is SteamLoginState.Connecting) {
                        runCatching {
                            steam.currentEndpoint?.let { ep ->
                                steam.servers.tryMark(ep, ProtocolTypes.WEB_SOCKET, ServerQuality.BAD)
                            }
                        }
                        retryOrFail("Steam connection timed out (tried ${reconnects + 1} servers)")
                    }
                }
            }
            try {
                steam.connect()
            } catch (t: Throwable) {
                // AssertionError & cia. não são Exception: sem isso o handler global mata o processo
                AppLog.e(TAG, "Steam connect falhou / connect failed", t)
                fail(t.message ?: t.javaClass.simpleName, steam)
            } finally {
                if (!current()) runCatching { steam.disconnect() }
            }
        }

        try {
            withTimeout(LOGIN_TIMEOUT_MS) {
                startAttempt()
                deferred.await()
            }
        } catch (e: Exception) {
            synchronized(this) {
                if (loggedOn === deferred) fail(e.message ?: "Login failed", client)
            }
        } finally {
            synchronized(this) {
                if (loggedOn === deferred && _state.value is SteamLoginState.Failed) shutdown()
            }
        }
    }

    @Synchronized
    private fun beginCredentialAuth(steam: SteamClient) {
        if (client !== steam || loggedOn.isCompleted) return
        val (user, pass) = pendingPassword ?: return fail("No credentials", steam)
        authJob?.cancel()
        authJob = scope.launch {
            try {
                val details = AuthSessionDetails().apply {
                    username = user
                    password = pass
                    persistentSession = true
                    deviceFriendlyName = "Rotating Art Launcher (${Build.MODEL})"
                    clientOSType = EOSType.WinUnknown
                    authenticator = GuardAuthenticator()
                }
                val session = steam.authentication.beginAuthSessionViaCredentials(details).await()
                if (client !== steam) return@launch
                authSession = session
                val result = session.pollingWaitForResult().await()
                synchronized(this@SteamSession) {
                    if (client !== steam || loggedOn.isCompleted) return@launch
                    authSession = null
                    pendingPassword = null
                    tokenStore.save(
                        SteamTokenStore.Session(
                            result.accountName, result.refreshToken, result.newGuardData, session.clientID
                        )
                    )
                    _state.value = SteamLoginState.Connecting
                }
                logOnWithToken(steam, result.accountName, result.refreshToken)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e(TAG, "Steam 认证失败 / Auth failed", e)
                // Conexão caiu no meio da autenticação: quem decide é o DisconnectedCallback
                // (reconecta e reinicia a autenticação, ou falha depois das tentativas)
                if (!steam.isConnected) return@launch
                fail(e.message ?: e.javaClass.simpleName, steam)
            }
        }
    }

    private fun logOnWithToken(steam: SteamClient, account: String, refreshToken: String) {
        val details = LogOnDetails().apply {
            username = account
            accessToken = refreshToken
            shouldRememberPassword = true
            loginID = LOGIN_ID
            clientOSType = EOSType.WinUnknown
        }
        steam.getHandler(SteamUser::class.java)?.logOn(details)
    }

    @Synchronized
    private fun onLoggedOn(steam: SteamClient, cb: LoggedOnCallback) {
        if (client !== steam || loggedOn.isCompleted) return
        if (cb.result == EResult.OK) {
            attemptTimeoutJob?.cancel()
            attemptTimeoutJob = null
            accountId = cb.clientSteamID?.accountID?.toLong() ?: 0L
            _state.value = SteamLoginState.LoggedIn(tokenStore.load()?.accountName ?: "")
            loggedOn.complete(Unit)
        } else {
            // token 失效/被撤销时必须丢弃，否则每次启动都会重试同一个坏 token
            if (cb.result == EResult.InvalidPassword || cb.result == EResult.AccessDenied ||
                cb.result == EResult.Expired || cb.result == EResult.Revoked
            ) tokenStore.clear()
            fail("Steam logon failed: ${cb.result}", steam)
        }
    }

    @Synchronized
    private fun fail(message: String, steam: SteamClient?) {
        if (client !== steam || loggedOn.isCompleted) return
        pendingPassword = null
        _state.value = SteamLoginState.Failed(message)
        loggedOn.complete(Unit)
    }

    private fun shutdown() {
        attemptTimeoutJob?.cancel()
        attemptTimeoutJob = null
        guardAnswer?.cancel()
        guardAnswer = null
        authSession = null
        authJob?.cancel()
        authJob = null
        pumpJob?.cancel()
        pumpJob = null
        runCatching { client?.disconnect() }
        client = null
        steamUser = null
        steamCloud = null
        steamApps = null
        steamFriends = null
        licenses = emptyList()
    }

    private inner class GuardAuthenticator : IAuthenticator {
        override fun getDeviceCode(previousCodeWasIncorrect: Boolean): CompletableFuture<String> =
            ask(SteamGuardType.DEVICE_CODE, null, previousCodeWasIncorrect)

        override fun getEmailCode(email: String?, previousCodeWasIncorrect: Boolean): CompletableFuture<String> =
            ask(SteamGuardType.EMAIL_CODE, email, previousCodeWasIncorrect)

        /**
         * Preferir a aprovação no app Steam (o JavaSteam passa a fazer polling até o usuário
         * aprovar). O código do autenticador fica como alternativa via [submitGuardCode].
         */
        override fun acceptDeviceConfirmation(): CompletableFuture<Boolean> {
            _state.value = SteamLoginState.NeedsGuard(
                SteamGuardChallenge(SteamGuardType.DEVICE_CONFIRMATION, null, false)
            )
            return CompletableFuture.completedFuture(true)
        }

        private fun ask(type: SteamGuardType, email: String?, wrong: Boolean): CompletableFuture<String> {
            val answer = CompletableDeferred<String>()
            guardAnswer = answer
            _state.value = SteamLoginState.NeedsGuard(SteamGuardChallenge(type, email, wrong))
            return answer.asCompletableFuture()
        }
    }

    private companion object {
        /**
         * O Android traz um provider "BC" reduzido (sem SHA-1 etc.). O JavaSteam tenta registrar o
         * BouncyCastle completo com insertProviderAt, que é ignorado por já existir um "BC", e o
         * download falha com "no such algorithm: SHA-1 for provider BC". Troca pelo completo
         * antes de qualquer classe do JavaSteam (CryptoHelper) ser carregada.
         */
        init {
            Security.removeProvider("BC")
            Security.insertProviderAt(BouncyCastleProvider(), 1)

            // Sem isto, erro interno do JavaSteam (transporte, handshake) some sem rastro:
            // foi assim que o disconnect do WebSocket ficou invisível no logcat.
            // onLog fica em debug sem stack: em INFO com throwable, o volume
            // durante um download enchia o heap via AppLog + LogcatReader
            // (OOM 2026-12-13, mesmo com pipeline de download serializado).
            LogManager.addListener(object : LogListener {
                override fun onLog(clazz: Class<*>, message: String?, throwable: Throwable?) {
                    AppLog.d("JavaSteam", "[${clazz.simpleName}] $message")
                }

                override fun onError(clazz: Class<*>, message: String?, throwable: Throwable?) {
                    AppLog.e("JavaSteam", "[${clazz.simpleName}] $message", throwable)
                }
            })
        }

        const val TAG = "SteamSession"
        const val LOGIN_TIMEOUT_MS = 180_000L
        const val MAX_RECONNECTS = 4
        const val RECONNECT_DELAY_MS = 1_500L
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val ATTEMPT_TIMEOUT_MS = 20_000L
        const val PLAYTIME_TIMEOUT_MS = 30_000L
        /** SteamID64 individual = base + accountId. */
        const val STEAM_ID64_BASE = 76_561_197_960_265_728L
        /** 区分本客户端与官方客户端的 login id，避免互相踢下线 */
        const val LOGIN_ID = 0x52414C
    }
}

internal fun prioritizePort443(endpoints: List<ServerRecord>): List<ServerRecord> =
    endpoints.sortedBy { it.port != 443 }

private class PreferPort443ServerListProvider(
    private val delegate: IServerListProvider
) : IServerListProvider {
    override val lastServerListRefresh: Instant
        get() = delegate.lastServerListRefresh

    override fun fetchServerList(): List<ServerRecord> =
        prioritizePort443(delegate.fetchServerList())

    override fun updateServerList(endpoints: List<ServerRecord>) {
        delegate.updateServerList(prioritizePort443(endpoints))
    }
}
