package dittocad.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dittocad.ui.McpHost
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.Executors
import javax.swing.SwingUtilities

/**
 * dittoCAD's MCP server on this machine alone, over MCP's streamable HTTP: each message POSTed to `/mcp` answered on
 * the window's thread, as a click is, with plain JSON. It listens on [PORT] where that is free, so a client set up once
 * finds it again, else on any free port, which Settings shows. It listens on the loopback address alone, never on a
 * network: nothing on another machine can reach it. A request naming another host, or from a web page of another site,
 * is refused, so no page can drive the app, not by a name made to point here either.
 */
class McpServer : McpHost {
    private var server: HttpServer? = null

    /** Where it listens while it serves: a loopback address, never one a network reaches. */
    val listening: InetSocketAddress? get() = server?.address

    override fun start(answer: (String) -> String?): Result<String> = runCatching {
        val loopback = InetAddress.getLoopbackAddress()
        val bound = try {
            HttpServer.create(InetSocketAddress(loopback, PORT), 0)
        } catch (_: BindException) {
            HttpServer.create(InetSocketAddress(loopback, 0), 0)
        }
        bound.createContext(PATH) { exchange -> exchange.use { respond(it, answer) } }
        bound.executor = Executors.newSingleThreadExecutor { Thread(it, "dittoCAD MCP").apply { isDaemon = true } }
        bound.start()
        server = bound
        "http://${loopback.hostAddress}:${bound.address.port}$PATH"
    }

    override fun stop() {
        server?.stop(0)
        server = null
    }

    private fun respond(exchange: HttpExchange, answer: (String) -> String?) {
        val origin = exchange.requestHeaders.getFirst("Origin")
        val host = exchange.requestHeaders.getFirst("Host")
        when {
            !exchange.remoteAddress.address.isLoopbackAddress -> exchange.sendResponseHeaders(FORBIDDEN, -1)
            host != null && !localHost(host) -> exchange.sendResponseHeaders(FORBIDDEN, -1)
            origin != null && !local(origin) -> exchange.sendResponseHeaders(FORBIDDEN, -1)
            exchange.requestMethod != "POST" -> exchange.sendResponseHeaders(NOT_ALLOWED, -1)
            else -> {
                val request = exchange.requestBody.readBytes().decodeToString()
                var answered: String? = null
                SwingUtilities.invokeAndWait { answered = answer(request) }
                val body = answered?.encodeToByteArray()
                if (body == null) {
                    exchange.sendResponseHeaders(ACCEPTED, -1)
                } else {
                    exchange.responseHeaders["Content-Type"] = "application/json"
                    exchange.sendResponseHeaders(OK, body.size.toLong())
                    exchange.responseBody.write(body)
                }
            }
        }
    }

    private fun local(origin: String): Boolean = runCatching { URI(origin).host }.getOrNull() in LOCAL_HOSTS

    /** Whether a Host header, with or without its port, names this machine. */
    private fun localHost(host: String): Boolean = runCatching { URI("http://$host").host }.getOrNull() in LOCAL_HOSTS

    private companion object {
        const val PORT = 47800
        const val PATH = "/mcp"
        const val OK = 200
        const val ACCEPTED = 202
        const val FORBIDDEN = 403
        const val NOT_ALLOWED = 405
        val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "[::1]", "::1")
    }
}
