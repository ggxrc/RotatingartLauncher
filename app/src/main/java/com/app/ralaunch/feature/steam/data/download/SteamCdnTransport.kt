package com.app.ralaunch.feature.steam.data.download

import `in`.dragonbra.javasteam.steam.cdn.Server
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class SteamHttpException(val statusCode: Int, message: String) : IOException(message)

/**
 * Adaptive SteamPipe CDN server pool ranked by EWMA RTT and active in-flight load,
 * with exponential backoff cooldown on 429/503/5xx/network errors.
 */
internal class SteamCdnServerPool(
    servers: List<Server>,
    appId: Int,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    internal class HostState(
        val server: Server,
        val hostKey: String,
        initialRttMs: Long
    ) {
        val ewmaRttMs = AtomicLong(initialRttMs.coerceAtLeast(5L))
        val inFlight = AtomicInteger(0)
        val consecutiveErrors = AtomicInteger(0)
        val cooldownUntilMs = AtomicLong(0L)
    }

    val proxyServer: Server? = servers.firstOrNull { it.useAsProxy }

    private val hosts: Array<HostState>
    private val rankLock = Any()
    @Volatile private var rankedHosts: List<HostState>
    private val pickCounter = AtomicLong(0L)

    init {
        val eligible = servers
            .filter { s ->
                val appOk = s.allowedAppIds.isEmpty() || appId in s.allowedAppIds
                val typeOk = s.type == "SteamCache" || s.type == "CDN"
                val hasHost = !(s.vHost ?: s.host).isNullOrBlank()
                appOk && typeOk && hasHost
            }
            .sortedBy { it.weightedLoad }

        if (eligible.isEmpty()) {
            throw IOException("No eligible Steam CDN servers available")
        }

        hosts = eligible.map { s ->
            val key = s.vHost ?: s.host ?: ""
            val seedRtt = 15L + (s.weightedLoad * 2f).toLong().coerceIn(0L, 400L)
            HostState(s, key, seedRtt)
        }.toTypedArray()
        rankedHosts = hosts.toList()
    }

    fun totalServerCount(): Int = hosts.size

    fun activeHostCount(): Int {
        var count = 0
        for (h in hosts) {
            if (h.inFlight.get() > 0) count++
        }
        return count
    }

    fun acquireHost(activeWindow: Int, excludeHost: String? = null): HostState {
        if ((pickCounter.incrementAndGet() and 127L) == 0L) {
            rerank()
        }
        val now = clockMs()
        val snapshot = rankedHosts
        val healthyAll = snapshot.filter { now >= it.cooldownUntilMs.get() }
        val candidates = if (healthyAll.isNotEmpty()) {
            if (excludeHost != null) {
                healthyAll.filter { it.hostKey != excludeHost }.ifEmpty { healthyAll }
            } else {
                healthyAll
            }
        } else {
            // Every host is in cooldown: pick the one recovering soonest.
            val soonest = snapshot.minByOrNull { it.cooldownUntilMs.get() } ?: hosts[0]
            soonest.inFlight.incrementAndGet()
            return soonest
        }

        val window = activeWindow.coerceIn(1, candidates.size)
        var best = candidates[0]
        var bestScore = (best.inFlight.get() + 1L) * best.ewmaRttMs.get().coerceAtLeast(5L)
        for (i in 1 until window) {
            val h = candidates[i]
            val score = (h.inFlight.get() + 1L) * h.ewmaRttMs.get().coerceAtLeast(5L)
            if (score < bestScore) {
                best = h
                bestScore = score
            }
        }
        best.inFlight.incrementAndGet()
        return best
    }

    fun recordSuccess(host: HostState, rttMs: Long) {
        host.consecutiveErrors.set(0)
        val clamped = rttMs.coerceIn(2L, 30_000L)
        while (true) {
            val prev = host.ewmaRttMs.get()
            val next = (prev * 7L + clamped * 3L) / 10L
            if (host.ewmaRttMs.compareAndSet(prev, next.coerceAtLeast(2L))) break
        }
        host.inFlight.decrementAndGet()
    }

    fun recordFailure(host: HostState, statusCode: Int?) {
        host.inFlight.decrementAndGet()
        if (statusCode == 403) return
        val errors = host.consecutiveErrors.incrementAndGet()
        val baseMs = if (statusCode == 429 || statusCode == 503) 1_000L else 1_500L
        val delayMs = baseMs shl (errors - 1).coerceAtMost(4)
        host.cooldownUntilMs.set(clockMs() + delayMs)
    }

    fun releaseNeutral(host: HostState) {
        host.inFlight.decrementAndGet()
    }

    private fun rerank() {
        synchronized(rankLock) {
            rankedHosts = hosts.sortedBy { it.ewmaRttMs.get() }
        }
    }
}

internal object SteamCdnUrlBuilder {
    fun buildUrl(
        server: Server,
        path: String,
        cdnAuthToken: String? = null,
        proxyServer: Server? = null
    ): HttpUrl {
        val scheme = if (server.protocol == Server.ConnectionProtocol.HTTP) "http" else "https"
        var host = server.vHost ?: server.host ?: ""
        var port = server.port
        var finalPath = path

        if (proxyServer != null && proxyServer.useAsProxy && !proxyServer.proxyRequestPathTemplate.isNullOrBlank()) {
            finalPath = proxyServer.proxyRequestPathTemplate!!
                .replace("%host%", host)
                .replace("%path%", "/${path.trimStart('/')}")
            host = proxyServer.vHost ?: proxyServer.host ?: ""
            port = proxyServer.port
        }

        val builder = HttpUrl.Builder()
            .scheme(scheme)
            .host(host)
            .port(if (port > 0) port else if (scheme == "http") 80 else 443)
            .addPathSegments(finalPath.trimStart('/'))

        if (!cdnAuthToken.isNullOrBlank()) {
            // Preserve pre-encoded signatures verbatim (do not double-encode %2F, ~, =).
            builder.encodedQuery(cdnAuthToken.trimStart('?', '&'))
        }
        return builder.build()
    }
}

