package com.app.ralaunch.feature.steam.data

import `in`.dragonbra.javasteam.networking.steam3.Connection
import `in`.dragonbra.javasteam.networking.steam3.NetMsgEventArgs
import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import `in`.dragonbra.javasteam.util.log.LogManager
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Steam CM WebSocket transport backed by OkHttp, adapted from upstream
 * Longi94/JavaSteam (post-1.8.0) to JavaSteam 1.8.0's Java [Connection] API.
 *
 * JavaSteam 1.8.0's built-in WebSocketConnection uses Ktor CIO, whose TLS
 * handshake calls the 2-arg X509TrustManager.checkServerTrusted without
 * hostname — Android's RootTrustManager rejects that unconditionally when
 * network_security_config.xml has any <domain-config>. OkHttp uses Android's
 * hostname-aware platform TLS stack and enforces connect/handshake timeouts.
 */
internal class OkHttpWebSocketConnection(
    private val httpClient: OkHttpClient,
    private val connectTimeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS
) : Connection() {

    private val currentContext = AtomicReference<WebSocketContext?>(null)

    @Volatile
    private var endpoint: InetSocketAddress? = null

    override fun getLocalIP(): InetAddress =
        runCatching { InetAddress.getLocalHost() }.getOrElse { InetAddress.getByAddress(ByteArray(4)) }

    override fun getCurrentEndPoint(): InetSocketAddress? = endpoint

    override fun getProtocolTypes(): ProtocolTypes = ProtocolTypes.WEB_SOCKET

    override fun connect(endPoint: InetSocketAddress, timeout: Int) {
        val newContext = WebSocketContext()
        val oldContext = currentContext.getAndSet(newContext)

        if (oldContext != null) {
            logger.debug("Attempted to connect while already connected. Closing old connection...")
            oldContext.release(sendClose = true)
            onDisconnected(false)
        }

        val host = endPoint.hostString
        val port = endPoint.port
        logger.debug("Trying connection to $host:$port")
        endpoint = endPoint

        val effectiveTimeout = effectiveTimeoutMs(timeout.toLong(), connectTimeoutMs)
        val client = httpClient.newBuilder()
            .connectTimeout(effectiveTimeout, TimeUnit.MILLISECONDS)
            // Bounds TCP + TLS + WebSocket upgrade only; OkHttp exits call timeout once HTTP 101 completes.
            .callTimeout(effectiveTimeout, TimeUnit.MILLISECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            // Steam CMs never reply to WebSocket PING frames; non-zero pingInterval kills healthy sessions.
            .pingInterval(0, TimeUnit.MILLISECONDS)
            .build()

        val url = buildEndpointUrl(host, port)
        val request = Request.Builder().url(url).build()
        newContext.socket = client.newWebSocket(request, newContext)
    }

    override fun disconnect(userInitiated: Boolean) {
        disconnectCore(userInitiated, specificContext = null, sendClose = true)
    }

    private fun disconnectCore(
        userInitiated: Boolean,
        specificContext: WebSocketContext?,
        sendClose: Boolean
    ) {
        val oldContext = if (specificContext == null) {
            currentContext.getAndSet(null)
        } else if (currentContext.compareAndSet(specificContext, null)) {
            specificContext
        } else {
            null
        }

        if (oldContext == null) return

        oldContext.release(sendClose)
        // Fire before nulling endpoint so CMClient can mark failed servers BAD in SmartCMServerList.
        onDisconnected(userInitiated)
        endpoint = null
    }

    override fun send(data: ByteArray) {
        val context = currentContext.get()
        val socket = context?.socket
        if (socket == null) {
            logger.debug("Attempted to send ${data.size} bytes while not connected")
            return
        }
        if (!socket.send(data.toByteString())) {
            logger.debug("Failed to queue ${data.size} bytes for sending, disconnecting")
            disconnectCore(userInitiated = false, specificContext = context, sendClose = false)
        }
    }

    private inner class WebSocketContext : WebSocketListener() {

        @Volatile
        var socket: WebSocket? = null

        @Volatile
        private var opened = false

        private val isCurrent: Boolean
            get() = currentContext.get() === this

        fun release(sendClose: Boolean) {
            if (sendClose && opened) {
                socket?.close(NORMAL_CLOSURE, null)
            } else {
                socket?.cancel()
            }
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket
            if (!isCurrent) {
                webSocket.cancel()
                return
            }

            val ep = endpoint
            logger.debug("Connected to ${ep?.hostString}:${ep?.port} using ${response.handshake?.tlsVersion}")
            opened = true

            try {
                onConnected()
            } catch (e: Exception) {
                logger.error("Exception while setting up connection to ${ep?.hostString}:${ep?.port}", e)
                disconnectCore(userInitiated = false, specificContext = this, sendClose = true)
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (!isCurrent || bytes.size == 0) return
            try {
                onNetMsgReceived(NetMsgEventArgs(bytes.toByteArray(), endpoint))
            } catch (e: Exception) {
                logger.error("Unexpected exception propagated back to the read loop", e)
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (!isCurrent) return
            logger.debug("Received websocket text message, disconnecting")
            disconnectCore(userInitiated = false, specificContext = this, sendClose = true)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            if (!isCurrent) return
            logger.debug("Server is closing the connection: $code $reason")
            disconnectCore(userInitiated = false, specificContext = this, sendClose = true)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            disconnectCore(userInitiated = false, specificContext = this, sendClose = false)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (!isCurrent) return
            logger.error("An error occurred with the WebSocket connection", t)
            disconnectCore(userInitiated = false, specificContext = this, sendClose = false)
        }
    }

    companion object {
        private val logger = LogManager.getLogger(OkHttpWebSocketConnection::class.java)
        private const val NORMAL_CLOSURE = 1000
        const val DEFAULT_CONNECT_TIMEOUT_MS = 10_000L

        internal fun effectiveTimeoutMs(requestedTimeoutMs: Long, configuredTimeoutMs: Long): Long =
            maxOf(requestedTimeoutMs, configuredTimeoutMs).coerceAtLeast(1_000L)

        internal fun buildEndpointUrl(host: String, port: Int): HttpUrl =
            HttpUrl.Builder()
                .scheme("https")
                .host(host)
                .port(port)
                .addPathSegment("cmsocket")
                .addPathSegment("")
                .build()
    }
}
