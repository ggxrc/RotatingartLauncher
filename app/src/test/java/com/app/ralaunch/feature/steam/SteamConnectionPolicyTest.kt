package com.app.ralaunch.feature.steam

import com.app.ralaunch.feature.steam.data.OkHttpWebSocketConnection
import com.app.ralaunch.feature.steam.data.prioritizePort443
import `in`.dragonbra.javasteam.steam.discovery.ServerRecord
import org.junit.Assert.assertEquals
import org.junit.Test

class SteamConnectionPolicyTest {

    @Test
    fun buildEndpointUrlUsesHttpsWithTrailingSlashAndOmitsDefaultPort() {
        assertEquals(
            "https://cmp1-gru1.steamserver.net/cmsocket/",
            OkHttpWebSocketConnection.buildEndpointUrl("cmp1-gru1.steamserver.net", 443).toString()
        )
        assertEquals(
            "https://cmp1-gru1.steamserver.net:27018/cmsocket/",
            OkHttpWebSocketConnection.buildEndpointUrl("cmp1-gru1.steamserver.net", 27018).toString()
        )
    }

    @Test
    fun effectiveTimeoutRespectsConfiguredMinimumAndHigherRequest() {
        assertEquals(10_000L, OkHttpWebSocketConnection.effectiveTimeoutMs(5_000L, 10_000L))
        assertEquals(15_000L, OkHttpWebSocketConnection.effectiveTimeoutMs(15_000L, 10_000L))
        assertEquals(1_000L, OkHttpWebSocketConnection.effectiveTimeoutMs(0L, 0L))
    }

    @Test
    fun prioritizePort443MovesPort443FirstAndPreservesRelativeOrder() {
        val input = listOf(
            ServerRecord.createWebSocketServer("cmp1-tyo3.steamserver.net:27018"),
            ServerRecord.createWebSocketServer("cmp1-gru1.steamserver.net:443"),
            ServerRecord.createWebSocketServer("cmp2-tyo3.steamserver.net:27020"),
            ServerRecord.createWebSocketServer("cmp2-gru1.steamserver.net:443")
        )

        val ordered = prioritizePort443(input)

        assertEquals(
            listOf(
                "cmp1-gru1.steamserver.net:443",
                "cmp2-gru1.steamserver.net:443",
                "cmp1-tyo3.steamserver.net:27018",
                "cmp2-tyo3.steamserver.net:27020"
            ),
            ordered.map { "${it.host}:${it.port}" }
        )
    }
}
