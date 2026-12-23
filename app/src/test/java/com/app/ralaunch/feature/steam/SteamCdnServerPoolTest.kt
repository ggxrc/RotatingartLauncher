package com.app.ralaunch.feature.steam

import com.app.ralaunch.feature.steam.data.download.SteamCdnServerPool
import com.app.ralaunch.feature.steam.data.download.SteamCdnUrlBuilder
import `in`.dragonbra.javasteam.steam.cdn.Server
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamCdnServerPoolTest {

    private fun Server.setField(name: String, value: Any?) {
        val field = Server::class.java.getDeclaredField(name)
        field.isAccessible = true
        field.set(this, value)
    }

    private fun makeServer(
        host: String,
        type: String = "SteamCache",
        load: Float = 10f,
        allowedApps: IntArray = intArrayOf(),
        proxy: Boolean = false,
        template: String? = null
    ): Server = Server.fromHostAndPort(host, 443).apply {
        setField("type", type)
        setField("weightedLoad", load)
        setField("allowedAppIds", allowedApps)
        setField("useAsProxy", proxy)
        setField("proxyRequestPathTemplate", template)
    }

    @Test
    fun `filters eligible servers and prefers lowest latency hosts`() {
        val servers = listOf(
            makeServer("bad-type.example", type = "OpenCache", load = 1f),
            makeServer("wrong-app.example", allowedApps = intArrayOf(999), load = 1f),
            makeServer("slow.example", load = 80f),
            makeServer("fast.example", load = 5f)
        )
        val pool = SteamCdnServerPool(servers, appId = 105600)
        assertEquals(2, pool.totalServerCount())

        val first = pool.acquireHost(activeWindow = 2)
        assertEquals("fast.example", first.hostKey)
        assertEquals(1, pool.activeHostCount())
        pool.recordSuccess(first, rttMs = 10L)
        assertEquals(0, pool.activeHostCount())
    }

    @Test
    fun `failure puts host in cooldown and excludeHost supports hedging`() {
        var now = 1_000L
        val pool = SteamCdnServerPool(
            servers = listOf(
                makeServer("h1.example", load = 5f),
                makeServer("h2.example", load = 10f)
            ),
            appId = 105600,
            clockMs = { now }
        )

        val h1 = pool.acquireHost(activeWindow = 2)
        assertEquals("h1.example", h1.hostKey)
        val hedged = pool.acquireHost(activeWindow = 2, excludeHost = h1.hostKey)
        assertNotEquals(h1.hostKey, hedged.hostKey)
        pool.releaseNeutral(hedged)

        pool.recordFailure(h1, statusCode = 503)
        val next = pool.acquireHost(activeWindow = 2)
        assertEquals("h2.example", next.hostKey)
        pool.releaseNeutral(next)

        // After cooldown expires, h1 is eligible again.
        now += 5_000L
        val recovered = pool.acquireHost(activeWindow = 2)
        assertEquals("h1.example", recovered.hostKey)
        pool.releaseNeutral(recovered)
    }

    @Test
    fun `url builder preserves pre-encoded auth tokens and applies proxy template`() {
        val cdn = makeServer("cache9-gru1.steamcontent.com")
        val url = SteamCdnUrlBuilder.buildUrl(
            server = cdn,
            path = "depot/105602/chunk/abc123",
            cdnAuthToken = "?__token__=exp%3D123~hmac%3Dxyz"
        )
        assertEquals("https", url.scheme)
        assertEquals("cache9-gru1.steamcontent.com", url.host)
        assertTrue(url.toString().contains("__token__=exp%3D123~hmac%3Dxyz"))

        val proxy = makeServer("proxy.local", proxy = true, template = "/proxy/%host%%path%")
        val proxied = SteamCdnUrlBuilder.buildUrl(
            server = cdn,
            path = "depot/105602/chunk/abc123",
            proxyServer = proxy
        )
        assertEquals("proxy.local", proxied.host)
        assertTrue(proxied.encodedPath.contains("/proxy/cache9-gru1.steamcontent.com/depot/105602/chunk/abc123"))
    }
}
