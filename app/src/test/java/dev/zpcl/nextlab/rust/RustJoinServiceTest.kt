// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import com.sun.net.httpserver.HttpServer
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@org.robolectric.annotation.Config(sdk = [35])
@RunWith(RobolectricTestRunner::class)
class RustJoinServiceTest {
    @Test fun discoveryAndJoinOnlyUseSelectedProvider() {
        val upstream = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val status = AtomicInteger(204)
        val body = AtomicReference<String>()
        upstream.createContext("/api/yggdrasil/sessionserver/session/minecraft/join") { request ->
            body.set(request.requestBody.bufferedReader().readText())
            request.sendResponseHeaders(status.get(), -1)
            request.close()
        }
        upstream.start()
        try {
            val account = ThirdPartyAccount("a", "http://127.0.0.1:${upstream.address.port}/api/yggdrasil",
                "example", "", "", "test-only", "", "Alex", "A".repeat(32))
            val data = RustPlayer.thirdSessionData(account)
            assertFalse(data.toString().contains(account.accessToken))
            val token = data.getString("access_token")
            val id = data.getString("uuid")
            RustJoinService(id, token) { RustJoinService.submit(account, it) }.use { service ->
                val doc = JSONObject(URL(service.url).readText())
                val url = doc.getJSONObject("discovery").getJSONObject("session").getJSONObject("endpoints")
                    .getJSONObject("join").getString("uri")
                fun send(profile: String = id, ticket: String = token, hash: String = "-abcdef"): Int {
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.doOutput = true
                    conn.connectTimeout = 3000
                    conn.readTimeout = 5000
                    conn.outputStream.use {
                        it.write(JSONObject().put("accessToken", ticket).put("selectedProfile", profile)
                            .put("serverId", hash).toString().toByteArray())
                    }
                    return conn.responseCode.also { conn.disconnect() }
                }
                assertEquals(403, send(ticket = "wrong"))
                assertEquals(403, send(profile = "b".repeat(32)))
                assertEquals(403, send(hash = "bad hash"))
                assertNull(body.get())
                assertEquals(204, send())
                val received = JSONObject(body.get())
                assertEquals(account.accessToken, received.getString("accessToken"))
                assertEquals(id, received.getString("selectedProfile"))
                assertEquals("-abcdef", received.getString("serverId"))
                status.set(403)
                assertEquals(403, send())
                status.set(307)
                assertEquals(503, send())
            }
        } finally { upstream.stop(0) }
    }
}
