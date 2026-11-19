package dittocad.desktop

import java.net.Socket
import java.net.URI
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The MCP server listens on this machine alone and refuses a request that names another host (owner, 2026-11-19). */
class McpServerTest {
    private val server = McpServer()

    @AfterTest
    fun stop() = server.stop()

    @Test
    fun itListensOnLoopbackAlone() {
        val address = server.start { """{"ok":true}""" }.getOrThrow()
        assertTrue(checkNotNull(server.listening).address.isLoopbackAddress, "bound to ${server.listening}")
        assertTrue(address.startsWith("http://127.0.0.1:") || address.startsWith("http://[::1]:"), address)
    }

    @Test
    fun aRequestNamingAnotherHostOrSiteIsRefused() {
        val address = URI(server.start { """{"ok":true}""" }.getOrThrow())
        val here = "${address.host}:${address.port}"
        assertEquals(OK, post(address, "Host: $here"))
        assertEquals(OK, post(address, "Host: localhost:${address.port}"))
        // A name made to point here (DNS rebinding) and a page of another site.
        assertEquals(FORBIDDEN, post(address, "Host: attacker.example:${address.port}"))
        assertEquals(FORBIDDEN, post(address, "Host: $here", "Origin: https://example.com"))
    }

    /** The status of an empty JSON object POSTed to [address] with [headers], written by hand so each is sent as given. */
    private fun post(address: URI, vararg headers: String): Int = Socket(address.host, address.port).use { socket ->
        val request = (listOf("POST ${address.path} HTTP/1.1") + headers + listOf("Content-Length: 2", "Connection: close", "", "{}"))
            .joinToString("\r\n")
        socket.getOutputStream().write(request.encodeToByteArray())
        socket.getInputStream().bufferedReader().readLine().split(" ")[1].toInt()
    }

    private companion object {
        const val OK = 200
        const val FORBIDDEN = 403
    }
}