/**
 * Striped OkHttp client pool opening up to 8 independent TCP+HTTP/2 connection
 * stripes with a shared DNS cache and 320-thread dispatcher executor.
 */
internal class SteamCdnHttpPool : Closeable {
    private class CachedDns(private val ttlMs: Long = 5 * 60_000L) : Dns {
        private class Entry(val addresses: List<InetAddress>, val expiresAtMs: Long)
        private val cache = ConcurrentHashMap<String, Entry>()

        override fun lookup(hostname: String): List<InetAddress> {
            val now = System.currentTimeMillis()
            val hit = cache[hostname]
            if (hit != null && now < hit.expiresAtMs) return hit.addresses
            val resolved = Dns.SYSTEM.lookup(hostname)
            cache[hostname] = Entry(resolved, now + ttlMs)
            return resolved
        }
    }

    private val cachedDns = CachedDns()
    private val stripeCounter = AtomicInteger(0)
    private val sharedExecutor = ThreadPoolExecutor(
        0,
        320,
        30L,
        TimeUnit.SECONDS,
        SynchronousQueue(),
        object : ThreadFactory {
            private val idx = AtomicInteger(0)
            override fun newThread(r: Runnable): Thread =
                Thread(r, "steam-cdn-http-${idx.incrementAndGet()}").apply { isDaemon = true }
        }
    )

    private val stripesLock = Any()
    private val stripes = arrayOfNulls<OkHttpClient>(MAX_STRIPES)

    private fun stripe(stripeCount: Int): OkHttpClient {
        val count = stripeCount.coerceIn(1, MAX_STRIPES)
        val index = Math.floorMod(stripeCounter.getAndIncrement(), count)
        stripes[index]?.let { return it }
        synchronized(stripesLock) {
            stripes[index]?.let { return it }
            return OkHttpClient.Builder()
                .dispatcher(Dispatcher(sharedExecutor).apply {
                    maxRequests = 512
                    maxRequestsPerHost = 128
                })
                .connectionPool(ConnectionPool(32, 5, TimeUnit.MINUTES))
                .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
                .dns(cachedDns)
                .retryOnConnectionFailure(false)
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .build()
                .also { stripes[index] = it }
        }
    }

    suspend fun fetchInto(
        url: HttpUrl,
        expectedLength: Int,
        destination: ByteArray,
        stripeCount: Int,
        timeoutMs: Long
    ): Int {
        val request = Request.Builder().url(url).build()
        val call = stripe(stripeCount).newCall(request)
        // A request timeout is a retryable I/O failure, not coroutine cancellation.
        call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        try {
                            if (!resp.isSuccessful) {
                                throw SteamHttpException(resp.code, "HTTP ${resp.code} ${resp.message}")
                            }
                            val body = resp.body
                            val contentLength = body.contentLength()
                            if (contentLength > 0L && expectedLength > 0 && contentLength != expectedLength.toLong()) {
                                throw SteamHttpException(
                                    resp.code,
                                    "Content-Length mismatch (got $contentLength, expected $expectedLength)"
                                )
                            }
                            val source = body.source()
                            val readTotal = if (expectedLength > 0) {
                                var total = 0
                                while (total < expectedLength) {
                                    val r = source.read(destination, total, expectedLength - total)
                                    if (r == -1) {
                                        throw SteamHttpException(
                                            resp.code,
                                            "Truncated chunk body (got $total, expected $expectedLength)"
                                        )
                                    }
                                    total += r
                                }
                                total
                            } else {
                                var total = 0
                                while (total < destination.size) {
                                    val r = source.read(destination, total, destination.size - total)
                                    if (r == -1) break
                                    total += r
                                }
                                total
                            }
                            if (readTotal <= 0) {
                                throw SteamHttpException(resp.code, "Empty response body")
                            }
                            if (cont.isActive) cont.resume(readTotal)
                        } catch (t: Throwable) {
                            if (cont.isActive) cont.resumeWithException(t)
                        }
                    }
                }
            })
        }
    }

    suspend fun fetchBytes(url: HttpUrl, timeoutMs: Long = 30_000L): ByteArray {
        val request = Request.Builder().url(url).build()
        val call = stripe(1).newCall(request)
        call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        try {
                            if (!resp.isSuccessful) {
                                throw SteamHttpException(resp.code, "HTTP ${resp.code} ${resp.message}")
                            }
                            val bytes = resp.body.bytes()
                            if (bytes.isEmpty()) {
                                throw SteamHttpException(resp.code, "Empty manifest response")
                            }
                            if (cont.isActive) cont.resume(bytes)
                        } catch (t: Throwable) {
                            if (cont.isActive) cont.resumeWithException(t)
                        }
                    }
                }
            })
        }
    }

    override fun close() {
        synchronized(stripesLock) {
            for (i in stripes.indices) {
                stripes[i]?.connectionPool?.evictAll()
                stripes[i] = null
            }
        }
        sharedExecutor.shutdownNow()
    }

    companion object {
        const val MAX_STRIPES = 8
    }
}
