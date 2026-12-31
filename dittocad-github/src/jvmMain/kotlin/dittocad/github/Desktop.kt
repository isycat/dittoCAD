package dittocad.github

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.future.await
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpResponse.BodyHandlers
import java.security.MessageDigest
import java.security.SecureRandom

/** The desktop's requests, through the system's own proxy settings. */
class DesktopHttp : Http {
    private val client by lazy { HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build() }

    override suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): Answer {
        val request = HttpRequest.newBuilder(URI(url)).method(method, body?.let(BodyPublishers::ofString) ?: BodyPublishers.noBody())
        headers.forEach(request::header)
        return try {
            client.sendAsync(request.build(), BodyHandlers.ofString()).await().let { Answer(it.statusCode(), it.body()) }
        } catch (away: IOException) {
            throw Unreachable(away)
        }
    }
}

/**
 * GitHub's pages in the system's browser, which [browse] opens. GitHub returns to an address on this computer, open only
 * for as long as it is waited on, which sends the browser on to [connected], the page that says to go back to dittoCAD.
 */
class DesktopPages(private val connected: String, private val browse: (URI) -> Unit) : GitHubPages {
    override suspend fun visit(at: (back: String) -> String): Returned {
        val returned = CompletableDeferred<Map<String, String>>()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName(HERE), 0), 0)
        val back = "http://$HERE:${server.address.port}$CALLBACK"
        server.createContext(CALLBACK) { exchange ->
            exchange.use {
                it.responseHeaders["Location"] = listOf(connected)
                it.responseHeaders["Cache-Control"] = listOf("no-store")
                it.sendResponseHeaders(FOUND, -1)
            }
            returned.complete(valuesOf(exchange.requestURI.rawQuery.orEmpty()))
        }
        server.start()
        return try {
            browse(URI(at(back)))
            Returned(back, returned.await())
        } finally {
            server.stop(0)
        }
    }

    override suspend fun open(address: String) = browse(URI(address))

    override fun done() = Unit

    private fun valuesOf(query: String) = query.split('&').filter { '=' in it }.associate {
        it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8)
    }

    private companion object {
        /** By number, as RFC 8252 asks: a name could be made to lead elsewhere. */
        const val HERE = "127.0.0.1"
        const val CALLBACK = "/github/callback"
        const val FOUND = 302
    }
}

object DesktopRandomness : Randomness {
    private val random = SecureRandom()

    override fun bytes(count: Int) = ByteArray(count).also(random::nextBytes)

    override suspend fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
}
